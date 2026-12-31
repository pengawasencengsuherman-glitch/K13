package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Signal snapshot produced by the orthogonal BOCPD-H engine.
 *
 * Strictly zero-lookahead: evaluation at index `i` depends solely on bars `0..i`.
 * Combines three mechanisms absent from the existing EMA/ADX/RSI/MR/SMC engines:
 * 1. Bayesian Online Change-Point Detection (BOCPD, Adams & MacKay conjugate Student-t predictive).
 * 2. 1-D Self-Exciting Hawkes jump clustering intensity (filters isolated liquidity-vacuum spikes).
 * 3. Asymmetric Garman-Klass OHLC realized semivariance skew (RS+ vs RS-).
 */
@Immutable
data class BocpdHawkesSignal(
    val signalId: String = "",
    val timestampMs: Long = 0L,
    val direction: ApexDirection = ApexDirection.NEUTRAL,
    val convictionPct: Int = 0,
    val entryPrice: Double = 0.0,
    val stopLoss: Double = 0.0,
    val tp1Price: Double = 0.0,
    val tp2Price: Double = 0.0,
    val riskUsd: Double = 0.0,
    val grossRr: Double = 0.0,
    val netRr: Double = 0.0,
    val changePointProb: Double = 0.0,
    val latestBarCpProb: Double = 0.0,
    val mapRunLength: Int = 0,
    val hawkesLambda: Double = 0.0,
    val hawkesBuyLambda: Double = 0.0,
    val hawkesSellLambda: Double = 0.0,
    val hawkesDirRatio: Double = 0.0,
    val recentJumpCount: Int = 0,
    val isIsolatedSpike: Boolean = false,
    val semivarianceSkew: Double = 0.0,
    val gkVolPct: Double = 0.0,
    val isActionable: Boolean = false,
    val gateReason: String = "WARMUP",
    val rationale: String = "Menunggu warmup candle (≥60 bar)."
)

@Immutable
data class BocpdHawkesBacktestStats(
    val costMultiplier: Double = 1.0,
    val timeframeLabel: String = "H1",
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
    val spikesFiltered: Int = 0
)

@Immutable
data class BocpdHeadToHeadReport(
    val computedAtMs: Long = 0L,
    val datasetLabel: String = "-",
    val bocpd1x: BocpdHawkesBacktestStats = BocpdHawkesBacktestStats(costMultiplier = 1.0),
    val bocpd2x: BocpdHawkesBacktestStats = BocpdHawkesBacktestStats(costMultiplier = 2.0),
    val note: String = ""
)

object BocpdHawkesEngine {
    const val ENGINE_NAME = "BOCPD-H"
    const val ENGINE_ID = "BOCPDH"
    const val MIN_WARMUP_BARS = 60

    // BOCPD hyperparameters (Adams & MacKay Normal-Gamma conjugate prior on standardized returns)
    private const val MAX_RUN_LENGTH = 48
    private const val HAZARD_RATE = 1.0 / 32.0
    private const val SHORT_RUN_CP_MAX = 3
    private const val PRIOR_MU = 0.0
    private const val PRIOR_KAPPA = 0.5
    private const val PRIOR_ALPHA = 1.5
    private const val PRIOR_BETA = 1.5

    // 1-D Hawkes self-exciting jump process hyperparameters
    private const val HAWKES_MU = 0.08
    private const val HAWKES_ALPHA = 0.55
    private const val HAWKES_BETA = 0.45
    private const val JUMP_Z_THRESHOLD = 1.65
    private const val JUMP_LOOKBACK = 6

    // Asymmetric Garman-Klass semivariance window
    private const val SV_WINDOW = 24
    private const val GK_BODY_COEFF = 0.3862943611198906 // 2*ln(2) - 1

    // Signal decision thresholds
    private const val MIN_CP_PROB = 0.30
    private const val BURST_OVERRIDE_LAMBDA = 1.05
    private const val MIN_HAWKES_LAMBDA = 0.80
    private const val MIN_HAWKES_DIR_RATIO = 0.25
    private const val MIN_SV_SKEW = 0.16
    private const val MIN_NET_RR = 1.25
    private const val MIN_RISK_USD = 2.0
    private const val MIN_STOP_FLOOR_PCT = 0.0018
    private const val SL_GK_MULT = 2.2
    private const val TP1_RR = 2.0
    private const val TP2_RR = 3.2
    private const val DEFAULT_TIME_STOP_BARS = 36

    private const val EPS = 1e-12

    private class CausalState {
        // Return & GK rolling buffers (strictly past/current)
        val returns = ArrayDeque<Double>(SV_WINDOW + 2)
        val gkVars = ArrayDeque<Double>(SV_WINDOW + 2)
        val upSemi = ArrayDeque<Double>(SV_WINDOW + 2)
        val downSemi = ArrayDeque<Double>(SV_WINDOW + 2)
        val jumpHistory = ArrayDeque<Int>(JUMP_LOOKBACK + 2)
        val jumpSigns = ArrayDeque<Int>(JUMP_LOOKBACK + 2)

        // BOCPD run-length posterior and sufficient statistics (size = MAX_RUN_LENGTH + 1)
        var runProbs = DoubleArray(MAX_RUN_LENGTH + 1)
        var mu = DoubleArray(MAX_RUN_LENGTH + 1)
        var kappa = DoubleArray(MAX_RUN_LENGTH + 1)
        var alpha = DoubleArray(MAX_RUN_LENGTH + 1)
        var beta = DoubleArray(MAX_RUN_LENGTH + 1)

        // Temporary scratch buffers to avoid allocations during walk-forward
        val nextProbs = DoubleArray(MAX_RUN_LENGTH + 1)
        val nextMu = DoubleArray(MAX_RUN_LENGTH + 1)
        val nextKappa = DoubleArray(MAX_RUN_LENGTH + 1)
        val nextAlpha = DoubleArray(MAX_RUN_LENGTH + 1)
        val nextBeta = DoubleArray(MAX_RUN_LENGTH + 1)

        // Hawkes intensity state
        var lambdaTotal = HAWKES_MU
        var lambdaBuy = HAWKES_MU * 0.5
        var lambdaSell = HAWKES_MU * 0.5

        // Track previous valid close & timestamp (for weekend-gap guard)
        var prevClose = Double.NaN
        var prevTimestampMs = 0L
        var lastGkVar = 0.0
        var lastCpProbShort = 0.0
        var lastBarCpProb = 0.0
        var lastMapRun = 0
        var barCount = 0

        init {
            runProbs[0] = 1.0
            mu[0] = PRIOR_MU
            kappa[0] = PRIOR_KAPPA
            alpha[0] = PRIOR_ALPHA
            beta[0] = PRIOR_BETA
        }

        fun reset() {
            returns.clear()
            gkVars.clear()
            upSemi.clear()
            downSemi.clear()
            jumpHistory.clear()
            jumpSigns.clear()
            runProbs.fill(0.0)
            mu.fill(0.0)
            kappa.fill(0.0)
            alpha.fill(0.0)
            beta.fill(0.0)
            runProbs[0] = 1.0
            mu[0] = PRIOR_MU
            kappa[0] = PRIOR_KAPPA
            alpha[0] = PRIOR_ALPHA
            beta[0] = PRIOR_BETA
            lambdaTotal = HAWKES_MU
            lambdaBuy = HAWKES_MU * 0.5
            lambdaSell = HAWKES_MU * 0.5
            prevClose = Double.NaN
            prevTimestampMs = 0L
            lastGkVar = 0.0
            lastCpProbShort = 0.0
            lastBarCpProb = 0.0
            lastMapRun = 0
            barCount = 0
        }

        fun step(candle: Candle) {
            if (!isValidCandle(candle)) return
            val o = candle.open
            val h = candle.high
            val l = candle.low
            val c = candle.close

            val logHl = ln(h / l)
            val logCo = ln(c / o)
            val gkVar = max(0.0, 0.5 * logHl * logHl - GK_BODY_COEFF * logCo * logCo)
            val logHo = ln(max(h, o) / o)
            val logOl = ln(o / min(l, o))

            val isWeekendGap = prevTimestampMs > 0L && (candle.timestampMs - prevTimestampMs) > 6L * 3_600_000L
            val r = if (prevClose.isFinite() && prevClose > 0.0 && !isWeekendGap) ln(c / prevClose) else 0.0
            val hadPrev = prevClose.isFinite() && prevClose > 0.0 && !isWeekendGap
            prevClose = c
            prevTimestampMs = candle.timestampMs
            barCount++

            // Baseline volatility strictly from PRIOR bars (zero self-inclusion bias)
            val priorRetSigma = if (returns.size >= 8) {
                val mean = returns.average()
                var sumSq = 0.0
                for (v in returns) {
                    val d = v - mean
                    sumSq += d * d
                }
                sqrt(max(sumSq / returns.size, 1e-10))
            } else {
                max(sqrt(gkVar), 1e-4)
            }
            val priorGkSigma = if (gkVars.size >= 8) {
                sqrt(max(gkVars.average(), 1e-10))
            } else {
                max(sqrt(gkVar), 1e-4)
            }

            // 1. Update BOCPD with standardized return (skip weekend closures so gaps never trigger fake change-points)
            if (hadPrev) {
                val z = (r / priorRetSigma).coerceIn(-6.0, 6.0)
                updateBocpd(z)
            }

            // 2. Update 1-D Hawkes process with self-exciting jump indicator
            val isJump = hadPrev && (
                abs(r) > JUMP_Z_THRESHOLD * priorRetSigma ||
                    sqrt(gkVar) > JUMP_Z_THRESHOLD * priorGkSigma * 1.15
                )
            val jumpDir = when {
                !isJump -> 0
                r > 0.0 -> 1
                r < 0.0 -> -1
                c >= o -> 1
                else -> -1
            }
            val decay = exp(-HAWKES_BETA)
            val jumpInc = if (isJump) HAWKES_ALPHA else 0.0
            val buyInc = if (isJump && jumpDir > 0) HAWKES_ALPHA else 0.0
            val sellInc = if (isJump && jumpDir < 0) HAWKES_ALPHA else 0.0

            lambdaTotal = (HAWKES_MU + (lambdaTotal - HAWKES_MU) * decay + jumpInc).coerceAtLeast(HAWKES_MU)
            lambdaBuy = (HAWKES_MU * 0.5 + (lambdaBuy - HAWKES_MU * 0.5) * decay + buyInc).coerceAtLeast(HAWKES_MU * 0.5)
            lambdaSell = (HAWKES_MU * 0.5 + (lambdaSell - HAWKES_MU * 0.5) * decay + sellInc).coerceAtLeast(HAWKES_MU * 0.5)

            pushBounded(jumpHistory, if (isJump) 1 else 0, JUMP_LOOKBACK)
            pushBounded(jumpSigns, jumpDir, JUMP_LOOKBACK)

            // 3. Update Asymmetric Garman-Klass Semivariance buffers
            if (hadPrev) {
                pushBounded(returns, r, SV_WINDOW)
            }
            pushBounded(gkVars, gkVar, SV_WINDOW)
            val upVal = (if (r > 0.0) r * r else 0.0) + 0.35 * logHo * logHo
            val downVal = (if (r < 0.0) r * r else 0.0) + 0.35 * logOl * logOl
            pushBounded(upSemi, upVal, SV_WINDOW)
            pushBounded(downSemi, downVal, SV_WINDOW)
            lastGkVar = gkVar
        }

        private fun updateBocpd(x: Double) {
            nextProbs.fill(0.0)
            var cpMass = 0.0
            val oneMinusH = 1.0 - HAZARD_RATE

            for (r in 0..MAX_RUN_LENGTH) {
                val pOld = runProbs[r]
                if (pOld <= 1e-18) continue

                val df = 2.0 * alpha[r]
                val scaleSq = (beta[r] * (kappa[r] + 1.0)) / (alpha[r] * kappa[r]).coerceAtLeast(EPS)
                val pred = studentTPdf(x, mu[r], df, scaleSq)
                val weighted = pOld * pred

                // Change-point contribution (r_t = 0)
                cpMass += weighted * HAZARD_RATE

                // Growth contribution (r_t = r + 1), folded safely into tail bin MAX_RUN_LENGTH
                val target = min(r + 1, MAX_RUN_LENGTH)
                nextProbs[target] += weighted * oneMinusH

                // Sufficient statistics update for growth
                if (r < MAX_RUN_LENGTH) {
                    val k0 = kappa[r]
                    val k1 = k0 + 1.0
                    val m0 = mu[r]
                    val diff = x - m0
                    nextKappa[target] = k1
                    nextMu[target] = (k0 * m0 + x) / k1
                    nextAlpha[target] = alpha[r] + 0.5
                    nextBeta[target] = beta[r] + (k0 * diff * diff) / (2.0 * k1)
                } else {
                    // Keep tail bin finite and representative without resetting
                    val k0 = kappa[r]
                    val k1 = min(k0 + 1.0, 64.0)
                    val m0 = mu[r]
                    val diff = x - m0
                    nextKappa[MAX_RUN_LENGTH] = k1
                    nextMu[MAX_RUN_LENGTH] = (k0 * m0 + x) / (k0 + 1.0)
                    nextAlpha[MAX_RUN_LENGTH] = min(alpha[r] + 0.5, 32.0)
                    nextBeta[MAX_RUN_LENGTH] = min(beta[r] + (k0 * diff * diff) / (2.0 * (k0 + 1.0)), 64.0)
                }
            }

            // Reset prior for run length 0
            nextProbs[0] = cpMass
            nextMu[0] = PRIOR_MU
            nextKappa[0] = PRIOR_KAPPA
            nextAlpha[0] = PRIOR_ALPHA
            nextBeta[0] = PRIOR_BETA

            var total = 0.0
            for (r in 0..MAX_RUN_LENGTH) {
                if (!nextProbs[r].isFinite() || nextProbs[r] < 0.0) {
                    nextProbs[r] = 0.0
                }
                total += nextProbs[r]
            }

            if (total <= EPS || !total.isFinite()) {
                runProbs.fill(0.0)
                runProbs[0] = 1.0
                mu[0] = PRIOR_MU
                kappa[0] = PRIOR_KAPPA
                alpha[0] = PRIOR_ALPHA
                beta[0] = PRIOR_BETA
                lastBarCpProb = 1.0
                lastCpProbShort = 1.0
                lastMapRun = 0
                return
            }

            val invTotal = 1.0 / total
            var shortMass = 0.0
            var bestR = 0
            var bestP = -1.0
            for (r in 0..MAX_RUN_LENGTH) {
                val p = nextProbs[r] * invTotal
                runProbs[r] = p
                if (nextKappa[r] > 0.0 && nextKappa[r].isFinite()) {
                    mu[r] = nextMu[r]
                    kappa[r] = nextKappa[r]
                    alpha[r] = nextAlpha[r]
                    beta[r] = nextBeta[r]
                } else {
                    mu[r] = PRIOR_MU
                    kappa[r] = PRIOR_KAPPA
                    alpha[r] = PRIOR_ALPHA
                    beta[r] = PRIOR_BETA
                }
                if (r <= SHORT_RUN_CP_MAX) shortMass += p
                if (p > bestP) {
                    bestP = p
                    bestR = r
                }
            }
            lastBarCpProb = runProbs[0].coerceIn(0.0, 1.0)
            lastCpProbShort = shortMass.coerceIn(0.0, 1.0)
            lastMapRun = bestR
        }

        fun evaluateSnapshot(
            candle: Candle,
            spreadUsd: Double,
            slippageUsd: Double,
            commissionPerOzUsd: Double
        ): BocpdHawkesSignal {
            val safeSpread = if (spreadUsd.isFinite() && spreadUsd >= 0.0) spreadUsd else 0.25
            val safeSlip = if (slippageUsd.isFinite() && slippageUsd >= 0.0) slippageUsd else 0.20
            val safeComm = if (commissionPerOzUsd.isFinite() && commissionPerOzUsd >= 0.0) commissionPerOzUsd else 0.07
            val rtCostUsd = safeSpread + safeSlip + safeComm

            if (barCount < MIN_WARMUP_BARS || !isValidCandle(candle)) {
                return BocpdHawkesSignal(
                    timestampMs = candle.timestampMs,
                    gateReason = "WARMUP",
                    rationale = "Menunggu warmup $ENGINE_NAME ($barCount/$MIN_WARMUP_BARS bar)."
                )
            }

            val rsPlus = if (upSemi.isNotEmpty()) upSemi.average() else 0.0
            val rsMinus = if (downSemi.isNotEmpty()) downSemi.average() else 0.0
            val skew = if (rsPlus + rsMinus > EPS) {
                ((rsPlus - rsMinus) / (rsPlus + rsMinus)).coerceIn(-1.0, 1.0)
            } else 0.0

            val meanGkVar = if (gkVars.isNotEmpty()) gkVars.average() else lastGkVar
            val gkVol = sqrt(max(meanGkVar, 1e-10))
            val gkVolPct = (gkVol * 100.0).coerceAtLeast(0.0)

            val recentJumps = jumpHistory.sum()
            val dirSum = jumpSigns.sum()
            val denom = (lambdaBuy + lambdaSell).coerceAtLeast(EPS)
            val hawkesDirRatio = ((lambdaBuy - lambdaSell) / denom).coerceIn(-1.0, 1.0)

            // Isolated spike detector: single jump in the lookback window with modest residual cluster energy
            val isIsolatedSpike = recentJumps == 1 && lambdaTotal < BURST_OVERRIDE_LAMBDA

            val hasRegimeShift = lastCpProbShort >= MIN_CP_PROB || lambdaTotal >= BURST_OVERRIDE_LAMBDA
            val dirCandidate = when {
                hawkesDirRatio >= MIN_HAWKES_DIR_RATIO && skew >= MIN_SV_SKEW -> ApexDirection.BUY
                hawkesDirRatio <= -MIN_HAWKES_DIR_RATIO && skew <= -MIN_SV_SKEW -> ApexDirection.SELL
                else -> ApexDirection.NEUTRAL
            }

            val gateReason: String
            val actionable: Boolean
            when {
                isIsolatedSpike -> {
                    gateReason = "ISOLATED_SPIKE"
                    actionable = false
                }
                !hasRegimeShift -> {
                    gateReason = "NO_REGIME_SHIFT"
                    actionable = false
                }
                lambdaTotal < MIN_HAWKES_LAMBDA -> {
                    gateReason = "LOW_HAWKES_CLUSTER"
                    actionable = false
                }
                dirCandidate == ApexDirection.NEUTRAL -> {
                    gateReason = "BALANCED_SKEW"
                    actionable = false
                }
                else -> {
                    gateReason = "OK"
                    actionable = true
                }
            }

            val entry = candle.close
            val slDist = max(max(entry * MIN_STOP_FLOOR_PCT, entry * gkVol * SL_GK_MULT), MIN_RISK_USD)
            val tp1Dist = slDist * TP1_RR
            val tp2Dist = slDist * TP2_RR
            val isBuy = dirCandidate == ApexDirection.BUY

            val sl = if (dirCandidate == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry - slDist else entry + slDist
            val tp1 = if (dirCandidate == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry + tp1Dist else entry - tp1Dist
            val tp2 = if (dirCandidate == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry + tp2Dist else entry - tp2Dist
            val grossRr = TP1_RR
            val netRr = if (slDist + rtCostUsd > EPS) {
                ((tp1Dist - rtCostUsd) / (slDist + rtCostUsd)).coerceAtLeast(0.0)
            } else 0.0

            val finalActionable = actionable && netRr >= MIN_NET_RR && dirCandidate != ApexDirection.NEUTRAL
            val finalGate = if (actionable && netRr < MIN_NET_RR) "COST_GATE" else gateReason

            val cpScore = (lastCpProbShort / 0.70).coerceIn(0.0, 1.0)
            val hawkesScore = ((lambdaTotal - HAWKES_MU) / 1.8).coerceIn(0.0, 1.0)
            val skewScore = (abs(skew) / 0.55).coerceIn(0.0, 1.0)
            val rawConv = ((cpScore * 0.35 + hawkesScore * 0.35 + skewScore * 0.30) * 100.0).toInt()
            val conviction = if (finalActionable) rawConv.coerceIn(55, 95) else rawConv.coerceIn(10, 52)

            val rationale = when (finalGate) {
                "OK" -> String.format(
                    Locale.US,
                    "Cluster %s aktif: P(cp)=%.0f%%, λ=%.2f (%d lompatan), skew %+.2f, net RR %.2fR.",
                    dirCandidate.label,
                    lastCpProbShort * 100.0,
                    lambdaTotal,
                    recentJumps,
                    skew,
                    netRr
                )
                "ISOLATED_SPIKE" -> String.format(
                    Locale.US,
                    "Spike tunggal difilter Hawkes (λ=%.2f, 1 lompatan) — tunggu konfirmasi cluster.",
                    lambdaTotal
                )
                "NO_REGIME_SHIFT" -> String.format(
                    Locale.US,
                    "Belum ada pergeseran rezim kuat (P(cp)=%.0f%% < %.0f%%, rMAP=%d).",
                    lastCpProbShort * 100.0,
                    MIN_CP_PROB * 100.0,
                    lastMapRun
                )
                "LOW_HAWKES_CLUSTER" -> String.format(
                    Locale.US,
                    "Intensitas lompatan Hawkes rendah (λ=%.2f < %.2f); pasar relatif tenang.",
                    lambdaTotal,
                    MIN_HAWKES_LAMBDA
                )
                "COST_GATE" -> String.format(
                    Locale.US,
                    "R:R bersih setelah biaya terlalu tipis (%.2fR < %.2fR).",
                    netRr,
                    MIN_NET_RR
                )
                else -> String.format(
                    Locale.US,
                    "Asimetri GK skew %+.2f & arah Hawkes %+.2f belum searah (net jump %+d).",
                    skew,
                    hawkesDirRatio,
                    dirSum
                )
            }

            return BocpdHawkesSignal(
                signalId = "$ENGINE_ID-${candle.timestampMs}-${if (finalActionable) dirCandidate.name else "W"}",
                timestampMs = candle.timestampMs,
                direction = if (finalActionable) dirCandidate else ApexDirection.NEUTRAL,
                convictionPct = conviction,
                entryPrice = if (finalActionable) entry else 0.0,
                stopLoss = if (finalActionable) sl else 0.0,
                tp1Price = if (finalActionable) tp1 else 0.0,
                tp2Price = if (finalActionable) tp2 else 0.0,
                riskUsd = if (finalActionable) slDist else 0.0,
                grossRr = if (finalActionable) grossRr else 0.0,
                netRr = netRr,
                changePointProb = lastCpProbShort,
                latestBarCpProb = lastBarCpProb,
                mapRunLength = lastMapRun,
                hawkesLambda = lambdaTotal,
                hawkesBuyLambda = lambdaBuy,
                hawkesSellLambda = lambdaSell,
                hawkesDirRatio = hawkesDirRatio,
                recentJumpCount = recentJumps,
                isIsolatedSpike = isIsolatedSpike,
                semivarianceSkew = skew,
                gkVolPct = gkVolPct,
                isActionable = finalActionable,
                gateReason = finalGate,
                rationale = rationale
            )
        }
    }

    /**
     * Strictly causal evaluation at the latest bar of [candles].
     */
    fun evaluateLatest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): BocpdHawkesSignal {
        if (candles.isEmpty()) return BocpdHawkesSignal()
        val sorted = sanitizeChallengerCandles(candles)
        if (sorted.isEmpty()) {
            return BocpdHawkesSignal(gateReason = "INVALID_DATA", rationale = "Data candle tidak valid.")
        }
        val state = CausalState()
        for (c in sorted) {
            state.step(c)
        }
        return state.evaluateSnapshot(sorted.last(), spreadUsd, slippageUsd, commissionPerOzUsd)
    }

    /**
     * Strictly causal evaluation at a specific historical index [index] using only bars `0..index`.
     * Useful for testing zero look-ahead bias.
     */
    fun evaluateAt(
        candles: List<Candle>,
        index: Int,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): BocpdHawkesSignal {
        if (candles.isEmpty() || index < 0) return BocpdHawkesSignal()
        val end = min(index, candles.lastIndex)
        return evaluateLatest(candles.subList(0, end + 1), spreadUsd, slippageUsd, commissionPerOzUsd)
    }

    /**
     * Strictly causal walk-forward backtest on closed OHLC bars.
     * - Signal computed on closed bar `i` using strictly `0..i`.
     * - Filled conservatively at bar `i+1` open.
     * - Conservative SL-first tie-break when both SL and TP1 touch within the same bar.
     * - Deducts [costMultiplier] * (spreadUsd + slippageUsd + commissionPerOzUsd) round-trip cost.
     */
    fun runBacktest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        costMultiplier: Double = 1.0,
        timeframeLabel: String = "H1",
        timeStopBars: Int = DEFAULT_TIME_STOP_BARS,
        dailySwapUsdPerOz: Double = 0.08,
        gapThresholdMs: Long = 6L * 3_600_000L
    ): BocpdHawkesBacktestStats {
        val valid = sanitizeChallengerCandles(candles)
        val safeMult = if (costMultiplier.isFinite() && costMultiplier >= 0.0) costMultiplier else 1.0
        val effSpread = (if (spreadUsd.isFinite() && spreadUsd >= 0.0) spreadUsd else 0.25) * safeMult
        val effSlip = (if (slippageUsd.isFinite() && slippageUsd >= 0.0) slippageUsd else 0.20) * safeMult
        val effComm = (if (commissionPerOzUsd.isFinite() && commissionPerOzUsd >= 0.0) commissionPerOzUsd else 0.07) * safeMult
        val safeDailySwap = if (dailySwapUsdPerOz.isFinite() && dailySwapUsdPerOz >= 0.0) dailySwapUsdPerOz else 0.08
        val baseExtraCost = effSlip + effComm

        if (valid.size <= MIN_WARMUP_BARS + 2) {
            return BocpdHawkesBacktestStats(
                costMultiplier = safeMult,
                timeframeLabel = timeframeLabel,
                barsEvaluated = valid.size
            )
        }

        val state = CausalState()
        var wins = 0
        var losses = 0
        var timeStops = 0
        var spikesFiltered = 0
        var grossWinR = 0.0
        var grossLossR = 0.0
        var equityR = 0.0
        var peakR = 0.0
        var maxDdR = 0.0

        var inPos = false
        var posDir = ApexDirection.NEUTRAL
        var posEntry = 0.0
        var posSl = 0.0
        var posTp = 0.0
        var posRisk = 0.0
        var posOpenIdx = 0
        var lastSwapTsMs = 0L
        var posSwapDays = 0

        for (i in valid.indices) {
            val bar = valid[i]
            val barSpread = if (MarketSessionClock.isNyRolloverBlackout(bar.timestampMs)) effSpread * 2.5 else effSpread
            val halfSpread = barSpread * 0.5

            if (inPos) {
                val isBuy = posDir == ApexDirection.BUY
                val prevBar = valid[i - 1]
                val gapDetected = gapThresholdMs > 0L && (bar.timestampMs - prevBar.timestampMs) > gapThresholdMs
                if (gapDetected) {
                    val exitFill = if (isBuy) prevBar.close - halfSpread else prevBar.close + halfSpread
                    val rawPnl = if (isBuy) exitFill - posEntry else posEntry - exitFill
                    val closedR = (rawPnl - (baseExtraCost + posSwapDays * safeDailySwap)) / posRisk
                    if (closedR.isFinite()) {
                        equityR += closedR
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
                    val totalCost = baseExtraCost + posSwapDays * safeDailySwap

                    var closedR: Double? = null
                    when {
                        // Conservative SL-first tie-break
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
                        if (closedR > 0.0) grossWinR += closedR else grossLossR += abs(closedR)
                        if (equityR > peakR) peakR = equityR
                        val dd = peakR - equityR
                        if (dd > maxDdR) maxDdR = dd
                        inPos = false
                    }
                }
            }

            state.step(bar)

            if (!inPos && i >= MIN_WARMUP_BARS && i < valid.lastIndex) {
                val sig = state.evaluateSnapshot(bar, barSpread, effSlip, effComm)
                if (sig.gateReason == "ISOLATED_SPIKE") spikesFiltered++
                if (sig.isActionable && sig.riskUsd >= MIN_RISK_USD) {
                    val nextBar = valid[i + 1]
                    val nextSpread = if (MarketSessionClock.isNyRolloverBlackout(nextBar.timestampMs)) effSpread * 2.5 else effSpread
                    val entryHalf = nextSpread * 0.5
                    val isBuy = sig.direction == ApexDirection.BUY
                    val nextFill = if (isBuy) nextBar.open + entryHalf else nextBar.open - entryHalf
                    val newSl = if (isBuy) nextFill - sig.riskUsd else nextFill + sig.riskUsd
                    val newTp = if (isBuy) nextFill + sig.riskUsd * TP1_RR else nextFill - sig.riskUsd * TP1_RR
                    if (nextFill > 0.0 && newSl > 0.0 && newTp > 0.0) {
                        inPos = true
                        posDir = sig.direction
                        posEntry = nextFill
                        posSl = newSl
                        posTp = newTp
                        posRisk = sig.riskUsd
                        posOpenIdx = i + 1
                        lastSwapTsMs = nextBar.timestampMs
                        posSwapDays = 0
                    }
                }
            }
        }

        val totalTrades = wins + losses + timeStops
        val decisive = wins + losses
        val wr = if (decisive > 0) (wins.toDouble() / decisive.toDouble()) * 100.0 else 0.0
        val pf = when {
            grossLossR > EPS -> (grossWinR / grossLossR).coerceAtMost(99.9)
            grossWinR > 0.0 -> 99.9
            else -> 0.0
        }
        val expR = if (totalTrades > 0) equityR / totalTrades.toDouble() else 0.0

        return BocpdHawkesBacktestStats(
            costMultiplier = safeMult,
            timeframeLabel = timeframeLabel,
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
            spikesFiltered = spikesFiltered
        )
    }

    /**
     * Exact conjugate Student-t PDF for BOCPD predictive likelihood:
     * St(x | mean, df, scaleSq).
     */
    private fun studentTPdf(x: Double, mean: Double, df: Double, scaleSq: Double): Double {
        if (!x.isFinite() || !mean.isFinite() || !df.isFinite() || !scaleSq.isFinite() || df <= 0.0 || scaleSq <= EPS) {
            return 1e-12
        }
        val zSq = ((x - mean) * (x - mean)) / (df * scaleSq)
        val logCoef = logGamma((df + 1.0) * 0.5) - logGamma(df * 0.5) - 0.5 * ln(Math.PI * df * scaleSq)
        val logBody = -((df + 1.0) * 0.5) * ln(1.0 + zSq)
        return exp((logCoef + logBody).coerceIn(-60.0, 20.0)).coerceAtLeast(1e-18)
    }

    /**
     * Lanczos approximation for ln(Gamma(z)) so BOCPD stays 100% pure-Kotlin with zero deps.
     */
    private fun logGamma(z: Double): Double {
        val g = 7.0
        val p = doubleArrayOf(
            0.99999999999980993,
            676.5203681218851,
            -1259.1392167224028,
            771.32342877765313,
            -176.61502916214059,
            12.507343278686905,
            -0.13857109526572012,
            9.9843695780195716e-6,
            1.5056327351493116e-7
        )
        if (z < 0.5) {
            return ln(Math.PI / kotlin.math.sin(Math.PI * z)) - logGamma(1.0 - z)
        }
        val zz = z - 1.0
        var x = p[0]
        for (i in 1 until p.size) {
            x += p[i] / (zz + i.toDouble())
        }
        val t = zz + g + 0.5
        return 0.5 * ln(2.0 * Math.PI) + (zz + 0.5) * ln(t) - t + ln(x)
    }

    private fun isValidCandle(c: Candle): Boolean =
        c.open.isFinite() && c.high.isFinite() && c.low.isFinite() && c.close.isFinite() &&
            c.open > 0.0 && c.high > 0.0 && c.low > 0.0 && c.close > 0.0 &&
            c.high >= c.low

    private fun <T> pushBounded(deque: ArrayDeque<T>, value: T, maxSize: Int) {
        deque.addLast(value)
        while (deque.size > maxSize) deque.removeFirst()
    }
}
