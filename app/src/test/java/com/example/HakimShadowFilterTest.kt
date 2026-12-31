package com.example

import com.example.core.HakimConfig
import com.example.core.HakimDecision
import com.example.core.HakimEngineVote
import com.example.core.HakimShadowFilter
import com.example.core.HakimTradeCandidate
import com.example.core.MarketRegime
import com.example.core.SignalDirection
import com.example.core.StrategyFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HakimShadowFilterTest {

    @Test
    fun correlatedEnginesInSameFamily_countAsSingleVote() {
        // 2 correlated CHANGE_POINT engines voting BUY must count as only 1 family vote (< min 2 families)
        val votes = listOf(
            HakimEngineVote("BOCPD-H", StrategyFamily.CHANGE_POINT, SignalDirection.BUY, 82, sampleCountN = 50, rawExpectancyR = 0.40),
            HakimEngineVote("CUSUM-SPRT", StrategyFamily.CHANGE_POINT, SignalDirection.BUY, 78, sampleCountN = 50, rawExpectancyR = 0.35),
        )

        val verdict = HakimShadowFilter.evaluate(
            votes = votes,
            costPerOzUsd = 0.40,
            slDistancePrice = 8.0,
            closedBarRegime = MarketRegime.TRENDING,
            isClosedBarRegime = true,
        )

        assertTrue("Always shadow mode by default", verdict.isShadowMode)
        assertEquals(1, verdict.agreeingFamilyCount)
        assertEquals(HakimDecision.WAIT, verdict.decision)
        assertTrue(verdict.reason.contains("1/2"))
    }

    @Test
    fun internalFamilyConflict_neutralizesFamilyVote() {
        val votes = listOf(
            HakimEngineVote("BOCPD-H", StrategyFamily.CHANGE_POINT, SignalDirection.BUY, 80),
            HakimEngineVote("CUSUM-SPRT", StrategyFamily.CHANGE_POINT, SignalDirection.SELL, 80),
            HakimEngineVote("DFA-OU", StrategyFamily.FRACTAL_MR, SignalDirection.BUY, 85),
        )

        val verdict = HakimShadowFilter.evaluate(
            votes = votes,
            costPerOzUsd = 0.40,
            slDistancePrice = 8.0,
            closedBarRegime = MarketRegime.TRENDING,
            isClosedBarRegime = true,
        )

        assertEquals(HakimDecision.WAIT, verdict.decision)
        assertEquals(1, verdict.conflictingFamilyCount)
        assertEquals(1, verdict.agreeingFamilyCount)
    }

    @Test
    fun costToSlRatio_rejectsAboveThresholdAndNonFinite() {
        val twoFamiliesBuy = listOf(
            HakimEngineVote("DFA-OU", StrategyFamily.FRACTAL_MR, SignalDirection.BUY, 85, sampleCountN = 60, rawExpectancyR = 0.4),
            HakimEngineVote("BOCPD-H", StrategyFamily.CHANGE_POINT, SignalDirection.BUY, 82, sampleCountN = 60, rawExpectancyR = 0.4),
        )

        // 1.21 / 8.0 = 0.15125 > 0.15 -> REJECT
        val rejected15 = HakimShadowFilter.evaluate(
            votes = twoFamiliesBuy,
            costPerOzUsd = 1.21,
            slDistancePrice = 8.0,
            closedBarRegime = MarketRegime.TRENDING,
            config = HakimConfig(maxCostToSlRatio = 0.15),
        )
        assertEquals(HakimDecision.REJECT, rejected15.decision)
        assertEquals(1.21 / 8.0, rejected15.costToSlRatio, 1e-6)

        // Same setup allowed at 0.20 threshold
        val allowed20 = HakimShadowFilter.evaluate(
            votes = twoFamiliesBuy,
            costPerOzUsd = 1.21,
            slDistancePrice = 8.0,
            closedBarRegime = MarketRegime.TRENDING,
            config = HakimConfig(maxCostToSlRatio = 0.20),
        )
        assertEquals(HakimDecision.ALLOW, allowed20.decision)

        // 0.90 / 8.0 = 0.1125 > 0.10 -> REJECT at 0.10
        val rejected10 = HakimShadowFilter.evaluate(
            votes = twoFamiliesBuy,
            costPerOzUsd = 0.90,
            slDistancePrice = 8.0,
            closedBarRegime = MarketRegime.TRENDING,
            config = HakimConfig(maxCostToSlRatio = 0.10),
        )
        assertEquals(HakimDecision.REJECT, rejected10.decision)

        // Non-finite / zero SL -> fail-closed REJECT
        val nanCost = HakimShadowFilter.evaluate(twoFamiliesBuy, Double.NaN, 8.0, MarketRegime.TRENDING)
        assertEquals(HakimDecision.REJECT, nanCost.decision)
        val zeroSl = HakimShadowFilter.evaluate(twoFamiliesBuy, 0.4, 0.0, MarketRegime.TRENDING)
        assertEquals(HakimDecision.REJECT, zeroSl.decision)
    }

    @Test
    fun shrinkageFormula_matchesNOverNPlus50() {
        assertEquals(0.0, HakimShadowFilter.shrinkExpectancy(1.0, sampleCountN = 0), 1e-9)
        assertEquals(0.5, HakimShadowFilter.shrinkExpectancy(1.0, sampleCountN = 50), 1e-9)
        assertEquals(200.0 / 250.0, HakimShadowFilter.shrinkExpectancy(1.0, sampleCountN = 200), 1e-9)
        assertEquals(0.0, HakimShadowFilter.shrinkExpectancy(Double.NaN, sampleCountN = 100), 1e-9)
        assertEquals(0.0, HakimShadowFilter.shrinkExpectancy(1.0, sampleCountN = -10), 1e-9)
    }

    @Test
    fun closedBarRegimeGate_waitsOnUnclosedOrChoppyMarket() {
        val twoFamiliesBuy = listOf(
            HakimEngineVote("DFA-OU", StrategyFamily.FRACTAL_MR, SignalDirection.BUY, 85),
            HakimEngineVote("EVT-GPD", StrategyFamily.TAIL_MICRO, SignalDirection.BUY, 80),
        )

        val unclosed = HakimShadowFilter.evaluate(
            votes = twoFamiliesBuy,
            costPerOzUsd = 0.40,
            slDistancePrice = 8.0,
            closedBarRegime = MarketRegime.TRENDING,
            isClosedBarRegime = false,
        )
        assertEquals(HakimDecision.WAIT, unclosed.decision)
        assertTrue(unclosed.reason.contains("tertutup", ignoreCase = true))

        val choppy = HakimShadowFilter.evaluate(
            votes = twoFamiliesBuy,
            costPerOzUsd = 0.40,
            slDistancePrice = 8.0,
            closedBarRegime = MarketRegime.CHOPPY,
            isClosedBarRegime = true,
        )
        assertEquals(HakimDecision.WAIT, choppy.decision)
        assertTrue(choppy.reason.contains("CHOPPY", ignoreCase = true))
    }

    @Test
    fun sweepCostThresholds_compares010_015_020At1xAnd2x() {
        val twoFamiliesBuy = listOf(
            HakimEngineVote("DFA-OU", StrategyFamily.FRACTAL_MR, SignalDirection.BUY, 85, sampleCountN = 50, rawExpectancyR = 0.30),
            HakimEngineVote("THEIL-S", StrategyFamily.NONPARAM_TREND, SignalDirection.BUY, 82, sampleCountN = 50, rawExpectancyR = 0.25),
        )
        val candidates = listOf(
            HakimTradeCandidate(twoFamiliesBuy, costPerOzUsd = 0.50, slDistancePrice = 10.0, closedBarRegime = MarketRegime.TRENDING, grossR = 1.5), // ratio 0.05 (1x), 0.10 (2x)
            HakimTradeCandidate(twoFamiliesBuy, costPerOzUsd = 1.20, slDistancePrice = 10.0, closedBarRegime = MarketRegime.TRENDING, grossR = 0.8), // ratio 0.12 (1x), 0.24 (2x)
            HakimTradeCandidate(twoFamiliesBuy, costPerOzUsd = 1.80, slDistancePrice = 10.0, closedBarRegime = MarketRegime.TRENDING, grossR = -1.0), // ratio 0.18 (1x), 0.36 (2x)
        )

        val sweep = HakimShadowFilter.sweepCostThresholds(candidates)
        assertEquals(listOf(0.10, 0.15, 0.20), sweep.map { it.threshold })

        val r10 = sweep.first { it.threshold == 0.10 }
        val r15 = sweep.first { it.threshold == 0.15 }
        val r20 = sweep.first { it.threshold == 0.20 }

        assertEquals(1, r10.normalCost.acceptedTrades)
        assertEquals(2, r15.normalCost.acceptedTrades)
        assertEquals(3, r20.normalCost.acceptedTrades)
        assertEquals(1, r10.doubleCost.acceptedTrades)
        assertEquals(1, r15.doubleCost.acceptedTrades)
        assertEquals(1, r20.doubleCost.acceptedTrades)
    }

    @Test
    fun shouldActivateLive_requiresOos200AndBeatingBaselineAtBoth1xAnd2x() {
        val base1x = HakimShadowFilter.summarizeOutcomes(List(200) { if (it % 2 == 0) 1.2 else -1.0 })
        val base2x = HakimShadowFilter.summarizeOutcomes(List(200) { if (it % 2 == 0) 1.1 else -1.0 })
        val better1x = HakimShadowFilter.summarizeOutcomes(List(200) { if (it % 2 == 0) 1.5 else -1.0 })
        val better2x = HakimShadowFilter.summarizeOutcomes(List(200) { if (it % 2 == 0) 1.35 else -1.0 })
        val smallSample = HakimShadowFilter.summarizeOutcomes(List(50) { if (it % 2 == 0) 1.5 else -1.0 })

        assertTrue(HakimShadowFilter.shouldActivateLive(base1x, base2x, better1x, better2x).canActivate)
        assertFalse(HakimShadowFilter.shouldActivateLive(base1x, base2x, smallSample, better2x).canActivate)
        assertFalse(HakimShadowFilter.shouldActivateLive(base1x, base2x, better1x, base2x).canActivate)
    }
}
