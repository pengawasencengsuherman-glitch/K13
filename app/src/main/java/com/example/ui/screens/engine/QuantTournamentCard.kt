package com.example.ui.screens.engine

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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.EngineSnapshot
import com.example.core.TournamentLiveRow
import com.example.core.TournamentReport
import com.example.core.TournamentStatus
import com.example.core.TournamentTimeframe
import com.example.ui.components.MetricCell
import com.example.ui.components.SectionHeader
import com.example.ui.components.TerminalCard
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.SlateMuted
import java.util.Locale

@Composable
internal fun QuantTournamentCard(
    snapshot: EngineSnapshot,
    report: TournamentReport?,
    selectedTimeframe: TournamentTimeframe,
    onSelectTimeframe: (TournamentTimeframe) -> Unit,
    isRunning: Boolean,
    onRunTournament: () -> Unit,
    onToggleAutoElim: (Boolean) -> Unit,
    onResetTournament: () -> Unit
) {
    var expandAllLive by rememberSaveable { mutableStateOf(false) }

    val autoElim = snapshot.tournamentAutoElimEnabled
    val liveRows = snapshot.tournamentLiveRows
    val elimLiveCount = liveRows.count { it.status == TournamentStatus.ELIMINATED }
    val champName = report?.championName
        ?: liveRows.firstOrNull { it.status == TournamentStatus.CHAMPION }?.engineName

    TerminalCard(
        borderColor = BullionGold.copy(alpha = 0.45f),
        modifier = Modifier.testTag("quant_tournament_card")
    ) {
        SectionHeader(
            title = "Arena 11 Mesin Ortogonal Baru",
            badge = when {
                champName != null -> "JUARA: $champName"
                elimLiveCount > 0 -> "$elimLiveCount GUGUR"
                else -> "11 MESIN"
            },
            badgeColor = if (champName != null) EmeraldBuy else BullionGold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Kualifikasi walk-forward kausal independen (${selectedTimeframe.label}) dengan biaya realistik 1× & 2× (spread, rollover, swap Rabu 3×, guard gap akhir pekan).",
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = ElevatedGraphite,
            border = BorderStroke(1.dp, HairlineBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-Eliminasi Mesin Gagal",
                        style = MaterialTheme.typography.labelMedium,
                        color = InkPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (autoElim) {
                            "Aktif · mesin gagal biaya 2× / DD tinggi / shadow rugi (≥10t) otomatis dinonaktifkan."
                        } else {
                            "Nonaktif · seluruh 11 mesin ortogonal tetap berjalan tanpa eliminasi."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = InkTertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = autoElim,
                    onCheckedChange = onToggleAutoElim,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = BullionGold,
                        checkedTrackColor = GoldContainer
                    ),
                    modifier = Modifier.testTag("tournament_auto_elim_switch")
                )
            }
        }

        if (liveRows.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { expandAllLive = !expandAllLive }
                    .testTag("tournament_expand_live_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "STATUS LIVE (${liveRows.size} MESIN) · ${liveRows.count { it.status != TournamentStatus.ELIMINATED }} AKTIF",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkTertiary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expandAllLive) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Tampilkan semua 11 mesin",
                    tint = BullionGold,
                    modifier = Modifier.size(20.dp)
                )
            }
            val visibleRows = if (expandAllLive) liveRows else liveRows.take(4)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                visibleRows.forEach { row ->
                    LiveChallengerRowItem(row)
                }
            }
            if (!expandAllLive && liveRows.size > 4) {
                Text(
                    text = "+ ${liveRows.size - 4} mesin ortogonal lainnya (ketuk header di atas untuk membuka semua).",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkTertiary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ModeChipButton(
                label = "Arena H1",
                selected = selectedTimeframe == TournamentTimeframe.H1,
                onClick = { onSelectTimeframe(TournamentTimeframe.H1) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("tournament_tf_h1")
            )
            ModeChipButton(
                label = "Arena M15",
                selected = selectedTimeframe == TournamentTimeframe.M15,
                onClick = { onSelectTimeframe(TournamentTimeframe.M15) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("tournament_tf_m15")
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onRunTournament,
                enabled = !isRunning,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GoldContainer,
                    contentColor = BullionGold,
                    disabledContainerColor = ElevatedGraphite,
                    disabledContentColor = SlateMuted
                ),
                border = BorderStroke(1.dp, BullionGold.copy(alpha = 0.55f)),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("tournament_run_button")
            ) {
                if (isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = BullionGold
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Menilai di ${selectedTimeframe.label}…", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                } else {
                    Text("Uji Walk-Forward (${selectedTimeframe.label})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
            OutlinedButton(
                onClick = onResetTournament,
                enabled = !isRunning,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("tournament_reset_button")
            ) {
                Text("Reset", style = MaterialTheme.typography.labelMedium, color = InkSecondary, fontWeight = FontWeight.SemiBold)
            }
        }

        if (report != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MetricCell(
                    label = "LOLOS 2×",
                    value = "${report.survivorCount}",
                    valueColor = if (report.survivorCount > 0) EmeraldBuy else BullionGold,
                    subtext = "TF ${report.timeframe.label}",
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = "GUGUR",
                    value = "${report.eliminatedCount}",
                    valueColor = if (report.eliminatedCount > 0) CrimsonSell else InkSecondary,
                    subtext = "gagal uji",
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = "JUARA",
                    value = report.championName ?: "—",
                    valueColor = if (report.championName != null) EmeraldBuy else SlateMuted,
                    subtext = "skor terbaik",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ElevatedGraphite)
                    .padding(10.dp)
                    .testTag("tournament_report_box")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Dataset: ${report.datasetLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkSecondary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text("Mesin", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(1.3f))
                        Text("N", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(0.45f))
                        Text("1× R", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(0.7f))
                        Text("2× R", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(0.7f))
                        Text("t", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(0.6f))
                        Text("Status", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(0.85f))
                    }
                    report.rows.forEach { row ->
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = row.engineName,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (row.status == TournamentStatus.ELIMINATED) SlateMuted else InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1.3f)
                                )
                                Text(
                                    text = "${row.stats1x.trades}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = InkPrimary,
                                    modifier = Modifier.weight(0.45f)
                                )
                                Text(
                                    text = if (row.stats1x.trades > 0) String.format(Locale.US, "%+.1f", row.stats1x.netR) else "—",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = if (row.stats1x.trades == 0) SlateMuted else if (row.stats1x.netR >= 0.0) EmeraldBuy else CrimsonSell,
                                    modifier = Modifier.weight(0.7f)
                                )
                                Text(
                                    text = if (row.stats2x.trades > 0) String.format(Locale.US, "%+.1f", row.stats2x.netR) else "—",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont, fontWeight = FontWeight.Bold),
                                    color = if (row.stats2x.trades == 0) SlateMuted else if (row.stats2x.netR >= 0.0) EmeraldBuy else CrimsonSell,
                                    modifier = Modifier.weight(0.7f)
                                )
                                Text(
                                    text = if (row.stats1x.trades >= 2) String.format(Locale.US, "%+.1f", row.stats1x.tStat) else "—",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = if (row.stats1x.tStat >= 1.5) EmeraldBuy else InkSecondary,
                                    modifier = Modifier.weight(0.6f)
                                )
                                Text(
                                    text = row.status.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = statusColor(row.status),
                                    maxLines = 1,
                                    modifier = Modifier.weight(0.85f)
                                )
                            }
                            if (!row.eliminationReason.isNullOrBlank() && row.status == TournamentStatus.ELIMINATED) {
                                Text(
                                    text = "↳ ${row.eliminationReason}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CrimsonSell.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Text(
                        text = report.summaryNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = InkTertiary
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeChipButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) GoldContainer else ElevatedGraphite,
        border = BorderStroke(1.dp, if (selected) BullionGold else HairlineBorder),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable { onClick() }
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) BullionGold else InkSecondary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LiveChallengerRowItem(row: TournamentLiveRow) {
    val sc = statusColor(row.status)
    val sb = statusBg(row.status)
    val sig = row.signal
    val dirLabel = when {
        row.status == TournamentStatus.ELIMINATED -> "OFF"
        row.openDirLabel != null -> if (row.openMovedToBe) "${row.openDirLabel}·BE" else "LIVE ${row.openDirLabel}"
        sig?.isActionable == true -> sig.direction.label
        else -> "WAIT"
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = ElevatedGraphite,
        border = BorderStroke(
            1.dp,
            if (row.status == TournamentStatus.ELIMINATED) CrimsonSell.copy(alpha = 0.25f) else HairlineBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${row.rank}. ${row.engineName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (row.status == TournamentStatus.ELIMINATED) SlateMuted else InkPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = row.familyTag,
                        style = MaterialTheme.typography.labelSmall,
                        color = InkTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = sb,
                    border = BorderStroke(1.dp, sc.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = row.status.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = sc,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (sig != null && sig.gateReason != "WARMUP") {
                        "${sig.primaryMetricLabel}: ${sig.primaryMetricValue}"
                    } else "Menunggu warmup H1",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                val netText = if (row.stat.totalAll > 0) {
                    String.format(Locale.US, "%+.2fR (%d) · %s", row.stat.netR, row.stat.totalAll, dirLabel)
                } else dirLabel
                Text(
                    text = netText,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont, fontWeight = FontWeight.Bold),
                    color = when {
                        row.status == TournamentStatus.ELIMINATED -> CrimsonSell
                        row.openDirLabel == "BUY" || (sig?.isActionable == true && sig.direction.label == "BUY") -> EmeraldBuy
                        row.openDirLabel == "SELL" || (sig?.isActionable == true && sig.direction.label == "SELL") -> CrimsonSell
                        else -> InkSecondary
                    }
                )
            }
            if (!row.eliminationReason.isNullOrBlank() && row.status == TournamentStatus.ELIMINATED) {
                Text(
                    text = "Alasan: ${row.eliminationReason}",
                    style = MaterialTheme.typography.labelSmall,
                    color = CrimsonSell.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun statusColor(status: TournamentStatus): androidx.compose.ui.graphics.Color = when (status) {
    TournamentStatus.CHAMPION -> EmeraldBuy
    TournamentStatus.SURVIVOR -> BullionGold
    TournamentStatus.WARMUP -> AmberGate
    TournamentStatus.ELIMINATED -> CrimsonSell
}

private fun statusBg(status: TournamentStatus): androidx.compose.ui.graphics.Color = when (status) {
    TournamentStatus.CHAMPION -> EmeraldDim
    TournamentStatus.SURVIVOR -> GoldContainer
    TournamentStatus.WARMUP -> AmberDim
    TournamentStatus.ELIMINATED -> CrimsonDim
}
