package com.example.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class H1CoreAndWalkForwardTest {

    private fun buildTrendingH1Bars(count: Int = 260, startPrice: Double = 2400.0, step: Double = 2.5): List<Candle> {
        val baseTs = 1_735_689_600_000L // 2025-01-01T00:00Z
        return (0 until count).map { i ->
            val o = startPrice + i * step
            val c = o + step * 0.9
            Candle(
                timestampMs = baseTs + i * 3_600_000L,
                open = o,
                high = c + 1.2,
                low = o - 0.8,
                close = c,
                volume = 1000.0 + i
            )
        }
    }

    private fun buildSyntheticM15Bars(count: Int, startPrice: Double = 2400.0): List<Candle> {
        val baseTs = 1_735_689_600_000L
        return (0 until count).map { i ->
            val wave = kotlin.math.sin(i / 6.0) * 8.0 + i * 0.04
            val o = startPrice + wave
            val c = o + if (i % 2 == 0) 1.5 else -1.2
            Candle(
                timestampMs = baseTs + i * 900_000L,
                open = o,
                high = maxOf(o, c) + 2.0,
                low = minOf(o, c) - 2.0,
                close = c,
                volume = 500.0 + (i % 10) * 20.0
            )
        }
    }

    @Test
    fun optionalChopFilterBlocksWhenAdxOrEr20BelowThreshold() {
        val cfg = H1CoreGateConfig(minAdxForTrend = 20.0, minEr20ForTrend = 0.25)
        val lowAdx = H1CoreRegimeMetrics(
            adx14 = 16.0, er20 = 0.45, ema200 = 2500.0, ema50 = 2550.0, emaMacro = 2500.0,
            lastClose = 2600.0, isAboveEma200 = true, isChop = true,
            cost1xUsd = 0.49, cost2xUsd = 0.98, cost2xToSlRatio = 0.08, passesCost2xStress = true
        )
        val (status1, _) = H1RegimeGate.checkDirection(ApexDirection.BUY, lowAdx, slDistanceUsd = 12.0, gateConfig = cfg)
        assertEquals(H1CoreStatus.FILTERED_CHOP, status1)

        val okCausal = H1CoreEngine.passesCausalGateAt(
            adx14 = 24.0,
            er20 = 0.20,
            close = 2600.0,
            ema50 = 2550.0,
            emaMacro = 2500.0,
            emaMacroSlopeDown = false,
            directionInt = 1,
            slDistanceUsd = 12.0,
            cost1xUsd = 0.49,
            gateConfig = cfg
        )
        assertFalse("ER20 < 0.25 must be blocked when optional chop filter is enabled", okCausal)
    }

    @Test
    fun macroBearFilterAllowsSellOnlyInConfirmedDowntrend() {
        val cfg = H1CoreGateConfig()
        val nonBearMetrics = H1CoreRegimeMetrics(
            adx14 = 24.0, er20 = 0.30, ema200 = 2500.0, ema50 = 2540.0, emaMacro = 2500.0,
            emaMacroPeriodUsed = 480, emaMacroSlopeDown = false, isMacroBearConfirmed = false,
            lastClose = 2600.0, isAboveEma200 = true, isChop = false,
            cost1xUsd = 0.49, cost2xUsd = 0.98, cost2xToSlRatio = 0.08, passesCost2xStress = true
        )
        val (blockedStatus, reason) = H1RegimeGate.checkDirection(ApexDirection.SELL, nonBearMetrics, 18.0, cfg)
        assertEquals(H1CoreStatus.FILTERED_COUNTER_TREND, blockedStatus)
        assertNotNull(reason)

        // BUY in same regime passes
        val (buyStatus, _) = H1RegimeGate.checkDirection(ApexDirection.BUY, nonBearMetrics, 18.0, cfg)
        assertEquals(null, buyStatus)

        // Confirmed Macro-Bear (ADX >= 30) allows SELL
        val bearMetrics = nonBearMetrics.copy(
            adx14 = 32.0, ema50 = 2420.0, emaMacro = 2500.0, lastClose = 2380.0,
            emaMacroSlopeDown = true, isMacroBearConfirmed = true, isAboveEma200 = false
        )
        val (bearStatus, _) = H1RegimeGate.checkDirection(ApexDirection.SELL, bearMetrics, 18.0, cfg)
        assertEquals(null, bearStatus)
    }

    @Test
    fun costStress2xBlocksTightStopLoss() {
        val cfg = H1CoreGateConfig(maxCost2xToSlRatio = 0.22, minNetRrAt2xCost = 1.05)
        val badCost = H1CoreRegimeMetrics(
            adx14 = 30.0, er20 = 0.45, ema200 = 2500.0, ema50 = 2550.0, emaMacro = 2500.0,
            lastClose = 2600.0, isAboveEma200 = true, isChop = false,
            cost1xUsd = 0.80, cost2xUsd = 1.60, cost2xToSlRatio = 0.40, passesCost2xStress = false
        )
        val (status, _) = H1RegimeGate.checkDirection(ApexDirection.BUY, badCost, slDistanceUsd = 4.0, gateConfig = cfg)
        assertEquals(H1CoreStatus.COST_STRESS_BLOCKED, status)
    }

    @Test
    fun h1CoreVerdictUsesCore4WideStopAndTp1_2_5R() {
        val shortBars = buildTrendingH1Bars(count = 100)
        val warmup = H1CoreEngine.evaluateLatest(shortBars, emptyList(), emptyList(), 0.22, 0.20, 0.07)
        assertFalse(warmup.warmupReady)
        assertEquals(H1CoreStatus.NEUTRAL, warmup.status)
        assertEquals(4, warmup.members.size)

        val bars = buildTrendingH1Bars(count = 260)
        val last = bars.last()
        val voltBuy = AcademicEngineSignal(
            engineName = AcademicQuantEngines.NAME_VOLTGT,
            tactic = "TSMOM",
            timestampMs = last.timestampMs,
            direction = ApexDirection.BUY,
            entryPrice = last.close,
            stopLoss = last.close - 15.0,
            tp1Price = last.close + 30.0,
            tp2Price = last.close + 48.0,
            riskUsd = 15.0,
            netRr = 1.9,
            readout = "BUY",
            isActionable = true
        )
        val pulseSell = OrthogonalEngineSignal(
            engineName = OrthogonalQuantEngines.NAME_PULSE_V,
            tactic = "Squeeze",
            timestampMs = last.timestampMs,
            direction = ApexDirection.SELL,
            entryPrice = last.close,
            stopLoss = last.close + 15.0,
            tp1Price = last.close - 30.0,
            tp2Price = last.close - 48.0,
            riskUsd = 15.0,
            netRr = 1.9,
            readout = "SELL",
            isActionable = true
        )

        val conflict = H1CoreEngine.evaluateLatest(bars, listOf(voltBuy), listOf(pulseSell), 0.22, 0.20, 0.07)
        assertEquals(H1CoreStatus.SIAGA_H1, conflict.status)
        assertEquals(1, conflict.buyCount)
        assertEquals(1, conflict.sellCount)

        val pulseBuy = pulseSell.copy(
            direction = ApexDirection.BUY,
            stopLoss = last.close - 15.0,
            tp1Price = last.close + 30.0,
            tp2Price = last.close + 48.0
        )
        val validBuy = H1CoreEngine.evaluateLatest(bars, listOf(voltBuy), listOf(pulseBuy), 0.22, 0.20, 0.07)
        assertEquals(H1CoreStatus.BUY_H1, validBuy.status)
        assertEquals(2, validBuy.activeCount)
        assertEquals(4, validBuy.members.size)
        val expectedSlDist = Indicators.wilderAtr(bars, 14) * 4.0
        assertEquals(last.close - expectedSlDist, validBuy.stopLoss ?: 0.0, 0.05)
        assertEquals(last.close + expectedSlDist * 2.5, validBuy.tp1Price ?: 0.0, 0.05)
        assertTrue(validBuy.netRr2x > 1.8)
    }

    @Test
    fun core4BacktestRunsCleanlyOnTrendingSeries() {
        val bars = buildTrendingH1Bars(count = 750, startPrice = 2000.0, step = 1.8)
        val spread = 0.22
        val (trades, wf) = H1CoreEngine.backtestCoreQuad(
            bars,
            spreadUsd = spread,
            costMultiplier = 2.0,
            gapThresholdMs = 0L
        )
        assertTrue("Expected positive-edge trades on smooth trend", trades.isNotEmpty())
        assertEquals(2.0, wf.costMultiplier, 0.001)
        assertEquals(4, wf.folds.size)
        trades.forEach { trade ->
            val entryIndex = bars.indexOfFirst { it.timestampMs == trade.openTsMs }
            val entryBar = bars[entryIndex]
            val effectiveSpread = spread * 2.0 *
                if (MarketSessionClock.isNyRolloverBlackout(entryBar.timestampMs)) 2.5 else 1.0
            val expectedEntry = entryBar.open + if (trade.direction == "BUY") effectiveSpread / 2.0 else -effectiveSpread / 2.0
            assertEquals("Recorded entry must include its ask/bid spread fill", expectedEntry, trade.entryPrice, 1e-6)
            val expectedRisk = maxOf(
                Indicators.wilderAtr(bars.take(entryIndex), 14) * 4.0,
                OrthogonalQuantEngines.MIN_RISK_USD
            )
            assertEquals(
                "SL risk must be measured from the actual fill",
                expectedRisk,
                kotlin.math.abs(trade.entryPrice - trade.stopLoss),
                1e-5
            )
            assertEquals(
                "TP distance must retain configured RR from the actual fill",
                kotlin.math.abs(trade.entryPrice - trade.stopLoss) * 2.5,
                kotlin.math.abs(trade.tp1Price - trade.entryPrice),
                1e-5
            )
        }
    }

    @Test
    fun walkForwardQuartileComputesTopRemovalAndDeterministicBootstrap() {
        val baseTs = 1_735_689_600_000L
        val trades = (0 until 240).map { i ->
            val rawR = when {
                i % 3 == 0 -> 2.40
                i % 17 == 0 -> 2.45
                else -> -1.05
            }
            BacktestTradeRecord(
                engineName = AcademicQuantEngines.NAME_VOLTGT,
                segment = "FULL",
                openTsMs = baseTs + i * 3_600_000L,
                closeTsMs = baseTs + (i + 2) * 3_600_000L,
                direction = "BUY",
                entryPrice = 2500.0,
                stopLoss = 2480.0,
                tp1Price = 2550.0,
                spreadUsd = 0.22,
                slippageUsd = 0.20,
                commissionPerOzUsd = 0.07,
                costR = 0.04,
                exitReason = if (rawR > 0) "TP1" else "SL",
                rawNetR = rawR,
                beProtectedNetR = rawR,
                barsHeld = 2
            )
        }
        val s1 = WalkForwardQuartileCalculator.compute(trades, "Core-4 H1", costMultiplier = 1.0)
        val s2 = WalkForwardQuartileCalculator.compute(trades, "Core-4 H1", costMultiplier = 1.0)
        assertEquals(4, s1.folds.size)
        assertEquals(240, s1.totalTrades)
        assertTrue(s1.top3RemovedNetR < s1.totalNetR)
        assertTrue(s1.top5RemovedNetR < s1.top3RemovedNetR)
        assertTrue("Deterministic seed must produce identical Bootstrap L95", abs(s1.bootstrapL95ExpR - s2.bootstrapL95ExpR) < 1e-12)

        val s2x = WalkForwardQuartileCalculator.compute(trades, "Core-4 H1", costMultiplier = 2.0)
        assertTrue("2x cost multiplier must reduce total net R", s2x.totalNetR < s1.totalNetR)
    }

    @Test
    fun backtestEngineSupportsFullHistoryAndCostMultiplier() {
        val m15 = buildSyntheticM15Bars(count = 1650)
        val h1 = buildTrendingH1Bars(count = 260)

        val capped = BacktestEngine.run(candlesM15 = m15, candlesH1 = h1, fullHistory = false, costMultiplier = 1.0, useAllEnginesRecap = true)
        val full = BacktestEngine.run(candlesM15 = m15, candlesH1 = h1, fullHistory = true, costMultiplier = 2.0, useAllEnginesRecap = true)

        assertEquals(21, capped.rows.size)
        assertEquals(21, full.rows.size)
        assertTrue(full.barsTested >= capped.barsTested)
        assertFalse(capped.fullHistoryMode)
        assertTrue(full.fullHistoryMode)
        assertEquals(2.0, full.costMultiplier, 0.001)
    }

    @Test
    fun muteM15V1AlertsDefaultsTrue() {
        val cfg = EngineConfig()
        assertTrue("M15 V1 alerts must default to muted (shadow-only)", cfg.muteM15V1Alerts)
    }

    @Test
    fun versionCodeAndVersionNameMatchFrozenContract() {
        assertEquals("4.8", com.example.BuildConfig.VERSION_NAME)
        assertEquals(18, com.example.BuildConfig.VERSION_CODE)
    }
}
