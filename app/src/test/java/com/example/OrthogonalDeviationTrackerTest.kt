package com.example

import com.example.core.AcademicEngineSignal
import com.example.core.ApexDirection
import com.example.core.AurumMetaSignal
import com.example.core.ChallengerSignal
import com.example.core.EnginePerfStat
import com.example.core.MetaEdgeVerdict
import com.example.core.OrthogonalDeviationTracker
import com.example.core.OrthogonalEngineSignal
import com.example.core.OrthogonalHealthStatus
import com.example.core.QuantTournamentEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrthogonalDeviationTrackerTest {

    private fun makeOrth(
        id: String,
        dir: ApexDirection = ApexDirection.BUY,
        riskUsd: Double = 14.0,
        convictionPct: Int = 78,
        actionable: Boolean = true
    ) = ChallengerSignal(
        engineId = id,
        engineName = id,
        familyTag = "TestFam",
        timestampMs = 1_735_000_000_000L,
        direction = dir,
        convictionPct = convictionPct,
        entryPrice = 2700.0,
        stopLoss = if (dir == ApexDirection.BUY) 2700.0 - riskUsd else 2700.0 + riskUsd,
        tp1Price = if (dir == ApexDirection.BUY) 2700.0 + riskUsd * 2.0 else 2700.0 - riskUsd * 2.0,
        tp2Price = if (dir == ApexDirection.BUY) 2700.0 + riskUsd * 3.0 else 2700.0 - riskUsd * 3.0,
        riskUsd = riskUsd,
        netRr = 1.85,
        isActionable = actionable,
        gateReason = if (actionable) "OK" else "WAIT"
    )

    @Test
    fun detectsStrongConvergenceAndEffectiveIndependentFamilies() {
        val tracker = OrthogonalDeviationTracker(eventCooldownMs = 60_000L)
        val signals = QuantTournamentEngine.ALL_IDS.take(6).map { id -> makeOrth(id, ApexDirection.BUY) }
        val res = tracker.recordAndEvaluate(
            tournamentSignals = signals,
            orthogonalV2Signals = emptyList(),
            academicV3Signals = emptyList(),
            metaEdge = AurumMetaSignal(ready = true, verdict = MetaEdgeVerdict.STRONG_BUY, direction = ApexDirection.BUY, confidencePct = 80, riskUsd = 14.0, netRr1x = 1.8),
            barTimestampMs = 1_000_000L,
            nowMs = 1_000_000L
        )
        assertEquals(7, res.snapshot.totalEngines)
        assertEquals(7, res.snapshot.buyCount)
        assertEquals(0, res.snapshot.sellCount)
        assertEquals("KONVERGEN KUAT", res.snapshot.regimeLabel)
        assertTrue("Expected N_eff >= 3.0, got ${res.snapshot.effectiveIndependentFamilies}", res.snapshot.effectiveIndependentFamilies >= 3.0)
        assertTrue(res.newAuditEvents.any { it.title.contains("KONVERGEN KUAT") })
    }

    @Test
    fun detectsFleetPolarizationAndHighDispersion() {
        val tracker = OrthogonalDeviationTracker(eventCooldownMs = 60_000L)
        val ids = QuantTournamentEngine.ALL_IDS
        val signals = listOf(
            makeOrth(ids[0], ApexDirection.BUY),
            makeOrth(ids[1], ApexDirection.BUY),
            makeOrth(ids[2], ApexDirection.SELL),
            makeOrth(ids[3], ApexDirection.SELL)
        )
        val res = tracker.recordAndEvaluate(
            tournamentSignals = signals,
            orthogonalV2Signals = emptyList(),
            academicV3Signals = emptyList(),
            metaEdge = AurumMetaSignal(ready = false),
            barTimestampMs = 2_000_000L,
            nowMs = 2_000_000L
        )
        assertEquals("TERPOLARISASI", res.snapshot.regimeLabel)
        assertTrue(res.snapshot.fleetDispersion >= 0.78)
        assertTrue(res.newAuditEvents.any { it.title.contains("POLARISASI ARMADA") })
    }

    @Test
    fun detectsMadSlOutlierAndCooldownDeduplicatesAuditEvents() {
        val tracker = OrthogonalDeviationTracker(eventCooldownMs = 900_000L)
        val ids = QuantTournamentEngine.ALL_IDS
        val signals = listOf(
            makeOrth(ids[0], ApexDirection.BUY, riskUsd = 14.0),
            makeOrth(ids[1], ApexDirection.BUY, riskUsd = 14.5),
            makeOrth(ids[2], ApexDirection.BUY, riskUsd = 13.8),
            makeOrth(ids[3], ApexDirection.BUY, riskUsd = 14.2),
            makeOrth(ids[4], ApexDirection.BUY, riskUsd = 48.0) // extreme SL outlier
        )
        val first = tracker.recordAndEvaluate(
            tournamentSignals = signals,
            orthogonalV2Signals = emptyList(),
            academicV3Signals = emptyList(),
            metaEdge = AurumMetaSignal(ready = false),
            barTimestampMs = 1_000_000L,
            nowMs = 10_000_000L
        )
        assertTrue(first.snapshot.outlierCount >= 1)
        val outlierRow = first.snapshot.rows.first { it.engineId == ids[4] }
        assertEquals(OrthogonalHealthStatus.OUTLIER, outlierRow.status)
        assertTrue(outlierRow.slDistanceZ >= 2.5)
        assertTrue(first.newAuditEvents.any { it.title.contains("OUTLIER SL") })

        // Same tick 5s later must be suppressed by cooldown
        val second = tracker.recordAndEvaluate(
            tournamentSignals = signals,
            orthogonalV2Signals = emptyList(),
            academicV3Signals = emptyList(),
            metaEdge = AurumMetaSignal(ready = false),
            barTimestampMs = 1_000_000L,
            nowMs = 10_005_000L
        )
        assertTrue("Cooldown should suppress repeat outlier event", second.newAuditEvents.none { it.title.contains("OUTLIER SL") })
    }

    @Test
    fun detectsRollingWhipsawDriftAndWeightDegradation() {
        val tracker = OrthogonalDeviationTracker(eventCooldownMs = 60_000L)
        val id = QuantTournamentEngine.ALL_IDS.first()
        val dirs = listOf(ApexDirection.BUY, ApexDirection.SELL, ApexDirection.BUY, ApexDirection.SELL)
        var last = tracker.recordAndEvaluate(emptyList(), emptyList(), emptyList(), AurumMetaSignal())
        dirs.forEachIndexed { idx, d ->
            last = tracker.recordAndEvaluate(
                tournamentSignals = listOf(makeOrth(id, d)),
                orthogonalV2Signals = emptyList(),
                academicV3Signals = emptyList(),
                metaEdge = AurumMetaSignal(ready = false),
                soloStats = mapOf(id to EnginePerfStat(wins = 1, losses = 8, netR = -7.2)),
                adaptiveMultipliers = mapOf(id to 0.68),
                barTimestampMs = 100_000L + idx * 3_600_000L,
                nowMs = 100_000L + idx * 3_600_000L
            )
        }
        assertTrue(last.snapshot.driftAlertCount >= 1)
        val row = last.snapshot.rows.first { it.engineId == id }
        assertEquals(OrthogonalHealthStatus.DRIFT, row.status)
        assertEquals(3, row.rollingFlipCount)
        assertTrue(last.snapshot.recentAuditEvents.any { it.title.contains("DRIFT WHIPSAW") })
        assertTrue(last.snapshot.recentAuditEvents.any { it.title.contains("DEGRADASI BOBOT") })
    }

    @Test
    fun handlesV2V3AndMetaUnifiedWithNonFiniteSafety() {
        val tracker = OrthogonalDeviationTracker()
        val v2 = listOf(
            OrthogonalEngineSignal("V2-A", "Trend", 1_000L, ApexDirection.BUY, 2700.0, 2685.0, 2730.0, 2745.0, 15.0, 1.9, "OK", true)
        )
        val v3 = listOf(
            AcademicEngineSignal("V3-A", "Carry", 1_000L, ApexDirection.SELL, Double.NaN, 2715.0, 2670.0, 2655.0, Double.NaN, 1.8, "OK", true)
        )
        val res = tracker.recordAndEvaluate(
            tournamentSignals = listOf(makeOrth("BOCPDH", ApexDirection.BUY)),
            orthogonalV2Signals = v2,
            academicV3Signals = v3,
            metaEdge = AurumMetaSignal(ready = true, verdict = MetaEdgeVerdict.BUY_SETUP, direction = ApexDirection.BUY, confidencePct = 66, riskUsd = 14.0, netRr1x = 1.7),
            barTimestampMs = 5_000_000L,
            nowMs = 5_000_000L
        )
        assertEquals(4, res.snapshot.totalEngines)
        assertTrue(res.snapshot.rows.all { it.deviationFromConsensus.isFinite() && it.slDistanceZ.isFinite() && it.entryPrice.isFinite() })
    }
}
