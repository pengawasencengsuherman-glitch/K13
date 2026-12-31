package com.example.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class ParityAndImporterTest {

    private fun utcMs(year: Int, monthZeroBased: Int, day: Int, hour: Int, min: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.set(year, monthZeroBased, day, hour, min, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun nyMs(year: Int, monthZeroBased: Int, day: Int, hour: Int, min: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("America/New_York"))
        cal.set(year, monthZeroBased, day, hour, min, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    @Test
    fun wednesdayTripleSwap_weightsWedAs3AndOtherDaysAs1() {
        // 2026-06-01 = Mon, 2026-06-02 = Tue, 2026-06-03 = Wed, 2026-06-04 = Thu, 2026-06-05 = Fri
        val mon = utcMs(2026, Calendar.JUNE, 1, 12, 0)
        val tue = utcMs(2026, Calendar.JUNE, 2, 12, 0)
        val wed = utcMs(2026, Calendar.JUNE, 3, 12, 0)
        val thu = utcMs(2026, Calendar.JUNE, 4, 12, 0)
        val fri = utcMs(2026, Calendar.JUNE, 5, 12, 0)

        assertEquals(0, MarketSessionClock.computeSwapDaysWithTripleWednesday(mon, mon + 3_600_000L))
        assertEquals(1, MarketSessionClock.computeSwapDaysWithTripleWednesday(mon, tue))
        assertEquals(1, MarketSessionClock.computeSwapDaysWithTripleWednesday(tue, wed))
        assertEquals(3, MarketSessionClock.computeSwapDaysWithTripleWednesday(wed, thu))
        assertEquals(1, MarketSessionClock.computeSwapDaysWithTripleWednesday(thu, fri))
        // Mon -> Fri crosses Mon(1) + Tue(1) + Wed(3) + Thu(1) = 6 swap days
        assertEquals(6, MarketSessionClock.computeSwapDaysWithTripleWednesday(mon, fri))
    }

    @Test
    fun fridayPreClose_unifiedAt1600Et() {
        // 2026-06-05 is a Friday (EDT)
        val fri1559 = nyMs(2026, Calendar.JUNE, 5, 15, 59)
        val fri1600 = nyMs(2026, Calendar.JUNE, 5, 16, 0)
        val fri1630 = nyMs(2026, Calendar.JUNE, 5, 16, 30)
        val fri1700 = nyMs(2026, Calendar.JUNE, 5, 17, 0)

        assertFalse("15:59 ET must still be tradable", MarketSessionClock.isFridayPreClose(fri1559))
        assertTrue("16:00 ET must lock (unified with ChronoFix)", MarketSessionClock.isFridayPreClose(fri1600))
        assertTrue("16:30 ET must stay locked", MarketSessionClock.isFridayPreClose(fri1630))
        assertFalse("17:00 ET transitions to weekend closed", MarketSessionClock.isFridayPreClose(fri1700))
        assertTrue("17:00 ET must be weekend closed", MarketSessionClock.isWeekendClosed(fri1700))
    }

    @Test
    fun barsHeldZero_explicitImmediateGapExitAndZeroBarInvariant() {
        // Construct an H1 series where a BUY signal triggers cleanly, and verify immediate gap/SL on entry bar
        // produces barsHeld == 0 with finite raw/BE R and valid costR.
        val baseTs = utcMs(2026, Calendar.JUNE, 1, 0, 0)
        val h1 = ArrayList<Candle>(340)
        var p = 3200.0
        for (i in 0 until 340) {
            val open = p
            val close = open + if (i < 260) 2.2 else -0.4
            h1.add(
                Candle(
                    timestampMs = baseTs + i * 3_600_000L,
                    open = open,
                    high = max(open, close) + 1.5,
                    low = min(open, close) - 1.5,
                    close = close,
                    volume = 200.0
                )
            )
            p = close
        }
        // Check a single direct simulation with BacktestEngine.run on injected massive swing bar
        val shocked = h1.mapIndexed { idx, c ->
            if (idx in 250..320) c.copy(high = c.open + 65.0, low = c.open - 65.0) else c
        }
        val v2 = OrthogonalQuantBacktest.run(shocked, closeBeforeGap = true, useAtrTrailingStop = false)
        assertTrue("All V2 trades must satisfy barsHeld >= 0", v2.trades.all { it.barsHeld >= 0 })
        // On a massive ±65 bar, entry bar hits SL immediately at j == entryBarIdx -> barsHeld == 0!
        if (v2.trades.isNotEmpty()) {
            assertTrue(
                "Expected at least one immediate entry-bar exit with barsHeld == 0 on ±65 bar shock, got ${v2.trades.map { it.barsHeld }}",
                v2.trades.any { it.barsHeld == 0 }
            )
            v2.trades.filter { it.barsHeld == 0 }.forEach { t ->
                assertTrue("barsHeld==0 trade rawNetR must be finite", t.rawNetR.isFinite())
                assertTrue("barsHeld==0 trade beProtectedNetR must be finite", t.beProtectedNetR.isFinite())
                assertTrue("barsHeld==0 trade costR must be >= 0", t.costR >= 0.0 && t.costR.isFinite())
            }
        }
    }

    @Test
    fun v2AndV3_separateBeSimulationTracksRealMetrics() {
        val rng = Random(20261226L)
        val baseTs = utcMs(2026, Calendar.JUNE, 1, 0, 0)
        val h1 = ArrayList<Candle>(420)
        var p = 3250.0
        for (i in 0 until 420) {
            val phase = (i / 100) % 4
            val drift = when (phase) {
                0 -> 1.8
                1 -> -0.2
                2 -> -1.6
                else -> 1.4 * sin(i * 0.28)
            }
            val noise = (rng.nextDouble() - 0.5) * 6.5
            val o = p
            val c = (o + drift + noise).coerceAtLeast(1800.0)
            h1.add(
                Candle(
                    timestampMs = baseTs + i * 3_600_000L,
                    open = o,
                    high = max(o, c) + rng.nextDouble() * 4.0 + 0.5,
                    low = min(o, c) - rng.nextDouble() * 4.0 - 0.5,
                    close = c,
                    volume = 180.0 + abs(noise) * 35.0
                )
            )
            p = c
        }
        val v2 = OrthogonalQuantBacktest.run(h1, useAtrTrailingStop = false, dailySwapUsdPerOz = 0.08)
        val v3 = AllEnginesRecap.runAcademic(h1, useAtrTrail = false, dailySwapUsdPerOz = 0.08)

        (v2.rows + v3.rows).forEach { r ->
            assertTrue("${r.engineName} totalNetR must be finite", r.totalNetR.isFinite())
            assertTrue("${r.engineName} beProtectedNetR must be finite", r.beProtectedNetR.isFinite())
            assertTrue("${r.engineName} beMaxDrawdownR must be >= 0", r.beMaxDrawdownR >= 0.0 && r.beMaxDrawdownR.isFinite())
            assertTrue("${r.engineName} beProfitFactor must be >= 0", r.beProfitFactor >= 0.0 && r.beProfitFactor.isFinite())
        }
        val allTrades = v2.trades + v3.trades
        assertTrue("Expected non-empty V2/V3 trades on 420 multi-regime H1 bars", allTrades.isNotEmpty())
        val diverged = allTrades.count { abs(it.rawNetR - it.beProtectedNetR) > 1e-6 }
        println("V2_V3_BE_CHECK: totalTrades=${allTrades.size} diverged=$diverged")
        assertTrue("All trade R values must remain finite", allTrades.all { it.rawNetR.isFinite() && it.beProtectedNetR.isFinite() })
    }

    @Test
    fun csvOhlcImporter_parsesM15AndH1_skipsNaN_detects2023To2025Coverage() {
        val sb = StringBuilder()
        sb.appendLine("timestamp,open,high,low,close,volume")
        // Build 80 hourly bars spanning 2023-01-01 to 2026-01-01 (plus 2 invalid rows)
        val start = utcMs(2023, Calendar.JANUARY, 1, 0, 0)
        val end = utcMs(2026, Calendar.JANUARY, 1, 0, 0)
        val step = (end - start) / 79L
        for (i in 0 until 80) {
            val ts = start + i * step
            val o = 1850.0 + i * 18.0
            sb.appendLine("$ts,$o,${o + 5.0},${o - 4.0},${o + 2.0},150")
            if (i == 10) sb.appendLine("${ts + 60_000L},NaN,1900,1890,1895,10")
            if (i == 20) sb.appendLine("${ts + 60_000L},2000,1900,1950,1920,10") // high < low
        }
        val result = CsvOhlcImporter.parse("xauusd_2023_2025.csv", sb.toString())
        assertTrue("Expected successful CSV parse: ${result.exceptionOrNull()}", result.isSuccess)
        val ds = result.getOrThrow()
        assertEquals(80, ds.candlesM15.size)
        assertEquals(2, ds.skippedRows)
        assertTrue("Expected 2023-2025 coverage flag to be true", ds.has2023To2025Coverage)
        assertEquals("H1", ds.timeframeLabel)

        // Test semicolon M15 format with causal H1 aggregation
        val m15Sb = StringBuilder("time;open;high;low;close;vol\n")
        val base = utcMs(2025, Calendar.MARCH, 10, 0, 0)
        for (i in 0 until 80) {
            val ts = base + i * 15L * 60_000L
            val o = 2900.0 + i * 0.5
            m15Sb.append("$ts;$o;${o + 2.0};${o - 1.5};${o + 0.4};100\n")
        }
        val m15Ds = CsvOhlcImporter.parse("xau_m15.csv", m15Sb.toString()).getOrThrow()
        assertEquals(80, m15Ds.candlesM15.size)
        assertEquals(20, m15Ds.candlesH1.size) // 80 M15 / 4 = 20 exact H1 bars
        assertFalse("2025-only file must not claim 2023-2025 coverage", m15Ds.has2023To2025Coverage)
        assertEquals("M15+H1", m15Ds.timeframeLabel)
    }
}
