package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Unified immutable signal contract shared by orthogonal challenger engines
 * competing inside [QuantTournamentEngine].
 */
@Immutable
data class ChallengerSignal(
    val engineId: String,
    val engineName: String,
    val familyTag: String,
    val timestampMs: Long = 0L,
    val direction: ApexDirection = ApexDirection.NEUTRAL,
    val convictionPct: Int = 0,
    val entryPrice: Double = 0.0,
    val stopLoss: Double = 0.0,
    val tp1Price: Double = 0.0,
    val tp2Price: Double = 0.0,
    val riskUsd: Double = 0.0,
    val netRr: Double = 0.0,
    val primaryMetricLabel: String = "-",
    val primaryMetricValue: String = "—",
    val secondaryMetricLabel: String = "-",
    val secondaryMetricValue: String = "—",
    val isActionable: Boolean = false,
    val gateReason: String = "WARMUP",
    val rationale: String = "Menunggu warmup candle."
)

@Immutable
data class ChallengerBacktestStats(
    val engineId: String,
    val engineName: String,
    val familyTag: String,
    val costMultiplier: Double = 1.0,
    val barsEvaluated: Int = 0,
    val trades: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val timeStops: Int = 0,
    val winRatePct: Double = 0.0,
    val netR: Double = 0.0,
    val profitFactor: Double = 0.0,
    val maxDrawdownR: Double = 0.0,
    val expectancyR: Double = 0.0,
    val lowerConfBoundR: Double = 0.0,
    val tStat: Double = 0.0
)

/**
 * DFA-OU: Detrended Fluctuation Analysis (Hurst exponent H) +
 * Ornstein-Uhlenbeck AR(1) mean-reversion half-life + Rogers-Satchell OHLC volatility.
 *
 * Strictly causal (uses only bars 0..i). Zero EMA/RSI/ADX/Bollinger overlap.
 */
object DfaOuEngine {
    const val ENGINE_ID = "DFAOU"
    const val ENGINE_NAME = "DFA-OU"
    const val FAMILY_TAG = "Fraktal · Half-Life"
    const val MIN_WARMUP_BARS = 80

    private const val DFA_WINDOW = 64
    private const val OU_WINDOW = 40
    private const val RS_WINDOW = 24
    private const val HURST_MR_MAX = 0.45
    private const val HURST_TREND_MIN = 0.58
    private const val MAX_MR_HALF_LIFE_BARS = 14.0
    private const val MIN_OU_Z = 1.35
    private const val MIN_TREND_Z = 0.85
    private const val MIN_STOP_FLOOR_PCT = 0.0018
    private const val MIN_RISK_USD = 2.0
    private const val SL_RS_MULT = 2.1
    private const val TP1_RR = 2.0
    private const val TP2_RR = 3.0
    private const val MIN_NET_RR = 1.25
    private const val DEFAULT_TIME_STOP_BARS = 32
    private const val EPS = 1e-12

    private val DFA_SCALES = intArrayOf(6, 8, 12, 16, 24)

    fun evaluateLatest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        val valid = sanitizeChallengerCandles(candles)
        if (valid.isEmpty()) {
            return emptySignal("INVALID_DATA", "Data candle tidak valid.")
        }
        return evaluateAtValid(valid, valid.lastIndex, spreadUsd, slippageUsd, commissionPerOzUsd)
    }

    fun evaluateAt(
        candles: List<Candle>,
        index: Int,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        if (candles.isEmpty() || index < 0) return emptySignal("INVALID_DATA", "Data candle kosong.")
        val end = min(index, candles.lastIndex)
        val valid = sanitizeChallengerCandles(candles.subList(0, end + 1))
        if (valid.isEmpty()) return emptySignal("INVALID_DATA", "Data candle tidak valid.")
        return evaluateAtValid(valid, valid.lastIndex, spreadUsd, slippageUsd, commissionPerOzUsd)
    }

    internal fun evaluateAtValid(
        valid: List<Candle>,
        idx: Int,
        spreadUsd: Double,
        slippageUsd: Double,
        commissionPerOzUsd: Double
    ): ChallengerSignal {
        val candle = valid[idx]
        if (idx + 1 < MIN_WARMUP_BARS) {
            return ChallengerSignal(
                engineId = ENGINE_ID,
                engineName = ENGINE_NAME,
                familyTag = FAMILY_TAG,
                timestampMs = candle.timestampMs,
                gateReason = "WARMUP",
                rationale = "Menunggu warmup $ENGINE_NAME (${idx + 1}/$MIN_WARMUP_BARS bar)."
            )
        }

        val safeSpread = if (spreadUsd.isFinite() && spreadUsd >= 0.0) spreadUsd else 0.25
        val safeSlip = if (slippageUsd.isFinite() && slippageUsd >= 0.0) slippageUsd else 0.20
        val safeComm = if (commissionPerOzUsd.isFinite() && commissionPerOzUsd >= 0.0) commissionPerOzUsd else 0.07
        val rtCost = safeSpread + safeSlip + safeComm

        // 1. DFA-1 Hurst exponent on strictly causal log-return window
        val dfaStart = idx - DFA_WINDOW
        val returns = DoubleArray(DFA_WINDOW) { k ->
            val prev = valid[dfaStart + k].close
            val curr = valid[dfaStart + k + 1].close
            ln(curr / prev)
        }
        val hurst = computeDfaHurst(returns)

        // 2. Ornstein-Uhlenbeck AR(1) regression on log-prices (strictly causal)
        val ouStart = idx - OU_WINDOW + 1
        val logPrices = DoubleArray(OU_WINDOW) { k -> ln(valid[ouStart + k].close) }
        val ou = fitOrnsteinUhlenbeck(logPrices)

        // 3. Rogers-Satchell drift-independent OHLC volatility
        val rsStart = idx - RS_WINDOW + 1
        var rsSum = 0.0
        for (i in rsStart..idx) {
            val b = valid[i]
            val ho = ln(max(b.high, b.open) / b.open)
            val hc = ln(max(b.high, b.close) / b.close)
            val lo = ln(max(b.low, 1e-6) / b.open)
            val lc = ln(max(b.low, 1e-6) / b.close)
            rsSum += max(0.0, ho * hc + lo * lc)
        }
        val rsSigma = sqrt(max(rsSum / RS_WINDOW, 1e-10))

        // Regime-conditional decision: anti-persistent MR vs persistent trend
        val mrReady = hurst <= HURST_MR_MAX && ou.halfLifeBars in 1.0..MAX_MR_HALF_LIFE_BARS && abs(ou.zScore) >= MIN_OU_Z
        val trendReady = hurst >= HURST_TREND_MIN && abs(ou.zScore) >= MIN_TREND_Z && abs(ou.driftSlope) > 0.0

        val direction: ApexDirection
        val gateReason: String
        val modeLabel: String
        when {
            mrReady -> {
                // Fade stretched OU deviation back to equilibrium
                direction = if (ou.zScore < 0.0) ApexDirection.BUY else ApexDirection.SELL
                gateReason = "OK_MR"
                modeLabel = "MR Anti-Persisten"
            }
            trendReady -> {
                // Follow persistent fractal expansion aligned with OU drift
                val slopeSign = if (ou.driftSlope >= 0.0) 1 else -1
                val zSign = if (ou.zScore >= 0.0) 1 else -1
                if (slopeSign == zSign) {
                    direction = if (slopeSign > 0) ApexDirection.BUY else ApexDirection.SELL
                    gateReason = "OK_TREND"
                    modeLabel = "Trend Persisten"
                } else {
                    direction = ApexDirection.NEUTRAL
                    gateReason = "DRIFT_CONFLICT"
                    modeLabel = "Konflik drift"
                }
            }
            else -> {
                direction = ApexDirection.NEUTRAL
                gateReason = "RANDOM_WALK"
                modeLabel = if (hurst in HURST_MR_MAX..HURST_TREND_MIN) "Random walk" else "Deviasi lemah"
            }
        }

        val entry = candle.close
        val slDist = max(max(entry * MIN_STOP_FLOOR_PCT, entry * rsSigma * SL_RS_MULT), MIN_RISK_USD)
        val tp1Dist = slDist * TP1_RR
        val tp2Dist = slDist * TP2_RR
        val isBuy = direction == ApexDirection.BUY
        val sl = if (direction == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry - slDist else entry + slDist
        val tp1 = if (direction == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry + tp1Dist else entry - tp1Dist
        val tp2 = if (direction == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry + tp2Dist else entry - tp2Dist
        val netRr = if (slDist + rtCost > EPS) ((tp1Dist - rtCost) / (slDist + rtCost)).coerceAtLeast(0.0) else 0.0

        val actionable = direction != ApexDirection.NEUTRAL && netRr >= MIN_NET_RR
        val finalGate = if (direction != ApexDirection.NEUTRAL && netRr < MIN_NET_RR) "COST_GATE" else gateReason
        val conviction = if (actionable) {
            val hEdge = if (modeLabel.startsWith("MR")) (HURST_MR_MAX - hurst) / 0.25 else (hurst - HURST_TREND_MIN) / 0.25
            val zEdge = (abs(ou.zScore) / 2.6).coerceIn(0.0, 1.0)
            ((hEdge.coerceIn(0.0, 1.0) * 0.5 + zEdge * 0.5) * 40.0 + 55.0).toInt().coerceIn(55, 92)
        } else {
            (abs(hurst - 0.5) * 140.0 + 18.0).toInt().coerceIn(10, 50)
        }

        val hlText = if (ou.halfLifeBars.isFinite() && ou.halfLifeBars in 0.5..99.0) {
            String.format(Locale.US, "%.1fb", ou.halfLifeBars)
        } else "∞"
        val rationale = if (actionable) {
            String.format(Locale.US, "%s %s: H=%.2f, t½=%s, z=%+.2f, net %.2fR.", modeLabel, direction.label, hurst, hlText, ou.zScore, netRr)
        } else {
            String.format(Locale.US, "%s (H=%.2f, t½=%s, z=%+.2f).", modeLabel, hurst, hlText, ou.zScore)
        }

        return ChallengerSignal(
            engineId = ENGINE_ID,
            engineName = ENGINE_NAME,
            familyTag = FAMILY_TAG,
            timestampMs = candle.timestampMs,
            direction = if (actionable) direction else ApexDirection.NEUTRAL,
            convictionPct = conviction,
            entryPrice = if (actionable) entry else 0.0,
            stopLoss = if (actionable) sl else 0.0,
            tp1Price = if (actionable) tp1 else 0.0,
            tp2Price = if (actionable) tp2 else 0.0,
            riskUsd = if (actionable) slDist else 0.0,
            netRr = netRr,
            primaryMetricLabel = "HURST (DFA)",
            primaryMetricValue = String.format(Locale.US, "%.2f", hurst),
            secondaryMetricLabel = "OU t½ / Z",
            secondaryMetricValue = "$hlText · ${String.format(Locale.US, "%+.1f", ou.zScore)}",
            isActionable = actionable,
            gateReason = finalGate,
            rationale = rationale
        )
    }

    fun runBacktest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        costMultiplier: Double = 1.0,
        timeStopBars: Int = DEFAULT_TIME_STOP_BARS
    ): ChallengerBacktestStats = runCausalChallengerBacktest(
        engineId = ENGINE_ID,
        engineName = ENGINE_NAME,
        familyTag = FAMILY_TAG,
        candles = candles,
        minWarmupBars = MIN_WARMUP_BARS,
        spreadUsd = spreadUsd,
        slippageUsd = slippageUsd,
        commissionPerOzUsd = commissionPerOzUsd,
        costMultiplier = costMultiplier,
        tp1Rr = TP1_RR,
        timeStopBars = timeStopBars
    ) { valid, idx, sp, sl, cm -> evaluateAtValid(valid, idx, sp, sl, cm) }

    /**
     * Exact DFA-1 Hurst estimator over cumulative mean-centered log returns.
     * Linearly detrends each segment of scale `s`, computing RMS fluctuation F(s).
     */
    internal fun computeDfaHurst(returns: DoubleArray): Double {
        val n = returns.size
        if (n < 32) return 0.5
        val mean = returns.average()
        val profile = DoubleArray(n)
        var acc = 0.0
        for (i in 0 until n) {
            acc += returns[i] - mean
            profile[i] = acc
        }

        val logS = ArrayList<Double>(DFA_SCALES.size)
        val logF = ArrayList<Double>(DFA_SCALES.size)
        for (s in DFA_SCALES) {
            val segments = n / s
            if (segments < 2) continue
            var sqSum = 0.0
            var count = 0
            val xMean = (s - 1) * 0.5
            var xVar = 0.0
            for (k in 0 until s) {
                val dx = k - xMean
                xVar += dx * dx
            }
            if (xVar <= EPS) continue
            for (seg in 0 until segments) {
                val offset = seg * s
                var yMean = 0.0
                for (k in 0 until s) yMean += profile[offset + k]
                yMean /= s
                var cov = 0.0
                for (k in 0 until s) cov += (k - xMean) * (profile[offset + k] - yMean)
                val slope = cov / xVar
                val intercept = yMean - slope * xMean
                for (k in 0 until s) {
                    val resid = profile[offset + k] - (intercept + slope * k)
                    sqSum += resid * resid
                    count++
                }
            }
            if (count > 0 && sqSum > EPS) {
                logS.add(ln(s.toDouble()))
                logF.add(ln(sqrt(sqSum / count)))
            }
        }
        if (logS.size < 2) return 0.5
        val xm = logS.average()
        val ym = logF.average()
        var num = 0.0
        var den = 0.0
        for (i in logS.indices) {
            val dx = logS[i] - xm
            num += dx * (logF[i] - ym)
            den += dx * dx
        }
        val slope = if (den > EPS) num / den else 0.5
        return if (slope.isFinite()) slope.coerceIn(0.05, 0.99) else 0.5
    }

    private data class OuFit(
        val halfLifeBars: Double,
        val zScore: Double,
        val driftSlope: Double
    )

    private fun fitOrnsteinUhlenbeck(logPrices: DoubleArray): OuFit {
        val n = logPrices.size
        if (n < 12) return OuFit(Double.POSITIVE_INFINITY, 0.0, 0.0)
        // AR(1) for Δy_t = a + b * y_{t-1} + ε_t
        val m = n - 1
        var xMean = 0.0
        var yMean = 0.0
        for (t in 0 until m) {
            xMean += logPrices[t]
            yMean += logPrices[t + 1] - logPrices[t]
        }
        xMean /= m
        yMean /= m
        var cov = 0.0
        var xVar = 0.0
        for (t in 0 until m) {
            val dx = logPrices[t] - xMean
            val dy = (logPrices[t + 1] - logPrices[t]) - yMean
            cov += dx * dy
            xVar += dx * dx
        }
        val b = if (xVar > EPS) cov / xVar else 0.0
        val theta = -b
        val halfLife = if (theta > 1e-4 && theta < 1.8) ln(2.0) / theta else Double.POSITIVE_INFINITY

        // Strictly prior window mean & std to eliminate current-bar self-inclusion in zScore
        val priorCount = n - 1
        var priorSum = 0.0
        for (t in 0 until priorCount) priorSum += logPrices[t]
        val meanPrice = priorSum / priorCount
        var pVar = 0.0
        for (t in 0 until priorCount) {
            val d = logPrices[t] - meanPrice
            pVar += d * d
        }
        val pStd = sqrt(max(pVar / priorCount, 1e-10))
        val zScore = ((logPrices.last() - meanPrice) / pStd).coerceIn(-5.0, 5.0)
        val driftSlope = logPrices.last() - logPrices.first()
        return OuFit(halfLifeBars = halfLife, zScore = zScore, driftSlope = driftSlope)
    }

    private fun emptySignal(reason: String, rationale: String) = ChallengerSignal(
        engineId = ENGINE_ID,
        engineName = ENGINE_NAME,
        familyTag = FAMILY_TAG,
        gateReason = reason,
        rationale = rationale
    )

    internal fun isValidCandle(c: Candle): Boolean =
        c.open.isFinite() && c.high.isFinite() && c.low.isFinite() && c.close.isFinite() &&
            c.open > 0.0 && c.high > 0.0 && c.low > 0.0 && c.close > 0.0 &&
            c.high >= c.low
}

internal fun sanitizeChallengerCandles(candles: List<Candle>): List<Candle> {
    if (candles.isEmpty()) return emptyList()
    return candles
        .asSequence()
        .filter { DfaOuEngine.isValidCandle(it) }
        .sortedBy { it.timestampMs }
        .distinctBy { it.timestampMs }
        .toList()
}

/**
 * Shared strictly-causal single-pass walk-forward runner used by all orthogonal challenger engines.
 * - Sorts, deduplicates, and filters invalid OHLC bars before evaluation.
 * - Signal evaluated at closed bar `i` using strictly `0..i`.
 * - Filled conservatively at bar `i + 1` open with Bid/Ask half-spread + rollover 2.5x spread.
 * - Deducts triple-Wednesday overnight swap and protects weekend/holiday gaps (>6h).
 * - Conservative SL-first tie-break when both SL and TP1 are touched within the same bar.
 */
internal fun runCausalChallengerBacktest(
    engineId: String,
    engineName: String,
    familyTag: String,
    candles: List<Candle>,
    minWarmupBars: Int,
    spreadUsd: Double,
    slippageUsd: Double,
    commissionPerOzUsd: Double,
    costMultiplier: Double,
    tp1Rr: Double,
    timeStopBars: Int,
    dailySwapUsdPerOz: Double = 0.08,
    gapThresholdMs: Long = 6L * 3_600_000L,
    evaluator: (valid: List<Candle>, idx: Int, effSpread: Double, effSlip: Double, effComm: Double) -> ChallengerSignal
): ChallengerBacktestStats {
    val valid = sanitizeChallengerCandles(candles)
    val safeMult = if (costMultiplier.isFinite() && costMultiplier >= 0.0) costMultiplier else 1.0
    val effSpread = (if (spreadUsd.isFinite() && spreadUsd >= 0.0) spreadUsd else 0.25) * safeMult
    val effSlip = (if (slippageUsd.isFinite() && slippageUsd >= 0.0) slippageUsd else 0.20) * safeMult
    val effComm = (if (commissionPerOzUsd.isFinite() && commissionPerOzUsd >= 0.0) commissionPerOzUsd else 0.07) * safeMult
    val safeDailySwap = if (dailySwapUsdPerOz.isFinite() && dailySwapUsdPerOz >= 0.0) dailySwapUsdPerOz else 0.08
    val baseExtraCost = effSlip + effComm

    if (valid.size <= minWarmupBars + 2) {
        return ChallengerBacktestStats(
            engineId = engineId,
            engineName = engineName,
            familyTag = familyTag,
            costMultiplier = safeMult,
            barsEvaluated = valid.size
        )
    }

    var wins = 0
    var losses = 0
    var timeStops = 0
    var grossWinR = 0.0
    var grossLossR = 0.0
    var equityR = 0.0
    var peakR = 0.0
    var maxDdR = 0.0
    val tradeRs = ArrayList<Double>()

    var inPos = false
    var posDir = ApexDirection.NEUTRAL
    var posEntry = 0.0
    var posSl = 0.0
    var posTp = 0.0
    var posRisk = 0.0
    var posOpenIdx = 0
    var posOpenTsMs = 0L
    var lastSwapTsMs = 0L
    var posSwapDays = 0

    for (i in minWarmupBars until valid.size) {
        val bar = valid[i]
        val barSpread = if (MarketSessionClock.isNyRolloverBlackout(bar.timestampMs)) effSpread * 2.5 else effSpread
        val halfSpread = barSpread * 0.5
        if (inPos) {
            val isBuy = posDir == ApexDirection.BUY
            val prevBar = valid[i - 1]
            val gapDetected = gapThresholdMs > 0L && (bar.timestampMs - prevBar.timestampMs) > gapThresholdMs
            if (gapDetected) {
                val exitMid = prevBar.close
                val exitFill = if (isBuy) exitMid - halfSpread else exitMid + halfSpread
                val rawPnl = if (isBuy) exitFill - posEntry else posEntry - exitFill
                val totalCost = baseExtraCost + posSwapDays * safeDailySwap
                val closedR = (rawPnl - totalCost) / posRisk
                if (closedR.isFinite()) {
                    equityR += closedR
                    tradeRs.add(closedR)
                    if (closedR > 0.0) grossWinR += closedR else grossLossR += abs(closedR)
                    if (equityR > peakR) peakR = equityR
                    val dd = peakR - equityR
                    if (dd > maxDdR) maxDdR = dd
                }
                timeStops++
                inPos = false
            } else {
                if (bar.timestampMs > lastSwapTsMs) {
                    posSwapDays += MarketSessionClock.computeSwapDaysWithTripleWednesday(lastSwapTsMs, bar.timestampMs)
                    lastSwapTsMs = bar.timestampMs
                }
                val effOpen = if (isBuy) bar.open - halfSpread else bar.open + halfSpread
                val effHigh = if (isBuy) bar.high - halfSpread else bar.high + halfSpread
                val effLow = if (isBuy) bar.low - halfSpread else bar.low + halfSpread
                val effClose = if (isBuy) bar.close - halfSpread else bar.close + halfSpread
                val hitSl = if (isBuy) effLow <= posSl else effHigh >= posSl
                val hitTp = if (isBuy) effHigh >= posTp else effLow <= posTp
                val held = i - posOpenIdx
                val swapUsd = posSwapDays * safeDailySwap
                val totalCost = baseExtraCost + swapUsd

                var closedR: Double? = null
                when {
                    hitSl -> {
                        val exitFill = if (isBuy) min(effOpen, posSl) else max(effOpen, posSl)
                        val rawPnl = if (isBuy) exitFill - posEntry else posEntry - exitFill
                        closedR = (rawPnl - totalCost) / posRisk
                        losses++
                    }
                    hitTp -> {
                        val exitFill = if (isBuy) max(effOpen, posTp) else min(effOpen, posTp)
                        val rawPnl = if (isBuy) exitFill - posEntry else posEntry - exitFill
                        closedR = (rawPnl - totalCost) / posRisk
                        wins++
                    }
                    held >= timeStopBars -> {
                        val rawPnl = if (isBuy) effClose - posEntry else posEntry - effClose
                        closedR = (rawPnl - totalCost) / posRisk
                        timeStops++
                    }
                }
                if (closedR != null && closedR.isFinite()) {
                    equityR += closedR
                    tradeRs.add(closedR)
                    if (closedR > 0.0) grossWinR += closedR else grossLossR += abs(closedR)
                    if (equityR > peakR) peakR = equityR
                    val dd = peakR - equityR
                    if (dd > maxDdR) maxDdR = dd
                    inPos = false
                }
            }
        }

        if (!inPos && i < valid.lastIndex) {
            val sig = evaluator(valid, i, barSpread, effSlip, effComm)
            if (sig.isActionable && sig.riskUsd >= 2.0) {
                val nextBar = valid[i + 1]
                val nextSpread = if (MarketSessionClock.isNyRolloverBlackout(nextBar.timestampMs)) effSpread * 2.5 else effSpread
                val entryHalf = nextSpread * 0.5
                val isBuy = sig.direction == ApexDirection.BUY
                val nextFill = if (isBuy) nextBar.open + entryHalf else nextBar.open - entryHalf
                val newSl = if (isBuy) nextFill - sig.riskUsd else nextFill + sig.riskUsd
                val newTp = if (isBuy) nextFill + sig.riskUsd * tp1Rr else nextFill - sig.riskUsd * tp1Rr
                if (nextFill > 0.0 && newSl > 0.0 && newTp > 0.0) {
                    inPos = true
                    posDir = sig.direction
                    posEntry = nextFill
                    posSl = newSl
                    posTp = newTp
                    posRisk = sig.riskUsd
                    posOpenIdx = i + 1
                    posOpenTsMs = nextBar.timestampMs
                    lastSwapTsMs = posOpenTsMs
                    posSwapDays = 0
                }
            }
        }
    }

    val totalTrades = wins + losses + timeStops
    val decisive = wins + losses
    val wr = if (decisive > 0) (wins.toDouble() / decisive.toDouble()) * 100.0 else 0.0
    val pf = when {
        grossLossR > 1e-12 -> (grossWinR / grossLossR).coerceAtMost(99.9)
        grossWinR > 0.0 -> 99.9
        else -> 0.0
    }
    val expR = if (totalTrades > 0) equityR / totalTrades.toDouble() else 0.0
    val lcb = computeLowerConfBoundR(tradeRs, expR)
    val tStat = if (tradeRs.size >= 2) {
        var varSum = 0.0
        for (r in tradeRs) {
            val d = r - expR
            varSum += d * d
        }
        val sd = sqrt(max(varSum / (tradeRs.size - 1), 0.0))
        if (sd > 1e-12) expR / (sd / sqrt(tradeRs.size.toDouble())) else 0.0
    } else 0.0

    return ChallengerBacktestStats(
        engineId = engineId,
        engineName = engineName,
        familyTag = familyTag,
        costMultiplier = safeMult,
        barsEvaluated = valid.size,
        trades = totalTrades,
        wins = wins,
        losses = losses,
        timeStops = timeStops,
        winRatePct = wr,
        netR = equityR,
        profitFactor = pf,
        maxDrawdownR = maxDdR,
        expectancyR = expR,
        lowerConfBoundR = lcb,
        tStat = tStat
    )
}

internal fun computeLowerConfBoundR(tradeRs: List<Double>, meanR: Double): Double {
    val n = tradeRs.size
    if (n < 2 || !meanR.isFinite()) return Double.NEGATIVE_INFINITY
    var varSum = 0.0
    for (r in tradeRs) {
        val d = r - meanR
        varSum += d * d
    }
    val se = sqrt(max(varSum / (n - 1), 0.0) / n.toDouble())
    return meanR - 0.75 * se
}
