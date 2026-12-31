package com.example.ui.screens.control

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.EngineConfig
import com.example.core.EngineSnapshot
import com.example.core.SignalDirection
import com.example.core.ZfCoreEngine
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.components.regimeColor
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import java.util.Locale
import kotlin.math.abs

@Composable
fun ControlOperationsCard(
    snapshot: EngineSnapshot,
    config: EngineConfig,
    onToggleService: (Boolean) -> Unit,
    onUpdateConfig: ((EngineConfig) -> EngineConfig) -> Unit,
    onTestVoiceAlert: (SignalDirection) -> Unit
) {
    TerminalCard {
        SectionHeader(
            title = "Operasi 24/5 & Notifikasi",
            badge = if (config.serviceEnabled) "ON 24/5" else "UI ONLY",
            badgeColor = if (config.serviceEnabled) EmeraldBuy else AmberGate
        )
        Spacer(modifier = Modifier.height(8.dp))
        val regColor = regimeColor(snapshot.regime)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("control_regime_badge"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Rezim Pasar (Read-Only)",
                style = MaterialTheme.typography.labelSmall,
                color = InkTertiary
            )
            StatusPill(
                text = "${snapshot.regime.shortLabel} · ${snapshot.regimeStreak}/${ZfCoreEngine.HYSTERESIS_BARS_REQUIRED}",
                color = regColor,
                bgColor = regColor.copy(alpha = 0.14f),
                showDot = true
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        SettingToggleRow(
            title = "Monitor Latar Belakang 24/5",
            subtitle = "Foreground Service (specialUse) tanpa batas 6 jam dataSync; tidur otomatis saat tutup akhir pekan.",
            checked = config.serviceEnabled,
            testTag = "service_toggle_switch",
            onCheckedChange = onToggleService
        )
        Spacer(modifier = Modifier.height(6.dp))
        SettingToggleRow(
            title = "Notifikasi Sinyal Prioritas Tinggi",
            subtitle = "Getar & bunyi saat Core-4 H1, Meta-Edge, atau Mode Dingin aktif.",
            checked = config.notifyOnSignal,
            testTag = "notif_toggle_switch",
            onCheckedChange = { enabled -> onUpdateConfig { it.copy(notifyOnSignal = enabled) } }
        )
        Spacer(modifier = Modifier.height(6.dp))
        SettingToggleRow(
            title = "Notifikasi Khusus Konfluensi ${config.minConfluenceAlerts}/11 – 11/11",
            subtitle = "Aktif untuk sinyal mesin teruji (Core-Quad H1 & TOP-5 V2/V3). Arena 11 hanya masuk jika toggle riset diaktifkan.",
            checked = config.notifyOnConfluence,
            testTag = "confluence_notif_toggle_switch",
            onCheckedChange = { enabled -> onUpdateConfig { it.copy(notifyOnConfluence = enabled) } }
        )
        Spacer(modifier = Modifier.height(6.dp))
        SettingToggleRow(
            title = "Suara Sinyal Searah (BUY / SELL)",
            subtitle = "Pengumuman suara otomatis untuk mesin teruji (offline, tanpa API key).",
            checked = config.voiceAlertOnConfluence,
            testTag = "voice_alert_toggle_switch",
            onCheckedChange = { enabled -> onUpdateConfig { it.copy(voiceAlertOnConfluence = enabled) } }
        )
        Spacer(modifier = Modifier.height(6.dp))
        SettingToggleRow(
            title = "Izinkan Alert 11 Mesin Arena (Riset)",
            subtitle = "Default MATI — audit 5 tahun spot menunjukkan 0/11 mesin Arena lolos. Aktifkan hanya untuk uji riset.",
            checked = config.allowArenaLiveAlerts,
            testTag = "allow_arena_alerts_toggle_switch",
            onCheckedChange = { enabled -> onUpdateConfig { it.copy(allowArenaLiveAlerts = enabled) } }
        )
        Spacer(modifier = Modifier.height(6.dp))
        SettingToggleRow(
            title = "Senyapkan Alert Riset / Legacy M15",
            subtitle = "Mesin lama M15 V1 sudah dihapus. Pertahankan aktif untuk memastikan hanya mesin teruji & H1 Core yang bersuara.",
            checked = config.muteM15V1Alerts,
            testTag = "mute_m15_v1_toggle_switch",
            onCheckedChange = { enabled -> onUpdateConfig { it.copy(muteM15V1Alerts = enabled) } }
        )
        Spacer(modifier = Modifier.height(6.dp))
        SettingToggleRow(
            title = "Getar & Notifikasi Perubahan Rezim",
            subtitle = "Kirim peringatan saat rezim pasar berubah terkonfirmasi (histeresis) di luar jam tenang.",
            checked = config.notifyOnRegimeShift,
            testTag = "regime_notif_toggle_switch",
            onCheckedChange = { enabled -> onUpdateConfig { it.copy(notifyOnRegimeShift = enabled) } }
        )
        Spacer(modifier = Modifier.height(6.dp))
        SettingToggleRow(
            title = "Suara TTS Perubahan Rezim",
            subtitle = "Ucapkan transisi rezim (mis. RANGE → TREND) secara offline tanpa API key.",
            checked = config.voiceOnRegimeShift,
            testTag = "regime_voice_toggle_switch",
            onCheckedChange = { enabled -> onUpdateConfig { it.copy(voiceOnRegimeShift = enabled) } }
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Minimal Mesin Searah untuk Alert (aktif: ${config.minConfluenceAlerts}/11)",
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(listOf(2, 3, 4), listOf(5, 6, 7), listOf(8, 9, 10, 11)).forEach { rowValues ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    rowValues.forEach { minReq ->
                        val selected = config.minConfluenceAlerts.coerceIn(2, 11) == minReq
                        BrokerChip(
                            label = if (minReq == 3) "$minReq/11★" else "$minReq/11",
                            selected = selected,
                            modifier = Modifier.weight(1f).testTag("min_confluence_chip_$minReq")
                        ) {
                            onUpdateConfig { it.copy(minConfluenceAlerts = minReq) }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { onTestVoiceAlert(SignalDirection.BUY) },
                border = BorderStroke(1.dp, EmeraldBuy.copy(alpha = 0.65f)),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("test_voice_buy_button")
            ) {
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = EmeraldBuy, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Suara BUY", color = EmeraldBuy, maxLines = 1)
            }
            OutlinedButton(
                onClick = { onTestVoiceAlert(SignalDirection.SELL) },
                border = BorderStroke(1.dp, CrimsonSell.copy(alpha = 0.65f)),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("test_voice_sell_button")
            ) {
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = CrimsonSell, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Suara SELL", color = CrimsonSell, maxLines = 1)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        SettingToggleRow(
            title = "Jam Hening Otomatis Suara Alert",
            subtitle = String.format(
                Locale.US,
                "Matikan suara otomatis pukul %02d:00–%02d:00 WIB (notifikasi senyap tetap masuk).",
                config.quietStartHourWib, config.quietEndHourWib
            ),
            checked = config.quietHoursEnabled,
            testTag = "quiet_hours_toggle_switch",
            onCheckedChange = { enabled -> onUpdateConfig { it.copy(quietHoursEnabled = enabled) } }
        )
        if (config.quietHoursEnabled) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(Triple(23, 7, "23–07 ★"), Triple(22, 6, "22–06"), Triple(0, 6, "00–06")).forEach { (startH, endH, label) ->
                    val selected = config.quietStartHourWib == startH && config.quietEndHourWib == endH
                    BrokerChip(
                        label = label,
                        selected = selected,
                        modifier = Modifier.weight(1f).testTag("quiet_preset_${startH}_$endH")
                    ) {
                        onUpdateConfig { it.copy(quietStartHourWib = startH, quietEndHourWib = endH) }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = String.format(
                Locale.US,
                "Proteksi Anti-SL Sempit Live (aktif: %s)",
                if (config.minStopFloorPct <= 0.0) "OFF" else String.format(Locale.US, "≥%.2f%%", config.minStopFloorPct)
            ),
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(0.0 to "OFF", 0.18 to "0.18%★", 0.27 to "0.27%", 0.35 to "0.35%", 0.45 to "0.45%").forEach { (pct, label) ->
                val selected = abs(config.minStopFloorPct - pct) < 0.01
                BrokerChip(
                    label = label,
                    selected = selected,
                    modifier = Modifier.weight(1f).testTag("min_sl_floor_chip_${(pct * 100).toInt()}")
                ) {
                    onUpdateConfig { it.copy(minStopFloorPct = pct) }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        SettingToggleRow(
            title = "Guard Whipsaw NY (08:15–08:50 & 09:20–09:45 ET)",
            subtitle = "Tahan alert hanya saat puncak rilis makro AS 08:30 & pembukaan COMEX 09:30 (DST-aware).",
            checked = config.blockNyOpenWhipsaw,
            testTag = "ny_whipsaw_guard_switch",
            onCheckedChange = { enabled -> onUpdateConfig { it.copy(blockNyOpenWhipsaw = enabled) } }
        )
        Spacer(modifier = Modifier.height(6.dp))
        SettingToggleRow(
            title = "Filter Sesi Utama (London, Overlap, NY)",
            subtitle = "Tahan alert di luar London Killzone, LDN–NY Overlap & NY Akhir. Default OFF.",
            checked = config.onlyPrimeSessionsAlert,
            testTag = "prime_session_filter_switch",
            onCheckedChange = { enabled -> onUpdateConfig { it.copy(onlyPrimeSessionsAlert = enabled) } }
        )

        Spacer(modifier = Modifier.height(10.dp))
        Text("Interval Polling Quote (Detik)", style = MaterialTheme.typography.labelSmall, color = InkTertiary)
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(2 to "2 dtk", 3 to "3 dtk ★", 5 to "5 dtk").forEach { (sec, label) ->
                val selected = config.pollingIntervalSec == sec
                Box(
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable { onUpdateConfig { it.copy(pollingIntervalSec = sec) } },
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = if (selected) GoldContainer else ElevatedGraphite,
                        border = BorderStroke(1.dp, if (selected) BullionGold else HairlineBorder)
                    ) {
                        Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(label, style = MaterialTheme.typography.labelSmall, color = if (selected) BullionGold else InkSecondary, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text("Preset Biaya Broker", style = MaterialTheme.typography.labelSmall, color = InkTertiary)
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            BrokerChip("ECN RAW ($7)", config.brokerPreset == "ECN_RAW", Modifier.weight(1f)) {
                onUpdateConfig { it.copy(brokerPreset = "ECN_RAW", commissionRtPerLot = 7.0, slippageBufferUsd = 0.20) }
            }
            BrokerChip("STANDARD ($0)", config.brokerPreset == "STANDARD", Modifier.weight(1f)) {
                onUpdateConfig { it.copy(brokerPreset = "STANDARD", commissionRtPerLot = 0.0, slippageBufferUsd = 0.35) }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        SettingToggleRow(
            title = "Akun Swap-Free (Syariah / $0 Menginap)",
            subtitle = if (config.isSwapFree) {
                "Aktif: backtest memakai swap $0.00/oz/hari (tetap potong spread, komisi & slippage)."
            } else {
                String.format(Locale.US, "Nonaktif: backtest memotong swap menginap $%.2f/oz/hari.", config.dailySwapUsdPerOz)
            },
            checked = config.isSwapFree,
            testTag = "swap_free_toggle_switch",
            onCheckedChange = { free -> onUpdateConfig { it.copy(isSwapFree = free) } }
        )
        if (!config.isSwapFree) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = String.format(Locale.US, "Swap Menginap Harian ($/oz/hari · aktif: $%.2f)", config.dailySwapUsdPerOz),
                style = MaterialTheme.typography.labelSmall,
                color = InkTertiary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(0.0 to "$0.00", 0.05 to "$0.05", 0.08 to "$0.08★", 0.12 to "$0.12", 0.20 to "$0.20").forEach { (rate, label) ->
                    val selected = abs(config.dailySwapUsdPerOz - rate) < 0.005
                    BrokerChip(
                        label = label,
                        selected = selected,
                        modifier = Modifier.weight(1f).testTag("swap_rate_chip_${(rate * 100).toInt()}")
                    ) {
                        onUpdateConfig { it.copy(dailySwapUsdPerOz = rate) }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = String.format(Locale.US, "Koreksi Spread Ekstra Broker (aktif: +$%.2f)", config.brokerSpreadOffsetUsd),
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(0.0 to "+$0.00", 0.20 to "+$0.20", 0.40 to "+$0.40", 0.60 to "+$0.60").forEach { (offset, label) ->
                val selected = abs(config.brokerSpreadOffsetUsd - offset) < 0.01
                BrokerChip(label, selected, Modifier.weight(1f)) {
                    onUpdateConfig { it.copy(brokerSpreadOffsetUsd = offset) }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        val liveMid = snapshot.quote?.mid
        val calibratedPreview = liveMid?.let { String.format(Locale.US, " → MT5 $%.2f", it + config.brokerPriceOffsetUsd) } ?: ""
        Text(
            text = String.format(Locale.US, "Kalibrasi Offset Harga Broker (%+.2f USD%s)", config.brokerPriceOffsetUsd, calibratedPreview),
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(-0.50 to "-.50", -0.10 to "-.10", 0.0 to "0.00", 0.10 to "+.10", 0.50 to "+.50").forEach { (delta, label) ->
                val isReset = delta == 0.0
                val selected = isReset && abs(config.brokerPriceOffsetUsd) < 0.01
                BrokerChip(
                    label = label,
                    selected = selected,
                    modifier = Modifier.weight(1f).testTag(if (isReset) "broker_price_offset_reset" else "broker_price_offset_step_$label")
                ) {
                    onUpdateConfig { cfg ->
                        val next = if (isReset) 0.0 else (cfg.brokerPriceOffsetUsd + delta).coerceIn(-5.0, 5.0)
                        cfg.copy(brokerPriceOffsetUsd = kotlin.math.round(next * 100.0) / 100.0)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        BatteryOptimizationRow()
    }
}
