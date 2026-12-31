package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.aurum.ui.AurumViewModel
import com.example.aurum.ui.NavTab as AurumNavTab
import com.example.aurum.ui.screens.EnginesScreen as AurumEnginesScreen
import com.example.aurum.ui.screens.HomeScreen as AurumHomeScreen
import com.example.aurum.ui.screens.LabScreen as AurumLabScreen
import com.example.aurum.ui.screens.ModelsScreen as AurumModelsScreen
import com.example.core.BlueprintReference
import com.example.ui.components.StatusPill
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CarbonSurface
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.DeepSlate
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.VoidObsidian

private enum class UnifiedGuideTab(val label: String) {
    ZF_CORE("ZF-Core V3"),
    HOME("Beranda A–Z"),
    MODELS("Model & Taktik"),
    ENGINES("Mesin & Alur"),
    LAB("Audit & Lab"),
}

@Composable
fun BlueprintSheet(
    onDismiss: () -> Unit,
    aurumViewModel: AurumViewModel = viewModel(),
) {
    // Full-screen Dialog avoids nested bottom-sheet drag conflicts with Monte Carlo / Kill-Switch sliders
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        UnifiedGuideContent(
            isModal = true,
            onDismiss = onDismiss,
            aurumViewModel = aurumViewModel,
            modifier = Modifier
                .fillMaxSize()
                .background(VoidObsidian)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        )
    }
}

@Composable
fun UnifiedGuideContent(
    isModal: Boolean = false,
    onDismiss: (() -> Unit)? = null,
    aurumViewModel: AurumViewModel = viewModel(),
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    var activeTab by remember { mutableStateOf(if (isModal) UnifiedGuideTab.ZF_CORE else UnifiedGuideTab.HOME) }

    Column(modifier = modifier.background(VoidObsidian)) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(if (isModal) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                .background(DeepSlate)
                .padding(start = 14.dp, end = if (isModal) 6.dp else 14.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isModal) "Blueprint & Panduan A–Z" else "Panduan Kuantitatif A–Z",
                        style = MaterialTheme.typography.titleMedium,
                        color = BullionGold,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusPill("v${com.example.BuildConfig.VERSION_NAME}", BullionGold, GoldContainer)
                }
                Text(
                    text = "Core-4 H1 · 11 Ortogonal · 21 Evaluasi BT · 6 Model · 7 Taktik · Audit & Lab",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
            }
            if (isModal && onDismiss != null) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("blueprint_close_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Tutup panduan",
                        tint = InkPrimary,
                    )
                }
            }
        }

        // Horizontal section tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DeepSlate)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            UnifiedGuideTab.entries.forEach { tab ->
                val selected = activeTab == tab
                FilterChip(
                    selected = selected,
                    onClick = { activeTab = tab },
                    label = { Text(tab.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = GoldContainer,
                        selectedLabelColor = BullionGold,
                        containerColor = CarbonSurface,
                        labelColor = InkSecondary,
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = HairlineBorder,
                        selectedBorderColor = BullionGold.copy(alpha = 0.65f),
                    ),
                    modifier = Modifier.testTag("guide_tab_${tab.name.lowercase()}"),
                )
            }
        }

        HorizontalDivider(color = HairlineBorder)

        // Active view body — StateFlows collected strictly inside the active tab host
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                UnifiedGuideTab.ZF_CORE -> ZfCoreBlueprintContent(
                    onOpenPanduanAZ = { activeTab = UnifiedGuideTab.HOME },
                    onOpenAuditLab = { activeTab = UnifiedGuideTab.LAB },
                )
                UnifiedGuideTab.HOME -> AurumHomeTabHost(
                    aurumViewModel = aurumViewModel,
                    onOpenLabTool = { tool ->
                        aurumViewModel.selectLabTool(tool)
                        activeTab = UnifiedGuideTab.LAB
                    },
                    onNavigateTab = { target ->
                        activeTab = when (target) {
                            AurumNavTab.HOME -> UnifiedGuideTab.HOME
                            AurumNavTab.MODELS -> UnifiedGuideTab.MODELS
                            AurumNavTab.ENGINES -> UnifiedGuideTab.ENGINES
                            AurumNavTab.LAB -> UnifiedGuideTab.LAB
                        }
                    },
                )
                UnifiedGuideTab.MODELS -> AurumModelsScreen()
                UnifiedGuideTab.ENGINES -> AurumEnginesTabHost(
                    aurumViewModel = aurumViewModel,
                    onOpenLabTool = { tool ->
                        aurumViewModel.selectLabTool(tool)
                        activeTab = UnifiedGuideTab.LAB
                    },
                )
                UnifiedGuideTab.LAB -> AurumLabTabHost(aurumViewModel = aurumViewModel)
            }
        }
    }
}

@Composable
private fun AurumHomeTabHost(
    aurumViewModel: AurumViewModel,
    onOpenLabTool: (com.example.aurum.ui.LabToolTab) -> Unit,
    onNavigateTab: (AurumNavTab) -> Unit,
) {
    val sessionSnapshot by aurumViewModel.sessionSnapshot.collectAsStateWithLifecycle()
    val checklistState by aurumViewModel.checklistState.collectAsStateWithLifecycle()
    val workflowState by aurumViewModel.workflowState.collectAsStateWithLifecycle()
    val killSwitchConfig by aurumViewModel.killSwitchConfig.collectAsStateWithLifecycle()
    val killSwitchEval by aurumViewModel.killSwitchEvaluation.collectAsStateWithLifecycle()
    val growthSnapshot by aurumViewModel.growthSnapshot.collectAsStateWithLifecycle()
    val learningSnapshot by aurumViewModel.learningSnapshot.collectAsStateWithLifecycle()

    AurumHomeScreen(
        sessionSnapshot = sessionSnapshot,
        checklistState = checklistState,
        workflowState = workflowState,
        killSwitchConfig = killSwitchConfig,
        killSwitchEval = killSwitchEval,
        growthSnapshot = growthSnapshot,
        learningSnapshot = learningSnapshot,
        onApplyGrowthRisk = { aurumViewModel.applyRecommendedGrowthRisk() },
        onOpenLabTool = onOpenLabTool,
        onNavigateTab = onNavigateTab,
    )
}

@Composable
private fun AurumEnginesTabHost(
    aurumViewModel: AurumViewModel,
    onOpenLabTool: (com.example.aurum.ui.LabToolTab) -> Unit,
) {
    val workflowState by aurumViewModel.workflowState.collectAsStateWithLifecycle()

    AurumEnginesScreen(
        workflowState = workflowState,
        onToggleWorkflowStep = { step, done -> aurumViewModel.toggleWorkflowStep(step, done) },
        onResetWorkflow = { aurumViewModel.resetWorkflow() },
        onOpenLabTool = onOpenLabTool,
    )
}

@Composable
private fun AurumLabTabHost(
    aurumViewModel: AurumViewModel,
) {
    val activeLabTool by aurumViewModel.activeLabTool.collectAsStateWithLifecycle()
    val checklistState by aurumViewModel.checklistState.collectAsStateWithLifecycle()
    val killSwitchConfig by aurumViewModel.killSwitchConfig.collectAsStateWithLifecycle()
    val killSwitchEval by aurumViewModel.killSwitchEvaluation.collectAsStateWithLifecycle()
    val positionInput by aurumViewModel.positionInput.collectAsStateWithLifecycle()
    val positionResult by aurumViewModel.positionResult.collectAsStateWithLifecycle()
    val mcParams by aurumViewModel.mcParams.collectAsStateWithLifecycle()
    val mcResult by aurumViewModel.mcResult.collectAsStateWithLifecycle()
    val isSimulating by aurumViewModel.isSimulating.collectAsStateWithLifecycle()
    val experiments by aurumViewModel.experiments.collectAsStateWithLifecycle()
    val growthSnapshot by aurumViewModel.growthSnapshot.collectAsStateWithLifecycle()
    val useVaultEmpiricalR by aurumViewModel.useVaultEmpiricalR.collectAsStateWithLifecycle()

    AurumLabScreen(
        activeTool = activeLabTool,
        onSelectTool = { aurumViewModel.selectLabTool(it) },
        checklistState = checklistState,
        killSwitchConfig = killSwitchConfig,
        killSwitchEval = killSwitchEval,
        positionInput = positionInput,
        positionResult = positionResult,
        mcParams = mcParams,
        mcResult = mcResult,
        isSimulating = isSimulating,
        experiments = experiments,
        growthSnapshot = growthSnapshot,
        useVaultEmpiricalR = useVaultEmpiricalR,
        onSyncFromVault = { aurumViewModel.syncKillSwitchFromVault() },
        onApplyGrowthRisk = { aurumViewModel.applyRecommendedGrowthRisk() },
        onToggleUseVaultR = { aurumViewModel.toggleUseVaultEmpiricalR(it) },
        onToggleChecklist = { id, checked -> aurumViewModel.toggleChecklist(id, checked) },
        onResetChecklist = { aurumViewModel.resetChecklist() },
        onUpdateKillSwitch = { aurumViewModel.updateKillSwitchConfig(it) },
        onUpdatePositionInput = { aurumViewModel.updatePositionInput(it) },
        onUpdateMcParams = { aurumViewModel.updateMonteCarloParams(it) },
        onRunMc = { aurumViewModel.runMonteCarlo(it) },
        onSaveExperiment = { name, model, tactic, note ->
            aurumViewModel.saveExperimentLog(name, model, tactic, note)
        },
        onDeleteExperiment = { aurumViewModel.deleteExperiment(it) },
    )
}

@Composable
private fun ZfCoreBlueprintContent(
    onOpenPanduanAZ: () -> Unit,
    onOpenAuditLab: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(CarbonSurface),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = true,
                    onClick = onOpenPanduanAZ,
                    label = { Text("Buka Panduan A–Z") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = GoldContainer,
                        selectedLabelColor = BullionGold,
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = true,
                        selectedBorderColor = BullionGold.copy(alpha = 0.6f),
                    ),
                    modifier = Modifier.weight(1f).testTag("zfcore_goto_az"),
                )
                FilterChip(
                    selected = false,
                    onClick = onOpenAuditLab,
                    label = { Text("Audit & Kill-Switch") },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = ElevatedGraphite,
                        labelColor = InkPrimary,
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = false,
                        borderColor = HairlineBorder,
                    ),
                    modifier = Modifier.weight(1f).testTag("zfcore_goto_lab"),
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
        }

        item {
            Text(
                text = "Zuhri Formalism — XAUUSD Hardened (V3.0)",
                style = MaterialTheme.typography.headlineSmall,
                color = BullionGold,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "10 Bab kanonis bebas konflik yang menjadi hukum tunggal mesin sinyal di APK ini.",
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        items(BlueprintReference.chapters, key = { it.number }) { ch ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ElevatedGraphite)
                    .border(0.75.dp, HairlineBorder, RoundedCornerShape(10.dp))
                    .padding(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${ch.number} · ${ch.title}",
                        style = MaterialTheme.typography.titleSmall,
                        color = InkPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    StatusPill(ch.status, BullionGold, GoldContainer)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(ch.summary, style = MaterialTheme.typography.bodySmall, color = InkSecondary)
            }
        }

        item {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "ATURAN LEGACY V16.x YANG DIPENSIUNKAN",
                style = MaterialTheme.typography.labelLarge,
                color = CrimsonSell,
            )
            Spacer(modifier = Modifier.height(4.dp))
        }

        items(BlueprintReference.retiredItems, key = { it }) { itemText ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(CrimsonDim.copy(alpha = 0.5f))
                    .padding(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    Icons.Rounded.Block,
                    contentDescription = null,
                    tint = CrimsonSell,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(itemText, style = MaterialTheme.typography.bodySmall, color = InkPrimary)
            }
        }

        item { Spacer(modifier = Modifier.height(28.dp)) }
    }
}
