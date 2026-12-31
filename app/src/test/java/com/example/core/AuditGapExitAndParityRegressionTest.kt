package com.example.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AuditGapExitAndParityRegressionTest {

    private fun utcMs(year: Int, monthZeroBased: Int, day: Int, hour: Int, min: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.set(year, monthZeroBased, day, hour, min, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    @Test
    fun simulateTrade_handlesTpGap_andMatchesOpenFill() {
        val t0 = utcMs(2025, Calendar.MARCH, 10, 12, 0)
        val future = listOf(
            Candle(t0 + 900_000L, open = 2901.0, high = 2903.0, low = 2900.0, close = 2902.0, volume = 100.0),
            Candle(t0 + 1_800_000L, open = 2925.0, high = 2927.0, low = 2924.0, close = 2926.0, volume = 100.0)
        )
        val res = BacktestEngine.simulateTrade(
            dir = ApexDirection.BUY,
            entry = 2900.0,
            sl = 2890.0,
            tp1 = 2920.0,
            barSpreadUsd = 0.25,
            totalCostUsd = 0.50,
            futureBars = future,
            enableBeAtOneR = false,
            openBarTsMs = t0,
            closeBeforeGap = true,
            dailySwapUsdPerOz = 0.08
        )
        assertEquals("TP_GAP", res.exitReason)
        assertEquals(2, res.barsHeld)
        // Expected: (2925 - 2900)/10 - (0.50/10) = 2.50 - 0.05 = 2.45R
        assertEquals(2.45, res.netR, 1e-6)
    }

    @Test
    fun simulateTrade_gapExit_doesNotChargeWeekendSwap() {
        val friClose = utcMs(2025, Calendar.MARCH, 14, 21, 30)
        val future = listOf(
            Candle(friClose + 900_000L, open = 2980.0, high = 2983.0, low = 2979.0, close = 2982.0, volume = 100.0),
            // Sunday open after >48h gap
            Candle(friClose + 49L * 3_600_000L, open = 2995.0, high = 2996.0, low = 2994.0, close = 2995.0, volume = 50.0)
        )
        val resNoSwap = BacktestEngine.simulateTrade(
            dir = ApexDirection.BUY,
            entry = 2980.0,
            sl = 2970.0,
            tp1 = 3000.0,
            barSpreadUsd = 0.25,
            totalCostUsd = 0.50,
            futureBars = future,
            enableBeAtOneR = false,
            openBarTsMs = friClose,
            closeBeforeGap = true,
            dailySwapUsdPerOz = 0.0
        )
        val resWithSwap = BacktestEngine.simulateTrade(
            dir = ApexDirection.BUY,
            entry = 2980.0,
            sl = 2970.0,
            tp1 = 3000.0,
            barSpreadUsd = 0.25,
            totalCostUsd = 0.50,
            futureBars = future,
            enableBeAtOneR = false,
            openBarTsMs = friClose,
            closeBeforeGap = true,
            dailySwapUsdPerOz = 1.50
        )
        assertEquals("GAP_EXIT", resWithSwap.exitReason)
        assertEquals(1, resWithSwap.barsHeld)
        assertEquals(resNoSwap.costR, resWithSwap.costR, 1e-9)
        assertEquals(resNoSwap.netR, resWithSwap.netR, 1e-9)
        assertTrue(resWithSwap.barsHeld >= 0)
    }

    @Test
    fun simulateTrade_slGap_stillTakesPriorityOverTp() {
        val t0 = utcMs(2025, Calendar.MARCH, 11, 10, 0)
        val future = listOf(
            Candle(t0 + 900_000L, open = 2885.0, high = 2930.0, low = 2880.0, close = 2925.0, volume = 200.0)
        )
        val res = BacktestEngine.simulateTrade(
            dir = ApexDirection.BUY,
            entry = 2900.0,
            sl = 2890.0,
            tp1 = 2920.0,
            barSpreadUsd = 0.25,
            totalCostUsd = 0.50,
            futureBars = future,
            enableBeAtOneR = false,
            openBarTsMs = t0,
            closeBeforeGap = true,
            dailySwapUsdPerOz = 0.0
        )
        assertEquals("SL_GAP", res.exitReason)
        assertTrue(res.netR < -1.0)
    }
}
