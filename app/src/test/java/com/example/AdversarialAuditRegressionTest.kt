package com.example

import com.example.core.ApexDirection
import com.example.core.BadTickFilter
import com.example.core.BasisCalibrator
import com.example.core.BocpdHawkesEngine
import com.example.core.Candle
import com.example.core.FeedSource
import com.example.core.H1CoreEngine
import com.example.core.H1RegimeGate
import com.example.core.Indicators
import com.example.core.LiveQuote
import com.example.core.MarketGuards
import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.MarketSessionClock
import com.example.core.OrthogonalQuantEngines
import com.example.core.PlaybookType
import com.example.core.QuantTournamentEngine
import com.example.core.RuntimeStateCodec
import com.example.core.SignalAutoResolver
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.SmtDivergenceState
import com.example.core.StressTier
import com.example.core.SystemState
import com.example.core.TradingSignal
import com.example.core.ZfCoreEngine
import com.example.data.ZuhriRepositoryHelpers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/**
 * Adversarial regression tests verifying fail-closed invariants introduced during
 * the forensic live-readiness audit.
 */
@RunWith(RobolectricTestRunner::class)
class AdversarialAuditRegressionTest {

    private val m15Ms = 15L * 60_000L

    private fun validCandles(count: Int, startMs: Long = 1_766_400_000_000L, stepMs: Long = m15Ms): List<Candle> {
        return List(count) { i ->
            val base = 3600.0 + i * 0.4
            Candle(startMs + i * stepMs, base, base + 2.0, base - 1.5, base + 0.5, 100.0)
        }
    }

    private fun activeSignal(
        entry: Double = 3600.0,
        sl: Double = 3590.0,
        tp1: Double = 3620.0,
        tsMs: Long = 1_766_400_000_000L
    ): TradingSignal = TradingSignal(
        idempotencyKey = "ADV-1",
        timestampMs = tsMs,
        expiresAtMs = tsMs + 90L * 60_000L,
        playbook = PlaybookType.A_TREND,
        direction = SignalDirection.BUY,
        entryPrice = entry,
        stopLoss = sl,
        tp1Price = tp1,
        tp2Price = tp1 + 10.0,
        netRr = 1.9,
        grossRr = 2.0,
        suggestedLots = 0.01,
        riskPctUsed = 0.5,
        atrM15 = 4.0,
        spreadAtSignal = 0.25,
        sRawAtSignal = 0.3,
        sNormAtSignal = 0.2,
        regime = MarketRegime.TRENDING,
        session = MarketSession.LDN_NY_OVERLAP,
        htfBias = "BULLISH",
        smtState = SmtDivergenceState.NONE,
        status = SignalStatus.ACTIVE,
        rationale = "adv"
    )

    @Test
    fun closedBarsOnly_dropsFutureAndTrailingUnclosedBars() {
        val nowMs = 1_766_400_000_000L
        val candles = listOf(
            Candle(nowMs - 2 * m15Ms, 3600.0, 3602.0, 3599.0, 3601.0, 100.0),
            Candle(nowMs - m15Ms, 3601.0, 3603.0, 3600.0, 3602.0, 100.0),
            Candle(nowMs - 1_000L, 3602.0, 3604.0, 3601.0, 3603.0, 100.0), // forming
            Candle(nowMs + 60_000L, 3603.0, 3605.0, 3602.0, 3604.0, 100.0) // future
        )
        val closed = BasisCalibrator.closedBarsOnly(candles, m15Ms, nowMs)
        assertEquals(2, closed.size)
        assertEquals(nowMs - m15Ms, closed.last().timestampMs)
    }

    @Test
    fun nyDayKey_rollsExactlyAt1700EtAcrossDstTransitions() {
        val ny = TimeZone.getTimeZone("America/New_York")
        // Spring forward DST Sunday: 2026-03-08 16:59 EDT vs 17:00 EDT
        val preRollSpring = Calendar.getInstance(ny).apply {
            set(2026, Calendar.MARCH, 8, 16, 59, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val atRollSpring = Calendar.getInstance(ny).apply {
            set(2026, Calendar.MARCH, 8, 17, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals("2026-03-08", MarketSessionClock.nyDayKey(preRollSpring))
        assertEquals("2026-03-09", MarketSessionClock.nyDayKey(atRollSpring))

        // Fall back DST Sunday: 2026-11-01 16:59 EST vs 17:00 EST
        val preRollFall = Calendar.getInstance(ny).apply {
            set(2026, Calendar.NOVEMBER, 1, 16, 59, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val atRollFall = Calendar.getInstance(ny).apply {
            set(2026, Calendar.NOVEMBER, 1, 17, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals("2026-11-01", MarketSessionClock.nyDayKey(preRollFall))
        assertEquals("2026-11-02", MarketSessionClock.nyDayKey(atRollFall))
    }

    @Test
    fun marketGuards_overextensionAndPullbackZoneFailClosedOnNan() {
        val bars = validCandles(30)
        val ext = MarketGuards.checkOverextension(bars, 3610.0, ApexDirection.BUY, Double.NaN)
        assertTrue(ext.isOverextended)

        val zone = MarketGuards.buildPullbackZone(SignalDirection.BUY, 3600.0, 3590.0, Double.NaN)
        assertTrue(zone.zoneLow.isFinite())
        assertTrue(zone.zoneHigh.isFinite())
    }

    @Test
    fun marketGuards_dataQualityDetectsWickCorruptionNegativeVolAndFutureQuote() {
        val nowMs = 1_766_400_000_000L
        val good = validCandles(20, startMs = nowMs - 20 * m15Ms).toMutableList()
        good[good.lastIndex] = Candle(nowMs - m15Ms, 3610.0, 3605.0, 3600.0, 3604.0, 50.0) // high < open
        val wickReport = MarketGuards.evaluateDataQuality(
            candlesM15 = good,
            m5Source = FeedSource.SWISSQUOTE_BBO,
            m15Source = FeedSource.SWISSQUOTE_BBO,
            h1Source = FeedSource.SWISSQUOTE_BBO,
            quote = LiveQuote(3604.0, 3604.2, quoteTimestampMs = nowMs, receivedAtMs = nowMs, source = FeedSource.SWISSQUOTE_BBO),
            nowMs = nowMs,
            session = MarketSession.LONDON_KILLZONE,
            basisAnomalySkipped = false
        )
        assertFalse(wickReport.isUsable)

        val negVol = validCandles(20, startMs = nowMs - 20 * m15Ms).toMutableList()
        negVol[negVol.lastIndex] = Candle(nowMs - m15Ms, 3610.0, 3612.0, 3608.0, 3611.0, -5.0)
        val volReport = MarketGuards.evaluateDataQuality(
            candlesM15 = negVol,
            m5Source = FeedSource.SWISSQUOTE_BBO,
            m15Source = FeedSource.SWISSQUOTE_BBO,
            h1Source = FeedSource.SWISSQUOTE_BBO,
            quote = LiveQuote(3611.0, 3611.2, quoteTimestampMs = nowMs, receivedAtMs = nowMs, source = FeedSource.SWISSQUOTE_BBO),
            nowMs = nowMs,
            session = MarketSession.LONDON_KILLZONE,
            basisAnomalySkipped = false
        )
        assertFalse(volReport.isUsable)

        val futureQuote = LiveQuote(
            bid = 3611.0,
            ask = 3611.2,
            quoteTimestampMs = nowMs + 60_000L,
            receivedAtMs = nowMs,
            source = FeedSource.SWISSQUOTE_BBO,
            hasServerTimestamp = true
        )
        val futureReport = MarketGuards.evaluateDataQuality(
            candlesM15 = validCandles(20, startMs = nowMs - 20 * m15Ms),
            m5Source = FeedSource.SWISSQUOTE_BBO,
            m15Source = FeedSource.SWISSQUOTE_BBO,
            h1Source = FeedSource.SWISSQUOTE_BBO,
            quote = futureQuote,
            nowMs = nowMs,
            session = MarketSession.LONDON_KILLZONE,
            basisAnomalySkipped = false
        )
        assertFalse(futureReport.isUsable)
    }

    @Test
    fun marketGuards_globalAlertSafetyBlocksNanAtrAndFutureClockSkew() {
        val nanAtr = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = null,
            spreadPrice = 0.25,
            atrM5 = Double.NaN,
            systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL
        )
        assertFalse(nanAtr.isSafeForConfluenceAlert)

        val futureTick = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = null,
            spreadPrice = 0.25,
            atrM5 = 2.0,
            systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL,
            staleTickSec = -30.0
        )
        assertFalse(futureTick.isSafeForConfluenceAlert)
    }

    @Test
    fun zfCoreEngine_stressAndGateFailClosedOnNanAndNegativeInputs() {
        val stress = ZfCoreEngine.computeStressMetrics(
            pMarket = 3600.0,
            pAnchor = 3599.0,
            atrSetup = Double.NaN,
            vTick = 100.0,
            vMedianSameHour = 100.0,
            sRawHistory = List(20) { 0.5 },
            recentSRawSeries = listOf(0.5, Double.NaN, 0.4)
        )
        assertEquals(StressTier.FRACTURE, stress.tier)
        assertTrue(stress.stressImpulse.isFinite())

        val gate = ZfCoreEngine.evaluateExecutionGate(
            spreadPrice = -0.1,
            atrM5 = 2.0,
            medianSpreadSameHour = 0.25,
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = Double.NaN,
            staleTickSec = -15.0,
            ntpDriftMs = 0L,
            stress = stress,
            isWarmup = true
        )
        assertFalse(gate.passed)
        assertFalse(gate.items.first { it.id == "stress_p95" }.passed)
        assertFalse(gate.items.first { it.id == "stale_tick" }.passed)
        assertFalse(gate.items.first { it.id == "spread_atr" }.passed)
        assertEquals("TIDAK VALID", gate.items.first { it.id == "news_tier1" }.valueText)
    }

    @Test
    fun h1CoreEngine_passesCausalGateAtRejectsNanInputs() {
        assertFalse(
            H1CoreEngine.passesCausalGateAt(
                adx14 = 30.0,
                er20 = 0.5,
                close = 3600.0,
                ema50 = 3590.0,
                emaMacro = 3580.0,
                emaMacroSlopeDown = false,
                directionInt = 1,
                slDistanceUsd = Double.NaN,
                cost1xUsd = 0.5
            )
        )
        val warmupMetrics = H1RegimeGate.computeMetrics(emptyList(), Double.NaN, 10.0)
        assertFalse(warmupMetrics.passesCost2xStress)
    }

    @Test
    fun signalAutoResolver_rejectsNanSlAndFutureOrStaleQuotes() {
        val nowMs = 1_766_400_000_000L
        assertNull(SignalAutoResolver.evaluateSignal(activeSignal(sl = Double.NaN), null, emptyList(), nowMs, false))

        val sig = activeSignal(tsMs = nowMs - 60_000L)
        val staleReceived = LiveQuote(
            bid = 3580.0,
            ask = 3580.2,
            quoteTimestampMs = nowMs,
            receivedAtMs = 0L,
            source = FeedSource.SWISSQUOTE_BBO
        )
        assertNull(SignalAutoResolver.evaluateSignal(sig, staleReceived, emptyList(), nowMs, false))

        val futureQuote = LiveQuote(
            bid = 3580.0,
            ask = 3580.2,
            quoteTimestampMs = nowMs + 60_000L,
            receivedAtMs = nowMs,
            source = FeedSource.SWISSQUOTE_BBO,
            hasServerTimestamp = true
        )
        assertNull(SignalAutoResolver.evaluateSignal(sig, futureQuote, emptyList(), nowMs, false))
    }

    @Test
    fun badTickFilter_handlesNanAtrAndAbsurdMidPrice() {
        val filter = BadTickFilter()
        val prev = LiveQuote(3600.0, 3600.2, quoteTimestampMs = 1_000L, receivedAtMs = 1_000L, source = FeedSource.SWISSQUOTE_BBO)
        val next = LiveQuote(3601.0, 3601.2, quoteTimestampMs = 2_000L, receivedAtMs = 2_000L, source = FeedSource.SWISSQUOTE_BBO)
        assertTrue(filter.evaluate(next, prev, Double.NaN))

        val absurd = LiveQuote(99_999.0, 100_000.0, quoteTimestampMs = 3_000L, receivedAtMs = 3_000L, source = FeedSource.SWISSQUOTE_BBO)
        assertFalse(filter.evaluate(absurd, next, 2.0))
    }

    @Test
    fun runtimeStateCodec_dropsInvalidDirectionalShadowGeometry() {
        val raw = """
            {
              "shadows": [
                {"key":"BAD-BUY","dir":"BUY","entry":3600.0,"sl":3610.0,"tp1":3590.0,"be":false,"openedAt":1000,"engines":["STRAT-X"]},
                {"key":"OK-BUY","dir":"BUY","entry":3600.0,"sl":3590.0,"tp1":3620.0,"be":false,"openedAt":1000,"engines":["STRAT-X"]}
              ],
              "soloShadows": [
                {"key":"STRAT-X","dir":"SELL","entry":3600.0,"sl":3590.0,"tp1":3620.0,"be":false,"openedAt":1000,"engines":["STRAT-X"]}
              ]
            }
        """.trimIndent()
        val decoded = RuntimeStateCodec.decode(raw)
        assertEquals(1, decoded.activeShadows.size)
        assertEquals("OK-BUY", decoded.activeShadows.first().key)
        assertTrue(decoded.activeSoloShadows.isEmpty())
    }

    @Test
    fun enginesAndHelpers_failClosedOnCorruptOhlc() {
        val nowMs = 1_766_400_000_000L
        val corrupt = validCandles(70, startMs = nowMs - 70 * m15Ms).toMutableList()
        corrupt[35] = Candle(corrupt[35].timestampMs, Double.NaN, 3610.0, 3600.0, 3605.0, 100.0)

        val bocpd = BocpdHawkesEngine.evaluateLatest(corrupt, spreadUsd = Double.NaN)
        assertTrue(bocpd.entryPrice.isFinite() && bocpd.stopLoss.isFinite())

        val tournament = QuantTournamentEngine.evaluateAllLatest(corrupt, spreadUsd = Double.NaN)
        assertEquals(11, tournament.size)
        assertTrue(tournament.all { it.entryPrice.isFinite() && it.stopLoss.isFinite() })

        val orth = OrthogonalQuantEngines.evaluateLatest(corrupt, spreadUsd = Double.NaN)
        assertTrue(orth.all { it.entryPrice.isFinite() && it.stopLoss.isFinite() })

        val adx = Indicators.wilderAdx(corrupt, 14)
        assertTrue(adx.isFinite())

        // Verify readCandlesJson drops wick-corrupt and negative-volume candles
        val tmp = File.createTempFile("adv_candles_", ".json")
        try {
            tmp.writeText(
                """
                [
                  [1000, 3600.0, 3605.0, 3595.0, 3602.0, 50.0],
                  [2000, 3600.0, 3599.0, 3595.0, 3602.0, 50.0],
                  [3000, 3600.0, 3605.0, 3595.0, 3602.0, -1.0]
                ]
                """.trimIndent()
            )
            val loaded = ZuhriRepositoryHelpers.readCandlesJson(tmp)
            assertEquals(1, loaded.size)
            assertEquals(1000L, loaded.first().timestampMs)
        } finally {
            tmp.delete()
        }
    }
}
