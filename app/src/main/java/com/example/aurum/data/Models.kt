package com.example.aurum.data

enum class AccentTone {
    GOLD, EMERALD, SAPPHIRE, AMBER, CRIMSON, VIOLET
}

enum class TacticCategory(val label: String) {
    ALL("Semua"),
    TREND("Tren"),
    RANGE("Sideways"),
    REVERSAL("Reversal"),
    DANGER("Waspada")
}

data class ResearchModel(
    val id: String,
    val number: Int,
    val title: String,
    val roleTag: String,
    val isMostConsistent: Boolean = false,
    val core: String,
    val horizon: String,
    val strength: String,
    val weakness: String,
    val signalRole: String,
    val regimeTrendScore: Float,
    val regimeRangeScore: Float,
    val regimeHighVolScore: Float,
    val practicalTip: String,
    val tone: AccentTone,
)

data class ExecutionTactic(
    val id: String,
    val number: Int,
    val title: String,
    val category: TacticCategory,
    val summary: String,
    val entryConcept: String,
    val marketFit: String,
    val riskWarning: String,
    val spreadSensitivity: Float, // 0..1 (higher = more sensitive to spread/slippage)
    val statisticalSafety: Float, // 0..1 (higher = statistically safer)
    val isDangerous: Boolean = false,
    val recommendedModels: List<String>,
    val tone: AccentTone,
)

data class SafetyLayer(
    val number: Int,
    val title: String,
    val subtitle: String,
    val detail: String,
    val keyRule: String,
    val tone: AccentTone,
)

data class AnalysisEngine(
    val id: String,
    val number: Int,
    val title: String,
    val stageTag: String,
    val examples: String,
    val functionDesc: String,
    val weaknessDesc: String,
    val solutions: List<String>,
    val funnelStage: String,
    val tone: AccentTone,
)

data class WorkflowStep(
    val number: Int,
    val title: String,
    val summary: String,
    val gateCriteria: String,
    val linkedEngine: String,
)

data class AuditChecklistItem(
    val id: String,
    val title: String,
    val detail: String,
    val tag: String,
)

data class KillSwitchRule(
    val id: String,
    val title: String,
    val thresholdLabel: String,
    val actionText: String,
    val tone: AccentTone,
)
