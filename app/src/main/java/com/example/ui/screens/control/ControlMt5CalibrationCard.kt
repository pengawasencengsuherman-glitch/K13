package com.example.ui.screens.control

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.EngineConfig
import com.example.core.LiveQuote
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
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.VoidObsidian
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

internal data class Mt5CalibrationOutcome(
    val priceOffsetUsd: Double,
    val spreadOffsetUsd: Double,
    val priceClamped: Boolean,
    val spreadClamped: Boolean,
    val mt5Mid: Double,
    val mt5Spread: Double
)

internal fun calibrateMt5Offsets(
    mt5Bid: Double,
    mt5Ask: Double,
    spotMid: Double,
    rawSpread: Double
): Mt5CalibrationOutcome? {
    if (!mt5Bid.isFinite() || !mt5Ask.isFinite() || !spotMid.isFinite() || !rawSpread.isFinite()) return null
    if (mt5Bid <= 0.0 || mt5Ask < mt5Bid || spotMid <= 0.0) return null
    val mt5Mid = (mt5Bid + mt5Ask) / 2.0
    val mt5Spread = (mt5Ask - mt5Bid).coerceAtLeast(0.0)
    val rawPriceDiff = mt5Mid - spotMid
    val rawSpreadDiff = (mt5Spread - rawSpread.coerceAtLeast(0.0)).coerceAtLeast(0.0)
    val clampedPrice = round(rawPriceDiff.coerceIn(-5.0, 5.0) * 100.0) / 100.0
    val clampedSpread = round(rawSpreadDiff.coerceIn(0.0, 2.0) * 100.0) / 100.0
    return Mt5CalibrationOutcome(
        priceOffsetUsd = clampedPrice,
        spreadOffsetUsd = clampedSpread,
        priceClamped = abs(rawPriceDiff) > 5.0,
        spreadClamped = rawSpreadDiff > 2.0,
        mt5Mid = mt5Mid,
        mt5Spread = mt5Spread
    )
}

@Composable
fun ControlMt5CalibrationCard(
    quote: LiveQuote?,
    config: EngineConfig,
    onApplyCalibration: (priceOffsetUsd: Double, spreadOffsetUsd: Double) -> Unit
) {
    var bidInput by rememberSaveable { mutableStateOf("") }
    var askInput by rememberSaveable { mutableStateOf("") }
    var feedback by rememberSaveable { mutableStateOf<String?>(null) }
    var feedbackKind by rememberSaveable { mutableStateOf("INFO") } // OK, WARN, ERR

    TerminalCard(
        borderColor = BullionGold.copy(alpha = 0.28f)
    ) {
        SectionHeader(
            title = "Kalibrasi 1-Tap MT5",
            badge = String.format(Locale.US, "%+.2f / +%.2f", config.brokerPriceOffsetUsd, config.brokerSpreadOffsetUsd),
            badgeColor = BullionGold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (quote != null) {
                String.format(
                    Locale.US,
                    "Spot live (%s): Mid $%.2f · Spread $%.2f. Masukkan Bid & Ask XAUUSD di MT5 Anda untuk menyamakan harga otomatis.",
                    quote.source.shortLabel,
                    quote.mid,
                    quote.spreadPrice
                )
            } else {
                "Menunggu kuotasi spot live. Masukkan Bid & Ask MT5 setelah harga terhubung."
            },
            style = MaterialTheme.typography.bodySmall,
            color = InkSecondary
        )
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = bidInput,
                onValueChange = { bidInput = it.replace(',', '.') },
                label = { Text("Bid MT5") },
                placeholder = {
                    Text(
                        quote?.let { String.format(Locale.US, "%.2f", it.bid + config.brokerPriceOffsetUsd) } ?: "3325.10",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFont)
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFont, color = InkPrimary),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BullionGold,
                    unfocusedBorderColor = HairlineBorder,
                    focusedLabelColor = BullionGold,
                    unfocusedLabelColor = InkTertiary,
                    focusedContainerColor = ElevatedGraphite,
                    unfocusedContainerColor = ElevatedGraphite
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("mt5_bid_input")
            )
            OutlinedTextField(
                value = askInput,
                onValueChange = { askInput = it.replace(',', '.') },
                label = { Text("Ask MT5") },
                placeholder = {
                    Text(
                        quote?.let { String.format(Locale.US, "%.2f", it.ask + config.brokerPriceOffsetUsd) } ?: "3325.40",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFont)
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFont, color = InkPrimary),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BullionGold,
                    unfocusedBorderColor = HairlineBorder,
                    focusedLabelColor = BullionGold,
                    unfocusedLabelColor = InkTertiary,
                    focusedContainerColor = ElevatedGraphite,
                    unfocusedContainerColor = ElevatedGraphite
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("mt5_ask_input")
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    val live = quote
                    if (live == null) {
                        feedback = "Kuotasi spot belum tersedia. Tunggu koneksi live terlebih dahulu."
                        feedbackKind = "ERR"
                        return@Button
                    }
                    val parsedBid = bidInput.trim().toDoubleOrNull()
                    val parsedAsk = askInput.trim().toDoubleOrNull()
                    if (parsedBid == null || parsedAsk == null) {
                        feedback = "Isi angka Bid dan Ask MT5 yang valid (mis. 3325.10 dan 3325.40)."
                        feedbackKind = "ERR"
                        return@Button
                    }
                    if (parsedAsk < parsedBid) {
                        feedback = "Harga Ask MT5 tidak boleh lebih kecil dari Bid MT5."
                        feedbackKind = "ERR"
                        return@Button
                    }
                    val out = calibrateMt5Offsets(parsedBid, parsedAsk, live.mid, live.spreadPrice)
                    if (out == null) {
                        feedback = "Nilai harga tidak valid untuk dikalibrasi."
                        feedbackKind = "ERR"
                        return@Button
                    }
                    onApplyCalibration(out.priceOffsetUsd, out.spreadOffsetUsd)
                    feedback = buildString {
                        append(
                            String.format(
                                Locale.US,
                                "Tersimpan: Offset harga %+.2f USD · Spread ekstra +$%.2f (MT5 Mid %.2f, Spread %.2f).",
                                out.priceOffsetUsd,
                                out.spreadOffsetUsd,
                                out.mt5Mid,
                                out.mt5Spread
                            )
                        )
                        if (out.priceClamped || out.spreadClamped) {
                            append(" Selisih melebihi batas aman (±$5 harga / $2 spread), otomatis dipotong agar aman — pastikan simbol MT5 adalah XAUUSD spot.")
                        }
                    }
                    feedbackKind = if (out.priceClamped || out.spreadClamped) "WARN" else "OK"
                },
                colors = ButtonDefaults.buttonColors(containerColor = BullionGold, contentColor = VoidObsidian),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("mt5_calibrate_button")
            ) {
                Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Kalibrasi Otomatis", fontWeight = FontWeight.Bold, maxLines = 1)
            }
            OutlinedButton(
                onClick = {
                    bidInput = ""
                    askInput = ""
                    onApplyCalibration(0.0, 0.0)
                    feedback = "Offset harga dan spread ekstra dikembalikan ke 0.00 (Spot murni)."
                    feedbackKind = "OK"
                },
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("mt5_reset_button")
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = "Reset kalibrasi MT5", tint = InkSecondary, modifier = Modifier.size(18.dp))
            }
        }

        if (feedback != null) {
            Spacer(modifier = Modifier.height(8.dp))
            val bg = when (feedbackKind) {
                "OK" -> EmeraldDim
                "WARN" -> AmberDim
                else -> CrimsonDim
            }
            val fg = when (feedbackKind) {
                "OK" -> EmeraldBuy
                "WARN" -> AmberGate
                else -> CrimsonSell
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(bg)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("mt5_calibration_feedback"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
                Text(
                    text = feedback.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = fg
                )
            }
        }
    }
}
