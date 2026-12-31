package com.example.aurum.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ZuhriApp
import com.example.aurum.data.local.AurumDatabase
import com.example.aurum.data.local.ExperimentLogEntity
import com.example.aurum.data.local.KillSwitchConfigEntity
import com.example.aurum.data.local.LocalWorkspaceRepository
import com.example.aurum.domain.ContextualLearningEngine
import com.example.aurum.domain.GoldSessionSnapshot
import com.example.aurum.domain.GrowthLoopEngine
import com.example.aurum.domain.GrowthLoopSnapshot
import com.example.aurum.domain.KillSwitchEvaluation
import com.example.aurum.domain.KillSwitchEvaluator
import com.example.aurum.domain.LearningMemorySnapshot
import com.example.aurum.domain.MonteCarloParams
import com.example.aurum.domain.MonteCarloResult
import com.example.aurum.domain.MonteCarloSimulator
import com.example.aurum.domain.PositionRiskCalculator
import com.example.aurum.domain.PositionSizingInput
import com.example.aurum.domain.PositionSizingResult
import com.example.aurum.domain.SessionClockEngine
import com.example.core.RuntimeStabilityGuard
import com.example.core.TradingSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class NavTab {
    HOME, MODELS, ENGINES, LAB
}

enum class LabToolTab(val label: String) {
    AUDIT("Audit"),
    RISK("Lot & R:R"),
    MONTE_CARLO("Monte Carlo")
}

class AurumViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: LocalWorkspaceRepository = LocalWorkspaceRepository(
        AurumDatabase.getInstance(application).aurumDao()
    )

    private val safeScopeContext = RuntimeStabilityGuard.safeCoroutineHandler
    // Dedicated flush scope survives viewModelScope cancellation in onCleared()
    private val flushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + safeScopeContext)

    val checklistState: StateFlow<Map<String, Boolean>> = repository.checklistState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val workflowState: StateFlow<Map<Int, Boolean>> = repository.workflowState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    // Optimistic in-memory kill-switch config so slider drags run at 60-120fps without Room disk spam
    private val _killSwitchConfig = MutableStateFlow(KillSwitchConfigEntity())
    val killSwitchConfig: StateFlow<KillSwitchConfigEntity> = _killSwitchConfig.asStateFlow()

    val killSwitchEvaluation: StateFlow<KillSwitchEvaluation> = _killSwitchConfig
        .map { KillSwitchEvaluator.evaluate(it) }
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            KillSwitchEvaluator.evaluate(KillSwitchConfigEntity())
        )

    val experiments: StateFlow<List<ExperimentLogEntity>> = repository.experiments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _sessionSnapshot = MutableStateFlow(SessionClockEngine.currentSnapshot())
    val sessionSnapshot: StateFlow<GoldSessionSnapshot> = _sessionSnapshot.asStateFlow()

    private val _activeTab = MutableStateFlow(NavTab.HOME)
    val activeTab: StateFlow<NavTab> = _activeTab.asStateFlow()

    private val _activeLabTool = MutableStateFlow(LabToolTab.AUDIT)
    val activeLabTool: StateFlow<LabToolTab> = _activeLabTool.asStateFlow()

    // Position Sizing state (synced from GoldNote XAU SettingsStore on startup!)
    private val _positionInput = MutableStateFlow(PositionSizingInput())
    val positionInput: StateFlow<PositionSizingInput> = _positionInput.asStateFlow()

    val positionResult: StateFlow<PositionSizingResult> = _positionInput
        .map { PositionRiskCalculator.calculate(it) }
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            PositionRiskCalculator.calculate(PositionSizingInput())
        )

    // Monte Carlo state (initial run happens off-main-thread inside init — zero startup freeze!)
    private val _mcParams = MutableStateFlow(MonteCarloParams())
    val mcParams: StateFlow<MonteCarloParams> = _mcParams.asStateFlow()

    private val _mcResult = MutableStateFlow(
        MonteCarloResult(
            samplePaths = emptyList(),
            p5Curve = listOf(100f, 100f),
            p50Curve = listOf(100f, 100f),
            p95Curve = listOf(100f, 100f),
            medianFinalEquityPct = 0.0,
            p5FinalEquityPct = 0.0,
            p95FinalEquityPct = 0.0,
            medianMaxDrawdownPct = 0.0,
            p95MaxDrawdownPct = 0.0,
            riskOfRuinPct = 0.0,
            expectancyR = 0.0,
            passesStressTest = true,
        )
    )
    val mcResult: StateFlow<MonteCarloResult> = _mcResult.asStateFlow()

    private val _isSimulating = MutableStateFlow(false)
    val isSimulating: StateFlow<Boolean> = _isSimulating.asStateFlow()

    // Closed-loop Vault connection: live real closed signals -> GrowthLoopEngine + Empirical Monte Carlo
    private val _useVaultEmpiricalR = MutableStateFlow(true)
    val useVaultEmpiricalR: StateFlow<Boolean> = _useVaultEmpiricalR.asStateFlow()

    private val vaultSignalsFlow = (application as? ZuhriApp)
        ?.database
        ?.signalDao()
        ?.observeSignals()
        ?.map { entities -> entities.map { it.toDomain() } }
        ?: flowOf(emptyList<TradingSignal>())

    private val _baseSettingsEquity = MutableStateFlow(1_000.0)
    private val _baseSettingsRisk = MutableStateFlow(0.50)

    val growthSnapshot: StateFlow<GrowthLoopSnapshot> = combine(
        vaultSignalsFlow,
        _baseSettingsEquity,
        _baseSettingsRisk,
        _killSwitchConfig,
    ) { signals, baseEq, baseRisk, ksCfg ->
        GrowthLoopEngine.evaluate(
            signals = signals,
            baseEquityUsd = baseEq,
            baseRiskPct = baseRisk,
            dailyLimitPct = ksCfg.dailyLimitPct,
            mcP95DrawdownPct = ksCfg.mcP95DrawdownPct,
            slippageRatio = ksCfg.slippageRatio,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            GrowthLoopSnapshot(),
        )

    val learningSnapshot: StateFlow<LearningMemorySnapshot> = vaultSignalsFlow
        .map { signals -> ContextualLearningEngine.analyze(signals) }
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            LearningMemorySnapshot(),
        )

    private var mcJob: Job? = null
    private var ksPersistJob: Job? = null
    private var hasPendingKsWrite = false
    private var hasHydratedKillSwitch = false

    init {
        viewModelScope.launch(safeScopeContext) {
            val saved = repository.killSwitchConfig.first()
            val settingsFlow = (application as? ZuhriApp)?.settingsStore?.configFlow
            val mainCfg = runCatching { settingsFlow?.first() }.getOrNull()
            if (!hasHydratedKillSwitch) {
                hasHydratedKillSwitch = true
                val syncedEquity = mainCfg?.equityUsd?.takeIf { it >= 10.0 } ?: saved.equityUsd
                val syncedRisk = mainCfg?.baseRiskPct?.takeIf { it in 0.1..5.0 } ?: saved.riskPerTradePct
                _baseSettingsEquity.value = syncedEquity
                _baseSettingsRisk.value = syncedRisk
                _killSwitchConfig.value = saved.copy(
                    equityUsd = syncedEquity,
                    riskPerTradePct = syncedRisk,
                )
                _positionInput.value = _positionInput.value.copy(
                    equityUsd = syncedEquity,
                    riskPct = syncedRisk,
                )
                _mcParams.value = _mcParams.value.copy(
                    riskPerTradePct = syncedRisk.coerceIn(0.25, 2.0),
                )
            }
            runMonteCarlo(randomizeSeed = false)

            // Keep Aurum Lab synchronized whenever equity or baseRiskPct changes in ControlScreen
            settingsFlow?.collect { cfg ->
                val eqChanged = cfg.equityUsd >= 10.0 && cfg.equityUsd != _baseSettingsEquity.value
                val riskChanged = cfg.baseRiskPct in 0.1..5.0 && cfg.baseRiskPct != _baseSettingsRisk.value
                if (eqChanged || riskChanged) {
                    if (eqChanged) _baseSettingsEquity.value = cfg.equityUsd
                    if (riskChanged) _baseSettingsRisk.value = cfg.baseRiskPct
                    _killSwitchConfig.value = _killSwitchConfig.value.copy(
                        equityUsd = if (eqChanged) cfg.equityUsd else _killSwitchConfig.value.equityUsd,
                        riskPerTradePct = if (riskChanged) cfg.baseRiskPct else _killSwitchConfig.value.riskPerTradePct,
                    )
                    _positionInput.value = _positionInput.value.copy(
                        equityUsd = if (eqChanged) cfg.equityUsd else _positionInput.value.equityUsd,
                        riskPct = if (riskChanged) cfg.baseRiskPct else _positionInput.value.riskPct,
                    )
                    if (riskChanged) {
                        _mcParams.value = _mcParams.value.copy(
                            riskPerTradePct = cfg.baseRiskPct.coerceIn(0.25, 2.0),
                        )
                    }
                }
            }
        }

        // Refresh DST-aware session clock every 30s only while app is in foreground
        viewModelScope.launch(safeScopeContext) {
            while (true) {
                delay(30_000L)
                if (RuntimeStabilityGuard.isAppInForeground) {
                    _sessionSnapshot.value = SessionClockEngine.currentSnapshot()
                }
            }
        }
    }

    fun selectTab(tab: NavTab) {
        _activeTab.value = tab
    }

    fun openLabTool(tool: LabToolTab) {
        _activeLabTool.value = tool
        _activeTab.value = NavTab.LAB
    }

    fun selectLabTool(tool: LabToolTab) {
        _activeLabTool.value = tool
    }

    fun toggleChecklist(id: String, checked: Boolean) {
        viewModelScope.launch(safeScopeContext) { repository.toggleChecklist(id, checked) }
    }

    fun resetChecklist() {
        viewModelScope.launch(safeScopeContext) { repository.resetChecklist() }
    }

    fun toggleWorkflowStep(stepNumber: Int, completed: Boolean) {
        viewModelScope.launch(safeScopeContext) { repository.toggleWorkflowStep(stepNumber, completed) }
    }

    fun resetWorkflow() {
        viewModelScope.launch(safeScopeContext) { repository.resetWorkflow() }
    }

    fun updateKillSwitchConfig(transform: (KillSwitchConfigEntity) -> KillSwitchConfigEntity) {
        val updated = transform(_killSwitchConfig.value)
        _killSwitchConfig.value = updated
        hasPendingKsWrite = true
        ksPersistJob?.cancel()
        ksPersistJob = viewModelScope.launch(Dispatchers.IO + safeScopeContext) {
            delay(300L)
            repository.saveKillSwitchConfig(updated)
            hasPendingKsWrite = false
        }
    }

    fun updatePositionInput(transform: (PositionSizingInput) -> PositionSizingInput) {
        val next = transform(_positionInput.value)
        _positionInput.value = next
        if (next.equityUsd != _killSwitchConfig.value.equityUsd ||
            next.riskPct != _killSwitchConfig.value.riskPerTradePct
        ) {
            updateKillSwitchConfig {
                it.copy(equityUsd = next.equityUsd, riskPerTradePct = next.riskPct)
            }
        }
    }

    fun updateMonteCarloParams(transform: (MonteCarloParams) -> MonteCarloParams) {
        _mcParams.value = transform(_mcParams.value)
    }

    fun toggleUseVaultEmpiricalR(enabled: Boolean) {
        _useVaultEmpiricalR.value = enabled
        runMonteCarlo(randomizeSeed = false)
    }

    fun syncKillSwitchFromVault() {
        val snap = growthSnapshot.value
        updateKillSwitchConfig {
            it.copy(
                equityUsd = snap.compoundedEquityUsd,
                dailyLossPct = snap.dailyLossPct.coerceIn(0.0, 5.0),
                currentDrawdownPct = snap.currentDrawdownPct.coerceIn(0.0, 30.0),
            )
        }
        _positionInput.value = _positionInput.value.copy(
            equityUsd = snap.compoundedEquityUsd,
        )
    }

    fun applyRecommendedGrowthRisk() {
        val snap = growthSnapshot.value
        val nextRisk = if (snap.recommendedRiskPct > 0.0) {
            snap.recommendedRiskPct.coerceIn(0.25, 2.5)
        } else {
            0.25
        }
        _positionInput.value = _positionInput.value.copy(
            equityUsd = snap.compoundedEquityUsd,
            riskPct = nextRisk,
        )
        updateKillSwitchConfig {
            it.copy(
                equityUsd = snap.compoundedEquityUsd,
                riskPerTradePct = nextRisk,
                dailyLossPct = snap.dailyLossPct.coerceIn(0.0, 5.0),
                currentDrawdownPct = snap.currentDrawdownPct.coerceIn(0.0, 30.0),
            )
        }
        _mcParams.value = _mcParams.value.copy(
            riskPerTradePct = nextRisk.coerceIn(0.25, 2.0),
        )
        runMonteCarlo(randomizeSeed = false)
    }

    fun runMonteCarlo(randomizeSeed: Boolean = false) {
        val params = if (randomizeSeed) {
            _mcParams.value.copy(seed = (System.currentTimeMillis() and 0xFFFFF).toInt())
        } else {
            _mcParams.value
        }
        _mcParams.value = params
        val empiricalPool = if (_useVaultEmpiricalR.value) {
            growthSnapshot.value.realizedRDistribution.takeIf { it.size >= 10 }
        } else {
            null
        }
        mcJob?.cancel()
        mcJob = viewModelScope.launch(safeScopeContext) {
            _isSimulating.value = true
            val result = withContext(Dispatchers.Default) {
                MonteCarloSimulator.run(params, empiricalRPool = empiricalPool)
            }
            _mcResult.value = result
            _isSimulating.value = false
        }
    }

    fun saveExperimentLog(
        strategyName: String,
        modelName: String,
        tacticName: String,
        notes: String,
    ) {
        val params = _mcParams.value
        val result = _mcResult.value
        viewModelScope.launch(safeScopeContext) {
            repository.addExperiment(
                ExperimentLogEntity(
                    strategyName = strategyName.trim().ifEmpty { "Uji XAU/USD Tanpa Nama" },
                    modelName = modelName,
                    tacticName = tacticName,
                    winRatePct = params.winRatePct,
                    avgWinR = params.avgWinR,
                    expectancyR = result.expectancyR,
                    maxDrawdownP95Pct = result.p95MaxDrawdownPct,
                    riskOfRuinPct = result.riskOfRuinPct,
                    topNRemoved = params.topNRemoved,
                    notes = notes.trim(),
                )
            )
        }
    }

    fun deleteExperiment(id: Long) {
        viewModelScope.launch(safeScopeContext) { repository.deleteExperiment(id) }
    }

    override fun onCleared() {
        if (hasPendingKsWrite) {
            val latest = _killSwitchConfig.value
            hasPendingKsWrite = false
            flushScope.launch {
                runCatching { repository.saveKillSwitchConfig(latest) }
            }
        }
        super.onCleared()
    }
}
