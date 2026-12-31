package com.example.ui.screens.calculator

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.EngineConfig
import com.example.core.EngineSnapshot
import com.example.core.LotCalculationResult
import com.example.core.ResonanceMismatchResult
import com.example.ui.components.MetricCell
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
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
import java.util.Locale

@Composable
internal fun LotCalculatorCard(
    snapshot: EngineSnapshot,
    config: EngineConfig,
    equityText: String,
    riskText: String,
    entryText: String,
    slText: String,
    openCorrText: String,
    isMiniContract: Boolean,
    hasUserEditedPrice: Boolean,
    lotRes: LotCalculationResult,
    onEquityChange: (String) -> Unit,
    onRiskChange: (String) -> Unit,
    onEntryChange: (String) -> Unit,
    onSlChange: (String) -> Unit,
    onOpenCorrChange: (String) -> Unit,
    onSelectMiniContract: (Boolean) -> Unit,
    onResetToLivePrice: () -> Unit
) {
    TerminalCard {
        SectionHeader(
            title = "Kalkulator Lot Volatility Parity",
            badge = if (lotRes.isSkippedBelowMinLot) "SKIP" else "AMAN",
            badgeColor = if (lotRes.isSkippedBelowMinLot) CrimsonSell else EmeraldBuy
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Cap tier saat ini: ${String.format(Locale.US, "%.2f%%", snapshot.stress.tier.riskCapPct)} (${snapshot.stress.tier.name})",
                style = MaterialTheme.typography.labelSmall,
                color = BullionGold
            )
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onResetToLivePrice)
                    .testTag("use_live_price_button"),
                contentAlignment = Alignment.Center
            ) {
                StatusPill(
                    text = if (hasUserEditedPrice) "Pakai Harga Live" else "Auto Live",
                    color = if (hasUserEditedPrice) IceCyan else EmeraldBuy,
                    bgColor = if (hasUserEditedPrice) ElevatedGraphite else EmeraldDim,
                    showDot = !hasUserEditedPrice
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            CalcNumField("Ekuitas ($)", equityText, onEquityChange, Modifier.weight(1f))
            CalcNumField("Risiko Dasar (%)", riskText, onRiskChange, Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            CalcNumField("Entry XAUUSD", entryText, onEntryChange, Modifier.weight(1f))
            CalcNumField("Stop Loss", slText, onSlChange, Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CalcNumField("Risiko Korelasi (%)", openCorrText, onOpenCorrChange, Modifier.weight(1f))
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val miniLabel = if (config.contractSizeOz in 1.0..20.0 && config.contractSizeOz != 10.0) {
                    "${config.contractSizeOz.toInt()} oz"
                } else "10 oz"
                ContractToggle("100 oz", !isMiniContract, Modifier.weight(1f)) { onSelectMiniContract(false) }
                ContractToggle(miniLabel, isMiniContract, Modifier.weight(1f)) { onSelectMiniContract(true) }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = if (lotRes.isSkippedBelowMinLot) CrimsonDim else GoldContainer,
            border = BorderStroke(1.dp, if (lotRes.isSkippedBelowMinLot) CrimsonSell else BullionGold)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("UKURAN LOT AMAN (FLOOR)", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                        Text(
                            text = if (lotRes.isSkippedBelowMinLot) "0.00 (SKIP)" else String.format(Locale.US, "%.2f LOT", lotRes.safeLots),
                            style = MaterialTheme.typography.headlineMedium.copy(fontFamily = MonoFont),
                            color = if (lotRes.isSkippedBelowMinLot) CrimsonSell else ChampagneGold,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Icon(
                        imageVector = if (lotRes.isSkippedBelowMinLot) Icons.Rounded.Warning else Icons.Rounded.Calculate,
                        contentDescription = null,
                        tint = if (lotRes.isSkippedBelowMinLot) CrimsonSell else BullionGold,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    MetricCell("Budget $", String.format(Locale.US, "$%.2f", lotRes.riskBudgetUsd), Modifier.weight(1f), InkPrimary)
                    MetricCell("Jarak SL", String.format(Locale.US, "$%.2f", lotRes.slDistancePrice), Modifier.weight(1f), InkPrimary)
                    MetricCell("Cost/Lot", String.format(Locale.US, "$%.0f", lotRes.costPerLotUsd), Modifier.weight(1f), IceCyan)
                }
                if (lotRes.warning != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(lotRes.warning, style = MaterialTheme.typography.labelSmall, color = CrimsonSell)
                }
            }
        }
    }
}

@Composable
internal fun ResonanceMismatchCard(resonance: ResonanceMismatchResult) {
    val zColor = if (resonance.isAlertTriggered) CrimsonSell else EmeraldBuy
    TerminalCard(borderColor = if (resonance.isAlertTriggered) CrimsonSell else HairlineBorder) {
        SectionHeader(
            title = "Resonance Mismatch (Bab 9.2)",
            badge = if (resonance.isAlertTriggered) "ALERT" else "STABIL",
            badgeColor = zColor
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MetricCell("WR OOS", String.format(Locale.US, "%.1f%%", resonance.oosWinRatePct), Modifier.weight(1f), BullionGold)
            MetricCell("WR Live", String.format(Locale.US, "%.1f%%", resonance.liveWinRatePct), Modifier.weight(1f), zColor, "N = ${resonance.liveTradesCount}")
            MetricCell("Z-Score", String.format(Locale.US, "%+.2f", resonance.zScore), Modifier.weight(1f), zColor, "Batas ≤ -2.0")
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (resonance.liveTradesCount < 20) {
                "Butuh minimal 20 trade tertutup di Vault Sinyal untuk memicu alert statistik."
            } else if (resonance.isAlertTriggered) {
                "Deviasi ekstrem terdeteksi: turunkan risiko ke 25% (paper-shadow) & lakukan evaluasi Walk-Forward."
            } else {
                "Performa live selaras secara statistik dengan ekspektasi Out-of-Sample."
            },
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary
        )
    }
}

@Composable
internal fun CalcNumField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = { next ->
            if (next.length <= 10 && next.all { it.isDigit() || it == '.' || it == '-' }) {
                onChange(next)
            }
        },
        label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFont, color = InkPrimary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = BullionGold,
            unfocusedBorderColor = HairlineBorder,
            focusedContainerColor = ElevatedGraphite,
            unfocusedContainerColor = ElevatedGraphite,
            focusedLabelColor = BullionGold,
            unfocusedLabelColor = InkTertiary
        ),
        modifier = modifier
    )
}

@Composable
internal fun ContractToggle(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = if (selected) GoldContainer else ElevatedGraphite,
            border = BorderStroke(1.dp, if (selected) BullionGold else HairlineBorder)
        ) {
            Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = if (selected) BullionGold else InkSecondary,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
