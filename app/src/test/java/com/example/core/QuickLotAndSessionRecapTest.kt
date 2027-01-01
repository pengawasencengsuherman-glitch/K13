package com.example.core

import com.example.ui.screens.control.buildControlCsvExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class QuickLotAndSessionRecapTest {

    @Test
    fun quickLotCalculator_enforcesAntiMartingaleCapAndLossStepDown() {
        val cfg = EngineConfig(
            equityUsd = 5000.0,
            baseRiskPct = 1.0, // Should clamp down to 0.50% max anti-Martingale
            contractSizeOz = 100.0,
            commissionRtPerLot = 7.0,
            slippageBufferUsd = 0.20,
            lotStep = 0.01,
            minLot = 0.01,
            consecutiveLosses = 0
        )
        val fresh = QuickLotCalculator.compute(5000.0, 2900.0, 2890.0, cfg)
        assertTrue(fresh.isValid)
        assertEquals(0.50, fresh.riskPctApplied, 1e-6)
        assertEquals(0.02, fresh.lots, 1e-6)

        val oneLoss = QuickLotCalculator.compute(5000.0, 2900.0, 2890.0, cfg.copy(consecutiveLosses = 1))
        assertEquals(0.375, oneLoss.riskPctApplied, 1e-6)

        val twoLosses = QuickLotCalculator.compute(5000.0, 2900.0, 2890.0, cfg.copy(consecutiveLosses = 2))
        assertEquals(0.25, twoLosses.riskPctApplied, 1e-6)
    }

    @Test
    fun quickLotCalculator_guardsInvalidAndZeroSlInputs() {
        val cfg = EngineConfig(equityUsd = 1000.0)
        assertFalse(QuickLotCalculator.compute(Double.NaN, 2900.0, 2890.0, cfg).isValid)
        assertFalse(QuickLotCalculator.compute(1000.0, 2900.0, 2900.0, cfg).isValid)
        assertFalse(QuickLotCalculator.compute(1000.0, Double.POSITIVE_INFINITY, 2890.0, cfg).isValid)
    }

    @Test
    fun signalRecapCalculator_groupsClosedTradesByDstAwareMarketSession() {
        val nyTz = TimeZone.getTimeZone("America/New_York")
        fun nyEpoch(hour: Int, minute: Int): Long = Calendar.getInstance(nyTz).apply {
            set(2025, Calendar.MARCH, 12, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val sAsia = sampleSignal("ASIA1", nyEpoch(21, 0), SignalStatus.WIN, 2.0)
        val sLondon = sampleSignal("LDN1", nyEpoch(3, 15), SignalStatus.LOSS, -1.0)
        val sOverlap = sampleSignal("OVL1", nyEpoch(9, 0), SignalStatus.WIN, 2.5)
        val sNyLate = sampleSignal("NYL1", nyEpoch(14, 0), SignalStatus.BREAKEVEN, 0.0)

        val nowMs = nyEpoch(15, 0)
        val recap = SignalRecapCalculator.compute(
            listOf(sAsia, sLondon, sOverlap, sNyLate),
            RecapPeriod.ALL,
            nowMs
        )
        assertEquals(4, recap.sessionRows.size)
        val byLabel = recap.sessionRows.associateBy { it.shortLabel }
        assertEquals(2.0, byLabel.getValue("ASIA").netR, 1e-6)
        assertEquals(-1.0, byLabel.getValue("LONDON").netR, 1e-6)
        assertEquals(2.5, byLabel.getValue("OVERLAP").netR, 1e-6)
        assertEquals(0.0, byLabel.getValue("NY LATE").netR, 1e-6)
        assertEquals(recap.totalNetR, recap.sessionRows.sumOf { it.netR }, 1e-6)
    }

    @Test
    fun goldenHour_usesNewYorkLocalTimeAcrossDst() {
        fun nyEpoch(month: Int, day: Int, hour: Int, minute: Int = 0): Long =
            Calendar.getInstance(TimeZone.getTimeZone("America/New_York")).apply {
                clear()
                set(2026, month, day, hour, minute, 0)
            }.timeInMillis

        assertTrue(MarketSessionClock.isGoldenHour(nyEpoch(Calendar.JANUARY, 5, 3)))
        assertTrue(MarketSessionClock.isGoldenHour(nyEpoch(Calendar.JUNE, 8, 3)))
        assertTrue(MarketSessionClock.isGoldenHour(nyEpoch(Calendar.MARCH, 9, 9)))
        assertFalse(MarketSessionClock.isGoldenHour(nyEpoch(Calendar.JUNE, 8, 6)))
    }

    @Test
    fun controlCsvExport_includesSummaryAndSessionRowsSafely() {
        val sig = sampleSignal("CSV1", 1_741_785_600_000L, SignalStatus.WIN, 2.5)
        val audit = AuditLogItem(
            timestampMs = 1_741_785_600_000L,
            level = "INFO",
            title = "=FORMULA_TEST",
            detail = "Test detail"
        )
        val csv = buildControlCsvExport(listOf(sig), listOf(audit))
        assertTrue(csv.contains("SUMMARY,"))
        assertTrue(csv.contains("SESSION,"))
        assertTrue(csv.contains("SIGNAL,"))
        assertTrue(csv.contains("AUDIT,"))
        assertTrue(csv.contains("'=FORMULA_TEST"))
    }

    private fun sampleSignal(
        key: String,
        tsMs: Long,
        status: SignalStatus,
        realizedR: Double
    ) = TradingSignal(
        idempotencyKey = key,
        timestampMs = tsMs,
        expiresAtMs = tsMs + 3_600_000L,
        playbook = PlaybookType.A_TREND,
        direction = SignalDirection.BUY,
        entryPrice = 2900.0,
        stopLoss = 2890.0,
        tp1Price = 2925.0,
        tp2Price = 2940.0,
        netRr = 2.4,
        grossRr = 2.5,
        suggestedLots = 0.02,
        riskPctUsed = 0.5,
        atrM15 = 6.5,
        spreadAtSignal = 0.25,
        sRawAtSignal = 0.12,
        sNormAtSignal = 0.45,
        regime = MarketRegime.TRENDING,
        session = MarketSessionClock.currentSession(tsMs),
        htfBias = "BULLISH",
        smtState = SmtDivergenceState.NONE,
        status = status,
        rationale = "Test signal",
        realizedR = realizedR
    )
}
