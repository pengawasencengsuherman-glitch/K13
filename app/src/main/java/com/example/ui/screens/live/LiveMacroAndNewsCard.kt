package com.example.ui.screens.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.EngineSnapshot
import com.example.core.MarketSessionClock
import com.example.core.SmtDivergenceState
import com.example.ui.components.MetricCell
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.IceCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkTertiary
import java.util.Locale

@Composable
internal fun MacroAndNewsCard(
    snapshot: EngineSnapshot,
    nowTickMs: Long,
    onOpenControlTab: () -> Unit
) {
    TerminalCard {
        SectionHeader(
            title = "Makro & Korelasi Emas",
            badge = if (snapshot.macro.smtDivergence == SmtDivergenceState.NONE) "SELARAS" else "SMT",
            badgeColor = if (snapshot.macro.smtDivergence == SmtDivergenceState.NONE) EmeraldBuy else AmberGate
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricCell(
                label = "DXY",
                value = snapshot.macro.dxyPrice?.let { String.format(Locale.US, "%.2f", it) } ?: "—",
                subtext = snapshot.macro.dxyChangePct?.let { String.format(Locale.US, "%+.2f%%", it) },
                valueColor = IceCyan,
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "XAGUSD",
                value = snapshot.macro.xagPrice?.let { String.format(Locale.US, "$%.2f", it) } ?: "—",
                subtext = snapshot.macro.xagChangePct?.let { String.format(Locale.US, "%+.2f%%", it) },
                valueColor = InkPrimary,
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "US10Y",
                value = snapshot.macro.us10yYield?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—",
                subtext = snapshot.macro.us10yChangePct?.let { String.format(Locale.US, "%+.2f%%", it) },
                valueColor = BullionGold,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        val nextNews = snapshot.nextHighImpactNews
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedGraphite)
                .clickable { onOpenControlTab() }
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "BERITA MERAH USD BERIKUTNYA", style = MaterialTheme.typography.labelSmall, color = InkTertiary)
                Text(
                    text = nextNews?.title ?: "Tidak ada berita Tier-1 terdekat",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (nextNews != null) {
                val diffMs = (nextNews.timestampMs - nowTickMs).coerceAtLeast(0L)
                StatusPill(
                    text = MarketSessionClock.formatCountdown(diffMs),
                    color = if (diffMs <= 30 * 60_000L) CrimsonSell else BullionGold,
                    bgColor = if (diffMs <= 30 * 60_000L) CrimsonDim else GoldContainer
                )
            } else {
                StatusPill(text = "AMAN", color = EmeraldBuy, bgColor = EmeraldDim)
            }
        }
    }
}
