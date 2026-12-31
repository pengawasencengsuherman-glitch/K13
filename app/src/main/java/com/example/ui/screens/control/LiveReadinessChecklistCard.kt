package com.example.ui.screens.control

import android.content.Context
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import com.example.ui.components.SectionHeader
import com.example.ui.components.TerminalCard
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont

private const val READINESS_PREFS = "goldnote_live_readiness_prefs"

internal data class ReadinessGateItem(
    val key: String,
    val title: String,
    val subtitle: String
)

private val READINESS_GATES = listOf(
    ReadinessGateItem(
        key = "oos_2023_2025",
        title = "Data OOS 2023–2025 terverifikasi",
        subtitle = "CSV OHLC spot broker asli: ≥200 transaksi, expectancy bersih +, PF 2× > 1.2."
    ),
    ReadinessGateItem(
        key = "forward_demo_8w",
        title = "Forward test akun demo 8 pekan",
        subtitle = "Catat hasil real-time tanpa skip sinyal maupun perubahan parameter di tengah jalan."
    ),
    ReadinessGateItem(
        key = "signed_release_apk",
        title = "APK release bertanda tangan teruji",
        subtitle = "Install in-place memakai keystore tetap; jurnal Room tetap utuh."
    ),
    ReadinessGateItem(
        key = "notif_and_doze",
        title = "Izin notifikasi & Doze HP asli lolos",
        subtitle = "Cek keterlambatan alert (<60 detik) pada penghemat baterai perangkat nyata."
    ),
    ReadinessGateItem(
        key = "reboot_and_offline",
        title = "Uji reboot HP & jaringan terputus",
        subtitle = "Pastikan data basi/offline otomatis memblokir entry dengan alasan jelas."
    ),
    ReadinessGateItem(
        key = "halt_and_dd_persist",
        title = "HALT darurat & batas rugi persisten",
        subtitle = "Tutup paksa lalu buka ulang aplikasi; status HALT & rugi harian wajib bertahan."
    ),
    ReadinessGateItem(
        key = "mt_quote_parity",
        title = "Paritas harga & tutup candle vs MT4/MT5",
        subtitle = "Bandingkan quote & waktu close M15 terhadap broker minimal 1 pekan aktif."
    ),
    ReadinessGateItem(
        key = "cloud_or_backup_ready",
        title = "Strategi backup jurnal terkonfirmasi",
        subtitle = "Ekspor rutin JSON/CSV lokal dan uji restore agar jurnal Room aman saat ganti perangkat."
    )
)

@Composable
internal fun LiveReadinessChecklistCard(context: Context) {
    val prefs = remember(context) {
        context.getSharedPreferences(READINESS_PREFS, Context.MODE_PRIVATE)
    }
    var checkedKeys by remember(prefs) {
        mutableStateOf(
            READINESS_GATES.filter { prefs.getBoolean(it.key, false) }.map { it.key }.toSet()
        )
    }

    val doneCount = checkedKeys.size
    val totalCount = READINESS_GATES.size
    val progress = doneCount.toFloat() / totalCount.toFloat()
    val statusBadge = when {
        doneCount == totalCount -> "SIAP REVIEW LIVE"
        doneCount >= 5 -> "PROGRES DEMO"
        else -> "BELUM LAYAK LIVE"
    }
    val statusColor = when {
        doneCount == totalCount -> EmeraldBuy
        doneCount >= 5 -> AmberGate
        else -> CrimsonSell
    }

    TerminalCard(
        borderColor = statusColor.copy(alpha = 0.45f),
        modifier = Modifier.testTag("live_readiness_checklist_card")
    ) {
        SectionHeader(
            title = "Checklist Kesiapan Live (v${com.example.BuildConfig.VERSION_NAME})",
            badge = statusBadge,
            badgeColor = statusColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Progres verifikasi: $doneCount/$totalCount syarat wajib",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = InkSecondary
            )
            if (doneCount > 0) {
                TextButton(
                    onClick = {
                        prefs.edit().clear().apply()
                        checkedKeys = emptySet()
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("reset_readiness_checklist_btn")
                ) {
                    Text("Reset", style = MaterialTheme.typography.labelSmall, color = CrimsonSell)
                }
            }
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(6.dp)),
            color = statusColor,
            trackColor = ElevatedGraphite
        )
        Spacer(modifier = Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            READINESS_GATES.forEach { gate ->
                val isChecked = gate.key in checkedKeys
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isChecked) EmeraldDim.copy(alpha = 0.4f) else ElevatedGraphite)
                        .clickable {
                            val next = !isChecked
                            prefs.edit().putBoolean(gate.key, next).apply()
                            checkedKeys = if (next) checkedKeys + gate.key else checkedKeys - gate.key
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("readiness_item_${gate.key}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isChecked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                        contentDescription = if (isChecked) "Selesai" else "Belum selesai",
                        tint = if (isChecked) EmeraldBuy else BullionGold,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = gate.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isChecked) EmeraldBuy else InkPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = gate.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkTertiary
                        )
                    }
                }
            }
        }
    }
}
