package com.example

import com.example.core.AdaptiveWeightTracker
import com.example.core.ApexDirection
import com.example.core.ApkAuditGrade
import com.example.core.ApkSyncAuditEngine
import com.example.core.AuditSeverity
import com.example.core.AurumMetaEdgeEngine
import com.example.core.AurumMetaSignal
import com.example.core.Candle
import com.example.core.ChallengerSignal
import com.example.core.EngineConfig
import com.example.core.EnginePerfStat
import com.example.core.EngineSnapshot
import com.example.core.FeedSource
import com.example.core.GlobalSafetyCheck
import com.example.core.LiveQuote
import com.example.core.MarketSession
import com.example.core.MetaEdgeBacktestEngine
import com.example.core.MetaEdgeVerdict
import com.example.core.QuantTournamentEngine
import com.example.core.TournamentLiveRow
import com.example.core.TournamentStatus
import com.example.core.priorReturnSigma
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln
import kotlin.math.sqrt

class MetaEdgeAndSyncAuditTest {

    private fun buildTrendH1(
        count: Int,
        startPrice: Double = 2650.0,
        driftPerBar: Double = 2.8,
        endTsMs: Long = 1_735_000_000_000L
    ): List<Candle> {
        val hourMs = 3_600_000L
        val startTs = endTsMs - (count.toLong() + 2L) * hourMs
        var price = startPrice
        return List(count) { i ->
            val wave = if (i % 5 == 0) -0.45 * driftPerBar else 0.25 * driftPerBar
            val open = price
            val close = (open + driftPerBar + wave).coerceAtLeast(100.0)
            val high = maxOf(open, close) + 2.2
            val low = minOf(open, close) - 1.4
            price = close
            Candle(
                timestampMs = startTs + i * hourMs,
                open = open,
                high = high,
                low = low,
                close = close,
                volume = 1200.0 + (i % 7) * 80.0
            )
        }
    }

    private fun buildCleanOrthSignals(tsMs: Long, dir: ApexDirection = ApexDirection.BUY): List<ChallengerSignal> =
        QuantTournamentEngine.ALL_IDS.map { id ->
            ChallengerSignal(
                engineId = id,
                engineName = id,
                familyTag = "Test",
                timestampMs = tsMs,
                direction = dir,
                entryPrice = 2700.0,
                stopLoss = if (dir == ApexDirection.BUY) 2685.0 else 2715.0,
                tp1Price = if (dir == ApexDirection.BUY) 2728.0 else 2672.0,
                tp2Price = if (dir == ApexDirection.BUY) 2742.0 else 2658.0,
                riskUsd = 15.0,
                netRr = 1.8,
                convictionPct = 72,
                isActionable = true,
                gateReason = "OK"
            )
        }

    @Test
    fun metaEdgeReturnsWarmupBelow64Bars() {
        val bars = buildTrendH1(count = 40)
        val res = AurumMetaEdgeEngine.evaluate(candlesH1 = bars)
        assertFalse(res.ready)
        assertEquals(40, res.barsUsed)
        assertEquals(MetaEdgeVerdict.WAIT_NEUTRAL, res.verdict)
        assertFalse(res.isActionable)
    }

    @Test
    fun metaEdgeProducesValidBullAndBearGeometryWithOrderedBreakEvenWr() {
        val bullBars = buildTrendH1(count = 96, driftPerBar = 3.2)
        val bullSignals = buildCleanOrthSignals(bullBars.last().timestampMs, ApexDirection.BUY)
        val bull = AurumMetaEdgeEngine.evaluate(
            candlesH1 = bullBars,
            session = MarketSession.LDN_NY_OVERLAP,
            tournamentSignals = bullSignals
        )
        assertTrue(bull.ready)
        assertTrue(bull.efficiencyAxis > 0)
        assertTrue(bull.coherenceAxis > 0)
        assertTrue(bull.breakevenWr1xPct < bull.breakevenWr2xPct)
        assertTrue(bull.isActionable)
        assertEquals(ApexDirection.BUY, bull.direction)
        assertTrue(bull.stopLoss < bull.entryPrice && bull.tp1Price > bull.entryPrice && bull.tp2Price > bull.tp1Price)
        assertTrue(bull.stopLoss.isFinite() && bull.tp1Price.isFinite() && bull.tp2Price.isFinite())

        val bearBars = buildTrendH1(count = 96, startPrice = 2900.0, driftPerBar = -3.2)
        val bearSignals = buildCleanOrthSignals(bearBars.last().timestampMs, ApexDirection.SELL)
        val bear = AurumMetaEdgeEngine.evaluate(
            candlesH1 = bearBars,
            session = MarketSession.LDN_NY_OVERLAP,
            tournamentSignals = bearSignals
        )
        assertTrue(bear.ready)
        assertTrue(bear.efficiencyAxis < 0)
        assertTrue(bear.coherenceAxis < 0)
        assertTrue(bear.isActionable)
        assertEquals(ApexDirection.SELL, bear.direction)
        assertTrue(bear.stopLoss > bear.entryPrice && bear.tp1Price < bear.entryPrice && bear.tp2Price < bear.tp1Price)
    }

    @Test
    fun metaEdgeBlocksOnSafetySessionAndCost() {
        val bars = buildTrendH1(count = 96, driftPerBar = 3.0)
        val sigs = buildCleanOrthSignals(bars.last().timestampMs, ApexDirection.BUY)

        val safetyBlocked = AurumMetaEdgeEngine.evaluate(
            candlesH1 = bars,
            globalSafety = GlobalSafetyCheck(false, "NEWS_WINDOW"),
            tournamentSignals = sigs
        )
        assertEquals(MetaEdgeVerdict.BLOCKED_SAFETY, safetyBlocked.verdict)

        val rolloverBlocked = AurumMetaEdgeEngine.evaluate(
            candlesH1 = bars,
            session = MarketSession.ROLLOVER_BLACKOUT,
            tournamentSignals = sigs
        )
        assertEquals(MetaEdgeVerdict.BLOCKED_SESSION, rolloverBlocked.verdict)

        val weekendBlocked = AurumMetaEdgeEngine.evaluate(
            candlesH1 = bars,
            session = MarketSession.WEEKEND_STANDBY,
            tournamentSignals = sigs
        )
        assertEquals(MetaEdgeVerdict.BLOCKED_SESSION, weekendBlocked.verdict)

        val costBlocked = AurumMetaEdgeEngine.evaluate(
            candlesH1 = bars,
            spreadUsd = 3.50,
            slippageUsd = 1.50,
            commissionPerOzUsd = 0.80,
            tournamentSignals = sigs
        )
        assertEquals(MetaEdgeVerdict.BLOCKED_COST, costBlocked.verdict)
    }

    @Test
    fun metaEdgeBlueprintAppliesClampedBrokerOffset() {
        val sig = AurumMetaSignal(
            ready = true,
            verdict = MetaEdgeVerdict.STRONG_BUY,
            direction = ApexDirection.BUY,
            edgeScore = 62,
            confidencePct = 78,
            entryPrice = 2700.0,
            stopLoss = 2685.0,
            tp1Price = 2728.5,
            tp2Price = 2743.5,
            riskUsd = 15.0,
            netRr1x = 1.75,
            netRr2x = 1.55,
            breakevenWr1xPct = 36.0,
            breakevenWr2xPct = 39.0,
            quarterKellyPct = 0.45,
            recommendedRiskPct = 0.45,
            invalidationNote = "Close H1 < 2685.00"
        )
        val text = sig.formatTradeBlueprint(brokerOffsetUsd = 12.0) // clamped to +5.0
        assertTrue("Expected clamped entry 2705.00 in:\n$text", text.contains("2705.00"))
        assertTrue("Expected clamped SL 2690.00 in:\n$text", text.contains("2690.00"))
        assertTrue("Expected calibrated broker line in:\n$text", text.contains("+5.00 USD"))
    }

    @Test
    fun robustSigmaAndPriorReturnSigmaResistExtremeSpike() {
        val clean = buildTrendH1(count = 72, driftPerBar = 1.2)
        val spiked = clean.toMutableList()
        val spikeIdx = spiked.size - 10
        val prev = spiked[spikeIdx - 1]
        val spikeClose = prev.close * 1.15 // +15% freak candle
        spiked[spikeIdx] = prev.copy(
            timestampMs = prev.timestampMs + 3_600_000L,
            open = prev.close,
            high = spikeClose * 1.005,
            low = prev.close * 0.998,
            close = spikeClose
        )

        val cleanRobust = AurumMetaEdgeEngine.computeRobustSigma(clean, clean.lastIndex, 64)
        val spikedRobust = AurumMetaEdgeEngine.computeRobustSigma(spiked, spiked.lastIndex, 64)
        assertTrue(
            "Robust sigma should stay within 1.8x after a single +15% spike (clean=$cleanRobust, spiked=$spikedRobust)",
            spikedRobust < cleanRobust * 1.8
        )

        // Compare MAD-winsorized priorReturnSigma vs naive RMS on the spiked series
        var naiveSumSq = 0.0
        var n = 0
        for (i in (spiked.lastIndex - 63)..spiked.lastIndex) {
            val r = ln(spiked[i].close / spiked[i - 1].close)
            naiveSumSq += r * r
            n++
        }
        val naiveRms = sqrt(naiveSumSq / n)
        val madSigma = priorReturnSigma(spiked, spiked.lastIndex, 64)
        assertTrue(
            "MAD priorReturnSigma ($madSigma) must be dramatically smaller than naive RMS ($naiveRms)",
            madSigma < naiveRms * 0.5
        )
    }

    @Test
    fun apkSyncAuditDetectsHealthyAndFaultyStates() {
        val nowMs = 1_735_000_000_000L
        val h1 = buildTrendH1(count = 80, endTsMs = nowMs)
        val m15 = List(60) { i ->
            val p = 2700.0 + i * 0.4
            Candle(nowMs - (62L - i) * 900_000L, p, p + 1.0, p - 0.8, p + 0.2, 500.0)
        }
        val quote = LiveQuote(
            bid = 2720.0,
            ask = 2720.25,
            quoteTimestampMs = nowMs - 2_000L,
            receivedAtMs = nowMs,
            source = FeedSource.SWISSQUOTE_BBO,
            isEstimatedSpread = false
        )
        val signals = buildCleanOrthSignals(h1.last().timestampMs)
        val liveRows = QuantTournamentEngine.ALL_IDS.mapIndexed { idx, id ->
            TournamentLiveRow(
                rank = idx + 1,
                engineId = id,
                engineName = id,
                familyTag = "Test",
                status = TournamentStatus.WARMUP,
                eliminationReason = null,
                stat = EnginePerfStat(),
                openDirLabel = null,
                openMovedToBe = false,
                signal = signals[idx]
            )
        }
        val meta = AurumMetaEdgeEngine.evaluate(candlesH1 = h1, quote = quote, tournamentSignals = signals)
        val cleanSnap = EngineSnapshot(
            quote = quote,
            candlesM15 = m15,
            candlesH1 = h1,
            staleTickSec = 2.0,
            maxAllowedStaleTickSec = 30.0,
            basisOffsetUsd = 1.2,
            tournamentSignals = signals,
            tournamentLiveRows = liveRows,
            metaEdge = meta
        )
        val config = EngineConfig()
        val neutralMults = AdaptiveWeightTracker.multipliers(AdaptiveWeightTracker.emptyMap())

        val okAudit = ApkSyncAuditEngine.verify(cleanSnap, config, neutralMults, nowMs)
        assertEquals(8, okAudit.checks.size)
        assertEquals(ApkAuditGrade.READY, okAudit.grade)
        assertTrue("Healthy score should be >= 84, got ${okAudit.healthScore}", okAudit.healthScore >= 84)

        // NaN candle -> FAIL on candle_integrity
        val badCandles = h1.toMutableList().apply { set(5, get(5).copy(close = Double.NaN)) }
        val badOhlcAudit = ApkSyncAuditEngine.verify(cleanSnap.copy(candlesH1 = badCandles), config, neutralMults, nowMs)
        assertEquals(AuditSeverity.FAIL, badOhlcAudit.checks.first { it.id == "candle_integrity" }.status)
        assertEquals(ApkAuditGrade.HOLD, badOhlcAudit.grade)

        // Out-of-bounds adaptive multiplier -> FAIL on adaptive_cal
        val badMults = neutralMults.toMutableMap().apply { put("BOCPDH", 2.5) }
        val badCalAudit = ApkSyncAuditEngine.verify(cleanSnap, config, badMults, nowMs)
        assertEquals(AuditSeverity.FAIL, badCalAudit.checks.first { it.id == "adaptive_cal" }.status)

        // Missing orthogonal engine ID -> FAIL on engine_roster
        val missingSigAudit = ApkSyncAuditEngine.verify(
            cleanSnap.copy(tournamentSignals = signals.drop(1)),
            config,
            neutralMults,
            nowMs
        )
        assertEquals(AuditSeverity.FAIL, missingSigAudit.checks.first { it.id == "engine_roster" }.status)

        // Orphaned legacy ID in tournamentLiveRows -> FAIL on roster_clean
        val orphanRow = liveRows.first().copy(engineId = "LEGACY_V1_GHOST")
        val orphanAudit = ApkSyncAuditEngine.verify(
            cleanSnap.copy(tournamentLiveRows = liveRows + orphanRow),
            config,
            neutralMults,
            nowMs
        )
        assertEquals(AuditSeverity.FAIL, orphanAudit.checks.first { it.id == "roster_clean" }.status)
    }

    @Test
    fun adaptiveWeightCalibrationHealthReportsNeutralAndCalibratedStates() {
        val emptyHealth = AdaptiveWeightTracker.calibrationHealth(AdaptiveWeightTracker.emptyMap())
        assertEquals(0, emptyHealth.calibratedCount)
        assertEquals(11, emptyHealth.totalEngines)
        assertEquals(1.0, emptyHealth.avgMultiplier, 0.0001)
        assertNull(emptyHealth.bestEngineId)
        assertNull(emptyHealth.worstEngineId)

        val stats = AdaptiveWeightTracker.emptyMap().toMutableMap()
        stats["BOCPDH"] = EnginePerfStat(wins = 8, losses = 2, netR = 11.5)
        stats["DFAOU"] = EnginePerfStat(wins = 1, losses = 7, netR = -6.0)
        val health = AdaptiveWeightTracker.calibrationHealth(stats)
        assertEquals(2, health.calibratedCount)
        assertEquals("BOCPDH", health.bestEngineId)
        assertEquals("DFAOU", health.worstEngineId)
        assertNotNull(AdaptiveWeightTracker.formatSummary(stats))

        // Blend clamps negative solo counts safely
        val negativeSolo = mapOf("BOCPDH" to EnginePerfStat(wins = -5, losses = -2, breakevens = 1, netR = -1.0))
        val blended = AdaptiveWeightTracker.blendForWeighting(stats, negativeSolo)
        assertTrue((blended["BOCPDH"]?.wins ?: -1) >= 0)
        assertTrue((blended["BOCPDH"]?.losses ?: -1) >= 0)
    }

    @Test
    fun auditRegressionChecksInvalidationDedupeRiskCapAndConfigGuards() {
        // 1. Calibrated invalidation note shifts & clamps SL
        val meta = AurumMetaSignal(
            ready = true,
            verdict = MetaEdgeVerdict.STRONG_BUY,
            direction = ApexDirection.BUY,
            entryPrice = 2700.0,
            stopLoss = 2685.0,
            tp1Price = 2728.5,
            tp2Price = 2743.5,
            riskUsd = 15.0
        )
        assertTrue(meta.formattedInvalidationNote(2.5).contains("2687.50"))
        assertTrue(meta.formattedInvalidationNote(20.0).contains("2690.00"))
        assertTrue(meta.formatTradeBlueprint(-20.0).contains("2680.00"))

        // 2. Duplicate engineIds must NOT inflate coherenceAxis
        val bars = buildTrendH1(count = 96, driftPerBar = 3.0)
        val singleBuy = buildCleanOrthSignals(bars.last().timestampMs, ApexDirection.BUY).take(1)
        val dupedBuy = List(12) { singleBuy.first() }
        val r1 = AurumMetaEdgeEngine.evaluate(candlesH1 = bars, tournamentSignals = singleBuy)
        val rDup = AurumMetaEdgeEngine.evaluate(candlesH1 = bars, tournamentSignals = dupedBuy)
        assertEquals(r1.coherenceAxis, rDup.coherenceAxis)
        assertEquals(r1.alignedFamilies, rDup.alignedFamilies)

        // 3. Small baseRiskPct under PAXG failover never exceeds its own cap
        val allBuy = buildCleanOrthSignals(bars.last().timestampMs, ApexDirection.BUY)
        val capped = AurumMetaEdgeEngine.evaluate(
            candlesH1 = bars,
            tournamentSignals = allBuy,
            baseRiskPct = 0.10,
            isPaxgFailover = true
        )
        if (capped.isActionable) {
            assertTrue("recommendedRiskPct ${capped.recommendedRiskPct} exceeded PAXG cap 0.07", capped.recommendedRiskPct <= 0.0701)
        }

        // 4. ApkSyncAuditEngine rejects unknown adaptive weight IDs and invalid negative swap/slippage
        val nowMs = 1_735_000_000_000L
        val cleanSnap = EngineSnapshot(
            quote = LiveQuote(2720.0, 2720.25, quoteTimestampMs = nowMs - 1_000L, receivedAtMs = nowMs, source = FeedSource.SWISSQUOTE_BBO),
            candlesM15 = List(10) { i -> Candle(nowMs - (12L - i) * 900_000L, 2710.0, 2711.0, 2709.0, 2710.5, 100.0) },
            candlesH1 = bars,
            tournamentSignals = allBuy,
            metaEdge = r1
        )
        val badKeyMults = AdaptiveWeightTracker.multipliers(AdaptiveWeightTracker.emptyMap()) + ("OLD_M15_V1" to 1.0)
        val keyAudit = ApkSyncAuditEngine.verify(cleanSnap, EngineConfig(), badKeyMults, nowMs)
        assertEquals(AuditSeverity.FAIL, keyAudit.checks.first { it.id == "adaptive_cal" }.status)

        val badSwapAudit = ApkSyncAuditEngine.verify(
            cleanSnap,
            EngineConfig(isSwapFree = false, dailySwapUsdPerOz = -0.5),
            AdaptiveWeightTracker.multipliers(AdaptiveWeightTracker.emptyMap()),
            nowMs
        )
        assertEquals(AuditSeverity.FAIL, badSwapAudit.checks.first { it.id == "cost_risk" }.status)
    }

    @Test
    fun metaEdgeBacktestValidatesWarmupAndCostSensitivity() {
        val shortBars = buildTrendH1(count = 40)
        val shortReport = MetaEdgeBacktestEngine.run(shortBars)
        assertEquals("DATA KURANG", shortReport.verdict)
        assertEquals(0, shortReport.stats1x.trades)

        // Build 260-bar H1 series with smooth multi-day trends so setups trigger realistically
        val hourMs = 3_600_000L
        val startTs = 1_730_000_000_000L
        var price = 2600.0
        val longBars = List(260) { i ->
            val phase = (i / 36) % 2
            val drift = if (phase == 0) 3.4 else -3.1
            val wiggle = if (i % 7 == 0) -0.9 else 0.35
            val open = price
            val close = (open + drift + wiggle).coerceAtLeast(1500.0)
            val high = maxOf(open, close) + 2.5
            val low = minOf(open, close) - 1.8
            price = close
            Candle(startTs + i * hourMs, open, high, low, close, 1400.0)
        }
        val report = MetaEdgeBacktestEngine.run(
            candlesH1 = longBars,
            spreadUsd = 0.25,
            slippageUsd = 0.20,
            commissionPerOzUsd = 0.07,
            dailySwapUsdPerOz = 0.08
        )
        assertEquals(260, report.barsTotal)
        assertTrue(report.stats1x.barsEvaluated > 0)
        assertTrue(report.stats1x.netR.isFinite() && report.stats2x.netR.isFinite())
        assertTrue(report.stats1x.profitFactor.isFinite() && report.stats2x.profitFactor.isFinite())
        if (report.stats1x.trades > 0 && report.stats2x.trades > 0) {
            assertTrue(
                "2x cost should raise avgCostR (1x=${report.stats1x.avgCostR}, 2x=${report.stats2x.avgCostR})",
                report.stats2x.avgCostR > report.stats1x.avgCostR
            )
        }

        // Swap-free backtest stays clean and finite
        val swapFree = MetaEdgeBacktestEngine.run(candlesH1 = longBars, dailySwapUsdPerOz = 0.0)
        assertTrue(swapFree.stats1x.netR.isFinite())
    }

    @Test
    fun metaEdgeGapThroughStopFillsAtOpenAndKeepsTp1RunnerWeighting() {
        val buyGap = MetaEdgeBacktestEngine.gapStopRawR(
            direction = ApexDirection.BUY,
            openPrice = 98.0,
            stopPrice = 99.0,
            entryPrice = 100.0,
            riskUsd = 1.0,
            hitTp1 = false
        )
        assertEquals(-2.0, buyGap ?: 0.0, 1e-9)

        val sellGap = MetaEdgeBacktestEngine.gapStopRawR(
            direction = ApexDirection.SELL,
            openPrice = 102.0,
            stopPrice = 101.0,
            entryPrice = 100.0,
            riskUsd = 1.0,
            hitTp1 = false
        )
        assertEquals(-2.0, sellGap ?: 0.0, 1e-9)

        val runnerGapAfterTp1 = MetaEdgeBacktestEngine.gapStopRawR(
            direction = ApexDirection.BUY,
            openPrice = 98.0,
            stopPrice = 100.0,
            entryPrice = 100.0,
            riskUsd = 1.0,
            hitTp1 = true
        )
        assertEquals(-0.05, runnerGapAfterTp1 ?: 0.0, 1e-9)
        assertNull(
            MetaEdgeBacktestEngine.gapStopRawR(
                direction = ApexDirection.BUY,
                openPrice = 100.0,
                stopPrice = 99.0,
                entryPrice = 100.0,
                riskUsd = 1.0,
                hitTp1 = false
            )
        )
    }
}
