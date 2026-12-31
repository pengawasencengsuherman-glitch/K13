package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.BocpdHeadToHeadReport
import com.example.core.EngineSnapshot
import com.example.core.MetaEdgeBacktestReport
import com.example.core.TournamentReport
import com.example.core.TournamentTimeframe
import com.example.core.ZfCoreEngine
import com.example.ui.components.ApkSyncAuditCard
import com.example.ui.components.AurumMetaCockpitCard
import com.example.ui.components.H1CoreVerdictCard
import com.example.ui.components.MetaEdgeBacktestCard
import com.example.ui.components.MetricCell
import com.example.ui.components.OrthogonalDeviationCard
import com.example.ui.components.OrthogonalDeviationSummaryBar
import com.example.ui.components.SectionHeader
import com.example.ui.components.TerminalCard
import com.example.ui.components.regimeColor
import com.example.ui.screens.engine.AdaptiveStressCard
import com.example.ui.screens.engine.BocpdHawkesCard
import com.example.ui.screens.engine.ExecutionGateCard
import com.example.ui.screens.engine.FeedVaultCard
import com.example.ui.screens.engine.HakimShadowPanel
import com.example.ui.screens.engine.MomentumExhaustionCard
import com.example.ui.screens.engine.OrthogonalChallengersListCard
import com.example.ui.screens.engine.QuantTournamentCard
import com.example.ui.screens.engine.RegimeMatrixCard
import com.example.ui.screens.engine.ResearchV2V3LiveCard
import com.example.ui.screens.engine.XauCommitteeCard
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.SlateMuted
import java.util.Locale

private enum class EngineSubTab(val label: String, val tag: String) {
    CORE4("Core-4", "engine_subtab_core4"),
    RESEARCH("Riset V2/V3", "engine_subtab_research"),
    ORTHOGONAL("11 Ortogonal", "engine_subtab_shadow")
}

@Composable
fun EngineScreen(
    snapshot: EngineSnapshot,
    muteM15V1Alerts: Boolean = true,
    bocpdH2hReport: BocpdHeadToHeadReport? = null,
    isRunningBocpdH2h: Boolean = false,
    onRunBocpdHeadToHead: () -> Unit = {},
    tournamentReport: TournamentReport? = null,
    selectedTournamentTf: TournamentTimeframe = TournamentTimeframe.H1,
    onSelectTournamentTf: (TournamentTimeframe) -> Unit = {},
    isRunningTournament: Boolean = false,
    onRunTournament: () -> Unit = {},
    onToggleTournamentAutoElim: (Boolean) -> Unit = {},
    onResetTournament: () -> Unit = {},
    brokerPriceOffsetUsd: Double = 0.0,
    metaEdgeBacktestReport: MetaEdgeBacktestReport? = null,
    isRunningMetaBacktest: Boolean = false,
    onRunMetaEdgeBacktest: () -> Unit = {}
) {
    var activeSubTab by rememberSaveable { mutableStateOf(EngineSubTab.CORE4) }
    var showTechnicalDetails by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isTwoColumn = maxWidth >= 720.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("engine_screen_list"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Best Engine Highlight Card (100% real snapshot / leaderboard data)
            item {
                BestEngineHighlightCard(snapshot = snapshot)
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EngineSubTab.entries.forEach { tab ->
                        val isSelected = activeSubTab == tab
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .semantics { selected = isSelected }
                                .clickable(role = Role.Tab) { activeSubTab = tab }
                                .testTag(tab.tag),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) GoldContainer else ElevatedGraphite,
                                border = BorderStroke(1.dp, if (isSelected) BullionGold else HairlineBorder)
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSelected) BullionGold else InkSecondary,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            when (activeSubTab) {
                EngineSubTab.CORE4 -> {
                    item {
                        ApkSyncAuditCard(audit = snapshot.syncAudit)
                    }
                    item {
                        OrthogonalDeviationSummaryBar(
                            telemetry = snapshot.orthogonalTelemetry,
                            onClickOpen = { activeSubTab = EngineSubTab.ORTHOGONAL }
                        )
                    }
                    item {
                        AurumMetaCockpitCard(
                            meta = snapshot.metaEdge,
                            brokerPriceOffsetUsd = brokerPriceOffsetUsd
                        )
                    }
                    item {
                        MetaEdgeBacktestCard(
                            report = metaEdgeBacktestReport,
                            isRunning = isRunningMetaBacktest,
                            onRunBacktest = onRunMetaEdgeBacktest
                        )
                    }
                    item {
                        H1CoreVerdictCard(
                            verdict = snapshot.h1CoreVerdict,
                            muteM15V1Alerts = muteM15V1Alerts
                        )
                    }
                    item {
                        BocpdHawkesCard(
                            snapshot = snapshot,
                            h2hReport = bocpdH2hReport,
                            isRunningH2h = isRunningBocpdH2h,
                            onRunHeadToHead = onRunBocpdHeadToHead,
                            brokerPriceOffsetUsd = brokerPriceOffsetUsd
                        )
                    }
                    item {
                        QuantTournamentCard(
                            snapshot = snapshot,
                            report = tournamentReport,
                            selectedTimeframe = selectedTournamentTf,
                            onSelectTimeframe = onSelectTournamentTf,
                            isRunning = isRunningTournament,
                            onRunTournament = onRunTournament,
                            onToggleAutoElim = onToggleTournamentAutoElim,
                            onResetTournament = onResetTournament
                        )
                    }
                    // Collapsed-by-default "Detail Teknis" containing 2x2 Regime Matrix & secondary diagnostics
                    item {
                        TerminalCard(
                            contentPadding = 12,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable { showTechnicalDetails = !showTechnicalDetails }
                                .testTag("engine_detail_teknis_toggle")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Detail Teknis · Matriks Rezim 2×2 & Diagnostik",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = InkPrimary,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = if (showTechnicalDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = "Tampilkan detail teknis engine",
                                    tint = BullionGold,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            AnimatedVisibility(visible = showTechnicalDetails) {
                                Column(
                                    modifier = Modifier.padding(top = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    XauCommitteeCard(snapshot)
                                    if (isTwoColumn) {
                                        EngineTwoColRow(
                                            left = { AdaptiveStressCard(snapshot) },
                                            right = { RegimeMatrixCard(snapshot) }
                                        )
                                        EngineTwoColRow(
                                            left = { MomentumExhaustionCard(snapshot) },
                                            right = { ExecutionGateCard(snapshot) }
                                        )
                                    } else {
                                        AdaptiveStressCard(snapshot)
                                        RegimeMatrixCard(snapshot)
                                        MomentumExhaustionCard(snapshot)
                                        ExecutionGateCard(snapshot)
                                    }
                                    FeedVaultCard(snapshot)
                                }
                            }
                        }
                    }
                }

                EngineSubTab.RESEARCH -> {
                    if (isTwoColumn) {
                        item {
                            EngineTwoColRow(
                                left = { HakimShadowPanel(snapshot) },
                                right = { ResearchV2V3LiveCard(snapshot) }
                            )
                        }
                    } else {
                        item { HakimShadowPanel(snapshot) }
                        item { ResearchV2V3LiveCard(snapshot) }
                    }
                }

                EngineSubTab.ORTHOGONAL -> {
                    item {
                        OrthogonalDeviationCard(telemetry = snapshot.orthogonalTelemetry)
                    }
                    item { HakimShadowPanel(snapshot) }
                    item {
                        OrthogonalChallengersListCard(
                            snapshot = snapshot,
                            brokerPriceOffsetUsd = brokerPriceOffsetUsd
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun BestEngineHighlightCard(snapshot: EngineSnapshot) {
    val topClosed = snapshot.liveEngineLeaderboard.firstOrNull { it.totalAll > 0 }
    val topOpen = snapshot.liveEngineLeaderboard.firstOrNull { it.hasOpenShadow }
    val topCore = snapshot.h1CoreVerdict.members.firstOrNull { it.isActionable }

    val modelName: String
    val familyNote: String
    val metricValue: String
    val metricSub: String
    val metricColor: androidx.compose.ui.graphics.Color
    val badgeText: String

    when {
        topClosed != null -> {
            modelName = topClosed.displayName
            familyNote = topClosed.familyLabel
            metricValue = String.format(Locale.US, "%+.2fR", topClosed.netR)
            val wrText = if (topClosed.totalDecisive > 0) String.format(Locale.US, "WR %.0f%%", topClosed.winRatePct) else "WR —"
            metricSub = "$wrText · ${topClosed.totalAll} trade"
            metricColor = when {
                topClosed.netR > 0.0 -> EmeraldBuy
                topClosed.netR < 0.0 -> CrimsonSell
                else -> BullionGold
            }
            badgeText = topClosed.tier.label
        }
        topCore != null -> {
            modelName = topCore.shortName
            familyNote = topCore.familyLabel
            metricValue = if (topCore.netRr.isFinite() && topCore.netRr > 0.0) {
                String.format(Locale.US, "%.2fR", topCore.netRr)
            } else "—"
            metricSub = "Net RR · ${topCore.direction.name}"
            metricColor = BullionGold
            badgeText = "AKTIF H1"
        }
        topOpen != null -> {
            modelName = topOpen.displayName
            familyNote = topOpen.familyLabel
            metricValue = topOpen.openDirLabel ?: "HOLD"
            metricSub = "Shadow aktif (0 closed)"
            metricColor = when (topOpen.openDirLabel) {
                "BUY" -> EmeraldBuy
                "SELL" -> CrimsonSell
                else -> SlateMuted
            }
            badgeText = "LIVE"
        }
        else -> {
            modelName = "MENUNGGU DATA"
            familyNote = "Belum ada engine aktif / selesai"
            metricValue = "—"
            metricSub = "0 trade terverifikasi"
            metricColor = SlateMuted
            badgeText = "HOLD"
        }
    }

    val regColor = regimeColor(snapshot.regime)

    TerminalCard(
        borderColor = BullionGold.copy(alpha = 0.45f),
        modifier = Modifier.testTag("best_engine_highlight_card")
    ) {
        SectionHeader(
            title = "Best Engine",
            badge = badgeText,
            badgeColor = if (badgeText == "HOLD") SlateMuted else BullionGold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = modelName,
            style = MaterialTheme.typography.titleMedium,
            color = InkPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = familyNote,
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MetricCell(
                label = "REGIME FIT",
                value = "${snapshot.regime.shortLabel} · ${snapshot.regimeStreak}/${ZfCoreEngine.HYSTERESIS_BARS_REQUIRED}",
                valueColor = regColor,
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "PERFORMA NYATA",
                value = metricValue,
                valueColor = metricColor,
                subtext = metricSub,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun EngineTwoColRow(
    left: @Composable () -> Unit,
    right: @Composable () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(modifier = Modifier.weight(1f)) { left() }
        Box(modifier = Modifier.weight(1f)) { right() }
    }
}