package com.example.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * MARKOV-T: Discrete 3-State Empirical Markov Chain Transition Edge with Laplace smoothing.
 * Orthogonal rival to CHRONO-F (replaces clock-session/ORB rules with conditional return transitions).
 */
object MarkovChainEngine {
    const val ENGINE_ID = "MARKOV"
    const val ENGINE_NAME = "MARKOV-T"
    const val FAMILY_TAG = "Rantai Markov · Laplace"
    const val MIN_WARMUP_BARS = 80

    private const val TRAIN_WINDOW = 72
    private const val MIN_SMOOTHED_PROB = 0.54
    private const val LAPLACE_ALPHA = 1.0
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
        val sigma = priorReturnSigma(valid, idx - 1, 24)
        val flatBand = sigma * 0.25

        // Build strictly causal empirical 1-step transition matrix over states: 0=DOWN, 1=FLAT, 2=UP
        val start = idx - TRAIN_WINDOW
        val states = IntArray(TRAIN_WINDOW + 1) { k ->
            val i = start + k
            val r = ln(valid[i].close / valid[i - 1].close)
            when {
                r > flatBand -> 2
                r < -flatBand -> 0
                else -> 1
            }
        }
        val counts = Array(3) { DoubleArray(3) { LAPLACE_ALPHA } }
        for (k in 0 until states.lastIndex) {
            counts[states[k]][states[k + 1]] += 1.0
        }
        val currState = states.last()
        val row = counts[currState]
        val rowSum = row.sum()
        val pDown = row[0] / rowSum
        val pUp = row[2] / rowSum

        val direction = when {
            pUp >= MIN_SMOOTHED_PROB && pUp > pDown + 0.16 -> ApexDirection.BUY
            pDown >= MIN_SMOOTHED_PROB && pDown > pUp + 0.16 -> ApexDirection.SELL
            else -> ApexDirection.NEUTRAL
        }

        val slDist = max(max(candle.close * MIN_STOP_FLOOR_PCT, candle.close * sigma * 2.0), MIN_RISK_USD)
        val domP = max(pUp, pDown)
        val stateName = when (currState) {
            2 -> "UP"
            0 -> "DOWN"
            else -> "FLAT"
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
            primaryLabel = "P(↑/↓|$stateName)",
            primaryValue = String.format(Locale.US, "%.0f/%.0f%%", pUp * 100.0, pDown * 100.0),
            secondaryLabel = "STATE",
            secondaryValue = stateName,
            conviction = if (direction != ApexDirection.NEUTRAL) (domP * 92.0).toInt().coerceIn(55, 90) else (domP * 60.0).toInt().coerceIn(12, 48),
            failGateReason = "NO_TRANSITION_EDGE",
            okRationale = String.format(Locale.US, "Peluang transisi Markov %s dari %s: %.0f%%.", direction.label, stateName, domP * 100.0),
            waitRationale = String.format(Locale.US, "Transisi dari %s netral (↑%.0f%% / ↓%.0f%%).", stateName, pUp * 100.0, pDown * 100.0)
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
 * THEIL-S: Non-parametric Theil-Sen median slope + Kendall's Tau rank monotonicity.
 * Orthogonal rival to RELVAL-G (robust outlier-immune rank trend without Gaussian assumptions).
 */
object TheilSenEngine {
    const val ENGINE_ID = "THEILS"
    const val ENGINE_NAME = "THEIL-S"
    const val FAMILY_TAG = "Theil-Sen · Kendall τ"
    const val MIN_WARMUP_BARS = 60

    private const val WINDOW = 20
    private const val MIN_KENDALL_TAU = 0.48
    private const val MIN_NORM_SLOPE = 0.14
    private const val MIN_RISK_USD = 2.0
    private const val MIN_STOP_FLOOR_PCT = 0.0018
    private const val TP1_RR = 2.0
    private const val TP2_RR = 3.2
    private const val MIN_NET_RR = 1.25
    private const val TIME_STOP_BARS = 32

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
        val sigma = priorReturnSigma(valid, idx, 24)

        val start = idx - WINDOW + 1
        val ys = DoubleArray(WINDOW) { k -> ln(valid[start + k].close) }
        val (medianSlope, tau) = computeTheilSenAndTau(ys)
        val normSlope = if (sigma > 1e-8) medianSlope / sigma else 0.0

        val direction = when {
            tau >= MIN_KENDALL_TAU && normSlope >= MIN_NORM_SLOPE -> ApexDirection.BUY
            tau <= -MIN_KENDALL_TAU && normSlope <= -MIN_NORM_SLOPE -> ApexDirection.SELL
            else -> ApexDirection.NEUTRAL
        }

        val slDist = max(max(candle.close * MIN_STOP_FLOOR_PCT, candle.close * sigma * 2.1), MIN_RISK_USD)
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
            primaryLabel = "KENDALL τ",
            primaryValue = String.format(Locale.US, "%+.2f", tau),
            secondaryLabel = "TS SLOPE",
            secondaryValue = String.format(Locale.US, "%+.2fσ", normSlope),
            conviction = if (direction != ApexDirection.NEUTRAL) (abs(tau) * 55.0 + 42.0).toInt().coerceIn(55, 92) else (abs(tau) * 55.0).toInt().coerceIn(8, 46),
            failGateReason = "LOW_MONOTONICITY",
            okRationale = String.format(Locale.US, "Tren monoton %s bebas-outlier: τ=%+.2f, slope %+.2fσ/bar.", direction.label, tau, normSlope),
            waitRationale = String.format(Locale.US, "Monotonisitas rendah (τ=%+.2f, slope %+.2fσ/bar).", tau, normSlope)
        )
    }

    internal fun computeTheilSenAndTau(ys: DoubleArray): Pair<Double, Double> {
        val n = ys.size
        val pairCount = n * (n - 1) / 2
        if (pairCount <= 0) return 0.0 to 0.0
        val slopes = DoubleArray(pairCount)
        var pos = 0
        var concordant = 0
        var discordant = 0
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val dy = ys[j] - ys[i]
                slopes[pos++] = dy / (j - i).toDouble()
                if (dy > 0.0) concordant++
                else if (dy < 0.0) discordant++
            }
        }
        slopes.sort()
        val medianSlope = if (pairCount % 2 == 1) {
            slopes[pairCount / 2]
        } else {
            (slopes[pairCount / 2 - 1] + slopes[pairCount / 2]) * 0.5
        }
        val tau = (concordant - discordant).toDouble() / pairCount.toDouble()
        return medianSlope to tau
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
 * PERM-E: Bandt-Pompe Permutation Entropy (order m=3, 6 ordinal motifs) +
 * directional motif asymmetry (rising 012 vs falling 210).
 * Orthogonal rival to ENTROPY-K (ordinal permutation complexity vs Shannon bin/Kalman).
 */
object PermEntropyEngine {
    const val ENGINE_ID = "PERME"
    const val ENGINE_NAME = "PERM-E"
    const val FAMILY_TAG = "Bandt-Pompe · Ordinal"
    const val MIN_WARMUP_BARS = 60

    private const val WINDOW = 36
    private const val MAX_STRUCTURED_PE = 0.86
    private const val MIN_MOTIF_ASYM = 0.22
    private const val MIN_RISK_USD = 2.0
    private const val MIN_STOP_FLOOR_PCT = 0.0018
    private const val TP1_RR = 2.0
    private const val TP2_RR = 3.2
    private const val MIN_NET_RR = 1.25
    private const val TIME_STOP_BARS = 28
    private val LN_6 = ln(6.0)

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
        val sigma = priorReturnSigma(valid, idx, 24)

        val start = idx - WINDOW + 1
        val closes = DoubleArray(WINDOW) { k -> valid[start + k].close }
        val (peNorm, asym) = computePermutationEntropy(closes)

        val direction = when {
            peNorm <= MAX_STRUCTURED_PE && asym >= MIN_MOTIF_ASYM -> ApexDirection.BUY
            peNorm <= MAX_STRUCTURED_PE && asym <= -MIN_MOTIF_ASYM -> ApexDirection.SELL
            else -> ApexDirection.NEUTRAL
        }

        val slDist = max(max(candle.close * MIN_STOP_FLOOR_PCT, candle.close * sigma * 2.1), MIN_RISK_USD)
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
            primaryLabel = "PERM ENT",
            primaryValue = String.format(Locale.US, "%.2f", peNorm),
            secondaryLabel = "MOTIF ASYM",
            secondaryValue = String.format(Locale.US, "%+.2f", asym),
            conviction = if (direction != ApexDirection.NEUTRAL) (((1.0 - peNorm) * 60.0 + abs(asym) * 40.0) + 32.0).toInt().coerceIn(55, 92) else ((1.0 - peNorm) * 60.0).toInt().coerceIn(8, 46),
            failGateReason = if (peNorm > MAX_STRUCTURED_PE) "HIGH_CHAOS" else "BALANCED_MOTIF",
            okRationale = String.format(Locale.US, "Pola ordinal terstruktur %s: PE=%.2f, asimetri motif %+.2f.", direction.label, peNorm, asym),
            waitRationale = if (peNorm > MAX_STRUCTURED_PE) {
                String.format(Locale.US, "Pasar terlalu acak/chaotic (PE=%.2f > %.2f).", peNorm, MAX_STRUCTURED_PE)
            } else {
                String.format(Locale.US, "Asimetri motif ordinal belum kuat (PE=%.2f, asym %+.2f).", peNorm, asym)
            }
        )
    }

    /**
     * Exact Bandt-Pompe order-3 permutation entropy normalized to [0, 1]
     * plus motif asymmetry = (count(strictly rising 012) - count(strictly falling 210)) / total.
     */
    internal fun computePermutationEntropy(closes: DoubleArray): Pair<Double, Double> {
        val counts = IntArray(6)
        var total = 0
        for (i in 0..closes.size - 3) {
            val a = closes[i]
            val b = closes[i + 1]
            val c = closes[i + 2]
            // Skip tied triples so flat/constant prices never falsely map to rising motif 012
            if (!a.isFinite() || !b.isFinite() || !c.isFinite() || a == b || b == c || a == c) continue
            val pattern = when {
                a < b && b < c -> 0 // 012 strictly rising
                a < c && c < b -> 1 // 021
                b < a && a < c -> 2 // 102
                b < c && c < a -> 3 // 120
                c < a && a < b -> 4 // 201
                else -> 5           // 210 strictly falling
            }
            counts[pattern]++
            total++
        }
        if (total <= 0) return 1.0 to 0.0
        var h = 0.0
        for (cnt in counts) {
            if (cnt > 0) {
                val p = cnt.toDouble() / total.toDouble()
                h -= p * ln(p)
            }
        }
        val peNorm = (h / LN_6).coerceIn(0.0, 1.0)
        val asym = (counts[0] - counts[5]).toDouble() / total.toDouble()
        return peNorm to asym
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
