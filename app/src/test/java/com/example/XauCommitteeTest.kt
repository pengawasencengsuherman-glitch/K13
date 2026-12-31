package com.example

import com.example.core.ApexDirection
import com.example.core.BacktestHypothesisRecord
import com.example.core.BocpdHawkesEngine
import com.example.core.ChallengerSignal
import com.example.core.CusumSprtEngine
import com.example.core.DeskVote
import com.example.core.DfaOuEngine
import com.example.core.EngineSnapshot
import com.example.core.FeedSource
import com.example.core.GlobalSafetyCheck
import com.example.core.HmmFilterEngine
import com.example.core.HypothesisRegistryCodec
import com.example.core.LiveQuote
import com.example.core.PermEntropyEngine
import com.example.core.RecapPeriod
import com.example.core.SignalRecapSummary
import com.example.core.XauCommittee
import com.example.data.ai.OfflineDisciplineEvaluator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class XauCommitteeTest {

    private val baseTs = 1_766_400_000_000L

    private fun challenger(
        engineId: String,
        engineName: String,
        dir: ApexDirection,
        actionable: Boolean = true,
        gateReason: String = if (actionable) "ACTIVE" else "STANDBY"
    ) = ChallengerSignal(
        engineId = engineId,
        engineName = engineName,
        familyTag = "Test",
        timestampMs = baseTs,
        direction = dir,
        convictionPct = 76,
        entryPrice = 3000.0,
        stopLoss = if (dir == ApexDirection.SELL) 3010.0 else 2990.0,
        tp1Price = if (dir == ApexDirection.SELL) 2980.0 else 3020.0,
        tp2Price = if (dir == ApexDirection.SELL) 2970.0 else 3030.0,
        riskUsd = 10.0,
        netRr = 1.9,
        isActionable = actionable,
        gateReason = gateReason,
        rationale = "Test signal"
    )

    private fun sampleQuote() = LiveQuote(
        bid = 2999.8,
        ask = 3000.2,
        mid = 3000.0,
        spreadPrice = 0.40,
        quoteTimestampMs = baseTs,
        receivedAtMs = baseTs,
        source = FeedSource.YAHOO_GCF
    )

    @Test
    fun committee_buyConsensusWithSafeRiskReturnsBuy() {
        val snapshot = EngineSnapshot(
            quote = sampleQuote(),
            tournamentSignals = listOf(
                challenger(BocpdHawkesEngine.ENGINE_ID, BocpdHawkesEngine.ENGINE_NAME, ApexDirection.BUY),
                challenger(DfaOuEngine.ENGINE_ID, DfaOuEngine.ENGINE_NAME, ApexDirection.BUY)
            ),
            globalSafety = GlobalSafetyCheck(true, null),
            staleTickSec = 3.0,
            vaultChecksum = "abcdef1234567890"
        )
        val verdict = XauCommittee.evaluate(snapshot)
        assertEquals(DeskVote.BUY, verdict.overallVote)
        assertEquals(4, verdict.seats.size)
        assertEquals(DeskVote.BUY, verdict.seats.first { it.id == "SEQ_TREND" }.vote)
        assertEquals(DeskVote.BUY, verdict.seats.first { it.id == "FRACTAL_SPEC" }.vote)
        assertEquals(DeskVote.NEUTRAL, verdict.seats.first { it.id == "STATE_MICRO" }.vote)
        assertEquals(DeskVote.CLEAR, verdict.seats.first { it.id == "RISK" }.vote)
        assertTrue(verdict.evidenceStamp.contains("BUKTI XAUUSD"))
        assertTrue(verdict.evidenceStamp.contains("Vault#abcdef12"))
    }

    @Test
    fun committee_riskVetoOverridesDirectionalDesks() {
        val snapshot = EngineSnapshot(
            quote = sampleQuote(),
            tournamentSignals = listOf(
                challenger(BocpdHawkesEngine.ENGINE_ID, BocpdHawkesEngine.ENGINE_NAME, ApexDirection.BUY),
                challenger(DfaOuEngine.ENGINE_ID, DfaOuEngine.ENGINE_NAME, ApexDirection.BUY)
            ),
            globalSafety = GlobalSafetyCheck(false, "Berita USD High-Impact 5m lagi")
        )
        val verdict = XauCommittee.evaluate(snapshot)
        assertEquals(DeskVote.VETO, verdict.overallVote)
        assertEquals(DeskVote.VETO, verdict.seats.first { it.id == "RISK" }.vote)
        assertTrue(verdict.headline.contains("Berita USD High-Impact"))
    }

    @Test
    fun committee_conflictBetweenOrInsideDesksReturnsConflict() {
        val interDeskConflict = EngineSnapshot(
            tournamentSignals = listOf(
                challenger(BocpdHawkesEngine.ENGINE_ID, BocpdHawkesEngine.ENGINE_NAME, ApexDirection.BUY),
                challenger(HmmFilterEngine.ENGINE_ID, HmmFilterEngine.ENGINE_NAME, ApexDirection.SELL)
            ),
            globalSafety = GlobalSafetyCheck(true, null)
        )
        assertEquals(DeskVote.CONFLICT, XauCommittee.evaluate(interDeskConflict).overallVote)

        val intraDeskConflict = EngineSnapshot(
            tournamentSignals = listOf(
                challenger(DfaOuEngine.ENGINE_ID, DfaOuEngine.ENGINE_NAME, ApexDirection.BUY),
                challenger(PermEntropyEngine.ENGINE_ID, PermEntropyEngine.ENGINE_NAME, ApexDirection.SELL)
            ),
            globalSafety = GlobalSafetyCheck(true, null)
        )
        val verdict = XauCommittee.evaluate(intraDeskConflict)
        assertEquals(DeskVote.CONFLICT, verdict.seats.first { it.id == "FRACTAL_SPEC" }.vote)
        assertEquals(DeskVote.CONFLICT, verdict.overallVote)
    }

    @Test
    fun committee_excludesStandbyAndWarmupSignals() {
        val snapshot = EngineSnapshot(
            tournamentSignals = listOf(
                challenger(BocpdHawkesEngine.ENGINE_ID, BocpdHawkesEngine.ENGINE_NAME, ApexDirection.BUY, actionable = false, gateReason = "WARMUP"),
                challenger(CusumSprtEngine.ENGINE_ID, CusumSprtEngine.ENGINE_NAME, ApexDirection.BUY, actionable = false, gateReason = "STANDBY"),
                challenger(DfaOuEngine.ENGINE_ID, DfaOuEngine.ENGINE_NAME, ApexDirection.SELL, actionable = false, gateReason = "STANDBY")
            ),
            globalSafety = GlobalSafetyCheck(true, null)
        )
        val verdict = XauCommittee.evaluate(snapshot)
        assertEquals(DeskVote.NEUTRAL, verdict.overallVote)
        assertEquals(DeskVote.NEUTRAL, verdict.seats.first { it.id == "SEQ_TREND" }.vote)
        assertEquals(DeskVote.NEUTRAL, verdict.seats.first { it.id == "FRACTAL_SPEC" }.vote)
        assertEquals(DeskVote.NEUTRAL, verdict.seats.first { it.id == "STATE_MICRO" }.vote)
    }

    @Test
    fun hypothesisRegistryCodec_roundTripsCapsAt10AndDropsNonFinite() {
        val records = (1..12).map { i ->
            BacktestHypothesisRecord(
                id = "HYP-$i",
                timestampMs = baseTs + i * 1_000L,
                barsTested = 200 + i,
                spreadUsd = 0.45,
                slippageUsd = 0.10,
                commissionPerOzUsd = 0.05,
                isNetR = 1.5,
                oosNetR = if (i == 1) Double.NaN else 0.8 + i * 0.1,
                oosWinRatePct = 55.0,
                oosProfitFactor = 1.45,
                oosMaxDdR = 2.5,
                costDragPerTradeR = 0.06,
                sourceTag = "YAHOO_GCF",
                basisAnomalySkipped = i % 2 == 0
            )
        }
        val encoded = HypothesisRegistryCodec.encode(records)
        val decoded = HypothesisRegistryCodec.decode(encoded)
        // records.take(10) drops HYP-1 (NaN) -> 9 valid records retained
        assertEquals(9, decoded.size)
        assertEquals("HYP-2", decoded.first().id)
        assertEquals("HYP-10", decoded.last().id)
        assertTrue(decoded.first().basisAnomalySkipped)

        // Malformed JSON or NaN/out-of-range fields handled safely
        assertTrue(HypothesisRegistryCodec.decode("{bad").isEmpty())
        val rawCorrupt = """[{"id":"X","ts":100,"bars":50,"spread":-5,"slippage":0,"comm":0,"isR":1,"oosR":1,"oosWr":150,"oosPf":2.0,"oosDd":1,"costR":0.1,"src":"GC=F","anom":false}]"""
        val sanitized = HypothesisRegistryCodec.decode(rawCorrupt)
        assertEquals(1, sanitized.size)
        assertEquals(0.0, sanitized.first().spreadUsd, 1e-6)
        assertEquals(100.0, sanitized.first().oosWinRatePct, 1e-6)
    }

    @Test
    fun offlineEvaluator_uses3of11AndIncludesGroundingStamp() = runTest {
        val evaluator = OfflineDisciplineEvaluator()
        val recap = SignalRecapSummary(
            period = RecapPeriod.DAYS_30,
            totalSignals = 10,
            closedCount = 6,
            wins = 3,
            losses = 3,
            profitFactor = 1.10,
            totalNetR = 0.4,
            expectancyR = 0.07,
            maxDrawdownR = 1.5
        )
        val perf = evaluator.reviewPerformance(recap)
        assertFalse(perf.body.contains("3/6"))
        assertTrue(perf.body.contains("≥ 3/11"))
        assertTrue(perf.groundingStamp.contains("BUKTI JURNAL"))
        assertTrue(perf.groundingStamp.contains("PF 1.10"))

        val macro = evaluator.summarizeMacroRisk(
            EngineSnapshot(
                quote = sampleQuote(),
                globalSafety = GlobalSafetyCheck(true, null),
                vaultChecksum = "9988776655"
            )
        )
        assertTrue(macro.groundingStamp.contains("BUKTI XAUUSD"))
        assertTrue(macro.groundingStamp.contains("Vault#99887766"))
    }
}
