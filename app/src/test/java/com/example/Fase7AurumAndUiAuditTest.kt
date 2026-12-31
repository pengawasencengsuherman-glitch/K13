package com.example

import com.example.aurum.data.local.KillSwitchConfigEntity
import com.example.aurum.domain.ContextualLearningEngine
import com.example.aurum.domain.GrowthGear
import com.example.aurum.domain.GrowthLoopEngine
import com.example.aurum.domain.KillSwitchEvaluator
import com.example.aurum.domain.KillSwitchLevel
import com.example.aurum.domain.MonteCarloParams
import com.example.aurum.domain.MonteCarloSimulator
import com.example.aurum.domain.PositionRiskCalculator
import com.example.aurum.domain.PositionSizingInput
import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.PlaybookType
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.SmtDivergenceState
import com.example.core.TradingSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Fase7AurumAndUiAuditTest {

    private fun closedSignal(
        id: String,
        timestampMs: Long,
        status: SignalStatus = SignalStatus.WIN,
        netRr: Double = 1.5,
        realizedR: Double? = null,
        riskPctUsed: Double = 0.75,
        regime: MarketRegime = MarketRegime.TRENDING,
        session: MarketSession = MarketSession.LDN_NY_OVERLAP,
        playbook: PlaybookType = PlaybookType.C_MEAN_REV,
        direction: SignalDirection = SignalDirection.BUY,
    ): TradingSignal = TradingSignal(
        idempotencyKey = id,
        timestampMs = timestampMs,
        expiresAtMs = timestampMs + 900_000L,
        playbook = playbook,
        direction = direction,
        entryPrice = 2650.0,
        stopLoss = 2642.0,
        tp1Price = 2662.0,
        tp2Price = 2670.0,
        netRr = netRr,
        grossRr = 1.6,
        suggestedLots = 0.05,
        riskPctUsed = riskPctUsed,
        atrM15 = 6.0,
        spreadAtSignal = 0.25,
        sRawAtSignal = 2.0,
        sNormAtSignal = 1.2,
        regime = regime,
        session = session,
        htfBias = "BULLISH",
        smtState = SmtDivergenceState.NONE,
        status = status,
        rationale = "test",
        realizedR = realizedR,
    )

    @Test
    fun killSwitchEvaluator_failsClosedToHaltOnNonFiniteOrInvalidLimits() {
        val cases = listOf(
            KillSwitchConfigEntity(dailyLossPct = Double.NaN),
            KillSwitchConfigEntity(currentDrawdownPct = Double.NaN),
            KillSwitchConfigEntity(dailyLimitPct = Double.NaN),
            KillSwitchConfigEntity(mcP95DrawdownPct = Double.NaN),
            KillSwitchConfigEntity(slippageRatio = Double.NaN),
            KillSwitchConfigEntity(dailyLossPct = Double.POSITIVE_INFINITY),
            KillSwitchConfigEntity(dailyLimitPct = 0.0),
            KillSwitchConfigEntity(dailyLimitPct = -1.0),
            KillSwitchConfigEntity(mcP95DrawdownPct = 0.0),
            KillSwitchConfigEntity(mcP95DrawdownPct = -5.0),
        )

        cases.forEachIndexed { idx, cfg ->
            val eval = KillSwitchEvaluator.evaluate(cfg)
            assertEquals("Case #$idx ($cfg) must fail-closed to HALT", KillSwitchLevel.HALT, eval.level)
        }
    }

    @Test
    fun growthLoopEngine_failsClosedOnNonFiniteInputsAndNetRr() {
        val baseSignals = listOf(
            closedSignal("s1", 1_700_000_000_000L, SignalStatus.WIN, netRr = 1.8, realizedR = 1.8),
            closedSignal("s2", 1_700_000_900_000L, SignalStatus.LOSS, netRr = 1.5, realizedR = -1.0),
        )

        val badLimitConfigs = listOf(
            GrowthLoopEngine.evaluate(baseSignals, Double.NaN, 0.75, 2.5, 14.0, 1.0),
            GrowthLoopEngine.evaluate(baseSignals, 10_000.0, Double.NaN, 2.5, 14.0, 1.0),
            GrowthLoopEngine.evaluate(baseSignals, 10_000.0, 0.75, Double.NaN, 14.0, 1.0),
            GrowthLoopEngine.evaluate(baseSignals, 10_000.0, 0.75, 0.0, 14.0, 1.0),
            GrowthLoopEngine.evaluate(baseSignals, 10_000.0, 0.75, 2.5, Double.NaN, 1.0),
            GrowthLoopEngine.evaluate(baseSignals, 10_000.0, 0.75, 2.5, 0.0, 1.0),
            GrowthLoopEngine.evaluate(baseSignals, 10_000.0, 0.75, 2.5, 14.0, Double.NaN),
        )

        badLimitConfigs.forEachIndexed { idx, snap ->
            assertEquals("Config #$idx must halt on invalid/non-finite input", GrowthGear.HALT, snap.gear)
            assertEquals("Config #$idx must recommend 0.0 risk on HALT", 0.0, snap.recommendedRiskPct, 1e-9)
            assertTrue("Config #$idx equity must be finite", snap.compoundedEquityUsd.isFinite())
            assertTrue("Config #$idx expectancy must be finite", snap.expectancyR.isFinite())
            assertTrue("Config #$idx projection must be finite", snap.projected20TradeGrowthPct.isFinite())
        }

        val nanSignalList = listOf(
            closedSignal("nan1", 1_700_000_000_000L, SignalStatus.WIN, netRr = Double.NaN, realizedR = null),
            closedSignal("ok1", 1_700_000_900_000L, SignalStatus.WIN, netRr = 1.5, realizedR = 1.5),
        )
        val nanSnap = GrowthLoopEngine.evaluate(nanSignalList, 10_000.0, 0.75, 2.5, 14.0, 1.0)
        assertTrue("expectancyR must be finite", nanSnap.expectancyR.isFinite())
        assertTrue("compoundedEquityUsd must be finite", nanSnap.compoundedEquityUsd.isFinite())
        assertTrue("projected20TradeGrowthPct must be finite", nanSnap.projected20TradeGrowthPct.isFinite())
        assertTrue("totalNetR must be finite", nanSnap.totalNetR.isFinite())
    }

    @Test
    fun positionRiskCalculator_guardsNonFiniteInputs() {
        val cases = listOf(
            PositionSizingInput(equityUsd = Double.NaN),
            PositionSizingInput(equityUsd = Double.POSITIVE_INFINITY),
            PositionSizingInput(riskPct = Double.NaN),
            PositionSizingInput(stopLossDollars = Double.NaN),
            PositionSizingInput(rewardRatioR = Double.NaN),
            PositionSizingInput(totalCostDollarsPerOz = Double.NaN),
            PositionSizingInput(totalCostDollarsPerOz = Double.POSITIVE_INFINITY),
        )

        cases.forEachIndexed { idx, input ->
            val res = PositionRiskCalculator.calculate(input)
            assertEquals("Case #$idx must return safeLotSize=0.0 on non-finite input", 0.0, res.safeLotSize, 1e-9)
            assertTrue("Case #$idx maxRiskUsd must be finite", res.maxRiskUsd.isFinite())
            assertTrue("Case #$idx effectiveRiskUsd must be finite", res.effectiveRiskUsd.isFinite())
            assertTrue("Case #$idx netRewardToRisk must be finite", res.netRewardToRisk.isFinite())
            assertTrue("Case #$idx breakEvenWinRatePct must be finite", res.breakEvenWinRatePct.isFinite())
            assertFalse("Case #$idx isRiskSafe must be false when invalid", res.isRiskSafe)
        }
    }

    @Test
    fun monteCarloSimulator_failsClosedOnNonFiniteParams() {
        val cases = listOf(
            MonteCarloParams(winRatePct = Double.NaN),
            MonteCarloParams(avgWinR = Double.NaN),
            MonteCarloParams(avgLossR = Double.NaN),
            MonteCarloParams(riskPerTradePct = Double.NaN),
            MonteCarloParams(slippageMultiplier = Double.NaN),
            MonteCarloParams(slippageMultiplier = Double.POSITIVE_INFINITY),
        )

        cases.forEachIndexed { idx, params ->
            val res = MonteCarloSimulator.run(params)
            assertFalse("Case #$idx must fail stress test on non-finite params", res.passesStressTest)
            assertTrue("Case #$idx expectancyR must be finite", res.expectancyR.isFinite())
            assertTrue("Case #$idx profitFactor must be finite", res.profitFactor.isFinite())
            assertTrue("Case #$idx p95MaxDrawdownPct must be finite", res.p95MaxDrawdownPct.isFinite())
            assertTrue("Case #$idx riskOfRuinPct must be finite", res.riskOfRuinPct.isFinite())
            assertTrue("Case #$idx p50Curve must be all finite", res.p50Curve.all { it.isFinite() })
        }
    }

    @Test
    fun contextualLearningEngine_handlesNaNNetRrSafely() {
        val signals = (1..6).map { i ->
            closedSignal(
                id = "c$i",
                timestampMs = 1_700_000_000_000L + i * 900_000L,
                status = SignalStatus.WIN,
                netRr = if (i == 1) Double.NaN else 1.5,
                realizedR = if (i == 1) null else 1.5,
            )
        }

        val snap = ContextualLearningEngine.analyze(signals)
        assertTrue("topEdgeCells must not be poisoned by NaN", snap.topEdgeCells.all {
            it.netR.isFinite() && it.shrunkExpectancyR.isFinite() && it.confidenceWeight.isFinite()
        })
        assertTrue("quarantineCells must be finite", snap.quarantineCells.all {
            it.netR.isFinite() && it.shrunkExpectancyR.isFinite() && it.confidenceWeight.isFinite()
        })
        assertFalse("summaryLine must not contain NaN", snap.summaryLine.contains("NaN"))
        assertFalse("bestDirectionLabel must not contain NaN", snap.bestDirectionLabel.contains("NaN"))
        assertTrue("topEdgeCells should retain valid winning context", snap.topEdgeCells.isNotEmpty())
    }
}
