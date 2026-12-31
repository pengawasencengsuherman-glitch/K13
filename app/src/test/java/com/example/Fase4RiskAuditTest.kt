package com.example

import com.example.core.ApexDirection
import com.example.core.BasisCalibrator
import com.example.core.EngineConfig
import com.example.core.FeedSource
import com.example.core.LiveQuote
import com.example.core.MarketGuards
import com.example.core.MarketSession
import com.example.core.OrthogonalEngineSignal
import com.example.core.OrthogonalQuantEngines
import com.example.core.OutcomeAccounting
import com.example.core.SignalStatus
import com.example.core.StressTier
import com.example.core.SystemState
import com.example.core.ZfCoreEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Fase4RiskAuditTest {

    @Test
    fun calculateSafeLotSize_negativeOpenCorrelatedRiskCannotInflateBudget() {
        val res = ZfCoreEngine.calculateSafeLotSize(
            equityUsd = 10_000.0,
            riskPct = 2.5,
            entry = 3200.0,
            stopLoss = 3190.0,
            slippageBufferUsd = 0.0,
            contractSizeOz = 100.0,
            commissionRtPerLot = 0.0,
            lotStep = 0.01,
            minLot = 0.01,
            openCorrelatedRiskPct = -1.0,
            maxCorrExposurePct = 1.50,
            spreadUsd = 0.0
        )
        assertTrue(
            "Negative openCorrelatedRiskPct must NOT expand remaining cap past 1.50%, got ${res.remainingCorrCapPct}",
            res.remainingCorrCapPct <= 1.50 + 1e-9
        )
        assertTrue(
            "Effective risk must stay <= maxCorrExposurePct (1.50%), got ${res.effectiveRiskPct}",
            res.effectiveRiskPct <= 1.50 + 1e-9
        )
    }

    @Test
    fun calculateSafeLotSize_nonPositivePricesAndLotStepFailClosed() {
        val negPrice = ZfCoreEngine.calculateSafeLotSize(
            equityUsd = 5_000.0,
            riskPct = 1.0,
            entry = -3200.0,
            stopLoss = -3205.0,
            slippageBufferUsd = 0.2,
            contractSizeOz = 100.0,
            commissionRtPerLot = 7.0,
            lotStep = 0.01,
            minLot = 0.01
        )
        assertTrue("Negative entry/SL must skip trade", negPrice.isSkippedBelowMinLot)
        assertEquals(0.0, negPrice.safeLots, 0.0)

        val zeroStep = ZfCoreEngine.calculateSafeLotSize(
            equityUsd = 5_000.0,
            riskPct = 1.0,
            entry = 3200.0,
            stopLoss = 3195.0,
            slippageBufferUsd = 0.2,
            contractSizeOz = 100.0,
            commissionRtPerLot = 7.0,
            lotStep = 0.0,
            minLot = 0.01
        )
        assertTrue("Zero lotStep must fail-closed", zeroStep.isSkippedBelowMinLot)
        assertEquals(0.0, zeroStep.safeLots, 0.0)
    }

    @Test
    fun calculateSafeLotSize_strictFloorNeverExceedsBudgetForMicroContract() {
        // $100 equity * 1% = $1.00 risk. Cost/lot (100 oz, SL $10) = $1000. rawLots = 0.001 < minLot 0.01.
        // Test case where rawLots = 0.009999999999 (1e-12 below 0.01) -> must NOT round up to 0.01!
        val res = ZfCoreEngine.calculateSafeLotSize(
            equityUsd = 100.0,
            riskPct = 0.99999999,
            entry = 3200.0,
            stopLoss = 3190.0,
            slippageBufferUsd = 0.0,
            contractSizeOz = 10.0,
            commissionRtPerLot = 0.0,
            lotStep = 0.01,
            minLot = 0.01,
            spreadUsd = 0.0
        )
        assertTrue("rawLots (${res.rawLots}) < minLot 0.01 must skip instead of rounding up", res.isSkippedBelowMinLot)
        assertEquals(0.0, res.safeLots, 0.0)
    }

    @Test
    fun outcomeAccounting_nonFiniteEquityOrRiskPctNeverProducesNaNPnl() {
        val nanEq = OutcomeAccounting.computeDelta(
            previousStatus = SignalStatus.EXECUTED,
            previousAppliedPnlUsd = 0.0,
            newStatus = SignalStatus.LOSS,
            newRealizedR = -1.0,
            riskPctUsed = 1.0,
            suggestedLots = 0.05,
            entryEquityUsd = Double.NaN,
            currentConsecutiveLosses = 1
        )
        assertTrue("pnlDeltaUsd must be finite on NaN entryEquityUsd, got ${nanEq.pnlDeltaUsd}", nanEq.pnlDeltaUsd.isFinite())
        assertTrue("newAppliedPnlUsd must be finite on NaN entryEquityUsd, got ${nanEq.newAppliedPnlUsd}", nanEq.newAppliedPnlUsd.isFinite())

        val nanRisk = OutcomeAccounting.computeDelta(
            previousStatus = SignalStatus.EXECUTED,
            previousAppliedPnlUsd = 0.0,
            newStatus = SignalStatus.LOSS,
            newRealizedR = -1.0,
            riskPctUsed = Double.NaN,
            suggestedLots = 0.05,
            entryEquityUsd = 1000.0,
            currentConsecutiveLosses = 1
        )
        assertTrue("pnlDeltaUsd must be finite on NaN riskPctUsed, got ${nanRisk.pnlDeltaUsd}", nanRisk.pnlDeltaUsd.isFinite())
    }

    @Test
    fun basisCalibrator_computeCoreV2Plan_doesNotRaiseRiskAboveBaseOrEmitNanNetRr() {
        val nowMs = 1_780_492_800_000L
        val v2 = listOf(
            OrthogonalEngineSignal(
                engineName = OrthogonalQuantEngines.NAME_ENTROPY_K,
                tactic = "KALMAN",
                timestampMs = nowMs,
                direction = ApexDirection.BUY,
                entryPrice = 3200.0,
                stopLoss = 3190.0,
                tp1Price = 3220.0,
                tp2Price = 3232.0,
                riskUsd = 10.0,
                netRr = 1.9,
                readout = "H1 BUY",
                isActionable = true
            )
        )
        val quote = LiveQuote(3199.8, 3200.2, 3200.0, 0.4, nowMs, nowMs, FeedSource.SWISSQUOTE_BBO)
        val conservativeCfg = EngineConfig(
            equityUsd = 10_000.0,
            baseRiskPct = 0.10,
            slippageBufferUsd = Double.NaN,
            commissionRtPerLot = 7.0,
            contractSizeOz = 100.0
        )
        val plan = BasisCalibrator.computeCoreV2Plan(v2, quote, spreadCostUsd = 0.4, atrM15 = 3.0, config = conservativeCfg)
        assertNotNull(plan)
        assertTrue(
            "V2 plan riskPctUsed (${plan!!.riskPctUsed}%) must NEVER exceed user baseRiskPct (0.10%)",
            plan.riskPctUsed <= conservativeCfg.baseRiskPct + 1e-9
        )
        assertTrue(
            "V2 plan netRr must be finite even when slippageBufferUsd is NaN, got ${plan.netRr}",
            plan.netRr.isFinite()
        )
    }

    @Test
    fun marketGuards_evaluateGlobalAlertSafety_blocksOnNanNewsDelta() {
        val safety = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LDN_NY_OVERLAP,
            minutesToHighImpactNews = Double.NaN,
            spreadPrice = 0.35,
            atrM5 = 2.5,
            systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL,
            refEntryPrice = 3200.0,
            refStopLoss = 3192.0,
            calendarStatus = MarketGuards.CalendarStatus.FRESH
        )
        assertFalse("NaN minutesToHighImpactNews must fail-closed in evaluateGlobalAlertSafety", safety.isSafeForConfluenceAlert)
    }

    @Test
    fun checkDrawdownLock_manualEmergencyHaltPersistsRegardlessOfPnl() {
        val haltedConfig = EngineConfig(
            equityUsd = 5_000.0,
            dailyRealizedPnlUsd = 200.0,
            weeklyRealizedPnlUsd = 500.0,
            monthlyRealizedPnlUsd = 1_000.0,
            manualHaltLocked = true
        )
        val lockReason = ZfCoreEngine.checkDrawdownLock(haltedConfig)
        assertNotNull("manualHaltLocked must trigger HALTED_LOCK even with positive PnL", lockReason)
        assertTrue(lockReason!!.contains("Emergency Halt", ignoreCase = true))
    }
}
