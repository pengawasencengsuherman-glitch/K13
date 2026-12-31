package com.example.core

import androidx.compose.runtime.Immutable
import org.json.JSONObject
import java.util.Locale
import kotlin.math.sqrt

enum class TournamentStatus(val label: String) {
    CHAMPION("JUARA"),
    SURVIVOR("LOLOS"),
    WARMUP("WARMUP"),
    ELIMINATED("GUGUR")
}

enum class TournamentTimeframe(val label: String) {
    H1("H1"),
    M15("M15")
}

@Immutable
data class TournamentArenaRow(
    val rank: Int,
    val engineId: String,
    val engineName: String,
    val familyTag: String,
    val status: TournamentStatus,
    val eliminationReason: String?,
    val stats1x: ChallengerBacktestStats,
    val stats2x: ChallengerBacktestStats
)

@Immutable
data class TournamentReport(
    val computedAtMs: Long = 0L,
    val timeframe: TournamentTimeframe = TournamentTimeframe.H1,
    val datasetLabel: String = "-",
    val minTradesRequired: Int = QuantTournamentEngine.DEFAULT_MIN_WF_TRADES,
    val rows: List<TournamentArenaRow> = emptyList(),
    val championName: String? = null,
    val eliminatedCount: Int = 0,
    val survivorCount: Int = 0,
    val summaryNote: String = ""
)

@Immutable
data class TournamentEngineRecord(
    val stat: EnginePerfStat = EnginePerfStat(),
    val openShadow: ShadowPositionRecord? = null,
    val eliminated: Boolean = false,
    val eliminationReason: String? = null
)

@Immutable
data class TournamentLiveState(
    val autoElimEnabled: Boolean = true,
    val records: Map<String, TournamentEngineRecord> = QuantTournamentEngine.ALL_IDS.associateWith { TournamentEngineRecord() }
)

@Immutable
data class TournamentLiveRow(
    val rank: Int,
    val engineId: String,
    val engineName: String,
    val familyTag: String,
    val status: TournamentStatus,
    val eliminationReason: String?,
    val stat: EnginePerfStat,
    val openDirLabel: String?,
    val openMovedToBe: Boolean,
    val signal: ChallengerSignal?
)

/**
 * Independent 11-Engine Orthogonal Auto-Elimination Arena using strictly causal
 * walk-forward testing (1x & 2x realistic spread/slippage/commission/swap) and live shadow tracking.
 */
object QuantTournamentEngine {

    val ALL_IDS: List<String> = listOf(
        BocpdHawkesEngine.ENGINE_ID,
        DfaOuEngine.ENGINE_ID,
        EvtGpdEngine.ENGINE_ID,
        VarianceRatioEngine.ENGINE_ID,
        HmmFilterEngine.ENGINE_ID,
        GoertzelCycleEngine.ENGINE_ID,
        VpinKyleEngine.ENGINE_ID,
        MarkovChainEngine.ENGINE_ID,
        TheilSenEngine.ENGINE_ID,
        PermEntropyEngine.ENGINE_ID,
        CusumSprtEngine.ENGINE_ID
    )

    const val DEFAULT_MIN_WF_TRADES = 10
    const val DEFAULT_MIN_LIVE_DECISIVE = 10
    const val MAX_DRAWDOWN_R = 8.0
    const val MIN_PROFIT_FACTOR = 1.05
    const val LCB_OUTRANK_MARGIN_R = 0.15

    fun metaFor(id: String): Pair<String, String> = when (id) {
        BocpdHawkesEngine.ENGINE_ID -> BocpdHawkesEngine.ENGINE_NAME to "Change-Point · Hawkes"
        DfaOuEngine.ENGINE_ID -> DfaOuEngine.ENGINE_NAME to DfaOuEngine.FAMILY_TAG
        EvtGpdEngine.ENGINE_ID -> EvtGpdEngine.ENGINE_NAME to EvtGpdEngine.FAMILY_TAG
        VarianceRatioEngine.ENGINE_ID -> VarianceRatioEngine.ENGINE_NAME to VarianceRatioEngine.FAMILY_TAG
        HmmFilterEngine.ENGINE_ID -> HmmFilterEngine.ENGINE_NAME to HmmFilterEngine.FAMILY_TAG
        GoertzelCycleEngine.ENGINE_ID -> GoertzelCycleEngine.ENGINE_NAME to GoertzelCycleEngine.FAMILY_TAG
        VpinKyleEngine.ENGINE_ID -> VpinKyleEngine.ENGINE_NAME to VpinKyleEngine.FAMILY_TAG
        MarkovChainEngine.ENGINE_ID -> MarkovChainEngine.ENGINE_NAME to MarkovChainEngine.FAMILY_TAG
        TheilSenEngine.ENGINE_ID -> TheilSenEngine.ENGINE_NAME to TheilSenEngine.FAMILY_TAG
        PermEntropyEngine.ENGINE_ID -> PermEntropyEngine.ENGINE_NAME to PermEntropyEngine.FAMILY_TAG
        CusumSprtEngine.ENGINE_ID -> CusumSprtEngine.ENGINE_NAME to CusumSprtEngine.FAMILY_TAG
        else -> id to "Kustom"
    }

    private const val CIRCUIT_FAIL_THRESHOLD = 3
    private const val CIRCUIT_COOLDOWN_MS = 5L * 60_000L

    private data class CircuitState(val consecutiveFailures: Int = 0, val openUntilMs: Long = 0L)
    private val circuitStates = java.util.concurrent.ConcurrentHashMap<String, CircuitState>()

    fun resetCircuitBreakers() {
        circuitStates.clear()
    }

    private fun validateOrNeutralize(sig: ChallengerSignal, timestampFallbackMs: Long): ChallengerSignal {
        if (!sig.isActionable) {
            return if (!sig.netRr.isFinite()) sig.copy(netRr = 0.0) else sig
        }
        val dir = when (sig.direction) {
            ApexDirection.BUY -> SignalDirection.BUY
            ApexDirection.SELL -> SignalDirection.SELL
            ApexDirection.NEUTRAL -> null
        }
        val valid = dir != null &&
            sig.riskUsd.isFinite() && sig.riskUsd > 0.0 &&
            sig.netRr.isFinite() && sig.netRr > 0.0 &&
            LiveEngineRecapCalculator.isValidBracket(dir, sig.entryPrice, sig.stopLoss, sig.tp1Price)
        return if (valid) {
            sig
        } else {
            ChallengerSignal(
                engineId = sig.engineId,
                engineName = sig.engineName,
                familyTag = sig.familyTag,
                timestampMs = if (sig.timestampMs > 0L) sig.timestampMs else timestampFallbackMs,
                direction = ApexDirection.NEUTRAL,
                convictionPct = 0,
                isActionable = false,
                gateReason = "INVALID_BRACKET",
                rationale = "Sinyal ditahan: level SL/TP/Entry tidak valid (guard finite)."
            )
        }
    }

    private inline fun safeEvaluateEngine(
        engineId: String,
        timestampFallbackMs: Long,
        nowMs: Long,
        block: () -> ChallengerSignal
    ): ChallengerSignal {
        val (name, fam) = metaFor(engineId)
        val cur = circuitStates[engineId]
        if (cur != null && nowMs < cur.openUntilMs) {
            val remainSec = ((cur.openUntilMs - nowMs) / 1000L).coerceAtLeast(1L)
            return ChallengerSignal(
                engineId = engineId,
                engineName = name,
                familyTag = fam,
                timestampMs = timestampFallbackMs,
                direction = ApexDirection.NEUTRAL,
                convictionPct = 0,
                isActionable = false,
                gateReason = "CIRCUIT_OPEN",
                rationale = "Mesin diisolasi sementara (${remainSec}d tersisa) pasca error berulang."
            )
        }
        return try {
            val out = validateOrNeutralize(block(), timestampFallbackMs)
            circuitStates.remove(engineId)
            out
        } catch (t: Throwable) {
            val fails = (cur?.consecutiveFailures ?: 0) + 1
            val openUntil = if (fails >= CIRCUIT_FAIL_THRESHOLD) nowMs + CIRCUIT_COOLDOWN_MS else 0L
            circuitStates[engineId] = CircuitState(fails, openUntil)
            ChallengerSignal(
                engineId = engineId,
                engineName = name,
                familyTag = fam,
                timestampMs = timestampFallbackMs,
                direction = ApexDirection.NEUTRAL,
                convictionPct = 0,
                isActionable = false,
                gateReason = if (openUntil > 0L) "CIRCUIT_OPEN" else "ERROR",
                rationale = "Error terisolasi (${t.javaClass.simpleName}): mesin lain tetap berjalan normal."
            )
        }
    }

    fun evaluateAllLatest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        precomputedBocpd: BocpdHawkesSignal? = null,
        nowMs: Long = System.currentTimeMillis()
    ): List<ChallengerSignal> {
        val valid = sanitizeChallengerCandles(candles)
        if (valid.isEmpty()) {
            return ALL_IDS.map { id ->
                val (name, fam) = metaFor(id)
                emptyChallenger(id, name, fam, "INVALID_DATA", "Data candle tidak valid.")
            }
        }
        val lastIdx = valid.lastIndex
        val lastTs = valid[lastIdx].timestampMs
        return listOf(
            safeEvaluateEngine(BocpdHawkesEngine.ENGINE_ID, lastTs, nowMs) {
                toChallengerSignal(precomputedBocpd ?: BocpdHawkesEngine.evaluateLatest(valid, spreadUsd, slippageUsd, commissionPerOzUsd))
            },
            safeEvaluateEngine(DfaOuEngine.ENGINE_ID, lastTs, nowMs) {
                DfaOuEngine.evaluateAtValid(valid, lastIdx, spreadUsd, slippageUsd, commissionPerOzUsd)
            },
            safeEvaluateEngine(EvtGpdEngine.ENGINE_ID, lastTs, nowMs) {
                EvtGpdEngine.evaluateAtValid(valid, lastIdx, spreadUsd, slippageUsd, commissionPerOzUsd)
            },
            safeEvaluateEngine(VarianceRatioEngine.ENGINE_ID, lastTs, nowMs) {
                VarianceRatioEngine.evaluateAtValid(valid, lastIdx, spreadUsd, slippageUsd, commissionPerOzUsd)
            },
            safeEvaluateEngine(HmmFilterEngine.ENGINE_ID, lastTs, nowMs) {
                HmmFilterEngine.evaluateAtValid(valid, lastIdx, spreadUsd, slippageUsd, commissionPerOzUsd)
            },
            safeEvaluateEngine(GoertzelCycleEngine.ENGINE_ID, lastTs, nowMs) {
                GoertzelCycleEngine.evaluateAtValid(valid, lastIdx, spreadUsd, slippageUsd, commissionPerOzUsd)
            },
            safeEvaluateEngine(VpinKyleEngine.ENGINE_ID, lastTs, nowMs) {
                VpinKyleEngine.evaluateAtValid(valid, lastIdx, spreadUsd, slippageUsd, commissionPerOzUsd)
            },
            safeEvaluateEngine(MarkovChainEngine.ENGINE_ID, lastTs, nowMs) {
                MarkovChainEngine.evaluateAtValid(valid, lastIdx, spreadUsd, slippageUsd, commissionPerOzUsd)
            },
            safeEvaluateEngine(TheilSenEngine.ENGINE_ID, lastTs, nowMs) {
                TheilSenEngine.evaluateAtValid(valid, lastIdx, spreadUsd, slippageUsd, commissionPerOzUsd)
            },
            safeEvaluateEngine(PermEntropyEngine.ENGINE_ID, lastTs, nowMs) {
                PermEntropyEngine.evaluateAtValid(valid, lastIdx, spreadUsd, slippageUsd, commissionPerOzUsd)
            },
            safeEvaluateEngine(CusumSprtEngine.ENGINE_ID, lastTs, nowMs) {
                CusumSprtEngine.evaluateAtValid(valid, lastIdx, spreadUsd, slippageUsd, commissionPerOzUsd)
            }
        )
    }

    fun toChallengerSignal(s: BocpdHawkesSignal): ChallengerSignal = ChallengerSignal(
        engineId = BocpdHawkesEngine.ENGINE_ID,
        engineName = BocpdHawkesEngine.ENGINE_NAME,
        familyTag = "Change-Point · Hawkes",
        timestampMs = s.timestampMs,
        direction = s.direction,
        convictionPct = s.convictionPct,
        entryPrice = s.entryPrice,
        stopLoss = s.stopLoss,
        tp1Price = s.tp1Price,
        tp2Price = s.tp2Price,
        riskUsd = s.riskUsd,
        netRr = s.netRr,
        primaryMetricLabel = "P(CP) / λ",
        primaryMetricValue = String.format(Locale.US, "%.0f%% · %.2f", s.changePointProb * 100.0, s.hawkesLambda),
        secondaryMetricLabel = "RS± SKEW",
        secondaryMetricValue = String.format(Locale.US, "%+.2f", s.semivarianceSkew),
        isActionable = s.isActionable,
        gateReason = s.gateReason,
        rationale = s.rationale
    )

    private fun bocpdToChallengerStats(b: BocpdHawkesBacktestStats): ChallengerBacktestStats {
        val approxSe = if (b.trades >= 2) {
            val wr = (b.winRatePct / 100.0).coerceIn(0.0, 1.0)
            val variance = (wr * (1.0 - wr) * 9.0).coerceAtLeast(0.25)
            sqrt(variance / b.trades.toDouble())
        } else 99.0
        val lcb = if (b.trades >= 2) b.expectancyR - 0.75 * approxSe else Double.NEGATIVE_INFINITY
        return ChallengerBacktestStats(
            engineId = BocpdHawkesEngine.ENGINE_ID,
            engineName = BocpdHawkesEngine.ENGINE_NAME,
            familyTag = "Change-Point · Hawkes",
            costMultiplier = b.costMultiplier,
            barsEvaluated = b.barsEvaluated,
            trades = b.trades,
            wins = b.wins,
            losses = b.losses,
            timeStops = b.timeStops,
            winRatePct = b.winRatePct,
            netR = b.netR,
            profitFactor = b.profitFactor,
            maxDrawdownR = b.maxDrawdownR,
            expectancyR = b.expectancyR,
            lowerConfBoundR = lcb
        )
    }

    fun runWalkForwardTournament(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        minTradesRequired: Int = DEFAULT_MIN_WF_TRADES,
        timeframe: TournamentTimeframe = TournamentTimeframe.H1,
        datasetLabel: String = "${timeframe.label} ${candles.size} bar",
        nowMs: Long = System.currentTimeMillis(),
        checkActive: () -> Unit = {}
    ): TournamentReport {
        val valid = sanitizeChallengerCandles(candles)
        val specs: List<Pair<String, () -> Pair<ChallengerBacktestStats, ChallengerBacktestStats>>> = listOf(
            BocpdHawkesEngine.ENGINE_ID to {
                bocpdToChallengerStats(BocpdHawkesEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0, timeframe.label)) to
                    bocpdToChallengerStats(BocpdHawkesEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0, timeframe.label))
            },
            DfaOuEngine.ENGINE_ID to {
                DfaOuEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0) to
                    DfaOuEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0)
            },
            EvtGpdEngine.ENGINE_ID to {
                EvtGpdEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0) to
                    EvtGpdEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0)
            },
            VarianceRatioEngine.ENGINE_ID to {
                VarianceRatioEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0) to
                    VarianceRatioEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0)
            },
            HmmFilterEngine.ENGINE_ID to {
                HmmFilterEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0) to
                    HmmFilterEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0)
            },
            GoertzelCycleEngine.ENGINE_ID to {
                GoertzelCycleEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0) to
                    GoertzelCycleEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0)
            },
            VpinKyleEngine.ENGINE_ID to {
                VpinKyleEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0) to
                    VpinKyleEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0)
            },
            MarkovChainEngine.ENGINE_ID to {
                MarkovChainEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0) to
                    MarkovChainEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0)
            },
            TheilSenEngine.ENGINE_ID to {
                TheilSenEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0) to
                    TheilSenEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0)
            },
            PermEntropyEngine.ENGINE_ID to {
                PermEntropyEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0) to
                    PermEntropyEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0)
            },
            CusumSprtEngine.ENGINE_ID to {
                CusumSprtEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 1.0) to
                    CusumSprtEngine.runBacktest(valid, spreadUsd, slippageUsd, commissionPerOzUsd, 2.0)
            }
        )
        val pairs = specs.map { (id, runner) ->
            checkActive()
            try {
                runner()
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                val (name, fam) = metaFor(id)
                ChallengerBacktestStats(id, name, fam, 1.0, valid.size) to
                    ChallengerBacktestStats(id, name, fam, 2.0, valid.size)
            }
        }
        return adjudicateWalkForward(
            pairs = pairs,
            minTradesRequired = minTradesRequired,
            timeframe = timeframe,
            datasetLabel = datasetLabel,
            nowMs = nowMs
        )
    }

    fun adjudicateWalkForward(
        pairs: List<Pair<ChallengerBacktestStats, ChallengerBacktestStats>>,
        minTradesRequired: Int = DEFAULT_MIN_WF_TRADES,
        timeframe: TournamentTimeframe = TournamentTimeframe.H1,
        datasetLabel: String = "-",
        nowMs: Long = System.currentTimeMillis()
    ): TournamentReport {
        val prelim = pairs.map { (s1, s2) ->
            // Strictly independent self-qualification: never influenced by unrelated engines
            val reason = evaluateSelfFailureReason(
                trades = s1.trades,
                netR1x = s1.netR,
                netR2x = s2.netR,
                pf1x = s1.profitFactor,
                maxDdR = s1.maxDrawdownR,
                minTradesRequired = minTradesRequired
            )
            val status = when {
                s1.trades < minTradesRequired -> TournamentStatus.WARMUP
                reason != null -> TournamentStatus.ELIMINATED
                else -> TournamentStatus.SURVIVOR
            }
            TournamentArenaRow(
                rank = 0,
                engineId = s1.engineId,
                engineName = s1.engineName,
                familyTag = s1.familyTag,
                status = status,
                eliminationReason = reason,
                stats1x = s1,
                stats2x = s2
            )
        }

        val leaderId = prelim
            .filter { it.status == TournamentStatus.SURVIVOR }
            .sortedWith(
                compareByDescending<TournamentArenaRow> { it.stats2x.netR }
                    .thenByDescending { it.stats1x.profitFactor }
                    .thenBy { it.stats1x.maxDrawdownR }
            )
            .firstOrNull()?.engineId

        val updated = prelim.map { row ->
            if (row.engineId == leaderId) row.copy(status = TournamentStatus.CHAMPION) else row
        }

        val finalSorted = updated.sortedWith(
            compareBy<TournamentArenaRow> {
                when (it.status) {
                    TournamentStatus.CHAMPION -> 0
                    TournamentStatus.SURVIVOR -> 1
                    TournamentStatus.WARMUP -> 2
                    TournamentStatus.ELIMINATED -> 3
                }
            }
                .thenByDescending { if (it.stats1x.trades > 0) it.stats2x.netR else Double.NEGATIVE_INFINITY }
                .thenByDescending { it.stats1x.netR }
                .thenByDescending { it.stats1x.trades }
        ).mapIndexed { index, r -> r.copy(rank = index + 1) }

        val champ = finalSorted.firstOrNull { it.status == TournamentStatus.CHAMPION }
        val elimCount = finalSorted.count { it.status == TournamentStatus.ELIMINATED }
        val survCount = finalSorted.count { it.status == TournamentStatus.CHAMPION || it.status == TournamentStatus.SURVIVOR }
        val note = when {
            champ != null -> "TF ${timeframe.label} · Juara Arena 11 Ortogonal: ${champ.engineName} (2× ${formatR(champ.stats2x.netR)}, PF ${String.format(Locale.US, "%.2f", champ.stats1x.profitFactor)}). $survCount lolos, $elimCount gugur."
            elimCount > 0 -> "TF ${timeframe.label} · Belum ada mesin lolos semua gerbang (2× ≥ 0 & ≥$minTradesRequired trade). $elimCount gugur."
            else -> "TF ${timeframe.label} · Belum cukup trade (butuh ≥$minTradesRequired trade/mesin)."
        }

        return TournamentReport(
            computedAtMs = nowMs,
            timeframe = timeframe,
            datasetLabel = datasetLabel,
            minTradesRequired = minTradesRequired,
            rows = finalSorted,
            championName = champ?.engineName,
            eliminatedCount = elimCount,
            survivorCount = survCount,
            summaryNote = note
        )
    }

    private fun evaluateSelfFailureReason(
        trades: Int,
        netR1x: Double,
        netR2x: Double,
        pf1x: Double,
        maxDdR: Double,
        minTradesRequired: Int
    ): String? {
        if (trades < minTradesRequired) return null
        val exp1x = netR1x / trades.toDouble()
        return when {
            !netR2x.isFinite() || netR2x < 0.0 -> "Gagal biaya 2× (${formatR(netR2x)})"
            !exp1x.isFinite() || exp1x < 0.0 || !pf1x.isFinite() || pf1x < MIN_PROFIT_FACTOR ->
                "Expectancy/PF lemah (PF ${String.format(Locale.US, "%.2f", pf1x)})"
            !maxDdR.isFinite() || maxDdR > MAX_DRAWDOWN_R ->
                "Drawdown berlebih (${String.format(Locale.US, "%.1fR", maxDdR)})"
            else -> null
        }
    }

    fun applyLiveElimination(
        records: Map<String, TournamentEngineRecord>,
        autoElimEnabled: Boolean,
        minDecisive: Int = DEFAULT_MIN_LIVE_DECISIVE
    ): Pair<Map<String, TournamentEngineRecord>, Boolean> {
        if (!autoElimEnabled) return records to false
        var changed = false
        val next = LinkedHashMap<String, TournamentEngineRecord>(ALL_IDS.size)
        for (id in ALL_IDS) {
            val rec = records[id] ?: TournamentEngineRecord()
            if (!rec.eliminated && rec.stat.totalDecisive >= minDecisive && rec.stat.netR < 0.0) {
                next[id] = rec.copy(
                    eliminated = true,
                    eliminationReason = "Shadow kalah (${formatR(rec.stat.netR)} / ${rec.stat.totalDecisive}t)",
                    openShadow = null
                )
                changed = true
            } else {
                next[id] = rec
            }
        }
        return next to changed
    }

    fun buildLiveRows(
        state: TournamentLiveState,
        signals: List<ChallengerSignal>,
        minDecisive: Int = DEFAULT_MIN_LIVE_DECISIVE
    ): List<TournamentLiveRow> {
        val sigMap = signals.associateBy { it.engineId }
        val qualifiedIds = ALL_IDS.filter { id ->
            val rec = state.records[id] ?: TournamentEngineRecord()
            !rec.eliminated && rec.stat.totalDecisive >= minDecisive && rec.stat.netR > 0.0
        }
        val champId = qualifiedIds.maxByOrNull { id ->
            val s = state.records[id]?.stat ?: EnginePerfStat()
            s.netR / (s.totalAll.toDouble() + 8.0)
        }

        return ALL_IDS.map { id ->
            val (name, fam) = metaFor(id)
            val rec = state.records[id] ?: TournamentEngineRecord()
            val status = when {
                rec.eliminated -> TournamentStatus.ELIMINATED
                id == champId -> TournamentStatus.CHAMPION
                rec.stat.totalDecisive >= minDecisive -> TournamentStatus.SURVIVOR
                else -> TournamentStatus.WARMUP
            }
            TournamentLiveRow(
                rank = 0,
                engineId = id,
                engineName = name,
                familyTag = fam,
                status = status,
                eliminationReason = rec.eliminationReason,
                stat = rec.stat,
                openDirLabel = rec.openShadow?.dir?.label,
                openMovedToBe = rec.openShadow?.movedToBe == true,
                signal = sigMap[id]
            )
        }.sortedWith(
            compareBy<TournamentLiveRow> {
                when (it.status) {
                    TournamentStatus.CHAMPION -> 0
                    TournamentStatus.SURVIVOR -> 1
                    TournamentStatus.WARMUP -> 2
                    TournamentStatus.ELIMINATED -> 3
                }
            }
                .thenByDescending { if (it.stat.totalAll > 0) it.stat.netR else Double.NEGATIVE_INFINITY }
                .thenByDescending { it.openDirLabel != null }
                .thenBy { ALL_IDS.indexOf(it.engineId) }
        ).mapIndexed { idx, row -> row.copy(rank = idx + 1) }
    }

    fun encodeLiveState(state: TournamentLiveState): String {
        val root = JSONObject()
        root.put("auto", state.autoElimEnabled)
        val recs = JSONObject()
        for (id in ALL_IDS) {
            val r = state.records[id] ?: TournamentEngineRecord()
            val obj = JSONObject()
                .put("w", r.stat.wins)
                .put("l", r.stat.losses)
                .put("b", r.stat.breakevens)
                .put("r", if (r.stat.netR.isFinite()) r.stat.netR else 0.0)
                .put("el", r.eliminated)
            if (!r.eliminationReason.isNullOrBlank()) {
                obj.put("er", r.eliminationReason)
            }
            val open = r.openShadow
            if (open != null) {
                obj.put(
                    "open",
                    JSONObject()
                        .put("k", open.key)
                        .put("d", open.dir.name)
                        .put("e", open.entry)
                        .put("s", open.sl)
                        .put("t", open.tp1)
                        .put("m", open.movedToBe)
                        .put("ts", open.openedAtMs)
                )
            }
            recs.put(id, obj)
        }
        root.put("recs", recs)
        return root.toString()
    }

    fun decodeLiveState(raw: String?): TournamentLiveState {
        if (raw.isNullOrBlank()) return TournamentLiveState()
        return runCatching {
            val root = JSONObject(raw)
            val autoElim = root.optBoolean("auto", true)
            val recsObj = root.optJSONObject("recs")
            val map = LinkedHashMap<String, TournamentEngineRecord>(ALL_IDS.size)
            for (id in ALL_IDS) {
                val obj = recsObj?.optJSONObject(id)
                if (obj == null) {
                    map[id] = TournamentEngineRecord()
                    continue
                }
                val stat = EnginePerfStat(
                    wins = obj.optInt("w", 0).coerceAtLeast(0),
                    losses = obj.optInt("l", 0).coerceAtLeast(0),
                    breakevens = obj.optInt("b", 0).coerceAtLeast(0),
                    netR = obj.optDouble("r", 0.0).let { if (it.isFinite()) it else 0.0 }
                )
                val openObj = obj.optJSONObject("open")
                val open = if (openObj != null) {
                    val dir = runCatching { SignalDirection.valueOf(openObj.optString("d", "BUY")) }.getOrDefault(SignalDirection.BUY)
                    val entry = openObj.optDouble("e", 0.0)
                    val sl = openObj.optDouble("s", 0.0)
                    val tp1 = openObj.optDouble("t", 0.0)
                    if (LiveEngineRecapCalculator.isValidBracket(dir, entry, sl, tp1)) {
                        ShadowPositionRecord(
                            key = openObj.optString("k", id),
                            dir = dir,
                            entry = entry,
                            sl = sl,
                            tp1 = tp1,
                            engines = setOf(id),
                            movedToBe = openObj.optBoolean("m", false),
                            openedAtMs = openObj.optLong("ts", 0L).coerceAtLeast(0L)
                        )
                    } else null
                } else null
                val eliminated = obj.optBoolean("el", false)
                val reason = obj.optString("er", "").takeIf { it.isNotBlank() }
                map[id] = TournamentEngineRecord(
                    stat = stat,
                    openShadow = if (eliminated) null else open,
                    eliminated = eliminated,
                    eliminationReason = reason
                )
            }
            TournamentLiveState(autoElimEnabled = autoElim, records = map)
        }.getOrDefault(TournamentLiveState())
    }

    fun applyWalkForwardElimination(
        current: TournamentLiveState,
        report: TournamentReport
    ): TournamentLiveState {
        if (!current.autoElimEnabled) return current
        val next = LinkedHashMap<String, TournamentEngineRecord>(ALL_IDS.size)
        val byId = report.rows.associateBy { it.engineId }
        for (id in ALL_IDS) {
            val old = current.records[id] ?: TournamentEngineRecord()
            val row = byId[id]
            next[id] = when (row?.status) {
                TournamentStatus.ELIMINATED -> old.copy(
                    eliminated = true,
                    eliminationReason = row.eliminationReason ?: "Eliminasi walk-forward",
                    openShadow = null
                )
                TournamentStatus.CHAMPION, TournamentStatus.SURVIVOR -> old.copy(
                    eliminated = false,
                    eliminationReason = null
                )
                else -> old
            }
        }
        return current.copy(records = next)
    }

    private fun formatR(value: Double): String =
        if (value.isFinite()) String.format(Locale.US, "%+.2fR", value) else "—"
}
