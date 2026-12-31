package com.example.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * EVT-GPD: Extreme Value Theory Peaks-Over-Threshold tail-exceedance breakout engine.
 * Orthogonal rival to STRAT-X (replaces swing BOS/CHoCH with empirical tail quantiles).
 */
object EvtGpdEngine {
    const val ENGINE_ID = "EVTGPD"
    const val ENGINE_NAME = "EVT-GPD"
    const val FAMILY_TAG = "Ekstrem · Tail POT"
    const val MIN_WARMUP_BARS = 80

    private const val TAIL_WINDOW = 60
    private const val EXCEED_QUANTILE = 0.90
    private const val MIN_EXCESS_RATIO = 1.15
    private const val MIN_RISK_USD = 2.0
    private const val MIN_STOP_FLOOR_PCT = 0.0018
    private const val TP1_RR = 2.0
    private const val TP2_RR = 3.0
    private const val MIN_NET_RR = 1.25
    private const val TIME_STOP_BARS = 28
    private const val EPS = 1e-12

    fun evaluateLatest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        val valid = sanitizeChallengerCandles(candles)
        if (valid.isEmpty()) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle tidak valid.")
        return evaluateAtValid(valid, valid.lastIndex, spreadUsd, slippageUsd, commissionPerOzUsd)
    }

    fun evaluateAt(
        candles: List<Candle>,
        index: Int,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        if (candles.isEmpty() || index < 0) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle kosong.")
        val valid = sanitizeChallengerCandles(candles.subList(0, min(index, candles.lastIndex) + 1))
        if (valid.isEmpty()) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle tidak valid.")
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
            return ChallengerSignal(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, candle.timestampMs, gateReason = "WARMUP", rationale = "Warmup $ENGINE_NAME (${idx + 1}/$MIN_WARMUP_BARS bar).")
        }
        val rtCost = safeRtCost(spreadUsd, slippageUsd, commissionPerOzUsd)

        // Strictly prior absolute returns for empirical threshold u (zero self-inclusion)
        val priorStart = idx - TAIL_WINDOW
        val absRets = DoubleArray(TAIL_WINDOW) { k ->
            val i = priorStart + k
            abs(ln(valid[i].close / valid[i - 1].close))
        }
        val sorted = absRets.sortedArray()
        val uIdx = ((sorted.size - 1) * EXCEED_QUANTILE).toInt().coerceIn(0, sorted.lastIndex)
        val u = max(sorted[uIdx], 1e-5)

        // Mean excess over threshold (simple empirical GPD scale estimator)
        var excessSum = 0.0
        var excessCnt = 0
        for (v in absRets) {
            if (v > u) {
                excessSum += (v - u)
                excessCnt++
            }
        }
        val meanExcess = if (excessCnt > 0) excessSum / excessCnt else u * 0.35

        // Latest return + close location confirmation (reject pure rejection wicks)
        val currRet = ln(candle.close / valid[idx - 1].close)
        val absCurr = abs(currRet)
        val excessRatio = if (u > EPS) absCurr / u else 0.0
        val range = max(candle.high - candle.low, 1e-6)
        val clv = ((candle.close - candle.low) / range).coerceIn(0.0, 1.0) // >0.65 strong bull close, <0.35 strong bear close

        // Only accept clean tail exceedance with strong closing body (not climax blow-off > 3.2x)
        val isExtreme = excessRatio >= MIN_EXCESS_RATIO && excessRatio <= 3.2
        val direction = when {
            isExtreme && currRet > 0.0 && clv >= 0.65 -> ApexDirection.BUY
            isExtreme && currRet < 0.0 && clv <= 0.35 -> ApexDirection.SELL
            else -> ApexDirection.NEUTRAL
        }

        val sigmaPrice = candle.close * max(u * 0.9 + meanExcess * 0.5, MIN_STOP_FLOOR_PCT)
        val slDist = max(max(candle.close * MIN_STOP_FLOOR_PCT, sigmaPrice * 1.4), MIN_RISK_USD)
        return buildChallengerSignal(
            engineId = ENGINE_ID,
            engineName = ENGINE_NAME,
            familyTag = FAMILY_TAG,
            candle = candle,
            direction = direction,
            slDist = slDist,
            tp1Rr = TP1_RR,
            tp2Rr = TP2_RR,
            rtCost = rtCost,
            minNetRr = MIN_NET_RR,
            primaryLabel = "TAIL/u90",
            primaryValue = String.format(Locale.US, "%.2f×", excessRatio),
            secondaryLabel = "CLV",
            secondaryValue = String.format(Locale.US, "%.0f%%", clv * 100.0),
            conviction = if (direction != ApexDirection.NEUTRAL) ((excessRatio / 2.2) * 35.0 + 55.0).toInt().coerceIn(55, 90) else (excessRatio * 30.0).toInt().coerceIn(10, 48),
            failGateReason = if (excessRatio > 3.2) "CLIMAX_EXHAUST" else "NO_TAIL_BREAK",
            okRationale = String.format(Locale.US, "Breakout ekor POT %s: |r|/u90=%.2f×, CLV %.0f%%.", direction.label, excessRatio, clv * 100.0),
            waitRationale = if (excessRatio > 3.2) {
                String.format(Locale.US, "Lonjakan ekstrem ditolak (%.2f× > 3.2×, risiko climax).", excessRatio)
            } else {
                String.format(Locale.US, "Belum ada exceedance ekor (|r|/u90=%.2f×, CLV %.0f%%).", excessRatio, clv * 100.0)
            }
        )
    }

    fun runBacktest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        costMultiplier: Double = 1.0
    ): ChallengerBacktestStats = runCausalChallengerBacktest(
        ENGINE_ID, ENGINE_NAME, FAMILY_TAG, candles, MIN_WARMUP_BARS,
        spreadUsd, slippageUsd, commissionPerOzUsd, costMultiplier, TP1_RR, TIME_STOP_BARS
    ) { valid, idx, sp, sl, cm -> evaluateAtValid(valid, idx, sp, sl, cm) }
}

/**
 * VAR-VR: Lo-MacKinlay Variance Ratio Test + Parkinson High-Low Range Compression.
 * Orthogonal rival to PULSE-V (replaces Bollinger squeeze/FVG with formal random-walk rejection).
 */
object VarianceRatioEngine {
    const val ENGINE_ID = "VARVR"
    const val ENGINE_NAME = "VAR-VR"
    const val FAMILY_TAG = "Variance Ratio · Parkin"
    const val MIN_WARMUP_BARS = 80

    private const val VR_WINDOW = 60
    private const val Q_LAG = 4
    private const val VR_TREND_MIN = 1.28
    private const val VR_MR_MAX = 0.72
    private const val MIN_RISK_USD = 2.0
    private const val MIN_STOP_FLOOR_PCT = 0.0018
    private const val TP1_RR = 2.0
    private const val TP2_RR = 3.0
    private const val MIN_NET_RR = 1.25
    private const val TIME_STOP_BARS = 30

    fun evaluateLatest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        val valid = sanitizeChallengerCandles(candles)
        if (valid.isEmpty()) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle tidak valid.")
        return evaluateAtValid(valid, valid.lastIndex, spreadUsd, slippageUsd, commissionPerOzUsd)
    }

    fun evaluateAt(
        candles: List<Candle>,
        index: Int,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        if (candles.isEmpty() || index < 0) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle kosong.")
        val valid = sanitizeChallengerCandles(candles.subList(0, min(index, candles.lastIndex) + 1))
        if (valid.isEmpty()) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle tidak valid.")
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
            return ChallengerSignal(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, candle.timestampMs, gateReason = "WARMUP", rationale = "Warmup $ENGINE_NAME (${idx + 1}/$MIN_WARMUP_BARS bar).")
        }
        val rtCost = safeRtCost(spreadUsd, slippageUsd, commissionPerOzUsd)

        val start = idx - VR_WINDOW + 1
        val vr = computeVarianceRatio(valid, start, idx, Q_LAG)
        val parkinShort = computeParkinsonSigma(valid, idx, 12)
        // Strictly prior bar baseline to eliminate current-bar self-inclusion in zQ denominator
        val parkinLongPrior = computeParkinsonSigma(valid, max(0, idx - 1), 48)
        val volRatio = if (parkinLongPrior > 1e-8) parkinShort / parkinLongPrior else 1.0

        val retQ = ln(candle.close / valid[idx - Q_LAG].close)
        val zQ = if (parkinLongPrior > 1e-8) retQ / (parkinLongPrior * sqrt(Q_LAG.toDouble())) else 0.0

        val direction = when {
            vr >= VR_TREND_MIN && abs(zQ) >= 0.70 -> if (retQ > 0.0) ApexDirection.BUY else ApexDirection.SELL
            vr <= VR_MR_MAX && abs(zQ) >= 1.25 -> if (retQ < 0.0) ApexDirection.BUY else ApexDirection.SELL
            else -> ApexDirection.NEUTRAL
        }

        val slDist = max(max(candle.close * MIN_STOP_FLOOR_PCT, candle.close * parkinShort * 2.1), MIN_RISK_USD)
        val mode = when {
            vr >= VR_TREND_MIN -> "Momentum VR"
            vr <= VR_MR_MAX -> "Reversi VR"
            else -> "Random walk"
        }
        return buildChallengerSignal(
            engineId = ENGINE_ID,
            engineName = ENGINE_NAME,
            familyTag = FAMILY_TAG,
            candle = candle,
            direction = direction,
            slDist = slDist,
            tp1Rr = TP1_RR,
            tp2Rr = TP2_RR,
            rtCost = rtCost,
            minNetRr = MIN_NET_RR,
            primaryLabel = "VR($Q_LAG)",
            primaryValue = String.format(Locale.US, "%.2f", vr),
            secondaryLabel = "PARKIN R",
            secondaryValue = String.format(Locale.US, "%.2f×", volRatio),
            conviction = if (direction != ApexDirection.NEUTRAL) (abs(vr - 1.0) * 65.0 + 52.0).toInt().coerceIn(55, 90) else (abs(vr - 1.0) * 55.0 + 14.0).toInt().coerceIn(10, 48),
            failGateReason = "RANDOM_WALK_VR",
            okRationale = String.format(Locale.US, "%s %s: VR(%d)=%.2f, z=%.2f, Parkin %.2f×.", mode, direction.label, Q_LAG, vr, zQ, volRatio),
            waitRationale = String.format(Locale.US, "%s (VR(%d)=%.2f, z=%.2f).", mode, Q_LAG, vr, zQ)
        )
    }

    internal fun computeVarianceRatio(valid: List<Candle>, start: Int, end: Int, q: Int): Double {
        val n1 = end - start
        if (n1 < q * 4) return 1.0
        val r1 = DoubleArray(n1) { k -> ln(valid[start + k + 1].close / valid[start + k].close) }
        val m1 = r1.average()
        var v1 = 0.0
        for (x in r1) v1 += (x - m1) * (x - m1)
        v1 /= (n1 - 1).coerceAtLeast(1)

        val nq = end - start - q + 1
        if (nq < 4 || v1 <= 1e-12) return 1.0
        val rq = DoubleArray(nq) { k -> ln(valid[start + k + q].close / valid[start + k].close) }
        val mq = rq.average()
        var vq = 0.0
        for (x in rq) vq += (x - mq) * (x - mq)
        vq /= (nq - 1).coerceAtLeast(1)
        return (vq / (q.toDouble() * v1)).coerceIn(0.1, 4.0)
    }

    private fun computeParkinsonSigma(valid: List<Candle>, endIdx: Int, window: Int): Double {
        val start = max(0, endIdx - window + 1)
        val n = endIdx - start + 1
        var sumSq = 0.0
        for (i in start..endIdx) {
            val hl = ln(max(valid[i].high, valid[i].low + 1e-6) / max(valid[i].low, 1e-6))
            sumSq += hl * hl
        }
        val coeff = 1.0 / (4.0 * ln(2.0) * n.coerceAtLeast(1))
        return sqrt(max(coeff * sumSq, 1e-10))
    }

    fun runBacktest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        costMultiplier: Double = 1.0
    ): ChallengerBacktestStats = runCausalChallengerBacktest(
        ENGINE_ID, ENGINE_NAME, FAMILY_TAG, candles, MIN_WARMUP_BARS,
        spreadUsd, slippageUsd, commissionPerOzUsd, costMultiplier, TP1_RR, TIME_STOP_BARS
    ) { valid, idx, sp, sl, cm -> evaluateAtValid(valid, idx, sp, sl, cm) }
}

/**
 * HMM-3: Causal 3-State Gaussian Hidden Markov Model forward filter.
 * States: 0 = Bear Drift, 1 = Calm / Range, 2 = Bull Drift.
 * Fixed honest priors (no target leakage or grid-search fitting).
 * Orthogonal rival to MACRO-X (endogenous latent state inference vs external macro feed).
 */
object HmmFilterEngine {
    const val ENGINE_ID = "HMM3"
    const val ENGINE_NAME = "HMM-3"
    const val FAMILY_TAG = "Hidden Markov · 3-State"
    const val MIN_WARMUP_BARS = 60

    private const val STATE_PROB_THRESHOLD = 0.62
    private const val MIN_RISK_USD = 2.0
    private const val MIN_STOP_FLOOR_PCT = 0.0018
    private const val TP1_RR = 2.0
    private const val TP2_RR = 3.2
    private const val MIN_NET_RR = 1.25
    private const val TIME_STOP_BARS = 32

    // Fixed symmetric transition matrix (honest persistence priors)
    private val TRANS = arrayOf(
        doubleArrayOf(0.86, 0.12, 0.02),
        doubleArrayOf(0.08, 0.84, 0.08),
        doubleArrayOf(0.02, 0.12, 0.86)
    )
    // Emission parameters in standardized return units z_t
    private val MEANS = doubleArrayOf(-0.85, 0.0, 0.85)
    private val STDS = doubleArrayOf(1.15, 0.65, 1.15)

    fun evaluateLatest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        val valid = sanitizeChallengerCandles(candles)
        if (valid.isEmpty()) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle tidak valid.")
        return evaluateAtValid(valid, valid.lastIndex, spreadUsd, slippageUsd, commissionPerOzUsd)
    }

    fun evaluateAt(
        candles: List<Candle>,
        index: Int,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        if (candles.isEmpty() || index < 0) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle kosong.")
        val valid = sanitizeChallengerCandles(candles.subList(0, min(index, candles.lastIndex) + 1))
        if (valid.isEmpty()) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle tidak valid.")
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
            return ChallengerSignal(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, candle.timestampMs, gateReason = "WARMUP", rationale = "Warmup $ENGINE_NAME (${idx + 1}/$MIN_WARMUP_BARS bar).")
        }
        val rtCost = safeRtCost(spreadUsd, slippageUsd, commissionPerOzUsd)

        // Causal rolling forward filter over last 60 bars using strictly prior sigma
        val start = max(25, idx - 59)
        var alpha = doubleArrayOf(0.20, 0.60, 0.20)
        var lastSigma = 0.002
        for (i in start..idx) {
            val sigma = priorReturnSigma(valid, i - 1, 24)
            lastSigma = sigma
            val z = (ln(valid[i].close / valid[i - 1].close) / sigma).coerceIn(-5.0, 5.0)
            val next = DoubleArray(3)
            var sum = 0.0
            for (s in 0..2) {
                var pred = 0.0
                for (prev in 0..2) pred += alpha[prev] * TRANS[prev][s]
                val like = gaussianPdf(z, MEANS[s], STDS[s])
                next[s] = pred * like
                sum += next[s]
            }
            if (sum > 1e-18 && sum.isFinite()) {
                for (s in 0..2) alpha[s] = next[s] / sum
            } else {
                alpha = doubleArrayOf(0.20, 0.60, 0.20)
            }
        }

        val pBear = alpha[0]
        val pCalm = alpha[1]
        val pBull = alpha[2]
        val direction = when {
            pBull >= STATE_PROB_THRESHOLD && pBull > pBear + 0.30 -> ApexDirection.BUY
            pBear >= STATE_PROB_THRESHOLD && pBear > pBull + 0.30 -> ApexDirection.SELL
            else -> ApexDirection.NEUTRAL
        }

        val slDist = max(max(candle.close * MIN_STOP_FLOOR_PCT, candle.close * lastSigma * 2.1), MIN_RISK_USD)
        val domP = max(pBull, pBear)
        return buildChallengerSignal(
            engineId = ENGINE_ID,
            engineName = ENGINE_NAME,
            familyTag = FAMILY_TAG,
            candle = candle,
            direction = direction,
            slDist = slDist,
            tp1Rr = TP1_RR,
            tp2Rr = TP2_RR,
            rtCost = rtCost,
            minNetRr = MIN_NET_RR,
            primaryLabel = "P(B/C/S)",
            primaryValue = String.format(Locale.US, "%.0f/%.0f/%.0f", pBull * 100.0, pCalm * 100.0, pBear * 100.0),
            secondaryLabel = "STATE",
            secondaryValue = when {
                pBull >= STATE_PROB_THRESHOLD -> "BULL"
                pBear >= STATE_PROB_THRESHOLD -> "BEAR"
                else -> "CALM"
            },
            conviction = if (direction != ApexDirection.NEUTRAL) (domP * 90.0).toInt().coerceIn(58, 92) else (domP * 55.0).toInt().coerceIn(10, 48),
            failGateReason = "STATE_UNCERTAIN",
            okRationale = String.format(Locale.US, "HMM mengunci state %s (P=%.0f%%, Calm=%.0f%%).", direction.label, domP * 100.0, pCalm * 100.0),
            waitRationale = String.format(Locale.US, "State laten belum dominan (Bull %.0f%% · Calm %.0f%% · Bear %.0f%%).", pBull * 100.0, pCalm * 100.0, pBear * 100.0)
        )
    }

    private fun gaussianPdf(x: Double, mu: Double, std: Double): Double {
        val d = (x - mu) / max(std, 1e-6)
        return exp(-0.5 * d * d) / max(std, 1e-6)
    }

    fun runBacktest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        costMultiplier: Double = 1.0
    ): ChallengerBacktestStats = runCausalChallengerBacktest(
        ENGINE_ID, ENGINE_NAME, FAMILY_TAG, candles, MIN_WARMUP_BARS,
        spreadUsd, slippageUsd, commissionPerOzUsd, costMultiplier, TP1_RR, TIME_STOP_BARS
    ) { valid, idx, sp, sl, cm -> evaluateAtValid(valid, idx, sp, sl, cm) }
}

/**
 * GOERTZEL-P: Causal Goertzel DFT dominant-cycle detector & phase turning-point engine.
 * Orthogonal rival to SPECTRA-Z (replaces CCI/pivots with single-bin frequency power & phase).
 */
object GoertzelCycleEngine {
    const val ENGINE_ID = "GOERTZ"
    const val ENGINE_NAME = "GOERTZEL-P"
    const val FAMILY_TAG = "DFT Siklus · Fase"
    const val MIN_WARMUP_BARS = 60

    private const val DFT_WINDOW = 48
    private val CANDIDATE_PERIODS = intArrayOf(12, 16, 24)
    private const val MIN_POWER_RATIO = 0.30
    private const val MIN_RISK_USD = 2.0
    private const val MIN_STOP_FLOOR_PCT = 0.0018
    private const val TP1_RR = 2.0
    private const val TP2_RR = 3.0
    private const val MIN_NET_RR = 1.25
    private const val TIME_STOP_BARS = 24

    fun evaluateLatest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        val valid = sanitizeChallengerCandles(candles)
        if (valid.isEmpty()) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle tidak valid.")
        return evaluateAtValid(valid, valid.lastIndex, spreadUsd, slippageUsd, commissionPerOzUsd)
    }

    fun evaluateAt(
        candles: List<Candle>,
        index: Int,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        if (candles.isEmpty() || index < 0) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle kosong.")
        val valid = sanitizeChallengerCandles(candles.subList(0, min(index, candles.lastIndex) + 1))
        if (valid.isEmpty()) return emptyChallenger(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, "INVALID_DATA", "Data candle tidak valid.")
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
            return ChallengerSignal(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, candle.timestampMs, gateReason = "WARMUP", rationale = "Warmup $ENGINE_NAME (${idx + 1}/$MIN_WARMUP_BARS bar).")
        }
        val rtCost = safeRtCost(spreadUsd, slippageUsd, commissionPerOzUsd)

        // Detrended log-price series on strictly causal window + Hann window to suppress spectral leakage
        val start = idx - DFT_WINDOW + 1
        val raw = DoubleArray(DFT_WINDOW) { k -> ln(valid[start + k].close) }
        val detrended = linearDetrend(raw)
        val windowed = DoubleArray(DFT_WINDOW) { n ->
            val w = 0.5 * (1.0 - cos((2.0 * Math.PI * n.toDouble()) / (DFT_WINDOW - 1).toDouble()))
            detrended[n] * w
        }
        var totalEnergy = 0.0
        for (x in windowed) totalEnergy += x * x
        totalEnergy = max(totalEnergy, 1e-12)

        var bestPeriod = CANDIDATE_PERIODS[0]
        var bestPower = 0.0
        var bestCos = 0.0
        var bestSin = 0.0
        for (period in CANDIDATE_PERIODS) {
            val omega = (2.0 * Math.PI) / period.toDouble()
            var re = 0.0
            var im = 0.0
            for (n in windowed.indices) {
                val angle = omega * n.toDouble()
                re += windowed[n] * cos(angle)
                im -= windowed[n] * sin(angle)
            }
            val power = (2.0 * (re * re + im * im)) / (DFT_WINDOW * totalEnergy)
            if (power > bestPower) {
                bestPower = power
                bestPeriod = period
                // Project instantaneous phase at the latest bar n = N - 1
                val lastAngle = omega * (DFT_WINDOW - 1).toDouble()
                val projRe = re * cos(lastAngle) - im * sin(lastAngle)
                val projIm = re * sin(lastAngle) + im * cos(lastAngle)
                val mag = max(sqrt(projRe * projRe + projIm * projIm), 1e-12)
                bestCos = projRe / mag
                bestSin = projIm / mag
            }
        }

        // For cos(ωn + φ), slope is -ω sin(θ):
        // Rising past trough (cos <= -0.60 & sin < -0.05) -> BUY; falling past peak (cos >= 0.60 & sin > 0.05) -> SELL
        val direction = when {
            bestPower >= MIN_POWER_RATIO && bestCos <= -0.60 && bestSin < -0.05 -> ApexDirection.BUY
            bestPower >= MIN_POWER_RATIO && bestCos >= 0.60 && bestSin > 0.05 -> ApexDirection.SELL
            else -> ApexDirection.NEUTRAL
        }

        val sigma = priorReturnSigma(valid, idx, 24)
        val slDist = max(max(candle.close * MIN_STOP_FLOOR_PCT, candle.close * sigma * 2.0), MIN_RISK_USD)
        return buildChallengerSignal(
            engineId = ENGINE_ID,
            engineName = ENGINE_NAME,
            familyTag = FAMILY_TAG,
            candle = candle,
            direction = direction,
            slDist = slDist,
            tp1Rr = TP1_RR,
            tp2Rr = TP2_RR,
            rtCost = rtCost,
            minNetRr = MIN_NET_RR,
            primaryLabel = "PWR / T",
            primaryValue = String.format(Locale.US, "%.0f%% · %db", bestPower * 100.0, bestPeriod),
            secondaryLabel = "PHASE cos",
            secondaryValue = String.format(Locale.US, "%+.2f", bestCos),
            conviction = if (direction != ApexDirection.NEUTRAL) (bestPower * 60.0 + 48.0).toInt().coerceIn(55, 89) else (bestPower * 55.0).toInt().coerceIn(10, 46),
            failGateReason = "WEAK_CYCLE",
            okRationale = String.format(Locale.US, "Titik balik siklus %db %s (power %.0f%%, cos %+.2f).", bestPeriod, direction.label, bestPower * 100.0, bestCos),
            waitRationale = String.format(Locale.US, "Siklus %db belum di titik balik tajam (power %.0f%%, cos %+.2f).", bestPeriod, bestPower * 100.0, bestCos)
        )
    }

    private fun linearDetrend(y: DoubleArray): DoubleArray {
        val n = y.size
        val xm = (n - 1) * 0.5
        val ym = y.average()
        var num = 0.0
        var den = 0.0
        for (i in 0 until n) {
            val dx = i - xm
            num += dx * (y[i] - ym)
            den += dx * dx
        }
        val slope = if (den > 1e-12) num / den else 0.0
        val intercept = ym - slope * xm
        return DoubleArray(n) { i -> y[i] - (intercept + slope * i) }
    }

    fun runBacktest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        costMultiplier: Double = 1.0
    ): ChallengerBacktestStats = runCausalChallengerBacktest(
        ENGINE_ID, ENGINE_NAME, FAMILY_TAG, candles, MIN_WARMUP_BARS,
        spreadUsd, slippageUsd, commissionPerOzUsd, costMultiplier, TP1_RR, TIME_STOP_BARS
    ) { valid, idx, sp, sl, cm -> evaluateAtValid(valid, idx, sp, sl, cm) }
}

internal fun safeRtCost(spreadUsd: Double, slippageUsd: Double, commissionPerOzUsd: Double): Double {
    val s = if (spreadUsd.isFinite() && spreadUsd >= 0.0) spreadUsd else 0.25
    val sl = if (slippageUsd.isFinite() && slippageUsd >= 0.0) slippageUsd else 0.20
    val c = if (commissionPerOzUsd.isFinite() && commissionPerOzUsd >= 0.0) commissionPerOzUsd else 0.07
    return s + sl + c
}

internal fun priorReturnSigma(valid: List<Candle>, endIdx: Int, window: Int): Double {
    val start = max(1, endIdx - window + 1)
    val rets = ArrayList<Double>(window)
    for (i in start..endIdx) {
        val dtMs = valid[i].timestampMs - valid[i - 1].timestampMs
        if (dtMs > 4L * 3_600_000L || dtMs <= 0L) continue
        if (valid[i].close <= 0.0 || valid[i - 1].close <= 0.0) continue
        val r = ln(valid[i].close / valid[i - 1].close)
        if (r.isFinite()) rets.add(r)
    }
    if (rets.isEmpty()) return sqrt(1e-6)
    if (rets.size < 5) {
        val rms = rets.sumOf { it * it } / rets.size.toDouble()
        return sqrt(max(rms, 1e-9))
    }
    // MAD-winsorize extreme news/spike candles at ±3.5σ so stops stay calibrated
    val sorted = rets.sorted()
    val med = if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) * 0.5
    val absDevs = rets.map { abs(it - med) }.sorted()
    val mad = (if (absDevs.size % 2 == 1) absDevs[absDevs.size / 2] else (absDevs[absDevs.size / 2 - 1] + absDevs[absDevs.size / 2]) * 0.5) * 1.4826
    val cap = max(mad * 3.5, 0.0005)
    var sumSq = 0.0
    for (r in rets) {
        val w = r.coerceIn(med - cap, med + cap)
        sumSq += w * w
    }
    return sqrt(max(sumSq / rets.size.toDouble(), 1e-9))
}

internal fun emptyChallenger(id: String, name: String, fam: String, reason: String, rationale: String) =
    ChallengerSignal(id, name, fam, gateReason = reason, rationale = rationale)

internal fun buildChallengerSignal(
    engineId: String,
    engineName: String,
    familyTag: String,
    candle: Candle,
    direction: ApexDirection,
    slDist: Double,
    tp1Rr: Double,
    tp2Rr: Double,
    rtCost: Double,
    minNetRr: Double,
    primaryLabel: String,
    primaryValue: String,
    secondaryLabel: String,
    secondaryValue: String,
    conviction: Int,
    failGateReason: String,
    okRationale: String,
    waitRationale: String
): ChallengerSignal {
    val entry = candle.close
    val safeCost = if (rtCost.isFinite() && rtCost >= 0.0) rtCost else 0.52
    if (!entry.isFinite() || entry <= 0.0 || !slDist.isFinite() || slDist <= 0.0) {
        return emptyChallenger(engineId, engineName, familyTag, "INVALID_DATA", "Harga atau jarak SL tidak valid.")
    }
    val tp1Dist = slDist * tp1Rr
    val tp2Dist = slDist * tp2Rr
    val isBuy = direction == ApexDirection.BUY
    val sl = if (direction == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry - slDist else entry + slDist
    val tp1 = if (direction == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry + tp1Dist else entry - tp1Dist
    val tp2 = if (direction == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry + tp2Dist else entry - tp2Dist
    val netRr = if (slDist + safeCost > 1e-12) ((tp1Dist - safeCost) / (slDist + safeCost)).coerceAtLeast(0.0) else 0.0
    val actionable = direction != ApexDirection.NEUTRAL && netRr >= minNetRr && sl > 0.0 && tp1 > 0.0
    val finalGate = when {
        direction == ApexDirection.NEUTRAL -> failGateReason
        netRr < minNetRr -> "COST_GATE"
        else -> "OK"
    }
    return ChallengerSignal(
        engineId = engineId,
        engineName = engineName,
        familyTag = familyTag,
        timestampMs = candle.timestampMs,
        direction = if (actionable) direction else ApexDirection.NEUTRAL,
        convictionPct = conviction,
        entryPrice = if (actionable) entry else 0.0,
        stopLoss = if (actionable) sl else 0.0,
        tp1Price = if (actionable) tp1 else 0.0,
        tp2Price = if (actionable) tp2 else 0.0,
        riskUsd = if (actionable) slDist else 0.0,
        netRr = netRr,
        primaryMetricLabel = primaryLabel,
        primaryMetricValue = primaryValue,
        secondaryMetricLabel = secondaryLabel,
        secondaryMetricValue = secondaryValue,
        isActionable = actionable,
        gateReason = finalGate,
        rationale = if (actionable) okRationale else if (finalGate == "COST_GATE") String.format(Locale.US, "R:R bersih terlalu tipis (%.2fR < %.2fR).", netRr, minNetRr) else waitRationale
    )
}
