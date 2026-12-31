package com.example.data

import com.example.core.AcademicEngineSignal
import com.example.core.AcademicQuantEngines
import com.example.core.AdaptiveWeightTracker
import com.example.core.ApexDirection
import com.example.core.BasisCalibrator
import com.example.core.BocpdHawkesEngine
import com.example.core.BocpdHawkesSignal
import com.example.core.Candle
import com.example.core.ChallengerSignal
import com.example.core.EngineConfig
import com.example.core.EnginePerfStat
import com.example.core.FeedSource
import com.example.core.H1CoreEngine
import com.example.core.H1CoreVerdict
import com.example.core.LiveEngineRecapCalculator
import com.example.core.LiveQuote
import com.example.core.MarketSession
import com.example.core.MarketSessionClock
import com.example.core.OrthogonalEngineSignal
import com.example.core.OrthogonalQuantEngines
import com.example.core.QuantTournamentEngine
import com.example.core.ShadowPositionEvaluator
import com.example.core.ShadowPositionRecord
import com.example.core.ShadowStepResult
import com.example.core.SignalDirection
import com.example.core.TournamentEngineRecord
import com.example.core.TournamentLiveState
import com.example.core.TradingSignal
import java.util.Locale
import kotlin.math.abs

/**
 * Cohesive coordinator extracted from [ZuhriRepository] handling:
 * - Orthogonal V2 (7) & Academic V3 (3) + H1 Core-4 research shadow evaluation with H1 cache
 * - Solo per-engine virtual shadow position lifecycle stepping & bracket entries
 * - Pure active-signal milestone alert detection (SL / BE / TP1 / +1.0R)
 */
internal object ZuhriShadowCoordinator {

    private const val LIVE_RESEARCH_H1_WINDOW = 560

    data class ResearchH1CacheKey(
        val warmupSize: Int,
        val warmupLastTs: Long,
        val liveSize: Int,
        val liveLastTs: Long,
        val offsetCents: Long,
        val skippedAnomaly: Boolean,
        val h1Source: FeedSource,
        val m15Source: FeedSource
    )

    class ResearchShadowState {
        var cachedResearchH1Key: ResearchH1CacheKey? = null
        var cachedResearchH1Merged: List<Candle> = emptyList()
        var cachedV2Signals: List<OrthogonalEngineSignal> = emptyList()
        var cachedV3Signals: List<AcademicEngineSignal> = emptyList()
        var cachedBocpdSignal: BocpdHawkesSignal? = null
        var cachedTournamentSignals: List<ChallengerSignal> = emptyList()
        var lastLoggedResearchKey: String? = null
    }

    data class ResearchShadowResult(
        val v2Signals: List<OrthogonalEngineSignal>,
        val v3Signals: List<AcademicEngineSignal>,
        val h1CoreVerdict: H1CoreVerdict,
        val label: String,
        val auditLogDetail: String?,
        val hasCoreV2Actionable: Boolean = false,
        val notifyKey: String? = null,
        val latestH1BarTs: Long = 0L,
        val bocpdSignal: BocpdHawkesSignal? = null,
        val tournamentSignals: List<ChallengerSignal> = emptyList()
    )

    data class TournamentStepResult(
        val state: TournamentLiveState,
        val dirty: Boolean
    )

    data class BocpdShadowState(
        val stat: EnginePerfStat = EnginePerfStat(),
        val openShadow: ShadowPositionRecord? = null
    )

    data class BocpdShadowStepResult(
        val state: BocpdShadowState,
        val dirty: Boolean
    )

    data class SoloShadowUpdateResult(
        val updatedStats: Map<String, EnginePerfStat>,
        val runtimeDirty: Boolean,
        val soloStatsDirty: Boolean
    )

    enum class MilestoneType { SL_OR_BE, TP1, ONE_R_BE }

    data class MilestoneAlertDecision(
        val type: MilestoneType,
        val auditLevel: String,
        val auditTitle: String,
        val notificationTitle: String,
        val message: String,
        val speechId: String,
        val speechEn: String
    )

    // Reuse single source of truth from BasisCalibrator.CORE_V2_ENGINE_NAMES

    fun evaluateResearchShadow(
        state: ResearchShadowState,
        warmupH1Cache: List<Candle>,
        lastNotifiedResearchKey: String?,
        h1: List<Candle>,
        h1Source: FeedSource,
        m15Source: FeedSource,
        quote: LiveQuote?,
        calOffsetUsd: Double,
        calSkippedAnomaly: Boolean,
        nowMs: Long,
        shouldEval: Boolean,
        effectiveSpread: Double,
        config: EngineConfig
    ): ResearchShadowResult {
        val rhKey = ResearchH1CacheKey(
            warmupSize = warmupH1Cache.size,
            warmupLastTs = warmupH1Cache.lastOrNull()?.timestampMs ?: 0L,
            liveSize = h1.size,
            liveLastTs = h1.lastOrNull()?.timestampMs ?: 0L,
            offsetCents = Math.round(calOffsetUsd * 100.0),
            skippedAnomaly = calSkippedAnomaly,
            h1Source = h1Source,
            m15Source = m15Source
        )
        val evalH1Research = if (state.cachedResearchH1Key == rhKey && state.cachedResearchH1Merged.isNotEmpty()) {
            state.cachedResearchH1Merged
        } else {
            val researchH1Raw = if (warmupH1Cache.size > h1.size) {
                val tailWarmup = warmupH1Cache.takeLast(LIVE_RESEARCH_H1_WINDOW + 30)
                (tailWarmup + h1).associateBy { it.timestampMs }.values.sortedBy { it.timestampMs }
            } else h1
            val alignedH1Research = BasisCalibrator.alignTimeframeForSource(
                candles = researchH1Raw,
                timeframeSource = h1Source,
                anchorSource = m15Source,
                anchorOffsetUsd = calOffsetUsd,
                anchorWasSkippedAnomaly = calSkippedAnomaly,
                spotQuote = quote,
                anchorHasCandles = true
            )
            BasisCalibrator.closedBarsOnly(alignedH1Research, 60L * 60_000L, nowMs)
                .takeLast(LIVE_RESEARCH_H1_WINDOW)
                .also {
                    state.cachedResearchH1Key = rhKey
                    state.cachedResearchH1Merged = it
                }
        }
        val spread = if (effectiveSpread.isFinite()) effectiveSpread.coerceAtLeast(0.10) else 0.25
        val comm = config.commissionRtPerLot / config.contractSizeOz.coerceAtLeast(1.0)
        val v2 = if (shouldEval || state.cachedV2Signals.isEmpty()) {
            runCatching {
                OrthogonalQuantEngines.evaluateLatest(evalH1Research, spread, config.slippageBufferUsd, comm)
            }.getOrElse { state.cachedV2Signals }
                .also { state.cachedV2Signals = it }
        } else state.cachedV2Signals
        val v3 = if (shouldEval || state.cachedV3Signals.isEmpty()) {
            runCatching {
                AcademicQuantEngines.evaluateLatest(evalH1Research, spread, config.slippageBufferUsd, comm)
            }.getOrElse { state.cachedV3Signals }
                .also { state.cachedV3Signals = it }
        } else state.cachedV3Signals
        val bocpd = if (shouldEval || state.cachedBocpdSignal == null) {
            runCatching {
                BocpdHawkesEngine.evaluateLatest(evalH1Research, spread, config.slippageBufferUsd, comm)
            }.getOrElse { state.cachedBocpdSignal }
                .also { state.cachedBocpdSignal = it }
        } else state.cachedBocpdSignal
        val tournamentSigs = if (shouldEval || state.cachedTournamentSignals.isEmpty()) {
            runCatching {
                QuantTournamentEngine.evaluateAllLatest(
                    candles = evalH1Research,
                    spreadUsd = spread,
                    slippageUsd = config.slippageBufferUsd,
                    commissionPerOzUsd = comm,
                    precomputedBocpd = bocpd,
                    nowMs = nowMs
                )
            }.getOrElse { state.cachedTournamentSignals }
                .also { state.cachedTournamentSignals = it }
        } else state.cachedTournamentSignals
        val ready = evalH1Research.size > OrthogonalQuantEngines.MIN_WARMUP_BARS
        val label = if (!ready) {
            "Warmup H1 ${evalH1Research.size}/${OrthogonalQuantEngines.MIN_WARMUP_BARS + 1} bar"
        } else {
            val coreAct = v2.filter { it.isActionable && it.engineName in BasisCalibrator.CORE_V2_ENGINE_NAMES }
            val coreBuy = coreAct.count { it.direction == ApexDirection.BUY }
            val coreSell = coreAct.count { it.direction == ApexDirection.SELL }
            val v2Buy = v2.count { it.isActionable && it.direction == ApexDirection.BUY }
            val v2Sell = v2.count { it.isActionable && it.direction == ApexDirection.SELL }
            val v3Act = v3.filter { it.isActionable }
            val parts = buildList {
                if (coreBuy > 0 && coreSell > 0) {
                    add("Inti V2 KONFLIK ($coreBuy B/$coreSell S)")
                } else if (coreAct.isNotEmpty()) {
                    val dirLabel = coreAct.first().direction.label
                    val names = coreAct.joinToString("+") { it.engineName.removeSuffix(" V2") }
                    add("Inti V2 LIVE $dirLabel: $names")
                }
                if (v2Buy > 0 && v2Sell == 0) add("V2 $v2Buy/7 BUY")
                if (v2Sell > 0 && v2Buy == 0) add("V2 $v2Sell/7 SELL")
                if (v2Buy > 0 && v2Sell > 0) add("V2 campur ($v2Buy B/$v2Sell S)")
                if (v3Act.isNotEmpty()) add("V3 ${v3Act.size}/3 aktif")
            }
            if (parts.isEmpty()) "Netral · H1 ${evalH1Research.size} bar siap"
            else parts.joinToString(" · ") + " (H1 LIVE)"
        }
        var auditDetail: String? = null
        var hasCoreV2 = false
        var notifyKeyOut: String? = null
        if (ready) {
            val latestH1Ts = evalH1Research.last().timestampMs
            val coreV2Act = v2.filter { it.isActionable && it.engineName in BasisCalibrator.CORE_V2_ENGINE_NAMES }
            val coreBuy = coreV2Act.count { it.direction == ApexDirection.BUY }
            val coreSell = coreV2Act.count { it.direction == ApexDirection.SELL }
            val coreHasConflict = coreBuy > 0 && coreSell > 0
            val coreDir = when {
                coreHasConflict -> null
                coreBuy > 0 -> ApexDirection.BUY
                coreSell > 0 -> ApexDirection.SELL
                else -> null
            }
            hasCoreV2 = coreDir != null
            val actionableV3 = v3.filter { it.isActionable }
            val v2Buy = v2.count { it.isActionable && it.direction == ApexDirection.BUY }
            val v2Sell = v2.count { it.isActionable && it.direction == ApexDirection.SELL }
            val shouldLog = coreV2Act.isNotEmpty() || actionableV3.size >= 2 || v2Buy >= 3 || v2Sell >= 3
            val rKey = "$latestH1Ts|C${coreBuy}B${coreSell}S|${v2Buy}B${v2Sell}S|V3${actionableV3.size}"
            if (shouldLog && rKey != state.lastLoggedResearchKey) {
                state.lastLoggedResearchKey = rKey
                val prefix = if (hasCoreV2) "Sinyal utama H1 V2 LIVE: " else "Aktivitas riset H1 (bukan inti V2): "
                auditDetail = prefix + (
                    v2.filter { it.isActionable }.map { "${it.engineName} ${it.direction.label}" } +
                        actionableV3.map { "${it.engineName} ${it.direction.label}" }
                    ).joinToString(", ")
            }
            val inFridayPreClose = MarketSessionClock.isFridayPreClose(nowMs) || MarketSessionClock.isWeekendClosed(nowMs)
            val coreTag = coreV2Act
                .sortedBy { it.engineName }
                .joinToString("+") { it.engineName.removeSuffix(" V2") }
            val notifyKey = "$latestH1Ts|${coreDir?.name ?: "N"}|$coreTag"
            if (coreDir != null && !inFridayPreClose && notifyKey != lastNotifiedResearchKey) {
                notifyKeyOut = notifyKey
            }
        }
        val latestH1TsOut = if (ready) evalH1Research.last().timestampMs else 0L
        val h1CoreVerdict = runCatching {
            H1CoreEngine.evaluateLatest(
                closedH1 = evalH1Research,
                v3Signals = v3,
                v2Signals = v2,
                spreadUsd = spread,
                slippageUsd = config.slippageBufferUsd,
                commissionPerOzUsd = comm
            )
        }.getOrDefault(H1CoreVerdict())
        return ResearchShadowResult(v2, v3, h1CoreVerdict, label, auditDetail, hasCoreV2, notifyKeyOut, latestH1TsOut, bocpd, tournamentSigs)
    }

    fun updateTournamentShadows(
        current: TournamentLiveState,
        signals: List<ChallengerSignal>,
        effectiveQuote: LiveQuote,
        extraCostPerOz: Double,
        nowMs: Long,
        session: MarketSession
    ): TournamentStepResult {
        if (signals.isEmpty()) return TournamentStepResult(current, dirty = false)
        val sigMap = signals.associateBy { it.engineId }
        val marketOpen = session != MarketSession.WEEKEND_STANDBY &&
            session != MarketSession.ROLLOVER_BLACKOUT
        var dirty = false
        val nextRecs = LinkedHashMap<String, TournamentEngineRecord>(QuantTournamentEngine.ALL_IDS.size)

        for (id in QuantTournamentEngine.ALL_IDS) {
            var rec = current.records[id] ?: TournamentEngineRecord()
            val open = rec.openShadow

            // Step active open shadow if not eliminated
            if (open != null && !rec.eliminated && open.openedAtMs != nowMs) {
                when (val step = ShadowPositionEvaluator.step(open, effectiveQuote, costPerOzUsd = extraCostPerOz, nowMs = nowMs)) {
                    is ShadowStepResult.HitSl,
                    is ShadowStepResult.HitTp1,
                    is ShadowStepResult.TimeStop -> {
                        val realizedR = when (step) {
                            is ShadowStepResult.HitSl -> step.realizedR
                            is ShadowStepResult.HitTp1 -> step.realizedR
                            is ShadowStepResult.TimeStop -> step.realizedR
                            else -> 0.0
                        }
                        val newStat = if (realizedR.isFinite()) {
                            when {
                                realizedR > 0.05 -> rec.stat.copy(wins = rec.stat.wins + 1, netR = rec.stat.netR + realizedR)
                                realizedR < -0.05 -> rec.stat.copy(losses = rec.stat.losses + 1, netR = rec.stat.netR + realizedR)
                                else -> rec.stat.copy(breakevens = rec.stat.breakevens + 1, netR = rec.stat.netR + realizedR)
                            }
                        } else rec.stat
                        rec = rec.copy(stat = newStat, openShadow = null)
                        dirty = true
                    }
                    is ShadowStepResult.Keep -> {
                        if (step.justMovedToBe) {
                            rec = rec.copy(openShadow = step.record)
                            dirty = true
                        }
                    }
                }
            }

            // Open a new virtual shadow position ONLY if engine is not auto-eliminated
            val sig = sigMap[id]
            if (marketOpen && !rec.eliminated && rec.openShadow == null && sig?.isActionable == true) {
                val dir = when (sig.direction) {
                    ApexDirection.BUY -> SignalDirection.BUY
                    ApexDirection.SELL -> SignalDirection.SELL
                    ApexDirection.NEUTRAL -> null
                }
                if (dir != null && LiveEngineRecapCalculator.isValidBracket(dir, sig.entryPrice, sig.stopLoss, sig.tp1Price)) {
                    val realisticEntry = if (dir == SignalDirection.BUY) effectiveQuote.ask else effectiveQuote.bid
                    if (LiveEngineRecapCalculator.isValidBracket(dir, realisticEntry, sig.stopLoss, sig.tp1Price)) {
                        rec = rec.copy(
                            openShadow = ShadowPositionRecord(
                                key = id,
                                dir = dir,
                                entry = realisticEntry,
                                sl = sig.stopLoss,
                                tp1 = sig.tp1Price,
                                engines = setOf(id),
                                movedToBe = false,
                                openedAtMs = nowMs
                            )
                        )
                        dirty = true
                    }
                }
            }
            nextRecs[id] = rec
        }

        val (eliminatedRecs, elimDirty) = QuantTournamentEngine.applyLiveElimination(
            records = nextRecs,
            autoElimEnabled = current.autoElimEnabled
        )
        return TournamentStepResult(
            state = current.copy(records = eliminatedRecs),
            dirty = dirty || elimDirty
        )
    }

    fun updateBocpdShadow(
        current: BocpdShadowState,
        bocpdSignal: BocpdHawkesSignal?,
        effectiveQuote: LiveQuote,
        extraCostPerOz: Double,
        nowMs: Long,
        session: MarketSession
    ): BocpdShadowStepResult {
        var stat = current.stat
        var open = current.openShadow
        var dirty = false

        if (open != null && open.openedAtMs != nowMs) {
            when (val step = ShadowPositionEvaluator.step(open, effectiveQuote, costPerOzUsd = extraCostPerOz, nowMs = nowMs)) {
                is ShadowStepResult.HitSl,
                is ShadowStepResult.HitTp1,
                is ShadowStepResult.TimeStop -> {
                    val realizedR = when (step) {
                        is ShadowStepResult.HitSl -> step.realizedR
                        is ShadowStepResult.HitTp1 -> step.realizedR
                        is ShadowStepResult.TimeStop -> step.realizedR
                        else -> 0.0
                    }
                    if (realizedR.isFinite()) {
                        stat = when {
                            realizedR > 0.05 -> stat.copy(wins = stat.wins + 1, netR = stat.netR + realizedR)
                            realizedR < -0.05 -> stat.copy(losses = stat.losses + 1, netR = stat.netR + realizedR)
                            else -> stat.copy(breakevens = stat.breakevens + 1, netR = stat.netR + realizedR)
                        }
                    }
                    open = null
                    dirty = true
                }
                is ShadowStepResult.Keep -> {
                    if (step.justMovedToBe) {
                        open = step.record
                        dirty = true
                    }
                }
            }
        }

        val marketOpen = session != MarketSession.WEEKEND_STANDBY &&
            session != MarketSession.ROLLOVER_BLACKOUT
        if (marketOpen && open == null && bocpdSignal?.isActionable == true) {
            val dir = when (bocpdSignal.direction) {
                ApexDirection.BUY -> SignalDirection.BUY
                ApexDirection.SELL -> SignalDirection.SELL
                ApexDirection.NEUTRAL -> null
            }
            if (dir != null && LiveEngineRecapCalculator.isValidBracket(dir, bocpdSignal.entryPrice, bocpdSignal.stopLoss, bocpdSignal.tp1Price)) {
                val realisticEntry = if (dir == SignalDirection.BUY) effectiveQuote.ask else effectiveQuote.bid
                if (LiveEngineRecapCalculator.isValidBracket(dir, realisticEntry, bocpdSignal.stopLoss, bocpdSignal.tp1Price)) {
                    open = ShadowPositionRecord(
                        key = BocpdHawkesEngine.ENGINE_ID,
                        dir = dir,
                        entry = realisticEntry,
                        sl = bocpdSignal.stopLoss,
                        tp1 = bocpdSignal.tp1Price,
                        engines = setOf(BocpdHawkesEngine.ENGINE_ID),
                        movedToBe = false,
                        openedAtMs = nowMs
                    )
                    dirty = true
                }
            }
        }

        return BocpdShadowStepResult(BocpdShadowState(stat = stat, openShadow = open), dirty = dirty)
    }

    fun encodeBocpdShadowState(state: BocpdShadowState): String {
        val root = org.json.JSONObject()
        root.put("w", state.stat.wins)
        root.put("l", state.stat.losses)
        root.put("b", state.stat.breakevens)
        root.put("r", if (state.stat.netR.isFinite()) state.stat.netR else 0.0)
        val open = state.openShadow
        if (open != null) {
            root.put(
                "open",
                org.json.JSONObject()
                    .put("k", open.key)
                    .put("d", open.dir.name)
                    .put("e", open.entry)
                    .put("s", open.sl)
                    .put("t", open.tp1)
                    .put("m", open.movedToBe)
                    .put("ts", open.openedAtMs)
            )
        }
        return root.toString()
    }

    fun decodeBocpdShadowState(raw: String?): BocpdShadowState {
        if (raw.isNullOrBlank()) return BocpdShadowState()
        return runCatching {
            val root = org.json.JSONObject(raw)
            val stat = EnginePerfStat(
                wins = root.optInt("w", 0).coerceAtLeast(0),
                losses = root.optInt("l", 0).coerceAtLeast(0),
                breakevens = root.optInt("b", 0).coerceAtLeast(0),
                netR = root.optDouble("r", 0.0).let { if (it.isFinite()) it else 0.0 }
            )
            val openObj = root.optJSONObject("open")
            val open = if (openObj != null) {
                val dir = runCatching { SignalDirection.valueOf(openObj.optString("d", "BUY")) }.getOrDefault(SignalDirection.BUY)
                val entry = openObj.optDouble("e", 0.0)
                val sl = openObj.optDouble("s", 0.0)
                val tp1 = openObj.optDouble("t", 0.0)
                if (LiveEngineRecapCalculator.isValidBracket(dir, entry, sl, tp1)) {
                    ShadowPositionRecord(
                        key = openObj.optString("k", BocpdHawkesEngine.ENGINE_ID),
                        dir = dir,
                        entry = entry,
                        sl = sl,
                        tp1 = tp1,
                        engines = setOf(BocpdHawkesEngine.ENGINE_ID),
                        movedToBe = openObj.optBoolean("m", false),
                        openedAtMs = openObj.optLong("ts", 0L).coerceAtLeast(0L)
                    )
                } else null
            } else null
            BocpdShadowState(stat = stat, openShadow = open)
        }.getOrDefault(BocpdShadowState())
    }

    fun updateSoloShadows(
        activeSoloShadows: MutableMap<String, ShadowPositionRecord>,
        currentStats: Map<String, EnginePerfStat>,
        effectiveQuote: LiveQuote,
        extraCostPerOz: Double,
        nowMs: Long,
        session: MarketSession,
        tournamentSignals: List<ChallengerSignal>
    ): SoloShadowUpdateResult {
        var runtimeDirty = false
        var soloStatsDirty = false
        var stats = currentStats
        if (activeSoloShadows.isNotEmpty()) {
            val toRemove = ArrayList<String>()
            val toUpdate = ArrayList<Pair<String, ShadowPositionRecord>>()
            for ((engineId, openSolo) in activeSoloShadows) {
                if (openSolo.openedAtMs == nowMs) continue
                when (val step = ShadowPositionEvaluator.step(openSolo, effectiveQuote, costPerOzUsd = extraCostPerOz, nowMs = nowMs)) {
                    is ShadowStepResult.HitSl -> {
                        stats = AdaptiveWeightTracker.recordOutcome(stats, setOf(engineId), step.realizedR)
                        soloStatsDirty = true
                        runtimeDirty = true
                        toRemove.add(engineId)
                    }
                    is ShadowStepResult.HitTp1 -> {
                        stats = AdaptiveWeightTracker.recordOutcome(stats, setOf(engineId), step.realizedR)
                        soloStatsDirty = true
                        runtimeDirty = true
                        toRemove.add(engineId)
                    }
                    is ShadowStepResult.TimeStop -> {
                        stats = AdaptiveWeightTracker.recordOutcome(stats, setOf(engineId), step.realizedR)
                        soloStatsDirty = true
                        runtimeDirty = true
                        toRemove.add(engineId)
                    }
                    is ShadowStepResult.Keep -> {
                        if (step.justMovedToBe) {
                            toUpdate.add(engineId to step.record)
                            runtimeDirty = true
                        }
                    }
                }
            }
            toRemove.forEach { activeSoloShadows.remove(it) }
            toUpdate.forEach { (id, rec) -> activeSoloShadows[id] = rec }
        }

        val marketOpenForSolo = session != MarketSession.WEEKEND_STANDBY &&
            session != MarketSession.ROLLOVER_BLACKOUT
        if (marketOpenForSolo) {
            for (sig in tournamentSignals) {
                if (!sig.isActionable || activeSoloShadows.containsKey(sig.engineId)) continue
                val dir = when (sig.direction) {
                    ApexDirection.BUY -> SignalDirection.BUY
                    ApexDirection.SELL -> SignalDirection.SELL
                    ApexDirection.NEUTRAL -> null
                } ?: continue
                if (!LiveEngineRecapCalculator.isValidBracket(dir, sig.entryPrice, sig.stopLoss, sig.tp1Price)) continue
                val realisticEntry = if (dir == SignalDirection.BUY) effectiveQuote.ask else effectiveQuote.bid
                if (!LiveEngineRecapCalculator.isValidBracket(dir, realisticEntry, sig.stopLoss, sig.tp1Price)) continue
                activeSoloShadows[sig.engineId] = ShadowPositionRecord(
                    key = sig.engineId,
                    dir = dir,
                    entry = realisticEntry,
                    sl = sig.stopLoss,
                    tp1 = sig.tp1Price,
                    engines = setOf(sig.engineId),
                    movedToBe = false,
                    openedAtMs = nowMs
                )
                runtimeDirty = true
            }
        }
        return SoloShadowUpdateResult(stats, runtimeDirty, soloStatsDirty)
    }

    fun evaluateMilestoneAlert(
        activeSig: TradingSignal?,
        effectiveQuote: LiveQuote?,
        staleSec: Double,
        maxStaleAllowedSec: Double,
        brokerPriceOffsetUsd: Double,
        isBeArmed: Boolean,
        lastMilestoneSlKey: String?,
        lastMilestoneTp1Key: String?,
        lastMilestoneBeKey: String?
    ): MilestoneAlertDecision? {
        if (activeSig == null || effectiveQuote == null || staleSec > maxStaleAllowedSec) return null
        val isBuy = activeSig.direction == SignalDirection.BUY
        val exitPrice = if (isBuy) effectiveQuote.bid else effectiveQuote.ask
        val slDist = abs(activeSig.entryPrice - activeSig.stopLoss)
        val effectiveSl = if (isBeArmed) activeSig.entryPrice else activeSig.stopLoss
        val oneRPrice = if (isBuy) activeSig.entryPrice + slDist else activeSig.entryPrice - slDist
        val hitOneR = slDist >= 0.5 && if (isBuy) exitPrice >= oneRPrice else exitPrice <= oneRPrice
        val hitTp1 = if (isBuy) exitPrice >= activeSig.tp1Price else exitPrice <= activeSig.tp1Price
        val hitSl = if (isBuy) exitPrice <= effectiveSl else exitPrice >= effectiveSl
        return when {
            hitSl && activeSig.idempotencyKey != lastMilestoneSlKey -> {
                val slTitle = if (isBeArmed) "Area BE Tersentuh" else "Area Stop Loss Tersentuh"
                MilestoneAlertDecision(
                    type = MilestoneType.SL_OR_BE,
                    auditLevel = "GATE",
                    auditTitle = "$slTitle · ${activeSig.direction.label}",
                    notificationTitle = slTitle,
                    message = String.format(Locale.US, "Harga exit %.2f menyentuh level %.2f.", exitPrice + brokerPriceOffsetUsd, effectiveSl + brokerPriceOffsetUsd),
                    speechId = if (isBeArmed) "Harga kembali ke titik modal breakeven." else "Peringatan. Harga menyentuh area stop loss.",
                    speechEn = if (isBeArmed) "Price returned to breakeven." else "Warning. Price touched stop loss zone."
                )
            }
            hitTp1 && activeSig.idempotencyKey != lastMilestoneTp1Key -> MilestoneAlertDecision(
                type = MilestoneType.TP1,
                auditLevel = "SIGNAL",
                auditTitle = "TP1 TERCAPAI · ${activeSig.direction.label}",
                notificationTitle = "TP1 Tercapai · Geser SL ke BE",
                message = String.format(Locale.US, "TP1 %.2f tersentuh (exit %.2f)! Ambil 50%% profit & geser SL ke BE.", activeSig.tp1Price + brokerPriceOffsetUsd, exitPrice + brokerPriceOffsetUsd),
                speechId = "Target TP1 tercapai. Ambil sebagian profit dan geser stop loss ke titik modal.",
                speechEn = "Take profit one reached. Move stop loss to breakeven."
            )
            hitOneR && activeSig.idempotencyKey != lastMilestoneBeKey && activeSig.idempotencyKey != lastMilestoneTp1Key -> MilestoneAlertDecision(
                type = MilestoneType.ONE_R_BE,
                auditLevel = "SIGNAL",
                auditTitle = "+1.0R · Geser SL ke BE · ${activeSig.direction.label}",
                notificationTitle = "+1.0R Tercapai · Geser SL ke BE",
                message = String.format(Locale.US, "Profit +1.0R tercapai (exit %.2f). Disarankan geser SL ke BE %.2f.", exitPrice + brokerPriceOffsetUsd, activeSig.entryPrice + brokerPriceOffsetUsd),
                speechId = "Profit satu R tercapai. Segera geser stop loss ke titik modal.",
                speechEn = "One R profit reached. Move stop loss to breakeven."
            )
            else -> null
        }
    }
}
