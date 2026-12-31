package com.example.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * VPIN-K: Bulk Volume Classification Order-Flow Toxicity (VPIN) +
 * Kyle's Lambda price-impact elasticity.
 *
 * Distinct from static order-block/volume-spike engines: measures persistent
 * directional informed-flow toxicity while filtering thin-book illiquid spikes
 * (abnormally high Kyle's λ on low volume).
 */
object VpinKyleEngine {
    const val ENGINE_ID = "VPINK"
    const val ENGINE_NAME = "VPIN-K"
    const val FAMILY_TAG = "Toksisitas · Kyle λ"
    const val MIN_WARMUP_BARS = 50

    private const val VPIN_WINDOW = 20
    private const val SIGMA_WINDOW = 30
    private const val MIN_VPIN_TOXICITY = 0.28
    private const val MIN_SIGNED_FLOW = 0.24
    private const val THIN_BOOK_LAMBDA_RATIO = 2.4
    private const val MIN_STOP_FLOOR_PCT = 0.0018
    private const val MIN_RISK_USD = 2.0
    private const val SL_SIGMA_MULT = 2.0
    private const val TP1_RR = 2.0
    private const val TP2_RR = 3.0
    private const val MIN_NET_RR = 1.25
    private const val DEFAULT_TIME_STOP_BARS = 28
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

        // Baseline bar-return volatility strictly from prior bars
        val sigStart = max(1, idx - SIGMA_WINDOW + 1)
        var rSqSum = 0.0
        var rCount = 0
        for (i in sigStart..idx) {
            val r = ln(valid[i].close / valid[i - 1].close)
            rSqSum += r * r
            rCount++
        }
        val retSigma = sqrt(max(rSqSum / rCount.coerceAtLeast(1), 1e-10))

        // Bulk Volume Classification (BVC) over rolling window
        val vStart = max(1, idx - VPIN_WINDOW + 1)
        var sumAbsImb = 0.0
        var sumSignedImb = 0.0
        var sumVol = 0.0
        var volCount = 0
        val lambdas = DoubleArray(idx - vStart + 1)

        // Use real volume only when majority of window has positive volume; otherwise clean OHLC range proxy
        val positiveVols = (vStart..idx).mapNotNull { valid[it].volume.takeIf { v -> v.isFinite() && v > 0.0 } }
        val useRealVolume = positiveVols.size >= ((idx - vStart + 1) * 0.7).toInt().coerceAtLeast(1)
        val medianRealVol = if (useRealVolume && positiveVols.isNotEmpty()) {
            val s = positiveVols.sorted()
            s[s.size / 2]
        } else 1.0
        for (i in vStart..idx) {
            val b = valid[i]
            val vol = if (useRealVolume) {
                if (b.volume.isFinite() && b.volume > 0.0) b.volume else medianRealVol * 0.25
            } else {
                max(abs(ln(b.high / b.low)) * 1000.0, 1.0)
            }
            val bodyRet = ln(b.close / b.open)
            val zBody = (bodyRet / retSigma).coerceIn(-6.0, 6.0)
            // Smooth logistic-normal CDF approximation for buy-volume probability
            val pBuy = 1.0 / (1.0 + exp(-1.702 * zBody))
            val imb = vol * (2.0 * pBuy - 1.0) // vBuy - vSell
            sumAbsImb += abs(imb)
            sumSignedImb += imb
            sumVol += vol
            lambdas[i - vStart] = abs(ln(b.close / valid[i - 1].close)) / max(abs(imb), 0.1)
            volCount++
        }

        val vpin = if (sumVol > EPS) (sumAbsImb / sumVol).coerceIn(0.0, 1.0) else 0.0
        val signedFlow = if (sumVol > EPS) (sumSignedImb / sumVol).coerceIn(-1.0, 1.0) else 0.0

        // Kyle's lambda spike ratio: latest bar price impact vs outlier-resistant prior MEDIAN
        val latestLambda = lambdas.lastOrNull() ?: 0.0
        val baseLambda = if (lambdas.size > 2) {
            val prior = lambdas.copyOfRange(0, lambdas.size - 1)
            prior.sort()
            val mid = prior.size / 2
            if (prior.size % 2 == 1) prior[mid] else (prior[mid - 1] + prior[mid]) * 0.5
        } else latestLambda
        val lambdaRatio = if (baseLambda > EPS) latestLambda / baseLambda else 1.0
        val isThinBook = lambdaRatio >= THIN_BOOK_LAMBDA_RATIO && vpin < 0.55

        val dirCandidate = when {
            vpin >= MIN_VPIN_TOXICITY && signedFlow >= MIN_SIGNED_FLOW -> ApexDirection.BUY
            vpin >= MIN_VPIN_TOXICITY && signedFlow <= -MIN_SIGNED_FLOW -> ApexDirection.SELL
            else -> ApexDirection.NEUTRAL
        }

        val entry = candle.close
        val slDist = max(max(entry * MIN_STOP_FLOOR_PCT, entry * retSigma * SL_SIGMA_MULT), MIN_RISK_USD)
        val tp1Dist = slDist * TP1_RR
        val tp2Dist = slDist * TP2_RR
        val isBuy = dirCandidate == ApexDirection.BUY
        val sl = if (dirCandidate == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry - slDist else entry + slDist
        val tp1 = if (dirCandidate == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry + tp1Dist else entry - tp1Dist
        val tp2 = if (dirCandidate == ApexDirection.NEUTRAL) 0.0 else if (isBuy) entry + tp2Dist else entry - tp2Dist
        val netRr = if (slDist + rtCost > EPS) ((tp1Dist - rtCost) / (slDist + rtCost)).coerceAtLeast(0.0) else 0.0

        val gateReason: String
        val actionable: Boolean
        when {
            isThinBook -> {
                gateReason = "THIN_BOOK_SPIKE"
                actionable = false
            }
            dirCandidate == ApexDirection.NEUTRAL -> {
                gateReason = "LOW_TOXICITY"
                actionable = false
            }
            netRr < MIN_NET_RR -> {
                gateReason = "COST_GATE"
                actionable = false
            }
            else -> {
                gateReason = "OK"
                actionable = true
            }
        }

        val conviction = if (actionable) {
            ((vpin * 0.55 + abs(signedFlow) * 0.45) * 45.0 + 52.0).toInt().coerceIn(55, 93)
        } else {
            ((vpin * 0.6 + abs(signedFlow) * 0.4) * 48.0).toInt().coerceIn(8, 48)
        }

        val rationale = when (gateReason) {
            "OK" -> String.format(Locale.US, "Aliran %s terkonfirmasi: VPIN=%.2f, imbalance %+.2f, λ=%.1f×, net %.2fR.", dirCandidate.label, vpin, signedFlow, lambdaRatio, netRr)
            "THIN_BOOK_SPIKE" -> String.format(Locale.US, "Dampak harga tipis (Kyle λ %.1f× rata-rata) — hindari lonjakan likuiditas tipis.", lambdaRatio)
            "COST_GATE" -> String.format(Locale.US, "R:R bersih setelah biaya terlalu tipis (%.2fR < %.2fR).", netRr, MIN_NET_RR)
            else -> String.format(Locale.US, "Toksisitas aliran masih rendah (VPIN=%.2f, flow %+.2f).", vpin, signedFlow)
        }

        return ChallengerSignal(
            engineId = ENGINE_ID,
            engineName = ENGINE_NAME,
            familyTag = FAMILY_TAG,
            timestampMs = candle.timestampMs,
            direction = if (actionable) dirCandidate else ApexDirection.NEUTRAL,
            convictionPct = conviction,
            entryPrice = if (actionable) entry else 0.0,
            stopLoss = if (actionable) sl else 0.0,
            tp1Price = if (actionable) tp1 else 0.0,
            tp2Price = if (actionable) tp2 else 0.0,
            riskUsd = if (actionable) slDist else 0.0,
            netRr = netRr,
            primaryMetricLabel = "VPIN / FLOW",
            primaryMetricValue = String.format(Locale.US, "%.2f / %+.2f", vpin, signedFlow),
            secondaryMetricLabel = "KYLE λ",
            secondaryMetricValue = String.format(Locale.US, "%.1f×", lambdaRatio),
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
}
