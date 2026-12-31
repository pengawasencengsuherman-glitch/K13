package com.example

import com.example.core.AdaptiveWeightTracker
import com.example.core.EnginePerfStat
import com.example.core.FeedSource
import com.example.core.LiveEngineRecapCalculator
import com.example.core.LiveEngineTier
import com.example.core.LiveQuote
import com.example.core.PersistedRuntimeState
import com.example.core.PlaybookType
import com.example.core.RecapPeriod
import com.example.core.RuntimeStateCodec
import com.example.core.ShadowPositionEvaluator
import com.example.core.ShadowPositionRecord
import com.example.core.ShadowStepResult
import com.example.core.SignalDirection
import com.example.core.SignalRecapCalculator
import com.example.core.SignalStatus
import com.example.core.TradingSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveEngineRecapTest {

    @Test
    fun rankEngines_includesAllElevenEngines_andEmptyOnesAreMenungguAtBottom() {
        val ranked = LiveEngineRecapCalculator.rankEngines(emptyMap())
        assertEquals(11, ranked.size)
        assertEquals(AdaptiveWeightTracker.ENGINE_IDS.toSet(), ranked.map { it.engineId }.toSet())
        assertTrue(ranked.all { it.tier == LiveEngineTier.MENUNGGU })
        assertEquals((1..11).toList(), ranked.map { it.rank })
    }

    @Test
    fun rankEngines_sortsBestToWorst_withBayesianShrinkage() {
        val stats = mapOf(
            // Consistent winner: 10W/4L, +11.2R -> score = 11.2 / 24 = 0.467
            "BOCPDH" to EnginePerfStat(wins = 10, losses = 4, breakevens = 0, netR = 11.2),
            // 1 lucky trade: 1W/0L, +2.0R -> score = 2.0 / 11 = 0.182 (KALIBRASI, must NOT beat BOCPDH)
            "DFAOU" to EnginePerfStat(wins = 1, losses = 0, breakevens = 0, netR = 2.0),
            // Slight positive but <48% WR -> SEHAT
            "PERME" to EnginePerfStat(wins = 4, losses = 5, breakevens = 1, netR = 1.5),
            // Losing engine -> WASPADA
            "CUSUM" to EnginePerfStat(wins = 1, losses = 5, breakevens = 0, netR = -4.2)
        )
        val ranked = LiveEngineRecapCalculator.rankEngines(stats)
        assertEquals("BOCPDH", ranked[0].engineId)
        assertEquals(LiveEngineTier.UNGGUL, ranked[0].tier)

        assertEquals("DFAOU", ranked[1].engineId)
        assertEquals(LiveEngineTier.KALIBRASI, ranked[1].tier)

        assertEquals("PERME", ranked[2].engineId)
        assertEquals(LiveEngineTier.SEHAT, ranked[2].tier)

        assertEquals("CUSUM", ranked[3].engineId)
        assertEquals(LiveEngineTier.WASPADA, ranked[3].tier)

        assertTrue(ranked.drop(4).all { it.tier == LiveEngineTier.MENUNGGU && it.totalAll == 0 })
    }

    @Test
    fun isValidBracket_rejectsInvalidOrInvertedStops() {
        assertTrue(LiveEngineRecapCalculator.isValidBracket(SignalDirection.BUY, 2650.0, 2642.0, 2665.0))
        assertTrue(LiveEngineRecapCalculator.isValidBracket(SignalDirection.SELL, 2650.0, 2658.0, 2635.0))
        assertFalse(LiveEngineRecapCalculator.isValidBracket(SignalDirection.BUY, 2650.0, 2655.0, 2665.0))
        assertFalse(LiveEngineRecapCalculator.isValidBracket(SignalDirection.SELL, 2650.0, 2645.0, 2635.0))
        assertFalse(LiveEngineRecapCalculator.isValidBracket(SignalDirection.BUY, 2650.0, 2649.8, 2665.0))
        assertFalse(LiveEngineRecapCalculator.isValidBracket(SignalDirection.BUY, Double.NaN, 2640.0, 2660.0))
    }

    @Test
    fun runtimeStateCodec_roundTripsSoloShadows_andSupportsLegacyJson() {
        val solo = mapOf(
            "BOCPDH" to ShadowPositionRecord(
                key = "BOCPDH",
                dir = SignalDirection.BUY,
                entry = 2650.5,
                sl = 2642.5,
                tp1 = 2666.5,
                engines = setOf("BOCPDH"),
                movedToBe = true,
                openedAtMs = 1_736_121_600_000L
            ),
            "DFAOU" to ShadowPositionRecord(
                key = "DFAOU",
                dir = SignalDirection.SELL,
                entry = 2648.0,
                sl = 2655.0,
                tp1 = 2634.0,
                engines = setOf("DFAOU"),
                movedToBe = false,
                openedAtMs = 1_736_122_500_000L
            )
        )
        val encoded = RuntimeStateCodec.encode(PersistedRuntimeState(activeSoloShadows = solo))
        val decoded = RuntimeStateCodec.decode(encoded)
        assertEquals(2, decoded.activeSoloShadows.size)
        assertEquals(true, decoded.activeSoloShadows["BOCPDH"]?.movedToBe)
        assertEquals(SignalDirection.SELL, decoded.activeSoloShadows["DFAOU"]?.dir)

        // Legacy JSON without soloShadows field must decode cleanly
        val legacyDecoded = RuntimeStateCodec.decode("""{"shadows":[],"lastConfKey":"","lastConfAt":0}""")
        assertTrue(legacyDecoded.activeSoloShadows.isEmpty())
    }

    @Test
    fun soloShadowEvaluator_protectsBeAndChargesCostOnce() {
        val pos = ShadowPositionRecord(
            key = "DFAOU",
            dir = SignalDirection.BUY,
            entry = 2650.0,
            sl = 2640.0,
            tp1 = 2670.0,
            engines = setOf("DFAOU"),
            movedToBe = false,
            openedAtMs = 1_000L
        )
        // Price reaches +1.0R (2660 bid) -> moves to BE, keeps original sl = 2640
        val qBe = LiveQuote(bid = 2660.2, ask = 2660.45, quoteTimestampMs = 2_000L, receivedAtMs = 2_000L, source = FeedSource.SWISSQUOTE_BBO)
        val step1 = ShadowPositionEvaluator.step(pos, qBe, costPerOzUsd = 0.27, nowMs = 2_000L)
        assertTrue(step1 is ShadowStepResult.Keep && step1.justMovedToBe && step1.record.sl == 2640.0)

        // Then price hits TP1 (2670 bid) -> gross +2.0R minus 0.27/10 = +1.973R
        val beRecord = (step1 as ShadowStepResult.Keep).record
        val qTp = LiveQuote(bid = 2670.5, ask = 2670.75, quoteTimestampMs = 3_000L, receivedAtMs = 3_000L, source = FeedSource.SWISSQUOTE_BBO)
        val step2 = ShadowPositionEvaluator.step(beRecord, qTp, costPerOzUsd = 0.27, nowMs = 3_000L)
        assertTrue(step2 is ShadowStepResult.HitTp1)
        assertEquals(1.973, (step2 as ShadowStepResult.HitTp1).realizedR, 0.005)
    }

    @Test
    fun signalRecapCalculator_handlesNegativeRealizedROnWinSafely() {
        val now = 1_736_121_600_000L
        val sig = TradingSignal(
            idempotencyKey = "k1",
            timestampMs = now - 60_000L,
            expiresAtMs = now + 60_000L,
            playbook = PlaybookType.A_TREND,
            direction = SignalDirection.BUY,
            entryPrice = 2650.0,
            stopLoss = 2642.0,
            tp1Price = 2666.0,
            tp2Price = 2674.0,
            netRr = 1.8,
            grossRr = 2.0,
            suggestedLots = 0.02,
            riskPctUsed = 1.0,
            atrM15 = 5.0,
            spreadAtSignal = 0.25,
            sRawAtSignal = 1.0,
            sNormAtSignal = 0.5,
            regime = com.example.core.MarketRegime.TRENDING,
            session = com.example.core.MarketSession.LONDON_KILLZONE,
            htfBias = "BULLISH",
            smtState = com.example.core.SmtDivergenceState.NONE,
            status = SignalStatus.WIN,
            rationale = "test",
            realizedR = -0.25
        )
        val recap = SignalRecapCalculator.compute(listOf(sig), RecapPeriod.ALL, now)
        assertEquals(-0.25, recap.totalNetR, 0.0001)
        assertEquals(0.0, recap.profitFactor, 0.0001)
    }
}
