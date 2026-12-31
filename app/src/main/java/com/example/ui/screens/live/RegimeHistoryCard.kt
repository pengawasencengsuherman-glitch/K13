package com.example.ui.screens.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.AuditLogItem
import com.example.core.MarketRegime
import com.example.core.MarketSessionClock
import com.example.core.ZfCoreEngine
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.components.regimeColor
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont

private const val REGIME_SHIFT_PREFIX = "Rezim Berubah:"

@Composable
fun RegimeHistoryCard(
    currentRegime: MarketRegime,
    regimeStreak: Int,
    auditLogs: List<AuditLogItem>
) {
    val shifts = remember(auditLogs) {
        auditLogs
            .filter { it.title.startsWith(REGIME_SHIFT_PREFIX) }
            .take(5)
    }
    val regColor = regimeColor(currentRegime)

    TerminalCard(modifier = Modifier.testTag("regime_history_card")) {
        SectionHeader(
            title = "Riwayat Transisi Rezim",
            badge = "${currentRegime.shortLabel} · $regimeStreak/${ZfCoreEngine.HYSTERESIS_BARS_REQUIRED}",
            badgeColor = regColor
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (shifts.isEmpty()) {
            Text(
                text = "Belum ada transisi rezim terkonfirmasi (histeresis 3-bar M15). Saat rezim TRANSISI, entry baru ditahan otomatis.",
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                shifts.forEach { log ->
                    val transitionText = log.title.removePrefix(REGIME_SHIFT_PREFIX).trim()
                    val targetShort = transitionText.substringAfter("→", "").trim()
                    val targetRegime = MarketRegime.entries.firstOrNull { it.shortLabel == targetShort }
                    val chipColor = targetRegime?.let { regimeColor(it) } ?: InkSecondary
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ElevatedGraphite)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Timeline,
                            contentDescription = null,
                            tint = chipColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = transitionText,
                                style = MaterialTheme.typography.bodySmall,
                                color = InkPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${MarketSessionClock.formatWibShortDateTime(log.timestampMs)} · ${log.detail}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                color = InkTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (targetRegime != null) {
                            Spacer(modifier = Modifier.width(6.dp))
                            StatusPill(
                                text = targetRegime.shortLabel,
                                color = chipColor,
                                bgColor = chipColor.copy(alpha = 0.14f)
                            )
                        }
                    }
                }
            }
        }
    }
}
