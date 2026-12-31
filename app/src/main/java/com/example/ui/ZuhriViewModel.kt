package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ZuhriApp
import com.example.core.AuditLogItem
import com.example.core.BacktestEngine
import com.example.core.BacktestHypothesisRecord
import com.example.core.BacktestPreset
import com.example.core.BacktestReport
import com.example.core.BasisCalibrator
import com.example.core.BocpdHawkesEngine
import com.example.core.BocpdHeadToHeadReport
import com.example.core.ChartTimeframe
import com.example.core.CsvOhlcImporter
import com.example.core.EngineConfig
import com.example.core.EngineSnapshot
import com.example.core.ForensicUiSummary
import com.example.core.HypothesisRegistryCodec
import com.example.core.ImportedOhlcDataset
import com.example.core.LotCalculationResult
import com.example.core.MonteCarloResult
import com.example.core.QuantTournamentEngine
import com.example.core.ResonanceMismatchResult
import com.example.core.RuntimeStabilityGuard
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.TournamentReport
import com.example.core.TournamentTimeframe
import com.example.core.TradingSignal
import com.example.core.ZfCoreEngine
import com.example.service.ZuhriSignalService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class NavTab(val label: String) {
    LIVE("Live"),
    SIGNALS("Sinyal"),
    ENGINE("Engine"),
    CALC("Hitung"),
    GUIDE("Panduan"),
    CONTROL("Kontrol")
}

class ZuhriViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ZuhriApp
    private val repo = app.repository

    val snapshot: StateFlow<EngineSnapshot> = repo.snapshot
    val config: StateFlow<EngineConfig> = repo.configFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = EngineConfig()
    )
    val signals: StateFlow<List<TradingSignal>> = repo.signalsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )
    val auditLogs: StateFlow<List<AuditLogItem>> = repo.auditLogsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _selectedTab = MutableStateFlow(NavTab.LIVE)
    val selectedTab: StateFlow<NavTab> = _selectedTab.asStateFlow()

    private val _selectedTimeframe = MutableStateFlow(ChartTimeframe.M15)
    val selectedTimeframe: StateFlow<ChartTimeframe> = _selectedTimeframe.asStateFlow()

    private val _showBlueprintSheet = MutableStateFlow(false)
    val showBlueprintSheet: StateFlow<Boolean> = _showBlueprintSheet.asStateFlow()

    private val _nowTickMs = MutableStateFlow(System.currentTimeMillis())
    val nowTickMs: StateFlow<Long> = _nowTickMs.asStateFlow()

    private val _isRefreshingCalendar = MutableStateFlow(false)
    val isRefreshingCalendar: StateFlow<Boolean> = _isRefreshingCalendar.asStateFlow()

    private val _monteCarloResult = MutableStateFlow<MonteCarloResult?>(null)
    val monteCarloResult: StateFlow<MonteCarloResult?> = _monteCarloResult.asStateFlow()

    private val _isRunningMc = MutableStateFlow(false)
    val isRunningMc: StateFlow<Boolean> = _isRunningMc.asStateFlow()

    private val _backtestReport = MutableStateFlow<BacktestReport?>(null)
    val backtestReport: StateFlow<BacktestReport?> = _backtestReport.asStateFlow()

    private val _backtestPreset = MutableStateFlow(BacktestPreset.ALL_ENGINES_RECAP)
    val backtestPreset: StateFlow<BacktestPreset> = _backtestPreset.asStateFlow()

    private val _backtestUseAtrTrail = MutableStateFlow(false)
    val backtestUseAtrTrail: StateFlow<Boolean> = _backtestUseAtrTrail.asStateFlow()

    private val _backtestFullHistory = MutableStateFlow(false)
    val backtestFullHistory: StateFlow<Boolean> = _backtestFullHistory.asStateFlow()

    private val _backtestCostMultiplier = MutableStateFlow(1.0)
    val backtestCostMultiplier: StateFlow<Double> = _backtestCostMultiplier.asStateFlow()

    private val _isRunningBacktest = MutableStateFlow(false)
    val isRunningBacktest: StateFlow<Boolean> = _isRunningBacktest.asStateFlow()

    private val _bocpdH2hReport = MutableStateFlow<BocpdHeadToHeadReport?>(null)
    val bocpdH2hReport: StateFlow<BocpdHeadToHeadReport?> = _bocpdH2hReport.asStateFlow()

    private val _isRunningBocpdH2h = MutableStateFlow(false)
    val isRunningBocpdH2h: StateFlow<Boolean> = _isRunningBocpdH2h.asStateFlow()

    private val _metaEdgeBacktestReport = MutableStateFlow<com.example.core.MetaEdgeBacktestReport?>(null)
    val metaEdgeBacktestReport: StateFlow<com.example.core.MetaEdgeBacktestReport?> = _metaEdgeBacktestReport.asStateFlow()

    private val _isRunningMetaBacktest = MutableStateFlow(false)
    val isRunningMetaBacktest: StateFlow<Boolean> = _isRunningMetaBacktest.asStateFlow()

    private val _tournamentReport = MutableStateFlow<TournamentReport?>(null)
    val tournamentReport: StateFlow<TournamentReport?> = _tournamentReport.asStateFlow()

    private val _isRunningTournament = MutableStateFlow(false)
    val isRunningTournament: StateFlow<Boolean> = _isRunningTournament.asStateFlow()

    private val _selectedTournamentTf = MutableStateFlow(TournamentTimeframe.H1)
    val selectedTournamentTf: StateFlow<TournamentTimeframe> = _selectedTournamentTf.asStateFlow()

    private val _selectiveBeV1 = MutableStateFlow(false)
    val selectiveBeV1: StateFlow<Boolean> = _selectiveBeV1.asStateFlow()

    private val _importedOhlc = MutableStateFlow<ImportedOhlcDataset?>(null)
    val importedOhlc: StateFlow<ImportedOhlcDataset?> = _importedOhlc.asStateFlow()

    private val _forensicSummary = MutableStateFlow<ForensicUiSummary?>(null)
    val forensicSummary: StateFlow<ForensicUiSummary?> = _forensicSummary.asStateFlow()

    private val _hypothesisHistory = MutableStateFlow<List<BacktestHypothesisRecord>>(emptyList())
    val hypothesisHistory: StateFlow<List<BacktestHypothesisRecord>> = _hypothesisHistory.asStateFlow()

    private val _lastBackupExportMs = MutableStateFlow(0L)
    val lastBackupExportMs: StateFlow<Long> = _lastBackupExportMs.asStateFlow()

    val resonanceMismatch: StateFlow<ResonanceMismatchResult> = combine(signals, config) { sigs, cfg ->
        val closed = sigs.filter {
            it.status == SignalStatus.WIN || it.status == SignalStatus.LOSS ||
                it.status == SignalStatus.BREAKEVEN || it.status == SignalStatus.TIME_STOP
        }
        val wins = closed.count { it.status == SignalStatus.WIN }
        val losses = closed.count { it.status == SignalStatus.LOSS }
        val decisive = wins + losses
        val liveWr = ZfCoreEngine.computeDecisiveWinRatePct(wins, losses) ?: cfg.oosBenchmarkWrPct
        ZfCoreEngine.computeResonanceMismatch(cfg.oosBenchmarkWrPct, liveWr, decisive)
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ZfCoreEngine.computeResonanceMismatch(44.0, 44.0, 0)
    )

    init {
        repo.startEngineLoop()
        viewModelScope.launch(RuntimeStabilityGuard.safeCoroutineHandler) {
            var wasForeground = true
            while (true) {
                val fg = RuntimeStabilityGuard.isAppInForeground
                if (fg) {
                    _nowTickMs.value = System.currentTimeMillis()
                    wasForeground = true
                    delay(1000L)
                } else {
                    if (wasForeground) {
                        wasForeground = false
                    }
                    // Sleep gently in background to avoid idle CPU wakeups and recomposition thrash
                    delay(5000L)
                }
            }
        }
        viewModelScope.launch {
            _hypothesisHistory.value = repo.loadHypothesisRegistry()
            _lastBackupExportMs.value = repo.loadLastBackupExportMs()
        }
    }

    private val tabHistory = ArrayDeque<NavTab>()

    fun selectTab(tab: NavTab) {
        val current = _selectedTab.value
        if (current != tab) {
            tabHistory.remove(tab)
            tabHistory.addLast(current)
            while (tabHistory.size > 8) tabHistory.removeFirst()
            _selectedTab.value = tab
        }
    }

    fun navigateBack() {
        val prev = tabHistory.removeLastOrNull()
        _selectedTab.value = prev ?: NavTab.LIVE
    }

    fun selectTimeframe(tf: ChartTimeframe) {
        _selectedTimeframe.value = tf
    }

    fun setBlueprintSheetVisible(visible: Boolean) {
        _showBlueprintSheet.value = visible
    }

    fun refreshNow() {
        viewModelScope.launch {
            repo.refreshAllNow()
        }
    }

    fun refreshCalendarNow() {
        if (_isRefreshingCalendar.value) return
        viewModelScope.launch {
            _isRefreshingCalendar.value = true
            try {
                repo.refreshCalendarNow()
            } finally {
                _isRefreshingCalendar.value = false
            }
        }
    }

    fun setServiceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repo.saveConfig { it.copy(serviceEnabled = enabled) }
            if (enabled) {
                ZuhriSignalService.start(app)
            } else {
                ZuhriSignalService.stop(app, keepEngineLoopAlive = true)
                repo.startEngineLoop()
            }
        }
    }

    fun startServiceIfConfigured() {
        viewModelScope.launch {
            val enabled = runCatching { repo.configFlow.first().serviceEnabled }.getOrDefault(false)
            if (enabled) {
                ZuhriSignalService.start(app)
            }
        }
    }

    fun triggerManualCooldown(minutes: Int) {
        viewModelScope.launch {
            repo.triggerCooldown(minutes, "Mode Dingin diaktifkan manual oleh operator.")
        }
    }

    fun unlockCooldown() {
        viewModelScope.launch {
            repo.unlockCooldownIfAllowed()
        }
    }

    fun resetDrawdown(period: String) {
        viewModelScope.launch {
            repo.resetDrawdownPeriod(period)
        }
    }

    fun updateSignalOutcome(signal: TradingSignal, status: SignalStatus, realizedR: Double?) {
        viewModelScope.launch {
            repo.updateSignalOutcome(signal, status, realizedR)
        }
    }

    fun updateConfig(transform: (EngineConfig) -> EngineConfig) {
        viewModelScope.launch {
            repo.saveConfig(transform)
        }
    }

    fun testVoiceAlert(direction: SignalDirection) {
        repo.testVoiceAlert(direction)
    }

    fun resetAdaptiveAndShadow() {
        viewModelScope.launch {
            repo.resetAdaptiveAndShadow()
        }
    }

    fun exportBackupJson(onReady: (String) -> Unit) {
        viewModelScope.launch {
            val json = withContext(Dispatchers.IO) {
                repo.exportBackupJson()
            }
            onReady(json)
        }
    }

    fun markBackupExportCompleted() {
        val now = System.currentTimeMillis()
        _lastBackupExportMs.value = now
        viewModelScope.launch(Dispatchers.IO) {
            repo.markBackupExportCompleted(now)
        }
    }

    fun importBackupJson(rawJson: String, onDone: (Result<Int>) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                repo.importBackupJson(rawJson)
            }
            onDone(result)
        }
    }

    fun getAllSignalsForCsv(onReady: (List<TradingSignal>) -> Unit) {
        viewModelScope.launch {
            val all = withContext(Dispatchers.IO) {
                runCatching { repo.getAllSignalsOnce() }.getOrDefault(signals.value)
            }
            onReady(all)
        }
    }

    fun computeLotPreview(
        equityUsd: Double,
        riskPct: Double,
        entry: Double,
        stopLoss: Double,
        slippageUsd: Double,
        contractSize: Double,
        commissionRt: Double,
        lotStep: Double,
        minLot: Double,
        openCorrRiskPct: Double,
        spreadUsd: Double = 0.0
    ): LotCalculationResult {
        return ZfCoreEngine.calculateSafeLotSize(
            equityUsd = equityUsd,
            riskPct = riskPct,
            entry = entry,
            stopLoss = stopLoss,
            slippageBufferUsd = slippageUsd,
            contractSizeOz = contractSize,
            commissionRtPerLot = commissionRt,
            lotStep = lotStep,
            minLot = minLot,
            openCorrelatedRiskPct = openCorrRiskPct,
            spreadUsd = spreadUsd
        )
    }

    fun ensureMonteCarloLoaded() {
        if (_monteCarloResult.value != null || _isRunningMc.value) return
        viewModelScope.launch {
            val savedCfg = runCatching { repo.configFlow.first() }.getOrDefault(EngineConfig())
            runMonteCarlo(
                winRatePct = savedCfg.oosBenchmarkWrPct.coerceIn(20.0, 90.0),
                avgRewardR = 1.65,
                riskPct = savedCfg.baseRiskPct.coerceIn(0.1, 3.0),
                costDragR = 0.08,
                iterations = 1000
            )
        }
    }

    fun runMonteCarlo(
        winRatePct: Double,
        avgRewardR: Double,
        riskPct: Double,
        costDragR: Double,
        iterations: Int = 1000
    ) {
        if (_isRunningMc.value) return
        _isRunningMc.value = true
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                ZfCoreEngine.runMonteCarloSimulation(
                    winRatePct = winRatePct,
                    avgRewardR = avgRewardR,
                    riskPerTradePct = riskPct,
                    costDragR = costDragR,
                    iterations = iterations
                )
            }
            _monteCarloResult.value = result
            _isRunningMc.value = false
        }
    }

    fun selectBacktestPreset(preset: BacktestPreset) {
        _backtestPreset.value = preset
    }

    fun setBacktestUseAtrTrail(useTrail: Boolean) {
        _backtestUseAtrTrail.value = useTrail
    }

    fun setBacktestFullHistory(fullHistory: Boolean) {
        _backtestFullHistory.value = fullHistory
    }

    fun setBacktestCostMultiplier(multiplier: Double) {
        _backtestCostMultiplier.value = multiplier.coerceIn(1.0, 5.0)
    }

    fun setSelectiveBeV1(enabled: Boolean) {
        _selectiveBeV1.value = enabled
    }

    fun importOhlcCsv(fileName: String, rawCsv: String): Result<ImportedOhlcDataset> {
        val result = CsvOhlcImporter.parse(fileName, rawCsv)
        result.onSuccess { ds -> _importedOhlc.value = ds }
        return result
    }

    fun clearImportedOhlc() {
        _importedOhlc.value = null
    }

    fun runBocpdHeadToHead() {
        if (_isRunningBocpdH2h.value) return
        _isRunningBocpdH2h.value = true
        viewModelScope.launch {
            val snap = snapshot.value
            val cfg = config.value
            val effectiveSpread = (snap.quote?.spreadPrice ?: 0.25) + cfg.brokerSpreadOffsetUsd.coerceAtLeast(0.0)
            val commPerOz = cfg.commissionRtPerLot / cfg.contractSizeOz.coerceAtLeast(1.0)
            val imported = _importedOhlc.value
            val report = withContext(Dispatchers.Default) {
                val rawH1 = when {
                    imported != null && imported.candlesH1.isNotEmpty() -> imported.candlesH1
                    app.repository.warmupH1Cache.size > snap.candlesH1.size -> app.repository.warmupH1Cache
                    else -> snap.candlesH1
                }
                val calH1 = BasisCalibrator.alignToSpot(rawH1, snap.quote).candles
                val b1 = BocpdHawkesEngine.runBacktest(
                    candles = calH1,
                    spreadUsd = effectiveSpread,
                    slippageUsd = cfg.slippageBufferUsd,
                    commissionPerOzUsd = commPerOz,
                    costMultiplier = 1.0,
                    timeframeLabel = "H1"
                )
                val b2 = BocpdHawkesEngine.runBacktest(
                    candles = calH1,
                    spreadUsd = effectiveSpread,
                    slippageUsd = cfg.slippageBufferUsd,
                    commissionPerOzUsd = commPerOz,
                    costMultiplier = 2.0,
                    timeframeLabel = "H1"
                )
                val note = when {
                    calH1.size <= BocpdHawkesEngine.MIN_WARMUP_BARS + 2 ->
                        "Data H1 belum cukup (${calH1.size} bar, butuh >${BocpdHawkesEngine.MIN_WARMUP_BARS + 2}). Tunggu warmup atau impor CSV."
                    b1.trades < 15 ->
                        "Sampel kecil (${b1.trades} trade, ${b1.spikesFiltered} spike tunggal difilter Hawkes). Lanjutkan shadow tracking live."
                    else ->
                        "Walk-forward kausal · ${b1.spikesFiltered} spike tunggal difilter Hawkes. Syarat naik kelas: profit positif di 2× biaya & konsisten di shadow live."
                }
                BocpdHeadToHeadReport(
                    computedAtMs = System.currentTimeMillis(),
                    datasetLabel = "H1 ${calH1.size} bar (Biaya 1× vs 2×)",
                    bocpd1x = b1,
                    bocpd2x = b2,
                    note = note
                )
            }
            _bocpdH2hReport.value = report
            _isRunningBocpdH2h.value = false
        }
    }

    fun runMetaEdgeBacktest() {
        if (_isRunningMetaBacktest.value) return
        _isRunningMetaBacktest.value = true
        viewModelScope.launch {
            val snap = snapshot.value
            val cfg = config.value
            val effectiveSpread = (snap.quote?.spreadPrice ?: 0.25) + cfg.brokerSpreadOffsetUsd.coerceAtLeast(0.0)
            val commPerOz = cfg.commissionRtPerLot / cfg.contractSizeOz.coerceAtLeast(1.0)
            val swapPerOz = if (cfg.isSwapFree) 0.0 else cfg.dailySwapUsdPerOz
            val imported = _importedOhlc.value
            val report = withContext(Dispatchers.Default) {
                val rawH1 = when {
                    imported != null && imported.candlesH1.isNotEmpty() -> imported.candlesH1
                    app.repository.warmupH1Cache.size > snap.candlesH1.size -> app.repository.warmupH1Cache
                    else -> snap.candlesH1
                }
                val calH1 = BasisCalibrator.alignToSpot(rawH1, snap.quote).candles
                com.example.core.MetaEdgeBacktestEngine.run(
                    candlesH1 = calH1,
                    spreadUsd = effectiveSpread,
                    slippageUsd = cfg.slippageBufferUsd,
                    commissionPerOzUsd = commPerOz,
                    dailySwapUsdPerOz = swapPerOz
                )
            }
            _metaEdgeBacktestReport.value = report
            _isRunningMetaBacktest.value = false
        }
    }

    fun setTournamentAutoElim(enabled: Boolean) {
        viewModelScope.launch {
            repo.setTournamentAutoElim(enabled)
        }
    }

    fun selectTournamentTimeframe(tf: TournamentTimeframe) {
        _selectedTournamentTf.value = tf
    }

    fun resetTournamentState() {
        _tournamentReport.value = null
        viewModelScope.launch {
            repo.resetTournamentState()
        }
    }

    fun runQuantTournament() {
        if (_isRunningTournament.value) return
        _isRunningTournament.value = true
        val tf = _selectedTournamentTf.value
        viewModelScope.launch {
            try {
                val snap = snapshot.value
                val cfg = config.value
                val effectiveSpread = (snap.quote?.spreadPrice ?: 0.25) + cfg.brokerSpreadOffsetUsd.coerceAtLeast(0.0)
                val commPerOz = cfg.commissionRtPerLot / cfg.contractSizeOz.coerceAtLeast(1.0)
                val imported = _importedOhlc.value
                val report = withContext(Dispatchers.Default) {
                    val rawH1 = when {
                        imported != null && imported.candlesH1.isNotEmpty() -> imported.candlesH1
                        app.repository.warmupH1Cache.size > snap.candlesH1.size -> app.repository.warmupH1Cache
                        else -> snap.candlesH1
                    }
                    val rawM15 = when {
                        imported != null && imported.candlesM15.isNotEmpty() -> imported.candlesM15
                        app.repository.warmupM15Cache.size > snap.candlesM15.size -> app.repository.warmupM15Cache
                        else -> snap.candlesM15
                    }
                    val calH1 = BasisCalibrator.alignToSpot(rawH1, snap.quote).candles
                    val calM15Res = BasisCalibrator.alignToSpot(rawM15, snap.quote)
                    val calM15 = calM15Res.candles
                    val arenaCandles = if (tf == TournamentTimeframe.H1) calH1 else calM15
                    val ctx = currentCoroutineContext()

                    QuantTournamentEngine.runWalkForwardTournament(
                        candles = arenaCandles,
                        spreadUsd = effectiveSpread,
                        slippageUsd = cfg.slippageBufferUsd,
                        commissionPerOzUsd = commPerOz,
                        timeframe = tf,
                        datasetLabel = "Arena ${tf.label} (${arenaCandles.size} bar)",
                        checkActive = { ctx.ensureActive() }
                    )
                }
                _tournamentReport.value = report
                repo.applyTournamentReport(report)
            } finally {
                _isRunningTournament.value = false
            }
        }
    }

    fun runHistoricalBacktest() {
        if (_isRunningBacktest.value) return
        _isRunningBacktest.value = true
        val preset = _backtestPreset.value
        val useAtrTrail = _backtestUseAtrTrail.value
        val useFullHistory = _backtestFullHistory.value
        val costMultiplier = _backtestCostMultiplier.value
        val useSelectiveBe = _selectiveBeV1.value
        val imported = _importedOhlc.value
        viewModelScope.launch {
            val snap = snapshot.value
            val cfg = config.value
            val effectiveSpread = (snap.quote?.spreadPrice ?: 0.25) + cfg.brokerSpreadOffsetUsd.coerceAtLeast(0.0)
            val commPerOz = cfg.commissionRtPerLot / cfg.contractSizeOz.coerceAtLeast(1.0)
            var wasAnomaly = false
            val (report, summary) = withContext(Dispatchers.Default) {
                val (calM15, calH1, calM5, offsetUsd, datasetLabel, has2023To2025) = if (imported != null) {
                    DatasetBundle(
                        m15 = imported.candlesM15,
                        h1 = imported.candlesH1,
                        m5 = emptyList(),
                        offsetUsd = 0.0,
                        label = "CSV ${imported.timeframeLabel} (${imported.candlesM15.size} bar)",
                        hasMultiRegime = imported.has2023To2025Coverage
                    )
                } else {
                    val sourceM15 = if (app.repository.warmupM15Cache.size > snap.candlesM15.size) {
                        app.repository.warmupM15Cache
                    } else snap.candlesM15
                    val sourceH1 = if (app.repository.warmupH1Cache.size > snap.candlesH1.size) {
                        app.repository.warmupH1Cache
                    } else snap.candlesH1
                    val calResM15 = BasisCalibrator.alignToSpot(sourceM15, snap.quote)
                    wasAnomaly = calResM15.wasSkippedAnomaly
                    val alignedH1 = when {
                        sourceM15.isEmpty() -> BasisCalibrator.alignToSpot(sourceH1, snap.quote).candles
                        calResM15.wasSkippedAnomaly -> sourceH1
                        else -> BasisCalibrator.applyOffset(sourceH1, calResM15.offsetUsd)
                    }
                    val alignedM5 = if (calResM15.wasSkippedAnomaly || snap.candlesM5.isEmpty()) {
                        snap.candlesM5
                    } else {
                        BasisCalibrator.applyOffset(snap.candlesM5, calResM15.offsetUsd)
                    }
                    DatasetBundle(
                        m15 = calResM15.candles,
                        h1 = alignedH1,
                        m5 = alignedM5,
                        offsetUsd = calResM15.offsetUsd,
                        label = "${snap.ohlcvSource.shortLabel} (${calResM15.candles.size} bar)",
                        hasMultiRegime = false
                    )
                }
                val effectiveDisableBe = if (useSelectiveBe) {
                    preset.disableBeEngines + setOf("PULSE-V V2", "ENTROPY-K V2")
                } else {
                    preset.disableBeEngines
                }
                val effectiveDailySwap = if (cfg.isSwapFree) 0.0 else cfg.dailySwapUsdPerOz.coerceIn(0.0, 5.0)
                val rawReport = BacktestEngine.run(
                    candlesM15 = calM15,
                    candlesH1 = calH1,
                    spreadUsd = effectiveSpread,
                    slippageUsd = cfg.slippageBufferUsd,
                    commissionPerOzUsd = commPerOz,
                    basisOffsetUsd = offsetUsd,
                    minSlPct = preset.minSlPct,
                    minConsensusEngines = preset.minConsensusEngines,
                    includePulseV = preset.includePulseV,
                    onlyPrimeSessions = preset.onlyPrimeSessions,
                    disableBeEngines = effectiveDisableBe,
                    profileLabel = if (useSelectiveBe) "${preset.shortLabel} · BE Selektif" else preset.shortLabel,
                    blockNyOpenWhipsaw = preset.blockNyOpenWhipsaw,
                    closeBeforeGap = true,
                    skipHighVoteExhaustion = preset.skipHighVoteExhaustion,
                    useOrthogonalV2 = preset == BacktestPreset.ORTHOGONAL_V2,
                    useAcademicV3 = preset == BacktestPreset.ACADEMIC_V3,
                    useAllEnginesRecap = preset == BacktestPreset.ALL_ENGINES_RECAP,
                    useTop5Proven = preset == BacktestPreset.TOP5_PROVEN,
                    useAtrTrailingStop = useAtrTrail,
                    dailySwapUsdPerOz = effectiveDailySwap,
                    candlesM5 = calM5,
                    fullHistory = useFullHistory,
                    costMultiplier = costMultiplier
                )
                val finalReport = if (wasAnomaly && imported == null) {
                    val rawOffset = BasisCalibrator.alignToSpot(
                        if (app.repository.warmupM15Cache.size > snap.candlesM15.size) app.repository.warmupM15Cache else snap.candlesM15,
                        snap.quote
                    ).rawOffsetUsd
                    rawReport.copy(
                        note = "PERINGATAN: Basis anomali dilewati (selisih raw ${String.format(Locale.US, "%+.0f", rawOffset)} USD). ${rawReport.note}"
                    )
                } else {
                    rawReport
                }
                val uiSummary = if (finalReport.rows.isNotEmpty()) {
                    CsvOhlcImporter.buildForensicSummary(finalReport, datasetLabel, has2023To2025)
                } else null
                finalReport to uiSummary
            }
            _backtestReport.value = report
            _forensicSummary.value = summary
            val isRow = report.inSampleRow
            val oosRow = report.outOfSampleRow
            if (report.barsTested >= 65 && isRow != null && oosRow != null) {
                val nowMs = System.currentTimeMillis()
                val idFmt = SimpleDateFormat("yyMMdd-HHmmss-SSS", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val rec = BacktestHypothesisRecord(
                    id = "HYP-${idFmt.format(Date(nowMs))}",
                    timestampMs = nowMs,
                    barsTested = report.barsTested,
                    spreadUsd = effectiveSpread,
                    slippageUsd = cfg.slippageBufferUsd,
                    commissionPerOzUsd = commPerOz,
                    isNetR = isRow.totalNetR,
                    oosNetR = oosRow.totalNetR,
                    oosWinRatePct = oosRow.winRatePct,
                    oosProfitFactor = oosRow.profitFactor,
                    oosMaxDdR = oosRow.maxDrawdownR,
                    costDragPerTradeR = report.costDragPerTradeR,
                    sourceTag = if (imported != null) "csv_import" else snap.ohlcvSource.shortLabel,
                    basisAnomalySkipped = wasAnomaly
                )
                val updated = (listOf(rec) + _hypothesisHistory.value).take(HypothesisRegistryCodec.MAX_RECORDS)
                _hypothesisHistory.value = updated
                runCatching { repo.saveHypothesisRegistry(updated) }
            }
            _isRunningBacktest.value = false
        }
    }

    fun clearHypothesisHistory() {
        viewModelScope.launch {
            _hypothesisHistory.value = emptyList()
            runCatching { repo.saveHypothesisRegistry(emptyList()) }
        }
    }

    fun warmupM15CacheSize(): Int = maxOf(app.repository.warmupM15Cache.size, snapshot.value.candlesM15.size)

    fun warmupH1CacheSize(): Int = maxOf(app.repository.warmupH1Cache.size, snapshot.value.candlesH1.size)

    fun enginePerfTelemetry(): Triple<Long, Long, Long> = repo.performanceTelemetry()

    private data class DatasetBundle(
        val m15: List<com.example.core.Candle>,
        val h1: List<com.example.core.Candle>,
        val m5: List<com.example.core.Candle> = emptyList(),
        val offsetUsd: Double,
        val label: String,
        val hasMultiRegime: Boolean
    )
}