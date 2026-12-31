package com.example.ui.screens.calculator

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.BacktestHypothesisRecord
import com.example.core.BacktestPreset
import com.example.core.BacktestReport
import com.example.core.MarketSessionClock
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.IceCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.VoidObsidian
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun BacktestLabCard(
    backtestReport: BacktestReport?,
    selectedBacktestPreset: BacktestPreset,
    useAtrTrailForBacktest: Boolean,
    fullHistoryForBacktest: Boolean,
    costMultiplierForBacktest: Double,
    isRunningBacktest: Boolean,
    backtestExportMsg: Pair<String, Boolean>?,
    onSelectBacktestPreset: (BacktestPreset) -> Unit,
    onToggleAtrTrailForBacktest: (Boolean) -> Unit,
    onToggleFullHistoryBacktest: (Boolean) -> Unit,
    onSelectBacktestCostMultiplier: (Double) -> Unit,
    onRunBacktest: () -> Unit,
    onExportTradesCsv: () -> Unit,
    onExportMetricsJson: () -> Unit
) {
    TerminalCard {
        SectionHeader(
            title = "Backtest Historis Real (Gratis)",
            badge = backtestReport?.let { "${it.barsTested} BAR" } ?: "SIAP",
            badgeColor = IceCyan
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Uji walk-forward seluruh bar M15 tersimpan/CSV terkalibrasi tanpa lookahead (asumsi konservatif SL dulu, +1.0R BE, biaya real + offset spread broker).",
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Preset Uji A/B Backtest",
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(
                listOf(BacktestPreset.ALL_ENGINES_RECAP, BacktestPreset.TOP5_PROVEN),
                listOf(BacktestPreset.ORTHOGONAL_V2, BacktestPreset.ACADEMIC_V3)
            ).forEach { rowPresets ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    rowPresets.forEach { preset ->
                        val selected = preset == selectedBacktestPreset
                        Surface(
                            onClick = { onSelectBacktestPreset(preset) },
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) GoldContainer else ElevatedGraphite,
                            border = BorderStroke(1.dp, if (selected) BullionGold else HairlineBorder),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("bt_preset_${preset.name.lowercase(Locale.US)}")
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                                Text(
                                    text = preset.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) ChampagneGold else InkSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(true to "Exit: ATR Trail 2.8×", false to "Exit: Fixed TP1 2.0R").forEach { (isTrail, label) ->
                val active = useAtrTrailForBacktest == isTrail
                Surface(
                    onClick = { onToggleAtrTrailForBacktest(isTrail) },
                    shape = RoundedCornerShape(8.dp),
                    color = if (active) GoldContainer else ElevatedGraphite,
                    border = BorderStroke(1.dp, if (active) IceCyan else HairlineBorder),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(if (isTrail) "bt_exit_trail" else "bt_exit_fixed")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) IceCyan else InkSecondary,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(false to "Window 1.400 Bar", true to "Full History (Semua)").forEach { (isFull, label) ->
                val active = fullHistoryForBacktest == isFull
                Surface(
                    onClick = { onToggleFullHistoryBacktest(isFull) },
                    shape = RoundedCornerShape(8.dp),
                    color = if (active) GoldContainer else ElevatedGraphite,
                    border = BorderStroke(1.dp, if (active) BullionGold else HairlineBorder),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(if (isFull) "bt_history_full" else "bt_history_capped")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) ChampagneGold else InkSecondary,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(1.0 to "Biaya 1× (Normal)", 2.0 to "Biaya 2× (Stres)").forEach { (mult, label) ->
                val active = abs(costMultiplierForBacktest - mult) < 0.05
                Surface(
                    onClick = { onSelectBacktestCostMultiplier(mult) },
                    shape = RoundedCornerShape(8.dp),
                    color = if (active) (if (mult >= 2.0) AmberDim else EmeraldDim) else ElevatedGraphite,
                    border = BorderStroke(1.dp, if (active) (if (mult >= 2.0) AmberGate else EmeraldBuy) else HairlineBorder),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(if (mult >= 2.0) "bt_cost_2x" else "bt_cost_1x")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) (if (mult >= 2.0) AmberGate else EmeraldBuy) else InkSecondary,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = onRunBacktest,
            enabled = !isRunningBacktest,
            colors = ButtonDefaults.buttonColors(containerColor = IceCyan, contentColor = VoidObsidian),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("run_backtest_button")
        ) {
            if (isRunningBacktest) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = VoidObsidian, strokeWidth = 2.dp)
            } else {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
            }
            Spacer(modifier = Modifier.width(6.dp))
            val multTag = if (costMultiplierForBacktest >= 2.0) " · 2×" else ""
            val fullTag = if (fullHistoryForBacktest) " · FULL" else ""
            Text("Jalankan ${selectedBacktestPreset.shortLabel}$multTag$fullTag", fontWeight = FontWeight.Bold, maxLines = 1)
        }

        if (backtestReport != null && backtestReport.rows.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            BacktestReportDetails(
                backtestReport = backtestReport,
                backtestExportMsg = backtestExportMsg,
                onExportTradesCsv = onExportTradesCsv,
                onExportMetricsJson = onExportMetricsJson
            )
        } else if (backtestReport != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(backtestReport.note, style = MaterialTheme.typography.labelSmall, color = AmberGate)
        }
    }
}

@Composable
private fun BacktestReportDetails(
    backtestReport: BacktestReport,
    backtestExportMsg: Pair<String, Boolean>?,
    onExportTradesCsv: () -> Unit,
    onExportMetricsJson: () -> Unit
) {
    val gateOk = backtestReport.oosGatePassed
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (gateOk) EmeraldBuy.copy(alpha = 0.14f) else AmberDim)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (gateOk) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
            contentDescription = if (gateOk) "Lolos uji OOS" else "Belum lolos uji OOS",
            tint = if (gateOk) EmeraldBuy else AmberGate,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = if (gateOk) {
                "LOLOS GERBANG OOS (${backtestReport.profileLabel}) · Siap uji Forward Paper ≥60 hari sebelum live."
            } else {
                "BELUM LOLOS OOS (${backtestReport.profileLabel}) · PAPER ONLY (syarat: OOS ≥10t, PF ≥1.15, WR ≥40%, Net >0R)."
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (gateOk) EmeraldBuy else AmberGate,
            fontWeight = FontWeight.SemiBold
        )
    }
    if (backtestReport.walkForwardSummary.isNotBlank()) {
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(GoldContainer)
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Text(
                text = backtestReport.walkForwardSummary,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = ChampagneGold,
                fontWeight = FontWeight.Bold
            )
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    if (backtestReport.leaderboardEntries.isNotEmpty()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.testTag("leaderboard_17_list")
        ) {
            backtestReport.leaderboardEntries.forEachIndexed { idx, e ->
                val vColor = when (e.verdict) {
                    "TERBUKTI" -> EmeraldBuy
                    "MODERAT" -> BullionGold
                    "KURANG" -> InkSecondary
                    else -> CrimsonSell
                }
                val vBg = when (e.verdict) {
                    "TERBUKTI" -> EmeraldDim
                    "MODERAT" -> GoldContainer
                    "KURANG" -> ElevatedGraphite
                    else -> CrimsonDim
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(ElevatedGraphite)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "#${idx + 1} ${e.engineName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            StatusPill(text = e.verdict, color = vColor, bgColor = vBg)
                        }
                        Text(
                            text = String.format(
                                Locale.US,
                                "%s · %dt (%dW/%dL) · DD %.1fR",
                                e.group, e.totalTrades, e.wins, e.losses, e.maxDrawdownR
                            ),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = InkTertiary
                        )
                        val isArenaResearch = e.group == "Arena (Riset)"
                        Text(
                            text = if (isArenaResearch) {
                                String.format(Locale.US, "Riset saja (alert OFF) · t=%+.2f", e.tStat)
                            } else {
                                String.format(
                                    Locale.US,
                                    "t=%+.2f · DSR %.1f%% · CVaR5 %.2fR",
                                    e.tStat, e.dsrPct, e.cvar5R
                                )
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = if (isArenaResearch) AmberGate else IceCyan
                        )
                        if (!isArenaResearch) {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "B:%d (%+.1fR · PF %.2f) | S:%d (%+.1fR · PF %.2f)",
                                    e.buyTrades, e.buyNetR, e.buyPf,
                                    e.sellTrades, e.sellNetR, e.sellPf
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                color = if (e.buyNetR > 0 && e.sellNetR < 0) AmberGate else InkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = String.format(Locale.US, "%.0f%% · PF %.2f", e.winRatePct, e.profitFactor),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFont),
                            color = vColor,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = String.format(Locale.US, "Net %+.1fR", e.totalNetR),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = vColor
                        )
                    }
                }
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            backtestReport.rows.forEach { row ->
                val rowColor = when {
                    row.totalTrades < 3 -> InkSecondary
                    row.profitFactor >= 1.20 && row.totalNetR > 0 -> EmeraldBuy
                    row.totalNetR >= 0 -> BullionGold
                    else -> CrimsonSell
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(ElevatedGraphite)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(row.engineName, style = MaterialTheme.typography.bodySmall, color = InkPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = String.format(Locale.US, "%d trade (%dW/%dL) · DD %.1fR", row.totalTrades, row.wins, row.losses, row.maxDrawdownR),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = InkTertiary
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = String.format(Locale.US, "%.0f%% · PF %.2f", row.winRatePct, row.profitFactor),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFont),
                            color = rowColor,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = String.format(Locale.US, "Net %+.2fR · BE %+.2fR", row.totalNetR, row.beProtectedNetR),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = rowColor
                        )
                    }
                }
            }
        }
    }
    if (backtestReport.spectraSummary.isNotBlank()) {
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedGraphite)
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Text(
                text = backtestReport.spectraSummary,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = IceCyan,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
    if (backtestReport.corePairSummary.isNotBlank()) {
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(EmeraldDim.copy(alpha = 0.35f))
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Text(
                text = backtestReport.corePairSummary,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = EmeraldBuy,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(ElevatedGraphite)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = "Jam Terbaik (WIB): ${backtestReport.bestHoursWib}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
            color = EmeraldBuy
        )
        Text(
            text = "Jam Hindari (WIB): ${backtestReport.worstHoursWib}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
            color = AmberGate
        )
    }
    if (backtestReport.costStressSummary.isNotBlank()) {
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedGraphite)
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Text(
                text = backtestReport.costStressSummary,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = ChampagneGold,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
    Spacer(modifier = Modifier.height(6.dp))
    Text(backtestReport.note, style = MaterialTheme.typography.labelSmall, color = InkTertiary)
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(
            onClick = onExportTradesCsv,
            enabled = backtestReport.trades.isNotEmpty(),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("export_backtest_csv_button"),
            border = BorderStroke(1.dp, HairlineBorder)
        ) {
            Icon(Icons.Rounded.Download, contentDescription = "Ekspor trades.csv", modifier = Modifier.size(16.dp), tint = IceCyan)
            Spacer(modifier = Modifier.width(6.dp))
            Text("trades.csv", style = MaterialTheme.typography.labelSmall, color = IceCyan, maxLines = 1)
        }
        OutlinedButton(
            onClick = onExportMetricsJson,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("export_backtest_json_button"),
            border = BorderStroke(1.dp, HairlineBorder)
        ) {
            Icon(Icons.Rounded.Download, contentDescription = "Ekspor metrics.json", modifier = Modifier.size(16.dp), tint = BullionGold)
            Spacer(modifier = Modifier.width(6.dp))
            Text("metrics.json", style = MaterialTheme.typography.labelSmall, color = BullionGold, maxLines = 1)
        }
    }
    backtestExportMsg?.let { (msg, ok) ->
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = msg,
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) EmeraldBuy else CrimsonSell
        )
    }
}

@Composable
internal fun HypothesisRegistryCard(
    hypothesisHistory: List<BacktestHypothesisRecord>,
    onClearHypotheses: () -> Unit
) {
    TerminalCard(
        modifier = Modifier.testTag("hypothesis_registry_card"),
        borderColor = IceCyan.copy(alpha = 0.35f)
    ) {
        SectionHeader(
            title = "Registry Hipotesis Backtest XAUUSD",
            badge = "${hypothesisHistory.size}/10",
            badgeColor = IceCyan
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Bandingkan hasil In-Sample vs Out-of-Sample, biaya spread/slippage/komisi, dan sumber candle antar percobaan lokal.",
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            hypothesisHistory.forEach { rec ->
                val oosColor = if (rec.oosNetR >= 0.0) EmeraldBuy else CrimsonSell
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = ElevatedGraphite,
                    border = BorderStroke(1.dp, HairlineBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${rec.id} · ${MarketSessionClock.formatWibShortDateTime(rec.timestampMs)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                color = InkPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            StatusPill(
                                text = String.format(Locale.US, "OOS %+.2fR", rec.oosNetR),
                                color = oosColor,
                                bgColor = if (rec.oosNetR >= 0.0) EmeraldDim else CrimsonDim
                            )
                        }
                        Text(
                            text = String.format(
                                Locale.US,
                                "%d bar · %s · Spd $%.2f / Slip $%.2f / Kom $%.2f",
                                rec.barsTested,
                                rec.sourceTag,
                                rec.spreadUsd,
                                rec.slippageUsd,
                                rec.commissionPerOzUsd
                            ),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = InkTertiary
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "IS %+.2fR | OOS %+.2fR · WR %.0f%% · PF %.2f · DD %.1fR · Cost %.2fR/trd",
                                rec.isNetR,
                                rec.oosNetR,
                                rec.oosWinRatePct,
                                rec.oosProfitFactor,
                                rec.oosMaxDdR,
                                rec.costDragPerTradeR
                            ),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = InkSecondary
                        )
                        if (rec.basisAnomalySkipped) {
                            Text(
                                text = "Catatan: Anomali basis spot/futures terdeteksi & dilewati saat uji ini.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberGate
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = onClearHypotheses,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("clear_hypotheses_button")
            ) {
                Text(
                    text = "Hapus Riwayat Hipotesis",
                    style = MaterialTheme.typography.labelMedium,
                    color = CrimsonSell
                )
            }
        }
    }
}
