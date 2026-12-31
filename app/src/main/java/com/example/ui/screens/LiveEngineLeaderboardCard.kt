package com.example.ui.screens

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
import androidx.compose.material.icons.rounded.Leaderboard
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.LiveEngineRankRow
import com.example.core.LiveEngineTier
import com.example.core.LiveRecapMode
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.CyanDim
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
fun LiveEngineLeaderboardCard(
    soloRows: List<LiveEngineRankRow>,
    confluenceRows: List<LiveEngineRankRow>,
    soloClosedTotal: Int,
    soloActiveCount: Int
) {
    var mode by rememberSaveable { mutableStateOf(LiveRecapMode.SOLO) }
    val activeRows = if (mode == LiveRecapMode.SOLO) soloRows else confluenceRows
    val anyClosed = activeRows.any { it.totalAll > 0 }
    val badgeText = when {
        mode == LiveRecapMode.SOLO && soloActiveCount > 0 -> "$soloActiveCount LIVE"
        mode == LiveRecapMode.SOLO -> "$soloClosedTotal SELESAI"
        else -> "${activeRows.maxOfOrNull { it.totalAll } ?: 0} MAX"
    }

    TerminalCard(
        borderColor = IceCyan.copy(alpha = 0.35f),
        modifier = Modifier.testTag("live_engine_leaderboard_card")
    ) {
        SectionHeader(
            title = "Peringkat Live 11 Mesin",
            badge = badgeText,
            badgeColor = if (anyClosed) EmeraldBuy else IceCyan
        )
        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = if (mode == LiveRecapMode.SOLO) {
                "11 mesin ortogonal baru (6 keluarga) — shadow mandiri dengan Ask/Bid + biaya & BE +1.0R. Rekap backtest 21 mesin (3 V3 + 7 V2 + 11 Ortogonal) ada di tab Hitung."
            } else {
                "Partisipasi 11 mesin ortogonal baru dalam shadow konfluensi bersama (bobot adaptif aktif)."
            },
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Segmented Mode Toggle (Solo vs Konfluensi) — 48.dp touch target
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LiveRecapMode.entries.forEach { entry ->
                val isSelected = mode == entry
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .semantics {
                            selected = isSelected
                        }
                        .clickable(role = Role.Tab) { mode = entry }
                        .testTag("recap_mode_${entry.name.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = if (isSelected) GoldContainer else ElevatedGraphite,
                        border = BorderStroke(1.dp, if (isSelected) BullionGold else HairlineBorder)
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = entry.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) BullionGold else InkSecondary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (!anyClosed && soloActiveCount == 0 && mode == LiveRecapMode.SOLO) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ElevatedGraphite)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Leaderboard,
                    contentDescription = null,
                    tint = IceCyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Belum ada trade shadow live yang selesai. Peringkat terisi otomatis saat mesin memicu sinyal pada harga live segar (tanpa data dummy).",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            activeRows.forEach { row ->
                LiveEngineRankItem(
                    row = row,
                    showWeight = mode == LiveRecapMode.CONFLUENCE
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Urutan memakai skor Bayesian (prior 10 trade) agar 1 trade beruntung tidak langsung memuncaki peringkat.",
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary
        )
    }
}

@Composable
private fun LiveEngineRankItem(
    row: LiveEngineRankRow,
    showWeight: Boolean
) {
    val rankColors: Pair<Color, Color> = when {
        row.totalAll == 0 -> InkTertiary to HairlineBorder.copy(alpha = 0.45f)
        row.rank == 1 -> BullionGold to GoldContainer
        row.rank == 2 -> IceCyan to CyanDim
        row.rank == 3 -> AmberGate to AmberDim
        else -> InkSecondary to HairlineBorder.copy(alpha = 0.6f)
    }

    val tierColors: Pair<Color, Color> = when (row.tier) {
        LiveEngineTier.UNGGUL -> EmeraldBuy to EmeraldDim
        LiveEngineTier.SEHAT -> IceCyan to CyanDim
        LiveEngineTier.WASPADA -> CrimsonSell to CrimsonDim
        LiveEngineTier.KALIBRASI -> AmberGate to AmberDim
        LiveEngineTier.MENUNGGU -> InkTertiary to HairlineBorder.copy(alpha = 0.5f)
    }

    val netColor = when {
        row.totalAll == 0 -> InkTertiary
        row.netR > 0.0 -> EmeraldBuy
        row.netR < 0.0 -> CrimsonSell
        else -> BullionGold
    }

    val desc = buildString {
        append("Peringkat ${row.rank}, ${row.displayName}, ")
        if (row.totalAll == 0) {
            append("belum ada trade selesai, status ${row.tier.label}")
        } else {
            append(
                String.format(
                    Locale.US,
                    "%d menang, %d kalah, %d impas, win rate %.0f persen, net %+.2f R, status %s",
                    row.wins, row.losses, row.breakevens, row.winRatePct, row.netR, row.tier.label
                )
            )
        }
        if (row.hasOpenShadow && row.openDirLabel != null) {
            append(", posisi live ${row.openDirLabel}")
            if (row.openMovedToBe) append(" breakeven")
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedGraphite)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = desc
            }
            .testTag("engine_rank_row_${row.engineId.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 32.dp, height = 28.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(rankColors.second),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "#${row.rank}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = rankColors.first,
                fontWeight = FontWeight.ExtraBold
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (row.totalAll > 0 || row.hasOpenShadow) InkPrimary else InkSecondary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (row.hasOpenShadow && row.openDirLabel != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    val isBuy = row.openDirLabel == "BUY"
                    val liveLabel = if (row.openMovedToBe) "${row.openDirLabel} BE" else row.openDirLabel
                    StatusPill(
                        text = liveLabel,
                        color = if (isBuy) EmeraldBuy else CrimsonSell,
                        bgColor = if (isBuy) EmeraldDim else CrimsonDim
                    )
                }
            }
            val subText = if (row.totalAll == 0) {
                row.familyLabel
            } else {
                val wrText = if (row.totalDecisive > 0) String.format(Locale.US, "WR %.0f%%", row.winRatePct) else "WR —"
                val wText = if (showWeight) String.format(Locale.US, " · %.2f×", row.weightMultiplier) else ""
                "${row.wins}W/${row.losses}L/${row.breakevens}B · $wrText$wText"
            }
            Text(
                text = subText,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = if (row.totalAll > 0) MonoFont else MaterialTheme.typography.labelSmall.fontFamily),
                color = InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = if (row.totalAll > 0) String.format(Locale.US, "%+.2fR", row.netR) else "—",
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFont),
                color = netColor,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(2.dp))
            StatusPill(
                text = row.tier.label,
                color = tierColors.first,
                bgColor = tierColors.second
            )
        }
    }
}
