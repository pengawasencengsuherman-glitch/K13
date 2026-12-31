package com.example

import com.example.core.BadTickFilter
import com.example.core.BasisCalibrator
import com.example.core.Candle
import com.example.core.EngineSnapshot
import com.example.core.FeedSource
import com.example.core.LiveQuote
import com.example.core.MarketGuards
import com.example.core.MarketSession
import com.example.core.StressMetrics
import com.example.core.StressTier
import com.example.core.SystemState
import com.example.core.ZfCoreEngine
import com.example.data.FreeMarketClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Fase 2 (Data Harga) regression tests.
 * Verifies clock-sync/drift honesty, upstream quote age, data-quality blocking,
 * cross-source isolation, source-switch tracking, and broker CSV comparison.
 */
@RunWith(RobolectricTestRunner::class)
class Fase2DataQualityRegressionTest {

    private val freshStress = StressMetrics(
        zDrift = 0.2, vRatio = 1.0, sRaw = 1.0, sNorm = 0.0,
        p50 = 1.2, p80 = 1.8, p90 = 2.4, p95 = 3.0,
        tier = StressTier.NORMAL
    )

    @Test
    fun engineSnapshotDefaultClockDrift_shouldNotBeHardcodedFake18Ms() {
        val snap = EngineSnapshot()
        assertEquals(
            "Default ntpDriftMs tidak boleh angka palsu 18L sebelum sinkronisasi server",
            0L,
            snap.ntpDriftMs
        )
    }

    @Test
    fun swissquoteFrozenQuoteTimestamp_isPreservedInParsedQuote() {
        val client = FreeMarketClient()
        val nowMs = System.currentTimeMillis()
        val tenMinAgoMs = nowMs - 10L * 60_000L
        val json = """
            [{"ts":$tenMinAgoMs,"spreadProfilePrices":[{"spreadProfile":"prime","bid":3000.10,"ask":3000.40}]}]
        """.trimIndent()
        val parsed = client.parseSwissquoteBbo(json, latencyMs = 120L)
        requireNotNull(parsed)
        val upstreamAgeMs = nowMs - parsed.quoteTimestampMs
        assertTrue("Umur timestamp upstream harus >= 9 menit, aktual=${upstreamAgeMs}ms", upstreamAgeMs >= 540_000L)
        val receivedAgeMs = nowMs - parsed.receivedAtMs
        assertTrue("Umur receivedAtMs tampak segar (< 5 dtk)", receivedAgeMs < 5_000L)
    }

    @Test
    fun basisAnomalySkipped_blocksGlobalAlertSafety() {
        val spotQuote = LiveQuote(
            bid = 3000.0, ask = 3000.3, mid = 3000.15, spreadPrice = 0.3,
            quoteTimestampMs = 1_700_000_000_000L, receivedAtMs = 1_700_000_000_000L,
            source = FeedSource.SWISSQUOTE_BBO
        )
        val anomalyCandles = listOf(
            Candle(1_700_000_000_000L - 900_000L, 2800.0, 2805.0, 2798.0, 2800.0, 100.0)
        )
        val cal = BasisCalibrator.alignToSpot(anomalyCandles, spotQuote)
        assertTrue("Offset $200 harus ditandai anomali", cal.wasSkippedAnomaly)

        // Bug: evaluateGlobalAlertSafety currently ignores basisAnomalySkipped completely
        val check = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = 120.0,
            spreadPrice = 0.30,
            atrM5 = 3.0,
            systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL,
            basisAnomalySkipped = cal.wasSkippedAnomaly
        )
        assertFalse("Alert harus diblokir saat basis anomali dilewati", check.isSafeForConfluenceAlert)
    }

    @Test
    fun freeMarketClient_clockDrift_notClampedToFiveSecondsAndTracksSyncState() {
        val client = FreeMarketClient()
        assertFalse("Sebelum ada respons HTTP Date, hasClockSync harus false", client.hasClockSync)

        val endMs = 1_700_120_000L // +120s ahead of server
        val serverEpochMs = 1_700_000_000L
        val drift = client.computeClockDriftMs(
            serverEpochMs = serverEpochMs,
            cacheAgeSec = 0L,
            latencyMs = 200L,
            endMs = endMs
        )
        requireNotNull(drift)
        assertTrue("Drift 120 detik tidak boleh dipotong ke 5000 ms, aktual=$drift", drift > 100_000L)

        // Cached response (Age > 0) must be ignored
        val cachedDrift = client.computeClockDriftMs(
            serverEpochMs = serverEpochMs,
            cacheAgeSec = 30L,
            latencyMs = 100L,
            endMs = endMs
        )
        assertEquals(null, cachedDrift)

        client.recordClockDriftSample(drift, endMs)
        assertTrue(client.hasClockSync)
        assertTrue(client.lastClockDriftMs > 100_000L)
    }

    @Test
    fun executionGate_blocksWhenClockNotSyncedOrDrifted() {
        val unsynced = ZfCoreEngine.evaluateExecutionGate(
            spreadPrice = 0.25, atrM5 = 3.0, medianSpreadSameHour = 0.25,
            session = MarketSession.LDN_NY_OVERLAP, minutesToHighImpactNews = 120.0,
            staleTickSec = 1.0, ntpDriftMs = 0L, stress = freshStress, isWarmup = false,
            hasClockSync = false
        )
        assertFalse("Gate harus menolak entry jika jam belum tersinkron server", unsynced.passed)
        assertTrue(unsynced.blockingReasons.any { it.contains("BELUM SINKRON", ignoreCase = true) })

        val drifted = ZfCoreEngine.evaluateExecutionGate(
            spreadPrice = 0.25, atrM5 = 3.0, medianSpreadSameHour = 0.25,
            session = MarketSession.LDN_NY_OVERLAP, minutesToHighImpactNews = 120.0,
            staleTickSec = 1.0, ntpDriftMs = 120_000L, stress = freshStress, isWarmup = false,
            hasClockSync = true
        )
        assertFalse(drifted.passed)
        assertTrue(drifted.blockingReasons.any { it.contains("120000") })

        val safetyUnsynced = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LDN_NY_OVERLAP, minutesToHighImpactNews = 120.0,
            spreadPrice = 0.25, atrM5 = 3.0, systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL, hasClockSync = false
        )
        assertFalse(safetyUnsynced.isSafeForConfluenceAlert)

        val safetyDrifted = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LDN_NY_OVERLAP, minutesToHighImpactNews = 120.0,
            spreadPrice = 0.25, atrM5 = 3.0, systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL, ntpDriftMs = 120_000L, hasClockSync = true
        )
        assertFalse(safetyDrifted.isSafeForConfluenceAlert)

        val safetyBadData = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LDN_NY_OVERLAP, minutesToHighImpactNews = 120.0,
            spreadPrice = 0.25, atrM5 = 3.0, systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL, dataQualityReasons = listOf("Candle M15 basi (90 mnt)")
        )
        assertFalse(safetyBadData.isSafeForConfluenceAlert)
        assertTrue(safetyBadData.blockingReason?.contains("Candle M15 basi") == true)
    }

    @Test
    fun effectiveQuoteStaleSec_catchesFrozenUpstreamTimestamp() {
        val nowMs = 1_700_000_600_000L
        val frozenQuote = LiveQuote(
            bid = 3000.0, ask = 3000.3, mid = 3000.15, spreadPrice = 0.3,
            quoteTimestampMs = nowMs - 180_000L, // 3 min frozen upstream
            receivedAtMs = nowMs - 200L,         // freshly fetched HTTP 200
            source = FeedSource.SWISSQUOTE_BBO,
            hasServerTimestamp = true
        )
        val effSec = MarketGuards.computeEffectiveQuoteStaleSec(frozenQuote, nowMs)
        assertTrue("Timestamp upstream beku 180 dtk harus terdeteksi, aktual=$effSec", effSec >= 179.0)

        // Proxy without server timestamp uses receivedAtMs
        val noServerTsQuote = frozenQuote.copy(
            source = FeedSource.BINANCE_PAXG,
            hasServerTimestamp = false
        )
        val proxySec = MarketGuards.computeEffectiveQuoteStaleSec(noServerTsQuote, nowMs)
        assertTrue("Proxy tanpa timestamp server harus memakai receivedAtMs, aktual=$proxySec", proxySec < 2.0)
    }

    @Test
    fun dataQuality_blocksStaleSpikeGapDuplicatesAndSourceMismatch() {
        // Wednesday 2025-05-14 14:00 UTC (10:00 EDT = prime LDN-NY overlap)
        val barMs = 15L * 60_000L
        val baseOpen = 1_747_227_200_000L // Wed 2025-05-14 13:00 UTC
        val normalBars = (0 until 12).map { i ->
            Candle(baseOpen + i * barMs, 3200.0 + i * 0.2, 3202.0 + i * 0.2, 3199.0 + i * 0.2, 3200.5 + i * 0.2, 100.0)
        }
        val lastBarCloseMs = normalBars.last().timestampMs + barMs
        val liveNowMs = lastBarCloseMs + 5L * 60_000L // fresh

        // Baseline valid
        val okReport = MarketGuards.evaluateDataQuality(
            candlesM15 = normalBars,
            m5Source = FeedSource.YAHOO_GCF,
            m15Source = FeedSource.YAHOO_GCF,
            h1Source = FeedSource.YAHOO_GCF,
            quote = LiveQuote(3202.5, 3202.8, quoteTimestampMs = liveNowMs - 1000L, receivedAtMs = liveNowMs - 500L, source = FeedSource.SWISSQUOTE_BBO),
            nowMs = liveNowMs,
            session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false,
            ntpDriftMs = 120L,
            hasClockSync = true
        )
        assertTrue("Data bersih seharusnya layak: ${okReport.blockingReasons}", okReport.isUsable)

        // 1. Stale M15 (>45m during active session)
        val staleReport = MarketGuards.evaluateDataQuality(
            candlesM15 = normalBars,
            m5Source = FeedSource.YAHOO_GCF, m15Source = FeedSource.YAHOO_GCF, h1Source = FeedSource.YAHOO_GCF,
            quote = null, nowMs = lastBarCloseMs + 90L * 60_000L, session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false, ntpDriftMs = 0L, hasClockSync = true
        )
        assertFalse(staleReport.isUsable)
        assertTrue(staleReport.hasStaleCandles)

        // 2. Extreme spike bar (>6x median range $3 and >$8)
        val spikeBars = normalBars.dropLast(1) + Candle(normalBars.last().timestampMs, 3202.0, 3240.0, 3201.0, 3238.0, 900.0)
        val spikeReport = MarketGuards.evaluateDataQuality(
            candlesM15 = spikeBars,
            m5Source = FeedSource.YAHOO_GCF, m15Source = FeedSource.YAHOO_GCF, h1Source = FeedSource.YAHOO_GCF,
            quote = null, nowMs = liveNowMs, session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false, ntpDriftMs = 0L, hasClockSync = true
        )
        assertFalse(spikeReport.isUsable)
        assertTrue(spikeReport.hasSpikeBar)

        // 3. Intraday missing candle gap (60m hole)
        val gapBars = normalBars.take(6) + normalBars.drop(6).map { it.copy(timestampMs = it.timestampMs + 60L * 60_000L) }
        val gapReport = MarketGuards.evaluateDataQuality(
            candlesM15 = gapBars,
            m5Source = FeedSource.YAHOO_GCF, m15Source = FeedSource.YAHOO_GCF, h1Source = FeedSource.YAHOO_GCF,
            quote = null, nowMs = gapBars.last().timestampMs + barMs + 60_000L, session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false, ntpDriftMs = 0L, hasClockSync = true
        )
        assertFalse(gapReport.isUsable)
        assertTrue(gapReport.hasIntradayGap)

        // 4. Duplicate timestamps
        val dupBars = normalBars + normalBars.last()
        val dupReport = MarketGuards.evaluateDataQuality(
            candlesM15 = dupBars,
            m5Source = FeedSource.YAHOO_GCF, m15Source = FeedSource.YAHOO_GCF, h1Source = FeedSource.YAHOO_GCF,
            quote = null, nowMs = liveNowMs, session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false, ntpDriftMs = 0L, hasClockSync = true
        )
        assertFalse(dupReport.isUsable)
        assertTrue(dupReport.hasDuplicateBars)

        // 5. Cross-source OHLCV mismatch (M5 PAXG vs M15 GC=F)
        val mismatchReport = MarketGuards.evaluateDataQuality(
            candlesM15 = normalBars,
            m5Source = FeedSource.BINANCE_PAXG, m15Source = FeedSource.YAHOO_GCF, h1Source = FeedSource.YAHOO_GCF,
            quote = null, nowMs = liveNowMs, session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false, ntpDriftMs = 0L, hasClockSync = true
        )
        assertFalse(mismatchReport.isUsable)
        assertTrue(mismatchReport.hasSourceMismatch)
    }

    @Test
    fun alignTimeframeForSource_neverAppliesGcfOffsetToPaxg() {
        val spotQuote = LiveQuote(
            bid = 3000.0, ask = 3000.3, mid = 3000.15, spreadPrice = 0.3,
            quoteTimestampMs = 1_700_000_000_000L, receivedAtMs = 1_700_000_000_000L,
            source = FeedSource.SWISSQUOTE_BBO
        )
        val paxgM5 = listOf(
            Candle(1_700_000_000_000L, 2999.0, 3001.0, 2998.0, 3000.0, 50.0)
        )
        val aligned = BasisCalibrator.alignTimeframeForSource(
            candles = paxgM5,
            timeframeSource = FeedSource.BINANCE_PAXG,
            anchorSource = FeedSource.YAHOO_GCF,
            anchorOffsetUsd = -35.0,
            anchorWasSkippedAnomaly = false,
            spotQuote = spotQuote
        )
        // Must NOT drop to 2965.0 using GC=F offset!
        assertEquals(3000.15, aligned.last().close, 0.25)
    }

    @Test
    fun badTickFilter_tracksSourceSwitch() {
        val filter = BadTickFilter()
        val sq = LiveQuote(3000.0, 3000.3, quoteTimestampMs = 1000L, receivedAtMs = 1000L, source = FeedSource.SWISSQUOTE_BBO)
        val paxg = LiveQuote(3002.0, 3002.5, quoteTimestampMs = 2000L, receivedAtMs = 2000L, source = FeedSource.BINANCE_PAXG)
        assertTrue(filter.evaluate(sq, null, 3.0))
        assertFalse(filter.lastSourceSwitched)
        assertTrue(filter.evaluate(paxg, sq, 3.0))
        assertTrue("Perpindahan sumber SQ -> PAXG harus terdeteksi", filter.lastSourceSwitched)
    }

    @Test
    fun measureBrokerComparison_detectsBasisAndBarLag() {
        val barMs = 15L * 60_000L
        val baseTs = 1_747_227_200_000L
        val wave = listOf(0.0, 3.0, 7.0, 4.0, 9.0, 12.0, 6.0, 2.0, 8.0, 15.0, 11.0, 5.0, 9.0, 14.0, 10.0)
        // Broker price is spot (~25 USD below GC=F) and leads proxy by 1 bar
        val broker = wave.mapIndexed { i, w ->
            Candle(baseTs + i * barMs, 3000.0 + w, 3002.0 + w, 2998.0 + w, 3000.0 + w, 100.0)
        }
        val proxy = (0 until wave.size).map { i ->
            val src = wave[(i - 1).coerceAtLeast(0)]
            Candle(baseTs + i * barMs, 3025.0 + src, 3027.0 + src, 3023.0 + src, 3025.0 + src, 100.0)
        }
        val cmp = BasisCalibrator.measureBrokerComparison(proxy, broker, maxLagBars = 3, barDurationMs = barMs)
        requireNotNull(cmp)
        assertEquals("Lag 1 bar (proxy terlambat 15 mnt)", -1, cmp.bestLagBars)
        assertEquals(-25.0, cmp.medianBasisUsd, 0.5)
        assertTrue(cmp.p95AbsDiffUsd <= 26.0)
    }
}
