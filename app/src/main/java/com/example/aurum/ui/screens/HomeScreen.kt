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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.aurum.data.SafetyLayer
import com.example.aurum.data.XauGuideRepository
import com.example.aurum.data.local.KillSwitchConfigEntity
import com.example.aurum.domain.GoldSessionSnapshot
import com.example.aurum.domain.GrowthGear
import com.example.aurum.domain.GrowthLoopSnapshot
import com.example.aurum.domain.KillSwitchEvaluation
import com.example.aurum.domain.KillSwitchLevel
import com.example.aurum.domain.LearningMemorySnapshot
import com.example.aurum.domain.SessionStatus
import com.example.aurum.ui.LabToolTab
import com.example.aurum.ui.NavTab
import com.example.aurum.ui.components.AurumCard
import com.example.aurum.ui.components.SectionHeader
import com.example.aurum.ui.components.SessionLiquidityChart
import com.example.aurum.ui.components.StatusDot
import com.example.aurum.ui.components.TelemetryBadge
import com.example.aurum.ui.components.bgColor
import com.example.aurum.ui.components.fgColor
import com.example.aurum.ui.components.formatUsd
import com.example.aurum.ui.theme.BullionGold
import com.example.aurum.ui.theme.BullionGoldContainer
import com.example.aurum.ui.theme.HairlineBorder
import com.example.aurum.ui.theme.MonoFontFamily
import com.example.aurum.ui.theme.ObsidianBg
import com.example.aurum.ui.theme.ParchmentText
import com.example.aurum.ui.theme.SecondaryText
import com.example.aurum.ui.theme.SignalAmber
import com.example.aurum.ui.theme.SignalAmberBg
import com.example.aurum.ui.theme.SignalCrimson
import com.example.aurum.ui.theme.SignalCrimsonBg
import com.example.aurum.ui.theme.SignalEmerald
import com.example.aurum.ui.theme.SignalEmeraldBg
import com.example.aurum.ui.theme.SignalSapphire
import com.example.aurum.ui.theme.SignalSapphireBg
import com.example.aurum.ui.theme.SlateElevated
import com.example.aurum.ui.theme.TertiaryText
import java.util.Locale

@Composable
fun HomeScreen(
    sessionSnapshot: GoldSessionSnapshot,
    checklistState: Map<String, Boolean>,
    workflowState: Map<Int, Boolean>,
    killSwitchConfig: KillSwitchConfigEntity,
    killSwitchEval: KillSwitchEvaluation,
    growthSnapshot: GrowthLoopSnapshot = GrowthLoopSnapshot(),
    learningSnapshot: LearningMemorySnapshot = LearningMemorySnapshot(),
    onApplyGrowthRisk: () -> Unit = {},
    onOpenLabTool: (LabToolTab) -> Unit,
    onNavigateTab: (NavTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val checkedCount = XauGuideRepository.auditChecklistItems.count { checklistState[it.id] == true }
    val totalChecklist = XauGuideRepository.auditChecklistItems.size
    val completedSteps = XauGuideRepository.workflowSteps.count { workflowState[it.number] == true }
    val totalSteps = XauGuideRepository.workflowSteps.size

    var expandedSafety by remember { mutableIntStateOf(1) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .testTag("home_screen_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Brand bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(BullionGold)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "AURUM LAB",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = ParchmentText,
                    )
                }
                TelemetryBadge(
                    text = "XAU / USD",
                    fg = BullionGold,
                    bg = BullionGoldContainer,
                )
            }
        }

        // Hero Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9.2f)
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, HairlineBorder, RoundedCornerShape(20.dp))
            ) {
                Image(
                    painter = painterResource(R.drawable.img_gold_hero_1798254020602),
                    contentDescription = "Ilustrasi emas XAU/USD institutional lab",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    ObsidianBg.copy(alpha = 0.94f),
                                    ObsidianBg.copy(alpha = 0.78f),
                                    ObsidianBg.copy(alpha = 0.25f),
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    TelemetryBadge(
                        text = stringResource(R.string.aurum_hero_kicker),
                        fg = BullionGold,
                        bg = ObsidianBg.copy(alpha = 0.78f),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.aurum_hero_title),
                            style = MaterialTheme.typography.headlineLarge,
                            color = ParchmentText,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.aurum_hero_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondaryText,
                            maxLines = 3,
                        )
                    }
                }
            }
        }

        // One-Glance Pre-Flight Readiness Bar (4-Gate Traffic Light)
        item {
            val sessionOk = sessionSnapshot.status == SessionStatus.OPTIMAL || sessionSnapshot.status == SessionStatus.NORMAL
            val ksOk = killSwitchEval.level == KillSwitchLevel.SAFE
            val auditOk = checkedCount == totalChecklist
            val growthOk = growthSnapshot.gear != GrowthGear.HALT && growthSnapshot.gear != GrowthGear.RECOVERY
            val isBlocked = sessionSnapshot.status == SessionStatus.NO_TRADE ||
                killSwitchEval.level == KillSwitchLevel.HALT ||
                growthSnapshot.gear == GrowthGear.HALT

            val (pfLabel, pfFg, pfBg) = when {
                isBlocked -> Triple("TUNDA ENTRY", SignalCrimson, SignalCrimsonBg)
                sessionOk && ksOk && auditOk && growthOk -> Triple("SIAP EKSEKUSI", SignalEmerald, SignalEmeraldBg)
                else -> Triple("SELEKTIF • WASPADA", SignalAmber, SignalAmberBg)
            }

            AurumCard(
                containerColor = pfBg.copy(alpha = 0.55f),
                borderColor = pfFg.copy(alpha = 0.55f),
                modifier = Modifier.testTag("home_preflight_card"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "STATUS PRA-EKSEKUSI (4 GERBANG)",
                        style = MaterialTheme.typography.labelSmall,
                        color = ParchmentText,
                    )
                    TelemetryBadge(text = pfLabel, fg = pfFg, bg = ObsidianBg.copy(alpha = 0.72f))
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    PreFlightGatePill("Sesi", sessionOk, sessionSnapshot.status == SessionStatus.NO_TRADE)
                    PreFlightGatePill("Tumbuh", growthOk, growthSnapshot.gear == GrowthGear.HALT)
                    PreFlightGatePill("Audit", auditOk, false)
                    PreFlightGatePill("Rem", ksOk, killSwitchEval.level == KillSwitchLevel.HALT)
                }
            }
        }

        // Live Session Clock & 24h Liquidity Bar
        item {
            val (badgeText, badgeFg, badgeBg) = when (sessionSnapshot.status) {
                SessionStatus.OPTIMAL -> Triple("OPTIMAL • BERSIH", SignalEmerald, SignalEmeraldBg)
                SessionStatus.NORMAL -> Triple("AKTIF • NORMAL", SignalSapphire, SignalSapphireBg)
                SessionStatus.CAUTION -> Triple("WASPADA", SignalAmber, SignalAmberBg)
                SessionStatus.NO_TRADE -> Triple("NO-TRADE ZONE", SignalCrimson, SignalCrimsonBg)
            }
            AurumCard(
                borderColor = badgeFg.copy(alpha = 0.4f),
                modifier = Modifier.testTag("session_clock_card"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = "Jam Sesi",
                            tint = badgeFg,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = String.format(
                                Locale.US,
                                "%02d:%02d WIB  •  %02d:%02d UTC",
                                sessionSnapshot.wibHour,
                                sessionSnapshot.wibMinute,
                                sessionSnapshot.utcHour,
                                sessionSnapshot.utcMinute,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = SecondaryText,
                        )
                    }
                    TelemetryBadge(text = badgeText, fg = badgeFg, bg = badgeBg)
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = sessionSnapshot.sessionName,
                    style = MaterialTheme.typography.titleLarge,
                    color = ParchmentText,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = sessionSnapshot.guidance,
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondaryText,
                )
                Spacer(modifier = Modifier.height(12.dp))
                SessionLiquidityChart(fractionalUtcHour = sessionSnapshot.fractionalUtcHour)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Profil Spread: ${sessionSnapshot.spreadProfile}",
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeFg,
                    )
                    Text(
                        text = "Berdasarkan waktu perangkat",
                        style = MaterialTheme.typography.labelSmall,
                        color = TertiaryText,
                    )
                }
            }
        }

        // Closed-Loop Asymmetric Compounding Engine Card
        item {
            val (gearFg, gearBg) = when (growthSnapshot.gear) {
                GrowthGear.COMPOUND_BOOST -> SignalEmerald to SignalEmeraldBg
                GrowthGear.STANDARD -> BullionGold to BullionGoldContainer
                GrowthGear.RECOVERY -> SignalAmber to SignalAmberBg
                GrowthGear.HALT -> SignalCrimson to SignalCrimsonBg
            }
            AurumCard(
                borderColor = gearFg.copy(alpha = 0.5f),
                modifier = Modifier.testTag("home_growth_loop_card"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.TrendingUp,
                            contentDescription = "Mesin pertumbuhan majemuk",
                            tint = gearFg,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "MESIN PERTUMBUHAN MAJEMUK",
                            style = MaterialTheme.typography.labelSmall,
                            color = gearFg,
                        )
                    }
                    TelemetryBadge(text = growthSnapshot.gear.badge, fg = gearFg, bg = gearBg)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = growthSnapshot.gear.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = ParchmentText,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = growthSnapshot.statusSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondaryText,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text("EKUITAS MAJEMUK", style = MaterialTheme.typography.labelSmall, color = TertiaryText)
                        Text(
                            text = formatUsd(growthSnapshot.compoundedEquityUsd),
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold),
                            color = ParchmentText,
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("HASIL VAULT", style = MaterialTheme.typography.labelSmall, color = TertiaryText)
                        Text(
                            text = "${String.format(Locale.US, "%+.1f", growthSnapshot.totalReturnPct)}% (${growthSnapshot.closedTradesCount})",
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold),
                            color = if (growthSnapshot.totalReturnPct >= 0.0) SignalEmerald else SignalCrimson,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("RISIKO SARAN", style = MaterialTheme.typography.labelSmall, color = TertiaryText)
                        Text(
                            text = "${String.format(Locale.US, "%.2f", growthSnapshot.recommendedRiskPct)}%",
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold),
                            color = gearFg,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = {
                        if (growthSnapshot.gear == GrowthGear.HALT) {
                            onOpenLabTool(LabToolTab.AUDIT)
                        } else {
                            onApplyGrowthRisk()
                            onOpenLabTool(LabToolTab.RISK)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = gearFg,
                        contentColor = ObsidianBg,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("home_apply_growth_btn"),
                ) {
                    Text(
                        text = if (growthSnapshot.gear == GrowthGear.HALT) {
                            "Audit Kill-Switch Sekarang"
                        } else {
                            "Sinkronkan Vault & Terapkan Risiko"
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        // Self-Learning Contextual Memory Evolution Card
        item {
            AurumCard(
                borderColor = SignalSapphire.copy(alpha = 0.45f),
                modifier = Modifier.testTag("home_learning_memory_card"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Psychology,
                            contentDescription = "Evolusi memori kontekstual",
                            tint = SignalSapphire,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "EVOLUSI MEMORI • LVL ${learningSnapshot.level.levelNumber}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SignalSapphire,
                        )
                    }
                    TelemetryBadge(
                        text = "${learningSnapshot.maturityProgressPct}% MATANG",
                        fg = SignalSapphire,
                        bg = SignalSapphireBg,
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = learningSnapshot.level.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = ParchmentText,
                )
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (learningSnapshot.maturityProgressPct / 100f).coerceIn(0f, 1f) },
                    color = SignalSapphire,
                    trackColor = ObsidianBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = learningSnapshot.summaryLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondaryText,
                )
                if (learningSnapshot.topEdgeCells.isNotEmpty() || learningSnapshot.quarantineCells.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        learningSnapshot.topEdgeCells.forEach { cell ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "★ ${cell.label} (n=${cell.trades})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SignalEmerald,
                                )
                                Text(
                                    text = "${String.format(Locale.US, "%+.2f", cell.shrunkExpectancyR)}R • ${String.format(Locale.US, "%.2f", cell.confidenceWeight)}×",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                    color = SignalEmerald,
                                )
                            }
                        }
                        learningSnapshot.quarantineCells.forEach { cell ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "⚠ ${cell.label} (n=${cell.trades})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SignalCrimson,
                                )
                                Text(
                                    text = "${String.format(Locale.US, "%+.2f", cell.shrunkExpectancyR)}R • ${String.format(Locale.US, "%.2f", cell.confidenceWeight)}×",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                    color = SignalCrimson,
                                )
                            }
                        }
                    }
                }
            }
        }

        // KPI Status Grid
        item {
            val ksColor = when (killSwitchEval.level) {
                KillSwitchLevel.SAFE -> SignalEmerald
                KillSwitchLevel.CAUTION -> SignalAmber
                KillSwitchLevel.HALT -> SignalCrimson
            }
            val ksLabel = when (killSwitchEval.level) {
                KillSwitchLevel.SAFE -> "AMAN"
                KillSwitchLevel.CAUTION -> "WASPADA"
                KillSwitchLevel.HALT -> "STOP"
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    KpiMiniCard(
                        title = "AUDIT LIVE",
                        value = "$checkedCount / $totalChecklist",
                        sub = if (checkedCount == totalChecklist) "Siap uji mikro" else "Belum lengkap",
                        accent = if (checkedCount == totalChecklist) SignalEmerald else BullionGold,
                        onClick = { onOpenLabTool(LabToolTab.AUDIT) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("kpi_audit_card"),
                    )
                    KpiMiniCard(
                        title = "KILL-SWITCH",
                        value = ksLabel,
                        sub = "DD ${String.format(Locale.US, "%.1f", killSwitchConfig.currentDrawdownPct)}% / P95 ${String.format(Locale.US, "%.0f", killSwitchConfig.mcP95DrawdownPct)}%",
                        accent = ksColor,
                        onClick = { onOpenLabTool(LabToolTab.AUDIT) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("kpi_killswitch_card"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    KpiMiniCard(
                        title = "ALUR KERJA",
                        value = "$completedSteps / $totalSteps",
                        sub = "Tahap A–Z selesai",
                        accent = SignalSapphire,
                        onClick = { onNavigateTab(NavTab.ENGINES) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("kpi_workflow_card"),
                    )
                    KpiMiniCard(
                        title = "RISIKO / TRADE",
                        value = "${String.format(Locale.US, "%.2f", killSwitchConfig.riskPerTradePct)}%",
                        sub = if (killSwitchConfig.riskPerTradePct <= 1.0) "Zona bertahan" else "Agresif (>1%)",
                        accent = if (killSwitchConfig.riskPerTradePct <= 1.0) SignalEmerald else SignalAmber,
                        onClick = { onOpenLabTool(LabToolTab.RISK) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("kpi_risk_card"),
                    )
                }
            }
        }

        // Quick Lab Launchers
        item {
            SectionHeader(
                kicker = "Instrumen Praktis",
                title = "Lab Validasi Cepat",
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                QuickToolButton(
                    icon = Icons.Rounded.Calculate,
                    label = "Lot & R:R",
                    accent = BullionGold,
                    onClick = { onOpenLabTool(LabToolTab.RISK) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quick_lot_btn"),
                )
                QuickToolButton(
                    icon = Icons.AutoMirrored.Rounded.ShowChart,
                    label = "Monte Carlo",
                    accent = SignalSapphire,
                    onClick = { onOpenLabTool(LabToolTab.MONTE_CARLO) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quick_mc_btn"),
                )
                QuickToolButton(
                    icon = Icons.Rounded.Checklist,
                    label = "Audit Live",
                    accent = SignalEmerald,
                    onClick = { onOpenLabTool(LabToolTab.AUDIT) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quick_audit_btn"),
                )
            }
        }

        // 4 Lapis Pengaman (Senjata Rahasia)
        item {
            Spacer(modifier = Modifier.height(4.dp))
            SectionHeader(
                kicker = "Bagian 3 • Senjata Rahasia",
                title = "4 Lapis Pengaman",
            )
            Spacer(modifier = Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                XauGuideRepository.safetyLayers.forEach { layer ->
                    SafetyLayerCard(
                        layer = layer,
                        expanded = expandedSafety == layer.number,
                        onClick = {
                            expandedSafety = if (expandedSafety == layer.number) -1 else layer.number
                        },
                    )
                }
            }
        }

        // Deep-dive CTA to Models & Tactics
        item {
            AurumCard(
                containerColor = BullionGoldContainer.copy(alpha = 0.65f),
                borderColor = BullionGold.copy(alpha = 0.45f),
                onClick = { onNavigateTab(NavTab.MODELS) },
                modifier = Modifier.testTag("home_explore_models_card"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "PONDASI RISET & EKSEKUSI",
                            style = MaterialTheme.typography.labelSmall,
                            color = BullionGold,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Pelajari 6 Model Riset & 7 Taktik",
                            style = MaterialTheme.typography.titleMedium,
                            color = ParchmentText,
                        )
                        Text(
                            text = "Termasuk peringatan statistik Grid / Martingale.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondaryText,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Buka Model",
                        tint = BullionGold,
                    )
                }
            }
        }

        // Concise disclaimer footer
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = "Catatan edukasi",
                    tint = TertiaryText,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Alat riset, edukasi & sinyal XAU/USD (tanpa eksekusi order otomatis). Bukan saran finansial.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TertiaryText,
                )
            }
        }
    }
}

@Composable
private fun KpiMiniCard(
    title: String,
    value: String,
    sub: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AurumCard(
        onClick = onClick,
        borderColor = accent.copy(alpha = 0.28f),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = SecondaryText,
            )
            StatusDot(color = accent, size = 7.dp)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium.copy(
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Bold,
            ),
            color = accent,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = sub,
            style = MaterialTheme.typography.bodySmall,
            color = TertiaryText,
            maxLines = 1,
        )
    }
}

@Composable
private fun QuickToolButton(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = SlateElevated,
        border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier.height(78.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = accent,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = ParchmentText,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SafetyLayerCard(
    layer: SafetyLayer,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val fg = layer.tone.fgColor()
    val bg = layer.tone.bgColor()
    AurumCard(
        onClick = onClick,
        borderColor = if (expanded) fg.copy(alpha = 0.55f) else HairlineBorder,
        modifier = Modifier.testTag("safety_layer_${layer.number}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "0${layer.number}",
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
                    color = fg,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = layer.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = ParchmentText,
                )
                Text(
                    text = layer.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = SecondaryText,
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Tutup detail" else "Buka detail",
                tint = SecondaryText,
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(top = 12.dp)) {
                Text(
                    text = layer.detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = SecondaryText,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(bg)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = layer.keyRule,
                        style = MaterialTheme.typography.labelLarge,
                        color = fg,
                    )
                }
            }
        }
    }
}

@Composable
private fun PreFlightGatePill(
    label: String,
    ok: Boolean,
    blocked: Boolean,
) {
    val dotColor = when {
        blocked -> SignalCrimson
        ok -> SignalEmerald
        else -> SignalAmber
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ObsidianBg.copy(alpha = 0.65f))
            .border(1.dp, dotColor.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(color = dotColor, size = 6.dp)
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (blocked) SignalCrimson else ParchmentText,
        )
    }
}
