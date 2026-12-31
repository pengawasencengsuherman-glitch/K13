package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.common.Fill
import com.example.core.RecapPeriod
import com.example.core.SignalRecapSummary
import com.example.ui.components.MetricCell
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.BullionGold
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
import java.util.Locale

@Composable
fun SignalRecapCard(
    recap: SignalRecapSummary,
    selectedPeriod: RecapPeriod,
    shadowSummary: String,
    onSelectPeriod: (RecapPeriod) -> Unit,
    holdCount: Int = 0,
    totalSignalsCount: Int = recap.closedCount + holdCount
) {
    val netColor = when {
        recap.closedCount == 0 -> InkSecondary
        recap.totalNetR > 0.0 -> EmeraldBuy
        recap.totalNetR < 0.0 -> CrimsonSell
        else -> BullionGold
    }

    TerminalCard(
        borderColor = BullionGold.copy(alpha = 0.35f),
        modifier = Modifier.testTag("signal_recap_card")
    ) {
        SectionHeader(
            title = "Rekap Capaian Sinyal",
            badge = "${recap.closedCount} SELESAI",
            badgeColor = if (recap.closedCount > 0) netColor else BullionGold
        )
        Spacer(modifier = Modifier.height(8.dp))

        // Period Selector Chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            RecapPeriod.entries.forEach { period ->
                val selected = period == selectedPeriod
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSelectPeriod(period) }
                        .testTag("recap_period_${period.name.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = if (selected) GoldContainer else ElevatedGraphite,
                        border = BorderStroke(1.dp, if (selected) BullionGold else HairlineBorder)
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = period.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) BullionGold else InkSecondary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Compact Total / Win / Loss / HOLD strip (100% real Room Vault counts)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("signal_recap_counts_row"),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MetricCell(
                label = "TOTAL",
                value = "$totalSignalsCount",
                valueColor = InkPrimary,
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "WIN",
                value = "${recap.wins}",
                valueColor = if (recap.wins > 0) EmeraldBuy else InkSecondary,
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "LOSS",
                value = "${recap.losses}",
                valueColor = if (recap.losses > 0) CrimsonSell else InkSecondary,
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "HOLD",
                value = "$holdCount",
                valueColor = InkSecondary,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Top KPI Grid
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MetricCell(
                label = "WIN RATE",
                value = if (recap.wins + recap.losses > 0) String.format(Locale.US, "%.0f%%", recap.winRatePct) else "—",
                valueColor = if (recap.winRatePct >= 50.0 && recap.wins + recap.losses > 0) EmeraldBuy else InkPrimary,
                subtext = "${recap.wins}W/${recap.losses}L",
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "NET R",
                value = if (recap.closedCount > 0) String.format(Locale.US, "%+.2fR", recap.totalNetR) else "—",
                valueColor = netColor,
                subtext = if (recap.closedCount > 0) "DD ${String.format(Locale.US, "%.1fR", recap.maxDrawdownR)}" else "MENUNGGU DATA",
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "EXP / PF",
                value = if (recap.closedCount > 0) String.format(Locale.US, "%+.2fR", recap.expectancyR) else "—",
                valueColor = when {
                    recap.closedCount == 0 -> InkSecondary
                    recap.expectancyR > 0.0 -> EmeraldBuy
                    recap.expectancyR < 0.0 -> CrimsonSell
                    else -> BullionGold
                },
                subtext = if (recap.closedCount > 0) "PF ${String.format(Locale.US, "%.2f", recap.profitFactor)}" else "MENUNGGU DATA",
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Secondary breakdown strip: BUY vs SELL, BE/TS, Streaks
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedGraphite)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = String.format(
                    Locale.US,
                    "BUY %d (%+.1fR) · SELL %d (%+.1fR)",
                    recap.buyClosed, recap.buyNetR, recap.sellClosed, recap.sellNetR
                ),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = InkPrimary
            )
            Text(
                text = "BE ${recap.breakevens} · TS ${recap.timeStops}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = InkSecondary
            )
        }

        // Cumulative Equity R Mini Sparkline
        if (recap.equityCurveR.size >= 2) {
            Spacer(modifier = Modifier.height(8.dp))
            EquityRSparkline(
                curve = recap.equityCurveR,
                lineColor = netColor
            )
        }

        // Playbook A-D Breakdown
        if (recap.closedCount > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                recap.playbookRows.forEach { row ->
                    val pbColor = when {
                        row.totalClosed == 0 -> InkTertiary
                        row.netR > 0.0 -> EmeraldBuy
                        row.netR < 0.0 -> CrimsonSell
                        else -> BullionGold
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ElevatedGraphite)
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "PB ${row.playbook.code}",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (row.totalClosed > 0) String.format(Locale.US, "%+.1fR", row.netR) else "—",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = pbColor,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (row.totalClosed > 0) "${row.wins}W/${row.losses}L" else "0t",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = InkTertiary
                        )
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Belum ada sinyal selesai pada periode ${selectedPeriod.label.lowercase()}. Tandai WIN / BE / LOSS / T-STOP pada sinyal di bawah untuk mengisi rekap.",
                style = MaterialTheme.typography.labelSmall,
                color = InkTertiary
            )
        }

        if (recap.sessionRows.isNotEmpty() && recap.closedCount > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "PERFORMA PER SESI MARKET (DST-AWARE)",
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("session_recap_row"),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                recap.sessionRows.forEach { sRow ->
                    val sColor = when {
                        sRow.totalClosed == 0 -> InkTertiary
                        sRow.netR > 0.0 -> EmeraldBuy
                        sRow.netR < 0.0 -> CrimsonSell
                        else -> BullionGold
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ElevatedGraphite)
                            .padding(vertical = 6.dp, horizontal = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = sRow.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = if (sRow.totalClosed > 0) String.format(Locale.US, "%+.1fR", sRow.netR) else "—",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = sColor,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = if (sRow.totalClosed > 0) String.format(Locale.US, "%.0f%%·%dt", sRow.winRatePct, sRow.totalClosed) else "0t",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = InkTertiary,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        if (recap.legacyBeWarningCount > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("legacy_be_warning_banner"),
                shape = RoundedCornerShape(8.dp),
                color = BullionGold.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, BullionGold.copy(alpha = 0.55f))
            ) {
                Text(
                    text = "Peringatan data lama: ${recap.legacyBeWarningCount} hasil BE tercatat sebelum perbaikan replay BE (FASE 1) dan mungkin berisi BE palsu.",
                    style = MaterialTheme.typography.labelSmall,
                    color = BullionGold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        val recapCopyCtx = LocalContext.current
        var copiedAudit by remember(selectedPeriod, recap.closedCount, recap.totalNetR) { mutableStateOf(false) }
        LaunchedEffect(copiedAudit) {
            if (copiedAudit) {
                delay(1600L)
                copiedAudit = false
            }
        }
        OutlinedButton(
            onClick = {
                val summaryText = buildString {
                    appendLine("GoldNote XAU — Ringkasan Audit (${selectedPeriod.label})")
                    appendLine(String.format(Locale.US, "Trade: %d (%dW/%dL/%dBE/%dTS)", recap.closedCount, recap.wins, recap.losses, recap.breakevens, recap.timeStops))
                    appendLine(String.format(Locale.US, "WR: %.1f%% | PF: %.2f | Net: %+.2fR | Exp: %+.2fR | MaxDD: %.2fR", recap.winRatePct, recap.profitFactor, recap.totalNetR, recap.expectancyR, recap.maxDrawdownR))
                    appendLine(String.format(Locale.US, "BUY: %d (%+.2fR) | SELL: %d (%+.2fR)", recap.buyClosed, recap.buyNetR, recap.sellClosed, recap.sellNetR))
                    if (recap.sessionRows.isNotEmpty()) {
                        val sessLine = recap.sessionRows.joinToString(" | ") { s ->
                            String.format(Locale.US, "%s %dt %+.2fR", s.shortLabel, s.totalClosed, s.netR)
                        }
                        appendLine("Sesi: $sessLine")
                    }
                    append("Shadow Live: $shadowSummary")
                }
                val cm = recapCopyCtx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("GoldNote XAU Audit Summary", summaryText))
                copiedAudit = true
            },
            border = BorderStroke(1.dp, (if (copiedAudit) EmeraldBuy else IceCyan).copy(alpha = 0.6f)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("copy_audit_recap_button")
        ) {
            Icon(
                imageVector = if (copiedAudit) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                contentDescription = null,
                tint = if (copiedAudit) EmeraldBuy else IceCyan,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (copiedAudit) "Ringkasan Audit Tersalin" else "Salin Ringkasan Audit Siap Bagikan",
                color = if (copiedAudit) EmeraldBuy else IceCyan,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Shadow Live: $shadowSummary",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
            color = IceCyan
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = "Evaluasi otomatis TP1 / BE (+1.0R) / SL / Time-Stop aktif dari harga live & catch-up M15.",
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary
        )
    }
}

@Composable
private fun EquityRSparkline(
    curve: List<Double>,
    lineColor: androidx.compose.ui.graphics.Color
) {
    val modelProducer = remember { CartesianChartModelProducer() }
    LaunchedEffect(curve) {
        if (curve.size >= 2) {
            modelProducer.runTransaction {
                lineModel { series(curve) }
            }
        }
    }

    val lineLayer = rememberLineCartesianLayer(
        lineProvider = LineCartesianLayer.LineProvider.series(
            LineCartesianLayer.rememberLine(
                fill = LineCartesianLayer.LineFill.single(Fill(lineColor)),
                areaFill = LineCartesianLayer.AreaFill.single(
                    Fill(
                        Brush.verticalGradient(
                            colors = listOf(
                                lineColor.copy(alpha = 0.28f),
                                lineColor.copy(alpha = 0.02f),
                            )
                        )
                    )
                ),
            )
        )
    )

    val startVal = curve.firstOrNull() ?: 0.0
    val endVal = curve.lastOrNull() ?: 0.0
    val chartDesc = String.format(
        Locale.US,
        "Grafik kurva ekuitas kumulatif R, %d titik data, dari %+.2fR hingga %+.2fR",
        curve.size, startVal, endVal
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedGraphite)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = chartDesc
            }
            .testTag("equity_vico_chart")
    ) {
        CartesianChartHost(
            chart = rememberCartesianChart(lineLayer),
            modelProducer = modelProducer,
            scrollState = rememberVicoScrollState(scrollEnabled = curve.size > 16),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
