package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.ReportProblem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ApexDirection
import com.example.core.EngineDeviationRow
import com.example.core.OrthogonalDeviationSnapshot
import com.example.core.OrthogonalHealthStatus
import com.example.ui.theme.AmberDim
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CarbonSurface
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.SlateMuted
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private enum class DeviationFilter(val label: String, val tag: String) {
    ALL("Semua", "dev_filter_all"),
    ORT11("11 Ort", "dev_filter_ort11"),
    V2V3("V2/V3/Meta", "dev_filter_v2v3"),
    ALERTS("Alert", "dev_filter_alerts")
}

@Composable
fun OrthogonalDeviationSummaryBar(
    telemetry: OrthogonalDeviationSnapshot,
    onClickOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = when {
        telemetry.outlierCount > 0 -> CrimsonSell
        telemetry.driftAlertCount > 0 || telemetry.regimeLabel == "TERPOLARISASI" -> BullionGold
        telemetry.regimeLabel == "KONVERGEN KUAT" -> EmeraldBuy
        else -> ChampagneGold
    }
    val bg = when {
        telemetry.outlierCount > 0 -> CrimsonDim.copy(alpha = 0.45f)
        telemetry.regimeLabel == "KONVERGEN KUAT" -> EmeraldDim.copy(alpha = 0.45f)
        else -> AmberDim.copy(alpha = 0.35f)
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClickOpen() }
            .testTag("orthogonal_deviation_summary_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (telemetry.outlierCount > 0) Icons.Rounded.ReportProblem else Icons.Rounded.AutoGraph,
                contentDescription = "Ringkasan deviasi ortogonal",
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "Ortogonal ${telemetry.stabilityScore}/100 · ${telemetry.regimeLabel}",
                fontFamily = MonoFont,
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = String.format(Locale.US, "N_eff %.1f · %d out · %d drift", telemetry.effectiveIndependentFamilies, telemetry.outlierCount, telemetry.driftAlertCount),
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun OrthogonalDeviationCard(
    telemetry: OrthogonalDeviationSnapshot,
    modifier: Modifier = Modifier
) {
    var filter by rememberSaveable { mutableStateOf(DeviationFilter.ALL) }
    var showAllRows by rememberSaveable { mutableStateOf(false) }
    var showAuditLogs by rememberSaveable { mutableStateOf(true) }

    val filteredRows = remember(telemetry.rows, filter) {
        when (filter) {
            DeviationFilter.ALL -> telemetry.rows
            DeviationFilter.ORT11 -> telemetry.rows.filter { it.group == "ORT-11" }
            DeviationFilter.V2V3 -> telemetry.rows.filter { it.group != "ORT-11" }
            DeviationFilter.ALERTS -> telemetry.rows.filter {
                it.status == OrthogonalHealthStatus.OUTLIER ||
                    it.status == OrthogonalHealthStatus.DRIFT ||
                    it.isActionable
            }
        }
    }
    val visibleRows = if (showAllRows) filteredRows else filteredRows.take(8)
    val accent = when {
        telemetry.outlierCount > 0 -> CrimsonSell
        telemetry.regimeLabel == "KONVERGEN KUAT" -> EmeraldBuy
        telemetry.regimeLabel == "TERPOLARISASI" -> BullionGold
        else -> ChampagneGold
    }

    TerminalCard(
        contentPadding = 14,
        modifier = modifier
            .fillMaxWidth()
            .testTag("orthogonal_deviation_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = "Pelacakan deviasi ortogonal",
                        tint = BullionGold,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Pelacakan Performa & Deviasi Ortogonal",
                            style = MaterialTheme.typography.titleSmall,
                            color = InkPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${telemetry.totalEngines} mesin aktif (${telemetry.buyCount}B · ${telemetry.sellCount}S · ${telemetry.neutralCount}W) · Stabilitas ${telemetry.stabilityScore}/100",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = ElevatedGraphite,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))
                ) {
                    Text(
                        text = telemetry.regimeLabel,
                        fontFamily = MonoFont,
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Fleet metrics strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FleetMiniStat("Dispersi", String.format(Locale.US, "%.2f", telemetry.fleetDispersion), if (telemetry.fleetDispersion >= 0.78) CrimsonSell else InkPrimary, Modifier.weight(1f))
                FleetMiniStat("N_eff", String.format(Locale.US, "%.1f kel", telemetry.effectiveIndependentFamilies), BullionGold, Modifier.weight(1f))
                FleetMiniStat("Ort Avg", "${telemetry.avgOrthogonalIndexPct}%", EmeraldBuy, Modifier.weight(1f))
                FleetMiniStat("Alert", "${telemetry.outlierCount}O/${telemetry.driftAlertCount}D", if (telemetry.outlierCount + telemetry.driftAlertCount > 0) CrimsonSell else InkSecondary, Modifier.weight(1f))
            }

            // Real-time Polarity Bar (Canvas)
            FleetPolarityBar(
                buyCount = telemetry.buyCount,
                neutralCount = telemetry.neutralCount,
                sellCount = telemetry.sellCount,
                consensusBias = telemetry.consensusBias
            )

            // Filter Chips (48dp touch targets)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DeviationFilter.entries.forEach { f ->
                    val selected = filter == f
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { filter = f }
                            .testTag(f.tag),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) AmberDim else ElevatedGraphite,
                            border = BorderStroke(1.dp, if (selected) BullionGold else HairlineBorder)
                        ) {
                            Text(
                                text = f.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) BullionGold else InkSecondary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            // Per-engine rows
            if (visibleRows.isEmpty()) {
                Text(
                    text = "Belum ada mesin yang cocok dengan filter ini.",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkTertiary
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    visibleRows.forEach { row ->
                        EngineDeviationRowTile(row = row)
                    }
                }
                if (filteredRows.size > 8) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showAllRows = !showAllRows }
                            .testTag("toggle_all_deviation_rows"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (showAllRows) "Ringkas daftar mesin" else "Lihat semua ${filteredRows.size} mesin",
                                style = MaterialTheme.typography.labelSmall,
                                color = BullionGold,
                                fontWeight = FontWeight.Bold
                            )
                            Icon(
                                imageVector = if (showAllRows) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = "Perluas atau ringkas daftar mesin",
                                tint = BullionGold,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // Automatic Orthogonal Audit Log strip
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ElevatedGraphite,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orthogonal_auto_audit_strip")
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { showAuditLogs = !showAuditLogs },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = "Log audit otomatis",
                                tint = BullionGold,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Log Audit Otomatis (${telemetry.recentAuditEvents.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = InkPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Icon(
                            imageVector = if (showAuditLogs) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "Tampilkan log audit otomatis",
                            tint = BullionGold,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    AnimatedVisibility(visible = showAuditLogs) {
                        Column(
                            modifier = Modifier.padding(top = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (telemetry.recentAuditEvents.isEmpty()) {
                                Text(
                                    text = "Armada stabil — belum ada outlier, drift whipsaw, atau polarisasi baru.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = InkTertiary
                                )
                            } else {
                                val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
                                telemetry.recentAuditEvents.take(5).forEach { ev ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(CarbonSurface)
                                            .padding(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = ev.title,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = BullionGold,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = timeFmt.format(Date(ev.timestampMs)),
                                                fontFamily = MonoFont,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = InkTertiary
                                            )
                                        }
                                        Text(
                                            text = ev.detail,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = InkSecondary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FleetMiniStat(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = ElevatedGraphite,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = InkTertiary, maxLines = 1)
            Text(
                text = value,
                fontFamily = MonoFont,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FleetPolarityBar(
    buyCount: Int,
    neutralCount: Int,
    sellCount: Int,
    consensusBias: Double
) {
    val total = (buyCount + neutralCount + sellCount).coerceAtLeast(1).toFloat()
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
        ) {
            val buyW = (buyCount / total) * size.width
            val neuW = (neutralCount / total) * size.width
            val sellW = (sellCount / total) * size.width
            if (buyW > 0f) drawRect(EmeraldBuy, Offset.Zero, Size(buyW, size.height))
            if (neuW > 0f) drawRect(HairlineBorder, Offset(buyW, 0f), Size(neuW, size.height))
            if (sellW > 0f) drawRect(CrimsonSell, Offset(buyW + neuW, 0f), Size(sellW, size.height))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("BUY $buyCount", style = MaterialTheme.typography.labelSmall, color = EmeraldBuy, fontFamily = MonoFont)
            Text(
                text = String.format(Locale.US, "Bias %+.2f", consensusBias),
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary,
                fontFamily = MonoFont
            )
            Text("SELL $sellCount", style = MaterialTheme.typography.labelSmall, color = CrimsonSell, fontFamily = MonoFont)
        }
    }
}

@Composable
private fun EngineDeviationRowTile(row: EngineDeviationRow) {
    val statusColor = when (row.status) {
        OrthogonalHealthStatus.OUTLIER -> CrimsonSell
        OrthogonalHealthStatus.DRIFT -> BullionGold
        OrthogonalHealthStatus.INDEPENDEN -> ChampagneGold
        OrthogonalHealthStatus.SELARAS -> EmeraldBuy
        OrthogonalHealthStatus.STANDBY -> SlateMuted
    }
    val dirColor = when (row.direction) {
        ApexDirection.BUY -> EmeraldBuy
        ApexDirection.SELL -> CrimsonSell
        ApexDirection.NEUTRAL -> InkTertiary
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = ElevatedGraphite,
        border = BorderStroke(1.dp, if (row.status == OrthogonalHealthStatus.OUTLIER) CrimsonSell.copy(alpha = 0.5f) else HairlineBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = row.engineName,
                        style = MaterialTheme.typography.labelMedium,
                        color = InkPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = row.group,
                        fontFamily = MonoFont,
                        style = MaterialTheme.typography.labelSmall,
                        color = InkTertiary
                    )
                    Text(
                        text = row.direction.label,
                        fontFamily = MonoFont,
                        style = MaterialTheme.typography.labelSmall,
                        color = dirColor,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = row.status.label,
                    fontFamily = MonoFont,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    fontWeight = FontWeight.Bold
                )
            }

            // Metrics line
            val perfPart = if (row.closedTrades > 0) {
                String.format(Locale.US, " · %dT %+.1fR %.2f×", row.closedTrades, row.netR, row.weightMultiplier)
            } else ""
            Text(
                text = String.format(
                    Locale.US,
                    "Dev %.2f · Ort %d%% · SL Z %+.1fσ · Flip %d%s",
                    row.deviationFromConsensus,
                    row.orthogonalIndexPct,
                    row.slDistanceZ,
                    row.rollingFlipCount,
                    perfPart
                ),
                fontFamily = MonoFont,
                style = MaterialTheme.typography.labelSmall,
                color = if (abs(row.slDistanceZ) >= 2.5) CrimsonSell else InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = row.statusReason,
                style = MaterialTheme.typography.labelSmall,
                color = InkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
