package com.example.data.cloud

import androidx.annotation.Keep
import com.example.core.EngineConfig
import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.PlaybookType
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.SmtDivergenceState
import com.example.core.TradingSignal

import com.example.core.Indicators

private val SAFE_ID_REGEX = Regex("[^a-zA-Z0-9_\\-]")

private fun finiteCoerce(value: Double, fallback: Double, min: Double, max: Double): Double =
    if (value.isFinite()) value.coerceIn(min, max) else fallback

/**
 * Sanitizes any local idempotency key into a Firestore-rule-compliant document ID (^[a-zA-Z0-9_\-]{1,128}$).
 * Appends a short SHA-256 suffix when exceeding 128 chars to avoid truncation collisions.
 */
fun sanitizeFirestoreDocId(raw: String): String {
    val cleaned = raw.trim().replace(SAFE_ID_REGEX, "_")
    val nonEmpty = if (cleaned.isEmpty()) "doc_${System.currentTimeMillis()}" else cleaned
    if (nonEmpty.length <= 128) return nonEmpty
    val hash = Indicators.sha256Hex(raw.trim()).take(12)
    return "${nonEmpty.take(115)}_$hash"
}

@Keep
data class CloudUserProfile(
    val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val lastSyncMs: Long = 0L,
    val createdAt: Long? = null,
    val updatedAt: Long? = null
)

@Keep
data class CloudSignalDoc(
    val id: String = "",
    val userId: String = "",
    val idempotencyKey: String = "",
    val timestampMs: Long = 0L,
    val playbookCode: String = "A",
    val direction: String = "BUY",
    val status: String = "ACTIVE",
    val entryPrice: Double = 0.0,
    val stopLoss: Double = 0.0,
    val tp1Price: Double = 0.0,
    val tp2Price: Double = 0.0,
    val netRr: Double = 0.0,
    val suggestedLots: Double = 0.0,
    val realizedR: Double? = null,
    val rationale: String = "",
    val regime: String = "TRANSITION",
    val session: String = "INTER_SESSION",
    val createdAt: Long? = null,
    val updatedAt: Long? = null
) {
    fun toDomain(): TradingSignal = TradingSignal(
        idempotencyKey = idempotencyKey.ifBlank { id },
        timestampMs = timestampMs,
        expiresAtMs = timestampMs + 90L * 60_000L,
        playbook = PlaybookType.entries.firstOrNull { it.code == playbookCode } ?: PlaybookType.A_TREND,
        direction = if (direction == "SELL") SignalDirection.SELL else SignalDirection.BUY,
        entryPrice = finiteCoerce(entryPrice, 0.0, 0.0, 99999.0),
        stopLoss = finiteCoerce(stopLoss, 0.0, 0.0, 99999.0),
        tp1Price = finiteCoerce(tp1Price, 0.0, 0.0, 99999.0),
        tp2Price = finiteCoerce(tp2Price, 0.0, 0.0, 99999.0),
        netRr = finiteCoerce(netRr, 0.0, -10.0, 100.0),
        grossRr = finiteCoerce(netRr, 0.0, -10.0, 100.0),
        suggestedLots = finiteCoerce(suggestedLots, 0.0, 0.0, 1000.0),
        riskPctUsed = 0.0,
        atrM15 = 0.0,
        spreadAtSignal = 0.0,
        sRawAtSignal = 0.0,
        sNormAtSignal = 0.0,
        regime = MarketRegime.entries.firstOrNull { it.name == regime } ?: MarketRegime.TRANSITION,
        session = MarketSession.entries.firstOrNull { it.name == session } ?: MarketSession.INTER_SESSION,
        htfBias = "NETRAL",
        smtState = SmtDivergenceState.NONE,
        status = SignalStatus.entries.firstOrNull { it.name == status } ?: SignalStatus.ACTIVE,
        rationale = rationale,
        realizedR = realizedR?.takeIf { it.isFinite() }?.coerceIn(-50.0, 50.0)
    )

    companion object {
        fun createMap(uid: String, signal: TradingSignal): Map<String, Any> {
            val base = mutableMapOf<String, Any>(
                "userId" to uid,
                "idempotencyKey" to signal.idempotencyKey.take(160),
                "timestampMs" to signal.timestampMs.coerceAtLeast(1L),
                "playbookCode" to signal.playbook.code,
                "direction" to signal.direction.name,
                "status" to signal.status.name,
                "entryPrice" to finiteCoerce(signal.entryPrice, 0.01, 0.01, 99999.0),
                "stopLoss" to finiteCoerce(signal.stopLoss, 0.01, 0.01, 99999.0),
                "tp1Price" to finiteCoerce(signal.tp1Price, 0.01, 0.01, 99999.0),
                "tp2Price" to finiteCoerce(signal.tp2Price, 0.01, 0.01, 99999.0),
                "netRr" to finiteCoerce(signal.netRr, 0.0, -10.0, 100.0),
                "suggestedLots" to finiteCoerce(signal.suggestedLots, 0.0, 0.0, 1000.0),
                "rationale" to signal.rationale.take(1200),
                "regime" to signal.regime.name.take(64),
                "session" to signal.session.name.take(64),
                "createdAt" to System.currentTimeMillis(),
                "updatedAt" to System.currentTimeMillis()
            )
            signal.realizedR?.takeIf { it.isFinite() }?.let { r ->
                base["realizedR"] = r.coerceIn(-50.0, 50.0)
            }
            return base
        }

        fun updateOutcomeMap(signal: TradingSignal): Map<String, Any> {
            val map = mutableMapOf<String, Any>(
                "status" to signal.status.name,
                "rationale" to signal.rationale.take(1200),
                "updatedAt" to System.currentTimeMillis()
            )
            signal.realizedR?.takeIf { it.isFinite() }?.let { r ->
                map["realizedR"] = r.coerceIn(-50.0, 50.0)
            }
            return map
        }
    }
}

@Keep
data class CloudEngineSettingsDoc(
    val id: String = "",
    val userId: String = "",
    val equityUsd: Double = 1000.0,
    val baseRiskPct: Double = 0.5,
    val brokerPreset: String = "ECN_RAW",
    val commissionRtPerLot: Double = 7.0,
    val slippageBufferUsd: Double = 0.2,
    val brokerSpreadOffsetUsd: Double = 0.0,
    val brokerPriceOffsetUsd: Double = 0.0,
    val minConfluenceAlerts: Int = 3,
    val minStopFloorPct: Double = 0.18,
    val swapFree: Boolean = false,
    val dailySwapUsdPerOz: Double = 0.08,
    val blockNyOpenWhipsaw: Boolean = true,
    val onlyPrimeSessionsAlert: Boolean = true,
    val pollingIntervalSec: Int = 3,
    val createdAt: Long? = null,
    val updatedAt: Long? = null
) {
    fun applyTo(base: EngineConfig): EngineConfig = base.copy(
        equityUsd = finiteCoerce(equityUsd, base.equityUsd, 10.0, 100_000_000.0),
        baseRiskPct = finiteCoerce(baseRiskPct, base.baseRiskPct, 0.1, 5.0),
        brokerPreset = brokerPreset.ifBlank { base.brokerPreset },
        commissionRtPerLot = finiteCoerce(commissionRtPerLot, base.commissionRtPerLot, 0.0, 500.0),
        slippageBufferUsd = finiteCoerce(slippageBufferUsd, base.slippageBufferUsd, 0.0, 20.0),
        brokerSpreadOffsetUsd = finiteCoerce(brokerSpreadOffsetUsd, base.brokerSpreadOffsetUsd, 0.0, 2.0),
        brokerPriceOffsetUsd = finiteCoerce(brokerPriceOffsetUsd, base.brokerPriceOffsetUsd, -5.0, 5.0),
        minConfluenceAlerts = minConfluenceAlerts.coerceIn(2, 11),
        minStopFloorPct = finiteCoerce(minStopFloorPct, base.minStopFloorPct, 0.0, 2.0),
        isSwapFree = swapFree,
        dailySwapUsdPerOz = finiteCoerce(dailySwapUsdPerOz, base.dailySwapUsdPerOz, 0.0, 5.0),
        blockNyOpenWhipsaw = blockNyOpenWhipsaw,
        onlyPrimeSessionsAlert = onlyPrimeSessionsAlert,
        pollingIntervalSec = pollingIntervalSec.coerceIn(2, 30)
    )

    companion object {
        fun createMap(uid: String, cfg: EngineConfig): Map<String, Any> = mapOf(
            "userId" to uid,
            "equityUsd" to finiteCoerce(cfg.equityUsd, 1000.0, 10.0, 100_000_000.0),
            "baseRiskPct" to finiteCoerce(cfg.baseRiskPct, 0.5, 0.1, 5.0),
            "brokerPreset" to cfg.brokerPreset.ifBlank { "ECN_RAW" }.take(40),
            "commissionRtPerLot" to finiteCoerce(cfg.commissionRtPerLot, 7.0, 0.0, 500.0),
            "slippageBufferUsd" to finiteCoerce(cfg.slippageBufferUsd, 0.2, 0.0, 20.0),
            "brokerSpreadOffsetUsd" to finiteCoerce(cfg.brokerSpreadOffsetUsd, 0.0, 0.0, 2.0),
            "brokerPriceOffsetUsd" to finiteCoerce(cfg.brokerPriceOffsetUsd, 0.0, -5.0, 5.0),
            "minConfluenceAlerts" to cfg.minConfluenceAlerts.coerceIn(2, 11),
            "minStopFloorPct" to finiteCoerce(cfg.minStopFloorPct, 0.18, 0.0, 2.0),
            "swapFree" to cfg.isSwapFree,
            "dailySwapUsdPerOz" to finiteCoerce(cfg.dailySwapUsdPerOz, 0.0, 0.0, 5.0),
            "blockNyOpenWhipsaw" to cfg.blockNyOpenWhipsaw,
            "onlyPrimeSessionsAlert" to cfg.onlyPrimeSessionsAlert,
            "pollingIntervalSec" to cfg.pollingIntervalSec.coerceIn(2, 30),
            "createdAt" to System.currentTimeMillis(),
            "updatedAt" to System.currentTimeMillis()
        )

        fun updateMap(cfg: EngineConfig): Map<String, Any> = mapOf(
            "equityUsd" to finiteCoerce(cfg.equityUsd, 1000.0, 10.0, 100_000_000.0),
            "baseRiskPct" to finiteCoerce(cfg.baseRiskPct, 0.5, 0.1, 5.0),
            "brokerPreset" to cfg.brokerPreset.ifBlank { "ECN_RAW" }.take(40),
            "commissionRtPerLot" to finiteCoerce(cfg.commissionRtPerLot, 7.0, 0.0, 500.0),
            "slippageBufferUsd" to finiteCoerce(cfg.slippageBufferUsd, 0.2, 0.0, 20.0),
            "brokerSpreadOffsetUsd" to finiteCoerce(cfg.brokerSpreadOffsetUsd, 0.0, 0.0, 2.0),
            "brokerPriceOffsetUsd" to finiteCoerce(cfg.brokerPriceOffsetUsd, 0.0, -5.0, 5.0),
            "minConfluenceAlerts" to cfg.minConfluenceAlerts.coerceIn(2, 11),
            "minStopFloorPct" to finiteCoerce(cfg.minStopFloorPct, 0.18, 0.0, 2.0),
            "swapFree" to cfg.isSwapFree,
            "dailySwapUsdPerOz" to finiteCoerce(cfg.dailySwapUsdPerOz, 0.0, 0.0, 5.0),
            "blockNyOpenWhipsaw" to cfg.blockNyOpenWhipsaw,
            "onlyPrimeSessionsAlert" to cfg.onlyPrimeSessionsAlert,
            "pollingIntervalSec" to cfg.pollingIntervalSec.coerceIn(2, 30),
            "updatedAt" to System.currentTimeMillis()
        )
    }
}

@Keep
data class CloudAiInsightDoc(
    val id: String = "",
    val userId: String = "",
    val kind: String = "JOURNAL_REVIEW",
    val title: String = "",
    val body: String = "",
    val groundingStamp: String = "",
    val modelUsed: String = "",
    val createdAt: Long? = null,
    val updatedAt: Long? = null
)
