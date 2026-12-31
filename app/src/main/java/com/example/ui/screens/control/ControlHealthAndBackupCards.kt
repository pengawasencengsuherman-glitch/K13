package com.example.ui.screens.control

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.core.AppHealthMonitor
import com.example.core.AuditLogItem
import com.example.core.CsvSanitizer
import com.example.core.EngineConfig
import com.example.core.EngineSnapshot
import com.example.core.MarketSessionClock
import com.example.core.RuntimeStabilityGuard
import com.example.core.TradingSignal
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
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.IceCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import java.io.ByteArrayOutputStream
import java.util.Locale

@Composable
fun AppHealthCard(
    snapshot: EngineSnapshot,
    config: EngineConfig,
    nowTickMs: Long,
    warmupM15Count: Int,
    warmupH1Count: Int,
    enginePerfTelemetry: Triple<Long, Long, Long>,
    context: Context
) {
    var healthTick by remember { mutableStateOf(0) }
    val health = remember(nowTickMs / 5_000L, healthTick) { AppHealthMonitor.snapshot() }
    val hasCrash = health.lastCrashTimestampMs > 0L && health.lastCrashSummary.isNotBlank()
    val hasAnr = health.lastAnrTimestampMs > 0L && health.lastAnrSummary.isNotBlank()
    val hbAgoSec = if (health.lastHeartbeatMs > 0L) ((nowTickMs - health.lastHeartbeatMs).coerceAtLeast(0L) / 1000L) else -1L
    val hbOk = hbAgoSec in 0L..1200L || !config.serviceEnabled

    TerminalCard(
        borderColor = when {
            hasCrash -> CrimsonSell.copy(alpha = 0.65f)
            hasAnr || !hbOk -> AmberGate.copy(alpha = 0.55f)
            else -> EmeraldBuy.copy(alpha = 0.4f)
        }
    ) {
        SectionHeader(
            title = "Kesehatan & Ketahanan APK (24/5)",
            badge = when {
                hasCrash -> "CRASH LOG"
                hasAnr -> "ANR LOG"
                config.serviceEnabled && hbOk -> "SEHAT"
                !config.serviceEnabled -> "STANDBY"
                else -> "CEK"
            },
            badgeColor = when {
                hasCrash -> CrimsonSell
                hasAnr -> AmberGate
                config.serviceEnabled && hbOk -> EmeraldBuy
                else -> AmberGate
            }
        )
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            HealthMetricRow(
                label = "Heartbeat Watchdog (15 mnt)",
                value = if (health.lastHeartbeatMs > 0L) {
                    "${MarketSessionClock.formatWibTime(health.lastHeartbeatMs)} (${hbAgoSec} dtk lalu)"
                } else "Menunggu sinkronisasi"
            )
            HealthMetricRow(label = "Auto-Restart OS / OEM", value = "${health.autoRestartCount}× pulih otomatis")
            HealthMetricRow(label = "Cache Warmup M15 / H1", value = "$warmupM15Count M15 · $warmupH1Count H1 bar")
            val (lastMs, hits, misses) = enginePerfTelemetry
            val totalCalls = hits + misses
            val hitRate = if (totalCalls > 0) (hits * 100L) / totalCalls else 0L
            HealthMetricRow(label = "Motor Komputasi & Cache", value = "${lastMs} ms/siklus · hit ${hitRate}% ($hits/$totalCalls)")
            HealthMetricRow(label = "Higiene DB & File Export", value = "≤2.000 closed (OPEN aman) · ${health.prunedExportsCount} tmp dibersihkan")
            HealthMetricRow(label = "Versi Build APK", value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            HealthMetricRow(
                label = "Feed Quote & Usia Cache",
                value = snapshot.quote?.let { q ->
                    val ageSec = snapshot.staleTickSec.toInt()
                    val stateTag = if (snapshot.staleTickSec > snapshot.maxAllowedStaleTickSec) "BASI" else "LIVE"
                    "${q.source.shortLabel} ($stateTag) · ${q.latencyMs}ms · ${ageSec}d lalu"
                } ?: "Offline (belum ada tick)"
            )
            HealthMetricRow(
                label = "Vault Crash Lokal",
                value = if (hasCrash) MarketSessionClock.formatWibShortDateTime(health.lastCrashTimestampMs) else "Bersih (0 crash tercatat)"
            )
            HealthMetricRow(
                label = "Vault ANR / Freeze Log",
                value = if (hasAnr) MarketSessionClock.formatWibShortDateTime(health.lastAnrTimestampMs) else "Bersih (0 ANR tercatat)"
            )
            val stability by RuntimeStabilityGuard.stabilityFlow.collectAsStateWithLifecycle()
            HealthMetricRow(
                label = "RAM Heap & Status Anti-Lag",
                value = "${stability.usedHeapMb}/${stability.maxHeapMb} MB (${stability.heapUsagePct}%) · ${stability.statusLabel}"
            )
            HealthMetricRow(
                label = "Watchdog UI Stall (Anti-Freeze)",
                value = "${stability.uiStallCount} stall · maks ${stability.maxStallMs}ms · ${stability.memoryTrimCount}× trim"
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        var optFeedback by remember { mutableStateOf<String?>(null) }
        OutlinedButton(
            onClick = {
                val appCtx = context.applicationContext as? Application
                val pruned = if (appCtx != null) RuntimeStabilityGuard.runManualOptimization(appCtx) else 0
                healthTick++
                optFeedback = "$pruned file export sementara (>1 jam) dibersihkan."
            },
            border = BorderStroke(1.dp, BullionGold.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("optimize_ram_button")
        ) {
            Text("Bersihkan File Export Sementara", color = BullionGold, fontWeight = FontWeight.SemiBold)
        }
        optFeedback?.let { msg ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = msg, style = MaterialTheme.typography.labelSmall, color = EmeraldBuy)
        }
        if (snapshot.lastError != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AmberDim.copy(alpha = 0.5f))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "Status Feed: ${snapshot.lastError}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = AmberGate,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (hasCrash) {
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(CrimsonDim.copy(alpha = 0.45f))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = health.lastCrashSummary,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = CrimsonSell,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    AppHealthMonitor.clearCrashLog()
                    healthTick++
                },
                border = BorderStroke(1.dp, CrimsonSell.copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("clear_crash_log_button")
            ) {
                Text("Bersihkan Log Crash", color = CrimsonSell, fontWeight = FontWeight.SemiBold)
            }
        }
        if (hasAnr) {
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AmberDim.copy(alpha = 0.45f))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = health.lastAnrSummary,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = AmberGate,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    AppHealthMonitor.clearAnrLog()
                    healthTick++
                },
                border = BorderStroke(1.dp, AmberGate.copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("clear_anr_log_button")
            ) {
                Text("Bersihkan Log ANR", color = AmberGate, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun BackupRestoreResetCard(
    confirmResetAdaptive: Boolean,
    backupFeedback: Pair<String, Boolean>?,
    onExportJsonClick: () -> Unit,
    onImportJsonClick: () -> Unit,
    onExportCsvClick: () -> Unit,
    onResetAdaptiveClick: () -> Unit
) {
    TerminalCard(borderColor = IceCyan.copy(alpha = 0.3f)) {
        SectionHeader(title = "Backup, Pulihkan & Reset Mesin", badge = "AMAN", badgeColor = IceCyan)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Backup JSON menyimpan riwayat sinyal, bobot adaptif 11 mesin live, statistik shadow, dan pengaturan risiko tanpa izin penyimpanan.",
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = onExportJsonClick,
                border = BorderStroke(1.dp, BullionGold.copy(alpha = 0.65f)),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("export_backup_json_button")
            ) {
                Icon(Icons.Rounded.Backup, contentDescription = null, tint = BullionGold, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Backup JSON", color = BullionGold, maxLines = 1)
            }
            OutlinedButton(
                onClick = onImportJsonClick,
                border = BorderStroke(1.dp, EmeraldBuy.copy(alpha = 0.65f)),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("import_backup_json_button")
            ) {
                Icon(Icons.Rounded.Restore, contentDescription = null, tint = EmeraldBuy, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Impor JSON", color = EmeraldBuy, maxLines = 1)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = onExportCsvClick,
            border = BorderStroke(1.dp, IceCyan.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("export_csv_button")
        ) {
            Icon(Icons.Rounded.Share, contentDescription = null, tint = IceCyan, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("1-Tap Ekspor CSV (Sinyal & Audit Log)", color = IceCyan, fontWeight = FontWeight.SemiBold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = onResetAdaptiveClick,
            border = BorderStroke(1.dp, if (confirmResetAdaptive) CrimsonSell else AmberGate.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reset_adaptive_shadow_button")
        ) {
            Icon(
                Icons.Rounded.RestartAlt,
                contentDescription = null,
                tint = if (confirmResetAdaptive) CrimsonSell else AmberGate,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (confirmResetAdaptive) "Ketuk Sekali Lagi untuk Konfirmasi Reset" else "Reset Bobot Adaptif & Shadow Live",
                color = if (confirmResetAdaptive) CrimsonSell else AmberGate,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (confirmResetAdaptive) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Riwayat sinyal di Room Vault tetap aman dan tidak dihapus.",
                style = MaterialTheme.typography.labelSmall,
                color = InkTertiary
            )
        }
        backupFeedback?.let { (msg, isOk) ->
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isOk) EmeraldDim.copy(alpha = 0.45f) else CrimsonDim.copy(alpha = 0.45f))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Text(text = msg, style = MaterialTheme.typography.labelSmall, color = if (isOk) EmeraldBuy else CrimsonSell)
            }
        }
    }
}

@Composable
fun AuditLogRow(log: AuditLogItem) {
    val col = when (log.level) {
        "CONFLUENCE" -> BullionGold
        "SIGNAL" -> EmeraldBuy
        "COOLDOWN", "ERROR" -> CrimsonSell
        "GATE" -> AmberGate
        else -> IceCyan
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedGraphite)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        StatusPill(log.level, col, col.copy(alpha = 0.14f))
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    log.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    MarketSessionClock.formatWibTime(log.timestampMs),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = InkTertiary
                )
            }
            Text(log.detail, style = MaterialTheme.typography.labelSmall, color = InkSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (log.checksum.isNotBlank()) {
                Text("hash:${log.checksum}", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont), color = InkTertiary)
            }
        }
    }
}

fun buildControlCsvExport(signals: List<TradingSignal>, auditLogs: List<AuditLogItem>): String {
    val sb = StringBuilder()
    sb.appendLine("SECTION,TIMESTAMP_WIB,KEY_OR_LEVEL,PLAYBOOK_OR_TITLE,DIRECTION,ENTRY,SL,TP1,TP2,NET_RR,STATUS,REALIZED_R_OR_DETAIL")
    val recap = com.example.core.SignalRecapCalculator.compute(
        signals = signals,
        period = com.example.core.RecapPeriod.ALL,
        nowMs = System.currentTimeMillis()
    )
    sb.appendLine(
        listOf(
            "SUMMARY",
            CsvSanitizer.escape(MarketSessionClock.formatWibShortDateTime(System.currentTimeMillis())),
            "ALL_TIME",
            "N=${recap.closedCount}",
            "WR=${String.format(Locale.US, "%.1f%%", recap.winRatePct)}",
            "PF=${String.format(Locale.US, "%.2f", recap.profitFactor)}",
            "DD=${String.format(Locale.US, "%.2fR", recap.maxDrawdownR)}",
            "EXP=${String.format(Locale.US, "%+.2fR", recap.expectancyR)}",
            "W=${recap.wins}",
            "L=${recap.losses}",
            "BE=${recap.breakevens}",
            CsvSanitizer.escape(String.format(Locale.US, "NET=%+.2fR", recap.totalNetR))
        ).joinToString(",")
    )
    recap.sessionRows.forEach { sRow ->
        sb.appendLine(
            listOf(
                "SESSION",
                "",
                CsvSanitizer.escape(sRow.shortLabel),
                "N=${sRow.totalClosed}",
                "WR=${String.format(Locale.US, "%.1f%%", sRow.winRatePct)}",
                "", "", "",
                "W=${sRow.wins}",
                "L=${sRow.losses}",
                "",
                String.format(Locale.US, "%+.2f", sRow.netR)
            ).joinToString(",")
        )
    }
    signals.forEach { s ->
        sb.appendLine(
            listOf(
                "SIGNAL",
                CsvSanitizer.escape(MarketSessionClock.formatWibShortDateTime(s.timestampMs)),
                CsvSanitizer.escape(s.idempotencyKey),
                CsvSanitizer.escape(s.playbook.code),
                s.direction.label,
                String.format(Locale.US, "%.2f", s.entryPrice),
                String.format(Locale.US, "%.2f", s.stopLoss),
                String.format(Locale.US, "%.2f", s.tp1Price),
                String.format(Locale.US, "%.2f", s.tp2Price),
                String.format(Locale.US, "%.2f", s.netRr),
                s.status.name,
                s.realizedR?.let { String.format(Locale.US, "%.2f", it) } ?: ""
            ).joinToString(",")
        )
    }
    auditLogs.take(120).forEach { log ->
        sb.appendLine(
            listOf(
                "AUDIT",
                CsvSanitizer.escape(MarketSessionClock.formatWibShortDateTime(log.timestampMs)),
                CsvSanitizer.escape(log.level),
                CsvSanitizer.escape(log.title),
                "", "", "", "", "", "", "",
                CsvSanitizer.escape(log.detail)
            ).joinToString(",")
        )
    }
    return sb.toString()
}

fun readBoundedUtf8(context: Context, uri: Uri, maxBytes: Int, fileLabel: String = "backup"): Result<String> = runCatching {
    val input = context.contentResolver.openInputStream(uri)
        ?: error("Stream file $fileLabel tidak tersedia.")
    input.use { stream ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                error("Ukuran file $fileLabel melebihi batas maksimum ${maxBytes / (1024 * 1024)} MB.")
            }
            out.write(buf, 0, read)
        }
        out.toString(Charsets.UTF_8.name())
    }
}
