package com.example

import com.example.core.ApexDirection
import com.example.core.BacktestEngine
import com.example.core.BasisCalibrator
import com.example.core.Candle
import com.example.core.EconomicEvent
import com.example.core.EngineConfig
import com.example.core.FeedSource
import com.example.core.LiveQuote
import com.example.core.MarketGuards
import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.OrthogonalEngineSignal
import com.example.core.OrthogonalQuantEngines
import com.example.core.PlaybookType
import com.example.core.RecapPeriod
import com.example.core.SignalAutoResolver
import com.example.core.SignalDirection
import com.example.core.SignalRecapCalculator
import com.example.core.SignalStatus
import com.example.core.SmtDivergenceState
import com.example.core.StressMetrics
import com.example.core.StressTier
import com.example.core.SystemState
import com.example.core.TradingSignal
import com.example.core.ZfCoreEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression test suite for FASE 1 live-readiness audit findings.
 * Written to FAIL before fixes (RED) and PASS after fixes (GREEN).
 */
class Fase1AuditRegressionTest {

    private val barMs = 15L * 60_000L

    private fun sampleSignal(
        id: String = "SIG-F1-1",
        tsMs: Long = 1_766_400_000_000L, // aligned cleanly inside an M15 bar
        dir: SignalDirection = SignalDirection.BUY,
        entry: Double = 3600.0,
        sl: Double = 3590.0,
        tp1: Double = 3618.0,
        spread: Double = 0.25,
        status: SignalStatus = SignalStatus.ACTIVE
    ): TradingSignal = TradingSignal(
        idempotencyKey = id,
        timestampMs = tsMs,
        expiresAtMs = tsMs + 90L * 60_000L,
        playbook = PlaybookType.A_TREND,
        direction = dir,
        entryPrice = entry,
        stopLoss = sl,
        tp1Price = tp1,
        tp2Price = if (dir == SignalDirection.BUY) entry + 30.0 else entry - 30.0,
        netRr = 1.75,
        grossRr = 1.80,
        suggestedLots = 0.05,
        riskPctUsed = 0.50,
        atrM15 = 5.0,
        spreadAtSignal = spread,
        sRawAtSignal = 0.4,
        sNormAtSignal = 0.3,
        regime = MarketRegime.TRENDING,
        session = MarketSession.LDN_NY_OVERLAP,
        htfBias = "BULLISH",
        smtState = SmtDivergenceState.NONE,
        status = status,
        rationale = "Fase 1 regression"
    )

    @Test
    fun item01_closedBarsOnly_drops99PercentAndKeeps100Percent() {
        val candles = listOf(
            Candle(0L, 3600.0, 3602.0, 3599.0, 3601.0, 100.0),
            Candle(barMs, 3601.0, 3603.0, 3600.0, 3602.0, 100.0),
            Candle(barMs * 2L, 3602.0, 3604.0, 3601.0, 3603.0, 100.0)
        )
        assertEquals(2, BasisCalibrator.closedBarsOnly(candles, barMs, barMs * 2L + barMs - 1L).size)
        assertEquals(3, BasisCalibrator.closedBarsOnly(candles, barMs, barMs * 3L).size)
    }

    @Test
    fun item02_computeCoreV2Plan_lotSizingMustReflectSpread() {
        val ts = 1_766_400_000_000L
        val v2 = listOf(
            OrthogonalEngineSignal(
                engineName = OrthogonalQuantEngines.NAME_STRAT_X,
                tactic = "STRUCT",
                timestampMs = ts,
                direction = ApexDirection.BUY,
                entryPrice = 3600.0,
                stopLoss = 3596.0, // $4 SL so spread meaningfully changes lot size
                tp1Price = 3610.0,
                tp2Price = 3616.0,
                riskUsd = 4.0,
                netRr = 2.0,
                readout = "test",
                isActionable = true
            )
        )
        val cfg = EngineConfig(
            equityUsd = 20_000.0,
            baseRiskPct = 1.0,
            slippageBufferUsd = 0.20,
            contractSizeOz = 100.0,
            commissionRtPerLot = 7.0,
            lotStep = 0.01,
            minLot = 0.01
        )
        val tight = BasisCalibrator.computeCoreV2Plan(
            v2Signals = v2,
            quote = LiveQuote(3599.9, 3600.1, 3600.0, 0.20, ts, ts, FeedSource.SWISSQUOTE_BBO),
            spreadCostUsd = 0.20,
            atrM15 = 4.0,
            config = cfg
        )
        val wide = BasisCalibrator.computeCoreV2Plan(
            v2Signals = v2,
            quote = LiveQuote(3598.5, 3601.5, 3600.0, 3.00, ts, ts, FeedSource.SWISSQUOTE_BBO),
            spreadCostUsd = 3.00,
            atrM15 = 4.0,
            config = cfg
        )
        assertNotNull(tight?.safeLots)
        assertNotNull(wide?.safeLots)
        assertTrue(
            "Wider spread ($3.00 vs $0.20) must reduce safeLots (tight=${tight?.safeLots}, wide=${wide?.safeLots})",
            (wide?.safeLots ?: 0.0) < (tight?.safeLots ?: 0.0)
        )
    }

    @Test
    fun item03_signalAutoResolver_noFalseBreakevenBeforeOneRReachedInCandleReplay() {
        val t0 = 1_766_400_000_000L
        val sig = sampleSignal(tsMs = t0, dir = SignalDirection.BUY, entry = 3600.0, sl = 3590.0, tp1 = 3618.0)
        val candles = listOf(
            // Candle 1: dips back to entry (3600.0) BEFORE +1R (3610.0) was ever reached!
            Candle(t0, 3602.0, 3605.0, 3599.5, 3604.0, 100.0),
            // Candle 2: reaches +1R (3610.5)
            Candle(t0 + barMs, 3604.0, 3611.0, 3603.0, 3610.5, 100.0),
            // Candle 3: hits TP1 (3618.5)
            Candle(t0 + barMs * 2L, 3610.5, 3619.0, 3609.0, 3618.5, 100.0)
        )
        val outcome = SignalAutoResolver.evaluateSignal(
            signal = sig,
            quote = null,
            candlesM15AfterSignal = candles,
            nowMs = t0 + barMs * 3L,
            alreadyMovedToBe = true, // pre-armed flag must NOT apply retroactively to candle 1 before +1R
            costPerOzUsd = 0.25
        )
        assertNotNull(outcome)
        assertEquals(
            "Touching entry before +1R must NOT trigger false BREAKEVEN; should reach TP1 = WIN",
            SignalStatus.WIN,
            outcome?.newStatus
        )
    }

    @Test
    fun item05_globalAlertSafety_usesUnifiedNewsWindowMinus20ToPlus30Min() {
        // 25 minutes BEFORE high-impact news must be BLOCKED (previously only -15..15)
        val before25 = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = 25.0,
            spreadPrice = 0.25,
            atrM5 = 2.5,
            systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL
        )
        assertFalse("T-25m before high-impact news must be blocked under unified [-20,+30] window", before25.isSafeForConfluenceAlert)

        // 18 minutes AFTER high-impact news must also be BLOCKED
        val after18 = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = -18.0,
            spreadPrice = 0.25,
            atrM5 = 2.5,
            systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL
        )
        assertFalse("T+18m after high-impact news must be blocked under unified [-20,+30] window", after18.isSafeForConfluenceAlert)
    }

    @Test
    fun item10_signalAutoResolver_includesSignalOpeningCandleOnceClosed() {
        val barStart = 1_766_400_000_000L // exact bar start
        val signalTs = barStart + 5L * 60_000L // fired 5 min into the bar
        val sig = sampleSignal(tsMs = signalTs, dir = SignalDirection.BUY, entry = 3600.0, sl = 3590.0, tp1 = 3618.0)
        val openingBar = Candle(barStart, 3600.0, 3620.0, 3588.0, 3605.0, 100.0) // hits BOTH SL and TP1 intra-bar
        val outcome = SignalAutoResolver.evaluateSignal(
            signal = sig,
            quote = null,
            candlesM15AfterSignal = listOf(openingBar),
            nowMs = barStart + barMs + 1_000L, // bar is closed
            alreadyMovedToBe = false,
            costPerOzUsd = 0.25
        )
        assertNotNull("Closed opening candle must be checked so missed SL/TP touches are caught", outcome)
        assertEquals("Conservative SL-first rule must apply on opening candle", SignalStatus.LOSS, outcome?.newStatus)
        assertTrue(
            "Reason should note opening candle/SL priority, got: ${outcome?.reason}",
            outcome?.reason?.contains("pembukaan", ignoreCase = true) == true
        )
    }

    @Test
    fun item02_calculateSafeLotSize_includesSpreadUsd() {
        val tight = ZfCoreEngine.calculateSafeLotSize(
            equityUsd = 20_000.0,
            riskPct = 1.0,
            entry = 3600.0,
            stopLoss = 3596.0,
            slippageBufferUsd = 0.20,
            contractSizeOz = 100.0,
            commissionRtPerLot = 7.0,
            lotStep = 0.01,
            minLot = 0.01,
            spreadUsd = 0.20
        )
        val wide = ZfCoreEngine.calculateSafeLotSize(
            equityUsd = 20_000.0,
            riskPct = 1.0,
            entry = 3600.0,
            stopLoss = 3596.0,
            slippageBufferUsd = 0.20,
            contractSizeOz = 100.0,
            commissionRtPerLot = 7.0,
            lotStep = 0.01,
            minLot = 0.01,
            spreadUsd = 3.00
        )
        assertTrue(wide.costPerLotUsd > tight.costPerLotUsd)
        assertTrue(wide.safeLots < tight.safeLots)
    }

    @Test
    fun item04_and_item05_calendarFailClosedAndOverlappingNewsChecked() {
        val nowMs = 1_766_400_000_000L
        val emptyRes = MarketGuards.evaluateNewsSafety(emptyList(), 0L, nowMs)
        assertFalse(emptyRes.safe)
        assertEquals(MarketGuards.CalendarStatus.UNKNOWN, emptyRes.status)
        assertTrue(emptyRes.reason?.contains("TIDAK DIKETAHUI") == true)

        val staleEvent = EconomicEvent("NFP", "USD", nowMs + 10L * 60L * 60_000L, "High", "—", "—")
        val staleRes = MarketGuards.evaluateNewsSafety(listOf(staleEvent), nowMs - 7L * 60L * 60_000L, nowMs)
        assertFalse(staleRes.safe)
        assertEquals(MarketGuards.CalendarStatus.STALE, staleRes.status)

        // Two events: earlier event at -19m (after release), second event at +10m (upcoming!)
        val evEarlier = EconomicEvent("CPI Core", "USD", nowMs - 19L * 60_000L, "High", "—", "—")
        val evOverlap = EconomicEvent("FOMC", "USD", nowMs + 10L * 60_000L, "High", "—", "—")
        val multiRes = MarketGuards.evaluateNewsSafety(listOf(evEarlier, evOverlap), nowMs - 1_000L, nowMs)
        assertFalse(multiRes.safe)
        assertEquals("FOMC", multiRes.blockingEvent?.title)

        // Execution gate fails closed when calendar is UNKNOWN
        val gate = ZfCoreEngine.evaluateExecutionGate(
            spreadPrice = 0.25,
            atrM5 = 2.5,
            medianSpreadSameHour = 0.25,
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = null,
            staleTickSec = 1.0,
            ntpDriftMs = 10L,
            stress = StressMetrics(
                zDrift = 0.4, vRatio = 0.5, sRaw = 0.8, sNorm = 0.9,
                stressImpulse = 1.0, p50 = 0.3, p80 = 0.6, p90 = 0.8, p95 = 1.0,
                tier = StressTier.NORMAL, historyCount = 10
            ),
            isWarmup = false,
            calendarStatus = MarketGuards.CalendarStatus.UNKNOWN
        )
        assertFalse(gate.passed)
        assertTrue(gate.blockingReasons.any { it.contains("TIDAK DIKETAHUI") })
    }

    @Test
    fun item06_and_item07_backtestAcceptsM5AndFlagsUnbacktestedEngines() {
        val baseTs = 1_766_400_000_000L
        val m15 = (0 until 70).map { i ->
            val p = 3600.0 + i * 0.8
            Candle(baseTs + i * barMs, p, p + 2.0, p - 1.0, p + 0.6, 100.0)
        }
        val h1 = (0 until 20).map { i ->
            val p = 3600.0 + i * 2.0
            Candle(baseTs + i * 60L * 60_000L, p, p + 4.0, p - 2.0, p + 1.5, 400.0)
        }
        val m5 = (0 until 210).map { i ->
            val p = 3600.0 + i * 0.25
            Candle(baseTs + i * 5L * 60_000L, p, p + 1.0, p - 0.5, p + 0.2, 40.0)
        }
        val report = BacktestEngine.run(candlesM15 = m15, candlesH1 = h1, candlesM5 = m5)
        assertTrue("Backtest with M5 parity slice should evaluate bars", report.barsTested >= 0)
        assertFalse(BacktestEngine.isEngineBacktestVerified("ZF-Core"))
        assertFalse(BacktestEngine.isEngineBacktestVerified("MACRO-X"))
        assertFalse(BacktestEngine.isEngineBacktestVerified("RELVAL-G"))
        assertTrue(BacktestEngine.isEngineBacktestVerified("STRAT-X V2"))
        assertTrue(BacktestEngine.isEngineBacktestVerified("APEX-Q V2"))
        assertTrue(BacktestEngine.isEngineBacktestVerified("BOCPD-H"))
        assertTrue(BacktestEngine.isEngineBacktestVerified("CUSUM-SPRT"))
    }

    @Test
    fun item11_isSignalDeliveryExpired_blocksLateAndDriftedSignals() {
        val ts = 1_766_400_000_000L
        val onTime = MarketGuards.isSignalDeliveryExpired(ts, ts + 15_000L, 3600.0, 3590.0, 3601.0)
        assertFalse(onTime.first)

        val tooLate = MarketGuards.isSignalDeliveryExpired(ts, ts + 65_000L, 3600.0, 3590.0, 3600.5)
        assertTrue(tooLate.first)

        val drifted = MarketGuards.isSignalDeliveryExpired(ts, ts + 10_000L, 3600.0, 3590.0, 3602.5) // 0.25R drift
        assertTrue(drifted.first)
    }

    @Test
    fun item13_signalRecapCalculator_flagsLegacyBreakevenRecords() {
        val legacyBe = sampleSignal(
            id = "OLD-BE",
            tsMs = SignalRecapCalculator.LEGACY_BE_FIX_EPOCH_MS - 60_000L,
            status = SignalStatus.BREAKEVEN
        )
        val newBe = sampleSignal(
            id = "NEW-BE",
            tsMs = SignalRecapCalculator.LEGACY_BE_FIX_EPOCH_MS + 60_000L,
            status = SignalStatus.BREAKEVEN
        )
        val summary = SignalRecapCalculator.compute(
            signals = listOf(legacyBe, newBe),
            period = RecapPeriod.ALL,
            nowMs = SignalRecapCalculator.LEGACY_BE_FIX_EPOCH_MS + 120_000L
        )
        assertEquals(2, summary.breakevens)
        assertEquals(1, summary.legacyBeWarningCount)
    }

    @Test
    fun item13b_signalRecapCalculator_excludesV2H1FromPlaybookABreakdown() {
        val t0 = 1_798_526_500_000L
        val regularA = sampleSignal(id = "ZF-A-1", tsMs = t0, status = SignalStatus.LOSS)
        val v2H1 = sampleSignal(id = "V2H1|1798526500000|BUY|STRAT-X", tsMs = t0 + 60_000L, status = SignalStatus.WIN)
        val summary = SignalRecapCalculator.compute(
            signals = listOf(regularA, v2H1),
            period = RecapPeriod.ALL,
            nowMs = t0 + 120_000L
        )
        assertEquals("Overall recap must still include both closed trades", 2, summary.closedCount)
        val rowA = summary.playbookRows.first { it.playbook == PlaybookType.A_TREND }
        assertEquals("Playbook A breakdown must NOT be polluted by V2H1| signals", 1, rowA.totalClosed)
        assertEquals(0, rowA.wins)
        assertEquals(1, rowA.losses)
    }

    @Test
    fun item07b_hasVerifiedEntryEngine_blocksUnbacktestedOnlyVotes() {
        assertFalse(BacktestEngine.hasVerifiedEntryEngine(emptyList()))
        assertFalse(BacktestEngine.hasVerifiedEntryEngine(listOf("ZF-Core", "MACRO-X", "RELVAL-G")))
        assertTrue(BacktestEngine.hasVerifiedEntryEngine(listOf("MACRO-X", "STRAT-X V2")))
        assertTrue(BacktestEngine.hasVerifiedEntryEngine(listOf("APEX-Q V2")))
        assertTrue(BacktestEngine.hasVerifiedEntryEngine(listOf("BOCPD-H")))
        assertTrue(BacktestEngine.hasVerifiedEntryEngine(listOf("CUSUM-SPRT")))
    }

    @Test
    fun globalAlertSafety_usesCoreStaleTickDefault() {
        val stale = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = null,
            spreadPrice = 0.25,
            atrM5 = 2.0,
            systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL,
            staleTickSec = ZfCoreEngine.MAX_STALE_TICK_SEC + 1.0
        )

        assertFalse("Default live safety threshold must reject stale quotes", stale.isSafeForConfluenceAlert)
        assertTrue(stale.blockingReason?.contains("Feed harga basi") == true)
    }

    @Test
    fun item09b_computeDecisiveWinRatePct_excludesBreakevenAndTimeStop() {
        assertNull(ZfCoreEngine.computeDecisiveWinRatePct(wins = 0, losses = 0))
        // 3 wins, 1 loss (+ 4 BE & 2 TIME_STOP ignored in caller) => 75.0%, NOT 30.0%
        assertEquals(75.0, ZfCoreEngine.computeDecisiveWinRatePct(wins = 3, losses = 1)!!, 0.0001)
    }
}
