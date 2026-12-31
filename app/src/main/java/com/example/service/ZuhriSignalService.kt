package com.example.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.example.ZuhriApp
import com.example.core.AppHealthMonitor
import com.example.core.MarketSession
import com.example.core.MarketSessionClock

/**
 * Continuous specialUse Foreground Service (personal sideloaded APK) keeping all 11 orthogonal engines live 24/5
 * without Android 15+ 6-hour dataSync quota stops.
 */
class ZuhriSignalService : Service() {

    companion object {
        private const val TAG = "ZuhriSignalService"
        const val ACTION_START = "com.example.action.START_ZUHRI_24_5"
        const val ACTION_WATCHDOG_TICK = "com.example.action.WATCHDOG_ZUHRI_24_5"
        const val ACTION_STOP = "com.example.action.STOP_ZUHRI_24_5"
        private const val WAKELOCK_TAG = "ZuhriXau:SignalFetch"
        private const val ACTIVE_WAKELOCK_TIMEOUT_MS = 6_000L
        private const val WEEKEND_WAKELOCK_TIMEOUT_MS = 5_000L
        private const val RESTART_REQUEST_CODE = 4205
        private const val ACTIVE_WATCHDOG_MS = 9L * 60_000L
        private const val WEEKEND_WATCHDOG_MS = 30L * 60_000L

        fun computeWatchdogDelayMs(nowMs: Long = System.currentTimeMillis()): Long {
            return if (MarketSessionClock.currentSession(nowMs) == MarketSession.WEEKEND_STANDBY) {
                WEEKEND_WATCHDOG_MS
            } else {
                ACTIVE_WATCHDOG_MS
            }
        }

        fun computeWakeLockTimeoutMs(nowMs: Long = System.currentTimeMillis()): Long {
            return if (MarketSessionClock.currentSession(nowMs) == MarketSession.WEEKEND_STANDBY) {
                WEEKEND_WAKELOCK_TIMEOUT_MS
            } else {
                ACTIVE_WAKELOCK_TIMEOUT_MS
            }
        }

        @Volatile
        private var isManuallyStopped: Boolean = false

        @Volatile
        private var keepEngineLoopOnStop: Boolean = false

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        fun cancelWatchdogAlarm(context: Context) {
            try {
                val restartIntent = Intent(context.applicationContext, BootRestartReceiver::class.java).apply {
                    action = BootRestartReceiver.ACTION_WATCHDOG_RESTART
                }
                val pending = PendingIntent.getBroadcast(
                    context.applicationContext,
                    RESTART_REQUEST_CODE,
                    restartIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                am.cancel(pending)
                pending.cancel()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to cancel watchdog restart alarm", e)
            }
        }

        fun start(context: Context) {
            startInternal(context, ACTION_START)
        }

        fun startFromWatchdog(context: Context) {
            startInternal(context, ACTION_WATCHDOG_TICK)
        }

        private fun startInternal(context: Context, actionName: String) {
            isManuallyStopped = false
            keepEngineLoopOnStop = false
            AppHealthMonitor.setServiceEnabledMirror(true)
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, ZuhriSignalService::class.java).apply {
                action = actionName
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "OS restricted foreground service start", e)
                runCatching {
                    (context.applicationContext as? ZuhriApp)?.notifier?.notifyTradeMilestone(
                        "Service 24/5 Gagal Dijalankan",
                        "Sistem membatasi layanan latar belakang (${e.javaClass.simpleName}). Buka aplikasi & matikan penghemat baterai."
                    )
                }
            }
        }

        fun stop(context: Context, keepEngineLoopAlive: Boolean = false) {
            isManuallyStopped = true
            keepEngineLoopOnStop = keepEngineLoopAlive
            AppHealthMonitor.setServiceEnabledMirror(false)
            cancelWatchdogAlarm(context)
            try {
                val appCtx = context.applicationContext
                appCtx.stopService(Intent(appCtx, ZuhriSignalService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Failed to stop signal service", e)
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var fgsBlockedInThisSession: Boolean = false

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (!isManuallyStopped) {
                        (application as? ZuhriApp)?.repository?.onNetworkReconnected()
                    }
                }
            }
            cm.registerNetworkCallback(req, cb)
            networkCallback = cb
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register network callback", e)
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister network callback", e)
        }
    }

    /** Short timed wake lock strictly for initial active fetch rather than a continuous 6h hold. */
    private fun acquireShortWakeLock(timeoutMs: Long = ACTIVE_WAKELOCK_TIMEOUT_MS) {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG).apply {
                    setReferenceCounted(false)
                }
            }
            wakeLock?.acquire(timeoutMs)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire short wake lock", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to release wake lock", e)
        }
    }

    private fun scheduleWatchdogRestart(delayMs: Long = 5_000L) {
        try {
            val restartIntent = Intent(applicationContext, BootRestartReceiver::class.java).apply {
                action = BootRestartReceiver.ACTION_WATCHDOG_RESTART
            }
            val pending = PendingIntent.getBroadcast(
                applicationContext,
                RESTART_REQUEST_CODE,
                restartIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val triggerAt = SystemClock.elapsedRealtime() + delayMs
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (canExact) {
                am.setExactAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pending
                )
            } else {
                am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pending
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to schedule watchdog restart alarm", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? ZuhriApp ?: run {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            isManuallyStopped = true
            AppHealthMonitor.setServiceEnabledMirror(false)
            cancelWatchdogAlarm(applicationContext)
            app.repository.stopEngineLoop()
            app.notifier.shutdown()
            unregisterNetworkCallback()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!AppHealthMonitor.isServiceEnabledMirror() &&
            intent?.action != ACTION_START &&
            intent?.action != ACTION_WATCHDOG_TICK
        ) {
            isManuallyStopped = true
            cancelWatchdogAlarm(applicationContext)
            app.repository.stopEngineLoop()
            app.notifier.shutdown()
            stopSelf()
            return START_NOT_STICKY
        }

        isManuallyStopped = false
        keepEngineLoopOnStop = false
        fgsBlockedInThisSession = false
        isServiceRunning = true
        AppHealthMonitor.setServiceEnabledMirror(true)
        AppHealthMonitor.recordHeartbeat()
        val notif = app.notifier.buildStatusNotification(app.repository.snapshot.value)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    SignalNotifier.NOTIFICATION_ID_STATUS,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(SignalNotifier.NOTIFICATION_ID_STATUS, notif)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Foreground service start blocked by security policy", e)
            fgsBlockedInThisSession = true
            isServiceRunning = false
            cancelWatchdogAlarm(applicationContext)
            unregisterNetworkCallback()
            releaseWakeLock()
            app.notifier.notifyTradeMilestone(
                "Service 24/5 Diblokir Izin",
                "Kebijakan keamanan Android menolak layanan latar belakang. Periksa izin notifikasi & baterai."
            )
            stopSelf()
            return START_NOT_STICKY
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Foreground service start blocked by background restriction", e)
            fgsBlockedInThisSession = true
            isServiceRunning = false
            cancelWatchdogAlarm(applicationContext)
            unregisterNetworkCallback()
            releaseWakeLock()
            app.notifier.notifyTradeMilestone(
                "Service 24/5 Dibatasi Sistem",
                "Pembatasan latar belakang mencegah layanan 24/5 menyala. Buka aplikasi untuk memulihkan."
            )
            stopSelf()
            return START_NOT_STICKY
        }

        acquireShortWakeLock(computeWakeLockTimeoutMs())
        registerNetworkCallback()
        scheduleWatchdogRestart(delayMs = computeWatchdogDelayMs())
        if (intent?.action == ACTION_WATCHDOG_TICK) {
            app.repository.triggerWatchdogTick()
        } else {
            app.repository.startEngineLoop()
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // Non-blocking check (never use runBlocking on Main Thread to prevent ANR)
        if (!isManuallyStopped && AppHealthMonitor.isServiceEnabledMirror()) {
            scheduleWatchdogRestart(delayMs = 5_000L)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Defensive fallback if an OEM enforces a foreground service timeout
        val app = application as? ZuhriApp
        isServiceRunning = false
        app?.repository?.stopEngineLoop()
        releaseWakeLock()
        unregisterNetworkCallback()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
        if (!isManuallyStopped && AppHealthMonitor.isServiceEnabledMirror()) {
            scheduleWatchdogRestart(delayMs = computeWatchdogDelayMs())
            app?.notifier?.notifyTradeMilestone(
                "Service Latar Belakang Dijeda Sistem",
                "Sistem Android menjeda service 24/5. Ketuk notifikasi ini untuk melanjutkan pemantauan penuh."
            )
        } else {
            app?.notifier?.shutdown()
        }
    }

    override fun onDestroy() {
        val app = application as? ZuhriApp
        isServiceRunning = false
        unregisterNetworkCallback()
        releaseWakeLock()
        val shouldStopRepo = (isManuallyStopped && !keepEngineLoopOnStop) ||
            fgsBlockedInThisSession ||
            (!AppHealthMonitor.isServiceEnabledMirror() && !keepEngineLoopOnStop)
        if (shouldStopRepo) {
            app?.repository?.stopEngineLoop()
            app?.notifier?.shutdown()
        } else if (!isManuallyStopped && !fgsBlockedInThisSession && AppHealthMonitor.isServiceEnabledMirror()) {
            scheduleWatchdogRestart(delayMs = 10_000L)
        }
        keepEngineLoopOnStop = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}