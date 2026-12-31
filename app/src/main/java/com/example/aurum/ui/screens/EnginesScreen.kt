package com.example.aurum.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ReportProblem
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.aurum.data.AnalysisEngine
import com.example.aurum.data.WorkflowStep
import com.example.aurum.data.XauGuideRepository
import com.example.aurum.ui.LabToolTab
import com.example.aurum.ui.components.AurumCard
import com.example.aurum.ui.components.FunnelStepPill
import com.example.aurum.ui.components.ProgressRingGauge
import com.example.aurum.ui.components.SectionHeader
import com.example.aurum.ui.components.SegmentedSwitch
import com.example.aurum.ui.components.TelemetryBadge
import com.example.aurum.ui.components.bgColor
import com.example.aurum.ui.components.fgColor
import com.example.aurum.ui.theme.BullionGold
import com.example.aurum.ui.theme.HairlineBorder
import com.example.aurum.ui.theme.MonoFontFamily
import com.example.aurum.ui.theme.ObsidianBg
import com.example.aurum.ui.theme.ParchmentText
import com.example.aurum.ui.theme.SecondaryText
import com.example.aurum.ui.theme.SignalAmber
import com.example.aurum.ui.theme.SignalCrimson
import com.example.aurum.ui.theme.SignalEmerald
import com.example.aurum.ui.theme.SignalSapphire
import com.example.aurum.ui.theme.SignalViolet
import com.example.aurum.ui.theme.SlateElevated
import com.example.aurum.ui.theme.TertiaryText

@Composable
fun EnginesScreen(
    workflowState: Map<Int, Boolean>,
    onToggleWorkflowStep: (Int, Boolean) -> Unit,
    onResetWorkflow: () -> Unit,
    onOpenLabTool: (LabToolTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedSegment by remember { mutableIntStateOf(0) } // 0 = 7 Mesin, 1 = Alur Kerja A-Z
    var expandedEngine by remember { mutableIntStateOf(1) }

    val completedCount = XauGuideRepository.workflowSteps.count { workflowState[it.number] == true }
    val totalSteps = XauGuideRepository.workflowSteps.size

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .testTag("engines_screen_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionHeader(
                kicker = "Bagian 4 & 5 • Validasi Sinyal",
                title = if (selectedSegment == 0) "7 Mesin Analisis" else "Alur Kerja A–Z",
            )
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(21f / 7.5f)
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
            ) {
                Image(
                    painter = painterResource(R.drawable.img_quant_engine_1798254020393),
                    contentDescription = "Ilustrasi filter kuantitatif & regime switching",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(ObsidianBg.copy(alpha = 0.25f), ObsidianBg.copy(alpha = 0.88f))
                            )
                        )
                        .padding(14.dp),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    Text(
                        text = if (selectedSegment == 0) {
                            "Setiap sinyal wajib melewati corong penyaringan dari riset vektor hingga telemetri lapangan."
                        } else {
                            "Tandai tiap tahap yang telah diselesaikan untuk strategi aktif Anda."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ParchmentText,
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            SegmentedSwitch(
                options = listOf("7 Mesin Analisis", "Alur Kerja A–Z"),
                selectedIndex = selectedSegment,
                onSelect = { selectedSegment = it },
                tagPrefix = "engines_segment",
            )
        }

        if (selectedSegment == 0) {
            // Visual Validation Funnel
            item {
                AurumCard(containerColor = SlateElevated) {
                    Text(
                        text = "CORONG VALIDASI KUANTITATIF",
                        style = MaterialTheme.typography.labelSmall,
                        color = BullionGold,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FunnelStepPill("1. Backtest Vektor", "1.000+ ide", 1.00f, SignalSapphire)
                        FunnelStepPill("2. Event / Real Tick", "5–20 kandidat", 0.92f, BullionGold)
                        FunnelStepPill("3. Walk-Forward & Vault", "3–5 lolos", 0.84f, SignalEmerald)
                        FunnelStepPill("4. Rezim & Volatilitas", "4 kondisi", 0.76f, SignalViolet)
                        FunnelStepPill("5. Monte Carlo & Top-N", "Uji P95", 0.68f, SignalCrimson)
                        FunnelStepPill("6. Audit Biaya & MAE/MFE", "Biaya nyata", 0.60f, SignalAmber)
                        FunnelStepPill("7. Forward / Shadow", "1 live mikro", 0.52f, SignalEmerald)
                    }
                }
            }

            items(XauGuideRepository.analysisEngines, key = { it.id }) { engine ->
                AnalysisEngineCard(
                    engine = engine,
                    expanded = expandedEngine == engine.number,
                    onClick = {
                        expandedEngine = if (expandedEngine == engine.number) -1 else engine.number
                    },
                    onLaunchSimulator = {
                        onOpenLabTool(LabToolTab.MONTE_CARLO)
                    },
                )
            }
        } else {
            item {
                AurumCard(borderColor = SignalEmerald.copy(alpha = 0.35f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProgressRingGauge(
                            progress = completedCount.toFloat() / totalSteps.toFloat(),
                            centerLabel = "$completedCount/$totalSteps",
                            accentColor = if (completedCount == totalSteps) SignalEmerald else BullionGold,
                            size = 62.dp,
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Progres Dari Ide Sampai Live",
                                style = MaterialTheme.typography.titleMedium,
                                color = ParchmentText,
                            )
                            Text(
                                text = if (completedCount == totalSteps) {
                                    "Semua tahap terpenuhi. Siap skala bertahap dengan kill-switch aktif."
                                } else {
                                    "Tersisa ${totalSteps - completedCount} gerbang validasi sebelum naik lot."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondaryText,
                            )
                        }
                        IconButton(
                            onClick = onResetWorkflow,
                            modifier = Modifier.testTag("workflow_reset_btn"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Reset progres alur kerja",
                                tint = SecondaryText,
                            )
                        }
                    }
                }
            }

            items(XauGuideRepository.workflowSteps, key = { it.number }) { step ->
                WorkflowStepCard(
                    step = step,
                    completed = workflowState[step.number] == true,
                    onToggle = { onToggleWorkflowStep(step.number, it) },
                )
            }
        }
    }
}

@Composable
private fun AnalysisEngineCard(
    engine: AnalysisEngine,
    expanded: Boolean,
    onClick: () -> Unit,
    onLaunchSimulator: () -> Unit,
) {
    val fg = engine.tone.fgColor()
    val bg = engine.tone.bgColor()

    AurumCard(
        onClick = onClick,
        borderColor = if (expanded) fg.copy(alpha = 0.55f) else HairlineBorder,
        modifier = Modifier.testTag("engine_card_${engine.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(bg)
                    .border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "0${engine.number}",
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
                    color = fg,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = engine.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = ParchmentText,
                )
                Spacer(modifier = Modifier.height(2.dp))
                TelemetryBadge(text = engine.stageTag, fg = fg, bg = bg)
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Tutup" else "Lihat solusi",
                tint = SecondaryText,
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Rounded.Build,
                        contentDescription = null,
                        tint = TertiaryText,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Contoh: ${engine.examples}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondaryText,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("FUNGSI UTAMA", style = MaterialTheme.typography.labelSmall, color = SignalSapphire)
                    Text(engine.functionDesc, style = MaterialTheme.typography.bodyMedium, color = ParchmentText)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SignalCrimson.copy(alpha = 0.1f))
                        .border(1.dp, SignalCrimson.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ReportProblem,
                        contentDescription = null,
                        tint = SignalCrimson,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text("KELEMAHAN", style = MaterialTheme.typography.labelSmall, color = SignalCrimson)
                        Text(engine.weaknessDesc, style = MaterialTheme.typography.bodySmall, color = ParchmentText)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SignalEmerald.copy(alpha = 0.08f))
                        .border(1.dp, SignalEmerald.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("SOLUSI REKAYASA", style = MaterialTheme.typography.labelSmall, color = SignalEmerald)
                    engine.solutions.forEach { sol ->
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = SignalEmerald,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(14.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(sol, style = MaterialTheme.typography.bodySmall, color = ParchmentText)
                        }
                    }
                }

                if (engine.id == "monte_carlo") {
                    Button(
                        onClick = onLaunchSimulator,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BullionGold,
                            contentColor = ObsidianBg,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("engine_launch_mc_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ShowChart,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Buka Simulator Monte Carlo di Lab")
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkflowStepCard(
    step: WorkflowStep,
    completed: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    AurumCard(
        onClick = { onToggle(!completed) },
        borderColor = if (completed) SignalEmerald.copy(alpha = 0.55f) else HairlineBorder,
        modifier = Modifier.testTag("workflow_step_${step.number}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Checkbox(
                checked = completed,
                onCheckedChange = onToggle,
                colors = CheckboxDefaults.colors(
                    checkedColor = SignalEmerald,
                    checkmarkColor = ObsidianBg,
                    uncheckedColor = SecondaryText,
                ),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "TAHAP 0${step.number}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (completed) SignalEmerald else BullionGold,
                    )
                    TelemetryBadge(
                        text = step.linkedEngine,
                        fg = if (completed) SignalEmerald else SecondaryText,
                        bg = if (completed) SignalEmerald.copy(alpha = 0.14f) else ObsidianBg,
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = step.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = ParchmentText,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = step.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondaryText,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Rounded.TaskAlt,
                        contentDescription = null,
                        tint = if (completed) SignalEmerald else TertiaryText,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Syarat lolos: ${step.gateCriteria}",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = if (completed) SignalEmerald else TertiaryText,
                    )
                }
            }
        }
    }
}
