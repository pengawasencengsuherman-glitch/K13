package com.example

import com.example.core.AcademicQuantEngines
import com.example.core.AdaptiveWeightTracker
import com.example.core.ApexDirection
import com.example.core.BocpdHawkesEngine
import com.example.core.Candle
import com.example.core.ChallengerSignal
import com.example.core.ConfluenceStatus
import com.example.core.CusumSprtEngine
import com.example.core.DfaOuEngine
import com.example.core.DualEngineConfluence
import com.example.core.EvtGpdEngine
import com.example.core.MarketRegime
import com.example.core.PermEntropyEngine
import com.example.core.QuantTournamentEngine
import com.example.core.SignalDirection
import com.example.core.VpinKyleEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class NewEnginesUpgradeTest {

    private val h1Ms = 60L * 60_000L
    private val baseTs = 1_736_121_600_000L // Mon 2025-01-06 00:00 UTC

    private fun trendSeries(count: Int, stepMs: Long = h1Ms, startPx: Double = 2600.0): List<Candle> {
        var px = startPx
        return List(count) { i ->
            val drift = if (i < count / 2) 1.2 else -1.1
            val wave = sin(i * 0.31) * 2.4
            val open = px
            val close = (px + drift + wave * 0.4).coerceAtLeast(1500.0)
            val high = maxOf(open, close) + 2.5 + (i % 3) * 0.4
            val low = minOf(open, close) - 2.3 - (i % 4) * 0.3
            px = close
            Candle(baseTs + i * stepMs, open, high, low, close, 800.0 + (i % 7) * 90.0)
        }
    }

    @Test
    fun permEntropy_flatTiedCandlesDoNotEmitFalseActionableSignal() {
        val flat = List(120) { i ->
            Candle(baseTs + i * h1Ms, 2650.0, 2652.0, 2648.0, 2650.0, 500.0)
        }
        val sig = PermEntropyEngine.evaluateLatest(flat)
        assertFalse("Flat/tied candles must not trigger false ordinal bias", sig.isActionable)
        assertEquals(ApexDirection.NEUTRAL, sig.direction)
        assertTrue(sig.entryPrice.isFinite() && sig.stopLoss.isFinite())
    }

    @Test
    fun bocpdHawkes_weekendGapAndShortSeriesReturnFiniteStats() {
        val emptyStats = BocpdHawkesEngine.runBacktest(emptyList())
        assertEquals(0, emptyStats.trades)
        assertTrue(emptyStats.netR.isFinite())

        val shortStats = BocpdHawkesEngine.runBacktest(trendSeries(25))
        assertEquals(0, shortStats.trades)
        assertTrue(shortStats.profitFactor.isFinite())

        val part1 = trendSeries(90, startPx = 2600.0)
        val gapStart = part1.last().timestampMs + 48L * h1Ms // 48h weekend gap
        val part2 = List(90) { i ->
            val px = 2680.0 + i * 0.9 + sin(i * 0.4) * 2.0
            Candle(gapStart + i * h1Ms, px - 0.5, px + 3.0, px - 2.5, px + 0.6, 900.0)
        }
        val stats = BocpdHawkesEngine.runBacktest(part1 + part2)
        assertTrue(stats.netR.isFinite())
        assertTrue(stats.profitFactor.isFinite())
        assertTrue(stats.maxDrawdownR.isFinite())
        assertTrue(stats.winRatePct.isFinite())
    }

    @Test
    fun cusumSprt_isZeroLookaheadWhenFutureBarsMutate() {
        val seriesA = trendSeries(150)
        val pivotIdx = 110
        val seriesB = seriesA.mapIndexed { idx, c ->
            if (idx > pivotIdx) c.copy(open = c.open + 500.0, high = c.high + 520.0, low = c.low + 490.0, close = c.close + 510.0)
            else c
        }
        val atPivotA = CusumSprtEngine.evaluateAt(seriesA, pivotIdx)
        val atPivotB = CusumSprtEngine.evaluateAt(seriesB, pivotIdx)
        assertEquals(atPivotA.direction, atPivotB.direction)
        assertEquals(atPivotA.convictionPct, atPivotB.convictionPct)
        assertEquals(atPivotA.entryPrice, atPivotB.entryPrice, 1e-9)
        assertEquals(atPivotA.stopLoss, atPivotB.stopLoss, 1e-9)
    }

    @Test
    fun vpinKyle_zeroVolumeUsesRangeProxyWithoutNanOrCrash() {
        val zeroVol = trendSeries(120).map { it.copy(volume = 0.0) }
        val sig = VpinKyleEngine.evaluateLatest(zeroVol)
        assertTrue(sig.entryPrice.isFinite())
        assertTrue(sig.stopLoss.isFinite())
        assertTrue(sig.tp1Price.isFinite())
        assertTrue(sig.netRr.isFinite())
    }

    @Test
    fun academicQuantEngines_filtersInvalidOhlcBarsSafely() {
        val bars = trendSeries(160).toMutableList()
        bars[80] = Candle(bars[80].timestampMs, 2650.0, 2640.0, 2660.0, 2645.0, 100.0) // high < low
        bars[120] = Candle(bars[120].timestampMs, Double.NaN, 2660.0, 2640.0, 2650.0, 100.0) // NaN
        val sigs = AcademicQuantEngines.evaluateLatest(bars)
        assertEquals(3, sigs.size)
        sigs.forEach { s ->
            assertTrue("entry must be finite for ${s.engineName}", s.entryPrice.isFinite())
            assertTrue("stopLoss must be finite for ${s.engineName}", s.stopLoss.isFinite())
            assertTrue("netRr must be finite for ${s.engineName}", s.netRr.isFinite())
        }
    }

    @Test
    fun dualEngineConfluence_tracksFamilyDiversityAndSameFamilyDampening() {
        fun sig(id: String, name: String, dir: ApexDirection, score: Int = 78) = ChallengerSignal(
            engineId = id,
            engineName = name,
            familyTag = "Test",
            timestampMs = baseTs,
            direction = dir,
            convictionPct = score,
            entryPrice = 2650.0,
            stopLoss = if (dir == ApexDirection.BUY) 2640.0 else 2660.0,
            tp1Price = if (dir == ApexDirection.BUY) 2670.0 else 2630.0,
            tp2Price = if (dir == ApexDirection.BUY) 2680.0 else 2620.0,
            riskUsd = 10.0,
            netRr = 1.9,
            isActionable = dir != ApexDirection.NEUTRAL,
            gateReason = if (dir != ApexDirection.NEUTRAL) "ACTIVE" else "STANDBY",
            rationale = "test"
        )

        val sameFamilyOnly = DualEngineConfluence.compare(
            tournamentSignals = listOf(
                sig(BocpdHawkesEngine.ENGINE_ID, BocpdHawkesEngine.ENGINE_NAME, ApexDirection.BUY),
                sig(CusumSprtEngine.ENGINE_ID, CusumSprtEngine.ENGINE_NAME, ApexDirection.BUY)
            ),
            regime = MarketRegime.TRENDING
        )
        assertEquals(1, sameFamilyOnly.familyCount)
        assertTrue("2 engines from same family must be dampened", sameFamilyOnly.sameFamilyDampened)
        assertFalse("1 family must not be eligible for live alert", sameFamilyOnly.isEligibleForLiveAlert(2))

        val crossFamily = DualEngineConfluence.compare(
            tournamentSignals = listOf(
                sig(BocpdHawkesEngine.ENGINE_ID, BocpdHawkesEngine.ENGINE_NAME, ApexDirection.BUY),
                sig(DfaOuEngine.ENGINE_ID, DfaOuEngine.ENGINE_NAME, ApexDirection.BUY),
                sig(EvtGpdEngine.ENGINE_ID, EvtGpdEngine.ENGINE_NAME, ApexDirection.BUY)
            ),
            regime = MarketRegime.TRENDING
        )
        assertEquals(ConfluenceStatus.CONFLUENCE_BUY, crossFamily.status)
        assertEquals(SignalDirection.BUY, crossFamily.direction)
        assertEquals(3, crossFamily.agreementCount)
        assertEquals(3, crossFamily.familyCount)
        assertTrue(crossFamily.isEligibleForLiveAlert(3))
        assertEquals(11, QuantTournamentEngine.ALL_IDS.size)
        assertEquals(QuantTournamentEngine.ALL_IDS.toSet(), AdaptiveWeightTracker.ENGINE_IDS.toSet())
    }
}
