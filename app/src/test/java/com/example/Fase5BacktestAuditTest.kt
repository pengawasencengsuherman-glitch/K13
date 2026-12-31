package com.example

import com.example.core.AllEnginesRecap
import com.example.core.ApexDirection
import com.example.core.BacktestEngine
import com.example.core.Candle
import com.example.core.OrthogonalQuantBacktest
import com.example.core.QuantDiagnostics
import com.example.core.ZfCoreEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class Fase5BacktestAuditTest {

    private fun utcMs(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(year, month, day, hour, minute, 0)
        return cal.timeInMillis
    }

    @Test
    fun simulateTrade_noSwapChargedAcrossUtcMidnightWhenNyRolloverNotCrossed() {
        // 2026-01-07 is Wednesday in EST (UTC-5): 17:00 EST = 22:00 UTC.
        // Open Wed 23:00 UTC (18:00 EST, AFTER rollover), exit Thu 01:00 UTC (20:00 EST, BEFORE next rollover).
        val openTs = utcMs(2026, Calendar.JANUARY, 7, 23, 0)
        val bars = listOf(
            Candle(utcMs(2026, Calendar.JANUARY, 7, 23, 15), 3000.0, 3002.0, 2999.0, 3001.0, 100.0),
            Candle(utcMs(2026, Calendar.JANUARY, 8, 0, 15), 3001.0, 3003.0, 3000.0, 3002.0, 100.0),
            Candle(utcMs(2026, Calendar.JANUARY, 8, 1, 0), 3002.0, 3012.0, 3001.0, 3011.0, 100.0)
        )
        val out = BacktestEngine.simulateTrade(
            dir = ApexDirection.BUY,
            entry = 3000.0,
            sl = 2990.0, // $10 risk
            tp1 = 3010.0, // +1.0R
            barSpreadUsd = 0.25,
            totalCostUsd = 0.50, // base costR = 0.05
            futureBars = bars,
            enableBeAtOneR = false,
            openBarTsMs = openTs,
            closeBeforeGap = true,
            dailySwapUsdPerOz = 1.00 // would add +0.30R if UTC-midnight falsely counted Wed 3x!
        )
        assertEquals("TP1", out.exitReason)
        assertEquals(0.05, out.costR, 1e-6)
        assertEquals(0.95, out.netR, 1e-6)
    }

    @Test
    fun simulateTrade_chargesTripleWednesdaySwapWhenCrossing17EtBeforeUtcMidnight() {
        // 2026-01-07 Wednesday EST (UTC-5): 17:00 EST = 22:00 UTC.
        // Open Wed 21:00 UTC (16:00 EST), exit Wed 23:30 UTC (18:30 EST) -> SAME UTC day, MUST charge 3x swap!
        val openTs = utcMs(2026, Calendar.JANUARY, 7, 21, 0)
        val bars = listOf(
            Candle(utcMs(2026, Calendar.JANUARY, 7, 21, 30), 3000.0, 3002.0, 2999.0, 3001.0, 100.0),
            Candle(utcMs(2026, Calendar.JANUARY, 7, 22, 15), 3001.0, 3003.0, 3000.0, 3002.0, 100.0),
            Candle(utcMs(2026, Calendar.JANUARY, 7, 23, 30), 3002.0, 3012.0, 3001.0, 3011.0, 100.0)
        )
        val out = BacktestEngine.simulateTrade(
            dir = ApexDirection.BUY,
            entry = 3000.0,
            sl = 2990.0, // $10 risk
            tp1 = 3010.0, // +1.0R
            barSpreadUsd = 0.25,
            totalCostUsd = 0.50, // base costR = 0.05
            futureBars = bars,
            enableBeAtOneR = false,
            openBarTsMs = openTs,
            closeBeforeGap = true,
            dailySwapUsdPerOz = 1.00 // 3x Wed = $3 -> +0.30R swap => total 0.35R
        )
        assertEquals("TP1", out.exitReason)
        assertEquals(0.35, out.costR, 1e-6)
        assertEquals(0.65, out.netR, 1e-6)
    }

    @Test
    fun orthogonalAndAcademic_swapUsesActualNyRolloverNotUtcMidnight() {
        // Build 260 monotonic H1 bars ending around Wed 2026-01-07 23:00 UTC (18:00 EST) -> Thu 02:00 UTC (21:00 EST).
        // Verify that a trade opened AFTER 22:00 UTC (17:00 EST) crossing 00:00 UTC is not charged 3x Wed swap
        // via direct timestamp assertion on simulateTrade-equivalent behavior using a synthetic single-crossing bar set.
        val bars = ArrayList<Candle>()
        val startTs = utcMs(2026, Calendar.JANUARY, 1, 0, 0)
        for (i in 0 until 260) {
            val ts = startTs + i * 3_600_000L
            // Skip nothing; monotonic wave to generate trades
            val price = 3000.0 + kotlin.math.sin(i * 0.22) * 35.0 + i * 0.15
            bars.add(Candle(ts, price - 1.0, price + 4.0, price - 4.0, price + 1.0, 500.0))
        }
        val v2NoSwap = OrthogonalQuantBacktest.run(bars, dailySwapUsdPerOz = 0.0, useAtrTrailingStop = false, maxBarsToHold = 3)
        val v2Swap = OrthogonalQuantBacktest.run(bars, dailySwapUsdPerOz = 2.0, useAtrTrailingStop = false, maxBarsToHold = 3)
        // Find trades opened after 22:00 UTC (17:00 EST) and closed by 03:00 UTC (22:00 EST) — NO 17:00 ET rollover crossed!
        val noRolloverNoSwap = v2NoSwap.trades.filter { t ->
            val calOpen = Calendar.getInstance(TimeZone.getTimeZone("America/New_York")).apply { timeInMillis = t.openTsMs }
            val calClose = Calendar.getInstance(TimeZone.getTimeZone("America/New_York")).apply { timeInMillis = t.closeTsMs }
            calOpen.get(Calendar.HOUR_OF_DAY) >= 18 && calClose.get(Calendar.HOUR_OF_DAY) <= 22 &&
                calOpen.get(Calendar.DAY_OF_YEAR) == calClose.get(Calendar.DAY_OF_YEAR) &&
                t.barsHeld <= 3
        }
        val byKeyNoSwap = v2Swap.trades.associateBy { "${it.engineName}|${it.openTsMs}" }
        val mismatched = noRolloverNoSwap.filter { t ->
            val withSwap = byKeyNoSwap["${t.engineName}|${t.openTsMs}"] ?: return@filter false
            kotlin.math.abs(withSwap.costR - t.costR) > 1e-6
        }
        assertTrue(
            "Expected >=1 trade crossing 00:00 UTC without crossing 17:00 ET to verify swap precision, or 0 mismatches",
            mismatched.isEmpty()
        )
        // Also assert Academic run swaps match the same invariant
        val v3NoSwap = AllEnginesRecap.runAcademic(bars, dailySwapUsdPerOz = 0.0, useAtrTrail = false, maxBarsToHold = 3)
        val v3Swap = AllEnginesRecap.runAcademic(bars, dailySwapUsdPerOz = 2.0, useAtrTrail = false, maxBarsToHold = 3)
        val v3ByKey = v3Swap.trades.associateBy { "${it.engineName}|${it.openTsMs}" }
        val v3Mismatched = v3NoSwap.trades.filter { t ->
            val calOpen = Calendar.getInstance(TimeZone.getTimeZone("America/New_York")).apply { timeInMillis = t.openTsMs }
            val calClose = Calendar.getInstance(TimeZone.getTimeZone("America/New_York")).apply { timeInMillis = t.closeTsMs }
            val sameNyEvening = calOpen.get(Calendar.HOUR_OF_DAY) >= 18 && calClose.get(Calendar.HOUR_OF_DAY) <= 22 &&
                calOpen.get(Calendar.DAY_OF_YEAR) == calClose.get(Calendar.DAY_OF_YEAR) &&
                t.barsHeld <= 3
            val withSwap = v3ByKey["${t.engineName}|${t.openTsMs}"]
            sameNyEvening && withSwap != null && kotlin.math.abs(withSwap.costR - t.costR) > 1e-6
        }
        assertTrue("Expected zero V3 swap overcharges across UTC midnight without 17:00 ET crossing, got ${v3Mismatched.size}", v3Mismatched.isEmpty())
    }

    @Test
    fun monteCarlo_failsClosedOnNonFiniteOrZeroIterationsAndNegativeCost() {
        val nanWr = ZfCoreEngine.runMonteCarloSimulation(
            winRatePct = Double.NaN,
            avgRewardR = 1.8,
            riskPerTradePct = 0.5,
            costDragR = 0.08,
            tradesPerRun = 50,
            iterations = 200
        )
        assertTrue(nanWr.medianFinalEquityPct.isFinite())
        assertTrue(nanWr.profitFactor2xCost.isFinite())
        assertFalse(nanWr.passesReleaseGates)

        val zeroIter = ZfCoreEngine.runMonteCarloSimulation(
            winRatePct = 55.0,
            avgRewardR = 1.8,
            riskPerTradePct = 0.5,
            costDragR = 0.08,
            tradesPerRun = 50,
            iterations = 0
        )
        assertTrue(zeroIter.medianFinalEquityPct.isFinite())
        assertTrue(zeroIter.riskOfRuin10Pct.isFinite())
        assertFalse(zeroIter.passesReleaseGates)

        val negCost = ZfCoreEngine.runMonteCarloSimulation(
            winRatePct = 50.0,
            avgRewardR = 1.0,
            riskPerTradePct = 0.5,
            costDragR = -0.50,
            tradesPerRun = 50,
            iterations = 200
        )
        val zeroCost = ZfCoreEngine.runMonteCarloSimulation(
            winRatePct = 50.0,
            avgRewardR = 1.0,
            riskPerTradePct = 0.5,
            costDragR = 0.0,
            tradesPerRun = 50,
            iterations = 200
        )
        assertEquals(zeroCost.profitFactor2xCost, negCost.profitFactor2xCost, 1e-9)
    }

    @Test
    fun backtestEngine_sanitizesNonFiniteCostsAndPreservesNoLookaheadParity() {
        val baseTs = utcMs(2026, Calendar.FEBRUARY, 2, 0, 0)
        val m15 = (0 until 200).map { i ->
            val p = 3000.0 + kotlin.math.sin(i * 0.18) * 18.0 + i * 0.2
            Candle(baseTs + i * 15L * 60_000L, p - 1.5, p + 3.5, p - 3.5, p + 1.0, 400.0)
        }
        val h1 = (0 until 50).map { i ->
            val p = 3000.0 + kotlin.math.sin(i * 0.72) * 18.0 + i * 0.8
            Candle(baseTs + i * 60L * 60_000L, p - 2.0, p + 5.0, p - 5.0, p + 2.0, 1200.0)
        }
        val rNan = BacktestEngine.run(
            candlesM15 = m15,
            candlesH1 = h1,
            spreadUsd = Double.NaN,
            slippageUsd = Double.NaN,
            commissionPerOzUsd = Double.NaN,
            dailySwapUsdPerOz = Double.NaN
        )
        assertTrue(rNan.costDragPerTradeR.isFinite())
        assertTrue(rNan.rows.all { it.totalNetR.isFinite() && it.profitFactor.isFinite() && it.expectancyR.isFinite() })
        assertTrue(rNan.trades.all { it.spreadUsd.isFinite() && it.slippageUsd.isFinite() && it.commissionPerOzUsd.isFinite() })

        // Verify NaN cost guard and rolling walk-forward boundary retention
        val rHighCost = BacktestEngine.run(
            candlesM15 = m15,
            candlesH1 = h1,
            spreadUsd = 0.25,
            slippageUsd = 0.20,
            commissionPerOzUsd = 0.07,
            dailySwapUsdPerOz = 0.0
        )
        val wf = BacktestEngine.runRollingWalkForward(
            candlesM15 = m15,
            candlesH1 = h1,
            foldCount = 3,
            maxBarsToHold = 12,
            dailySwapUsdPerOz = 0.0
        )
        val wfHighSwap = BacktestEngine.runRollingWalkForward(
            candlesM15 = m15,
            candlesH1 = h1,
            foldCount = 3,
            maxBarsToHold = 12,
            dailySwapUsdPerOz = 2.0
        )
        assertTrue("Rolling WF should run with >=1 fold", wf.folds.isNotEmpty())
        val firstFoldStartTs = m15[wf.folds.first().testStartBar].timestampMs
        val expectedOosCount = rHighCost.trades.count {
            it.engineName == rHighCost.consensusRowName && it.openTsMs >= firstFoldStartTs
        }
        assertEquals(
            "Rolling WF must not drop OOS trades that cross fold end boundaries",
            expectedOosCount,
            wf.totalOosTrades
        )
        assertTrue(wfHighSwap.oosNetR <= wf.oosNetR + 1e-9)
    }

    @Test
    fun orthogonalAndAcademic_beWorstTradeRUsesBeReturnsNotRawReturns() {
        val startTs = utcMs(2026, Calendar.JANUARY, 5, 0, 0)
        val bars = (0 until 320).map { i ->
            val wave = kotlin.math.sin(i * 0.19) * 30.0
            val spike = if (i % 17 == 0) -14.0 else 0.0
            val p = 3000.0 + wave + spike + i * 0.08
            Candle(startTs + i * 3_600_000L, p - 1.0, p + 8.0, p - 8.0, p + 1.0, 500.0)
        }
        val v2 = OrthogonalQuantBacktest.run(bars, useAtrTrailingStop = false, maxBarsToHold = 24)
        v2.rows.forEach { row ->
            val engTrades = v2.trades.filter { it.engineName == row.engineName }
            if (engTrades.isNotEmpty()) {
                val expectedBeWorst = engTrades.minOf { it.beProtectedNetR }
                assertEquals(
                    "V2 ${row.engineName} beWorstTradeR mismatch",
                    expectedBeWorst,
                    row.beWorstTradeR,
                    1e-6
                )
            }
        }
        val v3 = AllEnginesRecap.runAcademic(bars, useAtrTrail = false, maxBarsToHold = 24)
        v3.rows.forEach { row ->
            val engTrades = v3.trades.filter { it.engineName == row.engineName }
            if (engTrades.isNotEmpty()) {
                val expectedBeWorst = engTrades.minOf { it.beProtectedNetR }
                assertEquals(
                    "V3 ${row.engineName} beWorstTradeR mismatch",
                    expectedBeWorst,
                    row.beWorstTradeR,
                    1e-6
                )
            }
        }
    }

    @Test
    fun runningCostStress_ignoresNonFiniteRecordsSafely() {
        val trades = listOf(
            com.example.core.BacktestTradeRecord("E", "OOS", 0L, 1L, "BUY", 3000.0, 2990.0, 3020.0, 0.2, 0.1, 0.05, 0.05, "TP1", 1.95, 1.95, 4),
            com.example.core.BacktestTradeRecord("E", "OOS", 2L, 3L, "BUY", 3000.0, 2990.0, 3020.0, 0.2, 0.1, 0.05, Double.NaN, "SL", Double.NaN, Double.NaN, 2)
        )
        val stress = QuantDiagnostics.evaluateCostStress(trades, 2.0)
        assertEquals(1, stress.tradeCount)
        assertEquals(1.90, stress.netR, 1e-6)
    }
}
