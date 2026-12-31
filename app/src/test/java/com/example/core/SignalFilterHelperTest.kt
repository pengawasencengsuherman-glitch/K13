package com.example.core

import com.example.ui.NavTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalFilterHelperTest {

    private fun sampleSignal(
        key: String,
        ts: Long,
        direction: SignalDirection,
        playbook: PlaybookType,
        status: SignalStatus,
        entry: Double,
        sl: Double,
        tp1: Double,
        lots: Double,
        netRr: Double,
        rationale: String,
        regime: MarketRegime = MarketRegime.TRENDING,
        realizedR: Double? = null,
    ) = TradingSignal(
        idempotencyKey = key,
        timestampMs = ts,
        expiresAtMs = ts + 90 * 60_000L,
        playbook = playbook,
        direction = direction,
        entryPrice = entry,
        stopLoss = sl,
        tp1Price = tp1,
        tp2Price = tp1 + 6.0,
        netRr = netRr,
        grossRr = netRr + 0.10,
        suggestedLots = lots,
        riskPctUsed = 0.5,
        atrM15 = 6.5,
        spreadAtSignal = 0.25,
        sRawAtSignal = 1.4,
        sNormAtSignal = 0.72,
        regime = regime,
        session = MarketSession.LONDON_KILLZONE,
        htfBias = "BULLISH",
        smtState = SmtDivergenceState.NONE,
        status = status,
        rationale = rationale,
        realizedR = realizedR,
    )

    private val fixtures = listOf(
        sampleSignal(
            key = "sig-a-win",
            ts = 1000L,
            direction = SignalDirection.BUY,
            playbook = PlaybookType.A_TREND,
            status = SignalStatus.WIN,
            entry = 2650.50,
            sl = 2642.00,
            tp1 = 2665.00,
            lots = 0.12,
            netRr = 1.70,
            rationale = "Pullback VWAP London"
        ),
        sampleSignal(
            key = "sig-b-loss",
            ts = 2000L,
            direction = SignalDirection.SELL,
            playbook = PlaybookType.B_SWEEP,
            status = SignalStatus.LOSS,
            entry = 2670.25,
            sl = 2678.00,
            tp1 = 2656.00,
            lots = 0.08,
            netRr = 1.85,
            rationale = "Sweep PDH NY Open"
        ),
        sampleSignal(
            key = "sig-c-be",
            ts = 3000L,
            direction = SignalDirection.BUY,
            playbook = PlaybookType.C_MEAN_REV,
            status = SignalStatus.BREAKEVEN,
            entry = 2640.00,
            sl = 2633.00,
            tp1 = 2650.50,
            lots = 0.20,
            netRr = 1.50,
            rationale = "Mean reversion Asia akhir"
        ),
        sampleSignal(
            key = "sig-d-active",
            ts = 4000L,
            direction = SignalDirection.SELL,
            playbook = PlaybookType.D_BREAKOUT,
            status = SignalStatus.ACTIVE,
            entry = 2682.10,
            sl = 2690.00,
            tp1 = 2664.00,
            lots = 0.15,
            netRr = 2.25,
            rationale = "Breakout retest overlap"
        ),
    )

    @Test
    fun filterByTag_returnsMatchingStatusesDirectionsAndPlaybooks() {
        assertEquals(4, SignalFilterHelper.filterAndSort(fixtures, "SEMUA").size)
        assertEquals(listOf("sig-d-active"), SignalFilterHelper.filterAndSort(fixtures, "AKTIF").map { it.idempotencyKey })
        assertEquals(3, SignalFilterHelper.filterAndSort(fixtures, "SELESAI").size)
        assertEquals(listOf("sig-a-win"), SignalFilterHelper.filterAndSort(fixtures, "WIN").map { it.idempotencyKey })
        assertEquals(listOf("sig-b-loss"), SignalFilterHelper.filterAndSort(fixtures, "LOSS").map { it.idempotencyKey })
        assertEquals(listOf("sig-c-be"), SignalFilterHelper.filterAndSort(fixtures, "BE").map { it.idempotencyKey })
        assertEquals(2, SignalFilterHelper.filterAndSort(fixtures, "BUY").size)
        assertEquals(2, SignalFilterHelper.filterAndSort(fixtures, "SELL").size)
        assertEquals(listOf("sig-b-loss"), SignalFilterHelper.filterAndSort(fixtures, "PB B").map { it.idempotencyKey })
    }

    @Test
    fun searchQuery_matchesRationalePriceIdAndPlaybookCaseInsensitively() {
        assertEquals(
            listOf("sig-a-win"),
            SignalFilterHelper.filterAndSort(fixtures, "SEMUA", query = "london").map { it.idempotencyKey }
        )
        assertEquals(
            listOf("sig-b-loss"),
            SignalFilterHelper.filterAndSort(fixtures, "SEMUA", query = "2670.25").map { it.idempotencyKey }
        )
        assertEquals(
            listOf("sig-d-active"),
            SignalFilterHelper.filterAndSort(fixtures, "SEMUA", query = "SIG-D").map { it.idempotencyKey }
        )
        assertTrue(
            SignalFilterHelper.filterAndSort(fixtures, "BUY", query = "breakout").isEmpty()
        )
    }

    @Test
    fun sortOrders_orderByNewestHighestRrAndLargestLot() {
        assertEquals(
            listOf("sig-d-active", "sig-c-be", "sig-b-loss", "sig-a-win"),
            SignalFilterHelper.filterAndSort(fixtures, "SEMUA", sortOrder = SignalSortOrder.NEWEST).map { it.idempotencyKey }
        )
        assertEquals(
            listOf("sig-d-active", "sig-b-loss", "sig-a-win", "sig-c-be"),
            SignalFilterHelper.filterAndSort(fixtures, "SEMUA", sortOrder = SignalSortOrder.HIGHEST_RR).map { it.idempotencyKey }
        )
        assertEquals(
            listOf("sig-c-be", "sig-d-active", "sig-a-win", "sig-b-loss"),
            SignalFilterHelper.filterAndSort(fixtures, "SEMUA", sortOrder = SignalSortOrder.LARGEST_LOT).map { it.idempotencyKey }
        )
    }

    @Test
    fun navTabs_includeMainPanduanTabWithShortLabels() {
        val tabs = NavTab.entries
        assertEquals(6, tabs.size)
        assertTrue(tabs.contains(NavTab.GUIDE))
        assertEquals("Panduan", NavTab.GUIDE.label)
        assertEquals("Hitung", NavTab.CALC.label)
        assertTrue(tabs.all { it.label.length <= 8 })
    }

    @Test
    fun regimeFilterAndStats_filterAndAggregatePerMarketRegime() {
        val mixed = listOf(
            sampleSignal("t-win", 1L, SignalDirection.BUY, PlaybookType.A_TREND, SignalStatus.WIN, 2650.0, 2642.0, 2665.0, 0.1, 1.8, "trend", MarketRegime.TRENDING, 1.8),
            sampleSignal("t-loss", 2L, SignalDirection.SELL, PlaybookType.A_TREND, SignalStatus.LOSS, 2660.0, 2668.0, 2645.0, 0.1, 1.5, "trend", MarketRegime.TRENDING, -1.0),
            sampleSignal("t-be", 5L, SignalDirection.BUY, PlaybookType.A_TREND, SignalStatus.BREAKEVEN, 2652.0, 2644.0, 2666.0, 0.1, 1.7, "trend", MarketRegime.TRENDING, 0.0),
            sampleSignal("t-ts", 6L, SignalDirection.SELL, PlaybookType.A_TREND, SignalStatus.TIME_STOP, 2658.0, 2665.0, 2644.0, 0.1, 1.6, "trend", MarketRegime.TRENDING, -0.15),
            sampleSignal("r-win", 3L, SignalDirection.BUY, PlaybookType.C_MEAN_REV, SignalStatus.WIN, 2640.0, 2635.0, 2650.0, 0.1, 2.0, "range", MarketRegime.RANGING, 2.0),
            sampleSignal("r-act", 4L, SignalDirection.SELL, PlaybookType.B_SWEEP, SignalStatus.ACTIVE, 2655.0, 2660.0, 2645.0, 0.1, 1.6, "range", MarketRegime.RANGING, null)
        )

        val trendingOnly = SignalFilterHelper.filterAndSort(mixed, "SEMUA", regimeFilter = MarketRegime.TRENDING)
        assertEquals(listOf("t-ts", "t-be", "t-loss", "t-win"), trendingOnly.map { it.idempotencyKey })

        val rangeActive = SignalFilterHelper.filterAndSort(mixed, "AKTIF", regimeFilter = MarketRegime.RANGING)
        assertEquals(listOf("r-act"), rangeActive.map { it.idempotencyKey })

        val stats = SignalFilterHelper.computeRegimeStats(mixed).associateBy { it.regime }
        val trendRow = stats.getValue(MarketRegime.TRENDING)
        assertEquals(4, trendRow.closedCount)
        assertEquals(0, trendRow.activeCount)
        assertEquals(50.0, trendRow.winRatePct, 0.001)
        assertEquals(0.65, trendRow.netR, 0.001)

        val rangeRow = stats.getValue(MarketRegime.RANGING)
        assertEquals(1, rangeRow.closedCount)
        assertEquals(1, rangeRow.activeCount)
        assertEquals(100.0, rangeRow.winRatePct, 0.001)
        assertEquals(2.0, rangeRow.netR, 0.001)
    }
}
