package com.example.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * CUSUM-SPRT: Bidirectional Page's CUSUM Sequential Drift Detector standardized by
 * causal Yang-Zhang OHLC volatility (incorporates overnight jumps + intrabar range).
 *
 * Fires strictly when cumulative standardized drift exceeds threshold `h` (controlling
 * false-alarm rate) with zero fixed-window EMA/ADX/RSI lag.
 */
object CusumSprtEngine {
    const val ENGINE_ID = "CUSUM"
    const val ENGINE_NAME = "CUSUM-SPRT"
    const val FAMILY_TAG = "Sekuensial · Yang-Zhang"
    const val MIN_WARMUP_BARS = 50

    private const val YZ_WINDOW = 24
    private const val CUSUM_LOOKBACK = 40
    private const val ALLOWANCE_K = 0.35
    private const val THRESHOLD_H = 2.85
    private const val MIN_STOP_FLOOR_PCT = 0.0018
    private const val MIN_RISK_USD = 2.0
    private const val SL_YZ_MULT = 2.0
    private const val TP1_RR = 2.0
    private const val TP2_RR = 3.2
    private const val MIN_NET_RR = 1.25
    private const val DEFAULT_TIME_STOP_BARS = 30
    private const val EPS = 1e-12

    fun evaluateLatest(
        candles: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07
    ): ChallengerSignal {
        val valid = sanitizeChallengerCandles(candles)
        if (valid.isEmpty()) {
            return ChallengerSignal(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, gateReason = "INVALID_DATA", rationale = "Data candle tidak valid.")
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
        if (candles.isEmpty() || index < 0) {
            return ChallengerSignal(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, gateReason = "INVALID_DATA", rationale = "Data candle kosong.")
        }
        val end = min(index, candles.lastIndex)
        val valid = sanitizeChallengerCandles(candles.subList(0, end + 1))
        if (valid.isEmpty()) {
            return ChallengerSignal(ENGINE_ID, ENGINE_NAME, FAMILY_TAG, gateReason = "INVALID_DATA", rationale = "Data candle tidak valid.")
        }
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

        // Causal Yang-Zhang OHLC volatility on window ending at idx
        val yzSigma = computeYangZhangSigma(valid, idx, YZ_WINDOW)

        // Run Page's bidirectional CUSUM strictly across recent causal window using prior causal sigma (skipping weekend gaps)
        val start = max(1, idx - CUSUM_LOOKBACK + 1)
        val priorSigmas = DoubleArray(idx - start + 1) { k ->
            val i = start + k
            computeYangZhangSigma(valid, i - 1, YZ_WINDOW)
        }
        var sPos = 0.0
        var sNeg = 0.0
        var peakPos = 0.0
        var peakNeg = 0.0
        for (i in start..idx) {
            val dtMs = valid[i].timestampMs - valid[i - 1].timestampMs
            // Reset drift accumulation cleanly across weekend/holiday closures (>6h)
            if (dtMs > 6L * 3_600_000L) {
                sPos *= 0.25
                sNeg *= 0.25
                continue
            }
            val sigmaPrior = priorSigmas[i - start].coerceAtLeast(1e-6)
            val r = ln(valid[i].close / valid[i - 1].close)
            val z = (r / sigmaPrior).coerceIn(-5.0, 5.0)
            sPos = max(0.0, sPos + z - ALLOWANCE_K)
            sNeg = max(0.0, sNeg - z - ALLOWANCE_K)
            if (sPos > peakPos) peakPos = sPos
            if (sNeg > peakNeg) peakNeg = sNeg
        }

        val direction = when {
            sPos >= THRESHOLD_H && sPos > sNeg * 1.25 -> ApexDirection.BUY
            sNeg >= THRESHOLD_H && sNeg > sPos * 1.25 -> ApexDirection.SELL
            else -> ApexDirection.NEUTRAL
        }

        val entry = candle.close
        val slDist = max(max(entry * MIN_STOP_FLOOR_PCT, entry * yzSigma * SL_YZ_MULT), MIN_RISK_USD)
        val tp1Dist = slDist * TP1_RR
        val tp2Dist = slDist * TP2_RR
        val isBuy = direction == ApexDirection.BUY
        val sl = if (direction == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry - slDist else entry + slDist
        val tp1 = if (direction == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry + tp1Dist else entry - tp1Dist
        val tp2 = if (direction == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry + tp2Dist else entry - tp2Dist
        val netRr = if (slDist + rtCost > EPS) ((tp1Dist - rtCost) / (slDist + rtCost)).coerceAtLeast(0.0) else 0.0

        val actionable = direction != ApexDirection.NEUTRAL && netRr >= MIN_NET_RR
        val gateReason = when {
            direction == ApexDirection.NEUTRAL -> "BELOW_THRESHOLD"
            netRr < MIN_NET_RR -> "COST_GATE"
            else -> "OK"
        }

        val domS = max(sPos, sNeg)
        val conviction = if (actionable) {
            (((domS - THRESHOLD_H) / 3.0).coerceIn(0.0, 1.0) * 35.0 + 58.0).toInt().coerceIn(58, 93)
        } else {
            ((domS / THRESHOLD_H).coerceIn(0.0, 1.0) * 48.0).toInt().coerceIn(8, 48)
        }

        val yzPct = yzSigma * 100.0
        val rationale = when (gateReason) {
            "OK" -> String.format(Locale.US, "Drift %s menembus ambang CUSUM (S+=%.2f, S-=%.2f, h=%.2f, net %.2fR).", direction.label, sPos, sNeg, THRESHOLD_H, netRr)
            "COST_GATE" -> String.format(Locale.US, "Sinyal tertahan biaya (net %.2fR < %.2fR).", netRr, MIN_NET_RR)
            else -> String.format(Locale.US, "Akumulasi drift belum melewati ambang (S+=%.2f, S-=%.2f < %.2f).", sPos, sNeg, THRESHOLD_H)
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
            primaryMetricLabel = "CUSUM S+/S-",
            primaryMetricValue = String.format(Locale.US, "%.1f/%.1f", sPos, sNeg),
            secondaryMetricLabel = "YZ VOL",
            secondaryMetricValue = String.format(Locale.US, "%.2f%%", yzPct),
            isActionable = actionable,
            gateReason = gateReason,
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
     * Yang-Zhang OHLC volatility estimator combining overnight gap variance,
     * open-to-close variance, and Rogers-Satchell intrabar variance.
     */
    internal fun computeYangZhangSigma(valid: List<Candle>, endIdx: Int, window: Int): Double {
        val start = max(1, endIdx - window + 1)
        val n = endIdx - start + 1
        if (n < 4) {
            val b = valid[endIdx]
            return max(ln(max(b.high, b.low + 1e-6) / max(b.low, 1e-6)) * 0.6, 1e-4)
        }
        val oVals = DoubleArray(n)
        val cVals = DoubleArray(n)
        var rsSum = 0.0
        for (k in 0 until n) {
            val i = start + k
            val b = valid[i]
            val prevClose = valid[i - 1].close
            oVals[k] = ln(b.open / prevClose)
            cVals[k] = ln(b.close / b.open)
            val ho = ln(max(b.high, b.open) / b.open)
            val hc = ln(max(b.high, b.close) / b.close)
            val lo = ln(max(b.low, 1e-6) / b.open)
            val lc = ln(max(b.low, 1e-6) / b.close)
            rsSum += max(0.0, ho * hc + lo * lc)
        }
        val oMean = oVals.average()
        val cMean = cVals.average()
        var oVar = 0.0
        var cVar = 0.0
        for (k in 0 until n) {
            val dO = oVals[k] - oMean
            val dC = cVals[k] - cMean
            oVar += dO * dO
            cVar += dC * dC
        }
        val denom = (n - 1).toDouble()
        oVar /= denom
        cVar /= denom
        val rsVar = rsSum / n.toDouble()
        val kYz = 0.34 / (1.34 + (n + 1.0) / (n - 1.0).coerceAtLeast(1.0))
        val yzVar = max(1e-10, oVar + kYz * cVar + (1.0 - kYz) * rsVar)
        return sqrt(yzVar)
    }
}
