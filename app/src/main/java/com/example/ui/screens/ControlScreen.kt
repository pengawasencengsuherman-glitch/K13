package com.example.ui.screens

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.R
import com.example.core.AuditLogItem
import com.example.core.BackupSerializer
import com.example.core.EngineConfig
import com.example.core.EngineSnapshot
import com.example.core.SignalDirection
import com.example.core.TradingSignal
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.screens.control.AppHealthCard
import com.example.ui.screens.control.AuditLogRow
import com.example.ui.screens.control.BackupRestoreResetCard
import com.example.ui.screens.control.ControlCooldownCard
import com.example.ui.screens.control.ControlDrawdownCard
import com.example.ui.screens.control.ControlEconomicCalendarCard
import com.example.ui.screens.control.ControlMt5CalibrationCard
import com.example.ui.screens.control.ControlOperationsCard
import com.example.ui.screens.control.LiveReadinessChecklistCard
import com.example.ui.screens.control.buildControlCsvExport
import com.example.ui.screens.control.readBoundedUtf8
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.InkSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal const val BACKUP_REMINDER_INTERVAL_MS = 7L * 24L * 3_600_000L

internal fun shouldShowBackupReminder(
    signalCount: Int,
    lastBackupExportMs: Long,
    nowMs: Long
): Boolean {
    if (signalCount <= 0) return false
    if (lastBackupExportMs <= 0L) return true
    return (nowMs - lastBackupExportMs) >= BACKUP_REMINDER_INTERVAL_MS
}

@Composable
fun ControlScreen(
    snapshot: EngineSnapshot,
    config: EngineConfig,
    signals: List<TradingSignal>,
    auditLogs: List<AuditLogItem>,
    nowTickMs: Long,
    lastBackupExportMs: Long = 0L,
    onToggleService: (Boolean) -> Unit,
    onUpdateConfig: ((EngineConfig) -> EngineConfig) -> Unit,
    onTriggerCooldown: (Int) -> Unit,
    onUnlockCooldown: () -> Unit,
    onResetDrawdown: (String) -> Unit,
    onTestVoiceAlert: (SignalDirection) -> Unit,
    onResetAdaptiveAndShadow: () -> Unit,
    onExportBackupJson: ((String) -> Unit) -> Unit,
    onBackupExportCompleted: () -> Unit = {},
    onImportBackupJson: (String, (Result<Int>) -> Unit) -> Unit,
    onExportAllCsv: ((List<TradingSignal>) -> Unit) -> Unit = { cb -> cb(signals) },
    warmupM15Count: Int = snapshot.candlesM15.size,
    warmupH1Count: Int = snapshot.candlesH1.size,
    onOpenBlueprint: () -> Unit,
    onOpenCalc: () -> Unit = {},
    enginePerfTelemetry: Triple<Long, Long, Long> = Triple(0L, 0L, 0L)
) {
    val exportContext = LocalContext.current
    val ioScope = rememberCoroutineScope()
    var backupFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var confirmResetAdaptive by remember { mutableStateOf(false) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }

    val saveBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val json = pendingExportJson
        pendingExportJson = null
        if (uri == null || json.isNullOrBlank()) return@rememberLauncherForActivityResult
        ioScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val out = exportContext.contentResolver.openOutputStream(uri)
                        ?: error("Tidak bisa membuka stream output.")
                    out.bufferedWriter(Charsets.UTF_8).use { it.write(json) }
                }.isSuccess
            }
            backupFeedback = if (ok) {
                onBackupExportCompleted()
                "File backup .json berhasil disimpan ke perangkat." to true
            } else {
                "Gagal menulis file backup .json." to false
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ioScope.launch {
            val readOutcome = withContext(Dispatchers.IO) {
                readBoundedUtf8(exportContext, uri, BackupSerializer.MAX_BACKUP_BYTES)
            }
            readOutcome.onFailure { err ->
                backupFeedback = (err.message ?: "File backup tidak dapat dibaca atau terlalu besar.") to false
            }.onSuccess { raw ->
                if (raw.isBlank()) {
                    backupFeedback = "File backup tidak dapat dibaca atau kosong." to false
                    return@onSuccess
                }
                onImportBackupJson(raw) { result ->
                    result.onSuccess { count ->
                        backupFeedback = "Berhasil memulihkan backup ($count sinyal diproses)." to true
                    }.onFailure { err ->
                        backupFeedback = "Gagal impor: ${err.message ?: "format JSON tidak valid"}" to false
                    }
                }
            }
        }
    }

    val inCooldown = config.cooldownUntilMs > nowTickMs
    val cooldownRemainMs = (config.cooldownUntilMs - nowTickMs).coerceAtLeast(0L)

    val dailyDdPct = if (config.dailyStartEquityUsd > 0) {
        ((config.dailyRealizedPnlUsd + config.currentFloatingPnlUsd) / config.dailyStartEquityUsd) * 100.0
    } else 0.0
    val weeklyDdPct = if (config.weeklyStartEquityUsd > 0) {
        ((config.weeklyRealizedPnlUsd + config.currentFloatingPnlUsd) / config.weeklyStartEquityUsd) * 100.0
    } else 0.0
    val monthlyDdPct = if (config.monthlyStartEquityUsd > 0) {
        ((config.monthlyRealizedPnlUsd + config.currentFloatingPnlUsd) / config.monthlyStartEquityUsd) * 100.0
    } else 0.0

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isTwoColumn = maxWidth >= 720.dp

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("control_screen_list"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 24/5 Always-On Engine & Alert Preferences (includes Read-Only Regime Badge)
        item {
            ControlOperationsCard(
                snapshot = snapshot,
                config = config,
                onToggleService = onToggleService,
                onUpdateConfig = onUpdateConfig,
                onTestVoiceAlert = onTestVoiceAlert
            )
        }

        // 1b. 1-Tap MT5 Bid/Ask Calibration
        item {
            ControlMt5CalibrationCard(
                quote = snapshot.quote,
                config = config,
                onApplyCalibration = { priceOff, spreadOff ->
                    onUpdateConfig {
                        it.copy(
                            brokerPriceOffsetUsd = priceOff,
                            brokerSpreadOffsetUsd = spreadOff
                        )
                    }
                }
            )
        }

        // 2–3. Mode Dingin & Drawdown Locks (2-column on wide screens)
        if (isTwoColumn) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        ControlCooldownCard(
                            inCooldown = inCooldown,
                            cooldownRemainMs = cooldownRemainMs,
                            stableBarsSinceCooldown = snapshot.stableBarsSinceCooldown,
                            consecutiveLosses = config.consecutiveLosses,
                            onTriggerCooldown = onTriggerCooldown,
                            onUnlockCooldown = onUnlockCooldown
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        ControlDrawdownCard(
                            dailyDdPct = dailyDdPct,
                            weeklyDdPct = weeklyDdPct,
                            monthlyDdPct = monthlyDdPct,
                            manualHaltLocked = config.manualHaltLocked,
                            onResetDrawdown = onResetDrawdown,
                            onToggleManualHalt = { locked -> onUpdateConfig { it.copy(manualHaltLocked = locked) } }
                        )
                    }
                }
            }
        } else {
            item {
                ControlCooldownCard(
                    inCooldown = inCooldown,
                    cooldownRemainMs = cooldownRemainMs,
                    stableBarsSinceCooldown = snapshot.stableBarsSinceCooldown,
                    consecutiveLosses = config.consecutiveLosses,
                    onTriggerCooldown = onTriggerCooldown,
                    onUnlockCooldown = onUnlockCooldown
                )
            }
            item {
                ControlDrawdownCard(
                    dailyDdPct = dailyDdPct,
                    weeklyDdPct = weeklyDdPct,
                    monthlyDdPct = monthlyDdPct,
                    manualHaltLocked = config.manualHaltLocked,
                    onResetDrawdown = onResetDrawdown,
                    onToggleManualHalt = { locked -> onUpdateConfig { it.copy(manualHaltLocked = locked) } }
                )
            }
        }

        // 4. 7-day backup reminder (allowBackup="false" disables Android OS cloud backup)
        if (shouldShowBackupReminder(signals.size, lastBackupExportMs, nowTickMs)) {
            item {
                val reminderText = if (lastBackupExportMs <= 0L) {
                    "Belum ada backup JSON tercatat (${signals.size} sinyal tersimpan lokal). Cadangkan rutin karena allowBackup=false mematikan backup otomatis OS."
                } else {
                    val daysAgo = ((nowTickMs - lastBackupExportMs).coerceAtLeast(0L) / (24L * 3_600_000L))
                    "Backup JSON terakhir $daysAgo hari lalu (${signals.size} sinyal). Disarankan ekspor ulang minimal setiap 7 hari."
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_reminder_banner"),
                    shape = RoundedCornerShape(10.dp),
                    color = AmberDim.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, AmberGate.copy(alpha = 0.7f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = "Pengingat backup",
                            tint = AmberGate,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = reminderText,
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberGate
                        )
                    }
                }
            }
        }

        // 5. Local Backup / Restore JSON, Reset Adaptive & Shadow, and Export CSV (primary persistence without Cloud)
        item {
            BackupRestoreResetCard(
                confirmResetAdaptive = confirmResetAdaptive,
                backupFeedback = backupFeedback,
                onExportJsonClick = {
                    onExportBackupJson { json ->
                        pendingExportJson = json
                        val launched = runCatching { saveBackupLauncher.launch("goldnote-xau-v47-backup.json") }.isSuccess
                        if (!launched) {
                            pendingExportJson = null
                            ioScope.launch {
                                val shared = withContext(Dispatchers.IO) {
                                    writeTempExportFile(exportContext, "goldnote-xau-v47-backup.json", json)
                                }
                                shared.onSuccess { file ->
                                    shareExportViaFileProvider(
                                        context = exportContext,
                                        file = file,
                                        mimeType = "application/json",
                                        subject = "GoldNote XAU - Backup JSON",
                                        chooserTitle = "Simpan / Bagikan Backup JSON"
                                    ).onSuccess {
                                        onBackupExportCompleted()
                                        backupFeedback = "Backup JSON siap dibagikan melalui file aman." to true
                                    }.onFailure {
                                        backupFeedback = "Gagal membuka menu bagikan backup." to false
                                    }
                                }.onFailure {
                                    backupFeedback = "Gagal menyiapkan file backup sementara." to false
                                }
                            }
                        }
                    }
                },
                onImportJsonClick = {
                    runCatching {
                        importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }.onFailure {
                        backupFeedback = "Tidak ada pemilih file di perangkat ini." to false
                    }
                },
                onExportCsvClick = {
                    onExportAllCsv { allSignals ->
                        ioScope.launch {
                            val csv = withContext(Dispatchers.Default) { buildControlCsvExport(allSignals, auditLogs) }
                            val shared = withContext(Dispatchers.IO) {
                                writeTempExportFile(exportContext, "goldnote-xau-v47-export.csv", csv)
                            }
                            shared.onSuccess { file ->
                                shareExportViaFileProvider(
                                    context = exportContext,
                                    file = file,
                                    mimeType = "text/csv",
                                    subject = "GoldNote XAU - Export Sinyal & Audit Log",
                                    chooserTitle = "Ekspor CSV GoldNote XAU"
                                ).onSuccess {
                                    backupFeedback = "File CSV siap dibagikan melalui FileProvider." to true
                                }.onFailure {
                                    backupFeedback = "Gagal membuka menu bagikan CSV." to false
                                }
                            }.onFailure {
                                backupFeedback = "Gagal menyiapkan file CSV sementara." to false
                            }
                        }
                    }
                },
                onResetAdaptiveClick = {
                    if (!confirmResetAdaptive) {
                        confirmResetAdaptive = true
                    } else {
                        confirmResetAdaptive = false
                        onResetAdaptiveAndShadow()
                        backupFeedback = "Bobot adaptif 11 mesin & statistik Shadow Live direset." to true
                    }
                }
            )
        }

        // 5. Weekly USD Economic Calendar
        item {
            ControlEconomicCalendarCard(snapshot = snapshot)
        }

        // 6–7. APK Longevity Health & Live-Readiness Checklist (2-column on wide screens)
        if (isTwoColumn) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        AppHealthCard(
                            snapshot = snapshot,
                            config = config,
                            nowTickMs = nowTickMs,
                            warmupM15Count = warmupM15Count,
                            warmupH1Count = warmupH1Count,
                            enginePerfTelemetry = enginePerfTelemetry,
                            context = exportContext
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        LiveReadinessChecklistCard(context = exportContext)
                    }
                }
            }
        } else {
            item {
                AppHealthCard(
                    snapshot = snapshot,
                    config = config,
                    nowTickMs = nowTickMs,
                    warmupM15Count = warmupM15Count,
                    warmupH1Count = warmupH1Count,
                    enginePerfTelemetry = enginePerfTelemetry,
                    context = exportContext
                )
            }
            item {
                LiveReadinessChecklistCard(context = exportContext)
            }
        }

        // 8. Blueprint & Panduan A–Z + Kalkulator Lot/Lab Quick Shortcuts
        item {
            TerminalCard(
                modifier = Modifier.clickable { onOpenCalc() }.testTag("open_calc_card"),
                borderColor = BullionGold.copy(alpha = 0.4f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Calculate, contentDescription = null, tint = BullionGold, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Buka ${stringResource(R.string.nav_calc)} (Lot, MC & Backtest)",
                                style = MaterialTheme.typography.titleSmall,
                                color = BullionGold,
                                fontWeight = FontWeight.Bold
                            )
                            Text("Kalkulator Lot · Monte Carlo 2× Cost · Impor CSV OHLC", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                        }
                    }
                    StatusPill("BUKA", BullionGold, GoldContainer)
                }
            }
        }
        item {
            TerminalCard(
                modifier = Modifier.clickable { onOpenBlueprint() }.testTag("open_blueprint_card"),
                borderColor = BullionGold.copy(alpha = 0.4f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null, tint = BullionGold, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Buka Tab Panduan A–Z & Blueprint", style = MaterialTheme.typography.titleSmall, color = BullionGold, fontWeight = FontWeight.Bold)
                            Text("11 Live · 17 Evaluasi BT · 6 Model · 7 Taktik · Audit & Lab", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                        }
                    }
                    StatusPill("BUKA", BullionGold, GoldContainer)
                }
            }
        }

        item {
            SectionHeader(title = "Audit Log Sistem (Room Vault)", badge = "${auditLogs.size}")
        }
        items(auditLogs.take(20), key = { it.id }) { log ->
            AuditLogRow(log)
        }
        item { Spacer(modifier = Modifier.height(8.dp)) }
    }
    }
}

private const val EXPORT_RETENTION_MS = 60L * 60_000L

internal fun writeTempExportFile(context: Context, fileName: String, content: String): Result<File> = runCatching {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - EXPORT_RETENTION_MS
    dir.listFiles()?.forEach { f ->
        if (f.isFile && f.lastModified() < cutoff) f.delete()
    }
    val safeName = File(fileName).name
    val target = File(dir, safeName)
    val tmp = File(dir, "$safeName.tmp")
    tmp.writeText(content, Charsets.UTF_8)
    if (!tmp.renameTo(target)) {
        target.writeText(content, Charsets.UTF_8)
        tmp.delete()
    }
    target
}

internal fun shareExportViaFileProvider(
    context: Context,
    file: File,
    mimeType: String,
    subject: String,
    chooserTitle: String
): Result<Unit> = runCatching {
    val authority = "${context.packageName}.fileprovider"
    val uri = FileProvider.getUriForFile(context, authority, file)
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(subject, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
}