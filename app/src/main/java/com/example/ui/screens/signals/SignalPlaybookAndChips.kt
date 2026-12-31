package com.example.ui.screens.signals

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
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.EngineSnapshot
import com.example.core.PlaybookType
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.components.regimeColor
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary

@Composable
internal fun PlaybookEligibilityCard(snapshot: EngineSnapshot) {
    val regColor = regimeColor(snapshot.regime)
    TerminalCard {
        SectionHeader(
            title = "Matriks Playbook A–D",
            badge = snapshot.regime.shortLabel,
            badgeColor = regColor
        )
        Spacer(modifier = Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaybookType.entries.forEach { pb ->
                val unlocked = pb in snapshot.regime.allowedPlaybooks
                val detail = when (pb) {
                    PlaybookType.A_TREND -> "Semua sesi aktif · searah HTF · pullback VWAP · TTL 90m"
                    PlaybookType.B_SWEEP -> "Sweep 20-bar / Asian H-L · ekor ≥35% + reclaim · TTL 60m"
                    PlaybookType.C_MEAN_REV -> "Ranging · |z_drift|≥max(1.6, 0.9×P90) · deselerasi"
                    PlaybookType.D_BREAKOUT -> "London/Overlap/Expand · V_ratio≥1.15× / fallback range"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (unlocked) EmeraldDim.copy(alpha = 0.5f) else ElevatedGraphite)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (unlocked) Icons.Rounded.CheckCircle else Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = if (unlocked) EmeraldBuy else InkTertiary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Playbook ${pb.code} — ${pb.title}",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (unlocked) InkPrimary else InkSecondary
                        )
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    StatusPill(
                        text = if (unlocked) "IZIN" else "MATI",
                        color = if (unlocked) EmeraldBuy else InkTertiary,
                        bgColor = if (unlocked) EmeraldDim else HairlineBorder
                    )
                }
            }
        }
    }
}

@Composable
internal fun RegimeFilterChip(
    label: String,
    selected: Boolean,
    activeColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (selected) activeColor.copy(alpha = 0.16f) else ElevatedGraphite,
            border = BorderStroke(1.dp, if (selected) activeColor else HairlineBorder)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) activeColor else InkSecondary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}
