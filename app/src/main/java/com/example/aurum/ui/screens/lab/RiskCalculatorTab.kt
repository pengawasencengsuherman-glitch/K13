package com.example.aurum.ui.screens.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.aurum.domain.GrowthGear
import com.example.aurum.domain.GrowthLoopSnapshot
import com.example.aurum.domain.PositionSizingInput
import com.example.aurum.domain.PositionSizingResult
import com.example.aurum.ui.components.AurumCard
import com.example.aurum.ui.components.TelemetryBadge
import com.example.aurum.ui.components.formatLot
import com.example.aurum.ui.components.formatUsd
import com.example.aurum.ui.theme.BullionGold
import com.example.aurum.ui.theme.BullionGoldContainer
import com.example.aurum.ui.theme.HairlineBorder
import com.example.aurum.ui.theme.MonoFontFamily
import com.example.aurum.ui.theme.ObsidianBg
import com.example.aurum.ui.theme.ParchmentText
import com.example.aurum.ui.theme.SecondaryText
import com.example.aurum.ui.theme.SignalAmber
import com.example.aurum.ui.theme.SignalAmberBg
import com.example.aurum.ui.theme.SignalCrimson
import com.example.aurum.ui.theme.SignalCrimsonBg
import com.example.aurum.ui.theme.SignalEmerald
import com.example.aurum.ui.theme.SignalEmeraldBg
import com.example.aurum.ui.theme.SignalSapphire
import com.example.aurum.ui.theme.SlateSurface
import com.example.aurum.ui.theme.TertiaryText
import java.util.Locale

@Composable
fun RiskCalculatorTab(
    input: PositionSizingInput,
    result: PositionSizingResult,
    growthSnapshot: GrowthLoopSnapshot = GrowthLoopSnapshot(),
    onApplyGrowthRisk: () -> Unit = {},
    onUpdateInput: ((PositionSizingInput) -> PositionSizingInput) -> Unit,
) {
    var equityText by remember(input.equityUsd) {
        mutableStateOf(if (input.equityUsd % 1.0 == 0.0) input.equityUsd.toInt().toString() else input.equityUsd.toString())
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Primary Output Card: Safe Lot Size & Asymmetry
        AurumCard(
            containerColor = BullionGoldContainer.copy(alpha = 0.45f),
            borderColor = BullionGold.copy(alpha = 0.6f),
            modifier = Modifier.testTag("lot_result_card"),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "UKURAN LOT AMAN (XAU/USD)",
                    style = MaterialTheme.typography.labelSmall,
                    color = BullionGold,
                )
                TelemetryBadge(
                    text = if (result.isRiskSafe) "SURVIVAL FIRST" else "RISIKO > 1%",
                    fg = if (result.isRiskSafe) SignalEmerald else SignalAmber,
                    bg = if (result.isRiskSafe) SignalEmeraldBg else SignalAmberBg,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = formatLot(result.safeLotSize),
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = BullionGold,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "lot",
                        style = MaterialTheme.typography.titleMedium,
                        color = SecondaryText,
                        modifier = Modifier.padding(bottom = 5.dp),
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("RISIKO MAKSIMAL", style = MaterialTheme.typography.labelSmall, color = SecondaryText)
                    Text(
                        text = formatUsd(result.maxRiskUsd),
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily),
                        color = ParchmentText,
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Standar kontrak emas: 1,00 lot = 100 oz (gerak \$1,00 = \$100). Lot dibulatkan ke bawah ke kelipatan 0,01.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondaryText,
            )

            HorizontalDivider(color = BullionGold.copy(alpha = 0.25f), modifier = Modifier.padding(vertical = 12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                StatColumn("Biaya Eksekusi", formatUsd(result.executionCostUsd), SignalAmber)
                StatColumn("Erosi Risiko", "${String.format(Locale.US, "%.1f", result.costShareOfRiskPct)}%", if (result.isCostWarning) SignalCrimson else ParchmentText)
                StatColumn("Net R:R", "${String.format(Locale.US, "%.2f", result.netRewardToRisk)}R", SignalSapphire)
                StatColumn("BE Win Rate", "${String.format(Locale.US, "%.1f", result.breakEvenWinRatePct)}%", SignalEmerald)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianBg.copy(alpha = 0.7f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Estimasi Profit Bersih (TP tercapai)", style = MaterialTheme.typography.bodySmall, color = SecondaryText)
                Text(
                    text = formatUsd(result.netProfitTargetUsd),
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily),
                    color = SignalEmerald,
                )
            }
        }

        // Warnings if applicable
        if (result.safeLotSize < 0.01) {
            WarningStrip(
                text = "Modal atau risiko terlalu kecil untuk jarak SL ini (minimum 0,01 lot). Perlebar modal atau kecilkan SL hanya jika masuk akal.",
                isCritical = true,
            )
        }
        if (result.isCostWarning) {
            WarningStrip(
                text = "Biaya spread/komisi/slippage memakan ${String.format(Locale.US, "%.1f", result.costShareOfRiskPct)}% dari total risiko! Pertimbangkan pindah jam overlap London–NY.",
                isCritical = true,
            )
        }
        if (result.isSlTooTight) {
            WarningStrip(
                text = "Jarak Stop Loss < \$3,00 pada XAU/USD sangat rawan tersapu noise harian (cek MAE/MFE Anda).",
                isCritical = false,
            )
        }

        // Dynamic Compounding Growth Suggestion
        val (gearFg, gearBg) = when (growthSnapshot.gear) {
            GrowthGear.COMPOUND_BOOST -> SignalEmerald to SignalEmeraldBg
            GrowthGear.STANDARD -> BullionGold to BullionGoldContainer
            GrowthGear.RECOVERY -> SignalAmber to SignalAmberBg
            GrowthGear.HALT -> SignalCrimson to SignalCrimsonBg
        }
        AurumCard(borderColor = gearFg.copy(alpha = 0.45f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SARAN PERTUMBUHAN MAJEMUK • ${growthSnapshot.gear.badge}",
                        style = MaterialTheme.typography.labelSmall,
                        color = gearFg,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Risiko ${String.format(Locale.US, "%.2f", growthSnapshot.recommendedRiskPct)}% × Ekuitas ${formatUsd(growthSnapshot.compoundedEquityUsd)}",
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold),
                        color = ParchmentText,
                    )
                }
                if (growthSnapshot.projected20TradeGrowthPct != 0.0) {
                    TelemetryBadge(
                        text = "${String.format(Locale.US, "%+.1f", growthSnapshot.projected20TradeGrowthPct)}% / 20T",
                        fg = gearFg,
                        bg = gearBg,
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onApplyGrowthRisk,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("risk_apply_growth_btn"),
            ) {
                Text(
                    text = "Terapkan Ekuitas & Risiko Majemuk",
                    color = gearFg,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        // Input Parameters Card
        AurumCard {
            Text(
                text = "Parameter Transaksi",
                style = MaterialTheme.typography.titleMedium,
                color = ParchmentText,
            )
            Spacer(modifier = Modifier.height(10.dp))

            val parsedEquity = equityText.toDoubleOrNull()
            val equityInvalid = equityText.isNotBlank() && (parsedEquity == null || !parsedEquity.isFinite() || parsedEquity < 10.0)
            OutlinedTextField(
                value = equityText,
                onValueChange = { raw ->
                    val filtered = raw.filter { it.isDigit() || it == '.' }
                    equityText = filtered
                    filtered.toDoubleOrNull()?.let { eq ->
                        if (eq.isFinite() && eq >= 10.0) onUpdateInput { it.copy(equityUsd = eq) }
                    }
                },
                label = { Text("Ekuitas Akun (USD)") },
                prefix = { Text("$ ") },
                isError = equityInvalid,
                supportingText = if (equityInvalid) {
                    { Text("Masukkan ekuitas valid minimal \$10.") }
                } else null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BullionGold,
                    unfocusedBorderColor = HairlineBorder,
                    focusedLabelColor = BullionGold,
                    unfocusedLabelColor = SecondaryText,
                    focusedContainerColor = SlateSurface,
                    unfocusedContainerColor = SlateSurface,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("risk_equity_input"),
            )

            Spacer(modifier = Modifier.height(14.dp))

            LabeledSlider(
                label = "Risiko per Transaksi (Anjuran 0,5%–1,0%)",
                valueText = "${String.format(Locale.US, "%.2f", input.riskPct)}%",
                value = input.riskPct.toFloat(),
                range = 0.25f..2.5f,
                accent = if (input.riskPct <= 1.0) SignalEmerald else SignalAmber,
                onValueChange = { v ->
                    val rounded = (v * 20).toInt() / 20.0
                    onUpdateInput { it.copy(riskPct = rounded) }
                },
                tag = "risk_pct_slider",
            )
            LabeledSlider(
                label = "Jarak Stop Loss ($/oz)",
                valueText = "\$${String.format(Locale.US, "%.1f", input.stopLossDollars)}",
                value = input.stopLossDollars.toFloat(),
                range = 1f..30f,
                accent = if (input.stopLossDollars < 3.0) SignalAmber else BullionGold,
                onValueChange = { v ->
                    val rounded = (v * 2).toInt() / 2.0
                    onUpdateInput { it.copy(stopLossDollars = rounded.coerceAtLeast(1.0)) }
                },
                tag = "risk_sl_slider",
            )
            LabeledSlider(
                label = "Target Asimetri (Risk : Reward)",
                valueText = "1 : ${String.format(Locale.US, "%.1f", input.rewardRatioR)}",
                value = input.rewardRatioR.toFloat(),
                range = 1.0f..5.0f,
                accent = SignalSapphire,
                onValueChange = { v ->
                    val rounded = (v * 10).toInt() / 10.0
                    onUpdateInput { it.copy(rewardRatioR = rounded) }
                },
                tag = "risk_rr_slider",
            )
            LabeledSlider(
                label = "Estimasi Spread + Komisi + Slippage ($/oz)",
                valueText = "\$${String.format(Locale.US, "%.2f", input.totalCostDollarsPerOz)}",
                value = input.totalCostDollarsPerOz.toFloat(),
                range = 0.1f..2.0f,
                accent = if (result.isCostWarning) SignalCrimson else SignalAmber,
                onValueChange = { v ->
                    val rounded = (v * 20).toInt() / 20.0
                    onUpdateInput { it.copy(totalCostDollarsPerOz = rounded) }
                },
                tag = "risk_cost_slider",
            )

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Catatan: Jika biaya eksekusi meningkat saat rilis berita besar, nilai R bersih turun dan win rate titik impas naik tajam.",
                style = MaterialTheme.typography.bodySmall,
                color = TertiaryText,
            )
        }
    }
}

@Composable
private fun StatColumn(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TertiaryText)
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Bold,
            ),
            color = color,
        )
    }
}

@Composable
private fun WarningStrip(
    text: String,
    isCritical: Boolean,
) {
    val fg = if (isCritical) SignalCrimson else SignalAmber
    val bg = if (isCritical) SignalCrimsonBg else SignalAmberBg
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = Icons.Rounded.Warning,
            contentDescription = "Peringatan",
            tint = fg,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = ParchmentText)
    }
}
