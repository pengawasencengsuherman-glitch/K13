package com.example

import com.example.core.ApexDirection
import com.example.core.AurumMetaSignal
import com.example.core.BasisCalibrator
import com.example.core.BocpdHawkesEngine
import com.example.core.Candle
import com.example.core.ChallengerSignal
import com.example.core.ConfluenceStatus
import com.example.core.DfaOuEngine
import com.example.core.DualEngineComparison
import com.example.core.EngineSnapshot
import com.example.core.FeedSource
import com.example.core.H1CoreStatus
import com.example.core.H1CoreVerdict
import com.example.core.LiveQuote
import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.MetaEdgeVerdict
import com.example.core.PlaybookType
import com.example.core.SignalDirection
import com.example.core.SimpleActionVerdict
import com.example.core.SmtDivergenceState
import com.example.core.TradingSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BasisCalibratorTest {

    @Test
    fun alignToSpot_shiftsOhlcByExactOffset() {
        val futures = listOf(
            Candle(1_000L, open = 2920.0, high = 2925.0, low = 2918.0, close = 2924.0, volume = 100.0),
            Candle(2_000L, open = 2924.0, high = 2928.0, low = 2922.0, close = 2926.0, volume = 120.0)
        )
        val spot = LiveQuote(
            bid = 2910.0,
            ask = 2910.2,
            quoteTimestampMs = 2_000L,
            receivedAtMs = 2_000L,
            source = FeedSource.SWISSQUOTE_BBO
        )
        val result = BasisCalibrator.alignToSpot(futures, spot)
        assertTrue(result.wasApplied)
        assertEquals(-15.9, result.offsetUsd, 0.001)
        assertEquals(2910.1, result.candles.last().close, 0.001)
        assertEquals(2912.1, result.candles.last().high, 0.001)
        assertEquals(2906.1, result.candles.last().low, 0.001)
    }

    @Test
    fun alignToSpot_ignoresUnreasonableOffset() {
        val futures = listOf(
            Candle(1_000L, 2900.0, 2905.0, 2895.0, 2902.0, 50.0)
        )
        val badSpot = LiveQuote(
            bid = 3200.0,
            ask = 3200.4,
            quoteTimestampMs = 1_000L,
            receivedAtMs = 1_000L,
            source = FeedSource.GOLD_API
        )
        val result = BasisCalibrator.alignToSpot(futures, badSpot)
        assertFalse(result.wasApplied)
        assertEquals(0.0, result.offsetUsd, 0.001)
        assertEquals(2902.0, result.candles.last().close, 0.001)
    }

    @Test
    fun closedBarsOnly_dropsFormingCandleAndKeepsClosed() {
        val barMs = 15 * 60_000L
        val candles = listOf(
            Candle(0L, 2900.0, 2902.0, 2899.0, 2901.0, 100.0),
            Candle(barMs, 2901.0, 2903.0, 2900.0, 2902.0, 110.0),
            Candle(barMs * 2, 2902.0, 2904.0, 2901.0, 2903.0, 120.0)
        )
        // Forming bar only 20% elapsed -> dropped
        val midBar = BasisCalibrator.closedBarsOnly(candles, barMs, barMs * 2 + barMs / 5)
        assertEquals(2, midBar.size)
        assertEquals(barMs, midBar.last().timestampMs)

        // Bar 96% elapsed -> MUST still be dropped (100% close rule)
        val nearClose96 = BasisCalibrator.closedBarsOnly(candles, barMs, barMs * 2 + (barMs * 96L / 100L))
        assertEquals(2, nearClose96.size)
        assertEquals(barMs, nearClose96.last().timestampMs)

        // Bar 99% elapsed -> MUST still be dropped (100% close rule)
        val nearClose99 = BasisCalibrator.closedBarsOnly(candles, barMs, barMs * 2 + (barMs * 99L / 100L))
        assertEquals(2, nearClose99.size)

        // Bar 100% elapsed -> closed and kept
        val exactClose = BasisCalibrator.closedBarsOnly(candles, barMs, barMs * 3)
        assertEquals(3, exactClose.size)
        assertEquals(barMs * 2, exactClose.last().timestampMs)
    }

    @Test
    fun buildSimpleVerdict_mapsStrongBuyConflictAndWait() {
        val zfBuy = TradingSignal(
            idempotencyKey = "ZF-A-1",
            timestampMs = 1_000L,
            expiresAtMs = 900_000L,
            playbook = PlaybookType.A_TREND,
            direction = SignalDirection.BUY,
            entryPrice = 2910.0,
            stopLoss = 2904.0,
            tp1Price = 2920.0,
            tp2Price = 2928.0,
            netRr = 1.6,
            grossRr = 1.67,
            suggestedLots = 0.04,
            riskPctUsed = 0.5,
            atrM15 = 3.0,
            spreadAtSignal = 0.2,
            sRawAtSignal = 0.6,
            sNormAtSignal = 0.35,
            regime = MarketRegime.TRENDING,
            session = MarketSession.LDN_NY_OVERLAP,
            htfBias = "BULLISH",
            smtState = SmtDivergenceState.NONE
        )
        val bocpdBuy = ChallengerSignal(
            engineId = BocpdHawkesEngine.ENGINE_ID,
            engineName = BocpdHawkesEngine.ENGINE_NAME,
            familyTag = "Change-Point",
            timestampMs = 1_000L,
            direction = ApexDirection.BUY,
            convictionPct = 80,
            entryPrice = 2910.0,
            stopLoss = 2904.5,
            tp1Price = 2920.0,
            tp2Price = 2926.0,
            riskUsd = 5.5,
            netRr = 1.75,
            isActionable = true,
            gateReason = "ACTIVE",
            rationale = "Bullish"
        )
        val dfaBuy = ChallengerSignal(
            engineId = DfaOuEngine.ENGINE_ID,
            engineName = DfaOuEngine.ENGINE_NAME,
            familyTag = "Fraktal",
            timestampMs = 1_000L,
            direction = ApexDirection.BUY,
            convictionPct = 76,
            entryPrice = 2910.0,
            stopLoss = 2904.5,
            tp1Price = 2920.0,
            tp2Price = 2926.0,
            riskUsd = 5.5,
            netRr = 1.75,
            isActionable = true,
            gateReason = "ACTIVE",
            rationale = "Bullish"
        )

        val strongSnap = EngineSnapshot(
            activeSignal = zfBuy,
            tournamentSignals = listOf(bocpdBuy, dfaBuy),
            confluence = DualEngineComparison(
                status = ConfluenceStatus.CONFLUENCE_BUY,
                direction = SignalDirection.BUY,
                pairIdempotencyKey = "PAIR-1",
                agreementCount = 2,
                familyCount = 2,
                weightedConfidencePct = 78,
                summary = "Searah"
            )
        )
        val strongVerdict = BasisCalibrator.buildSimpleVerdict(strongSnap)
        assertEquals(SimpleActionVerdict.WAIT, strongVerdict.verdict)
        assertTrue(strongVerdict.oneLineReason.contains("M15 OOS PF 0.57"))

        val validatedSnap = strongSnap.copy(
            h1CoreVerdict = H1CoreVerdict(
                status = H1CoreStatus.BUY_H1,
                direction = ApexDirection.BUY,
                entryPrice = 2920.0,
                stopLoss = 2900.0,
                tp1Price = 2970.0,
                netRr2x = 1.25
            ),
            metaEdge = AurumMetaSignal(
                ready = true,
                verdict = MetaEdgeVerdict.STRONG_BUY,
                direction = ApexDirection.BUY,
                netRr2x = 1.10
            )
        )
        val validatedVerdict = BasisCalibrator.buildSimpleVerdict(validatedSnap)
        assertEquals(SimpleActionVerdict.SINGLE_BUY, validatedVerdict.verdict)
        assertEquals(2920.0, validatedVerdict.entryPrice!!, 0.001)
        assertEquals(2970.0, validatedVerdict.takeProfit!!, 0.001)
        assertEquals(
            SimpleActionVerdict.WAIT,
            BasisCalibrator.buildSimpleVerdict(
                validatedSnap.copy(h1CoreVerdict = validatedSnap.h1CoreVerdict.copy(netRr2x = 0.0))
            ).verdict
        )

        val conflictSnap = strongSnap.copy(
            confluence = strongSnap.confluence.copy(
                status = ConfluenceStatus.CONFLICT,
                direction = null,
                pairIdempotencyKey = null
            )
        )
        assertEquals(SimpleActionVerdict.WAIT, BasisCalibrator.buildSimpleVerdict(conflictSnap).verdict)

        val waitSnap = EngineSnapshot()
        assertEquals(SimpleActionVerdict.WAIT, BasisCalibrator.buildSimpleVerdict(waitSnap).verdict)
    }
}
