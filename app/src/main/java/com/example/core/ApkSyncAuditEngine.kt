package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs

enum class AuditSeverity { PASS, WARN, FAIL }

enum class ApkAuditGrade(val label: String) {
    READY("SIAP LIVE"),
    CAUTION("PERLU CEK"),
    HOLD("TAHAN ENTRY")
}

@Immutable
data class SyncAuditCheck(
    val id: String,
    val title: String,
    val status: AuditSeverity,
    val valueText: String,
    val hint: String
)

@Immutable
data class ApkSyncAudit(
    val auditedAtMs: Long = 0L,
    val healthScore: Int = 0,
    val grade: ApkAuditGrade = ApkAuditGrade.CAUTION,
    val checks: List<SyncAuditCheck> = emptyList(),
    val summary: String = "Menunggu audit sinkronisasi awal APK."
)

/**
 * 8-Point Live Validation, Calibration & Synchronization Self-Audit Engine.
 * Runs locally on every engine cycle in microseconds with zero IO.
 */
object ApkSyncAuditEngine {

    private val EXPECTED_ORTH_IDS = QuantTournamentEngine.ALL_IDS.toSet()

    fun verify(
        snapshot: EngineSnapshot,
        config: EngineConfig,
        adaptiveMultipliers: Map<String, Double>,
        nowMs: Long = System.currentTimeMillis()
    ): ApkSyncAudit {
        val checks = ArrayList<SyncAuditCheck>(8)

        // 1. Candle Integrity (M15 & H1 monotonicity, no NaN, high >= low)
        val m15Bad = countBadCandles(snapshot.candlesM15)
        val h1Bad = countBadCandles(snapshot.candlesH1)
        val totalBars = snapshot.candlesM15.size + snapshot.candlesH1.size
        checks.add(
            when {
                totalBars == 0 -> SyncAuditCheck("candle_integrity", "Integritas OHLC", AuditSeverity.WARN, "0 bar", "Tunggu unduhan data pasar selesai.")
                m15Bad == 0 && h1Bad == 0 -> SyncAuditCheck("candle_integrity", "Integritas OHLC", AuditSeverity.PASS, "M15:${snapshot.candlesM15.size} H1:${snapshot.candlesH1.size}", "Semua bar valid & monoton.")
                else -> SyncAuditCheck("candle_integrity", "Integritas OHLC", AuditSeverity.FAIL, "Rusak ${m15Bad + h1Bad}", "Periksa sumber data; bar rusak otomatis disaring.")
            }
        )

        // 2. Closed-Bar Purity (no forming-bar lookahead inside cached evaluation slices)
        val latestM15 = snapshot.candlesM15.lastOrNull()?.timestampMs
        val latestH1 = snapshot.candlesH1.lastOrNull()?.timestampMs
        val m15Unclosed = latestM15 != null && nowMs > 0L && (nowMs - latestM15) in 0L until (15L * 60_000L - 1_000L)
        val h1Unclosed = latestH1 != null && nowMs > 0L && (nowMs - latestH1) in 0L until (60L * 60_000L - 1_000L)
        checks.add(
            when {
                latestH1 == null && latestM15 == null -> SyncAuditCheck("closed_bar", "Bar Tertutup", AuditSeverity.WARN, "—", "Data candle belum tersedia.")
                !m15Unclosed && !h1Unclosed -> SyncAuditCheck("closed_bar", "Bar Tertutup", AuditSeverity.PASS, "Murni", "Zero lookahead: hanya bar tertutup yang dihitung.")
                else -> SyncAuditCheck("closed_bar", "Bar Tertutup", AuditSeverity.WARN, "Forming", "Feed membawa bar berjalan; pipeline sinyal menyaring bar tertutup.")
            }
        )

        // 3. Basis Alignment Sync
        checks.add(
            when {
                snapshot.basisAnomalySkipped -> SyncAuditCheck("basis_sync", "Kalibrasi Basis", AuditSeverity.WARN, String.format(Locale.US, "Skip %+.1f", snapshot.basisRawOffsetUsd), "Selisih futures-spot abnormal; offset ditahan aman.")
                !snapshot.basisOffsetUsd.isFinite() -> SyncAuditCheck("basis_sync", "Kalibrasi Basis", AuditSeverity.FAIL, "NaN", "Offset basis tidak valid.")
                abs(snapshot.basisOffsetUsd) > 80.0 -> SyncAuditCheck("basis_sync", "Kalibrasi Basis", AuditSeverity.WARN, String.format(Locale.US, "%+.1f USD", snapshot.basisOffsetUsd), "Basis besar (>80 USD); pastikan kontrak GC=F aktif.")
                else -> SyncAuditCheck("basis_sync", "Kalibrasi Basis", AuditSeverity.PASS, String.format(Locale.US, "%+.1f USD", snapshot.basisOffsetUsd), "Futures & Spot tersinkron.")
            }
        )

        // 4. Feed Freshness & Source Quality
        val q = snapshot.quote
        checks.add(
            when {
                q == null -> SyncAuditCheck("feed_sync", "Kualitas Feed", AuditSeverity.FAIL, "Offline", "Koneksi quote kosong; periksa jaringan.")
                q.source == FeedSource.BINANCE_PAXG -> SyncAuditCheck("feed_sync", "Kualitas Feed", AuditSeverity.WARN, "PAXG 0.85×", "Failover proxy aktif; verifikasi harga riil MT5.")
                snapshot.staleTickSec > snapshot.maxAllowedStaleTickSec -> SyncAuditCheck("feed_sync", "Kualitas Feed", AuditSeverity.WARN, String.format(Locale.US, "%.0fs", snapshot.staleTickSec), "Umur quote melewati batas ideal.")
                q.isEstimatedSpread -> SyncAuditCheck("feed_sync", "Kualitas Feed", AuditSeverity.WARN, String.format(Locale.US, "Est $%.2f", q.spreadPrice), "Spread estimasi; cocokkan dengan spread MT5.")
                else -> SyncAuditCheck("feed_sync", "Kualitas Feed", AuditSeverity.PASS, "${q.source.shortLabel} · ${String.format(Locale.US, "%.0fs", snapshot.staleTickSec)}", "Quote segar & spread terukur.")
            }
        )

        // 5. Engine Roster Synchronization (11 Orthogonal + 7 V2 + 3 V3 + Meta)
        val gotIds = snapshot.tournamentSignals.map { it.engineId }.toSet()
        val missingCount = (EXPECTED_ORTH_IDS - gotIds).size
        val badGeom = snapshot.tournamentSignals.count { !it.entryPrice.isFinite() || !it.stopLoss.isFinite() || !it.netRr.isFinite() }
        val metaReady = snapshot.metaEdge.ready
        checks.add(
            when {
                snapshot.tournamentSignals.isEmpty() -> SyncAuditCheck("engine_roster", "Sinkron Mesin", AuditSeverity.WARN, "Warmup", "Menunggu evaluasi perdana 11 mesin ortogonal.")
                missingCount > 0 || badGeom > 0 -> SyncAuditCheck("engine_roster", "Sinkron Mesin", AuditSeverity.FAIL, "Miss:$missingCount Err:$badGeom", "Ada mesin hilang atau angka geometri tidak finite.")
                !metaReady -> SyncAuditCheck("engine_roster", "Sinkron Mesin", AuditSeverity.WARN, "11+V2/V3", "Meta-Edge 4-Sumbu masih warmup H1 (${snapshot.metaEdge.barsUsed}/${AurumMetaEdgeEngine.MIN_WARMUP_BARS}).")
                else -> SyncAuditCheck("engine_roster", "Sinkron Mesin", AuditSeverity.PASS, "11+7+3+Meta", "Semua mesin aktif & geometri finite.")
            }
        )

        // 6. Adaptive Weight Calibration Integrity
        val outOfBounds = adaptiveMultipliers.values.count { !it.isFinite() || it < 0.55 || it > 1.45 }
        val unknownCalKeys = (adaptiveMultipliers.keys - EXPECTED_ORTH_IDS).size
        val activeCalCount = adaptiveMultipliers.count { abs(it.value - 1.0) > 0.005 }
        checks.add(
            when {
                outOfBounds > 0 -> SyncAuditCheck("adaptive_cal", "Kalibrasi Bobot", AuditSeverity.FAIL, "$outOfBounds liar", "Ditemukan bobot adaptif di luar [0.55, 1.45].")
                unknownCalKeys > 0 -> SyncAuditCheck("adaptive_cal", "Kalibrasi Bobot", AuditSeverity.FAIL, "$unknownCalKeys asing", "Ditemukan ID mesin asing pada peta bobot adaptif.")
                activeCalCount == 0 -> SyncAuditCheck("adaptive_cal", "Kalibrasi Bobot", AuditSeverity.PASS, "1.00× Netral", "Prior netral stabil (belajar setelah ≥3 shadow).")
                else -> SyncAuditCheck("adaptive_cal", "Kalibrasi Bobot", AuditSeverity.PASS, "$activeCalCount/11 Aktif", "Bayesian shrinkage terkunci dalam batas aman.")
            }
        )

        // 7. Tournament Roster Cleanliness (zero orphaned legacy engine IDs)
        val liveRowIds = snapshot.tournamentLiveRows.map { it.engineId }.toSet()
        val orphanCount = (liveRowIds - EXPECTED_ORTH_IDS).size
        checks.add(
            when {
                orphanCount > 0 -> SyncAuditCheck("roster_clean", "Kebersihan Roster", AuditSeverity.FAIL, "$orphanCount yatim", "Ada ID mesin lama tersisa di state turnamen.")
                snapshot.tournamentLiveRows.isEmpty() -> SyncAuditCheck("roster_clean", "Kebersihan Roster", AuditSeverity.PASS, "Bersih", "Roster turnamen siap 11 mesin baru.")
                else -> SyncAuditCheck("roster_clean", "Kebersihan Roster", AuditSeverity.PASS, "${snapshot.tournamentLiveRows.size}/11 Sinkron", "Nol sisa mesin lama di live shadow.")
            }
        )

        // 8. Cost & Risk Parameter Verification
        val spreadVal = q?.spreadPrice?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.25
        val swapVal = if (config.isSwapFree) 0.0 else config.dailySwapUsdPerOz
        val validCosts = config.slippageBufferUsd.isFinite() && config.slippageBufferUsd >= 0.0 &&
            config.commissionRtPerLot.isFinite() && config.commissionRtPerLot >= 0.0 &&
            config.contractSizeOz.isFinite() && config.contractSizeOz > 0.0 &&
            swapVal.isFinite() && swapVal >= 0.0
        val costPerOz = if (validCosts) {
            spreadVal + config.slippageBufferUsd + (config.commissionRtPerLot / config.contractSizeOz) + (swapVal * 0.5)
        } else Double.NaN
        val validCfg = validCosts &&
            config.equityUsd.isFinite() && config.equityUsd > 0.0 &&
            config.baseRiskPct.isFinite() && config.baseRiskPct in 0.05..2.0 &&
            config.brokerPriceOffsetUsd.isFinite() && abs(config.brokerPriceOffsetUsd) <= 5.0 &&
            costPerOz.isFinite() && costPerOz >= 0.0
        checks.add(
            when {
                !validCfg -> SyncAuditCheck("cost_risk", "Validasi Risiko", AuditSeverity.FAIL, "Cek Kontrol", "Periksa equity, risk %, biaya, swap, atau offset broker.")
                costPerOz > 1.80 -> SyncAuditCheck("cost_risk", "Validasi Risiko", AuditSeverity.WARN, String.format(Locale.US, "$%.2f/oz", costPerOz), "Friksi tinggi; prioritaskan setup SL lebar.")
                else -> SyncAuditCheck("cost_risk", "Validasi Risiko", AuditSeverity.PASS, String.format(Locale.US, "$%.2f/oz · %.2f%%", costPerOz, config.baseRiskPct), "Biaya, swap & batas risiko valid.")
            }
        )

        val failCount = checks.count { it.status == AuditSeverity.FAIL }
        val warnCount = checks.count { it.status == AuditSeverity.WARN }
        val score = (100 - failCount * 22 - warnCount * 8).coerceIn(0, 100)
        val grade = when {
            failCount > 0 || score < 60 -> ApkAuditGrade.HOLD
            warnCount >= 2 || score < 84 -> ApkAuditGrade.CAUTION
            else -> ApkAuditGrade.READY
        }
        val summary = when (grade) {
            ApkAuditGrade.READY -> "Sinkronisasi optimal ($score/100) · ${checks.count { it.status == AuditSeverity.PASS }}/8 lolos."
            ApkAuditGrade.CAUTION -> "Siap pantau ($score/100) · $warnCount catatan perlu perhatian."
            ApkAuditGrade.HOLD -> "Tahan eksekusi ($score/100) · $failCount gagal kritis, $warnCount peringatan."
        }
        return ApkSyncAudit(
            auditedAtMs = nowMs,
            healthScore = score,
            grade = grade,
            checks = checks,
            summary = summary
        )
    }

    private fun countBadCandles(candles: List<Candle>): Int {
        var bad = 0
        var prevTs = Long.MIN_VALUE
        for (c in candles) {
            val invalid = !c.open.isFinite() || !c.high.isFinite() || !c.low.isFinite() || !c.close.isFinite() ||
                !c.volume.isFinite() || c.volume < 0.0 || c.high < c.low || c.close <= 0.0 || c.timestampMs <= prevTs
            if (invalid) bad++
            if (c.timestampMs > prevTs) prevTs = c.timestampMs
        }
        return bad
    }
}
