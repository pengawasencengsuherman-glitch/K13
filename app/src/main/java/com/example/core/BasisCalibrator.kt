package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs

enum class SimpleActionVerdict(val headline: String, val badge: String) {
    UNDECA_BUY("BUY KONFLUENSI (11/11)", "11/11 SEPAKAT"),
    UNDECA_SELL("SELL KONFLUENSI (11/11)", "11/11 SEPAKAT"),
    DECA_BUY("BUY KONFLUENSI (10/11)", "10/11 SEPAKAT"),
    DECA_SELL("SELL KONFLUENSI (10/11)", "10/11 SEPAKAT"),
    NONA_BUY("BUY KONFLUENSI (9/11)", "9/11 SEPAKAT"),
    NONA_SELL("SELL KONFLUENSI (9/11)", "9/11 SEPAKAT"),
    OCTA_BUY("BUY KONFLUENSI (8/11)", "8/11 SEPAKAT"),
    OCTA_SELL("SELL KONFLUENSI (8/11)", "8/11 SEPAKAT"),
    HEPTA_BUY("BUY KONFLUENSI (7/11)", "7/11 SEPAKAT"),
    HEPTA_SELL("SELL KONFLUENSI (7/11)", "7/11 SEPAKAT"),
    HEXA_BUY("BUY KONFLUENSI (6/11)", "6/11 SEPAKAT"),
    HEXA_SELL("SELL KONFLUENSI (6/11)", "6/11 SEPAKAT"),
    PENTA_BUY("BUY KONFLUENSI (5/11)", "5/11 SEPAKAT"),
    PENTA_SELL("SELL KONFLUENSI (5/11)", "5/11 SEPAKAT"),
    QUAD_BUY("BUY KUAT (4/11)", "4/11 SEPAKAT"),
    QUAD_SELL("SELL KUAT (4/11)", "4/11 SEPAKAT"),
    TRIPLE_BUY("BUY KUAT (3+)", "3 MESIN SEPAKAT"),
    TRIPLE_SELL("SELL KUAT (3+)", "3 MESIN SEPAKAT"),
    STRONG_BUY("BUY SEARAH (2+)", "2 MESIN SEARAH"),
    STRONG_SELL("SELL SEARAH (2+)", "2 MESIN SEARAH"),
    SINGLE_BUY("BUY (1 MESIN)", "MODERAT"),
    SINGLE_SELL("SELL (1 MESIN)", "MODERAT"),
    AVOID_CONFLICT("HINDARI (KONFLIK)", "BERLAWANAN"),
    WAIT("TUNGGU", "BELUM AMAN")
}

@Immutable
data class SimpleSignalCardState(
    val verdict: SimpleActionVerdict = SimpleActionVerdict.WAIT,
    val oneLineReason: String = "Menunggu data live dan konfirmasi 11 mesin independen (6 keluarga).",
    val entryPrice: Double? = null,
    val stopLoss: Double? = null,
    val takeProfit: Double? = null,
    val safeLots: Double? = null,
    val netRr: Double? = null,
    val zoneText: String? = null,
    val checklistSummary: String = "BCP:— · DFA:— · EVT:— · VR:— · HMM:— · GRZ:— · VPN:— · MKV:— · THS:— · PME:— · CSM:—"
)

/**
 * Normalizes futures/proxy OHLCV candles (e.g., COMEX GC=F) onto the live Spot XAUUSD price scale.
 * Eliminates the $10-$45 futures contango basis distortion that corrupts z_drift, VWAP, Supertrend, and SL/TP.
 */
object BasisCalibrator {

    data class CalibrationResult(
        val candles: List<Candle>,
        val offsetUsd: Double,
        val wasApplied: Boolean,
        val wasSkippedAnomaly: Boolean = false,
        val rawOffsetUsd: Double = 0.0
    )

    fun alignToSpot(candles: List<Candle>, spotQuote: LiveQuote?, maxReasonableOffsetUsd: Double = 150.0): CalibrationResult {
        if (candles.isEmpty() || spotQuote == null) {
            return CalibrationResult(candles, 0.0, false)
        }
        if (!spotQuote.mid.isFinite()) {
            return CalibrationResult(candles, 0.0, false, wasSkippedAnomaly = true, rawOffsetUsd = 0.0)
        }
        if (spotQuote.mid <= 100.0) {
            return CalibrationResult(candles, 0.0, false)
        }
        val refClose = candles.last().close
        if (!refClose.isFinite() || refClose <= 100.0) {
            return CalibrationResult(candles, 0.0, false, wasSkippedAnomaly = true, rawOffsetUsd = 0.0)
        }
        val rawOffset = spotQuote.mid - refClose
        if (!rawOffset.isFinite()) {
            return CalibrationResult(candles, 0.0, false, wasSkippedAnomaly = true, rawOffsetUsd = 0.0)
        }
        if (abs(rawOffset) < 0.05) {
            return CalibrationResult(candles, 0.0, false, wasSkippedAnomaly = false, rawOffsetUsd = rawOffset)
        }
        if (abs(rawOffset) > maxReasonableOffsetUsd) {
            return CalibrationResult(candles, 0.0, false, wasSkippedAnomaly = true, rawOffsetUsd = rawOffset)
        }
        val shifted = candles.map { c ->
            c.copy(
                open = c.open + rawOffset,
                high = c.high + rawOffset,
                low = c.low + rawOffset,
                close = c.close + rawOffset
            )
        }
        return CalibrationResult(shifted, rawOffset, true, wasSkippedAnomaly = false, rawOffsetUsd = rawOffset)
    }

    /**
     * Prevents silently mixing OHLCV warmup caches from incompatible feeds (e.g. COMEX GC=F vs PAXG).
     */
    fun shouldMergeWarmupCache(existingSource: FeedSource, incomingSource: FeedSource): Boolean =
        existingSource == incomingSource

    /**
     * Applies a precomputed basis offset from the anchor timeframe (e.g. M15) so M5/M15/H1
     * stay strictly anchored to the exact same price scale.
     */
    fun applyOffset(candles: List<Candle>, offsetUsd: Double): List<Candle> {
        if (candles.isEmpty() || !offsetUsd.isFinite() || abs(offsetUsd) < 0.05) return candles
        return candles.map { c ->
            c.copy(
                open = c.open + offsetUsd,
                high = c.high + offsetUsd,
                low = c.low + offsetUsd,
                close = c.close + offsetUsd
            )
        }
    }

    /**
     * Aligns a secondary timeframe (M5/H1) onto Spot without mixing price scales across feeds.
     * Never applies an anchor GC=F offset onto PAXG candles (aligns independently instead).
     */
    fun alignTimeframeForSource(
        candles: List<Candle>,
        timeframeSource: FeedSource,
        anchorSource: FeedSource,
        anchorOffsetUsd: Double,
        anchorWasSkippedAnomaly: Boolean,
        spotQuote: LiveQuote?,
        anchorHasCandles: Boolean = true
    ): List<Candle> {
        if (candles.isEmpty()) return candles
        if (!anchorHasCandles || timeframeSource != anchorSource) {
            return alignToSpot(candles, spotQuote).candles
        }
        return if (anchorWasSkippedAnomaly) candles else applyOffset(candles, anchorOffsetUsd)
    }

    @Immutable
    data class BrokerComparisonResult(
        val sampleCount: Int,
        val bestLagBars: Int,
        val bestLagMinutes: Long,
        val medianBasisUsd: Double,
        val meanBasisUsd: Double,
        val p95AbsDiffUsd: Double,
        val maxAbsDiffUsd: Double
    )

    /**
     * Measures basis offset (broker - proxy) and bar lag between a proxy feed (e.g. Yahoo GC=F)
     * and user-uploaded broker XAUUSD CSV candles.
     * Convention: bestLagBars < 0 means proxy lags behind broker by |bestLagBars| bars.
     */
    fun measureBrokerComparison(
        proxyCandles: List<Candle>,
        brokerCandles: List<Candle>,
        maxLagBars: Int = 4,
        barDurationMs: Long = 15L * 60_000L
    ): BrokerComparisonResult? {
        if (proxyCandles.size < 5 || brokerCandles.size < 5 || barDurationMs <= 0L) return null
        val brokerByTs = brokerCandles.associateBy { it.timestampMs }
        val sortedProxy = proxyCandles.sortedBy { it.timestampMs }
        val limit = maxLagBars.coerceIn(0, 8)

        var bestLag = 0
        var bestScore = Double.POSITIVE_INFINITY
        var bestPairs: List<Pair<Candle, Candle>> = emptyList()

        for (lag in -limit..limit) {
            val shiftMs = lag * barDurationMs
            val pairs = ArrayList<Pair<Candle, Candle>>()
            for (p in sortedProxy) {
                val b = brokerByTs[p.timestampMs + shiftMs]
                if (b != null) pairs.add(p to b)
            }
            if (pairs.size < 5) continue
            val deltaErrors = ArrayList<Double>(pairs.size)
            for (i in 1 until pairs.size) {
                val prev = pairs[i - 1]
                val curr = pairs[i]
                if (curr.first.timestampMs - prev.first.timestampMs == barDurationMs) {
                    val dp = curr.first.close - prev.first.close
                    val db = curr.second.close - prev.second.close
                    deltaErrors.add(abs(db - dp))
                }
            }
            val score = if (deltaErrors.size >= 3) {
                deltaErrors.average()
            } else {
                val diffs = pairs.map { it.second.close - it.first.close }
                val med = diffs.sorted()[diffs.size / 2]
                diffs.map { abs(it - med) }.average()
            }
            if (score.isFinite() && score < bestScore) {
                bestScore = score
                bestLag = lag
                bestPairs = pairs
            }
        }
        if (bestPairs.isEmpty()) return null
        val diffs = bestPairs.map { it.second.close - it.first.close }.sorted()
        val absDiffs = bestPairs.map { abs(it.second.close - it.first.close) }.sorted()
        val n = diffs.size
        val med = if (n % 2 == 1) diffs[n / 2] else (diffs[n / 2 - 1] + diffs[n / 2]) / 2.0
        val p95Idx = ((n - 1) * 0.95).toInt().coerceIn(0, n - 1)
        return BrokerComparisonResult(
            sampleCount = n,
            bestLagBars = bestLag,
            bestLagMinutes = bestLag * (barDurationMs / 60_000L),
            medianBasisUsd = med,
            meanBasisUsd = diffs.average(),
            p95AbsDiffUsd = absDiffs[p95Idx],
            maxAbsDiffUsd = absDiffs.last()
        )
    }

    /**
     * Returns only closed candles (drops trailing forming or future-dated bars to prevent repainting/look-ahead).
     */
    fun closedBarsOnly(candles: List<Candle>, barDurationMs: Long, nowMs: Long): List<Candle> {
        if (candles.isEmpty() || barDurationMs <= 0L) return candles
        return candles.dropLastWhile { bar ->
            val elapsedSinceOpen = nowMs - bar.timestampMs
            elapsedSinceOpen < 0L || elapsedSinceOpen < barDurationMs
        }
    }

    val CORE_V2_ENGINE_NAMES: Set<String> = setOf(
        OrthogonalQuantEngines.NAME_ENTROPY_K,
        OrthogonalQuantEngines.NAME_STRAT_X,
        OrthogonalQuantEngines.NAME_CHRONO_F,
        OrthogonalQuantEngines.NAME_PULSE_V
    )

    data class CoreV2Plan(
        val direction: SignalDirection,
        val activeEngines: List<OrthogonalEngineSignal>,
        val coreTag: String,
        val lead: OrthogonalEngineSignal,
        val entryPrice: Double,
        val stopLoss: Double,
        val tp1Price: Double,
        val tp2Price: Double,
        val netRr: Double,
        val grossRr: Double,
        val riskPctUsed: Double,
        val safeLots: Double?,
        val zoneText: String
    )

    fun computeCoreV2Plan(
        v2Signals: List<OrthogonalEngineSignal>,
        quote: LiveQuote?,
        spreadCostUsd: Double,
        atrM15: Double,
        config: EngineConfig? = null
    ): CoreV2Plan? {
        val coreV2Active = v2Signals.filter { it.isActionable && it.engineName in CORE_V2_ENGINE_NAMES }
        if (coreV2Active.isEmpty()) return null
        val coreBuy = coreV2Active.count { it.direction == ApexDirection.BUY }
        val coreSell = coreV2Active.count { it.direction == ApexDirection.SELL }
        val dir = when {
            coreBuy > 0 && coreSell == 0 -> SignalDirection.BUY
            coreSell > 0 && coreBuy == 0 -> SignalDirection.SELL
            else -> return null
        }
        val isBuy = dir == SignalDirection.BUY
        val lead = coreV2Active.firstOrNull { it.engineName == OrthogonalQuantEngines.NAME_ENTROPY_K }
            ?: coreV2Active.firstOrNull { it.engineName == OrthogonalQuantEngines.NAME_STRAT_X }
            ?: coreV2Active.firstOrNull { it.engineName == OrthogonalQuantEngines.NAME_CHRONO_F }
            ?: coreV2Active.firstOrNull { it.engineName == OrthogonalQuantEngines.NAME_PULSE_V }
            ?: coreV2Active.first()
        val liveAnchor = quote?.let {
            val sidePrice = if (isBuy) it.ask else it.bid
            if (sidePrice.isFinite() && sidePrice > 0.0) sidePrice else it.mid.takeIf { m -> m.isFinite() && m > 0.0 }
        }
        val anchor = liveAnchor ?: lead.entryPrice
        val candidates = coreV2Active.map { Triple(it.entryPrice, it.stopLoss, it.tp1Price) }
        val med = MarketGuards.buildMedianTradeGeometry(isBuy, anchor, candidates)
        val entryPrice = med?.entryPrice ?: lead.entryPrice
        val stopLoss = med?.stopLoss ?: lead.stopLoss
        val tp1Price = med?.tp1Price ?: lead.tp1Price
        val slDist = abs(entryPrice - stopLoss)
        val tp1Dist = abs(tp1Price - entryPrice)
        val tp2LeadDist = abs(lead.tp2Price - lead.entryPrice).takeIf { it > tp1Dist } ?: (tp1Dist * 1.45)
        val tp2Price = if (isBuy) entryPrice + tp2LeadDist else entryPrice - tp2LeadDist
        val extraCost = config?.let {
            val slip = it.slippageBufferUsd.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0
            val comm = it.commissionRtPerLot.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0
            val contractOz = it.contractSizeOz.takeIf { v -> v.isFinite() && v > 0.0 } ?: 100.0
            slip + comm / contractOz
        } ?: 0.0
        val totalCost = (spreadCostUsd.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0) + extraCost
        val grossRr = if (slDist > 0.0 && slDist.isFinite() && tp1Dist.isFinite()) tp1Dist / slDist else lead.netRr
        val netRr = if (slDist > 0.0 && slDist.isFinite() && tp1Dist.isFinite()) {
            ((tp1Dist - totalCost) / (slDist + totalCost)).takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        } else {
            lead.netRr.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        }
        val riskPctUsed = config?.baseRiskPct?.takeIf { it.isFinite() }?.let { (it * 0.5).coerceIn(0.0, 0.50) } ?: 0.35
        val safeLots = config?.let { cfg ->
            ZfCoreEngine.calculateSafeLotSize(
                equityUsd = cfg.equityUsd,
                riskPct = riskPctUsed,
                entry = entryPrice,
                stopLoss = stopLoss,
                slippageBufferUsd = cfg.slippageBufferUsd,
                contractSizeOz = cfg.contractSizeOz,
                commissionRtPerLot = cfg.commissionRtPerLot,
                lotStep = cfg.lotStep,
                minLot = cfg.minLot,
                openCorrelatedRiskPct = cfg.openCorrelatedRiskPct,
                spreadUsd = spreadCostUsd
            ).safeLots.takeIf { lots -> lots > 0.0 }
        }
        val coreTag = coreV2Active
            .sortedBy { it.engineName }
            .joinToString("+") { it.engineName.removeSuffix(" V2") }
        val zoneText = MarketGuards.buildPullbackZone(dir, entryPrice, stopLoss, atrM15).label
        return CoreV2Plan(
            direction = dir,
            activeEngines = coreV2Active,
            coreTag = coreTag,
            lead = lead,
            entryPrice = entryPrice,
            stopLoss = stopLoss,
            tp1Price = tp1Price,
            tp2Price = tp2Price,
            netRr = netRr,
            grossRr = grossRr,
            riskPctUsed = riskPctUsed,
            safeLots = safeLots,
            zoneText = zoneText
        )
    }

    fun buildSimpleVerdict(
        snapshot: EngineSnapshot,
        config: EngineConfig? = null
    ): SimpleSignalCardState {
        val main = snapshot.activeSignal
        val conf = snapshot.confluence
        val signals = snapshot.tournamentSignals

        val checkLine = if (signals.isEmpty()) {
            "BCP:— · DFA:— · EVT:— · VR:— · HMM:— · GRZ:— · VPN:— · MKV:— · THS:— · PME:— · CSM:—"
        } else {
            signals.joinToString(" · ") { s ->
                val short = when (s.engineId) {
                    BocpdHawkesEngine.ENGINE_ID -> "BCP"
                    DfaOuEngine.ENGINE_ID -> "DFA"
                    EvtGpdEngine.ENGINE_ID -> "EVT"
                    VarianceRatioEngine.ENGINE_ID -> "VR"
                    HmmFilterEngine.ENGINE_ID -> "HMM"
                    GoertzelCycleEngine.ENGINE_ID -> "GRZ"
                    VpinKyleEngine.ENGINE_ID -> "VPN"
                    MarkovChainEngine.ENGINE_ID -> "MKV"
                    TheilSenEngine.ENGINE_ID -> "THS"
                    PermEntropyEngine.ENGINE_ID -> "PME"
                    CusumSprtEngine.ENGINE_ID -> "CSM"
                    else -> s.engineId.take(3)
                }
                val status = when {
                    s.gateReason == "WARMUP" || s.gateReason == "STANDBY" -> "OFF"
                    s.isActionable -> s.direction.label
                    else -> "${s.convictionPct}"
                }
                "$short:$status"
            }
        }

        val safetyWarning = if (!snapshot.globalSafety.isSafeForConfluenceAlert && !snapshot.globalSafety.blockingReason.isNullOrBlank()) {
            "⚠ ${snapshot.globalSafety.blockingReason} "
        } else ""
        if (!snapshot.globalSafety.isSafeForConfluenceAlert && main == null) {
            return SimpleSignalCardState(
                verdict = SimpleActionVerdict.WAIT,
                oneLineReason = snapshot.globalSafety.blockingReason ?: "Filter keamanan global menahan alert baru.",
                checklistSummary = checkLine
            )
        }

        val actionable = signals.filter { it.isActionable }
        val consensusGeometry = if (main == null && conf.direction != null) {
            val wantDir = if (conf.direction == SignalDirection.BUY) ApexDirection.BUY else ApexDirection.SELL
            val candidates = actionable
                .filter { it.direction == wantDir }
                .map { Triple(it.entryPrice, it.stopLoss, it.tp1Price) }
            if (candidates.isNotEmpty()) {
                val isBuyConf = conf.direction == SignalDirection.BUY
                val anchor = snapshot.quote?.let {
                    val side = if (isBuyConf) it.ask else it.bid
                    if (side.isFinite() && side > 0.0) side else it.mid.takeIf { m -> m.isFinite() && m > 0.0 }
                } ?: candidates.first().first
                MarketGuards.buildMedianTradeGeometry(isBuyConf, anchor, candidates)
            } else null
        } else null

        val firstAct = actionable.firstOrNull()
        val refEntry = main?.entryPrice ?: consensusGeometry?.entryPrice ?: firstAct?.entryPrice
        val refSl = main?.stopLoss ?: consensusGeometry?.stopLoss ?: firstAct?.stopLoss
        val refTp = main?.tp1Price ?: consensusGeometry?.tp1Price ?: firstAct?.tp1Price
        val refCostUsd = (snapshot.quote?.spreadPrice ?: snapshot.indicators.medianSpreadSameHour)
            .takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        val refExtraCostUsd = config?.let { cfg ->
            val slip = cfg.slippageBufferUsd.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0
            val comm = cfg.commissionRtPerLot.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0
            val contractOz = cfg.contractSizeOz.takeIf { v -> v.isFinite() && v > 0.0 } ?: 100.0
            slip + comm / contractOz
        } ?: 0.0
        val refFullCostUsd = refCostUsd + refExtraCostUsd
        val refRr = main?.netRr
            ?: consensusGeometry?.takeIf { it.slDistance > 0.0 }?.let {
                ((it.tp1Distance - refFullCostUsd) / (it.slDistance + refFullCostUsd))
                    .takeIf { v -> v.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
            }
            ?: firstAct?.netRr
        val refLots = main?.suggestedLots?.takeIf { it > 0.0 }
        val zoneTxt = snapshot.pullbackZone?.label

        val v2Plan = if (main == null && conf.status != ConfluenceStatus.CONFLICT) {
            computeCoreV2Plan(
                v2Signals = snapshot.orthogonalV2Signals,
                quote = snapshot.quote,
                spreadCostUsd = refCostUsd,
                atrM15 = snapshot.indicators.atrM15,
                config = config
            )?.takeIf { plan ->
                val oppDir = if (plan.direction == SignalDirection.BUY) ApexDirection.SELL else ApexDirection.BUY
                actionable.none { it.direction == oppDir }
            }
        } else null

        val promotedV2Card: SimpleSignalCardState? = v2Plan?.let { plan ->
            val isBuy = plan.direction == SignalDirection.BUY
            val v2Verdict = when (plan.activeEngines.size) {
                4 -> if (isBuy) SimpleActionVerdict.QUAD_BUY else SimpleActionVerdict.QUAD_SELL
                3 -> if (isBuy) SimpleActionVerdict.TRIPLE_BUY else SimpleActionVerdict.TRIPLE_SELL
                2 -> if (isBuy) SimpleActionVerdict.STRONG_BUY else SimpleActionVerdict.STRONG_SELL
                else -> if (isBuy) SimpleActionVerdict.SINGLE_BUY else SimpleActionVerdict.SINGLE_SELL
            }
            SimpleSignalCardState(
                verdict = v2Verdict,
                oneLineReason = "${safetyWarning}Inti H1 V2 (${plan.activeEngines.size}/4): ${plan.coreTag} searah ${plan.direction.label} (risiko ${String.format(Locale.US, "%.2f", plan.riskPctUsed)}%).",
                entryPrice = plan.entryPrice,
                stopLoss = plan.stopLoss,
                takeProfit = plan.tp1Price,
                safeLots = plan.safeLots,
                netRr = plan.netRr,
                zoneText = plan.zoneText,
                checklistSummary = "$checkLine · H1-V2:${plan.activeEngines.size}/4 ${plan.direction.label}"
            )
        }

        fun confCard(verdict: SimpleActionVerdict) = SimpleSignalCardState(
            verdict = verdict,
            oneLineReason = "$safetyWarning${conf.summary}",
            entryPrice = refEntry,
            stopLoss = refSl,
            takeProfit = refTp,
            safeLots = refLots,
            netRr = refRr,
            zoneText = zoneTxt,
            checklistSummary = checkLine
        )

        val candidate = when {
            conf.isUndecaConfluence && conf.direction != null && refEntry != null ->
                confCard(if (conf.direction == SignalDirection.BUY) SimpleActionVerdict.UNDECA_BUY else SimpleActionVerdict.UNDECA_SELL)
            conf.isDecaConfluence && conf.direction != null && refEntry != null ->
                confCard(if (conf.direction == SignalDirection.BUY) SimpleActionVerdict.DECA_BUY else SimpleActionVerdict.DECA_SELL)
            conf.isNonaConfluence && conf.direction != null && refEntry != null ->
                confCard(if (conf.direction == SignalDirection.BUY) SimpleActionVerdict.NONA_BUY else SimpleActionVerdict.NONA_SELL)
            conf.isOctaConfluence && conf.direction != null && refEntry != null ->
                confCard(if (conf.direction == SignalDirection.BUY) SimpleActionVerdict.OCTA_BUY else SimpleActionVerdict.OCTA_SELL)
            conf.isHeptaConfluence && conf.direction != null && refEntry != null ->
                confCard(if (conf.direction == SignalDirection.BUY) SimpleActionVerdict.HEPTA_BUY else SimpleActionVerdict.HEPTA_SELL)
            conf.isHexaConfluence && conf.direction != null && refEntry != null ->
                confCard(if (conf.direction == SignalDirection.BUY) SimpleActionVerdict.HEXA_BUY else SimpleActionVerdict.HEXA_SELL)
            conf.isPentaConfluence && conf.direction != null && refEntry != null ->
                confCard(if (conf.direction == SignalDirection.BUY) SimpleActionVerdict.PENTA_BUY else SimpleActionVerdict.PENTA_SELL)
            conf.isQuadConfluence && conf.direction != null && refEntry != null ->
                confCard(if (conf.direction == SignalDirection.BUY) SimpleActionVerdict.QUAD_BUY else SimpleActionVerdict.QUAD_SELL)
            conf.isTripleConfluence && conf.direction != null && refEntry != null ->
                confCard(if (conf.direction == SignalDirection.BUY) SimpleActionVerdict.TRIPLE_BUY else SimpleActionVerdict.TRIPLE_SELL)
            conf.status == ConfluenceStatus.CONFLUENCE_BUY && refEntry != null ->
                confCard(SimpleActionVerdict.STRONG_BUY)
            conf.status == ConfluenceStatus.CONFLUENCE_SELL && refEntry != null ->
                confCard(SimpleActionVerdict.STRONG_SELL)
            conf.status == ConfluenceStatus.CONFLICT -> SimpleSignalCardState(
                verdict = SimpleActionVerdict.AVOID_CONFLICT,
                oneLineReason = conf.summary,
                checklistSummary = checkLine
            )
            promotedV2Card != null -> promotedV2Card
            main != null -> SimpleSignalCardState(
                verdict = if (main.direction == SignalDirection.BUY) SimpleActionVerdict.SINGLE_BUY else SimpleActionVerdict.SINGLE_SELL,
                oneLineReason = "${safetyWarning}Sinyal H1 V2 aktif (pantau konfirmasi 11 mesin ortogonal).",
                entryPrice = main.entryPrice,
                stopLoss = main.stopLoss,
                takeProfit = main.tp1Price,
                safeLots = refLots,
                netRr = main.netRr,
                zoneText = zoneTxt,
                checklistSummary = checkLine
            )
            refEntry != null && firstAct != null -> SimpleSignalCardState(
                verdict = SimpleActionVerdict.WAIT,
                oneLineReason = "${firstAct.engineName} condong ${firstAct.direction.label} (skor ${firstAct.convictionPct}). ${snapshot.zfDiagnosticNote}",
                entryPrice = refEntry,
                stopLoss = refSl,
                takeProfit = refTp,
                netRr = refRr,
                zoneText = zoneTxt,
                checklistSummary = checkLine
            )
            !snapshot.gate.passed -> SimpleSignalCardState(
                verdict = SimpleActionVerdict.WAIT,
                oneLineReason = snapshot.gate.blockingReasons.firstOrNull() ?: "Filter keamanan menahan entry baru.",
                checklistSummary = checkLine
            )
            else -> SimpleSignalCardState(
                verdict = SimpleActionVerdict.WAIT,
                oneLineReason = snapshot.zfDiagnosticNote,
                checklistSummary = checkLine
            )
        }
        val primaryDirection = H1CoreEngine.validatedPrimaryDirection(snapshot.h1CoreVerdict, snapshot.metaEdge)
            ?: return SimpleSignalCardState(
                verdict = SimpleActionVerdict.WAIT,
                oneLineReason = "M15 OOS PF 0.57 (<1): nonaktif sebagai pemicu entry/alert. Menunggu Core-4 H1 (net RR 2× positif) tanpa konflik arah dari MetaEdge H1.",
                checklistSummary = candidate.checklistSummary
            )
        val core = snapshot.h1CoreVerdict
        return SimpleSignalCardState(
            verdict = if (primaryDirection == ApexDirection.BUY) SimpleActionVerdict.SINGLE_BUY else SimpleActionVerdict.SINGLE_SELL,
            oneLineReason = "Sinyal utama tervalidasi: Core-4 H1 + MetaEdge H1 searah; net RR 2× ${String.format(Locale.US, "%.2f", core.netRr2x)}. M15 OOS PF 0.57 (<1), nonaktif sebagai pemicu entry/alert.",
            entryPrice = core.entryPrice,
            stopLoss = core.stopLoss,
            takeProfit = core.tp1Price,
            netRr = core.netRr2x,
            zoneText = zoneTxt,
            checklistSummary = candidate.checklistSummary
        )
    }
}