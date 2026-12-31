package com.example

import com.example.core.EngineConfig
import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.PlaybookType
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.SmtDivergenceState
import com.example.core.TradingSignal
import com.example.data.cloud.CloudEngineSettingsDoc
import com.example.data.cloud.CloudSignalDoc
import com.example.data.cloud.sanitizeFirestoreDocId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Fase6SecurityAndCloudAuditTest {

    private fun sampleSignal(
        entry: Double = 3000.0,
        sl: Double = 2990.0,
        tp1: Double = 3020.0,
        tp2: Double = 3035.0,
        netRr: Double = 2.0,
        lots: Double = 0.05
    ) = TradingSignal(
        idempotencyKey = "SIG_2026_TEST_1",
        timestampMs = 1_798_000_000_000L,
        expiresAtMs = 1_798_005_400_000L,
        playbook = PlaybookType.A_TREND,
        direction = SignalDirection.BUY,
        entryPrice = entry,
        stopLoss = sl,
        tp1Price = tp1,
        tp2Price = tp2,
        netRr = netRr,
        grossRr = netRr,
        suggestedLots = lots,
        riskPctUsed = 0.5,
        atrM15 = 5.0,
        spreadAtSignal = 0.25,
        sRawAtSignal = 1.0,
        sNormAtSignal = 0.2,
        regime = MarketRegime.TRENDING,
        session = MarketSession.INTER_SESSION,
        htfBias = "BULLISH",
        smtState = SmtDivergenceState.NONE,
        status = SignalStatus.ACTIVE,
        rationale = "Test signal"
    )

    @Test
    fun cloudEngineSettingsDoc_applyToAndMapsNeverLeakNonFinite() {
        val base = EngineConfig(
            equityUsd = 2500.0,
            baseRiskPct = 0.5,
            commissionRtPerLot = 7.0,
            slippageBufferUsd = 0.2,
            brokerSpreadOffsetUsd = 0.1,
            brokerPriceOffsetUsd = 0.5,
            minStopFloorPct = 0.2,
            dailySwapUsdPerOz = 0.08
        )
        val corruptDoc = CloudEngineSettingsDoc(
            equityUsd = Double.NaN,
            baseRiskPct = Double.POSITIVE_INFINITY,
            commissionRtPerLot = Double.NaN,
            slippageBufferUsd = Double.NEGATIVE_INFINITY,
            brokerSpreadOffsetUsd = Double.NaN,
            brokerPriceOffsetUsd = Double.NaN,
            minStopFloorPct = Double.NaN,
            dailySwapUsdPerOz = Double.POSITIVE_INFINITY
        )
        val applied = corruptDoc.applyTo(base)
        assertEquals(2500.0, applied.equityUsd, 1e-9)
        assertEquals(0.5, applied.baseRiskPct, 1e-9)
        assertEquals(7.0, applied.commissionRtPerLot, 1e-9)
        assertEquals(0.2, applied.slippageBufferUsd, 1e-9)
        assertEquals(0.1, applied.brokerSpreadOffsetUsd, 1e-9)
        assertEquals(0.5, applied.brokerPriceOffsetUsd, 1e-9)
        assertEquals(0.2, applied.minStopFloorPct, 1e-9)
        assertEquals(0.08, applied.dailySwapUsdPerOz, 1e-9)

        val badCfg = base.copy(
            equityUsd = Double.NaN,
            baseRiskPct = Double.NaN,
            commissionRtPerLot = Double.POSITIVE_INFINITY,
            slippageBufferUsd = Double.NaN,
            brokerSpreadOffsetUsd = Double.NaN,
            brokerPriceOffsetUsd = Double.NaN,
            minStopFloorPct = Double.NaN,
            dailySwapUsdPerOz = Double.NaN
        )
        val createMap = CloudEngineSettingsDoc.createMap("uid123", badCfg)
        val updateMap = CloudEngineSettingsDoc.updateMap(badCfg)
        listOf(createMap, updateMap).forEach { m ->
            listOf(
                "equityUsd", "baseRiskPct", "commissionRtPerLot", "slippageBufferUsd",
                "brokerSpreadOffsetUsd", "brokerPriceOffsetUsd", "minStopFloorPct", "dailySwapUsdPerOz"
            ).forEach { key ->
                val v = (m[key] as Number).toDouble()
                assertTrue("Expected finite cloud setting for $key, got $v", v.isFinite())
            }
        }
    }

    @Test
    fun cloudSignalDoc_createMapGuardsNonFiniteValues() {
        val badSig = sampleSignal(
            entry = Double.NaN,
            sl = Double.POSITIVE_INFINITY,
            tp1 = Double.NaN,
            tp2 = Double.NEGATIVE_INFINITY,
            netRr = Double.NaN,
            lots = Double.NaN
        )
        val map = CloudSignalDoc.createMap("uid123", badSig)
        listOf("entryPrice", "stopLoss", "tp1Price", "tp2Price", "netRr", "suggestedLots").forEach { key ->
            val v = (map[key] as Number).toDouble()
            assertTrue("Expected finite cloud signal value for $key, got $v", v.isFinite())
        }
        val corruptCloudDoc = CloudSignalDoc(
            entryPrice = Double.NaN,
            stopLoss = Double.POSITIVE_INFINITY,
            tp1Price = Double.NaN,
            tp2Price = Double.NaN,
            netRr = Double.NaN,
            suggestedLots = Double.NaN,
            realizedR = Double.NaN
        )
        val domain = corruptCloudDoc.toDomain()
        assertTrue(domain.entryPrice.isFinite())
        assertTrue(domain.stopLoss.isFinite())
        assertTrue(domain.tp1Price.isFinite())
        assertTrue(domain.tp2Price.isFinite())
        assertTrue(domain.netRr.isFinite())
        assertTrue(domain.suggestedLots.isFinite())
        assertTrue(domain.realizedR == null)
    }

    @Test
    fun sanitizeFirestoreDocId_avoidsTruncationCollisions() {
        val prefix = "SIG_" + "A".repeat(130)
        val id1 = sanitizeFirestoreDocId(prefix + "_ONE")
        val id2 = sanitizeFirestoreDocId(prefix + "_TWO")
        assertEquals(128, id1.length)
        assertEquals(128, id2.length)
        assertNotEquals("Long IDs sharing first 128 chars must not collide", id1, id2)
    }
}
