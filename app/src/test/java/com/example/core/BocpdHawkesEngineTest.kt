package com.example.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class BocpdHawkesEngineTest {

    private fun steadyRangeCandles(count: Int, startPrice: Double = 3000.0): MutableList<Candle> {
        val list = ArrayList<Candle>(count)
        val baseTs = 1_750_000_000_000L
        var price = startPrice
        for (i in 0 until count) {
            val delta = sin(i * 0.7) * 1.4
            val o = price
            val c = price + delta
            val h = maxOf(o, c) + 1.2
            val l = minOf(o, c) - 1.2
            list.add(Candle(baseTs + i * 3_600_000L, o, h, l, c, 100.0))
            price = c
        }
        return list
    }

    @Test
    fun failClosed_onEmptyWarmupAndCorruptCandles() {
        val emptySig = BocpdHawkesEngine.evaluateLatest(emptyList())
        assertFalse(emptySig.isActionable)
        assertEquals(ApexDirection.NEUTRAL, emptySig.direction)

        val shortSig = BocpdHawkesEngine.evaluateLatest(steadyRangeCandles(25))
        assertFalse(shortSig.isActionable)
        assertEquals("WARMUP", shortSig.gateReason)

        val corrupt = listOf(
            Candle(1_000L, Double.NaN, 3005.0, 2995.0, 3001.0, 10.0),
            Candle(2_000L, -10.0, 5.0, -20.0, 0.0, 10.0),
            Candle(3_000L, 3000.0, 2990.0, 3010.0, 3000.0, 10.0) // high < low
        )
        val badSig = BocpdHawkesEngine.evaluateLatest(corrupt)
        assertFalse(badSig.isActionable)
        assertEquals("INVALID_DATA", badSig.gateReason)
        assertTrue(badSig.netRr.isFinite())
        assertTrue(badSig.changePointProb.isFinite())
        assertTrue(badSig.hawkesLambda.isFinite())
        assertTrue(badSig.semivarianceSkew.isFinite())
    }

    @Test
    fun strictCausality_mutatingFutureBarsDoesNotAlterHistoricalSignal() {
        val barsA = steadyRangeCandles(140)
        // Add a realistic directional burst around index 95..98
        var p = barsA[94].close
        for (i in 95..98) {
            val o = p
            val c = p + 14.0
            barsA[i] = Candle(barsA[i].timestampMs, o, c + 3.0, o - 1.0, c, 250.0)
            p = c
        }
        val barsB = barsA.toMutableList()
        // Wildly mutate everything strictly AFTER index 98
        for (i in 99 until barsB.size) {
            barsB[i] = Candle(barsB[i].timestampMs, 4200.0, 4400.0, 4100.0, 4350.0, 9999.0)
        }

        val sigA = BocpdHawkesEngine.evaluateAt(barsA, 98, spreadUsd = 0.25, slippageUsd = 0.20, commissionPerOzUsd = 0.07)
        val sigB = BocpdHawkesEngine.evaluateAt(barsB, 98, spreadUsd = 0.25, slippageUsd = 0.20, commissionPerOzUsd = 0.07)

        assertEquals(sigA, sigB)
    }

    @Test
    fun bocpd_detectsAbruptRegimeShift() {
        val quiet = steadyRangeCandles(80)
        val baselineSig = BocpdHawkesEngine.evaluateLatest(quiet)

        // Append abrupt mean/volatility regime jump
        var p = quiet.last().close
        val shifted = quiet.toMutableList()
        val lastTs = quiet.last().timestampMs
        for (k in 1..2) {
            val o = p
            val c = p + 28.0
            shifted.add(Candle(lastTs + k * 3_600_000L, o, c + 4.0, o - 1.0, c, 400.0))
            p = c
        }
        val shiftSig = BocpdHawkesEngine.evaluateLatest(shifted)

        assertTrue(
            "Expected P(cp) to rise sharply on regime shift (baseline=${baselineSig.changePointProb}, shift=${shiftSig.changePointProb})",
            shiftSig.changePointProb > baselineSig.changePointProb + 0.10
        )
    }

    @Test
    fun hawkes_filtersIsolatedSingleSpike_butConfirmsClusteredBurst() {
        val base = steadyRangeCandles(90)
        val lastTs = base.last().timestampMs
        val lastClose = base.last().close

        // Single isolated spike after calm market
        val isolated = base.toMutableList()
        isolated.add(
            Candle(lastTs + 3_600_000L, lastClose, lastClose + 22.0, lastClose - 1.0, lastClose + 19.0, 500.0)
        )
        val isolatedSig = BocpdHawkesEngine.evaluateLatest(isolated)
        assertTrue("Isolated spike should be flagged", isolatedSig.isIsolatedSpike)
        assertFalse("Isolated spike must not trigger actionable entry", isolatedSig.isActionable)
        assertEquals("ISOLATED_SPIKE", isolatedSig.gateReason)

        // Clustered institutional burst (3 aligned jumps within 4 bars)
        val clustered = base.toMutableList()
        var p = lastClose
        for (k in 1..3) {
            val o = p
            val c = p + 18.0
            clustered.add(Candle(lastTs + k * 3_600_000L, o, c + 3.5, o - 0.8, c, 450.0))
            p = c
        }
        val clusterSig = BocpdHawkesEngine.evaluateLatest(clustered)
        assertFalse("Clustered burst must not be rejected as isolated spike", clusterSig.isIsolatedSpike)
        assertTrue("Clustered lambda (${clusterSig.hawkesLambda}) should exceed isolated (${isolatedSig.hawkesLambda})", clusterSig.hawkesLambda > isolatedSig.hawkesLambda)
        assertTrue("Clustered bullish burst should be actionable BUY (got ${clusterSig.direction}, gate=${clusterSig.gateReason}, cp=${clusterSig.changePointProb}, lam=${clusterSig.hawkesLambda}, skew=${clusterSig.semivarianceSkew})", clusterSig.isActionable)
        assertEquals(ApexDirection.BUY, clusterSig.direction)
        assertTrue(clusterSig.stopLoss < clusterSig.entryPrice)
        assertTrue(clusterSig.tp1Price > clusterSig.entryPrice)
    }

    @Test
    fun semivarianceSkew_discriminatesBullishVsBearishExpansion() {
        val bull = steadyRangeCandles(80)
        var bp = bull.last().close
        val bTs = bull.last().timestampMs
        for (k in 1..4) {
            val o = bp
            val c = bp + 16.0
            bull.add(Candle(bTs + k * 3_600_000L, o, c + 5.0, o - 0.5, c, 300.0))
            bp = c
        }

        val bear = steadyRangeCandles(80)
        var sp = bear.last().close
        val sTs = bear.last().timestampMs
        for (k in 1..4) {
            val o = sp
            val c = sp - 16.0
            bear.add(Candle(sTs + k * 3_600_000L, o, o + 0.5, c - 5.0, c, 300.0))
            sp = c
        }

        val bullSig = BocpdHawkesEngine.evaluateLatest(bull)
        val bearSig = BocpdHawkesEngine.evaluateLatest(bear)

        assertTrue("Bull skew should be positive (${bullSig.semivarianceSkew})", bullSig.semivarianceSkew > 0.20)
        assertTrue("Bear skew should be negative (${bearSig.semivarianceSkew})", bearSig.semivarianceSkew < -0.20)
    }

    @Test
    fun backtest_costStress2xIsWorseOrEqualAndFinite() {
        val series = steadyRangeCandles(100)
        var p = series.last().close
        var ts = series.last().timestampMs
        // Synthesize 3 distinct multi-bar bursts separated by calm phases
        repeat(3) { cycle ->
            val dir = if (cycle % 2 == 0) 1.0 else -1.0
            // 3-bar burst
            for (k in 1..3) {
                ts += 3_600_000L
                val o = p
                val c = p + dir * 16.0
                val h = maxOf(o, c) + 2.5
                val l = minOf(o, c) - 2.5
                series.add(Candle(ts, o, h, l, c, 320.0))
                p = c
            }
            // Follow-through drift so TP1 can resolve
            for (k in 1..20) {
                ts += 3_600_000L
                val o = p
                val c = p + dir * 3.5 + sin(k * 0.9) * 1.2
                val h = maxOf(o, c) + 2.0
                val l = minOf(o, c) - 2.0
                series.add(Candle(ts, o, h, l, c, 150.0))
                p = c
            }
            // Calm reset phase
            for (k in 1..20) {
                ts += 3_600_000L
                val o = p
                val c = p + sin(k * 0.7) * 1.0
                val h = maxOf(o, c) + 1.1
                val l = minOf(o, c) - 1.1
                series.add(Candle(ts, o, h, l, c, 100.0))
                p = c
            }
        }

        val r1 = BocpdHawkesEngine.runBacktest(series, spreadUsd = 0.25, slippageUsd = 0.20, commissionPerOzUsd = 0.07, costMultiplier = 1.0)
        val r2 = BocpdHawkesEngine.runBacktest(series, spreadUsd = 0.25, slippageUsd = 0.20, commissionPerOzUsd = 0.07, costMultiplier = 2.0)

        assertTrue(r1.netR.isFinite())
        assertTrue(r2.netR.isFinite())
        assertTrue(r1.profitFactor.isFinite())
        assertTrue(r2.profitFactor.isFinite())
        assertTrue(r1.maxDrawdownR.isFinite() && r1.maxDrawdownR >= 0.0)
        assertTrue(r2.maxDrawdownR.isFinite() && r2.maxDrawdownR >= 0.0)
        assertTrue("Expected at least 1 trade in synthetic burst series (got ${r1.trades})", r1.trades >= 1)
        assertTrue("2x cost NetR (${r2.netR}) should be <= 1x cost NetR (${r1.netR})", r2.netR <= r1.netR + 1e-6)
    }
}
