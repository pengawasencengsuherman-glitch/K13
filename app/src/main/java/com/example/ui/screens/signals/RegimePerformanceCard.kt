package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.MarketRegime
import com.example.core.RegimePerformanceRow
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.components.regimeColor
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import java.util.Locale

@Composable
fun RegimePerformanceCard(
    rows: List<RegimePerformanceRow>,
    selectedRegime: MarketRegime?,
    onSelectRegime: (MarketRegime?) -> Unit,
    modifier: Modifier = Modifier
) {
    val totalClosed = rows.sumOf { it.closedCount }
    TerminalCard(modifier = modifier.testTag("regime_performance_card")) {
        SectionHeader(
            title = "Performa per Rezim",
            badge = if (selectedRegime != null) selectedRegime.shortLabel else "$totalClosed SELESAI",
            badgeColor = selectedRegime?.let { regimeColor(it) } ?: if (totalClosed > 0) EmeraldBuy else InkSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Ketuk salah satu rezim untuk memfilter riwayat sinyal di bawah secara instan (100% data lokal Room Vault).",
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary
        )
        Spacer(modifier = Modifier.height(10.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { row ->
                val isSelected = selectedRegime == row.regime
                val rColor = regimeColor(row.regime)
                val netRColor = when {
                    row.closedCount == 0 -> InkTertiary
                    row.netR > 0.001 -> EmeraldBuy
                    row.netR < -0.001 -> CrimsonSell
                    else -> InkSecondary
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSelected) rColor.copy(alpha = 0.14f) else ElevatedGraphite,
                    border = BorderStroke(1.dp, if (isSelected) rColor else HairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable {
                            onSelectRegime(if (isSelected) null else row.regime)
                        }
                        .testTag("regime_perf_row_${row.regime.name.lowercase()}")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                StatusPill(
                                    text = row.regime.shortLabel,
                                    color = rColor,
                                    bgColor = rColor.copy(alpha = 0.14f),
                                    showDot = true
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${row.closedCount} selesai · ${row.activeCount} aktif",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = InkSecondary,
                                    maxLines = 1
                                )
                            }
                            Text(
                                text = if (row.closedCount == 0) {
                                    "—"
                                } else {
                                    String.format(Locale.US, "%.0f%% · %+.2fR", row.winRatePct, row.netR)
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                color = netRColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (row.closedCount > 0) {
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { (row.winRatePct / 100.0).toFloat().coerceIn(0f, 1f) },
                                color = rColor,
                                trackColor = HairlineBorder,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "${row.wins}W / ${row.losses}L",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                color = InkTertiary
                            )
                        }
                    }
                }
            }
        }
    }
}
