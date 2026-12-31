package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.AurumMetaSignal
import com.example.core.ChallengerSignal
import com.example.core.DualEngineComparison
import com.example.core.EngineSnapshot
import com.example.core.MetaEdgeVerdict
import com.example.core.SignalDirection
import com.example.core.TradingSignal
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

class SignalNotifier(private val context: Context) {

    companion object {
        const val CHANNEL_STATUS = "zuhri_status_24_5"
        const val CHANNEL_SIGNAL = "zuhri_signal_alerts"
        const val CHANNEL_CONFLUENCE = "zuhri_dual_confluence"
        const val CHANNEL_PRE_ALERT = "zuhri_pre_alert"
        const val CHANNEL_URGENT_MGMT = "zuhri_urgent_mgmt"
        const val NOTIFICATION_ID_STATUS = 3001
        private val signalNotifCounter = AtomicInteger(0)

        private fun nextNotifId(): Int = 3100 + (signalNotifCounter.getAndIncrement() % 25)
    }

    private val manager: NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val voiceSpeaker = VoiceAlertSpeaker(context)

    init {
        createChannels()
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val statusChannel = NotificationChannel(
                CHANNEL_STATUS,
                context.getString(R.string.channel_status_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.channel_status_desc)
                setShowBadge(false)
            }

            val signalChannel = NotificationChannel(
                CHANNEL_SIGNAL,
                context.getString(R.string.channel_signal_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.channel_signal_desc)
                enableVibration(true)
            }

            val confluenceChannel = NotificationChannel(
                CHANNEL_CONFLUENCE,
                context.getString(R.string.channel_confluence_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.channel_confluence_desc)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 220, 120, 220, 120, 400)
                enableLights(true)
                lightColor = 0xFFE5B54D.toInt()
            }

            val preAlertChannel = android.app.NotificationChannel(
                CHANNEL_PRE_ALERT,
                "Pre-Alert Siap-Siap",
                android.app.NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Peringatan awal lembut sebelum sinyal matang (getar 1x pendek)."
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 140)
            }
            val urgentMgmtChannel = android.app.NotificationChannel(
                CHANNEL_URGENT_MGMT,
                "Manajemen Posisi (BE / TP1 / SL)",
                android.app.NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Pengingat tegas untuk geser SL ke BE, TP1, dan SL."
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 120, 80, 120, 80, 120)
            }
            manager.createNotificationChannel(statusChannel)
            manager.createNotificationChannel(signalChannel)
            manager.createNotificationChannel(confluenceChannel)
            manager.createNotificationChannel(preAlertChannel)
            manager.createNotificationChannel(urgentMgmtChannel)
        }
    }

    private fun canPostNotifications(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun launchPendingIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun buildStatusNotification(snapshot: EngineSnapshot, priceOffsetUsd: Double = 0.0): Notification {
        val safeOffset = if (priceOffsetUsd.isFinite()) priceOffsetUsd else 0.0
        val priceText = snapshot.quote?.let {
            String.format(Locale.US, "XAUUSD $%.2f (Spd $%.2f)", it.mid + safeOffset, it.spreadPrice)
        } ?: "Menghubungkan feed live XAUUSD…"
        val subtitle = "${snapshot.systemState.shortLabel} · ${snapshot.regime.shortLabel} · ${snapshot.session.label}"
        return NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_gold)
            .setContentTitle(priceText)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(launchPendingIntent())
            .build()
    }

    private fun safeNotify(id: Int, notification: Notification) {
        if (!canPostNotifications()) return
        try {
            manager.notify(id, notification)
        } catch (_: SecurityException) {
            // Permission may have been revoked between check and notify on Android 13+
        }
    }

    fun updateStatus(snapshot: EngineSnapshot, priceOffsetUsd: Double = 0.0) {
        safeNotify(NOTIFICATION_ID_STATUS, buildStatusNotification(snapshot, priceOffsetUsd))
    }

    fun notifyNewSignal(
        signal: TradingSignal,
        priceOffsetUsd: Double = 0.0,
        isPaxgFailover: Boolean = false,
        isEstimatedSpread: Boolean = false
    ) {
        if (!canPostNotifications()) return
        val proxyTag = buildString {
            if (isPaxgFailover) append(" [PAXG 0.85×]")
            if (isEstimatedSpread) append(" [EST. SPREAD]")
        }
        val title = "SINYAL ${signal.direction.label} XAUUSD · Playbook ${signal.playbook.code}$proxyTag"
        val safeOffset = if (priceOffsetUsd.isFinite()) priceOffsetUsd else 0.0
        val body = String.format(
            Locale.US,
            "Entry %.2f | SL %.2f | TP1 %.2f | Lot %.2f | Net RR %.2fR",
            signal.entryPrice + safeOffset,
            signal.stopLoss + safeOffset,
            signal.tp1Price + safeOffset,
            signal.suggestedLots,
            signal.netRr
        )
        val proxyNote = when {
            isPaxgFailover && isEstimatedSpread -> "\n⚠ Data proxy PAXG (haircut 0.85×) & spread estimasi — cek harga/spread riil di MT5."
            isPaxgFailover -> "\n⚠ Data proxy PAXG (haircut 0.85×) — cek selisih harga vs MT5 sebelum eksekusi."
            isEstimatedSpread -> "\n⚠ Spread estimasi (Gold-API) — cek spread riil broker di MT5 sebelum eksekusi."
            else -> ""
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_SIGNAL)
            .setSmallIcon(R.drawable.ic_stat_gold)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$body\n${signal.rationale}$proxyNote"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(launchPendingIntent())
            .build()
        safeNotify(nextNotifId(), notif)
    }

    fun notifyDualConfluence(
        comparison: DualEngineComparison,
        tournamentSignals: List<ChallengerSignal>,
        mainSignal: TradingSignal? = null,
        priceOffsetUsd: Double = 0.0,
        overrideEntry: Double? = null,
        overrideSl: Double? = null,
        overrideTp1: Double? = null,
        isEstimatedSpread: Boolean = false
    ) {
        if (!canPostNotifications()) return
        val actionable = tournamentSignals.filter { it.isActionable }
        val dir = comparison.direction?.label
            ?: mainSignal?.direction?.label
            ?: actionable.firstOrNull()?.direction?.label
            ?: return
        val hasConsensusOverride = overrideEntry != null && overrideEntry.isFinite() &&
            overrideSl != null && overrideSl.isFinite() &&
            overrideTp1 != null && overrideTp1.isFinite()
        val rawEntry = (if (hasConsensusOverride) overrideEntry else null)
            ?: mainSignal?.entryPrice
            ?: actionable.firstOrNull()?.entryPrice ?: return
        val rawSl = (if (hasConsensusOverride) overrideSl else null)
            ?: mainSignal?.stopLoss
            ?: actionable.firstOrNull()?.stopLoss ?: return
        val rawTp1 = (if (hasConsensusOverride) overrideTp1 else null)
            ?: mainSignal?.tp1Price
            ?: actionable.firstOrNull()?.tp1Price ?: return
        if (!rawEntry.isFinite() || !rawSl.isFinite() || !rawTp1.isFinite()) return
        val safeOffset = if (priceOffsetUsd.isFinite()) priceOffsetUsd else 0.0
        val entry = rawEntry + safeOffset
        val sl = rawSl + safeOffset
        val tp1 = rawTp1 + safeOffset

        val baseTitle = when {
            comparison.isUndecaConfluence -> "KONFLUENSI TINGGI 11/11 SEARAH $dir · XAUUSD"
            comparison.isDecaConfluence -> "KONFLUENSI TINGGI 10/${comparison.totalEngines} SEARAH $dir · XAUUSD"
            comparison.isNonaConfluence -> "KONFLUENSI TINGGI 9/${comparison.totalEngines} SEARAH $dir · XAUUSD"
            comparison.isOctaConfluence -> "KONFLUENSI TINGGI 8/${comparison.totalEngines} SEARAH $dir · XAUUSD"
            comparison.isHeptaConfluence -> "KONFLUENSI KUAT 7/${comparison.totalEngines} SEARAH $dir · XAUUSD"
            comparison.isHexaConfluence -> "KONFLUENSI KUAT 6/${comparison.totalEngines} SEARAH $dir · XAUUSD"
            comparison.isPentaConfluence -> "KONFLUENSI KUAT 5/${comparison.totalEngines} SEARAH $dir · XAUUSD"
            comparison.isQuadConfluence -> "KONFLUENSI 4/${comparison.totalEngines} SEARAH $dir · XAUUSD"
            comparison.isTripleConfluence -> "KUAT 3/${comparison.totalEngines} SEARAH $dir · XAUUSD"
            else -> "KONFLUENSI ${comparison.agreementCount}/${comparison.totalEngines} SEARAH $dir · XAUUSD"
        }
        val proxyTag = buildString {
            if (comparison.paxgBasisHaircutApplied) append(" [PAXG 0.85×]")
            if (isEstimatedSpread) append(" [EST. SPREAD]")
        }
        val title = "$baseTitle$proxyTag"
        val parts = actionable.joinToString(" + ") { "${it.engineName} skor ${it.convictionPct}" }
        val body = String.format(
            Locale.US,
            "%s (bobot skor %d · %d/%d klrg) | Entry %.2f · SL %.2f · TP1 %.2f",
            parts,
            comparison.weightedConfidencePct,
            comparison.familyCount,
            comparison.totalFamilies,
            entry,
            sl,
            tp1
        )
        val proxyNote = when {
            comparison.paxgBasisHaircutApplied && isEstimatedSpread -> "\n⚠ Data proxy PAXG (haircut 0.85×) & spread estimasi — cek harga/spread riil di MT5."
            comparison.paxgBasisHaircutApplied -> "\n⚠ Data proxy PAXG (haircut 0.85×) — cek selisih harga vs MT5 sebelum eksekusi."
            isEstimatedSpread -> "\n⚠ Spread estimasi (Gold-API) — cek spread riil broker di MT5 sebelum eksekusi."
            else -> ""
        }
        val extra = (if (mainSignal != null && mainSignal.suggestedLots > 0.0) {
            "\nLot Aman: ${String.format(Locale.US, "%.2f", mainSignal.suggestedLots)} | Net RR H1 V2: ${String.format(Locale.US, "%.2f", mainSignal.netRr)}R"
        } else {
            "\nKonfluensi ortogonal lolos gate berita & spread — wajib patuhi SL."
        }) + proxyNote
        val notif = NotificationCompat.Builder(context, CHANNEL_CONFLUENCE)
            .setSmallIcon(R.drawable.ic_stat_gold)
            .setColor(0xFFE5B54D.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$body$extra"))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVibrate(longArrayOf(0, 220, 120, 220, 120, 400))
            .setAutoCancel(true)
            .setContentIntent(launchPendingIntent())
            .build()
        safeNotify(nextNotifId(), notif)
    }

    fun notifyCircuitBreaker(title: String, detail: String) {
        if (!canPostNotifications()) return
        val notif = NotificationCompat.Builder(context, CHANNEL_SIGNAL)
            .setSmallIcon(R.drawable.ic_stat_gold)
            .setContentTitle(title)
            .setContentText(detail)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(launchPendingIntent())
            .build()
        safeNotify(nextNotifId(), notif)
    }

    fun speakConfluence(
        mainSignal: TradingSignal?,
        comparison: DualEngineComparison
    ) {
        val dir = comparison.direction ?: mainSignal?.direction ?: return
        voiceSpeaker.speakConfluence(
            direction = dir,
            playbookCode = mainSignal?.playbook?.code ?: "pendamping",
            agreementCount = comparison.agreementCount,
            totalEngines = comparison.totalEngines
        )
    }

    fun testVoiceAlert(direction: SignalDirection) {
        voiceSpeaker.speakTest(direction)
    }

    fun notifyTradeMilestone(title: String, detail: String) {
        if (!canPostNotifications()) return
        val notif = NotificationCompat.Builder(context, CHANNEL_URGENT_MGMT)
            .setSmallIcon(R.drawable.ic_stat_gold)
            .setColor(0xFFE5B54D.toInt())
            .setContentTitle(title)
            .setContentText(detail)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(launchPendingIntent())
            .build()
        safeNotify(nextNotifId(), notif)
    }

    fun notifyPreAlert(title: String, detail: String) {
        if (!canPostNotifications()) return
        val notif = NotificationCompat.Builder(context, CHANNEL_PRE_ALERT)
            .setSmallIcon(R.drawable.ic_stat_gold)
            .setColor(0xFFE5B54D.toInt())
            .setContentTitle(title)
            .setContentText(detail)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(launchPendingIntent())
            .build()
        safeNotify(nextNotifId(), notif)
    }

    fun speakTradeMilestone(idText: String, enText: String) {
        voiceSpeaker.speakTradeMilestone(idText, enText)
    }

    fun notifyV2LiveConfluence(
        title: String,
        body: String,
        extraDetail: String
    ) {
        if (!canPostNotifications()) return
        val notif = NotificationCompat.Builder(context, CHANNEL_CONFLUENCE)
            .setSmallIcon(R.drawable.ic_stat_gold)
            .setColor(0xFFE5B54D.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$body\n$extraDetail"))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVibrate(longArrayOf(0, 220, 120, 220, 120, 400))
            .setAutoCancel(true)
            .setContentIntent(launchPendingIntent())
            .build()
        safeNotify(nextNotifId(), notif)
    }

    fun speakV2LiveSignal(direction: SignalDirection, coreTag: String, coreCount: Int) {
        voiceSpeaker.speakV2LiveSignal(direction, coreTag, coreCount)
    }

    fun notifyRegimeShift(
        fromLabel: String,
        toLabel: String,
        adx14: Double,
        er14: Double
    ) {
        if (!canPostNotifications()) return
        val title = "REZIM BERUBAH: $fromLabel → $toLabel"
        val body = String.format(
            Locale.US,
            "ADX(14) %.1f · ER(14) %.2f. Sesuaikan disiplin entry & lot.",
            adx14,
            er14
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_SIGNAL)
            .setSmallIcon(R.drawable.ic_stat_gold)
            .setColor(0xFFE5B54D.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setVibrate(longArrayOf(0, 140, 90, 260))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(launchPendingIntent())
            .build()
        safeNotify(nextNotifId(), notif)
    }

    fun speakRegimeShift(fromLabel: String, toLabel: String) {
        voiceSpeaker.speakRegimeShift(fromLabel, toLabel)
    }

    fun notifyMetaEdgeStrong(meta: AurumMetaSignal, brokerOffsetUsd: Double) {
        if (!canPostNotifications()) return
        val isStrong = meta.verdict == MetaEdgeVerdict.STRONG_BUY || meta.verdict == MetaEdgeVerdict.STRONG_SELL
        if (!isStrong) return
        val off = if (brokerOffsetUsd.isFinite()) brokerOffsetUsd.coerceIn(-5.0, 5.0) else 0.0
        val title = "${meta.verdict.label} · Edge ${if (meta.edgeScore >= 0) "+" else ""}${meta.edgeScore} (${meta.confidencePct}%)"
        val body = String.format(
            Locale.US,
            "Entry %.2f | SL %.2f | TP1 %.2f | Net %.2fR",
            meta.entryPrice + off,
            meta.stopLoss + off,
            meta.tp1Price + off,
            meta.netRr1x
        )
        val detail = "$body\nTP2: ${String.format(Locale.US, "%.2f", meta.tp2Price + off)} · ${meta.alignedFamilies}/${meta.totalFamilies} keluarga selaras\nBatal: ${meta.formattedInvalidationNote(off)}"
        val notif = NotificationCompat.Builder(context, CHANNEL_CONFLUENCE)
            .setSmallIcon(R.drawable.ic_stat_gold)
            .setColor(0xFFE5B54D.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVibrate(longArrayOf(0, 220, 120, 220, 120, 400))
            .setAutoCancel(true)
            .setContentIntent(launchPendingIntent())
            .build()
        safeNotify(nextNotifId(), notif)
    }

    fun speakMetaEdgeStrong(meta: AurumMetaSignal) {
        val dirWord = when (meta.verdict) {
            MetaEdgeVerdict.STRONG_BUY -> "BUY"
            MetaEdgeVerdict.STRONG_SELL -> "SELL"
            else -> return
        }
        voiceSpeaker.speakMetaEdgeStrong(dirWord, meta.edgeScore, meta.confidencePct)
    }

    fun notifyFeedStaleAlert(minutesStale: Int, sourceLabel: String) {
        if (!canPostNotifications()) return
        val safeMins = minutesStale.coerceAtLeast(1)
        val title = "PERINGATAN FEED TERPUTUS ($safeMins mnt)"
        val body = "Harga $sourceLabel tidak berubah selama $safeMins menit saat sesi aktif. Periksa koneksi internet & bandingkan langsung di MT5."
        val notif = NotificationCompat.Builder(context, CHANNEL_SIGNAL)
            .setSmallIcon(R.drawable.ic_stat_gold)
            .setColor(0xFFF2546B.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setVibrate(longArrayOf(0, 250, 120, 250))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setContentIntent(launchPendingIntent())
            .build()
        safeNotify(nextNotifId(), notif)
    }

    fun shutdown() {
        voiceSpeaker.shutdown()
    }
}