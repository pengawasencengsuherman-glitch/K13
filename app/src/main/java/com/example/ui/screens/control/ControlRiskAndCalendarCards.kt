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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.EngineConfig
import com.example.core.EngineSnapshot
import com.example.core.MarketSessionClock
import com.example.core.ZfCoreEngine
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.IceCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.VoidObsidian

@Composable
fun ControlCooldownCard(
    inCooldown: Boolean,
    cooldownRemainMs: Long,
    stableBarsSinceCooldown: Int,
    consecutiveLosses: Int,
    onTriggerCooldown: (Int) -> Unit,
    onUnlockCooldown: () -> Unit
) {
    TerminalCard(borderColor = if (inCooldown) CrimsonSell else HairlineBorder) {
        SectionHeader(
            title = "Mode Dingin (Bab 7.2)",
            badge = if (inCooldown) MarketSessionClock.formatCountdown(cooldownRemainMs) else "SIAP",
            badgeColor = if (inCooldown) CrimsonSell else EmeraldBuy
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (inCooldown) {
                "Entry baru terkunci. Syarat buka: timer selesai & 3 bar M15 stabil ($stableBarsSinceCooldown/3)."
            } else {
                "Aktif otomatis saat S_raw ≥ P95 atau 3 kekalahan beruntun (Saat ini: $consecutiveLosses/3)."
            },
            style = MaterialTheme.typography.bodySmall,
            color = InkSecondary
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            if (inCooldown) {
                Button(
                    onClick = onUnlockCooldown,
                    colors = ButtonDefaults.buttonColors(containerColor = AmberGate, contentColor = VoidObsidian),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("unlock_cooldown_button")
                ) {
                    Text("Buka Kunci Manual (Override)", fontWeight = FontWeight.Bold)
                }
            } else {
                OutlinedButton(
                    onClick = { onTriggerCooldown(30) },
                    border = BorderStroke(1.dp, IceCyan.copy(alpha = 0.6f)),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cooldown_30_button")
                ) {
                    Icon(Icons.Rounded.AcUnit, contentDescription = null, tint = IceCyan, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Bekukan 30 mnt", color = IceCyan)
                }
                OutlinedButton(
                    onClick = { onTriggerCooldown(60) },
                    border = BorderStroke(1.dp, CrimsonSell.copy(alpha = 0.6f)),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cooldown_60_button")
                ) {
                    Text("Bekukan 60 mnt", color = CrimsonSell)
                }
            }
        }
    }
}

@Composable
fun ControlDrawdownCard(
    dailyDdPct: Double,
    weeklyDdPct: Double,
    monthlyDdPct: Double,
    manualHaltLocked: Boolean,
    onResetDrawdown: (String) -> Unit,
    onToggleManualHalt: (Boolean) -> Unit
) {
    TerminalCard {
        SectionHeader(title = "Kunci Drawdown Berlapis (Bab 7.1)")
        Spacer(modifier = Modifier.height(10.dp))
        DrawdownRow("Harian", dailyDdPct, ZfCoreEngine.DAILY_DD_LOCK_PCT) { onResetDrawdown("DAILY") }
        Spacer(modifier = Modifier.height(8.dp))
        DrawdownRow("Mingguan", weeklyDdPct, ZfCoreEngine.WEEKLY_DD_LOCK_PCT) { onResetDrawdown("WEEKLY") }
        Spacer(modifier = Modifier.height(8.dp))
        DrawdownRow("Bulanan", monthlyDdPct, ZfCoreEngine.MONTHLY_DD_LOCK_PCT) { onResetDrawdown("MONTHLY") }
        Spacer(modifier = Modifier.height(10.dp))
        if (manualHaltLocked) {
            Button(
                onClick = { onToggleManualHalt(false) },
                colors = ButtonDefaults.buttonColors(containerColor = AmberGate, contentColor = VoidObsidian),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("emergency_halt_unlock_button")
            ) {
                Text("Buka Halt Darurat (Tersimpan Lintas Restart)", fontWeight = FontWeight.Bold)
            }
        } else {
            OutlinedButton(
                onClick = { onToggleManualHalt(true) },
                border = BorderStroke(1.dp, CrimsonSell),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("emergency_halt_button")
            ) {
                Text("BERHENTI DARURAT (HALT PERMANEN)", color = CrimsonSell, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun ControlEconomicCalendarCard(snapshot: EngineSnapshot) {
    TerminalCard {
        SectionHeader(
            title = "Kalender Berita USD (Pekan Ini)",
            badge = "${snapshot.economicEvents.size} EVENT",
            badgeColor = BullionGold
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (snapshot.economicEvents.isEmpty()) {
            Text(
                text = "Belum ada data kalender dari FairEconomy (status TIDAK DIKETAHUI). Entry baru DIBLOKIR sampai kalender tervalidasi (diperbarui tiap 15 menit).",
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                snapshot.economicEvents.take(8).forEach { ev ->
                    val isHigh = ev.isHighImpactUsd
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isHigh) CrimsonDim.copy(alpha = 0.45f) else ElevatedGraphite)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Event, contentDescription = null, tint = if (isHigh) CrimsonSell else IceCyan, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ev.title, style = MaterialTheme.typography.bodySmall, color = InkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                text = "${MarketSessionClock.formatWibShortDateTime(ev.timestampMs)} · Est ${ev.forecast} · Prev ${ev.previous}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                color = InkTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        StatusPill(
                            text = ev.impact.uppercase(),
                            color = if (isHigh) CrimsonSell else AmberGate,
                            bgColor = if (isHigh) CrimsonDim else AmberDim
                        )
                    }
                }
            }
        }
    }
}
