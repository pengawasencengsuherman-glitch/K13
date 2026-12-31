package com.example

import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.MarketSessionClock
import com.example.core.StressTier
import com.example.core.ZfCoreEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ZfCoreEngineTest {

    @Test
    fun safeLotSize_floorsNeverRoundsUp() {
        // Small $100 equity, 1% risk = $1 budget; $5 SL on 100oz = $527 cost/lot -> 0.0018 lots -> MUST skip!
        val skipped = ZfCoreEngine.calculateSafeLotSize(
            equityUsd = 100.0,
            riskPct = 1.0,
            entry = 2900.0,
            stopLoss = 2895.0,
            slippageBufferUsd = 0.20,
            contractSizeOz = 100.0,
            commissionRtPerLot = 7.0,
            lotStep = 0.01,
            minLot = 0.01
        )
        assertTrue(skipped.isSkippedBelowMinLot)
        assertEquals(0.0, skipped.safeLots, 0.0001)

        // Larger $5000 equity, 1% risk = $50 budget; $5 SL + $0.20 slip = $520 + $7 = $527/lot -> 0.0948 -> floor 0.09
        val valid = ZfCoreEngine.calculateSafeLotSize(
            equityUsd = 5000.0,
            riskPct = 1.0,
            entry = 2900.0,
            stopLoss = 2895.0,
            slippageBufferUsd = 0.20,
            contractSizeOz = 100.0,
            commissionRtPerLot = 7.0,
            lotStep = 0.01,
            minLot = 0.01
        )
        assertFalse(valid.isSkippedBelowMinLot)
        assertEquals(0.09, valid.safeLots, 0.0001)
    }

    @Test
    fun safeLotSize_respectsCorrelationCap150Pct() {
        val res = ZfCoreEngine.calculateSafeLotSize(
            equityUsd = 10000.0,
            riskPct = 1.0,
            entry = 2900.0,
            stopLoss = 2895.0,
            openCorrelatedRiskPct = 1.25
        )
        assertEquals(0.25, res.effectiveRiskPct, 0.0001)
    }

    @Test
    fun regimeMatrix2x2_noDeadZones() {
        assertEquals(MarketRegime.TRENDING, ZfCoreEngine.classifyRegime2x2(adx14 = 30.0, er14 = 0.45))
        assertEquals(MarketRegime.RANGING, ZfCoreEngine.classifyRegime2x2(adx14 = 15.0, er14 = 0.18))
        assertEquals(MarketRegime.CHOPPY, ZfCoreEngine.classifyRegime2x2(adx14 = 30.0, er14 = 0.18))
        assertEquals(MarketRegime.EARLY_EXPANSION, ZfCoreEngine.classifyRegime2x2(adx14 = 16.0, er14 = 0.45))
        assertEquals(MarketRegime.TRANSITION, ZfCoreEngine.classifyRegime2x2(adx14 = 22.0, er14 = 0.30))
    }

    @Test
    fun stressMetrics_unclampedPercentileAndInverseSizing() {
        val history = (1..100).map { it * 0.05 } // 0.05 .. 5.00
        val spike = ZfCoreEngine.computeStressMetrics(
            pMarket = 2920.0,
            pAnchor = 2900.0,
            atrSetup = 2.0, // zDrift = 10
            vTick = 300.0,
            vMedianSameHour = 100.0, // vRatio = 3
            sRawHistory = history,
            recentSRawSeries = listOf(1.0, 2.0, 30.0)
        )
        assertEquals(30.0, spike.sRaw, 0.001) // Unclamped!
        assertTrue(spike.sNorm in 0.9..0.9999)
        assertEquals(StressTier.FRACTURE, spike.tier)
        assertEquals(0.0, spike.tier.riskCapPct, 0.0001)
    }

    @Test
    fun nyRolloverBlackout_isDstAware() {
        val ny = TimeZone.getTimeZone("America/New_York")

        // Summer EDT Wednesday 17:10 ET -> Rollover Blackout
        val summerCal = Calendar.getInstance(ny).apply {
            set(2026, Calendar.JULY, 15, 17, 10, 0)
        }
        assertEquals(MarketSession.ROLLOVER_BLACKOUT, MarketSessionClock.currentSession(summerCal.timeInMillis))
        assertTrue(MarketSessionClock.isNyRolloverBlackout(summerCal.timeInMillis))

        // Winter EST Wednesday 17:10 ET -> Rollover Blackout
        val winterCal = Calendar.getInstance(ny).apply {
            set(2026, Calendar.JANUARY, 14, 17, 10, 0)
        }
        assertEquals(MarketSession.ROLLOVER_BLACKOUT, MarketSessionClock.currentSession(winterCal.timeInMillis))

        // Saturday -> Weekend Standby
        val satCal = Calendar.getInstance(ny).apply {
            set(2026, Calendar.JANUARY, 17, 12, 0, 0)
        }
        assertEquals(MarketSession.WEEKEND_STANDBY, MarketSessionClock.currentSession(satCal.timeInMillis))
    }

    @Test
    fun resonanceMismatch_triggersAtNegative2Z() {
        val res = ZfCoreEngine.computeResonanceMismatch(
            oosWinRatePct = 55.0,
            liveWinRatePct = 30.0,
            liveTrades = 25
        )
        assertTrue(res.zScore <= -2.0)
        assertTrue(res.isAlertTriggered)
    }

    @Test
    fun monteCarlo_returns1000IterationsAndValidStats() {
        val mc = ZfCoreEngine.runMonteCarloSimulation(
            winRatePct = 55.0,
            avgRewardR = 1.7,
            riskPerTradePct = 1.0,
            costDragR = 0.06,
            tradesPerRun = 80,
            iterations = 1000
        )
        assertEquals(1000, mc.iterations)
        assertTrue(mc.profitFactor2xCost > 1.0)
        assertTrue(mc.sampleCurves.isNotEmpty())
    }

    @Test
    fun classifyRegime2x2_nonFiniteInputsFailClosedToTransition() {
        assertEquals(MarketRegime.TRANSITION, ZfCoreEngine.classifyRegime2x2(Double.NaN, 0.5))
        assertEquals(MarketRegime.TRANSITION, ZfCoreEngine.classifyRegime2x2(30.0, Double.NaN))
        assertEquals(MarketRegime.TRANSITION, ZfCoreEngine.classifyRegime2x2(Double.POSITIVE_INFINITY, 0.5))
        assertEquals(MarketRegime.TRANSITION, ZfCoreEngine.classifyRegime2x2(30.0, Double.POSITIVE_INFINITY))
        assertEquals(MarketRegime.TRANSITION, ZfCoreEngine.classifyRegime2x2(Double.NEGATIVE_INFINITY, 0.5))
        assertEquals(MarketRegime.TRANSITION, ZfCoreEngine.classifyRegime2x2(15.0, Double.NEGATIVE_INFINITY))
    }

    @Test
    fun regimeHysteresis_enforcesStrict3BarsWithoutInitialTransitionBypass() {
        val initial = ZfCoreEngine.RegimeHysteresisState(
            activeRegime = MarketRegime.TRANSITION,
            pendingRegime = null,
            pendingStreak = 0
        )

        val bar1 = ZfCoreEngine.stepRegimeHysteresis(initial, MarketRegime.TRENDING)
        assertEquals(MarketRegime.TRANSITION, bar1.activeRegime)
        assertEquals(MarketRegime.TRENDING, bar1.pendingRegime)
        assertEquals(1, bar1.pendingStreak)

        val bar2 = ZfCoreEngine.stepRegimeHysteresis(bar1, MarketRegime.TRENDING)
        assertEquals(MarketRegime.TRANSITION, bar2.activeRegime)
        assertEquals(MarketRegime.TRENDING, bar2.pendingRegime)
        assertEquals(2, bar2.pendingStreak)

        val bar3 = ZfCoreEngine.stepRegimeHysteresis(bar2, MarketRegime.TRENDING)
        assertEquals(MarketRegime.TRENDING, bar3.activeRegime)
        assertEquals(MarketRegime.TRENDING, bar3.pendingRegime)
        assertEquals(3, bar3.pendingStreak)
    }

    @Test
    fun regimeHysteresis_resetsStreakOnInterruptingBarAndCapsAtRequired() {
        val confirmed = ZfCoreEngine.RegimeHysteresisState(
            activeRegime = MarketRegime.TRENDING,
            pendingRegime = MarketRegime.TRENDING,
            pendingStreak = 3
        )

        // Same regime keeps active and caps streak at HYSTERESIS_BARS_REQUIRED
        val sameAgain = ZfCoreEngine.stepRegimeHysteresis(confirmed, MarketRegime.TRENDING)
        assertEquals(MarketRegime.TRENDING, sameAgain.activeRegime)
        assertEquals(3, sameAgain.pendingStreak)

        // Two RANGING bars do not flip active regime yet
        val r1 = ZfCoreEngine.stepRegimeHysteresis(sameAgain, MarketRegime.RANGING)
        assertEquals(MarketRegime.TRENDING, r1.activeRegime)
        assertEquals(1, r1.pendingStreak)

        val r2 = ZfCoreEngine.stepRegimeHysteresis(r1, MarketRegime.RANGING)
        assertEquals(MarketRegime.TRENDING, r2.activeRegime)
        assertEquals(2, r2.pendingStreak)

        // Interrupting CHOPPY bar resets streak to 1 and keeps active TRENDING
        val interrupted = ZfCoreEngine.stepRegimeHysteresis(r2, MarketRegime.CHOPPY)
        assertEquals(MarketRegime.TRENDING, interrupted.activeRegime)
        assertEquals(MarketRegime.CHOPPY, interrupted.pendingRegime)
        assertEquals(1, interrupted.pendingStreak)

        val c2 = ZfCoreEngine.stepRegimeHysteresis(interrupted, MarketRegime.CHOPPY)
        assertEquals(MarketRegime.TRENDING, c2.activeRegime)
        assertEquals(2, c2.pendingStreak)

        val c3 = ZfCoreEngine.stepRegimeHysteresis(c2, MarketRegime.CHOPPY)
        assertEquals(MarketRegime.CHOPPY, c3.activeRegime)
        assertEquals(3, c3.pendingStreak)
    }

    @Test
    fun transitionRegime_isFailClosedForNewPlaybookEntries() {
        assertEquals(0.0, MarketRegime.TRANSITION.riskMultiplier, 0.0001)
        assertTrue(MarketRegime.TRANSITION.allowedPlaybooks.isEmpty())

        val stress = com.example.core.StressMetrics(sRaw = 1.0, p50 = 1.2, p80 = 2.0, p90 = 3.0, p95 = 4.0, tier = StressTier.NORMAL)
        val gate = ZfCoreEngine.evaluateExecutionGate(
            spreadPrice = 0.4,
            atrM5 = 4.0,
            medianSpreadSameHour = 0.35,
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = 120.0,
            staleTickSec = 2.0,
            ntpDriftMs = 40L,
            stress = stress,
            isWarmup = false
        )
        assertTrue(gate.passed)

        val staleGate = ZfCoreEngine.evaluateExecutionGate(
            spreadPrice = 0.4,
            atrM5 = 4.0,
            medianSpreadSameHour = 0.35,
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = 120.0,
            staleTickSec = 25.0,
            ntpDriftMs = 40L,
            stress = stress,
            isWarmup = false
        )
        assertFalse(staleGate.passed)
        assertEquals("BLOKIR", staleGate.status)
    }

    @Test
    fun executionGate_usesPollingAwareStaleThresholdConsistently() {
        val stress = com.example.core.StressMetrics(
            sRaw = 1.0,
            p50 = 1.2,
            p80 = 2.0,
            p90 = 3.0,
            p95 = 4.0,
            tier = StressTier.NORMAL
        )
        fun gate(pollingIntervalSec: Int) = ZfCoreEngine.evaluateExecutionGate(
            spreadPrice = 0.4,
            atrM5 = 4.0,
            medianSpreadSameHour = 0.35,
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = 120.0,
            staleTickSec = 14.0,
            ntpDriftMs = 40L,
            stress = stress,
            isWarmup = false,
            pollingIntervalSec = pollingIntervalSec
        )

        assertFalse(gate(pollingIntervalSec = 3).passed)
        assertTrue(gate(pollingIntervalSec = 6).passed)
    }

    @Test
    fun signalAutoResolver_ignoresNonFiniteCandlesTicksAndNetRr() {
        val nowMs = 1_767_000_000_000L
        val sig = com.example.core.TradingSignal(
            idempotencyKey = "ZF-A-TEST",
            timestampMs = nowMs,
            expiresAtMs = nowMs + 90 * 60_000L,
            playbook = com.example.core.PlaybookType.A_TREND,
            direction = com.example.core.SignalDirection.BUY,
            entryPrice = 2900.0,
            stopLoss = 2890.0,
            tp1Price = 2918.0,
            tp2Price = 2925.0,
            netRr = 1.65,
            grossRr = 1.80,
            suggestedLots = 0.05,
            riskPctUsed = 0.5,
            atrM15 = 6.0,
            spreadAtSignal = 0.30,
            sRawAtSignal = 1.0,
            sNormAtSignal = 0.4,
            regime = MarketRegime.TRENDING,
            session = MarketSession.LONDON_KILLZONE,
            htfBias = "BULLISH",
            smtState = com.example.core.SmtDivergenceState.NONE,
            status = com.example.core.SignalStatus.ACTIVE,
            rationale = "test"
        )
        val nanCandle = com.example.core.Candle(
            timestampMs = nowMs + 1000L,
            open = Double.NaN,
            high = Double.POSITIVE_INFINITY,
            low = Double.NEGATIVE_INFINITY,
            close = Double.NaN,
            volume = 10.0
        )
        val nanQuote = com.example.core.LiveQuote(
            bid = Double.NaN,
            ask = Double.NaN,
            mid = Double.NaN,
            spreadPrice = 0.0,
            quoteTimestampMs = nowMs + 2000L,
            receivedAtMs = nowMs + 2000L,
            source = com.example.core.FeedSource.SWISSQUOTE_BBO
        )
        assertEquals(
            null,
            com.example.core.SignalAutoResolver.evaluateSignal(
                signal = sig,
                quote = nanQuote,
                candlesM15AfterSignal = listOf(nanCandle),
                nowMs = nowMs + 5000L,
                alreadyMovedToBe = false
            )
        )
        assertEquals(
            null,
            com.example.core.SignalAutoResolver.evaluateSignal(
                signal = sig.copy(netRr = Double.NaN),
                quote = null,
                candlesM15AfterSignal = emptyList(),
                nowMs = nowMs + 5000L,
                alreadyMovedToBe = false
            )
        )
    }

    @Test
    fun signalCopyFormatter_includesCalibratedPricesRegimeAndBeOneR() {
        val nowMs = 1_767_000_000_000L
        val sig = com.example.core.TradingSignal(
            idempotencyKey = "ZF-B-COPY",
            timestampMs = nowMs,
            expiresAtMs = nowMs + 60 * 60_000L,
            playbook = com.example.core.PlaybookType.B_SWEEP,
            direction = com.example.core.SignalDirection.BUY,
            entryPrice = 2900.00,
            stopLoss = 2890.00,
            tp1Price = 2916.00,
            tp2Price = 2924.00,
            netRr = 1.50,
            grossRr = 1.60,
            suggestedLots = 0.08,
            riskPctUsed = 0.5,
            atrM15 = 5.0,
            spreadAtSignal = 0.30,
            sRawAtSignal = 1.0,
            sNormAtSignal = 0.4,
            regime = MarketRegime.RANGING,
            session = MarketSession.LONDON_KILLZONE,
            htfBias = "NEUTRAL",
            smtState = com.example.core.SmtDivergenceState.NONE,
            status = com.example.core.SignalStatus.ACTIVE,
            rationale = "test"
        )
        val txt = com.example.core.SignalCopyFormatter.formatSignal(sig, brokerPriceOffsetUsd = 0.50)
        assertTrue(txt.contains("Rezim : RANGE"))
        assertTrue(txt.contains("Entry : 2900.50"))
        assertTrue(txt.contains("SL    : 2890.50 (-\u002410.00)"))
        assertTrue(txt.contains("BE+1R : 2910.50"))
        assertTrue(txt.contains("TP1   : 2916.50 (+\u002416.00)"))
        assertTrue(txt.contains("Broker: +0.50 USD"))
    }
}
