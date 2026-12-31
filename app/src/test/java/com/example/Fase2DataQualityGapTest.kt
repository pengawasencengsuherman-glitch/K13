package com.example

import com.example.core.BasisCalibrator
import com.example.core.Candle
import com.example.core.FeedSource
import com.example.core.LiveQuote
import com.example.core.MarketGuards
import com.example.core.MarketSession
import com.example.data.FreeMarketClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Calendar
import java.util.TimeZone

/**
 * Fase 2 (Data Harga) RED -> GREEN regression tests for verified gaps
 * discovered during live-readiness audit.
 */
@RunWith(RobolectricTestRunner::class)
class Fase2DataQualityGapTest {

    private val barMs = 15L * 60_000L
    // Wed 2025-05-14 13:00 UTC (09:00 EDT)
    private val baseOpen = 1_747_227_200_000L

    private fun buildNormalM15Bars(count: Int = 12): List<Candle> = (0 until count).map { i ->
        Candle(
            timestampMs = baseOpen + i * barMs,
            open = 3200.0 + i * 0.2,
            high = 3202.0 + i * 0.2,
            low = 3199.0 + i * 0.2,
            close = 3200.5 + i * 0.2,
            volume = 100.0
        )
    }

    @Test
    fun alignToSpot_rejectsNonFiniteAndNonPositiveLastClose() {
        val spotQuote = LiveQuote(
            bid = 3000.0,
            ask = 3000.3,
            mid = 3000.15,
            spreadPrice = 0.3,
            quoteTimestampMs = baseOpen,
            receivedAtMs = baseOpen,
            source = FeedSource.SWISSQUOTE_BBO,
            hasServerTimestamp = true
        )

        val nanLastBars = listOf(
            Candle(baseOpen, 3000.0, 3002.0, 2999.0, 3000.0, 100.0),
            Candle(baseOpen + barMs, 3000.0, 3002.0, 2999.0, Double.NaN, 100.0)
        )
        val nanRes = BasisCalibrator.alignToSpot(nanLastBars, spotQuote)
        assertTrue("last.close NaN wajib ditandai anomali", nanRes.wasSkippedAnomaly)
        assertFalse("Kalibrasi tidak boleh diterapkan saat last.close NaN", nanRes.wasApplied)
        assertTrue("Candle valid sebelumnya tidak boleh teracuni NaN", nanRes.candles.first().close.isFinite())
        assertEquals(3000.0, nanRes.candles.first().close, 1e-6)

        val zeroLastBars = listOf(
            Candle(baseOpen, 3000.0, 3002.0, 2999.0, 3000.0, 100.0),
            Candle(baseOpen + barMs, 0.0, 0.0, 0.0, 0.0, 100.0)
        )
        val zeroRes = BasisCalibrator.alignToSpot(zeroLastBars, spotQuote)
        assertTrue("last.close <= 0 wajib ditandai anomali", zeroRes.wasSkippedAnomaly)
        assertFalse(zeroRes.wasApplied)
        assertEquals(3000.0, zeroRes.candles.first().close, 1e-6)

        val nanSpot = spotQuote.copy(mid = Double.NaN)
        val nanSpotRes = BasisCalibrator.alignToSpot(buildNormalM15Bars(3), nanSpot)
        assertTrue("spotQuote.mid NaN wajib ditandai anomali", nanSpotRes.wasSkippedAnomaly)
        assertFalse(nanSpotRes.wasApplied)
        assertTrue(nanSpotRes.candles.last().close.isFinite())
    }

    @Test
    fun parseSwissquoteBbo_missingOrInvalidTimestamp_setsHasServerTimestampFalse() {
        val client = FreeMarketClient()
        val missingTsJson = """
            [{"spreadProfilePrices":[{"spreadProfile":"prime","bid":3000.10,"ask":3000.40}]}]
        """.trimIndent()
        val parsedMissing = client.parseSwissquoteBbo(missingTsJson, latencyMs = 100L)
        requireNotNull(parsedMissing)
        assertFalse(
            "Respons tanpa field ts tidak boleh mengklaim hasServerTimestamp=true",
            parsedMissing.hasServerTimestamp
        )

        val invalidTsJson = """
            [{"ts":"not-a-number","spreadProfilePrices":[{"spreadProfile":"prime","bid":3000.10,"ask":3000.40}]}]
        """.trimIndent()
        val parsedInvalid = client.parseSwissquoteBbo(invalidTsJson, latencyMs = 100L)
        requireNotNull(parsedInvalid)
        assertFalse(
            "Respons dengan ts tidak valid tidak boleh mengklaim hasServerTimestamp=true",
            parsedInvalid.hasServerTimestamp
        )
    }

    @Test
    fun evaluateDataQuality_blocksFutureCandleTimestamp() {
        val bars = buildNormalM15Bars(12)
        val lastCloseMs = bars.last().timestampMs + barMs
        // Feed claims candle closed 2 hours in the future relative to nowMs
        val skewedNowMs = lastCloseMs - 2L * 60L * 60_000L
        val report = MarketGuards.evaluateDataQuality(
            candlesM15 = bars,
            m5Source = FeedSource.YAHOO_GCF,
            m15Source = FeedSource.YAHOO_GCF,
            h1Source = FeedSource.YAHOO_GCF,
            quote = null,
            nowMs = skewedNowMs,
            session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false,
            ntpDriftMs = 0L,
            hasClockSync = true
        )
        assertFalse("Candle masa depan wajib memblokir data quality", report.isUsable)
        assertTrue("Candle masa depan harus menandai hasStaleCandles", report.hasStaleCandles)
    }

    @Test
    fun evaluateDataQuality_blocksRecentSpikeWithinLastThreeBars() {
        val baseBars = buildNormalM15Bars(12)
        val spikeIdx = baseBars.size - 2
        val spikeBars = baseBars.mapIndexed { idx, c ->
            if (idx == spikeIdx) {
                // $38 range (>6x median $3 and >$8), followed by a normal candle
                c.copy(high = c.open + 38.0, low = c.open, close = c.open + 2.0, volume = 900.0)
            } else c
        }
        val lastCloseMs = spikeBars.last().timestampMs + barMs
        val report = MarketGuards.evaluateDataQuality(
            candlesM15 = spikeBars,
            m5Source = FeedSource.YAHOO_GCF,
            m15Source = FeedSource.YAHOO_GCF,
            h1Source = FeedSource.YAHOO_GCF,
            quote = null,
            nowMs = lastCloseMs + 2L * 60_000L,
            session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false,
            ntpDriftMs = 0L,
            hasClockSync = true
        )
        assertFalse("Spike 1 bar sebelumnya wajib masih memblokir entry", report.isUsable)
        assertTrue("hasSpikeBar harus true untuk spike pada 3 bar terakhir", report.hasSpikeBar)
    }

    @Test
    fun computeYahooDailyChangePct_uses17EtTradingDayRollover() {
        val client = FreeMarketClient()
        val nyTz = TimeZone.getTimeZone("America/New_York")
        val preRolloverTs = Calendar.getInstance(nyTz).apply {
            set(2026, Calendar.JUNE, 9, 16, 45, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val postRollover18Ts = Calendar.getInstance(nyTz).apply {
            set(2026, Calendar.JUNE, 9, 18, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val postRollover22Ts = Calendar.getInstance(nyTz).apply {
            set(2026, Calendar.JUNE, 9, 22, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val candles = listOf(
            Candle(preRolloverTs - barMs, 99.0, 99.5, 98.5, 99.2, 10.0),
            Candle(preRolloverTs, 99.2, 100.5, 99.0, 100.0, 10.0), // prev NY trading day close (before 17:00 ET)
            Candle(postRollover18Ts, 100.2, 101.5, 100.0, 101.0, 10.0), // new NY trading day
            Candle(postRollover22Ts, 101.0, 103.5, 100.8, 103.0, 10.0)
        )
        val metaNoPrev = JSONObject()
        val pct = client.computeYahooDailyChangePct(103.0, metaNoPrev, candles)
        assertEquals(
            "Setelah 17:00 ET, close acuan harus dari 16:45 ET (100.0) sehingga perubahan +3.0%",
            3.0,
            pct,
            1e-6
        )
    }

    @Test
    fun evaluateDataQuality_blocksCorruptOrStaleSecondaryTimeframes() {
        val m15Bars = buildNormalM15Bars(12)
        val liveNowMs = m15Bars.last().timestampMs + barMs + 2L * 60_000L
        val h1Ms = 60L * 60_000L
        val m5Ms = 5L * 60_000L

        val freshH1 = (0 until 6).map { i ->
            Candle(liveNowMs - (6 - i) * h1Ms, 3200.0, 3205.0, 3198.0, 3202.0, 400.0)
        }
        val freshM5 = (0 until 6).map { i ->
            Candle(liveNowMs - (6 - i) * m5Ms, 3201.0, 3203.0, 3200.0, 3202.0, 40.0)
        }
        val ok = MarketGuards.evaluateDataQuality(
            candlesM15 = m15Bars,
            m5Source = FeedSource.YAHOO_GCF,
            m15Source = FeedSource.YAHOO_GCF,
            h1Source = FeedSource.YAHOO_GCF,
            quote = null,
            nowMs = liveNowMs,
            session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false,
            ntpDriftMs = 0L,
            hasClockSync = true,
            candlesH1 = freshH1,
            candlesM5 = freshM5
        )
        assertTrue("Data M5/M15/H1 bersih harus layak: ${ok.blockingReasons}", ok.isUsable)

        val staleH1 = freshH1.map { it.copy(timestampMs = it.timestampMs - 4L * h1Ms) }
        val staleH1Report = MarketGuards.evaluateDataQuality(
            candlesM15 = m15Bars,
            m5Source = FeedSource.YAHOO_GCF,
            m15Source = FeedSource.YAHOO_GCF,
            h1Source = FeedSource.YAHOO_GCF,
            quote = null,
            nowMs = liveNowMs,
            session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false,
            ntpDriftMs = 0L,
            hasClockSync = true,
            candlesH1 = staleH1,
            candlesM5 = freshM5
        )
        assertFalse("H1 basi >180 mnt harus memblokir entry", staleH1Report.isUsable)
        assertTrue(staleH1Report.hasStaleCandles)

        val corruptM5 = freshM5.dropLast(1) + freshM5.last().copy(high = 3190.0, low = 3205.0)
        val corruptM5Report = MarketGuards.evaluateDataQuality(
            candlesM15 = m15Bars,
            m5Source = FeedSource.YAHOO_GCF,
            m15Source = FeedSource.YAHOO_GCF,
            h1Source = FeedSource.YAHOO_GCF,
            quote = null,
            nowMs = liveNowMs,
            session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false,
            ntpDriftMs = 0L,
            hasClockSync = true,
            candlesH1 = freshH1,
            candlesM5 = corruptM5
        )
        assertFalse("M5 korup (high < low) harus memblokir entry", corruptM5Report.isUsable)
        assertTrue(corruptM5Report.hasSpikeBar)

        val dupH1 = freshH1 + freshH1.last()
        val dupH1Report = MarketGuards.evaluateDataQuality(
            candlesM15 = m15Bars,
            m5Source = FeedSource.YAHOO_GCF,
            m15Source = FeedSource.YAHOO_GCF,
            h1Source = FeedSource.YAHOO_GCF,
            quote = null,
            nowMs = liveNowMs,
            session = MarketSession.LDN_NY_OVERLAP,
            basisAnomalySkipped = false,
            ntpDriftMs = 0L,
            hasClockSync = true,
            candlesH1 = dupH1,
            candlesM5 = freshM5
        )
        assertFalse("H1 duplikat harus memblokir entry", dupH1Report.isUsable)
        assertTrue(dupH1Report.hasDuplicateBars)
    }

    @Test
    fun shouldMergeWarmupCache_rejectsMixedFeedSources() {
        assertTrue(BasisCalibrator.shouldMergeWarmupCache(FeedSource.YAHOO_GCF, FeedSource.YAHOO_GCF))
        assertTrue(BasisCalibrator.shouldMergeWarmupCache(FeedSource.BINANCE_PAXG, FeedSource.BINANCE_PAXG))
        assertFalse(BasisCalibrator.shouldMergeWarmupCache(FeedSource.YAHOO_GCF, FeedSource.BINANCE_PAXG))
        assertFalse(BasisCalibrator.shouldMergeWarmupCache(FeedSource.BINANCE_PAXG, FeedSource.YAHOO_GCF))
    }
}
