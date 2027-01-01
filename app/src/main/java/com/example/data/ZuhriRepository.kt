package com.example.data

import com.example.core.AdaptiveWeightTracker
import com.example.core.AppHealthMonitor
import com.example.core.AuditLogItem
import com.example.core.BackupPayload
import com.example.core.BackupSerializer
import com.example.core.BadTickFilter
import com.example.core.BasisCalibrator
import com.example.core.Candle
import com.example.core.ChallengerSignal
import com.example.core.ChartTimeframe
import com.example.core.DualEngineConfluence
import com.example.core.EngineConfig
import com.example.core.EnginePerfStat
import com.example.core.EngineSnapshot
import com.example.core.FeedSource
import com.example.core.Indicators
import com.example.core.LiveEngineRecapCalculator
import com.example.core.LiveQuote
import com.example.core.MacroSnapshot
import com.example.core.MarketGuards
import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.MarketSessionClock
import com.example.core.OutcomeAccounting
import com.example.core.OutcomeDelta
import com.example.core.PersistedRuntimeState
import com.example.core.RuntimeStabilityGuard
import com.example.core.RuntimeStateCodec
import com.example.core.ShadowPositionEvaluator
import com.example.core.ShadowPositionRecord
import com.example.core.ShadowStepResult
import com.example.core.SignalAutoResolver
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.StressTier
import com.example.core.SystemState
import com.example.core.TradingSignal
import com.example.core.BacktestHypothesisRecord
import com.example.core.HypothesisRegistryCodec
import com.example.core.ZfCoreEngine
import com.example.data.local.AuditLogEntity
import com.example.data.local.SessionSnapshotEntity
import com.example.data.local.SettingsStore
import com.example.data.local.SignalEntity
import com.example.data.local.VaultDatabase
import com.example.service.SignalNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max

/**
 * Single-source-of-truth 24/5 repository coordinating free live data feeds,
 * bad-tick filtering, all 11 orthogonal engines, Room Archival Vault, and alerts.
 */
class ZuhriRepository(
    private val marketClient: FreeMarketClient,
    private val database: VaultDatabase,
    private val settingsStore: SettingsStore,
    private val notifier: SignalNotifier,
    private val cacheDir: File? = null,
    private val exportCacheDir: File? = null,
    private val exportJournalNotesJson: (() -> String)? = null,
    private val importJournalNotesJson: ((String) -> Int)? = null,
    private val pruneOrphanJournalNotes: ((Set<String>) -> Int)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + RuntimeStabilityGuard.safeCoroutineHandler)
    private val loopLock = Any()
    private var engineJob: Job? = null
    private var slowSyncJob: Job? = null
    private val recomputeMutex = Mutex()
    private val isBootstrapping = AtomicBoolean(false)
    private val isRefreshing = AtomicBoolean(false)
    @Volatile
    private var lastPreAlertAtMs: Long = 0L

    private val _snapshot = MutableStateFlow(EngineSnapshot())
    val snapshot: StateFlow<EngineSnapshot> = _snapshot.asStateFlow()

    val configFlow: Flow<EngineConfig> = settingsStore.configFlow

    val signalsFlow: Flow<List<TradingSignal>> =
        database.signalDao().observeSignals()
            .map { list -> list.map { it.toDomain() } }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    val auditLogsFlow: Flow<List<AuditLogItem>> =
        database.auditLogDao().observeLogs()
            .map { list -> list.map { it.toDomain() } }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    private var sRawHistory: MutableList<Double> = mutableListOf()
    private var lastConfirmedQuote: LiveQuote? = null
    private var lastEvaluatedM15BarTs: Long = 0L
    private var pendingRegime: MarketRegime? = null
    private var pendingRegimeStreak: Int = 0
    private var activeRegime: MarketRegime = MarketRegime.TRANSITION
    private var stableBarsAfterCooldown: Int = 0
    private var lastNotifiedConfluenceKey: String? = null
    private var lastConfluenceAlertAtMs: Long = 0L
    private var lastConfluenceAlertDir: SignalDirection? = null
    private var lastAutoCooldownTriggerMs: Long = 0L
    private var lastMilestoneTp1Key: String? = null
    private var lastMilestoneSlKey: String? = null
    private var lastMilestoneBeKey: String? = null
    private var lastStatusNotifMs: Long = 0L
    private var lastStatusStateKey: String = ""
    private var lastFeedStaleAlertMs: Long = 0L
    private val rollingSpreadSamples = ArrayDeque<Double>()
    private val rangingZDriftSamples = ArrayDeque<Double>()
    private val badTickFilter = BadTickFilter()
    private val entryEquityMap = LinkedHashMap<String, Double>()
    private val appliedPnlMap = LinkedHashMap<String, Double>()
    private var lastEngineEvalAtMs = 0L
    private var lastEngineEvalMid = 0.0
    private var lastEngineEvalBarTs = 0L
    private var lastSourceSwitchMs: Long = 0L
    private var lastSourceSwitchNote: String? = null
    private val researchShadowState = ZuhriShadowCoordinator.ResearchShadowState()
    private var lastNotifiedResearchKey: String? = null
    private var lastNotifiedMetaStrongKey: String? = null
    private var lastMetaStrongAlertAtMs: Long = 0L
    private var lastMetaStrongDir: com.example.core.ApexDirection? = null
    private var lastMetaEdgeSignal: com.example.core.AurumMetaSignal? = null
    private var lastMetaEdgeKey: String = ""
    private var lastMetaEdgeEvalMs: Long = 0L
    private val deviationTracker = com.example.core.OrthogonalDeviationTracker()
    private var lastEngineEvalBasisOffset = 0.0
    private var lastEngineEvalMacroTs = 0L
    @Volatile
    private var lastHeartbeatRecordMs: Long = 0L
    @Volatile
    private var lastEngineLoopPulseMs: Long = 0L
    @Volatile
    private var lastSlowSyncPulseMs: Long = 0L
    @Volatile
    private var lastMaintenanceRunMs: Long = 0L
    @Volatile
    private var lastH1CachePersistMs: Long = 0L
    @Volatile
    private var lastM15CachePersistMs: Long = 0L

    @Volatile
    private var currentConfig: EngineConfig = EngineConfig()

    @Volatile
    var warmupM15Cache: List<Candle> = emptyList()
        private set

    @Volatile
    var warmupM15Source: FeedSource = FeedSource.YAHOO_GCF
        private set

    @Volatile
    var warmupH1Cache: List<Candle> = emptyList()
        private set

    @Volatile
    var warmupH1Source: FeedSource = FeedSource.YAHOO_GCF
        private set

    @Volatile
    private var lastWarmupFetchAttemptMs: Long = 0L

    private var cachedIndicators: ZuhriIndicatorPipeline.CachedIndicators? = null

    @Volatile
    var lastComputeDurationMs: Long = 0L
        private set

    @Volatile
    var indicatorCacheHits: Long = 0L
        private set

    @Volatile
    var indicatorCacheMisses: Long = 0L
        private set

    fun performanceTelemetry(): Triple<Long, Long, Long> =
        Triple(lastComputeDurationMs, indicatorCacheHits, indicatorCacheMisses)

    private val activeShadows = ArrayList<ShadowPositionRecord>()
    private val activeSoloShadows = LinkedHashMap<String, ShadowPositionRecord>()
    private var shadowWins = 0
    private var shadowLosses = 0
    private var shadowNetR = 0.0
    private var adaptiveStats: Map<String, EnginePerfStat> = AdaptiveWeightTracker.emptyMap()
    private var soloEngineStats: Map<String, EnginePerfStat> = AdaptiveWeightTracker.emptyMap()
    private var bocpdShadowState = ZuhriShadowCoordinator.BocpdShadowState()
    private var tournamentLiveState = com.example.core.TournamentLiveState()
    private val beProtectedKeys = mutableSetOf<String>()
    private var lastAutoResolveCheckMs = 0L

    @Volatile
    private var lastOhlcvSyncMs = 0L
    @Volatile
    private var lastMacroSyncMs = 0L
    @Volatile
    private var lastCalendarSyncMs = 0L
    private var lastCalendarSuccessMs = 0L

    private val initJob: Job

    init {
        scope.launch {
            settingsStore.configFlow.collect { cfg ->
                currentConfig = cfg
                AppHealthMonitor.setServiceEnabledMirror(cfg.serviceEnabled)
            }
        }
        initJob = scope.launch {
            try {
                // Parse multi-MB warmup JSON caches on IO before locking recomputeMutex (self-heal if corrupt)
                runCatching { loadWarmupCachesFromDisk() }.onFailure { t ->
                    AppHealthMonitor.recordCrash(t, "ZuhriRepository.warmupCache")
                    cacheDir?.let { dir ->
                        listOf(
                            "warmup_m15_cache.json",
                            "warmup_m15_cache.source",
                            "warmup_h1_cache.json",
                            "warmup_h1_cache.source"
                        ).forEach { name -> runCatching { File(dir, name).delete() } }
                    }
                }
                recomputeMutex.withLock {
                    runCatching { loadVaultHistoryLocked() }.onFailure { t ->
                        AppHealthMonitor.recordCrash(t, "ZuhriRepository.vaultHistory")
                    }
                    val (w, l, r) = runCatching { settingsStore.loadShadowStats() }.getOrDefault(Triple(0, 0, 0.0))
                    shadowWins = w
                    shadowLosses = l
                    shadowNetR = r
                    val weightsJson = runCatching { settingsStore.loadAdaptiveWeightsJson() }.getOrNull()
                    val loadedWeights = AdaptiveWeightTracker.deserialize(weightsJson)
                    if (loadedWeights.isNotEmpty()) {
                        adaptiveStats = loadedWeights
                    }
                    val soloJson = runCatching { settingsStore.loadSoloEngineStatsJson() }.getOrNull()
                    val loadedSolo = AdaptiveWeightTracker.deserialize(soloJson)
                    if (loadedSolo.isNotEmpty()) {
                        soloEngineStats = loadedSolo
                    }
                    val bocpdJson = runCatching { settingsStore.loadBocpdShadowStateJson() }.getOrNull()
                    bocpdShadowState = ZuhriShadowCoordinator.decodeBocpdShadowState(bocpdJson)
                    val tournamentJson = runCatching { settingsStore.loadTournamentStateJson() }.getOrNull()
                    tournamentLiveState = com.example.core.QuantTournamentEngine.decodeLiveState(tournamentJson)
                    val loadedBe = runCatching { settingsStore.loadBeProtectedKeys() }.getOrDefault(emptySet())
                    beProtectedKeys.clear()
                    beProtectedKeys.addAll(loadedBe)

                    val runtime = RuntimeStateCodec.decode(runCatching { settingsStore.loadRuntimeStateJson() }.getOrNull())
                    activeShadows.clear()
                    activeShadows.addAll(runtime.activeShadows)
                    activeSoloShadows.clear()
                    activeSoloShadows.putAll(runtime.activeSoloShadows)
                    lastNotifiedConfluenceKey = runtime.lastNotifiedConfluenceKey
                    lastConfluenceAlertAtMs = runtime.lastConfluenceAlertAtMs
                    lastConfluenceAlertDir = runtime.lastConfluenceAlertDir
                    lastMilestoneTp1Key = runtime.lastMilestoneTp1Key
                    lastMilestoneSlKey = runtime.lastMilestoneSlKey
                    lastMilestoneBeKey = runtime.lastMilestoneBeKey
                    replaceSpreadSamples(runtime.rollingSpreads)
                    rangingZDriftSamples.clear()
                    runtime.rangingZDrifts.forEach { rangingZDriftSamples.addLast(it) }
                    entryEquityMap.clear()
                    entryEquityMap.putAll(runtime.entryEquityMap)
                    appliedPnlMap.clear()
                    appliedPnlMap.putAll(runtime.appliedPnlMap)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppHealthMonitor.recordCrash(t, "ZuhriRepository.init")
                _snapshot.update { it.copy(lastError = "Init cache terganggu: ${t.message ?: t::class.java.simpleName}") }
            }
        }
    }

    private fun replaceSpreadSamples(samples: List<Double>) {
        synchronized(rollingSpreadSamples) {
            rollingSpreadSamples.clear()
            samples.forEach { rollingSpreadSamples.addLast(it) }
        }
    }

    private fun readSpreadMeta(): Pair<Int, Long> = synchronized(rollingSpreadSamples) {
        rollingSpreadSamples.size to (rollingSpreadSamples.lastOrNull() ?: 0.0).toRawBits()
    }

    private fun snapshotSpreadSamples(): List<Double> = synchronized(rollingSpreadSamples) {
        rollingSpreadSamples.toList()
    }

    private suspend fun persistRuntimeStateLocked() {
        val spreads = snapshotSpreadSamples()
        val encoded = RuntimeStateCodec.encode(
            PersistedRuntimeState(
                activeShadows = activeShadows.toList(),
                lastNotifiedConfluenceKey = lastNotifiedConfluenceKey,
                lastConfluenceAlertAtMs = lastConfluenceAlertAtMs,
                lastConfluenceAlertDir = lastConfluenceAlertDir,
                lastMilestoneTp1Key = lastMilestoneTp1Key,
                lastMilestoneSlKey = lastMilestoneSlKey,
                lastMilestoneBeKey = lastMilestoneBeKey,
                rollingSpreads = spreads,
                rangingZDrifts = rangingZDriftSamples.toList(),
                entryEquityMap = entryEquityMap.toMap(),
                appliedPnlMap = appliedPnlMap.toMap(),
                activeSoloShadows = activeSoloShadows.toMap()
            )
        )
        runCatching { settingsStore.saveRuntimeStateJson(encoded) }
    }

    fun startEngineLoop() = synchronized(loopLock) {
        if (engineJob?.isActive == true && slowSyncJob?.isActive == true) return@synchronized
        stopEngineLoopLocked()

        engineJob = scope.launch {
            initJob.join()
            logAudit("INFO", "Engine 24/5 Aktif", "Loop harga live terpisah dari sync OHLCV/Makro (anti-lag).")
            scope.launch { refreshAllNow() }

            while (isActive) {
                val now = System.currentTimeMillis()
                val session = MarketSessionClock.currentSession(now)
                val inForeground = RuntimeStabilityGuard.isAppInForeground
                val pollMs = if (session == MarketSession.WEEKEND_STANDBY) {
                    if (inForeground) 30_000L else 60_000L
                } else {
                    effectivePollIntervalSec(currentConfig) * 1000L
                }

                try {
                    lastEngineLoopPulseMs = now
                    if (now - lastHeartbeatRecordMs >= 5 * 60_000L) {
                        lastHeartbeatRecordMs = now
                        AppHealthMonitor.recordHeartbeat(now)
                    }
                    settingsStore.checkAndRollDailyKey(MarketSessionClock.nyDayKey(now))
                    if (!isRefreshing.get()) {
                        tickQuote()
                        recomputeEngineState(System.currentTimeMillis())
                    }
                    lastEngineLoopPulseMs = System.currentTimeMillis()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _snapshot.update { it.copy(lastError = e.message ?: "Gangguan feed harga") }
                }

                val jitterFactor = java.util.concurrent.ThreadLocalRandom.current().nextDouble(0.85, 1.15)
                delay((pollMs * jitterFactor).toLong().coerceAtLeast(5_000L))
            }
        }

        slowSyncJob = scope.launch {
            initJob.join()
            delay(4_000L)
            while (isActive) {
                val now = System.currentTimeMillis()
                lastSlowSyncPulseMs = now
                val session = MarketSessionClock.currentSession(now)
                try {
                    val ohlcvInterval = if (session == MarketSession.WEEKEND_STANDBY) 300_000L else 60_000L
                    if (now - lastOhlcvSyncMs >= ohlcvInterval) {
                        refreshOhlcv()
                    }
                    if (now - lastMacroSyncMs >= 120_000L) {
                        refreshMacro()
                    }
                    if (now - lastCalendarSyncMs >= 15 * 60_000L) {
                        refreshCalendar()
                    }
                    val needsWarmup = recomputeMutex.withLock {
                        sRawHistory.size < ZfCoreEngine.MIN_WARMUP_SESSIONS
                    }
                    if (needsWarmup ||
                        ((warmupM15Cache.size < 100 || warmupH1Cache.size < 250) && now - lastWarmupFetchAttemptMs >= 10 * 60_000L)
                    ) {
                        bootstrapWarmupVault()
                    }
                    runLongevityMaintenanceIfNeeded(now)
                    lastSlowSyncPulseMs = System.currentTimeMillis()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _snapshot.update { it.copy(lastError = e.message ?: "Gangguan sinkronisasi candle") }
                }
                delay(15_000L)
            }
        }
    }

    fun stopEngineLoop() = synchronized(loopLock) {
        stopEngineLoopLocked()
    }

    private fun stopEngineLoopLocked() {
        engineJob?.cancel()
        engineJob = null
        slowSyncJob?.cancel()
        slowSyncJob = null
    }

    fun onNetworkReconnected() {
        marketClient.resetBackoff()
        scope.launch {
            refreshAllNow()
        }
    }

    /**
     * Called by AlarmManager watchdog wakeups to recover loops stalled by Doze
     * and guarantee a fresh quote/bar check so signals are never missed during sleep.
     */
    fun triggerWatchdogTick() {
        val now = System.currentTimeMillis()
        val staleGapMs = now - lastEngineLoopPulseMs
        val slowStale = lastSlowSyncPulseMs > 0L && (now - lastSlowSyncPulseMs) >= 6L * 60_000L
        val needsImmediateRefresh = lastEngineLoopPulseMs == 0L || staleGapMs >= 25_000L || slowStale
        if (staleGapMs >= 5L * 60_000L) {
            marketClient.resetBackoff()
        }
        startEngineLoop()
        if (needsImmediateRefresh) {
            scope.launch {
                refreshAllNow()
            }
        }
    }

    suspend fun refreshAllNow() {
        if (!isRefreshing.compareAndSet(false, true)) return
        initJob.join()
        marketClient.resetBackoff()
        _snapshot.update { it.copy(isSyncing = true, lastError = null) }
        try {
            withTimeoutOrNull(18_000L) {
                coroutineScope {
                    val qDef = async {
                        tickQuote()
                        // Show live quote/verdict immediately without waiting for slower feeds
                        recomputeEngineState(System.currentTimeMillis())
                    }
                    val cDef = async { refreshOhlcv() }
                    val mDef = async { refreshMacro() }
                    val calDef = async { refreshCalendar() }
                    qDef.await()
                    cDef.await()
                    mDef.await()
                    calDef.await()
                }
            }
            recoverM15WarmupToYahooIfMixed()
            recomputeEngineState(System.currentTimeMillis())
            val needsWarmup = recomputeMutex.withLock {
                sRawHistory.size < ZfCoreEngine.MIN_WARMUP_SESSIONS
            }
            if (needsWarmup || warmupM15Cache.size < 100 || warmupH1Cache.size < 250) {
                // Run heavy 60d/1y warmup download & SHA-256 seeding in background so spinner stops immediately
                scope.launch { bootstrapWarmupVault() }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _snapshot.update { it.copy(lastError = e.message ?: "Gagal menyegarkan data live") }
        } finally {
            isRefreshing.set(false)
            _snapshot.update { it.copy(isSyncing = false) }
        }
    }

    private suspend fun loadVaultHistoryLocked() = withContext(Dispatchers.IO) {
        val rows = database.sessionSnapshotDao().getAllAscending()
        if (rows.isNotEmpty()) {
            val loaded = rows.map { it.sRaw }.takeLast(1200).toMutableList()
            val lastChecksum = rows.last().checksum
            val loadedCount = recomputeMutex.withLock {
                sRawHistory = loaded
                sRawHistory.size
            }
            _snapshot.update {
                it.copy(
                    vaultSessionsCount = loadedCount,
                    vaultChecksum = lastChecksum
                )
            }
        }
    }

    private suspend fun recoverM15WarmupToYahooIfMixed() {
        val snapshot = _snapshot.value
        val hasYahooSecondaryTimeframe =
            (snapshot.candlesM5.isNotEmpty() && snapshot.ohlcvM5Source == FeedSource.YAHOO_GCF) ||
                (snapshot.candlesH1.isNotEmpty() && snapshot.ohlcvH1Source == FeedSource.YAHOO_GCF)
        val needsRecovery =
            snapshot.ohlcvSource == FeedSource.BINANCE_PAXG ||
                (warmupM15Cache.size >= 100 && warmupM15Source == FeedSource.BINANCE_PAXG)
        if (!hasYahooSecondaryTimeframe || !needsRecovery) return

        val yahoo = marketClient.fetchYahooWarmupHistoryWithSource(force = true)
        val history = yahoo?.first.orEmpty()
        if (yahoo?.second != FeedSource.YAHOO_GCF || history.size < 100) {
            logAudit(
                "GATE",
                "Pemulihan Cache M15 Yahoo Gagal",
                "M15 masih PAXG/cache proxy sementara timeframe lain GC=F; warmup Yahoo GC=F belum menghasilkan 100 bar tertutup."
            )
            return
        }

        val previous = _snapshot.value
        if (previous.ohlcvSource == FeedSource.BINANCE_PAXG) {
            lastSourceSwitchMs = System.currentTimeMillis()
            lastSourceSwitchNote = "Pemulihan OHLCV M15 PAXG → GC=F (jeda 60 dtk)."
            logAudit("GATE", "Sumber M15 Pulih ke GC=F", lastSourceSwitchNote ?: "")
        }
        warmupM15Cache = history
        warmupM15Source = FeedSource.YAHOO_GCF
        ZuhriRepositoryHelpers.saveWarmupCacheToDisk(cacheDir, "warmup_m15_cache.json", history)
        ZuhriRepositoryHelpers.writeCacheSourceSidecar(cacheDir, "warmup_m15_cache.source", FeedSource.YAHOO_GCF)
        _snapshot.update { current ->
            if (current.ohlcvSource == FeedSource.BINANCE_PAXG) {
                current.copy(
                    candlesM15 = history.takeLast(300),
                    ohlcvSource = FeedSource.YAHOO_GCF,
                    sourceSwitchedNote = lastSourceSwitchNote,
                    lastError = null
                )
            } else {
                current
            }
        }
    }

    private suspend fun loadWarmupCachesFromDisk() = withContext(Dispatchers.IO) {
        val dir = cacheDir ?: return@withContext
        val m15 = ZuhriRepositoryHelpers.readCandlesJson(File(dir, "warmup_m15_cache.json"))
        val m15Src = if (m15.size >= 100) {
            ZuhriRepositoryHelpers.readCacheSourceSidecar(File(dir, "warmup_m15_cache.source"))
        } else null
        if (m15Src != null) {
            warmupM15Cache = m15
            warmupM15Source = m15Src
        }
        val h1 = ZuhriRepositoryHelpers.readCandlesJson(File(dir, "warmup_h1_cache.json"))
        val h1Src = if (h1.size >= 40) {
            ZuhriRepositoryHelpers.readCacheSourceSidecar(File(dir, "warmup_h1_cache.source"))
        } else null
        if (h1Src != null) {
            warmupH1Cache = h1
            warmupH1Source = h1Src
        }
        if (m15Src != null || h1Src != null) {
            _snapshot.update { curr ->
                curr.copy(
                    candlesM15 = if (curr.candlesM15.isEmpty() && m15Src != null) m15.takeLast(300) else curr.candlesM15,
                    ohlcvSource = if (curr.candlesM15.isEmpty() && m15Src != null) m15Src else curr.ohlcvSource,
                    candlesH1 = if (curr.candlesH1.isEmpty() && h1Src != null) h1.takeLast(300) else curr.candlesH1,
                    ohlcvH1Source = if (curr.candlesH1.isEmpty() && h1Src != null) h1Src else curr.ohlcvH1Source
                )
            }
        }
    }

    private suspend fun bootstrapWarmupVault() {
        if (!isBootstrapping.compareAndSet(false, true)) return
        lastWarmupFetchAttemptMs = System.currentTimeMillis()
        try {
            val (m15Result, h1Result) = coroutineScope {
                val m15Def = async { marketClient.fetchWarmupHistoryWithSource() }
                val h1Def = async {
                    if (warmupH1Cache.size < 250) {
                        marketClient.fetchWarmupH1HistoryWithSource()
                    } else {
                        warmupH1Cache to warmupH1Source
                    }
                }
                m15Def.await() to h1Def.await()
            }
            val keepExistingYahooM15 =
                warmupM15Cache.size >= 100 &&
                    warmupM15Source == FeedSource.YAHOO_GCF &&
                    m15Result?.second != FeedSource.YAHOO_GCF
            val history = if (keepExistingYahooM15) warmupM15Cache else m15Result?.first.orEmpty()
            val m15FetchedSource = if (keepExistingYahooM15) {
                FeedSource.YAHOO_GCF
            } else {
                m15Result?.second ?: FeedSource.YAHOO_GCF
            }
            val h1History = h1Result?.first.orEmpty()
            val h1FetchedSource = h1Result?.second ?: FeedSource.YAHOO_GCF
            if (h1History.size >= 40) {
                warmupH1Cache = h1History
                warmupH1Source = h1FetchedSource
                ZuhriRepositoryHelpers.saveWarmupCacheToDisk(cacheDir, "warmup_h1_cache.json", h1History)
                ZuhriRepositoryHelpers.writeCacheSourceSidecar(cacheDir, "warmup_h1_cache.source", h1FetchedSource)
            }
            if (history.size < 40) return
            if (history.size >= 100) {
                warmupM15Cache = history
                warmupM15Source = m15FetchedSource
                ZuhriRepositoryHelpers.saveWarmupCacheToDisk(cacheDir, "warmup_m15_cache.json", history)
                ZuhriRepositoryHelpers.writeCacheSourceSidecar(cacheDir, "warmup_m15_cache.source", m15FetchedSource)
            }

            val needVaultSeed = recomputeMutex.withLock {
                sRawHistory.size < ZfCoreEngine.MIN_WARMUP_SESSIONS
            }
            if (!needVaultSeed) return

            val vwapSeries = Indicators.sessionVwapSeries(history)
            val entities = ArrayList<SessionSnapshotEntity>(history.size)
            val computedSRaws = ArrayList<Double>(history.size)

            val startIdx = max(20, history.size - 400)
            for (i in startIdx until history.size) {
                val c = history[i]
                val window = history.subList(max(0, i - 25), i + 1)
                val atr = max(Indicators.wilderAtr(window, 14), 0.5)
                val vwap = vwapSeries[i]
                val zDrift = (c.close - vwap) / atr
                val medVol = Indicators.medianVolumeSameHour(window, c.timestampMs, 20)
                val safeVol = if (c.volume > 0.0) c.volume else max(medVol, 1.0)
                val vRatio = safeVol / max(medVol, 1.0)
                val sRaw = ZfCoreEngine.computeSRawValue(zDrift, vRatio)
                val adx = Indicators.wilderAdx(window, 14)
                val er = Indicators.kaufmanEr(window.map { it.close }, 14)
                val regime = ZfCoreEngine.classifyRegime2x2(adx, er)
                val payload = "${c.timestampMs}|${String.format(Locale.US, "%.2f", c.close)}|${String.format(Locale.US, "%.4f", sRaw)}"
                val checksum = Indicators.sha256Short(payload)

                computedSRaws.add(sRaw)
                entities.add(
                    SessionSnapshotEntity(
                        barTimestampMs = c.timestampMs,
                        closePrice = c.close,
                        atrM15 = atr,
                        sRaw = sRaw,
                        zDrift = zDrift,
                        vRatio = vRatio,
                        spreadEstimate = 0.25,
                        regime = regime.name,
                        checksum = checksum
                    )
                )
            }

            withContext(Dispatchers.IO) {
                database.sessionSnapshotDao().upsertAll(entities)
                database.sessionSnapshotDao().pruneOldest()
            }
            recomputeMutex.withLock {
                sRawHistory = computedSRaws.takeLast(1200).toMutableList()
            }
            _snapshot.update {
                it.copy(
                    vaultSessionsCount = entities.size,
                    vaultChecksum = entities.lastOrNull()?.checksum ?: "-"
                )
            }
            logAudit(
                "INFO",
                "Warmup Archival Vault Selesai",
                "Memuat ${entities.size} snapshot historis COMEX GC=F (checksum ${entities.lastOrNull()?.checksum ?: "-"})."
            )
        } finally {
            isBootstrapping.set(false)
        }
    }

    private suspend fun tickQuote() {
        val currentSpreadRef = _snapshot.value.indicators.medianSpreadSameHour.coerceIn(0.15, 1.0)
        val fetched = marketClient.fetchLiveQuote(currentSpreadRef) ?: run {
            val detail = marketClient.lastQuoteErrorSummary()
            if (!detail.isNullOrBlank()) {
                _snapshot.update { it.copy(lastError = "Feed offline: $detail") }
            }
            return
        }

        val prev = lastConfirmedQuote
        val atrM5 = _snapshot.value.indicators.atrM5
        if (!badTickFilter.evaluate(fetched, prev, atrM5)) {
            val jump = if (prev != null) abs(fetched.mid - prev.mid) else 0.0
            logAudit("GATE", "Bad-Tick Dikarantina", "Lompatan harga $${String.format(Locale.US, "%.2f", jump)} > 4.5×ATR_M5 menunggu konfirmasi tick ke-2.")
            return
        }

        if (!fetched.isEstimatedSpread && fetched.spreadPrice in 0.01..5.0) {
            synchronized(rollingSpreadSamples) {
                rollingSpreadSamples.addLast(fetched.spreadPrice)
                while (rollingSpreadSamples.size > 120) rollingSpreadSamples.removeFirst()
            }
        }

        if (badTickFilter.lastSourceSwitched) {
            lastSourceSwitchMs = System.currentTimeMillis()
            lastSourceSwitchNote = "Perpindahan quote ${badTickFilter.previousSource?.shortLabel ?: "-"} → ${fetched.source.shortLabel} (jeda pengamanan 60 dtk)."
            logAudit("GATE", "Sumber Quote Berpindah", lastSourceSwitchNote ?: "")
        }

        lastConfirmedQuote = fetched
        _snapshot.update {
            it.copy(
                prevMidPrice = prev?.mid ?: fetched.mid,
                quote = fetched,
                ntpDriftMs = marketClient.lastClockDriftMs,
                hasClockSync = marketClient.hasClockSync,
                sourceSwitchedNote = lastSourceSwitchNote,
                lastError = null
            )
        }
    }

    private suspend fun refreshOhlcv() = coroutineScope {
        val m5Def = async { marketClient.fetchGoldCandles(ChartTimeframe.M5) }
        val m15Def = async { delay(200L); marketClient.fetchGoldCandles(ChartTimeframe.M15) }
        val h1Def = async { delay(400L); marketClient.fetchGoldCandles(ChartTimeframe.H1) }
        val m5Res = m5Def.await()
        val m15Res = m15Def.await()
        val h1Res = h1Def.await()
        val prevSnap = _snapshot.value

        fun acceptNonRegressing(incoming: List<Candle>?, cached: List<Candle>): List<Candle>? {
            if (incoming.isNullOrEmpty()) return null
            val cachedLastTs = cached.lastOrNull()?.timestampMs ?: 0L
            val incomingLastTs = incoming.last().timestampMs
            return if (cachedLastTs > 0L && incomingLastTs < cachedLastTs) null else incoming
        }

        val acceptedM5 = acceptNonRegressing(m5Res?.first, prevSnap.candlesM5)
        val acceptedM15 = acceptNonRegressing(m15Res?.first, prevSnap.candlesM15)
        val acceptedH1 = acceptNonRegressing(h1Res?.first, prevSnap.candlesH1)
        val anyAccepted = acceptedM5 != null || acceptedM15 != null || acceptedH1 != null

        val newM5Source = (if (acceptedM5 != null) m5Res?.second else null) ?: prevSnap.ohlcvM5Source
        val newM15Source = (if (acceptedM15 != null) m15Res?.second else null) ?: prevSnap.ohlcvSource
        val newH1Source = (if (acceptedH1 != null) h1Res?.second else null) ?: prevSnap.ohlcvH1Source

        val ohlcvSwitched = (prevSnap.candlesM15.isNotEmpty() && acceptedM15 != null && newM15Source != prevSnap.ohlcvSource) ||
            (prevSnap.candlesM5.isNotEmpty() && acceptedM5 != null && newM5Source != prevSnap.ohlcvM5Source) ||
            (prevSnap.candlesH1.isNotEmpty() && acceptedH1 != null && newH1Source != prevSnap.ohlcvH1Source)
        if (ohlcvSwitched) {
            lastSourceSwitchMs = System.currentTimeMillis()
            lastSourceSwitchNote = "Perpindahan OHLCV (M5:${newM5Source.shortLabel}/M15:${newM15Source.shortLabel}/H1:${newH1Source.shortLabel}, jeda 60 dtk)."
            logAudit("GATE", "Sumber OHLCV Berpindah", lastSourceSwitchNote ?: "")
        }

        if (anyAccepted) {
            lastOhlcvSyncMs = System.currentTimeMillis()
        }

        _snapshot.update { curr ->
            val hasCache = curr.candlesM5.isNotEmpty() || curr.candlesM15.isNotEmpty() || curr.candlesH1.isNotEmpty()
            curr.copy(
                candlesM5 = acceptedM5 ?: curr.candlesM5,
                candlesM15 = acceptedM15 ?: curr.candlesM15,
                candlesH1 = acceptedH1 ?: curr.candlesH1,
                ohlcvSource = newM15Source,
                ohlcvM5Source = newM5Source,
                ohlcvH1Source = newH1Source,
                sourceSwitchedNote = lastSourceSwitchNote,
                lastError = if (!anyAccepted) {
                    if (hasCache) "Feed OHLCV gagal/basi — memakai cache lokal" else "Feed OHLCV tidak tersedia — menunggu koneksi"
                } else curr.lastError
            )
        }
        // Keep 60-day warmup backtest caches fresh with incoming live M15 & H1 bars (throttled disk write)
        val nowPersist = System.currentTimeMillis()
        acceptedM15?.let { freshM15 ->
            if (warmupM15Cache.isNotEmpty()) {
                if (BasisCalibrator.shouldMergeWarmupCache(warmupM15Source, newM15Source)) {
                    val lastCachedM15 = warmupM15Cache.lastOrNull()
                    val lastFreshM15 = freshM15.lastOrNull()
                    val m15Changed = lastFreshM15 != null && (
                        warmupM15Cache.size < 150 ||
                            lastCachedM15 == null ||
                            lastFreshM15.timestampMs > lastCachedM15.timestampMs ||
                            lastFreshM15.close != lastCachedM15.close
                        )
                    if (m15Changed) {
                        val mergedM15 = if (
                            warmupM15Cache.size >= 150 &&
                            lastCachedM15 != null &&
                            lastFreshM15.timestampMs == lastCachedM15.timestampMs &&
                            (
                                freshM15.size == 1 ||
                                    (
                                        freshM15.size >= 2 &&
                                            freshM15[freshM15.lastIndex - 1].timestampMs == warmupM15Cache[warmupM15Cache.lastIndex - 1].timestampMs &&
                                            freshM15[freshM15.lastIndex - 1].close == warmupM15Cache[warmupM15Cache.lastIndex - 1].close
                                        )
                                )
                        ) {
                            warmupM15Cache.toMutableList().apply { this[lastIndex] = lastFreshM15 }
                        } else {
                            (warmupM15Cache + freshM15)
                                .associateBy { it.timestampMs }
                                .values
                                .sortedBy { it.timestampMs }
                                .takeLast(2500)
                        }
                        warmupM15Cache = mergedM15
                        if (nowPersist - lastM15CachePersistMs >= 30L * 60_000L) {
                            lastM15CachePersistMs = nowPersist
                            ZuhriRepositoryHelpers.saveWarmupCacheToDisk(cacheDir, "warmup_m15_cache.json", mergedM15)
                            ZuhriRepositoryHelpers.writeCacheSourceSidecar(cacheDir, "warmup_m15_cache.source", warmupM15Source)
                        }
                    }
                } else if (nowPersist - lastM15CachePersistMs >= 10L * 60_000L) {
                    lastM15CachePersistMs = nowPersist
                    logAudit(
                        "GATE",
                        "Cache M15 Tidak Dicampur",
                        "Menolak gabung ${newM15Source.shortLabel} ke cache warmup ${warmupM15Source.shortLabel} agar skala harga tetap bersih."
                    )
                }
            }
        }
        acceptedH1?.let { freshH1 ->
            if (warmupH1Cache.isNotEmpty()) {
                if (BasisCalibrator.shouldMergeWarmupCache(warmupH1Source, newH1Source)) {
                    val lastCachedH1 = warmupH1Cache.lastOrNull()
                    val lastFreshH1 = freshH1.lastOrNull()
                    val h1Changed = lastFreshH1 != null && (
                        warmupH1Cache.size < 250 ||
                            lastCachedH1 == null ||
                            lastFreshH1.timestampMs > lastCachedH1.timestampMs ||
                            lastFreshH1.close != lastCachedH1.close
                        )
                    if (h1Changed) {
                        val mergedH1 = if (
                            warmupH1Cache.size >= 250 &&
                            lastCachedH1 != null &&
                            lastFreshH1.timestampMs == lastCachedH1.timestampMs &&
                            (
                                freshH1.size == 1 ||
                                    (
                                        freshH1.size >= 2 &&
                                            freshH1[freshH1.lastIndex - 1].timestampMs == warmupH1Cache[warmupH1Cache.lastIndex - 1].timestampMs &&
                                            freshH1[freshH1.lastIndex - 1].close == warmupH1Cache[warmupH1Cache.lastIndex - 1].close
                                        )
                                )
                        ) {
                            warmupH1Cache.toMutableList().apply { this[lastIndex] = lastFreshH1 }
                        } else {
                            (warmupH1Cache + freshH1)
                                .associateBy { it.timestampMs }
                                .values
                                .sortedBy { it.timestampMs }
                                .takeLast(6000)
                        }
                        warmupH1Cache = mergedH1
                        if (nowPersist - lastH1CachePersistMs >= 30L * 60_000L) {
                            lastH1CachePersistMs = nowPersist
                            ZuhriRepositoryHelpers.saveWarmupCacheToDisk(cacheDir, "warmup_h1_cache.json", mergedH1)
                            ZuhriRepositoryHelpers.writeCacheSourceSidecar(cacheDir, "warmup_h1_cache.source", warmupH1Source)
                        }
                    }
                } else if (nowPersist - lastH1CachePersistMs >= 10L * 60_000L) {
                    lastH1CachePersistMs = nowPersist
                    logAudit(
                        "GATE",
                        "Cache H1 Tidak Dicampur",
                        "Menolak gabung ${newH1Source.shortLabel} ke cache warmup ${warmupH1Source.shortLabel} agar skala harga tetap bersih."
                    )
                }
            }
        }
    }

    private suspend fun refreshMacro() = coroutineScope {
        val dxyDef = async { marketClient.fetchYahooSymbol("DX-Y.NYB", "15m", "2d") }
        val xagDef = async { marketClient.fetchYahooSymbol("SI=F", "15m", "1d") }
        val tnxDef = async { marketClient.fetchYahooSymbol("^TNX", "1h", "5d") }
        val dxy = dxyDef.await()
        val xag = xagDef.await()
        val tnx = tnxDef.await()
        val anyFresh = dxy != null || xag != null || tnx != null
        val syncMs = System.currentTimeMillis()
        lastMacroSyncMs = syncMs

        _snapshot.update { curr ->
            val dxyCandles = dxy?.second?.second ?: curr.macro.dxyCandles
            curr.copy(
                macro = MacroSnapshot(
                    dxyPrice = dxy?.first ?: curr.macro.dxyPrice,
                    dxyChangePct = dxy?.second?.first ?: curr.macro.dxyChangePct,
                    dxyCandles = dxyCandles,
                    xagPrice = xag?.first ?: curr.macro.xagPrice,
                    xagChangePct = xag?.second?.first ?: curr.macro.xagChangePct,
                    us10yYield = tnx?.first ?: curr.macro.us10yYield,
                    us10yChangePct = tnx?.second?.first ?: curr.macro.us10yChangePct,
                    smtDivergence = curr.macro.smtDivergence,
                    updatedAtMs = if (anyFresh) syncMs else curr.macro.updatedAtMs
                )
            )
        }
    }

    private suspend fun refreshCalendar() {
        var events = marketClient.fetchEconomicCalendar()
        if (events.isEmpty()) {
            delay(1_200L)
            events = marketClient.fetchEconomicCalendar()
        }
        val now = System.currentTimeMillis()
        lastCalendarSyncMs = now
        if (events.isNotEmpty()) {
            lastCalendarSuccessMs = now
            val status = MarketGuards.evaluateCalendarStatus(events, lastCalendarSuccessMs, now)
            _snapshot.update { it.copy(economicEvents = events, calendarUpdatedAtMs = lastCalendarSuccessMs, calendarStatus = status) }
        } else {
            val currEvents = _snapshot.value.economicEvents
            val status = MarketGuards.evaluateCalendarStatus(currEvents, lastCalendarSuccessMs, now)
            // grace 6 jam saat cache jadwal masih tersedia agar blip jaringan tidak mengunci sinyal
            val effectiveStatus = if (
                currEvents.isNotEmpty() &&
                lastCalendarSuccessMs > 0L &&
                (now - lastCalendarSuccessMs) <= 6L * 60L * 60_000L
            ) {
                MarketGuards.CalendarStatus.FRESH
            } else {
                status
            }
            _snapshot.update { it.copy(calendarStatus = effectiveStatus) }
        }
    }

    suspend fun refreshCalendarNow() {
        refreshCalendar()
        recomputeEngineState(System.currentTimeMillis())
    }

    private suspend fun handleConfirmedRegimeShift(
        previous: MarketRegime,
        next: MarketRegime,
        adx14: Double,
        er14: Double,
        nowMs: Long,
        config: EngineConfig
    ) {
        if (previous == next) return
        logAudit(
            "INFO",
            "Rezim Berubah: ${previous.shortLabel} → ${next.shortLabel}",
            String.format(Locale.US, "ADX14 %.1f · ER14 %.2f (histeresis terkonfirmasi)", adx14, er14)
        )
        if (previous == MarketRegime.TRANSITION) return
        val quietNow = config.quietHoursEnabled && MarketSessionClock.isWithinQuietHoursWib(
            nowMs,
            config.quietStartHourWib,
            config.quietEndHourWib
        )
        if (!quietNow && config.notifyOnRegimeShift) {
            notifier.notifyRegimeShift(previous.shortLabel, next.shortLabel, adx14, er14)
        }
        if (!quietNow && config.voiceOnRegimeShift) {
            notifier.speakRegimeShift(previous.shortLabel, next.shortLabel)
        }
    }

    private suspend fun recomputeEngineState(nowMs: Long) {
        initJob.join()
        recomputeMutex.withLock {
            val computeStartNs = System.nanoTime()
            val curr = _snapshot.value
            val quote = curr.quote
            val m5 = curr.candlesM5
            val m15 = curr.candlesM15
            val h1 = curr.candlesH1
            val config = currentConfig

            val session = MarketSessionClock.currentSession(nowMs)

            // Calibrate each timeframe onto live Spot XAUUSD without mixing GC=F offset into PAXG candles
            val m15Source = curr.ohlcvSource
            val m5Source = curr.ohlcvM5Source
            val h1Source = curr.ohlcvH1Source
            val calM15 = BasisCalibrator.alignToSpot(m15, quote)
            val alignedM15 = calM15.candles
            val alignedM5 = BasisCalibrator.alignTimeframeForSource(
                candles = m5,
                timeframeSource = m5Source,
                anchorSource = m15Source,
                anchorOffsetUsd = calM15.offsetUsd,
                anchorWasSkippedAnomaly = calM15.wasSkippedAnomaly,
                spotQuote = quote,
                anchorHasCandles = m15.isNotEmpty()
            )
            val alignedH1 = BasisCalibrator.alignTimeframeForSource(
                candles = h1,
                timeframeSource = h1Source,
                anchorSource = m15Source,
                anchorOffsetUsd = calM15.offsetUsd,
                anchorWasSkippedAnomaly = calM15.wasSkippedAnomaly,
                spotQuote = quote,
                anchorHasCandles = m15.isNotEmpty()
            )

            // Evaluate structural triggers, ATR & volume ratio ONLY on closed bars (zero repainting / look-ahead)
            val closedM15 = BasisCalibrator.closedBarsOnly(alignedM15, 15L * 60_000L, nowMs)
            val evalM15 = closedM15
            val closedH1 = BasisCalibrator.closedBarsOnly(alignedH1, 60L * 60_000L, nowMs)
            val evalH1 = closedH1
            val closedM5 = BasisCalibrator.closedBarsOnly(alignedM5, 5L * 60_000L, nowMs)
            val evalM5 = closedM5

            val spreadMeta = readSpreadMeta()
            val indEval = ZuhriIndicatorPipeline.computeOrReuseIndicators(
                prevCached = cachedIndicators,
                evalM15 = evalM15,
                evalH1 = evalH1,
                alignedM5 = evalM5,
                calM15Candles = calM15.candles,
                quote = quote,
                offsetUsd = calM15.offsetUsd,
                spreadMeta = spreadMeta,
                spreadSampleList = snapshotSpreadSamples(),
                brokerPreset = config.brokerPreset,
                rangingZDriftSamples = rangingZDriftSamples.toList(),
                m5Source = m5Source,
                m15Source = m15Source,
                h1Source = h1Source
            )
            if (indEval.cacheHit) indicatorCacheHits++ else indicatorCacheMisses++
            val indBundle = indEval.bundle.also { cachedIndicators = it }

            val atrM5 = indBundle.atrM5
            val atrM15 = indBundle.atrM15
            val adx14 = indBundle.adx14
            val closesM15 = indBundle.closesM15
            val er14 = indBundle.er14
            val rsi14 = indBundle.rsi14
            val vwapSeries = indBundle.vwapSeries
            val vwap = if (indBundle.vwap > 0.0) indBundle.vwap else (quote?.mid ?: closesM15.lastOrNull() ?: 0.0)
            val ema50Htf = indBundle.ema50Htf
            val ema200Htf = indBundle.ema200Htf
            val htfBias = indBundle.htfBias
            val asianHigh = indBundle.asianHigh
            val asianLow = indBundle.asianLow
            val medVol = indBundle.medVol
            val currentVol = indBundle.currentVol
            val medSpread = indBundle.medSpread
            val dynamicRangingZ90 = indBundle.dynamicRangingZ90

            if (sRawHistory.size < ZfCoreEngine.MIN_WARMUP_SESSIONS && evalM15.size >= 60) {
                val seeded = ZuhriIndicatorPipeline.computeWarmupSRawSeed(evalM15, vwapSeries)
                if (seeded.isNotEmpty()) {
                    sRawHistory.clear()
                    sRawHistory.addAll(seeded)
                }
            }

            val indicators = ZuhriIndicatorPipeline.toSnapshot(indBundle, vwap)

            val pMarket = quote?.mid ?: closesM15.lastOrNull() ?: vwap
            val stress = ZfCoreEngine.computeStressMetrics(
                pMarket = pMarket,
                pAnchor = vwap,
                atrSetup = atrM15,
                vTick = currentVol,
                vMedianSameHour = medVol,
                sRawHistory = sRawHistory,
                recentSRawSeries = sRawHistory.takeLast(24)
            )

            val momentum = indBundle.momentum

            val rawRegime = ZfCoreEngine.classifyRegime2x2(adx14, er14)
            val lastBarTs = evalM15.lastOrNull()?.timestampMs ?: 0L
            val isNewM15Bar = lastBarTs > 0L && lastBarTs != lastEvaluatedM15BarTs

            if (isNewM15Bar) {
                lastEvaluatedM15BarTs = lastBarTs
                val prevRegime = activeRegime
                val nextHysteresis = ZfCoreEngine.stepRegimeHysteresis(
                    state = ZfCoreEngine.RegimeHysteresisState(
                        activeRegime = activeRegime,
                        pendingRegime = pendingRegime,
                        pendingStreak = pendingRegimeStreak
                    ),
                    rawRegime = rawRegime,
                    requiredBars = ZfCoreEngine.HYSTERESIS_BARS_REQUIRED
                )
                activeRegime = nextHysteresis.activeRegime
                pendingRegime = nextHysteresis.pendingRegime
                pendingRegimeStreak = nextHysteresis.pendingStreak
                if (activeRegime != prevRegime) {
                    handleConfirmedRegimeShift(prevRegime, activeRegime, adx14, er14, nowMs, config)
                }

                if (stress.sRaw.isFinite()) {
                    sRawHistory.add(stress.sRaw)
                    if (sRawHistory.size > 1200) {
                        sRawHistory.subList(0, sRawHistory.size - 1200).clear()
                    }
                    val payload = "$lastBarTs|${String.format(Locale.US, "%.2f", pMarket)}|${String.format(Locale.US, "%.4f", stress.sRaw)}"
                    val checksum = Indicators.sha256Short(payload)
                    withContext(Dispatchers.IO) {
                        database.sessionSnapshotDao().upsertAll(
                            listOf(
                                SessionSnapshotEntity(
                                    barTimestampMs = lastBarTs,
                                    closePrice = pMarket,
                                    atrM15 = atrM15,
                                    sRaw = stress.sRaw,
                                    zDrift = stress.zDrift,
                                    vRatio = stress.vRatio,
                                    spreadEstimate = quote?.spreadPrice ?: medSpread,
                                    regime = activeRegime.name,
                                    checksum = checksum
                                )
                            )
                        )
                        database.sessionSnapshotDao().pruneOldest()
                    }
                }

                if (activeRegime == MarketRegime.RANGING && stress.zDrift.isFinite()) {
                    rangingZDriftSamples.addLast(abs(stress.zDrift))
                    while (rangingZDriftSamples.size > 120) rangingZDriftSamples.removeFirst()
                }

                val effSpreadCheck = (quote?.spreadPrice ?: 0.0) + config.brokerSpreadOffsetUsd.coerceAtLeast(0.0)
                if (stress.sRaw < stress.p50 && effSpreadCheck <= 0.18 * atrM5) {
                    stableBarsAfterCooldown++
                } else {
                    stableBarsAfterCooldown = 0
                }
            }

            val newsSafety = MarketGuards.evaluateNewsSafety(
                events = curr.economicEvents,
                calendarUpdatedAtMs = lastCalendarSuccessMs,
                nowMs = nowMs
            )
            val upcomingHigh = newsSafety.nextEvent
            val minsToNews = newsSafety.minutesToEvent

            val staleSec = if (quote != null) {
                MarketGuards.computeEffectiveQuoteStaleSec(quote, nowMs)
            } else 99.0

            val sourceSwitchBlocked = lastSourceSwitchMs > 0L && (nowMs - lastSourceSwitchMs) in 0L until 60_000L
            val activeSourceSwitchNote = if (sourceSwitchBlocked) lastSourceSwitchNote else null
            val effectivePollSec = effectivePollIntervalSec(config)
            val maxStaleAllowedSec = max(ZfCoreEngine.maxAllowedStaleTickSec(effectivePollSec), 45.0)
            val dataQuality = MarketGuards.evaluateDataQuality(
                candlesM15 = evalM15,
                m5Source = m5Source,
                m15Source = m15Source,
                h1Source = h1Source,
                quote = quote,
                nowMs = nowMs,
                session = session,
                basisAnomalySkipped = calM15.wasSkippedAnomaly,
                basisRawOffsetUsd = calM15.rawOffsetUsd,
                ntpDriftMs = marketClient.lastClockDriftMs,
                hasClockSync = marketClient.hasClockSync,
                sourceSwitchedNote = activeSourceSwitchNote,
                sourceSwitchBlocked = sourceSwitchBlocked,
                maxQuoteAgeSec = max(MarketGuards.MAX_QUOTE_UPSTREAM_AGE_SEC, maxStaleAllowedSec),
                hasM5Data = m5.isNotEmpty(),
                hasH1Data = h1.isNotEmpty(),
                candlesH1 = evalH1,
                candlesM5 = evalM5
            )

            val effectiveSpread = (quote?.spreadPrice ?: 0.0) + config.brokerSpreadOffsetUsd.coerceAtLeast(0.0)
            val effectiveQuote = quote?.let { q ->
                if (config.brokerSpreadOffsetUsd > 0.0) {
                    q.copy(
                        bid = q.mid - effectiveSpread / 2.0,
                        ask = q.mid + effectiveSpread / 2.0,
                        spreadPrice = effectiveSpread
                    )
                } else q
            }

            val isWarmup = sRawHistory.size < ZfCoreEngine.MIN_WARMUP_SESSIONS
            val gate = ZfCoreEngine.evaluateExecutionGate(
                spreadPrice = effectiveSpread,
                atrM5 = atrM5,
                medianSpreadSameHour = medSpread,
                session = session,
                minutesToHighImpactNews = minsToNews,
                staleTickSec = staleSec,
                ntpDriftMs = marketClient.lastClockDriftMs,
                stress = stress,
                isWarmup = isWarmup,
                pollingIntervalSec = effectivePollSec,
                calendarStatus = newsSafety.status,
                hasClockSync = marketClient.hasClockSync,
                dataQualityReasons = dataQuality.blockingReasons
            )

            val ddLockReason = ZfCoreEngine.checkDrawdownLock(config)
            val inCooldown = config.cooldownUntilMs > nowMs
            val systemState = when {
                config.manualHaltLocked || ddLockReason != null -> SystemState.HALTED_LOCK
                inCooldown -> SystemState.COOLDOWN
                session == MarketSession.WEEKEND_STANDBY -> SystemState.WEEKEND_STANDBY
                stress.tier == StressTier.FRACTURE && !isWarmup -> {
                    val cooldownGapElapsed = config.cooldownUntilMs <= 0L || (nowMs - config.cooldownUntilMs) >= 60_000L
                    if (!inCooldown && cooldownGapElapsed && nowMs - lastAutoCooldownTriggerMs >= 60_000L) {
                        lastAutoCooldownTriggerMs = nowMs
                        triggerCooldown(15, "Fracture S_raw ≥ P95 terdeteksi otomatis")
                    }
                    SystemState.COOLDOWN
                }
                isWarmup -> SystemState.WARMUP
                !gate.passed -> SystemState.PAUSED_GATE
                else -> SystemState.ACTIVE
            }

            val activeSig = curr.activeSignal?.takeIf {
                it.expiresAtMs > nowMs && (it.status == SignalStatus.ACTIVE || it.status == SignalStatus.EXECUTED)
            }
            val zfDiagnosticNote = if (activeSig != null) {
                "Sinyal H1 V2 aktif: ${activeSig.direction.label} (${activeSig.playbook.code})."
            } else if (!gate.passed) {
                gate.blockingReasons.firstOrNull() ?: "Filter proteksi menahan entry baru."
            } else if (activeRegime == MarketRegime.TRANSITION) {
                "Rezim TRANSISI (histeresis ${pendingRegimeStreak.coerceAtMost(ZfCoreEngine.HYSTERESIS_BARS_REQUIRED)}/${ZfCoreEngine.HYSTERESIS_BARS_REQUIRED}) — entry baru ditahan."
            } else {
                "Memindai 11 mesin ortogonal & riset H1 V2/V3…"
            }

            val freshSmt = if (curr.macro.dxyCandles.size >= 24 && evalM15.size >= 24) {
                ZfCoreEngine.computeSmtDivergence(evalM15, curr.macro.dxyCandles)
            } else curr.macro.smtDivergence
            val freshMacro = curr.macro.copy(smtDivergence = freshSmt)

            val quoteForEngines = effectiveQuote ?: quote
            val computedKeyLevels = indBundle.keyLevels
            val extraCostPerOz = config.slippageBufferUsd + config.commissionRtPerLot / config.contractSizeOz.coerceAtLeast(1.0)
            val currentMid = quoteForEngines?.mid ?: evalM15.lastOrNull()?.close ?: 0.0
            val inForeground = RuntimeStabilityGuard.isAppInForeground
            val companionMaxAgeMs = if (inForeground) 30_000L else 60_000L
            val shouldEvalCompanions = lastEngineEvalBarTs == 0L ||
                isNewM15Bar ||
                researchShadowState.cachedTournamentSignals.isEmpty() ||
                freshMacro.updatedAtMs != lastEngineEvalMacroTs ||
                abs(calM15.offsetUsd - lastEngineEvalBasisOffset) >= 0.50 ||
                (inForeground && abs(currentMid - lastEngineEvalMid) >= 0.75) ||
                (nowMs - lastEngineEvalAtMs) >= companionMaxAgeMs

            // Evaluate 11 new orthogonal engines + Orthogonal V2 (7) & Academic V3 (3) + H1 Core-4
            val researchOut = ZuhriShadowCoordinator.evaluateResearchShadow(
                state = researchShadowState,
                warmupH1Cache = warmupH1Cache,
                lastNotifiedResearchKey = lastNotifiedResearchKey,
                h1 = h1,
                h1Source = h1Source,
                m15Source = m15Source,
                quote = quote,
                calOffsetUsd = calM15.offsetUsd,
                calSkippedAnomaly = calM15.wasSkippedAnomaly,
                nowMs = nowMs,
                shouldEval = shouldEvalCompanions,
                effectiveSpread = effectiveSpread,
                config = config
            )
            val v2Signals = researchOut.v2Signals
            val v3Signals = researchOut.v3Signals
            val h1CoreVerdict = researchOut.h1CoreVerdict
            val bocpdSignal = researchOut.bocpdSignal
            val tournamentSignals = researchOut.tournamentSignals
            val researchConsensusLabel = researchOut.label

            if (shouldEvalCompanions) {
                lastEngineEvalAtMs = nowMs
                lastEngineEvalMid = currentMid
                lastEngineEvalBarTs = lastBarTs
                lastEngineEvalMacroTs = freshMacro.updatedAtMs
                lastEngineEvalBasisOffset = calM15.offsetUsd
            }

            val blendedWeightStats = AdaptiveWeightTracker.blendForWeighting(adaptiveStats, soloEngineStats)
            val adaptiveMultipliers = AdaptiveWeightTracker.multipliers(blendedWeightStats)
            val isPaxgFailover = quote?.source == FeedSource.BINANCE_PAXG || m15Source == FeedSource.BINANCE_PAXG
            val confluence = DualEngineConfluence.compare(
                tournamentSignals = tournamentSignals,
                activeSignal = activeSig,
                mainHtfBias = indicators.htfBias,
                orthogonalV2Signals = v2Signals,
                academicV3Signals = v3Signals,
                regime = activeRegime,
                adaptiveMultipliers = adaptiveMultipliers,
                isPaxgFailover = isPaxgFailover
            )

            val refDir = confluence.direction ?: activeSig?.direction
            val (refEntry, refSl, refTp1) = ZuhriRepositoryHelpers.resolveConsensusReference(
                refDir = refDir,
                activeSig = activeSig,
                anchorQuote = effectiveQuote,
                tournamentSignals = tournamentSignals
            )

            val globalSafety = MarketGuards.evaluateGlobalAlertSafety(
                session = session,
                minutesToHighImpactNews = minsToNews,
                spreadPrice = effectiveSpread,
                atrM5 = atrM5,
                systemState = systemState,
                stressTier = stress.tier,
                refEntryPrice = refEntry,
                refStopLoss = refSl,
                minSlPct = config.minStopFloorPct,
                onlyPrimeSessions = config.onlyPrimeSessionsAlert,
                epochMs = nowMs,
                blockNyOpenWhipsaw = config.blockNyOpenWhipsaw,
                staleTickSec = staleSec,
                maxStaleSec = maxStaleAllowedSec,
                quoteMissing = (effectiveQuote == null),
                atrRef = atrM15,
                calendarStatus = newsSafety.status,
                ntpDriftMs = marketClient.lastClockDriftMs,
                hasClockSync = marketClient.hasClockSync,
                basisAnomalySkipped = calM15.wasSkippedAnomaly,
                dataQualityReasons = dataQuality.blockingReasons
            )
            val soloClosedTotal = soloEngineStats.values.sumOf { it.totalAll }
            val isPaxgNow = effectiveQuote?.source == com.example.core.FeedSource.BINANCE_PAXG
            val tActCount = tournamentSignals.count { it.isActionable }
            val v2ActCount = v2Signals.count { it.isActionable }
            val v3ActCount = v3Signals.count { it.isActionable }
            val metaCacheKey = "${closedH1.lastOrNull()?.timestampMs ?: 0L}|$session|${globalSafety.isSafeForConfluenceAlert}|${h1CoreVerdict.direction}|$tActCount|$v2ActCount|$v3ActCount|$soloClosedTotal|$isPaxgNow|${Math.round(effectiveSpread * 100.0)}|${Math.round(config.baseRiskPct * 100.0)}|${config.isSwapFree}"
            val metaMaxAgeMs = if (inForeground) 4_000L else 30_000L
            val cachedMeta = lastMetaEdgeSignal
            val metaEdge = if (!isNewM15Bar && cachedMeta != null && metaCacheKey == lastMetaEdgeKey && (nowMs - lastMetaEdgeEvalMs) < metaMaxAgeMs) {
                cachedMeta
            } else {
                runCatching {
                    com.example.core.AurumMetaEdgeEngine.evaluate(
                        candlesH1 = closedH1,
                        quote = effectiveQuote,
                        session = session,
                        globalSafety = globalSafety,
                        spreadUsd = effectiveSpread,
                        slippageUsd = config.slippageBufferUsd,
                        commissionPerOzUsd = config.commissionRtPerLot / config.contractSizeOz.coerceAtLeast(1.0),
                        dailySwapUsdPerOz = if (config.isSwapFree) 0.0 else config.dailySwapUsdPerOz,
                        tournamentSignals = tournamentSignals,
                        orthogonalV2Signals = v2Signals,
                        academicV3Signals = v3Signals,
                        h1CoreVerdict = h1CoreVerdict,
                        baseRiskPct = config.baseRiskPct,
                        sampleTradesCount = soloClosedTotal,
                        isPaxgFailover = isPaxgNow
                    )
                }.getOrElse {
                    com.example.core.AurumMetaSignal(
                        timestampMs = closedH1.lastOrNull()?.timestampMs ?: nowMs,
                        ready = false,
                        barsUsed = closedH1.size,
                        verdict = com.example.core.MetaEdgeVerdict.WAIT_NEUTRAL,
                        rationale = "Meta-Edge diisolasi sementara (${it.javaClass.simpleName})."
                    )
                }.also {
                    lastMetaEdgeSignal = it
                    lastMetaEdgeKey = metaCacheKey
                    lastMetaEdgeEvalMs = nowMs
                }
            }
            val validatedPrimaryDirection =
                com.example.core.H1CoreEngine.validatedPrimaryDirection(h1CoreVerdict, metaEdge)
            val validatedSignalDirection = when (validatedPrimaryDirection) {
                com.example.core.ApexDirection.BUY -> com.example.core.SignalDirection.BUY
                com.example.core.ApexDirection.SELL -> com.example.core.SignalDirection.SELL
                else -> null
            }
            val isQuietNow = config.quietHoursEnabled && MarketSessionClock.isWithinQuietHoursWib(
                epochMs = nowMs,
                startHourWib = config.quietStartHourWib,
                endHourWib = config.quietEndHourWib
            )
            val v2LivePlan = BasisCalibrator.computeCoreV2Plan(
                v2Signals = v2Signals,
                quote = effectiveQuote,
                spreadCostUsd = effectiveSpread,
                atrM15 = atrM15,
                config = config
            )
            val inFridayPreClose = MarketSessionClock.isFridayPreClose(nowMs) || MarketSessionClock.isWeekendClosed(nowMs)
            val opposesV2 = ZuhriSignalCoordinator.hasOpposingDirection(
                v2LivePlan = v2LivePlan,
                tournamentSignals = tournamentSignals
            )

            if (researchOut.auditLogDetail != null) {
                if (researchOut.hasCoreV2Actionable &&
                    validatedPrimaryDirection != null &&
                    v2LivePlan?.direction == validatedSignalDirection &&
                    globalSafety.isSafeForConfluenceAlert && !opposesV2
                ) {
                    logAudit("SIGNAL", "[V2 H1 LIVE] $researchConsensusLabel", researchOut.auditLogDetail)
                } else {
                    logAudit("INFO", "[RISET H1] $researchConsensusLabel", researchOut.auditLogDetail)
                }
            }
            if (globalSafety.isSafeForConfluenceAlert && !inFridayPreClose && !opposesV2 &&
                v2LivePlan != null &&
                validatedPrimaryDirection != null &&
                v2LivePlan.direction == validatedSignalDirection &&
                researchOut.notifyKey != null &&
                researchOut.notifyKey != lastNotifiedResearchKey
            ) {
                val (v2Expired, v2ExpiredReason) = ZuhriRepositoryHelpers.checkV2DeliveryExpiry(
                    latestH1BarTs = researchOut.latestH1BarTs,
                    fallbackNowMs = nowMs,
                    entryPrice = v2LivePlan.entryPrice,
                    stopLoss = v2LivePlan.stopLoss,
                    livePrice = effectiveQuote?.mid ?: v2LivePlan.entryPrice
                )
                val v2BarCloseMs = if (researchOut.latestH1BarTs > 0L) researchOut.latestH1BarTs + 60L * 60_000L else nowMs
                if (v2Expired) {
                    lastNotifiedResearchKey = researchOut.notifyKey
                    logAudit("GATE", "Sinyal V2 H1 Kedaluwarsa", v2ExpiredReason ?: "V2 H1 terlambat/bergeser > 0.2R.")
                } else {
                    val v2Key = "V2H1|${researchOut.notifyKey}"
                    val v2TradingSignal = ZuhriSignalCoordinator.buildV2LiveTradingSignal(
                        v2Key = v2Key,
                        v2BarCloseMs = v2BarCloseMs,
                        v2LivePlan = v2LivePlan,
                        atrM15 = atrM15,
                        effectiveSpread = effectiveSpread,
                        sRaw = stress.sRaw,
                        sNorm = stress.sNorm,
                        activeRegime = activeRegime,
                        session = session,
                        freshSmt = freshSmt
                    )
                    val insertedV2 = try {
                        withContext(Dispatchers.IO) {
                            database.signalDao().insertIfAbsent(SignalEntity.fromDomain(v2TradingSignal))
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logAudit("GATE", "Gagal Simpan V2 H1", e.message ?: "Error Room DB; akan dicoba ulang.")
                        null
                    }
                    if (insertedV2 != null) {
                        lastNotifiedResearchKey = researchOut.notifyKey
                        if (insertedV2 != -1L) {
                            putBounded(entryEquityMap, v2Key, config.equityUsd)
                            if (activeShadows.size < 3 && activeShadows.none { it.key == v2Key }) {
                                activeShadows.add(
                                    ShadowPositionRecord(
                                        key = v2Key,
                                        dir = v2LivePlan.direction,
                                        entry = v2LivePlan.entryPrice,
                                        sl = v2LivePlan.stopLoss,
                                        tp1 = v2LivePlan.tp1Price,
                                        engines = emptySet(),
                                        movedToBe = false,
                                        openedAtMs = nowMs
                                    )
                                )
                            }
                            persistRuntimeStateLocked()
                            val allowConfluenceAlert = activeRegime != MarketRegime.TRANSITION
                            if (config.notifyOnConfluence && allowConfluenceAlert) {
                                val v2Text = ZuhriSignalCoordinator.buildV2LiveNotificationText(
                                    v2LivePlan = v2LivePlan,
                                    offset = config.brokerPriceOffsetUsd,
                                    isPaxgFailover = effectiveQuote?.source == FeedSource.BINANCE_PAXG || confluence.paxgBasisHaircutApplied,
                                    isEstimatedSpread = effectiveQuote?.isEstimatedSpread == true
                                )
                                notifier.notifyV2LiveConfluence(v2Text.title, v2Text.body, v2Text.extra)
                            }
                            if (config.voiceAlertOnConfluence && allowConfluenceAlert && !isQuietNow) {
                                notifier.speakV2LiveSignal(v2LivePlan.direction, v2LivePlan.coreTag, v2LivePlan.activeEngines.size)
                            }
                        }
                    }
                }
            }

            val pullbackZone = if (refDir != null && refEntry != null && refSl != null) {
                MarketGuards.buildPullbackZone(refDir, refEntry, refSl, atrM15)
            } else null

            val pairKey = confluence.pairIdempotencyKey
            val minReq = config.minConfluenceAlerts.coerceIn(2, 11)
            val dirCooldownPassed = confluence.direction != lastConfluenceAlertDir ||
                (nowMs - lastConfluenceAlertAtMs) >= 10L * 60_000L
            val hasBacktestedVoter = ZuhriRepositoryHelpers.hasBacktestedConfluenceVoter(
                targetDir = confluence.direction,
                tournamentSignals = tournamentSignals
            )
            var runtimeDirty = isNewM15Bar
            if (config.allowArenaLiveAlerts &&
                confluence.isEligibleForLiveAlert(minReq) &&
                hasBacktestedVoter &&
                validatedPrimaryDirection != null &&
                confluence.direction == validatedSignalDirection &&
                globalSafety.isSafeForConfluenceAlert &&
                activeRegime != MarketRegime.TRANSITION &&
                pairKey != null &&
                pairKey != lastNotifiedConfluenceKey &&
                dirCooldownPassed
            ) {
                lastNotifiedConfluenceKey = pairKey
                lastConfluenceAlertAtMs = nowMs
                lastConfluenceAlertDir = confluence.direction
                runtimeDirty = true
                val confLog = ZuhriSignalCoordinator.buildConfluenceAuditLog(
                    confluence = confluence,
                    activeRegime = activeRegime,
                    effectiveSpread = effectiveSpread,
                    atrM15 = atrM15
                )
                logAudit("CONFLUENCE", confLog.title, confLog.detail)
                val allowConfluenceAlert = activeRegime != MarketRegime.TRANSITION
                if (config.notifyOnConfluence && allowConfluenceAlert) {
                    notifier.notifyDualConfluence(
                        comparison = confluence,
                        tournamentSignals = tournamentSignals,
                        mainSignal = activeSig,
                        priceOffsetUsd = config.brokerPriceOffsetUsd,
                        overrideEntry = refEntry,
                        overrideSl = refSl,
                        overrideTp1 = refTp1,
                        isEstimatedSpread = quoteForEngines?.isEstimatedSpread == true
                    )
                }
                if (config.voiceAlertOnConfluence && allowConfluenceAlert && !isQuietNow) {
                    notifier.speakConfluence(activeSig, confluence)
                }
                if (activeShadows.size < 3 &&
                    activeShadows.none { it.key == pairKey } &&
                    effectiveQuote != null && refDir != null && refSl != null && refTp1 != null
                ) {
                    val realisticEntry = if (refDir == SignalDirection.BUY) effectiveQuote.ask else effectiveQuote.bid
                    val participants = ZuhriSignalCoordinator.collectConfluenceParticipants(
                        refDir = refDir,
                        tournamentSignals = tournamentSignals
                    )
                    activeShadows.add(
                        ShadowPositionRecord(
                            key = pairKey,
                            dir = refDir,
                            entry = realisticEntry,
                            sl = refSl,
                            tp1 = refTp1,
                            engines = participants,
                            movedToBe = false,
                            openedAtMs = nowMs
                        )
                    )
                    runtimeDirty = true
                }
            }

            if (effectiveQuote != null && staleSec <= maxStaleAllowedSec) {
                val shadowRuntimeChanged = processLiveShadowsAndPersist(
                    effectiveQuote = effectiveQuote,
                    extraCostPerOz = extraCostPerOz,
                    nowMs = nowMs,
                    session = session,
                    bocpdSignal = bocpdSignal,
                    tournamentSignals = tournamentSignals
                )
                if (shadowRuntimeChanged) runtimeDirty = true
            }

            val shadowSummary = ZuhriSignalCoordinator.formatShadowSummary(
                shadowWins = shadowWins,
                shadowLosses = shadowLosses,
                shadowNetR = shadowNetR,
                activeShadows = activeShadows
            )
            val adaptiveWeightsSummary = AdaptiveWeightTracker.formatSummary(blendedWeightStats)
            val liveLeaderboard = LiveEngineRecapCalculator.rankEngines(
                stats = soloEngineStats,
                weightSourceStats = blendedWeightStats,
                openShadows = activeSoloShadows
            )
            val confLeaderboard = LiveEngineRecapCalculator.rankEngines(
                stats = adaptiveStats,
                weightSourceStats = blendedWeightStats,
                openShadows = emptyMap()
            )
            val soloActiveCount = activeSoloShadows.size

            val updatedPre = curr.copy(
                macro = freshMacro,
                indicators = indicators,
                stress = stress,
                momentum = momentum,
                rawRegime = rawRegime,
                regime = activeRegime,
                regimeStreak = pendingRegimeStreak.coerceAtMost(ZfCoreEngine.HYSTERESIS_BARS_REQUIRED),
                systemState = systemState,
                session = session,
                gate = gate,
                activeSignal = activeSig,
                orthogonalV2Signals = v2Signals,
                academicV3Signals = v3Signals,
                h1CoreVerdict = h1CoreVerdict,
                bocpdSignal = bocpdSignal,
                bocpdShadowStat = bocpdShadowState.stat,
                bocpdOpenShadowDir = bocpdShadowState.openShadow?.dir?.label,
                bocpdOpenShadowBe = bocpdShadowState.openShadow?.movedToBe == true,
                tournamentSignals = tournamentSignals,
                tournamentLiveRows = com.example.core.QuantTournamentEngine.buildLiveRows(tournamentLiveState, tournamentSignals),
                tournamentAutoElimEnabled = tournamentLiveState.autoElimEnabled,
                researchConsensusLabel = researchConsensusLabel,
                globalSafety = globalSafety,
                pullbackZone = pullbackZone,
                keyLevels = computedKeyLevels,
                shadowSummary = shadowSummary,
                adaptiveWeightsSummary = adaptiveWeightsSummary,
                liveEngineLeaderboard = liveLeaderboard,
                confluenceEngineLeaderboard = confLeaderboard,
                soloLiveTradesTotal = soloClosedTotal,
                soloLiveActiveCount = soloActiveCount,
                confluence = confluence,
                basisOffsetUsd = calM15.offsetUsd,
                basisAnomalySkipped = calM15.wasSkippedAnomaly,
                basisRawOffsetUsd = calM15.rawOffsetUsd,
                zfDiagnosticNote = zfDiagnosticNote,
                nextHighImpactNews = upcomingHigh,
                minutesToNextNews = minsToNews,
                calendarUpdatedAtMs = lastCalendarSuccessMs,
                calendarStatus = newsSafety.status,
                feedHealthList = marketClient.getHealthSnapshot(),
                ntpDriftMs = marketClient.lastClockDriftMs,
                hasClockSync = marketClient.hasClockSync,
                staleTickSec = staleSec,
                maxAllowedStaleTickSec = maxStaleAllowedSec,
                quoteAgeSec = dataQuality.quoteAgeSec,
                sourceSwitchedNote = activeSourceSwitchNote,
                dataQualityReasons = dataQuality.blockingReasons,
                vaultSessionsCount = sRawHistory.size,
                stableBarsSinceCooldown = stableBarsAfterCooldown,
                lastUpdatedMs = nowMs
            )
            val withMetaDraft = updatedPre.copy(metaEdge = metaEdge)
            val withMeta = withMetaDraft.copy(
                simpleVerdict = BasisCalibrator.buildSimpleVerdict(withMetaDraft, config)
            )
            val adaptiveMults = AdaptiveWeightTracker.multipliers(blendedWeightStats)
            val syncAudit = com.example.core.ApkSyncAuditEngine.verify(
                snapshot = withMeta,
                config = config,
                adaptiveMultipliers = adaptiveMults,
                nowMs = nowMs
            )
            val devResult = deviationTracker.recordAndEvaluate(
                tournamentSignals = tournamentSignals,
                orthogonalV2Signals = v2Signals,
                academicV3Signals = v3Signals,
                metaEdge = metaEdge,
                soloStats = soloEngineStats,
                adaptiveMultipliers = adaptiveMults,
                barTimestampMs = closedH1.lastOrNull()?.timestampMs ?: closedM15.lastOrNull()?.timestampMs ?: nowMs,
                nowMs = nowMs
            )
            val updated = withMeta.copy(
                syncAudit = syncAudit,
                orthogonalTelemetry = devResult.snapshot
            )
            _snapshot.value = updated

            // Persist real-time orthogonal deviation auto-audit events (cooldown-gated, zero DB bloat)
            for (ev in devResult.newAuditEvents.take(4)) {
                logAudit(ev.level, ev.title, ev.detail)
            }

            // STRONG-only AURA-XAU Meta-Edge notification & voice alert (once per H1 bar, 30-min same-dir cooldown)
            val isMetaStrong = metaEdge.ready && (
                metaEdge.verdict == com.example.core.MetaEdgeVerdict.STRONG_BUY ||
                    metaEdge.verdict == com.example.core.MetaEdgeVerdict.STRONG_SELL
                )
            val metaConflictsWithConfluence =
                confluence.status == com.example.core.ConfluenceStatus.CONFLICT ||
                    (confluence.status == com.example.core.ConfluenceStatus.CONFLUENCE_BUY &&
                        metaEdge.verdict == com.example.core.MetaEdgeVerdict.STRONG_SELL) ||
                    (confluence.status == com.example.core.ConfluenceStatus.CONFLUENCE_SELL &&
                        metaEdge.verdict == com.example.core.MetaEdgeVerdict.STRONG_BUY)
            if (isMetaStrong &&
                metaEdge.direction == validatedPrimaryDirection &&
                !metaConflictsWithConfluence &&
                globalSafety.isSafeForConfluenceAlert &&
                activeRegime != MarketRegime.TRANSITION
            ) {
                val metaKey = "${metaEdge.timestampMs}:${metaEdge.verdict.name}"
                val metaCooldownOk = metaEdge.direction != lastMetaStrongDir || (nowMs - lastMetaStrongAlertAtMs) >= 30L * 60_000L
                if (metaKey != lastNotifiedMetaStrongKey && metaCooldownOk) {
                    lastNotifiedMetaStrongKey = metaKey
                    lastMetaStrongAlertAtMs = nowMs
                    lastMetaStrongDir = metaEdge.direction
                    logAudit(
                        "META_EDGE",
                        metaEdge.verdict.label,
                        "Edge ${metaEdge.edgeScore} · Conf ${metaEdge.confidencePct}% · ${metaEdge.alignedFamilies}/${metaEdge.totalFamilies} kel · ${metaEdge.rationale}"
                    )
                    if (config.notifyOnSignal) {
                        notifier.notifyMetaEdgeStrong(metaEdge, config.brokerPriceOffsetUsd)
                    }
                    if (config.voiceAlertOnConfluence && !isQuietNow) {
                        notifier.speakMetaEdgeStrong(metaEdge)
                    }
                }
            }

            // Real-time +1.0R BE / TP1 / SL milestone alert (fresh quote only; respects Quiet Hours for voice!)
            // Tahap 2: Pre-Alert "SIAP-SIAP" (maks 1x per 30 mnt) saat rezim 2/3 & data aman
            val preQuote = effectiveQuote
            if (config.notifyOnConfluence &&
                !isQuietNow &&
                activeRegime == MarketRegime.TRANSITION &&
                pendingRegimeStreak >= 2 &&
                globalSafety.isSafeForConfluenceAlert &&
                validatedPrimaryDirection != null &&
                (if (indicators.htfBias == "BULLISH") com.example.core.ApexDirection.BUY else com.example.core.ApexDirection.SELL) == validatedPrimaryDirection &&
                preQuote != null &&
                (indicators.htfBias == "BULLISH" || indicators.htfBias == "BEARISH") &&
                (nowMs - lastPreAlertAtMs) >= 30L * 60_000L
            ) {
                lastPreAlertAtMs = nowMs
                val dirHint = if (indicators.htfBias == "BULLISH") "BUY" else "SELL"
                val shownPrice = String.format(Locale.US, "%.2f", preQuote.mid + config.brokerPriceOffsetUsd)
                notifier.notifyPreAlert(
                    "SIAP-SIAP · Setup $dirHint (${pendingRegimeStreak}/3)",
                    "Rezim hampir terkunci (${indicators.htfBias}). Siapkan MT5 & cek spread riil di harga $$shownPrice."
                )
            }

            if (handleActiveSignalMilestoneAlerts(
                    activeSig?.takeIf { it.direction == validatedSignalDirection },
                    effectiveQuote,
                    staleSec,
                    maxStaleAllowedSec,
                    config,
                    isQuietNow
                )
            ) {
                runtimeDirty = true
            }

            if (runtimeDirty) {
                persistRuntimeStateLocked()
            }
            lastComputeDurationMs = ((System.nanoTime() - computeStartNs) / 1_000_000L).coerceAtLeast(0L)

            // Automatic live/catch-up outcome resolver for open archived signals (strictly closed M15 bars!)
            val resolveIntervalMs = if (inForeground) 5_000L else 20_000L
            if (isNewM15Bar || nowMs - lastAutoResolveCheckMs >= resolveIntervalMs) {
                lastAutoResolveCheckMs = nowMs
                val openEntities = withContext(Dispatchers.IO) {
                    database.signalDao().getOpenSignals()
                }
                val totalCostPerOz = effectiveSpread + extraCostPerOz
                var beChanged = false
                for (entity in openEntities) {
                    val sig = entity.toDomain()
                    val alreadyBe = sig.idempotencyKey in beProtectedKeys
                    val res = SignalAutoResolver.evaluateSignal(
                        signal = sig,
                        quote = effectiveQuote,
                        candlesM15AfterSignal = closedM15,
                        nowMs = nowMs,
                        alreadyMovedToBe = alreadyBe,
                        costPerOzUsd = totalCostPerOz,
                        maxStaleSec = maxStaleAllowedSec
                    ) ?: continue
                    if (res.reason == "BE_ARMED") {
                        if (addBoundedKey(beProtectedKeys, sig.idempotencyKey)) {
                            beChanged = true
                            logAudit("INFO", "Otomatis +1.0R -> BE Siap", "Sinyal ${sig.playbook.code} ${sig.direction.label} dilindungi di titik modal.")
                        }
                    } else {
                        if (beProtectedKeys.remove(sig.idempotencyKey)) beChanged = true
                        val wasExecutedByUser = sig.status == SignalStatus.EXECUTED
                        applySignalOutcomeLocked(sig, res.newStatus, res.realizedR, updateAccountPnl = wasExecutedByUser)
                        logAudit("SIGNAL", "Evaluasi Otomatis · ${res.newStatus.label}", res.reason)
                    }
                }
                if (beChanged) {
                    runCatching { settingsStore.saveBeProtectedKeys(beProtectedKeys.toSet()) }
                }
            }

            // Throttle status bar notification
            val statusThrottleMs = if (inForeground) 10_000L else 30_000L
            val statusStateKey = "${updated.systemState}|${updated.activeSignal?.idempotencyKey}|${updated.confluence.status}|${updated.confluence.agreementCount}"
            if (config.serviceEnabled && (nowMs - lastStatusNotifMs >= statusThrottleMs || statusStateKey != lastStatusStateKey)) {
                lastStatusNotifMs = nowMs
                lastStatusStateKey = statusStateKey
                notifier.updateStatus(updated, config.brokerPriceOffsetUsd)
            }

            // Feed-stale / disconnected alarm (>10 minutes during active sessions, 30-min cooldown)
            val isActiveMarketSession = session != MarketSession.WEEKEND_STANDBY &&
                session != MarketSession.ROLLOVER_BLACKOUT
            if (config.serviceEnabled && isActiveMarketSession) {
                if (staleSec < 120.0) {
                    lastFeedStaleAlertMs = 0L
                } else if (staleSec >= 600.0 && (lastFeedStaleAlertMs == 0L || nowMs - lastFeedStaleAlertMs >= 30L * 60_000L)) {
                    lastFeedStaleAlertMs = nowMs
                    val staleMins = (staleSec / 60.0).toInt().coerceAtLeast(10)
                    val srcLabel = effectiveQuote?.source?.shortLabel ?: "XAUUSD"
                    logAudit("GATE", "Alarm Feed Terputus ($staleMins mnt)", "Feed $srcLabel basi ${staleSec.toInt()} detik pada sesi ${session.label}.")
                    notifier.notifyFeedStaleAlert(staleMins, srcLabel)
                }
            }
        }
    }

    private suspend fun processLiveShadowsAndPersist(
        effectiveQuote: LiveQuote,
        extraCostPerOz: Double,
        nowMs: Long,
        session: MarketSession,
        bocpdSignal: com.example.core.BocpdHawkesSignal?,
        tournamentSignals: List<ChallengerSignal>
    ): Boolean {
        var runtimeDirty = false
        var confStatsDirty = false
        if (activeShadows.isNotEmpty()) {
            val remaining = ArrayList<ShadowPositionRecord>(activeShadows.size)
            for (openShadow in activeShadows) {
                if (openShadow.openedAtMs == nowMs) {
                    remaining.add(openShadow)
                    continue
                }
                when (val step = ShadowPositionEvaluator.step(openShadow, effectiveQuote, costPerOzUsd = extraCostPerOz, nowMs = nowMs)) {
                    is ShadowStepResult.HitSl -> {
                        shadowNetR += step.realizedR
                        if (!step.wasBe) shadowLosses++
                        adaptiveStats = AdaptiveWeightTracker.recordOutcome(adaptiveStats, openShadow.engines, step.realizedR)
                        confStatsDirty = true
                        runtimeDirty = true
                        val label = if (step.wasBe) {
                            String.format(Locale.US, "Shadow BE (%+.2fR net)", step.realizedR)
                        } else {
                            String.format(Locale.US, "Shadow SL (%+.2fR net)", step.realizedR)
                        }
                        logAudit("INFO", label, "Total: ${shadowWins}W/${shadowLosses}L (${String.format(Locale.US, "%+.2f", shadowNetR)}R)")
                    }
                    is ShadowStepResult.HitTp1 -> {
                        shadowWins++
                        shadowNetR += step.realizedR
                        adaptiveStats = AdaptiveWeightTracker.recordOutcome(adaptiveStats, openShadow.engines, step.realizedR)
                        confStatsDirty = true
                        runtimeDirty = true
                        logAudit("SIGNAL", "Shadow TP1 (${String.format(Locale.US, "%+.2f", step.realizedR)}R net)", "Total: ${shadowWins}W/${shadowLosses}L (${String.format(Locale.US, "%+.2f", shadowNetR)}R)")
                    }
                    is ShadowStepResult.TimeStop -> {
                        shadowNetR += step.realizedR
                        if (step.realizedR > 0.0) shadowWins++ else if (step.realizedR < 0.0) shadowLosses++
                        adaptiveStats = AdaptiveWeightTracker.recordOutcome(adaptiveStats, openShadow.engines, step.realizedR)
                        confStatsDirty = true
                        runtimeDirty = true
                        logAudit("INFO", String.format(Locale.US, "Shadow TIME-STOP (%+.2fR net)", step.realizedR), "Total: ${shadowWins}W/${shadowLosses}L (${String.format(Locale.US, "%+.2f", shadowNetR)}R)")
                    }
                    is ShadowStepResult.Keep -> {
                        remaining.add(step.record)
                        if (step.justMovedToBe) {
                            runtimeDirty = true
                            logAudit("INFO", "Shadow +1.0R -> Geser SL ke BE", String.format(Locale.US, "%s @ %.2f diamankan di titik modal.", openShadow.dir.label, openShadow.entry))
                        }
                    }
                }
            }
            activeShadows.clear()
            activeShadows.addAll(remaining)
        }
        if (confStatsDirty) {
            runCatching {
                settingsStore.saveShadowStats(shadowWins, shadowLosses, shadowNetR)
                settingsStore.saveAdaptiveWeightsJson(AdaptiveWeightTracker.serialize(adaptiveStats))
            }
        }
        val soloResult = ZuhriShadowCoordinator.updateSoloShadows(
            activeSoloShadows = activeSoloShadows,
            currentStats = soloEngineStats,
            effectiveQuote = effectiveQuote,
            extraCostPerOz = extraCostPerOz,
            nowMs = nowMs,
            session = session,
            tournamentSignals = tournamentSignals
        )
        soloEngineStats = soloResult.updatedStats
        if (soloResult.runtimeDirty) runtimeDirty = true
        if (soloResult.soloStatsDirty) {
            runCatching {
                settingsStore.saveSoloEngineStatsJson(AdaptiveWeightTracker.serialize(soloEngineStats))
            }
        }
        val bocpdStep = ZuhriShadowCoordinator.updateBocpdShadow(
            current = bocpdShadowState,
            bocpdSignal = bocpdSignal,
            effectiveQuote = effectiveQuote,
            extraCostPerOz = extraCostPerOz,
            nowMs = nowMs,
            session = session
        )
        bocpdShadowState = bocpdStep.state
        if (bocpdStep.dirty) {
            runCatching {
                settingsStore.saveBocpdShadowStateJson(ZuhriShadowCoordinator.encodeBocpdShadowState(bocpdShadowState))
            }
        }
        val tStep = ZuhriShadowCoordinator.updateTournamentShadows(
            current = tournamentLiveState,
            signals = tournamentSignals,
            effectiveQuote = effectiveQuote,
            extraCostPerOz = extraCostPerOz,
            nowMs = nowMs,
            session = session
        )
        tournamentLiveState = tStep.state
        if (tStep.dirty) {
            runCatching {
                settingsStore.saveTournamentStateJson(com.example.core.QuantTournamentEngine.encodeLiveState(tournamentLiveState))
            }
        }
        return runtimeDirty
    }

    suspend fun triggerCooldown(minutes: Int, reason: String, resetConsecutiveLosses: Boolean = false) {
        val until = System.currentTimeMillis() + minutes * 60_000L
        stableBarsAfterCooldown = 0
        settingsStore.updateConfig {
            it.copy(
                cooldownUntilMs = until,
                consecutiveLosses = if (resetConsecutiveLosses) 0 else it.consecutiveLosses
            )
        }
        logAudit("COOLDOWN", "Mode Dingin Diaktifkan ($minutes mnt)", reason)
        notifier.notifyCircuitBreaker("Mode Dingin Aktif ($minutes mnt)", reason)
    }

    suspend fun unlockCooldownIfAllowed() {
        settingsStore.updateConfig { it.copy(cooldownUntilMs = 0L, consecutiveLosses = 0) }
        logAudit("INFO", "Mode Dingin Dibuka", "Operator membuka ulang status setelah verifikasi disiplin.")
    }

    suspend fun updateSignalOutcome(
        signal: TradingSignal,
        status: SignalStatus,
        realizedR: Double?,
        updateAccountPnl: Boolean = true
    ) {
        initJob.join()
        recomputeMutex.withLock {
            applySignalOutcomeLocked(signal, status, realizedR, updateAccountPnl)
        }
    }

    private suspend fun applySignalOutcomeLocked(
        signal: TradingSignal,
        status: SignalStatus,
        realizedR: Double?,
        updateAccountPnl: Boolean
    ) {
        val prevEntity = withContext(Dispatchers.IO) {
            database.signalDao().findByKey(signal.idempotencyKey)
        }
        val prevStatus = prevEntity?.let { runCatching { SignalStatus.valueOf(it.status) }.getOrNull() }
        withContext(Dispatchers.IO) {
            database.signalDao().updateOutcome(signal.idempotencyKey, status.name, realizedR)
        }
        if (updateAccountPnl) {
            val prevApplied = appliedPnlMap[signal.idempotencyKey] ?: 0.0
            val savedEntryEq = entryEquityMap[signal.idempotencyKey]
            var computedDelta: OutcomeDelta? = null
            var shouldTriggerCooldown = false
            settingsStore.updateConfig { cfg ->
                val delta = OutcomeAccounting.computeDelta(
                    previousStatus = prevStatus,
                    previousAppliedPnlUsd = prevApplied,
                    newStatus = status,
                    newRealizedR = realizedR,
                    riskPctUsed = signal.riskPctUsed,
                    suggestedLots = signal.suggestedLots,
                    entryEquityUsd = savedEntryEq ?: cfg.equityUsd,
                    currentConsecutiveLosses = cfg.consecutiveLosses
                )
                computedDelta = delta
                if (delta.skippedZeroLot && prevApplied == 0.0) {
                    shouldTriggerCooldown = false
                    cfg
                } else {
                    shouldTriggerCooldown = !delta.skippedZeroLot && delta.nextConsecutiveLosses >= 3
                    cfg.copy(
                        equityUsd = (cfg.equityUsd + delta.pnlDeltaUsd).coerceAtLeast(10.0),
                        dailyRealizedPnlUsd = cfg.dailyRealizedPnlUsd + delta.pnlDeltaUsd,
                        weeklyRealizedPnlUsd = cfg.weeklyRealizedPnlUsd + delta.pnlDeltaUsd,
                        monthlyRealizedPnlUsd = cfg.monthlyRealizedPnlUsd + delta.pnlDeltaUsd,
                        consecutiveLosses = delta.nextConsecutiveLosses
                    )
                }
            }
            val finalDelta = computedDelta
            if (finalDelta != null && (!finalDelta.skippedZeroLot || prevApplied != 0.0)) {
                putBounded(appliedPnlMap, signal.idempotencyKey, finalDelta.newAppliedPnlUsd)
                persistRuntimeStateLocked()
                if (shouldTriggerCooldown) {
                    triggerCooldown(45, "3 kekalahan beruntun dalam satu sesi (Bab 7.2).", resetConsecutiveLosses = true)
                }
            }
        }
        logAudit(
            "INFO",
            "Outcome Sinyal ${signal.playbook.code}: ${status.label}",
            "Key ${signal.idempotencyKey} · Realized ${realizedR?.let { String.format(Locale.US, "%.2fR", it) } ?: "-"}"
        )
        if (_snapshot.value.activeSignal?.idempotencyKey == signal.idempotencyKey &&
            status != SignalStatus.ACTIVE && status != SignalStatus.EXECUTED
        ) {
            _snapshot.update { it.copy(activeSignal = null) }
        }
    }

    suspend fun resetDrawdownPeriod(period: String) {
        var anchorEquity = currentConfig.equityUsd
        settingsStore.updateConfig { cfg ->
            anchorEquity = cfg.equityUsd
            when (period) {
                "DAILY" -> cfg.copy(dailyStartEquityUsd = cfg.equityUsd, dailyRealizedPnlUsd = 0.0)
                "WEEKLY" -> cfg.copy(weeklyStartEquityUsd = cfg.equityUsd, weeklyRealizedPnlUsd = 0.0)
                else -> cfg.copy(monthlyStartEquityUsd = cfg.equityUsd, monthlyRealizedPnlUsd = 0.0)
            }
        }
        logAudit("INFO", "Reset Drawdown $period", "Patokan ekuitas diperbarui ke $${String.format(Locale.US, "%.2f", anchorEquity)}.")
    }

    suspend fun saveConfig(transform: (EngineConfig) -> EngineConfig) {
        settingsStore.updateConfig(transform)
    }

    suspend fun resetAdaptiveAndShadow() {
        initJob.join()
        recomputeMutex.withLock {
            shadowWins = 0
            shadowLosses = 0
            shadowNetR = 0.0
            activeShadows.clear()
            activeSoloShadows.clear()
            lastNotifiedConfluenceKey = null
            lastConfluenceAlertAtMs = 0L
            lastConfluenceAlertDir = null
            adaptiveStats = AdaptiveWeightTracker.emptyMap()
            soloEngineStats = AdaptiveWeightTracker.emptyMap()
            bocpdShadowState = ZuhriShadowCoordinator.BocpdShadowState()
            tournamentLiveState = com.example.core.TournamentLiveState(autoElimEnabled = tournamentLiveState.autoElimEnabled)
            beProtectedKeys.clear()
            runCatching {
                settingsStore.saveShadowStats(0, 0, 0.0)
                settingsStore.saveAdaptiveWeightsJson(AdaptiveWeightTracker.serialize(adaptiveStats))
                settingsStore.saveSoloEngineStatsJson(AdaptiveWeightTracker.serialize(soloEngineStats))
                settingsStore.saveBocpdShadowStateJson(ZuhriShadowCoordinator.encodeBocpdShadowState(bocpdShadowState))
                settingsStore.saveTournamentStateJson(com.example.core.QuantTournamentEngine.encodeLiveState(tournamentLiveState))
                settingsStore.saveBeProtectedKeys(emptySet())
            }
            persistRuntimeStateLocked()
            _snapshot.update {
                it.copy(
                    shadowSummary = "Belum ada hasil shadow live (baru direset).",
                    adaptiveWeightsSummary = AdaptiveWeightTracker.formatSummary(adaptiveStats),
                    liveEngineLeaderboard = LiveEngineRecapCalculator.rankEngines(soloEngineStats, adaptiveStats, emptyMap()),
                    confluenceEngineLeaderboard = LiveEngineRecapCalculator.rankEngines(adaptiveStats, adaptiveStats, emptyMap()),
                    bocpdShadowStat = bocpdShadowState.stat,
                    bocpdOpenShadowDir = null,
                    bocpdOpenShadowBe = false,
                    tournamentLiveRows = com.example.core.QuantTournamentEngine.buildLiveRows(tournamentLiveState, it.tournamentSignals),
                    soloLiveTradesTotal = 0,
                    soloLiveActiveCount = 0
                )
            }
        }
        logAudit("INFO", "Reset Bobot Adaptif & Shadow", "Statistik Shadow Live, rekap solo, dan bobot 11 mesin dikembalikan ke 1.00× netral.")
    }

    suspend fun setTournamentAutoElim(enabled: Boolean) {
        recomputeMutex.withLock {
            val next = tournamentLiveState.copy(autoElimEnabled = enabled)
            val (recs, _) = com.example.core.QuantTournamentEngine.applyLiveElimination(next.records, enabled)
            tournamentLiveState = next.copy(records = recs)
            runCatching {
                settingsStore.saveTournamentStateJson(com.example.core.QuantTournamentEngine.encodeLiveState(tournamentLiveState))
            }
            _snapshot.update {
                it.copy(
                    tournamentAutoElimEnabled = enabled,
                    tournamentLiveRows = com.example.core.QuantTournamentEngine.buildLiveRows(tournamentLiveState, it.tournamentSignals)
                )
            }
        }
    }

    suspend fun applyTournamentReport(report: com.example.core.TournamentReport) {
        recomputeMutex.withLock {
            tournamentLiveState = com.example.core.QuantTournamentEngine.applyWalkForwardElimination(tournamentLiveState, report)
            runCatching {
                settingsStore.saveTournamentStateJson(com.example.core.QuantTournamentEngine.encodeLiveState(tournamentLiveState))
            }
            _snapshot.update {
                it.copy(
                    tournamentLiveRows = com.example.core.QuantTournamentEngine.buildLiveRows(tournamentLiveState, it.tournamentSignals)
                )
            }
        }
    }

    suspend fun resetTournamentState() {
        recomputeMutex.withLock {
            tournamentLiveState = com.example.core.TournamentLiveState(autoElimEnabled = tournamentLiveState.autoElimEnabled)
            runCatching {
                settingsStore.saveTournamentStateJson(com.example.core.QuantTournamentEngine.encodeLiveState(tournamentLiveState))
            }
            _snapshot.update {
                it.copy(
                    tournamentLiveRows = com.example.core.QuantTournamentEngine.buildLiveRows(tournamentLiveState, it.tournamentSignals)
                )
            }
        }
        logAudit("INFO", "Reset Turnamen Kuant", "Seluruh 11 mesin rival ortogonal dikembalikan ke status aktif.")
    }

    suspend fun getAllSignalsOnce(): List<TradingSignal> {
        return withContext(Dispatchers.IO) {
            database.signalDao().getAllSignalsOnce().map { it.toDomain() }
        }
    }

    suspend fun exportBackupJson(): String {
        initJob.join()
        return recomputeMutex.withLock {
            val allSignals = withContext(Dispatchers.IO) {
                database.signalDao().getAllSignalsOnce().map { it.toDomain() }
            }
            val cfg = settingsStore.configFlow.first()
            val soloStatsJson = runCatching { settingsStore.loadSoloEngineStatsJson() }.getOrNull().orEmpty()
            val hypJson = runCatching { settingsStore.loadHypothesisRegistryJson() }.getOrNull().orEmpty()
            val journalNotesJson = runCatching { exportJournalNotesJson?.invoke().orEmpty() }.getOrDefault("")
            val encoded = BackupSerializer.encode(
                BackupPayload(
                    version = 1,
                    exportedAtMs = System.currentTimeMillis(),
                    signals = allSignals,
                    adaptiveWeightsJson = AdaptiveWeightTracker.serialize(adaptiveStats),
                    shadowWins = shadowWins,
                    shadowLosses = shadowLosses,
                    shadowNetR = shadowNetR,
                    equityUsd = cfg.equityUsd,
                    baseRiskPct = cfg.baseRiskPct,
                    brokerSpreadOffsetUsd = cfg.brokerSpreadOffsetUsd,
                    brokerPriceOffsetUsd = cfg.brokerPriceOffsetUsd,
                    minConfluenceAlerts = cfg.minConfluenceAlerts,
                    soloEngineStatsJson = soloStatsJson,
                    hypothesisRegistryJson = hypJson,
                    dailyRealizedPnlUsd = cfg.dailyRealizedPnlUsd,
                    weeklyRealizedPnlUsd = cfg.weeklyRealizedPnlUsd,
                    monthlyRealizedPnlUsd = cfg.monthlyRealizedPnlUsd,
                    serviceEnabled = cfg.serviceEnabled,
                    muteM15V1Alerts = cfg.muteM15V1Alerts,
                    signalJournalNotesJson = journalNotesJson
                )
            )
            encoded
        }
    }

    suspend fun loadLastBackupExportMs(): Long {
        return runCatching { settingsStore.loadLastBackupExportMs() }.getOrDefault(0L)
    }

    suspend fun markBackupExportCompleted(epochMs: Long = System.currentTimeMillis()) {
        runCatching { settingsStore.saveLastBackupExportMs(epochMs) }
    }

    suspend fun importBackupJson(rawJson: String): Result<Int> {
        val payload = BackupSerializer.decode(rawJson)
            ?: return Result.failure(IllegalArgumentException("Format, checksum SHA-256, atau rentang nilai file backup JSON tidak valid."))
        val restoredWeights = if (payload.adaptiveWeightsJson.isBlank()) {
            AdaptiveWeightTracker.emptyMap()
        } else {
            val parsed = AdaptiveWeightTracker.deserializeStrict(payload.adaptiveWeightsJson)
                ?: return Result.failure(IllegalArgumentException("Field adaptiveWeightsJson pada file backup rusak atau tidak valid."))
            parsed
        }
        val restoredSoloStats = if (payload.soloEngineStatsJson.isBlank()) {
            null
        } else {
            AdaptiveWeightTracker.deserializeStrict(payload.soloEngineStatsJson)
                ?: return Result.failure(IllegalArgumentException("Field soloEngineStatsJson pada file backup rusak atau tidak valid."))
        }
        initJob.join()
        val persistFailure: Throwable? = recomputeMutex.withLock {
            try {
                val openSignalKeys = withContext(Dispatchers.IO) {
                    database.signalDao().insertAllIfAbsent(payload.signals.map { SignalEntity.fromDomain(it) })
                    database.signalDao().getOpenSignals().map { it.idempotencyKey }.toSet()
                }
                settingsStore.saveShadowStats(payload.shadowWins, payload.shadowLosses, payload.shadowNetR)
                settingsStore.saveAdaptiveWeightsJson(AdaptiveWeightTracker.serialize(restoredWeights))
                if (restoredSoloStats != null) {
                    settingsStore.saveSoloEngineStatsJson(AdaptiveWeightTracker.serialize(restoredSoloStats))
                    soloEngineStats = restoredSoloStats
                }
                if (payload.hypothesisRegistryJson.isNotBlank()) {
                    settingsStore.saveHypothesisRegistryJson(payload.hypothesisRegistryJson)
                }
                if (payload.signalJournalNotesJson.isNotBlank()) {
                    runCatching { importJournalNotesJson?.invoke(payload.signalJournalNotesJson) }
                }
                // Preserve BE protections strictly for signals that are still open
                val retainedBe = beProtectedKeys.filter { it in openSignalKeys }.toSet()
                settingsStore.saveBeProtectedKeys(retainedBe)
                settingsStore.updateConfig { cfg ->
                    cfg.copy(
                        equityUsd = payload.equityUsd,
                        baseRiskPct = payload.baseRiskPct,
                        brokerSpreadOffsetUsd = payload.brokerSpreadOffsetUsd,
                        brokerPriceOffsetUsd = payload.brokerPriceOffsetUsd,
                        minConfluenceAlerts = payload.minConfluenceAlerts.coerceIn(2, 11),
                        dailyRealizedPnlUsd = payload.dailyRealizedPnlUsd ?: cfg.dailyRealizedPnlUsd,
                        weeklyRealizedPnlUsd = payload.weeklyRealizedPnlUsd ?: cfg.weeklyRealizedPnlUsd,
                        monthlyRealizedPnlUsd = payload.monthlyRealizedPnlUsd ?: cfg.monthlyRealizedPnlUsd,
                        serviceEnabled = payload.serviceEnabled ?: cfg.serviceEnabled,
                        muteM15V1Alerts = payload.muteM15V1Alerts ?: cfg.muteM15V1Alerts
                    )
                }

                shadowWins = payload.shadowWins
                shadowLosses = payload.shadowLosses
                shadowNetR = payload.shadowNetR
                adaptiveStats = restoredWeights
                activeShadows.clear()
                beProtectedKeys.clear()
                beProtectedKeys.addAll(retainedBe)
                entryEquityMap.clear()
                appliedPnlMap.clear()
                lastNotifiedConfluenceKey = null
                lastConfluenceAlertAtMs = 0L
                lastConfluenceAlertDir = null
                lastMilestoneTp1Key = null
                lastMilestoneSlKey = null
                lastMilestoneBeKey = null
                persistRuntimeStateLocked()

                val total = shadowWins + shadowLosses
                val wr = if (total > 0) (shadowWins.toDouble() / total) * 100.0 else 0.0
                val summary = if (total == 0) {
                    "Belum ada hasil shadow live (menunggu sinyal searah aman)."
                } else {
                    String.format(Locale.US, "%dW/%dL (%.0f%% · %+.2fR)", shadowWins, shadowLosses, wr, shadowNetR)
                }
                _snapshot.value = _snapshot.value.copy(
                    shadowSummary = summary,
                    adaptiveWeightsSummary = AdaptiveWeightTracker.formatSummary(adaptiveStats)
                )
                null
            } catch (e: Exception) {
                e
            }
        }
        if (persistFailure != null) {
            logAudit("GATE", "Restore Backup Gagal", persistFailure.message ?: "Gagal menulis data ke penyimpanan lokal.")
            return Result.failure(persistFailure)
        }
        logAudit("INFO", "Restore Backup Berhasil", "Memulihkan ${payload.signals.size} sinyal, bobot adaptif, dan pengaturan risiko.")
        return Result.success(payload.signals.size)
    }

    fun testVoiceAlert(direction: SignalDirection) {
        notifier.testVoiceAlert(direction)
    }

    suspend fun loadHypothesisRegistry(): List<BacktestHypothesisRecord> {
        val raw = runCatching { settingsStore.loadHypothesisRegistryJson() }.getOrNull()
        return HypothesisRegistryCodec.decode(raw)
    }

    suspend fun saveHypothesisRegistry(records: List<BacktestHypothesisRecord>) {
        val encoded = HypothesisRegistryCodec.encode(records.take(HypothesisRegistryCodec.MAX_RECORDS))
        settingsStore.saveHypothesisRegistryJson(encoded)
    }

    suspend fun logAudit(level: String, title: String, detail: String) {
        val now = System.currentTimeMillis()
        val checksum = Indicators.sha256Short("$now|$level|$title|$detail")
        withContext(Dispatchers.IO) {
            database.auditLogDao().insert(
                AuditLogEntity(
                    timestampMs = now,
                    level = level,
                    title = title,
                    detail = detail,
                    checksum = checksum
                )
            )
            database.auditLogDao().pruneOldest()
        }
    }

    private suspend fun runLongevityMaintenanceIfNeeded(nowMs: Long) {
        if (lastMaintenanceRunMs > 0L && nowMs - lastMaintenanceRunMs < 24L * 60L * 60_000L) return
        lastMaintenanceRunMs = nowMs
        var prunedFiles = 0
        withContext(Dispatchers.IO) {
            runCatching {
                database.signalDao().pruneOldestClosed()
                if (pruneOrphanJournalNotes != null) {
                    val validKeys = database.signalDao().getAllSignalsOnce().map { it.idempotencyKey }.toSet()
                    pruneOrphanJournalNotes.invoke(validKeys)
                }
            }
            runCatching { database.auditLogDao().pruneOldest() }
            val dirs = buildList {
                exportCacheDir?.let { add(File(it, "exports")) }
                cacheDir?.let { add(File(it, "exports")) }
            }
            if (dirs.isNotEmpty()) {
                prunedFiles = AppHealthMonitor.pruneStaleExportFiles(dirs, nowMs = nowMs)
            }
        }
        AppHealthMonitor.recordMaintenance(prunedFiles, nowMs)
    }

    private suspend fun handleActiveSignalMilestoneAlerts(
        activeSig: TradingSignal?,
        effectiveQuote: LiveQuote?,
        staleSec: Double,
        maxStaleAllowedSec: Double,
        config: EngineConfig,
        isQuietNow: Boolean
    ): Boolean {
        val decision = ZuhriShadowCoordinator.evaluateMilestoneAlert(
            activeSig = activeSig,
            effectiveQuote = effectiveQuote,
            staleSec = staleSec,
            maxStaleAllowedSec = maxStaleAllowedSec,
            brokerPriceOffsetUsd = config.brokerPriceOffsetUsd,
            isBeArmed = activeSig != null && activeSig.idempotencyKey in beProtectedKeys,
            lastMilestoneSlKey = lastMilestoneSlKey,
            lastMilestoneTp1Key = lastMilestoneTp1Key,
            lastMilestoneBeKey = lastMilestoneBeKey
        ) ?: return false

        val sigKey = activeSig?.idempotencyKey ?: return false
        when (decision.type) {
            ZuhriShadowCoordinator.MilestoneType.SL_OR_BE -> lastMilestoneSlKey = sigKey
            ZuhriShadowCoordinator.MilestoneType.TP1 -> lastMilestoneTp1Key = sigKey
            ZuhriShadowCoordinator.MilestoneType.ONE_R_BE -> lastMilestoneBeKey = sigKey
        }
        logAudit(decision.auditLevel, decision.auditTitle, decision.message)
        if (config.notifyOnSignal && !config.muteM15V1Alerts) {
            notifier.notifyTradeMilestone(decision.notificationTitle, decision.message)
        }
        if (config.voiceAlertOnConfluence && !config.muteM15V1Alerts && !isQuietNow) {
            notifier.speakTradeMilestone(decision.speechId, decision.speechEn)
        }
        return true
    }

    private fun effectivePollIntervalSec(config: EngineConfig): Int {
        val base = config.pollingIntervalSec.coerceIn(8, 30)
        return if (RuntimeStabilityGuard.isAppInForeground) base else maxOf(base, 20)
    }

    private fun <V> putBounded(map: LinkedHashMap<String, V>, key: String, value: V, maxEntries: Int = 500) {
        map[key] = value
        val iter = map.entries.iterator()
        while (map.size > maxEntries && iter.hasNext()) {
            iter.next()
            iter.remove()
        }
    }

    private fun addBoundedKey(set: MutableSet<String>, key: String, maxEntries: Int = 500): Boolean {
        val added = set.add(key)
        if (added && set.size > maxEntries) {
            val iter = set.iterator()
            while (set.size > maxEntries && iter.hasNext()) {
                iter.next()
                iter.remove()
            }
        }
        return added
    }
}