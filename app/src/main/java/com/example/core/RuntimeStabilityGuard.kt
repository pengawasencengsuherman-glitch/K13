package com.example.core

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@Immutable
data class StabilitySnapshot(
    val usedHeapMb: Int = 0,
    val maxHeapMb: Int = 1,
    val heapUsagePct: Int = 0,
    val uiStallCount: Int = 0,
    val maxStallMs: Long = 0L,
    val memoryTrimCount: Int = 0,
    val lastTrimLevel: Int = 0,
    val isInForeground: Boolean = true,
) {
    val statusLabel: String
        get() = when {
            heapUsagePct >= 85 -> "HEMAT RAM"
            uiStallCount >= 3 || heapUsagePct >= 70 -> "WASPADA"
            else -> "PRIMA"
        }
}

/**
 * Lightweight runtime resilience & anti-lag guard for 24/5 Android stability.
 *
 * Features:
 * - Foreground-only main-thread stall watchdog (zero battery drain in background).
 * - Automatic memory-trim recovery (prunes stale temp export files).
 * - Heap telemetry for ControlScreen diagnostics.
 * - Safe CoroutineExceptionHandler to prevent silent background coroutine crashes.
 */
object RuntimeStabilityGuard {
    private const val TAG = "RuntimeStabilityGuard"
    private const val WATCHDOG_INTERVAL_MS = 4_000L
    private const val STALL_THRESHOLD_MS = 2_500L
    private const val ANR_CAPTURE_THRESHOLD_MS = 5_000L

    private val installed = AtomicBoolean(false)
    private val activeActivities = AtomicInteger(0)
    private val isForeground = AtomicBoolean(false)

    private val uiStallCount = AtomicInteger(0)
    private val maxStallMs = AtomicLong(0L)
    private val memoryTrimCount = AtomicInteger(0)
    private val lastTrimLevel = AtomicInteger(0)

    private val pingAnswered = AtomicBoolean(true)
    private val pingSentAtMs = AtomicLong(0L)

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    @Volatile
    private var watchdogExecutor: ScheduledExecutorService? = null

    private val _stabilityFlow = MutableStateFlow(StabilitySnapshot())
    val stabilityFlow: StateFlow<StabilitySnapshot> = _stabilityFlow.asStateFlow()

    val isAppInForeground: Boolean
        get() = isForeground.get()

    val safeCoroutineHandler: CoroutineExceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            Log.e(TAG, "Recovered background coroutine exception", throwable)
            runCatching {
                AppHealthMonitor.recordCrash(throwable, "coroutine-guard")
            }
        }

    fun install(app: Application) {
        if (!installed.compareAndSet(false, true)) return

        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (activeActivities.incrementAndGet() == 1) {
                    isForeground.set(true)
                    startWatchdog()
                    refreshSnapshot()
                }
            }

            override fun onActivityStopped(activity: Activity) {
                val remaining = activeActivities.updateAndGet { (it - 1).coerceAtLeast(0) }
                if (remaining == 0) {
                    isForeground.set(false)
                    stopWatchdog()
                    refreshSnapshot()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })

        refreshSnapshot()
    }

    fun onTrimMemory(app: Application, level: Int) {
        memoryTrimCount.incrementAndGet()
        lastTrimLevel.set(level)

        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            pruneTempFilesAsync(app)
        }
        refreshSnapshot()
    }

    fun onLowMemory(app: Application) {
        onTrimMemory(app, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
    }

    /**
     * Triggered manually from ControlScreen to remove stale temporary export files safely.
     */
    fun runManualOptimization(app: Application): Int {
        val pruned = runCatching {
            AppHealthMonitor.pruneStaleExportFiles(
                dirs = listOf(File(app.cacheDir, "exports"), File(app.filesDir, "exports")),
                maxAgeMs = 60L * 60_000L, // Prune exports older than 1 hour on manual clean
            )
        }.getOrDefault(0)
        if (pruned > 0) {
            AppHealthMonitor.recordMaintenance(pruned)
        }
        refreshSnapshot()
        return pruned
    }

    fun refreshSnapshot() {
        val rt = Runtime.getRuntime()
        val maxBytes = rt.maxMemory().coerceAtLeast(1L)
        val usedBytes = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        val usedMb = (usedBytes / (1024L * 1024L)).toInt()
        val maxMb = (maxBytes / (1024L * 1024L)).toInt().coerceAtLeast(1)
        val pct = ((usedBytes.toDouble() / maxBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)

        _stabilityFlow.value = StabilitySnapshot(
            usedHeapMb = usedMb,
            maxHeapMb = maxMb,
            heapUsagePct = pct,
            uiStallCount = uiStallCount.get(),
            maxStallMs = maxStallMs.get(),
            memoryTrimCount = memoryTrimCount.get(),
            lastTrimLevel = lastTrimLevel.get(),
            isInForeground = isForeground.get(),
        )
    }

    private val stallCountedForCurrentPing = AtomicBoolean(false)
    private val anrCapturedForCurrentPing = AtomicBoolean(false)

    @Synchronized
    private fun startWatchdog() {
        if (watchdogExecutor != null) return
        val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "zuhri-ui-watchdog").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }
        watchdogExecutor = executor
        executor.scheduleWithFixedDelay({
            try {
                if (!isForeground.get()) return@scheduleWithFixedDelay

                val now = System.currentTimeMillis()
                if (!pingAnswered.get()) {
                    val stalledMs = (now - pingSentAtMs.get()).coerceAtLeast(0L)
                    if (stalledMs >= STALL_THRESHOLD_MS) {
                        if (stallCountedForCurrentPing.compareAndSet(false, true)) {
                            uiStallCount.incrementAndGet()
                        }
                        updateMaxStall(stalledMs)
                    }
                    if (stalledMs >= ANR_CAPTURE_THRESHOLD_MS &&
                        anrCapturedForCurrentPing.compareAndSet(false, true)
                    ) {
                        val stack = runCatching { Looper.getMainLooper().thread.stackTrace }.getOrNull()
                        if (stack != null) {
                            AppHealthMonitor.recordAnr(stack, stalledMs, now)
                        }
                    }
                } else {
                    pingAnswered.set(false)
                    stallCountedForCurrentPing.set(false)
                    anrCapturedForCurrentPing.set(false)
                    pingSentAtMs.set(now)
                    mainHandler.post {
                        val elapsed = (System.currentTimeMillis() - pingSentAtMs.get()).coerceAtLeast(0L)
                        if (elapsed >= STALL_THRESHOLD_MS) {
                            if (stallCountedForCurrentPing.compareAndSet(false, true)) {
                                uiStallCount.incrementAndGet()
                            }
                            updateMaxStall(elapsed)
                        }
                        pingAnswered.set(true)
                    }
                }
                refreshSnapshot()
            } catch (_: Throwable) {
                // Watchdog must never throw
            }
        }, WATCHDOG_INTERVAL_MS, WATCHDOG_INTERVAL_MS, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun stopWatchdog() {
        watchdogExecutor?.shutdownNow()
        watchdogExecutor = null
        pingAnswered.set(true)
        stallCountedForCurrentPing.set(false)
        anrCapturedForCurrentPing.set(false)
    }

    private fun updateMaxStall(ms: Long) {
        while (true) {
            val current = maxStallMs.get()
            if (ms <= current || maxStallMs.compareAndSet(current, ms)) break
        }
    }

    private val lastPruneAtMs = AtomicLong(0L)
    private val pruneExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "zuhri-mem-prune").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    private fun pruneTempFilesAsync(app: Application) {
        val now = System.currentTimeMillis()
        val prev = lastPruneAtMs.get()
        if (now - prev < 30_000L || !lastPruneAtMs.compareAndSet(prev, now)) return
        runCatching {
            pruneExecutor.execute {
                runCatching {
                    val pruned = AppHealthMonitor.pruneStaleExportFiles(
                        dirs = listOf(File(app.cacheDir, "exports"), File(app.filesDir, "exports"))
                    )
                    if (pruned > 0) {
                        AppHealthMonitor.recordMaintenance(pruned)
                    }
                }
            }
        }
    }
}
