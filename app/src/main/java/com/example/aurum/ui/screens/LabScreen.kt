package com.example.aurum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.aurum.data.local.ExperimentLogEntity
import com.example.aurum.data.local.KillSwitchConfigEntity
import com.example.aurum.domain.GrowthLoopSnapshot
import com.example.aurum.domain.KillSwitchEvaluation
import com.example.aurum.domain.MonteCarloParams
import com.example.aurum.domain.MonteCarloResult
import com.example.aurum.domain.PositionSizingInput
import com.example.aurum.domain.PositionSizingResult
import com.example.aurum.ui.LabToolTab
import com.example.aurum.ui.components.SectionHeader
import com.example.aurum.ui.components.SegmentedSwitch
import com.example.aurum.ui.screens.lab.AuditKillSwitchTab
import com.example.aurum.ui.screens.lab.MonteCarloTab
import com.example.aurum.ui.screens.lab.RiskCalculatorTab
import com.example.aurum.ui.theme.ObsidianBg

@Composable
fun LabScreen(
    activeTool: LabToolTab,
    onSelectTool: (LabToolTab) -> Unit,
    checklistState: Map<String, Boolean>,
    killSwitchConfig: KillSwitchConfigEntity,
    killSwitchEval: KillSwitchEvaluation,
    positionInput: PositionSizingInput,
    positionResult: PositionSizingResult,
    mcParams: MonteCarloParams,
    mcResult: MonteCarloResult,
    isSimulating: Boolean,
    experiments: List<ExperimentLogEntity>,
    growthSnapshot: GrowthLoopSnapshot = GrowthLoopSnapshot(),
    useVaultEmpiricalR: Boolean = true,
    onSyncFromVault: () -> Unit = {},
    onApplyGrowthRisk: () -> Unit = {},
    onToggleUseVaultR: (Boolean) -> Unit = {},
    onToggleChecklist: (String, Boolean) -> Unit,
    onResetChecklist: () -> Unit,
    onUpdateKillSwitch: ((KillSwitchConfigEntity) -> KillSwitchConfigEntity) -> Unit,
    onUpdatePositionInput: ((PositionSizingInput) -> PositionSizingInput) -> Unit,
    onUpdateMcParams: ((MonteCarloParams) -> MonteCarloParams) -> Unit,
    onRunMc: (Boolean) -> Unit,
    onSaveExperiment: (String, String, String, String) -> Unit,
    onDeleteExperiment: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .testTag("lab_screen_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SectionHeader(
                kicker = "Bagian 6 • Meja Validasi",
                title = when (activeTool) {
                    LabToolTab.AUDIT -> "Audit & Kill-Switch"
                    LabToolTab.RISK -> "Kalkulator Lot & Risiko"
                    LabToolTab.MONTE_CARLO -> "Simulator Monte Carlo"
                },
            )
            Spacer(modifier = Modifier.height(12.dp))
            SegmentedSwitch(
                options = LabToolTab.entries.map { it.label },
                selectedIndex = activeTool.ordinal,
                onSelect = { idx -> onSelectTool(LabToolTab.entries[idx]) },
                tagPrefix = "lab_segment",
            )
        }

        item {
            when (activeTool) {
                LabToolTab.AUDIT -> AuditKillSwitchTab(
                    checklistState = checklistState,
                    killSwitchConfig = killSwitchConfig,
                    killSwitchEval = killSwitchEval,
                    growthSnapshot = growthSnapshot,
                    onSyncFromVault = onSyncFromVault,
                    onToggleChecklist = onToggleChecklist,
                    onResetChecklist = onResetChecklist,
                    onUpdateKillSwitch = onUpdateKillSwitch,
                )
                LabToolTab.RISK -> RiskCalculatorTab(
                    input = positionInput,
                    result = positionResult,
                    growthSnapshot = growthSnapshot,
                    onApplyGrowthRisk = onApplyGrowthRisk,
                    onUpdateInput = onUpdatePositionInput,
                )
                LabToolTab.MONTE_CARLO -> MonteCarloTab(
                    params = mcParams,
                    result = mcResult,
                    isSimulating = isSimulating,
                    experiments = experiments,
                    vaultClosedCount = growthSnapshot.closedTradesCount,
                    useVaultEmpiricalR = useVaultEmpiricalR,
                    onToggleUseVaultR = onToggleUseVaultR,
                    onUpdateParams = onUpdateMcParams,
                    onRunSimulation = onRunMc,
                    onSaveExperiment = onSaveExperiment,
                    onDeleteExperiment = onDeleteExperiment,
                )
            }
        }
    }
}
