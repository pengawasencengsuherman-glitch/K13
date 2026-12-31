package com.example.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class QuantTournamentEngineTest {

    private fun oscillationCandles(count: Int, amp: Double = 3.0): MutableList<Candle> {
        val list = ArrayList<Candle>(count)
        val baseTs = 1_750_000_000_000L
        var price = 3000.0
        for (i in 0 until count) {
            val target = 3000.0 + sin(i * 1.65) * amp
            val o = price
            val c = target
            val h = maxOf(o, c) + 1.2
            val l = minOf(o, c) - 1.2
            list.add(Candle(baseTs + i * 3_600_000L, o, h, l, c, 120.0))
            price = c
        }
        return list
    }

    private fun trendingCandles(count: Int, stepPerBar: Double = 5.5): MutableList<Candle> {
        val list = ArrayList<Candle>(count)
        val baseTs = 1_750_000_000_000L
        var price = 3000.0
        for (i in 0 until count) {
            val o = price
            val c = price + stepPerBar + sin(i * 0.4) * 0.6
            val h = maxOf(o, c) + 1.4
            val l = minOf(o, c) - 1.0
            list.add(Candle(baseTs + i * 3_600_000L, o, h, l, c, 200.0))
            price = c
        }
        return list
    }

    @Test
    fun failClosed_allNewEnginesHandleEmptyWarmupAndCorruptData() {
        val bad = listOf(
            Candle(1_000L, Double.NaN, 3000.0, 2990.0, 2995.0, 10.0),
            Candle(2_000L, 3000.0, 2990.0, 3010.0, 3000.0, 10.0)
        )
        listOf(
            DfaOuEngine.evaluateLatest(emptyList()),
            CusumSprtEngine.evaluateLatest(emptyList()),
            VpinKyleEngine.evaluateLatest(emptyList()),
            DfaOuEngine.evaluateLatest(bad),
            CusumSprtEngine.evaluateLatest(bad),
            VpinKyleEngine.evaluateLatest(bad),
            DfaOuEngine.evaluateLatest(oscillationCandles(20)),
            CusumSprtEngine.evaluateLatest(oscillationCandles(20)),
            VpinKyleEngine.evaluateLatest(oscillationCandles(20))
        ).forEach { sig ->
            assertFalse("${sig.engineName} must not be actionable", sig.isActionable)
            assertEquals(ApexDirection.NEUTRAL, sig.direction)
            assertTrue(sig.netRr.isFinite())
        }
    }

    @Test
    fun strictCausality_mutatingFutureBarsDoesNotAlterHistoricalSignals() {
        val barsA = trendingCandles(130, stepPerBar = 4.2)
        val barsB = barsA.toMutableList()
        for (i in 96 until barsB.size) {
            barsB[i] = Candle(barsB[i].timestampMs, 5100.0, 5300.0, 4900.0, 5200.0, 8888.0)
        }

        assertEquals(DfaOuEngine.evaluateAt(barsA, 95), DfaOuEngine.evaluateAt(barsB, 95))
        assertEquals(CusumSprtEngine.evaluateAt(barsA, 95), CusumSprtEngine.evaluateAt(barsB, 95))
        assertEquals(VpinKyleEngine.evaluateAt(barsA, 95), VpinKyleEngine.evaluateAt(barsB, 95))
    }

    @Test
    fun dfaHurst_separatesAntiPersistentFromPersistentSeries() {
        val mrReturns = DoubleArray(64) { i -> if (i % 2 == 0) 0.004 else -0.004 }
        // Slowly-varying positively autocorrelated return series (genuine persistent regime)
        val trReturns = DoubleArray(64) { i -> 0.004 * kotlin.math.cos(i * 0.09) }
        val hMr = DfaOuEngine.computeDfaHurst(mrReturns)
        val hTr = DfaOuEngine.computeDfaHurst(trReturns)
        assertTrue("Expected alternating series H < 0.45 (got $hMr)", hMr < 0.45)
        assertTrue("Expected persistent series H > 0.55 (got $hTr)", hTr > 0.55)
        assertTrue("Expected clear Hurst separation (hMr=$hMr, hTr=$hTr)", hTr > hMr + 0.30)
    }

    @Test
    fun cusumSprt_quietInOscillation_firesOnSustainedDrift() {
        val quietSig = CusumSprtEngine.evaluateLatest(oscillationCandles(100))
        assertFalse("CUSUM should stay quiet in oscillation (gate=${quietSig.gateReason})", quietSig.isActionable)

        val bars = oscillationCandles(70)
        var p = bars.last().close
        var ts = bars.last().timestampMs
        repeat(8) {
            ts += 3_600_000L
            val o = p
            val c = p + 9.0
            bars.add(Candle(ts, o, c + 1.5, o - 0.5, c, 240.0))
            p = c
        }
        val driftSig = CusumSprtEngine.evaluateLatest(bars)
        assertTrue("Expected CUSUM BUY on sustained drift (gate=${driftSig.gateReason}, metric=${driftSig.primaryMetricValue})", driftSig.isActionable)
        assertEquals(ApexDirection.BUY, driftSig.direction)
    }

    @Test
    fun vpinKyle_confirmsDirectionalFlowAndFiltersThinBookSpike() {
        val bars = oscillationCandles(70)
        var p = bars.last().close
        var ts = bars.last().timestampMs
        // Persistent high-volume buy absorption
        repeat(18) {
            ts += 3_600_000L
            val o = p
            val c = p + 6.5
            bars.add(Candle(ts, o, c + 1.0, o - 0.3, c, 320.0))
            p = c
        }
        val flowSig = VpinKyleEngine.evaluateLatest(bars)
        assertTrue("Expected directional VPIN-K BUY (gate=${flowSig.gateReason}, metric=${flowSig.primaryMetricValue}, lam=${flowSig.secondaryMetricValue})", flowSig.isActionable)
        assertEquals(ApexDirection.BUY, flowSig.direction)

        // Sudden huge price move on tiny volume -> Kyle's lambda spike (thin book)
        val thinBars = oscillationCandles(80)
        val last = thinBars.last()
        thinBars.add(Candle(last.timestampMs + 3_600_000L, last.close, last.close + 40.0, last.close - 1.0, last.close + 38.0, 2.0))
        val thinSig = VpinKyleEngine.evaluateLatest(thinBars)
        assertFalse("Thin-book spike must not be actionable", thinSig.isActionable)
        assertEquals("THIN_BOOK_SPIKE", thinSig.gateReason)
    }

    @Test
    fun tournamentAdjudication_eliminatesLosersProtectsWarmupAndCrownsChampion() {
        fun stat(id: String, name: String, mult: Double, trades: Int, netR: Double, pf: Double, dd: Double, lcb: Double) =
            ChallengerBacktestStats(
                engineId = id,
                engineName = name,
                familyTag = "Test",
                costMultiplier = mult,
                barsEvaluated = 500,
                trades = trades,
                wins = (trades * 0.55).toInt(),
                losses = (trades * 0.45).toInt(),
                winRatePct = 55.0,
                netR = netR,
                profitFactor = pf,
                maxDrawdownR = dd,
                expectancyR = if (trades > 0) netR / trades else 0.0,
                lowerConfBoundR = lcb
            )

        val pairs = listOf(
            // Champion: strong 1x and 2x survival
            stat("BOCPDH", "BOCPD-H", 1.0, 20, 12.0, 1.85, 3.2, 0.35) to
                stat("BOCPDH", "BOCPD-H", 2.0, 20, 7.5, 1.50, 3.8, 0.15),
            // Fails 2x cost -> ELIMINATED
            stat("DFAOU", "DFA-OU", 1.0, 18, 2.0, 1.15, 4.0, 0.02) to
                stat("DFAOU", "DFA-OU", 2.0, 18, -1.8, 0.90, 5.1, -0.25),
            // Excessive drawdown -> ELIMINATED
            stat("CUSUM", "CUSUM-SPRT", 1.0, 16, 4.0, 1.30, 9.5, 0.10) to
                stat("CUSUM", "CUSUM-SPRT", 2.0, 16, 1.5, 1.10, 10.2, 0.01),
            // Insufficient sample -> WARMUP (must NOT be killed early!)
            stat("VPINK", "VPIN-K", 1.0, 4, -2.0, 0.50, 2.0, -0.90) to
                stat("VPINK", "VPIN-K", 2.0, 4, -3.0, 0.35, 2.5, -1.10)
        )

        val report = QuantTournamentEngine.adjudicateWalkForward(pairs, minTradesRequired = 10, datasetLabel = "TEST")
        val byId = report.rows.associateBy { it.engineId }

        assertEquals("BOCPD-H", report.championName)
        assertEquals(TournamentStatus.CHAMPION, byId["BOCPDH"]!!.status)
        assertEquals(TournamentStatus.ELIMINATED, byId["DFAOU"]!!.status)
        assertTrue(byId["DFAOU"]!!.eliminationReason!!.contains("2×"))
        assertEquals(TournamentStatus.ELIMINATED, byId["CUSUM"]!!.status)
        assertTrue(byId["CUSUM"]!!.eliminationReason!!.contains("Drawdown"))
        assertEquals(TournamentStatus.WARMUP, byId["VPINK"]!!.status)
        assertNull(byId["VPINK"]!!.eliminationReason)
        assertEquals(2, report.eliminatedCount)
        assertEquals(1, report.survivorCount)
    }

    @Test
    fun liveAutoEliminationAndCodec_quarantineLoserAndRoundTripCleanly() {
        val initial = TournamentLiveState(
            autoElimEnabled = true,
            records = mapOf(
                "BOCPDH" to TournamentEngineRecord(stat = EnginePerfStat(wins = 7, losses = 3, netR = 5.4)),
                "DFAOU" to TournamentEngineRecord(stat = EnginePerfStat(wins = 3, losses = 8, netR = -4.2)),
                "CUSUM" to TournamentEngineRecord(stat = EnginePerfStat(wins = 1, losses = 4, netR = -3.0)), // <10 decisive -> stay active
                "VPINK" to TournamentEngineRecord(stat = EnginePerfStat(wins = 0, losses = 0, netR = 0.0))
            )
        )

        val (updatedRecs, changed) = QuantTournamentEngine.applyLiveElimination(initial.records, autoElimEnabled = true, minDecisive = 10)
        assertTrue(changed)
        assertFalse(updatedRecs["BOCPDH"]!!.eliminated)
        assertTrue(updatedRecs["DFAOU"]!!.eliminated)
        assertNotNull(updatedRecs["DFAOU"]!!.eliminationReason)
        assertFalse("Must not eliminate before 10 decisive trades", updatedRecs["CUSUM"]!!.eliminated)

        val encoded = QuantTournamentEngine.encodeLiveState(initial.copy(records = updatedRecs))
        val decoded = QuantTournamentEngine.decodeLiveState(encoded)
        assertTrue(decoded.autoElimEnabled)
        assertTrue(decoded.records["DFAOU"]!!.eliminated)
        assertEquals(5.4, decoded.records["BOCPDH"]!!.stat.netR, 1e-6)
        assertEquals(3, decoded.records["DFAOU"]!!.stat.wins)

        // When autoElimEnabled is false, nothing gets eliminated
        val (unchangedRecs, dirtyWhenOff) = QuantTournamentEngine.applyLiveElimination(initial.records, autoElimEnabled = false, minDecisive = 10)
        assertFalse(dirtyWhenOff)
        assertFalse(unchangedRecs["DFAOU"]!!.eliminated)
    }
}
