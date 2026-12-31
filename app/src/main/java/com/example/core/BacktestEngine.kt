package com.example.core

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Immutable
data class BacktestRow(
    val engineName: String,
    val totalTrades: Int,
    val wins: Int,
    val losses: Int,
    val winRatePct: Double,
    val profitFactor: Double,
    val totalNetR: Double,
    val maxDrawdownR: Double,
    val beProtectedNetR: Double = totalNetR,
    val breakevens: Int = 0,
    val timeStops: Int = 0,
    val beMaxDrawdownR: Double = maxDrawdownR,
    val maxLossStreak: Int = 0,
    val top3WinSharePct: Double = 0.0,
    val highCostTrades: Int = 0,
    val expectancyR: Double = if (totalTrades > 0) totalNetR / totalTrades else 0.0,
    val worstTradeR: Double = 0.0,
    val p5R: Double = 0.0,
    val p1R: Double = 0.0,
    val cvar5R: Double = 0.0,
    val tp1Wins: Int = 0,
    val beWinRatePct: Double = winRatePct,
    val beProfitFactor: Double = profitFactor,
    val beExpectancyR: Double = if (totalTrades > 0) beProtectedNetR / totalTrades else 0.0,
    val beWorstTradeR: Double = worstTradeR
) {
    val isHealthy: Boolean
        get() = totalTrades >= 5 && profitFactor >= 1.15 && winRatePct >= 40.0
}

@Immutable
data class WalkForwardFoldResult(
    val foldIndex: Int,
    val trainStartBar: Int,
    val trainEndBar: Int,
    val purgeEndBar: Int,
    val testStartBar: Int,
    val testEndBar: Int,
    val trainRow: BacktestRow,
    val testRow: BacktestRow
)

@Immutable
data class RollingWalkForwardReport(
    val folds: List<WalkForwardFoldResult>,
    val totalOosTrades: Int,
    val oosNetR: Double,
    val oosExpectancyR: Double,
    val oosWinRatePct: Double,
    val oosProfitFactor: Double,
    val oosMaxDrawdownR: Double,
    val oosWorstTradeR: Double,
    val oosP5R: Double,
    val oosP1R: Double,
    val oosCvar5R: Double,
    val oosBeNetR: Double,
    val oosBeProfitFactor: Double,
    val summary: String
)

@Immutable
data class BacktestTradeRecord(
    val engineName: String,
    val segment: String,
    val openTsMs: Long,
    val closeTsMs: Long,
    val direction: String,
    val entryPrice: Double,
    val stopLoss: Double,
    val tp1Price: Double,
    val spreadUsd: Double,
    val slippageUsd: Double,
    val commissionPerOzUsd: Double,
    val costR: Double,
    val exitReason: String,
    val rawNetR: Double,
    val beProtectedNetR: Double,
    val barsHeld: Int
)

@Immutable
data class BacktestReport(
    val barsTested: Int,
    val costDragPerTradeR: Double,
    val rows: List<BacktestRow>,
    val note: String,
    val walkForwardSummary: String = "",
    val bestHoursWib: String = "—",
    val worstHoursWib: String = "—",
    val spectraSummary: String = "",
    val inSampleRow: BacktestRow? = null,
    val outOfSampleRow: BacktestRow? = null,
    val trades: List<BacktestTradeRecord> = emptyList(),
    val rolloverSkippedBars: Int = 0,
    val highCostTrades: Int = 0,
    val costStressSummary: String = "",
    val basisOffsetUsd: Double = 0.0,
    val profileLabel: String = "Standar",
    val minSlPct: Double = 0.0,
    val minConsensusEngines: Int = 2,
    val includePulseV: Boolean = true,
    val onlyPrimeSessions: Boolean = false,
    val disableBeEngines: Set<String> = emptySet(),
    val oosGatePassed: Boolean = false,
    val consensusRowName: String = "Konsensus ≥2/8",
    val blockNyOpenWhipsaw: Boolean = false,
    val nyOpenSkippedBars: Int = 0,
    val closeBeforeGap: Boolean = true,
    val gapClosedCount: Int = 0,
    val skipHighVoteExhaustion: Boolean = false,
    val exhaustionSkippedBars: Int = 0,
    val medianConsensusGeometry: Boolean = true,
    val corePairRow: BacktestRow? = null,
    val corePairSummary: String = "",
    val leaderboardEntries: List<EngineLeaderboardEntry> = emptyList(),
    val exitModeLabel: String = "Fixed TP1",
    val dailySwapUsdPerOz: Double = 0.0,
    val costMultiplier: Double = 1.0,
    val fullHistoryMode: Boolean = false,
    val walkForwardQuartile: WalkForwardQuartileSummary? = null
)

enum class BacktestPreset(
    val shortLabel: String,
    val minSlPct: Double,
    val minConsensusEngines: Int,
    val includePulseV: Boolean,
    val onlyPrimeSessions: Boolean,
    val blockNyOpenWhipsaw: Boolean,
    val skipHighVoteExhaustion: Boolean,
    val disableBeEngines: Set<String>
) {
    ORTHOGONAL_V2("V2 Ortogonal", 0.0, 2, true, false, false, false, emptySet()),
    ACADEMIC_V3("Riset V3", 0.0, 2, true, false, false, false, emptySet()),
    ALL_ENGINES_RECAP("Rekap Semua (21)", 0.0, 2, true, false, false, false, emptySet()),
    TOP5_PROVEN("Fokus Top-5", 0.0, 2, true, false, false, false, emptySet())
}

/**
 * Free, zero-API-key, conservative on-device walk-forward historical backtester.
 * - Supports up to 1,400 real M15 bars (from cached 60-day Yahoo GC=F warmup vault)
 * - Zero lookahead on BOTH M15 and H1 (H1 bars included only after full H1 close; evaluated at m15CloseMs)
 * - Conservative same-bar tie-breaker (SL hit first when both SL & TP touch same bar)
 * - Bid/Ask exit symmetry (SELL exits shifted by spread) and uncapped truthful costR accounting
 * - Optional NY rollover veto parity with live MarketGuards.evaluateGlobalAlertSafety
 * - Exports deterministic trades.csv and metrics.json for offline/CI auditing
 */
object BacktestEngine {

    private const val M5_MS = 5L * 60_000L
    private const val M15_MS = 15L * 60_000L
    private const val H1_MS = 60L * 60_000L
    private const val HIGH_COST_WARN_R = 0.50
    private const val GAP_EXIT_THRESHOLD_MS = 2L * 60L * 60L * 1000L
    private const val M5_WINDOW_BARS = 48
    private const val M15_WINDOW_BARS = 160
    private const val H1_WINDOW_BARS = 120
    const val MAX_TRADE_LOG = 2_500

    /**
     * Engines simulated directly in walk-forward backtests (V2 Orthogonal, V3 Academic, and 11 New Orthogonal Engines).
     */
    val BACKTEST_VERIFIED_ENGINES: Set<String> = setOf(
        "EWMAC-C V1", "VOLTGT-T V1", "SESSDRIFT-L V1",
        "APEX-Q V2", "STRAT-X V2", "PULSE-V V2", "SPECTRA-Z V2",
        "VORTEX-M V2", "CHRONO-F V2", "ENTROPY-K V2",
        "BOCPD-H", "DFA-OU", "EVT-GPD", "VAR-VR", "HMM-3",
        "GOERTZEL-P", "VPIN-K", "MARKOV-T", "THEIL-S", "PERM-E", "CUSUM-SPRT"
    )
    val UNBACKTESTED_ENGINES: Set<String> = emptySet()

    fun isEngineBacktestVerified(engineName: String): Boolean = engineName in BACKTEST_VERIFIED_ENGINES

    fun hasVerifiedEntryEngine(engineNames: Collection<String>): Boolean =
        engineNames.any { isEngineBacktestVerified(it) }

    internal data class SimOutcome(
        val netR: Double,
        val barsHeld: Int,
        val costR: Double,
        val exitReason: String
    )

    fun run(
        candlesM15: List<Candle>,
        candlesH1: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        maxBarsToHold: Int = 24,
        enforceRolloverVeto: Boolean = true,
        basisOffsetUsd: Double = 0.0,
        minSlPct: Double = 0.0,
        minConsensusEngines: Int = 2,
        includePulseV: Boolean = true,
        onlyPrimeSessions: Boolean = false,
        disableBeEngines: Set<String> = emptySet(),
        profileLabel: String = "Standar",
        blockNyOpenWhipsaw: Boolean = false,
        closeBeforeGap: Boolean = true,
        skipHighVoteExhaustion: Boolean = false,
        useOrthogonalV2: Boolean = false,
        useAcademicV3: Boolean = false,
        useAllEnginesRecap: Boolean = false,
        useTop5Proven: Boolean = false,
        useAtrTrailingStop: Boolean = true,
        dailySwapUsdPerOz: Double = 0.08,
        candlesM5: List<Candle> = emptyList(),
        fullHistory: Boolean = false,
        costMultiplier: Double = 1.0
    ): BacktestReport {
        val safeCostMult = if (costMultiplier.isFinite()) costMultiplier.coerceIn(1.0, 5.0) else 1.0
        val effSpread = spreadUsd * safeCostMult
        val effSlip = slippageUsd * safeCostMult
        val effComm = commissionPerOzUsd * safeCostMult
        val effSwap = dailySwapUsdPerOz * safeCostMult

        fun attachQuartile(report: BacktestReport): BacktestReport {
            val coreTrades = report.trades.filter { it.engineName in H1CoreEngine.CORE_QUAD_NAMES }
            val consTrades = report.trades.filter { it.engineName == report.consensusRowName }
            val (scopeTrades, scopeLabel) = when {
                coreTrades.isNotEmpty() -> coreTrades to "Core-4 H1"
                consTrades.isNotEmpty() -> consTrades to report.consensusRowName
                report.trades.isNotEmpty() -> report.trades to "Semua Trade"
                else -> emptyList<BacktestTradeRecord>() to "—"
            }
            val quartile = if (scopeTrades.isNotEmpty()) {
                WalkForwardQuartileCalculator.compute(
                    trades = scopeTrades,
                    engineScopeLabel = scopeLabel,
                    costMultiplier = 1.0
                ).copy(costMultiplier = safeCostMult)
            } else null
            return report.copy(
                costMultiplier = safeCostMult,
                fullHistoryMode = fullHistory,
                walkForwardQuartile = quartile
            )
        }

        if (useAllEnginesRecap || useTop5Proven) {
            val recap = AllEnginesRecap.buildAllEnginesRecap(
                candlesM15 = candlesM15,
                candlesH1 = candlesH1,
                spreadUsd = effSpread,
                slippageUsd = effSlip,
                commissionPerOzUsd = effComm,
                basisOffsetUsd = basisOffsetUsd,
                useAtrTrailForAll = useAtrTrailingStop,
                dailySwapUsdPerOz = effSwap,
                equalUnitRiskForVolTgt = true,
                closeBeforeGap = closeBeforeGap,
                fullHistory = fullHistory
            )
            val fullReport = attachQuartile(
                AllEnginesRecap.toBacktestReport(recap, max(0.10, effSpread + effSlip + effComm))
            )
            if (!useTop5Proven) return fullReport
            val filteredEntries = fullReport.leaderboardEntries.filter { it.engineName in AcademicQuantEngines.TOP5_PROVEN_NAMES }
            val filteredRows = fullReport.rows.filter { row ->
                AcademicQuantEngines.TOP5_PROVEN_NAMES.any { row.engineName.startsWith(it) }
            }
            val top5Summary = if (filteredEntries.isNotEmpty()) {
                val sumR = filteredEntries.sumOf { it.totalNetR }
                val avgPf = filteredEntries.map { it.profitFactor }.average()
                String.format(
                    Locale.US,
                    "Fokus Top-5 TERBUKTI (%s · %.0f× biaya · swap $%.2f/hr): %d mesin · Total %+.1fR · Avg PF %.2f",
                    recap.exitModeLabel, safeCostMult, recap.dailySwapUsdPerOz, filteredEntries.size, sumR, avgPf
                )
            } else fullReport.walkForwardSummary
            return fullReport.copy(
                rows = filteredRows,
                leaderboardEntries = filteredEntries,
                profileLabel = "Fokus Top-5 TERBUKTI",
                walkForwardSummary = top5Summary
            )
        }
        if (useAcademicV3) {
            val preferred = if (candlesH1.size > AcademicQuantEngines.MIN_WARMUP_BARS + 20) candlesH1 else candlesM15
            val gapMs = if (preferred === candlesH1) 6L * H1_MS else 3L * H1_MS
            return attachQuartile(
                AllEnginesRecap.runAcademic(
                    candles = preferred,
                    spreadUsd = effSpread,
                    slippageUsd = effSlip,
                    commissionPerOzUsd = effComm,
                    maxBarsToHold = 120,
                    gapThresholdMs = gapMs,
                    useAtrTrail = useAtrTrailingStop,
                    basisOffsetUsd = basisOffsetUsd,
                    profileLabel = profileLabel,
                    dailySwapUsdPerOz = effSwap,
                    equalUnitRisk = false,
                    closeBeforeGap = closeBeforeGap
                )
            )
        }
        if (useOrthogonalV2) {
            val preferred = if (candlesH1.size > OrthogonalQuantEngines.MIN_WARMUP_BARS + 20) candlesH1 else candlesM15
            val gapMs = if (preferred === candlesH1) 6L * H1_MS else 3L * H1_MS
            val maxHold = 120
            return attachQuartile(
                OrthogonalQuantBacktest.run(
                    candles = preferred,
                    spreadUsd = effSpread,
                    slippageUsd = effSlip,
                    commissionPerOzUsd = effComm,
                    maxBarsToHold = maxHold,
                    gapThresholdMs = gapMs,
                    useAtrTrailingStop = useAtrTrailingStop,
                    minConsensusEngines = minConsensusEngines,
                    basisOffsetUsd = basisOffsetUsd,
                    profileLabel = profileLabel,
                    dailySwapUsdPerOz = effSwap,
                    closeBeforeGap = closeBeforeGap
                )
            )
        }
        val fallbackCandles = if (candlesH1.size > OrthogonalQuantEngines.MIN_WARMUP_BARS + 20) candlesH1 else candlesM15
        val fallbackGapMs = if (fallbackCandles === candlesH1) 6L * H1_MS else 3L * H1_MS
        return attachQuartile(
            OrthogonalQuantBacktest.run(
                candles = fallbackCandles,
                spreadUsd = effSpread,
                slippageUsd = effSlip,
                commissionPerOzUsd = effComm,
                maxBarsToHold = max(maxBarsToHold, 120),
                gapThresholdMs = fallbackGapMs,
                useAtrTrailingStop = useAtrTrailingStop,
                minConsensusEngines = minConsensusEngines,
                basisOffsetUsd = basisOffsetUsd,
                profileLabel = profileLabel,
                dailySwapUsdPerOz = effSwap,
                closeBeforeGap = closeBeforeGap
            )
        )
    }

    private fun computeCostStress(trades: List<BacktestTradeRecord>, multiplier: Double): Pair<Double, Double> {
        var net = 0.0
        var grossWin = 0.0
        var grossLoss = 0.0
        val extraMult = (multiplier - 1.0).coerceAtLeast(0.0)
        trades.forEach { t ->
            val stressedR = t.rawNetR - extraMult * t.costR
            net += stressedR
            if (stressedR > 0.0) grossWin += stressedR else grossLoss += abs(stressedR)
        }
        val pf = when {
            grossLoss > 1e-6 -> grossWin / grossLoss
            grossWin > 0.0 -> 9.99
            else -> 0.0
        }
        return net to pf
    }

    fun toTradesCsv(report: BacktestReport): String = buildString {
        appendLine("engine,segment,open_ts_ms,close_ts_ms,dir,entry,sl,tp1,spread_usd,slippage_usd,comm_usd,cost_r,exit_reason,raw_net_r,be_net_r,bars_held")
        report.trades.forEach { t ->
            appendLine(
                String.format(
                    Locale.US,
                    "%s,%s,%d,%d,%s,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.4f,%s,%.4f,%.4f,%d",
                    t.engineName.replace(",", " "),
                    t.segment,
                    t.openTsMs,
                    t.closeTsMs,
                    t.direction,
                    t.entryPrice,
                    t.stopLoss,
                    t.tp1Price,
                    t.spreadUsd,
                    t.slippageUsd,
                    t.commissionPerOzUsd,
                    t.costR,
                    t.exitReason,
                    t.rawNetR,
                    t.beProtectedNetR,
                    t.barsHeld
                )
            )
        }
    }

    fun toMetricsJson(report: BacktestReport): String {
        fun rowToJson(r: BacktestRow): JSONObject = JSONObject()
            .put("engineName", r.engineName)
            .put("totalTrades", r.totalTrades)
            .put("wins", r.wins)
            .put("losses", r.losses)
            .put("breakevens", r.breakevens)
            .put("timeStops", r.timeStops)
            .put("winRatePct", r.winRatePct)
            .put("profitFactor", r.profitFactor)
            .put("totalNetR", r.totalNetR)
            .put("beProtectedNetR", r.beProtectedNetR)
            .put("maxDrawdownR", r.maxDrawdownR)
            .put("beMaxDrawdownR", r.beMaxDrawdownR)
            .put("maxLossStreak", r.maxLossStreak)
            .put("top3WinSharePct", r.top3WinSharePct)
            .put("highCostTrades", r.highCostTrades)
            .put("expectancyR", r.expectancyR)
            .put("worstTradeR", r.worstTradeR)
            .put("p5R", r.p5R)
            .put("p1R", r.p1R)
            .put("cvar5R", r.cvar5R)
            .put("tp1Wins", r.tp1Wins)
            .put("beWinRatePct", r.beWinRatePct)
            .put("beProfitFactor", r.beProfitFactor)
            .put("beExpectancyR", r.beExpectancyR)
            .put("beWorstTradeR", r.beWorstTradeR)

        val rowsArr = JSONArray()
        report.rows.forEach { rowsArr.put(rowToJson(it)) }
        val stressScope = report.trades.filter { it.engineName == report.consensusRowName && it.segment == "OOS" }
            .ifEmpty { report.trades.filter { it.engineName == report.consensusRowName } }
        val stressLabel = if (report.trades.any { it.engineName == report.consensusRowName && it.segment == "OOS" }) "OOS" else "Konsensus"
        fun stressObj(mult: Double): JSONObject {
            val (net, pf) = computeCostStress(stressScope, mult)
            return JSONObject().put("netR", net).put("profitFactor", pf).put("trades", stressScope.size)
        }
        val costStressJson = JSONObject()
            .put("scope", stressLabel)
            .put("mult_1_0x", stressObj(1.0))
            .put("mult_1_5x", stressObj(1.5))
            .put("mult_2_0x", stressObj(2.0))
        val disabledBeArr = JSONArray()
        report.disableBeEngines.sorted().forEach { disabledBeArr.put(it) }
        val leaderboardArr = JSONArray()
        report.leaderboardEntries.forEachIndexed { idx, e ->
            leaderboardArr.put(
                JSONObject()
                    .put("rank", idx + 1)
                    .put("engineName", e.engineName)
                    .put("group", e.group)
                    .put("verdict", e.verdict)
                    .put("totalTrades", e.totalTrades)
                    .put("wins", e.wins)
                    .put("losses", e.losses)
                    .put("winRatePct", e.winRatePct)
                    .put("profitFactor", e.profitFactor)
                    .put("totalNetR", e.totalNetR)
                    .put("expectancyR", e.expectancyR)
                    .put("maxDrawdownR", e.maxDrawdownR)
                    .put("worstTradeR", e.worstTradeR)
                    .put("cvar5R", e.cvar5R)
                    .put("tStat", e.tStat)
                    .put("dsrPct", e.dsrPct)
                    .put("buyTrades", e.buyTrades)
                    .put("buyNetR", e.buyNetR)
                    .put("buyPf", e.buyPf)
                    .put("sellTrades", e.sellTrades)
                    .put("sellNetR", e.sellNetR)
                    .put("sellPf", e.sellPf)
            )
        }
        return JSONObject()
            .put("profileLabel", report.profileLabel)
            .put("exitModeLabel", report.exitModeLabel)
            .put("dailySwapUsdPerOz", report.dailySwapUsdPerOz)
            .put("minSlPct", report.minSlPct)
            .put("minConsensusEngines", report.minConsensusEngines)
            .put("includePulseV", report.includePulseV)
            .put("onlyPrimeSessions", report.onlyPrimeSessions)
            .put("blockNyOpenWhipsaw", report.blockNyOpenWhipsaw)
            .put("nyOpenSkippedBars", report.nyOpenSkippedBars)
            .put("closeBeforeGap", report.closeBeforeGap)
            .put("gapClosedCount", report.gapClosedCount)
            .put("skipHighVoteExhaustion", report.skipHighVoteExhaustion)
            .put("exhaustionSkippedBars", report.exhaustionSkippedBars)
            .put("medianConsensusGeometry", report.medianConsensusGeometry)
            .put("disableBeEngines", disabledBeArr)
            .put("oosGatePassed", report.oosGatePassed)
            .put("barsTested", report.barsTested)
            .put("costDragPerTradeR", report.costDragPerTradeR)
            .put("basisOffsetUsd", report.basisOffsetUsd)
            .put("rolloverSkippedBars", report.rolloverSkippedBars)
            .put("highCostTrades", report.highCostTrades)
            .put("tradeCount", report.trades.size)
            .put("tradeLogCap", MAX_TRADE_LOG)
            .put("costStress", costStressJson)
            .put("rows", rowsArr)
            .put("leaderboard", leaderboardArr)
            .put("corePairRow", report.corePairRow?.let(::rowToJson) ?: JSONObject.NULL)
            .put("inSampleRow", report.inSampleRow?.let(::rowToJson) ?: JSONObject.NULL)
            .put("outOfSampleRow", report.outOfSampleRow?.let(::rowToJson) ?: JSONObject.NULL)
            .toString(2)
    }

    /**
     * Purged rolling walk-forward evaluation across sequential OOS folds.
     * Leaves an embargo gap of [maxBarsToHold] bars between each train end and test start
     * so no open position can leak across fold boundaries.
     */
    fun runRollingWalkForward(
        candlesM15: List<Candle>,
        candlesH1: List<Candle>,
        foldCount: Int = 4,
        trainFraction: Double = 0.50,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        maxBarsToHold: Int = 24,
        enforceRolloverVeto: Boolean = true,
        minSlPct: Double = 0.0,
        minConsensusEngines: Int = 2,
        includePulseV: Boolean = true,
        basisOffsetUsd: Double = 0.0,
        blockNyOpenWhipsaw: Boolean = false,
        closeBeforeGap: Boolean = true,
        skipHighVoteExhaustion: Boolean = false,
        dailySwapUsdPerOz: Double = 0.08,
        candlesM5: List<Candle> = emptyList(),
        fullHistory: Boolean = false
    ): RollingWalkForwardReport {
        val rawSortedM15 = candlesM15.sortedBy { it.timestampMs }.distinctBy { it.timestampMs }
        val sortedM15 = if (fullHistory && rawSortedM15.size > 50_000) rawSortedM15.takeLast(50_000) else rawSortedM15
        val sortedH1 = candlesH1.sortedBy { it.timestampMs }.distinctBy { it.timestampMs }
        val warmup = 45
        val usable = sortedM15.size - warmup - 3
        val safeFolds = foldCount.coerceIn(1, 8)
        if (usable < 120) {
            return RollingWalkForwardReport(
                folds = emptyList(),
                totalOosTrades = 0,
                oosNetR = 0.0,
                oosExpectancyR = 0.0,
                oosWinRatePct = 0.0,
                oosProfitFactor = 0.0,
                oosMaxDrawdownR = 0.0,
                oosWorstTradeR = 0.0,
                oosP5R = 0.0,
                oosP1R = 0.0,
                oosCvar5R = 0.0,
                oosBeNetR = 0.0,
                oosBeProfitFactor = 0.0,
                summary = "Data M15 tidak cukup untuk rolling walk-forward (butuh ≥168 bar)."
            )
        }
        val baseReport = run(
            candlesM15 = sortedM15,
            candlesH1 = sortedH1,
            spreadUsd = spreadUsd,
            slippageUsd = slippageUsd,
            commissionPerOzUsd = commissionPerOzUsd,
            maxBarsToHold = maxBarsToHold,
            enforceRolloverVeto = enforceRolloverVeto,
            basisOffsetUsd = basisOffsetUsd,
            minSlPct = minSlPct,
            minConsensusEngines = minConsensusEngines,
            includePulseV = includePulseV,
            blockNyOpenWhipsaw = blockNyOpenWhipsaw,
            closeBeforeGap = closeBeforeGap,
            skipHighVoteExhaustion = skipHighVoteExhaustion,
            dailySwapUsdPerOz = dailySwapUsdPerOz,
            candlesM5 = candlesM5
        )
        val consTrades = baseReport.trades.filter { it.engineName == baseReport.consensusRowName }.sortedBy { it.openTsMs }
        val startIdx = if (fullHistory) warmup else max(warmup, sortedM15.size - 1400)
        val endIdx = sortedM15.size - 3
        val span = endIdx - startIdx
        val trainSize = (span * trainFraction.coerceIn(0.30, 0.75)).toInt()
        val remaining = (span - trainSize).coerceAtLeast(1)
        val testStep = max(24, remaining / safeFolds)

        val folds = ArrayList<WalkForwardFoldResult>()
        val allOosRaw = ArrayList<Double>()
        val allOosBe = ArrayList<Double>()
        var oosWins = 0
        var oosLosses = 0
        var oosSumWin = 0.0
        var oosSumLoss = 0.0
        var oosBeSumWin = 0.0
        var oosBeSumLoss = 0.0
        var eq = 0.0
        var peak = 0.0
        var maxDd = 0.0
        var beEq = 0.0

        for (f in 0 until safeFolds) {
            val testStartBar = startIdx + trainSize + f * testStep
            val testEndBar = if (f == safeFolds - 1) endIdx else min(endIdx, testStartBar + testStep)
            if (testStartBar >= endIdx - 3) break
            val purgeEndBar = testStartBar
            val trainEndBar = max(startIdx + 1, testStartBar - maxBarsToHold)
            val trainStartBar = max(startIdx, trainEndBar - trainSize)

            val trStartTs = sortedM15[trainStartBar].timestampMs
            val trEndTs = sortedM15[trainEndBar].timestampMs
            val teStartTs = sortedM15[testStartBar].timestampMs
            val teEndTs = sortedM15[min(testEndBar, sortedM15.lastIndex)].timestampMs + M15_MS

            val trainAcc = TradeAccumulator("Fold${f + 1}-IS")
            val testAcc = TradeAccumulator("Fold${f + 1}-OOS")

            val nextFoldStartTs = if (f == safeFolds - 1) Long.MAX_VALUE else sortedM15[min(testEndBar, sortedM15.lastIndex)].timestampMs

            for (t in consTrades) {
                if (t.openTsMs >= trStartTs && t.closeTsMs <= trEndTs) {
                    trainAcc.record(
                        SimOutcome(t.rawNetR, t.barsHeld, t.costR, t.exitReason),
                        SimOutcome(t.beProtectedNetR, t.barsHeld, t.costR, t.exitReason),
                        0
                    )
                } else if (t.openTsMs >= teStartTs && t.openTsMs < nextFoldStartTs) {
                    testAcc.record(
                        SimOutcome(t.rawNetR, t.barsHeld, t.costR, t.exitReason),
                        SimOutcome(t.beProtectedNetR, t.barsHeld, t.costR, t.exitReason),
                        0
                    )
                    allOosRaw.add(t.rawNetR)
                    allOosBe.add(t.beProtectedNetR)
                    if (t.rawNetR > 0.0) {
                        oosWins++
                        oosSumWin += t.rawNetR
                    } else {
                        oosLosses++
                        oosSumLoss += abs(t.rawNetR)
                    }
                    if (t.beProtectedNetR > 0.0) oosBeSumWin += t.beProtectedNetR else oosBeSumLoss += abs(t.beProtectedNetR)
                    eq += t.rawNetR
                    if (eq > peak) peak = eq
                    val dd = peak - eq
                    if (dd > maxDd) maxDd = dd
                    beEq += t.beProtectedNetR
                }
            }
            folds.add(
                WalkForwardFoldResult(
                    foldIndex = f + 1,
                    trainStartBar = trainStartBar,
                    trainEndBar = trainEndBar,
                    purgeEndBar = purgeEndBar,
                    testStartBar = testStartBar,
                    testEndBar = testEndBar,
                    trainRow = trainAcc.toRow(),
                    testRow = testAcc.toRow()
                )
            )
        }

        val totalOos = allOosRaw.size
        val oosWr = if (totalOos > 0) (oosWins.toDouble() / totalOos) * 100.0 else 0.0
        val oosExp = if (totalOos > 0) eq / totalOos else 0.0
        val oosPf = when {
            oosSumLoss > 1e-6 -> oosSumWin / oosSumLoss
            oosSumWin > 0.0 -> 9.99
            else -> 0.0
        }
        val oosBePf = when {
            oosBeSumLoss > 1e-6 -> oosBeSumWin / oosBeSumLoss
            oosBeSumWin > 0.0 -> 9.99
            else -> 0.0
        }
        val tail = computeTailStats(allOosRaw)
        val summary = String.format(
            Locale.US,
            "Rolling WF (%d fold, embargo %d bar): N=%d · Net %+.2fR (BE %+.2fR) · Exp %+.3fR · WR %.1f%% · PF %.2f · DD %.2fR · Worst %.2fR · P5 %.2fR · CVaR5 %.2fR",
            folds.size, maxBarsToHold, totalOos, eq, beEq, oosExp, oosWr, oosPf, maxDd, tail.worst, tail.p5, tail.cvar5
        )
        return RollingWalkForwardReport(
            folds = folds,
            totalOosTrades = totalOos,
            oosNetR = eq,
            oosExpectancyR = oosExp,
            oosWinRatePct = oosWr,
            oosProfitFactor = oosPf,
            oosMaxDrawdownR = maxDd,
            oosWorstTradeR = tail.worst,
            oosP5R = tail.p5,
            oosP1R = tail.p1,
            oosCvar5R = tail.cvar5,
            oosBeNetR = beEq,
            oosBeProfitFactor = oosBePf,
            summary = summary
        )
    }

    private data class TailStats(val worst: Double, val p5: Double, val p1: Double, val cvar5: Double)

    private fun computeTailStats(values: List<Double>): TailStats {
        if (values.isEmpty()) return TailStats(0.0, 0.0, 0.0, 0.0)
        val sorted = values.sorted()
        val n = sorted.size
        fun pct(p: Double): Double {
            if (n == 1) return sorted[0]
            val idx = ((p / 100.0) * (n - 1)).coerceIn(0.0, (n - 1).toDouble())
            val lo = idx.toInt()
            val hi = min(lo + 1, n - 1)
            val frac = idx - lo
            return sorted[lo] + (sorted[hi] - sorted[lo]) * frac
        }
        val k = max(1, (n * 0.05).toInt())
        val cvar5 = sorted.take(k).average()
        return TailStats(
            worst = sorted.first(),
            p5 = pct(5.0),
            p1 = pct(1.0),
            cvar5 = cvar5
        )
    }

    /**
     * Spread sudah dibundel di totalCostUsd; parameter barSpreadUsd dipertahankan untuk kompatibilitas signature.
     */
    internal fun simulateTrade(
        dir: ApexDirection,
        entry: Double,
        sl: Double,
        tp1: Double,
        @Suppress("UNUSED_PARAMETER") barSpreadUsd: Double,
        totalCostUsd: Double,
        futureBars: List<Candle>,
        enableBeAtOneR: Boolean,
        openBarTsMs: Long,
        closeBeforeGap: Boolean,
        dailySwapUsdPerOz: Double = 0.0
    ): SimOutcome {
        val safeEntry = if (entry.isFinite() && entry > 0.0) entry else (futureBars.firstOrNull()?.open?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0)
        val safeSl = if (sl.isFinite()) sl else safeEntry
        val safeTp1 = if (tp1.isFinite()) tp1 else safeEntry
        val slDist = abs(safeEntry - safeSl).let { if (it.isFinite()) it.coerceAtLeast(0.5) else 0.5 }
        val tpDist = abs(safeTp1 - safeEntry).let { if (it.isFinite()) it.coerceAtLeast(0.5) else 0.5 }
        val rewardR = tpDist / slDist
        var lastSwapTsMs = openBarTsMs
        var daysCrossed = 0
        val baseCostUsd = if (totalCostUsd.isFinite()) totalCostUsd.coerceAtLeast(0.0) else 0.0
        val safeDailySwap = if (dailySwapUsdPerOz.isFinite()) dailySwapUsdPerOz.coerceAtLeast(0.0) else 0.0
        fun effectiveCostR(): Double = ((baseCostUsd + daysCrossed * safeDailySwap) / slDist).let { if (it.isFinite()) it.coerceAtLeast(0.0) else 0.0 }

        var currentSl = safeSl
        var movedToBe = false
        var prevTsMs = openBarTsMs

        for (idx in futureBars.indices) {
            val b = futureBars[idx]
            if (!b.open.isFinite() || !b.high.isFinite() || !b.low.isFinite() || !b.close.isFinite()) continue
            if (closeBeforeGap && idx > 0 && (b.timestampMs - prevTsMs) > GAP_EXIT_THRESHOLD_MS) {
                val gapExitPrice = futureBars[idx - 1].close
                val rawPnl = if (dir == ApexDirection.BUY) gapExitPrice - safeEntry else safeEntry - gapExitPrice
                val cR = effectiveCostR()
                val exitR = ((rawPnl / slDist) - cR).let { if (it.isFinite()) it else 0.0 }
                return SimOutcome(
                    netR = exitR,
                    barsHeld = idx.coerceAtLeast(0),
                    costR = cR,
                    exitReason = "GAP_EXIT"
                )
            }
            if (b.timestampMs > lastSwapTsMs) {
                daysCrossed += MarketSessionClock.computeSwapDaysWithTripleWednesday(lastSwapTsMs, b.timestampMs)
                lastSwapTsMs = b.timestampMs
            }
            prevTsMs = b.timestampMs

            val exitHigh = b.high
            val exitLow = b.low
            val gappedPastSl = if (dir == ApexDirection.BUY) b.open < currentSl else b.open > currentSl
            if (gappedPastSl) {
                val cR = effectiveCostR()
                val gapPnl = if (dir == ApexDirection.BUY) b.open - safeEntry else safeEntry - b.open
                val exitR = ((gapPnl / slDist) - cR).let { if (it.isFinite()) it else 0.0 }
                return SimOutcome(exitR, idx + 1, cR, if (movedToBe) "BE_GAP" else "SL_GAP")
            }
            val hitSl = if (dir == ApexDirection.BUY) exitLow <= currentSl else exitHigh >= currentSl
            val hitTp = if (dir == ApexDirection.BUY) exitHigh >= safeTp1 else exitLow <= safeTp1
            if (hitSl) {
                val cR = effectiveCostR()
                return if (movedToBe) SimOutcome(-cR, idx + 1, cR, "BE")
                else SimOutcome(-(1.0 + cR), idx + 1, cR, "SL")
            }
            val gappedPastTp = if (dir == ApexDirection.BUY) b.open >= safeTp1 else b.open <= safeTp1
            if (gappedPastTp) {
                val cR = effectiveCostR()
                val gapPnl = if (dir == ApexDirection.BUY) b.open - safeEntry else safeEntry - b.open
                val exitR = ((gapPnl / slDist) - cR).let { if (it.isFinite()) it else 0.0 }
                return SimOutcome(exitR, idx + 1, cR, "TP_GAP")
            }
            if (hitTp) {
                val cR = effectiveCostR()
                return SimOutcome((rewardR - cR).let { if (it.isFinite()) it else 0.0 }, idx + 1, cR, "TP1")
            }
            if (enableBeAtOneR && !movedToBe) {
                val oneRPrice = if (dir == ApexDirection.BUY) safeEntry + slDist else safeEntry - slDist
                val hitOneR = if (dir == ApexDirection.BUY) exitHigh >= oneRPrice else exitLow <= oneRPrice
                if (hitOneR) {
                    movedToBe = true
                    currentSl = safeEntry
                }
            }
        }
        val lastExit = futureBars.lastOrNull { it.close.isFinite() }?.close ?: safeEntry
        val rawPnl = if (dir == ApexDirection.BUY) lastExit - safeEntry else safeEntry - lastExit
        val cR = effectiveCostR()
        val exitR = ((rawPnl / slDist) - cR).let { if (it.isFinite()) it else 0.0 }
        return SimOutcome(
            netR = exitR,
            barsHeld = futureBars.size,
            costR = cR,
            exitReason = "TIME_STOP"
        )
    }

    private class TradeAccumulator(val name: String) {
        var busyUntilIdx: Int = -1
        private var trades = 0
        private var wins = 0
        private var tp1Wins = 0
        private var losses = 0
        private var breakevens = 0
        private var timeStops = 0
        private var sumWinR = 0.0
        private var sumLossR = 0.0
        private var equityR = 0.0
        private var beWins = 0
        private var beSumWinR = 0.0
        private var beSumLossR = 0.0
        private var beEquityR = 0.0
        private var peakR = 0.0
        private var maxDdR = 0.0
        private var bePeakR = 0.0
        private var beMaxDdR = 0.0
        private var currentLossStreak = 0
        private var maxLossStreak = 0
        private var highCostTrades = 0
        private var buyTrades = 0
        private var buyNetR = 0.0
        private var buyGrossWin = 0.0
        private var buyGrossLoss = 0.0
        private var sellTrades = 0
        private var sellNetR = 0.0
        private var sellGrossWin = 0.0
        private var sellGrossLoss = 0.0
        private val winRs = ArrayList<Double>()
        private val allRawRs = ArrayList<Double>()
        private val allBeRs = ArrayList<Double>()

        fun record(raw: SimOutcome, be: SimOutcome, closeIdx: Int, dirInt: Int = 1) {
            trades++
            busyUntilIdx = closeIdx
            if (dirInt >= 0) {
                buyTrades++
                buyNetR += raw.netR
                if (raw.netR > 0.0) buyGrossWin += raw.netR else buyGrossLoss += abs(raw.netR)
            } else {
                sellTrades++
                sellNetR += raw.netR
                if (raw.netR > 0.0) sellGrossWin += raw.netR else sellGrossLoss += abs(raw.netR)
            }
            if (raw.costR > HIGH_COST_WARN_R) highCostTrades++
            if (raw.exitReason == "TIME_STOP") timeStops++
            if (raw.exitReason == "TP1") tp1Wins++
            if (be.exitReason == "BE" || be.exitReason == "BE_GAP") breakevens++
            allRawRs.add(raw.netR)
            allBeRs.add(be.netR)
            if (raw.netR > 0.0) {
                wins++
                sumWinR += raw.netR
                winRs.add(raw.netR)
                currentLossStreak = 0
            } else {
                losses++
                sumLossR += abs(raw.netR)
                currentLossStreak++
                if (currentLossStreak > maxLossStreak) maxLossStreak = currentLossStreak
            }
            if (be.netR > 0.0) {
                beWins++
                beSumWinR += be.netR
            } else {
                beSumLossR += abs(be.netR)
            }
            equityR += raw.netR
            if (equityR > peakR) peakR = equityR
            val dd = peakR - equityR
            if (dd > maxDdR) maxDdR = dd

            beEquityR += be.netR
            if (beEquityR > bePeakR) bePeakR = beEquityR
            val beDd = bePeakR - beEquityR
            if (beDd > beMaxDdR) beMaxDdR = beDd
        }

        fun rawReturnsList(): List<Double> = allRawRs.toList()

        fun toDirectionalSplit(): DirectionalSplit {
            val buyPf = when {
                buyGrossLoss > 1e-6 -> buyGrossWin / buyGrossLoss
                buyGrossWin > 0.0 -> 9.99
                else -> 0.0
            }
            val sellPf = when {
                sellGrossLoss > 1e-6 -> sellGrossWin / sellGrossLoss
                sellGrossWin > 0.0 -> 9.99
                else -> 0.0
            }
            return DirectionalSplit(buyTrades, buyNetR, buyPf, sellTrades, sellNetR, sellPf)
        }

        fun toRow(): BacktestRow {
            val wr = if (trades > 0) (wins.toDouble() / trades) * 100.0 else 0.0
            val pf = when {
                sumLossR > 1e-6 -> sumWinR / sumLossR
                sumWinR > 0.0 -> 9.99
                else -> 0.0
            }
            val beWr = if (trades > 0) (beWins.toDouble() / trades) * 100.0 else 0.0
            val bePf = when {
                beSumLossR > 1e-6 -> beSumWinR / beSumLossR
                beSumWinR > 0.0 -> 9.99
                else -> 0.0
            }
            val top3Sum = winRs.sortedDescending().take(3).sum()
            val top3Share = if (sumWinR > 1e-6) (top3Sum / sumWinR) * 100.0 else 0.0
            val rawTail = computeTailStats(allRawRs)
            val beTail = computeTailStats(allBeRs)
            return BacktestRow(
                engineName = name,
                totalTrades = trades,
                wins = wins,
                losses = losses,
                winRatePct = wr,
                profitFactor = pf,
                totalNetR = equityR,
                maxDrawdownR = maxDdR,
                beProtectedNetR = beEquityR,
                breakevens = breakevens,
                timeStops = timeStops,
                beMaxDrawdownR = beMaxDdR,
                maxLossStreak = maxLossStreak,
                top3WinSharePct = top3Share,
                highCostTrades = highCostTrades,
                expectancyR = if (trades > 0) equityR / trades else 0.0,
                worstTradeR = rawTail.worst,
                p5R = rawTail.p5,
                p1R = rawTail.p1,
                cvar5R = rawTail.cvar5,
                tp1Wins = tp1Wins,
                beWinRatePct = beWr,
                beProfitFactor = bePf,
                beExpectancyR = if (trades > 0) beEquityR / trades else 0.0,
                beWorstTradeR = beTail.worst
            )
        }
    }
}