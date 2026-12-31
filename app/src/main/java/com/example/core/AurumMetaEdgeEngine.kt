package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class MetaEdgeVerdict(val label: String, val shortLabel: String) {
    STRONG_BUY("STRONG BUY · META", "S-BUY"),
    BUY_SETUP("BUY SETUP · META", "BUY"),
    WAIT_COIL("WAIT · KOMPRESI", "COIL"),
    WAIT_NEUTRAL("WAIT · NETRAL", "WAIT"),
    WAIT_CONFLICT("WAIT · KONFLIK", "KONFLIK"),
    BLOCKED_COST("BLOKIR · BIAYA", "BIAYA"),
    BLOCKED_SESSION("BLOKIR · SESI", "SESI"),
    BLOCKED_SAFETY("BLOKIR · RISIKO", "RISIKO"),
    SELL_SETUP("SELL SETUP · META", "SELL"),
    STRONG_SELL("STRONG SELL · META", "S-SELL")
}

enum class MetaVolRegime(val label: String) {
    COIL("KOMPRESI (COIL)"),
    NORMAL("NORMAL"),
    EXPANSION("EKSPANSI"),
    CLIMAX("KLIMAKS EKSTREM")
}

@Immutable
data class AurumMetaSignal(
    val timestampMs: Long = 0L,
    val ready: Boolean = false,
    val barsUsed: Int = 0,
    val verdict: MetaEdgeVerdict = MetaEdgeVerdict.WAIT_NEUTRAL,
    val direction: ApexDirection = ApexDirection.NEUTRAL,
    val edgeScore: Int = 0,
    val confidencePct: Int = 0,
    val efficiencyAxis: Int = 0,
    val liquidityAxis: Int = 0,
    val frictionAxis: Int = 0,
    val coherenceAxis: Int = 0,
    val volRegime: MetaVolRegime = MetaVolRegime.NORMAL,
    val volRatio: Double = 1.0,
    val varianceRatio4: Double = 1.0,
    val atrRobustUsd: Double = 0.0,
    val entryPrice: Double = 0.0,
    val stopLoss: Double = 0.0,
    val tp1Price: Double = 0.0,
    val tp2Price: Double = 0.0,
    val riskUsd: Double = 0.0,
    val netRr1x: Double = 0.0,
    val netRr2x: Double = 0.0,
    val costToSl1xPct: Double = 0.0,
    val costToSl2xPct: Double = 0.0,
    val breakevenWr1xPct: Double = 0.0,
    val breakevenWr2xPct: Double = 0.0,
    val quarterKellyPct: Double = 0.0,
    val recommendedRiskPct: Double = 0.0,
    val alignedFamilies: Int = 0,
    val totalFamilies: Int = 6,
    val rationale: String = "Menunggu warmup H1 untuk analisis Meta-Edge 4-Sumbu.",
    val invalidationNote: String = "—"
) {
    val isActionable: Boolean
        get() = ready && (
            verdict == MetaEdgeVerdict.STRONG_BUY ||
                verdict == MetaEdgeVerdict.BUY_SETUP ||
                verdict == MetaEdgeVerdict.STRONG_SELL ||
                verdict == MetaEdgeVerdict.SELL_SETUP
            )

    fun formattedInvalidationNote(brokerOffsetUsd: Double = 0.0): String {
        val off = if (brokerOffsetUsd.isFinite()) brokerOffsetUsd.coerceIn(-5.0, 5.0) else 0.0
        if (!isActionable || stopLoss <= 0.0) return invalidationNote
        val calSl = stopLoss + off
        return when (direction) {
            ApexDirection.BUY -> String.format(Locale.US, "Tutup H1 di bawah %.2f atau VR4 turun < 0.80", calSl)
            ApexDirection.SELL -> String.format(Locale.US, "Tutup H1 di atas %.2f atau VR4 turun < 0.80", calSl)
            ApexDirection.NEUTRAL -> invalidationNote
        }
    }

    fun formatTradeBlueprint(brokerOffsetUsd: Double = 0.0): String {
        val off = if (brokerOffsetUsd.isFinite()) brokerOffsetUsd.coerceIn(-5.0, 5.0) else 0.0
        if (!isActionable) {
            return "GoldNote XAU · AURA-XAU Meta-Edge\nStatus: ${verdict.label}\nEdge: ${if (edgeScore >= 0) "+" else ""}$edgeScore | Conf: $confidencePct%\nAlasan: $rationale"
        }
        return buildString {
            appendLine("GoldNote XAU · AURA-XAU Meta-Edge (${verdict.label})")
            appendLine(String.format(Locale.US, "Arah  : %s | Edge %+d | Conf %d%% | Rezim %s", direction.label, edgeScore, confidencePct, volRegime.label))
            appendLine(String.format(Locale.US, "Entry : %.2f", entryPrice + off))
            appendLine(String.format(Locale.US, "SL    : %.2f (-$%.2f)", stopLoss + off, riskUsd))
            appendLine(String.format(Locale.US, "TP1   : %.2f (Net %.2fR / 2× %.2fR)", tp1Price + off, netRr1x, netRr2x))
            appendLine(String.format(Locale.US, "TP2   : %.2f", tp2Price + off))
            appendLine(String.format(Locale.US, "Risk  : %.2f%% (¼-Kelly %.2f%%) · BE WR %.0f%% / %.0f%% (2×)", recommendedRiskPct, quarterKellyPct, breakevenWr1xPct, breakevenWr2xPct))
            appendLine("Batal : ${formattedInvalidationNote(off)}")
            if (abs(off) >= 0.01) {
                append(String.format(Locale.US, "Broker: %+.2f USD (terkalibrasi)", off))
            }
        }.trim()
    }
}

/**
 * Original 4-Axis Institutional Gold Meta-Signal Engine (AURA-XAU Meta-Core).
 * Strictly causal (zero lookahead), robust to single-bar spikes via MAD + Garman-Klass estimators,
 * and self-calibrated to realistic 1×/2× friction and cross-family consensus coherence.
 */
object AurumMetaEdgeEngine {
    const val MIN_WARMUP_BARS = 64
    private const val TP1_RR = 1.9
    private const val TP2_RR = 2.9
    private const val MIN_STOP_FLOOR_PCT = 0.0024
    private const val MIN_RISK_USD = 3.0
    private const val MAX_COST_TO_SL_1X = 0.14
    private const val MAX_COST_TO_SL_2X = 0.24
    private const val EPS = 1e-12
    private const val GAP_CUTOFF_MS = 6L * 3_600_000L

    fun evaluate(
        candlesH1: List<Candle>,
        quote: LiveQuote? = null,
        session: MarketSession = MarketSession.LDN_NY_OVERLAP,
        globalSafety: GlobalSafetyCheck = GlobalSafetyCheck(true, null),
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        dailySwapUsdPerOz: Double = 0.08,
        tournamentSignals: List<ChallengerSignal> = emptyList(),
        orthogonalV2Signals: List<OrthogonalEngineSignal> = emptyList(),
        academicV3Signals: List<AcademicEngineSignal> = emptyList(),
        h1CoreVerdict: H1CoreVerdict = H1CoreVerdict(),
        baseRiskPct: Double = 0.50,
        sampleTradesCount: Int = 0,
        isPaxgFailover: Boolean = false
    ): AurumMetaSignal {
        val valid = sanitizeChallengerCandles(candlesH1)
        if (valid.size < MIN_WARMUP_BARS) {
            val lastTs = valid.lastOrNull()?.timestampMs ?: 0L
            return AurumMetaSignal(
                timestampMs = lastTs,
                ready = false,
                barsUsed = valid.size,
                verdict = MetaEdgeVerdict.WAIT_NEUTRAL,
                rationale = "Warmup Meta-Edge H1 (${valid.size}/$MIN_WARMUP_BARS bar tertutup)."
            )
        }

        val last = valid.last()
        val lastClose = last.close
        val safeSpread = spreadUsd.takeIf { it.isFinite() && it >= 0.0 } ?: 0.25
        val safeSlip = slippageUsd.takeIf { it.isFinite() && it >= 0.0 } ?: 0.20
        val safeComm = commissionPerOzUsd.takeIf { it.isFinite() && it >= 0.0 } ?: 0.07
        val safeSwap = dailySwapUsdPerOz.takeIf { it.isFinite() && it >= 0.0 } ?: 0.08

        // --- Robust Volatility Regime (MAD-winsorized log returns + Garman-Klass OHLC) ---
        val shortVol = computeRobustSigma(valid, valid.lastIndex, 16)
        val longVol = computeRobustSigma(valid, valid.lastIndex, 64)
        val volRatio = if (longVol > EPS) (shortVol / longVol).coerceIn(0.25, 4.0) else 1.0
        val volRegime = when {
            volRatio < 0.72 -> MetaVolRegime.COIL
            volRatio <= 1.45 -> MetaVolRegime.NORMAL
            volRatio <= 2.05 -> MetaVolRegime.EXPANSION
            else -> MetaVolRegime.CLIMAX
        }
        val atrRobustUsd = max(lastClose * (shortVol * 0.65 + longVol * 0.35) * 1.15, lastClose * 0.0008)

        // --- Axis 1: Realized Efficiency & Multi-Scale Variance Signature ---
        val eff14 = signedKaufmanEfficiency(valid, valid.lastIndex, 14)
        val eff32 = signedKaufmanEfficiency(valid, valid.lastIndex, 32)
        val vr4 = computeVarianceRatio(valid, valid.lastIndex, 48, 4)
        val persistenceBoost = when {
            vr4 >= 1.12 -> 1.18
            vr4 >= 0.96 -> 1.00
            vr4 >= 0.80 -> 0.80
            else -> 0.62
        }
        val rawEff = (eff14 * 0.58 + eff32 * 0.42) * persistenceBoost
        val efficiencyAxis = (rawEff * 115.0).roundToInt().coerceIn(-100, 100)

        // --- Axis 2: Liquidity Absorption & Range-Weighted Displacement ---
        val clvScore = computeDecayedClvImbalance(valid, valid.lastIndex, 12)
        val wickScore = computeWickAbsorptionBias(valid, valid.lastIndex, 5, atrRobustUsd)
        val liquidityAxis = ((clvScore * 0.65 + wickScore * 0.35) * 100.0).roundToInt().coerceIn(-100, 100)

        // --- Axis 3: Friction Feasibility & Break-Even Edge ---
        val slDist = max(max(atrRobustUsd * 2.15, lastClose * MIN_STOP_FLOOR_PCT), MIN_RISK_USD)
        val tp1Dist = slDist * TP1_RR
        val tp2Dist = slDist * TP2_RR
        val rtCost1x = safeSpread + safeSlip + safeComm + (safeSwap * 0.5)
        val rtCost2x = rtCost1x * 2.0
        val costToSl1x = rtCost1x / slDist
        val costToSl2x = rtCost2x / slDist
        val netRr1x = ((tp1Dist - rtCost1x) / (slDist + rtCost1x)).coerceAtLeast(0.0)
        val netRr2x = ((tp1Dist - rtCost2x) / (slDist + rtCost2x)).coerceAtLeast(0.0)
        val beWr1x = (((slDist + rtCost1x) / (slDist + tp1Dist)) * 100.0).coerceIn(0.0, 99.0)
        val beWr2x = (((slDist + rtCost2x) / (slDist + tp1Dist)) * 100.0).coerceIn(0.0, 99.0)
        val sessionFactor = sessionLiquidityFactor(session)

        val frictionQuality = when {
            costToSl2x >= 0.34 -> -90.0
            costToSl2x >= MAX_COST_TO_SL_2X -> -45.0
            else -> (100.0 - costToSl1x * 480.0).coerceIn(10.0, 100.0)
        }
        val frictionAxis = (frictionQuality * (if (sessionFactor <= 0.0) 0.0 else (0.55 + 0.45 * sessionFactor)))
            .roundToInt().coerceIn(-100, 100)

        // --- Axis 4: Cross-Family Engine Coherence ---
        val (coherenceAxis, alignedFamilies, totalFamilies, hasHardConflict) = computeCrossEngineCoherence(
            tournamentSignals = tournamentSignals,
            orthogonalV2Signals = orthogonalV2Signals,
            academicV3Signals = academicV3Signals,
            h1CoreVerdict = h1CoreVerdict
        )

        // --- Composite Synthesis ---
        val rawSignedEdge = (
            efficiencyAxis * 0.38 +
                liquidityAxis * 0.24 +
                coherenceAxis * 0.38
            ) * (if (volRegime == MetaVolRegime.COIL) 0.72 else if (volRegime == MetaVolRegime.CLIMAX) 0.78 else 1.0)
        val sessionScaledEdge = if (sessionFactor <= 0.0) 0.0 else rawSignedEdge * (0.75 + 0.25 * sessionFactor)
        val paxgScale = if (isPaxgFailover) DualEngineConfluence.PAXG_BASIS_HAIRCUT_FACTOR else 1.0
        val finalEdge = (sessionScaledEdge * paxgScale).roundToInt().coerceIn(-100, 100)

        val effSign = signOrZero(efficiencyAxis, 12)
        val cohSign = signOrZero(coherenceAxis, 10)
        val axisConflict = (effSign != 0 && cohSign != 0 && effSign != cohSign) || hasHardConflict
        val costBlocked = costToSl1x > MAX_COST_TO_SL_1X || costToSl2x > MAX_COST_TO_SL_2X || netRr1x < 1.35 || netRr2x < 0.95

        val verdict = when {
            !globalSafety.isSafeForConfluenceAlert -> MetaEdgeVerdict.BLOCKED_SAFETY
            !session.isTradable || sessionFactor <= 0.0 -> MetaEdgeVerdict.BLOCKED_SESSION
            costBlocked -> MetaEdgeVerdict.BLOCKED_COST
            axisConflict && abs(finalEdge) < 55 -> MetaEdgeVerdict.WAIT_CONFLICT
            volRegime == MetaVolRegime.COIL && abs(finalEdge) < 42 -> MetaEdgeVerdict.WAIT_COIL
            finalEdge >= 48 && alignedFamilies >= 2 && efficiencyAxis > 0 && liquidityAxis >= -15 -> MetaEdgeVerdict.STRONG_BUY
            finalEdge >= 28 && efficiencyAxis > 0 && liquidityAxis >= -15 -> MetaEdgeVerdict.BUY_SETUP
            finalEdge <= -48 && alignedFamilies >= 2 && efficiencyAxis < 0 && liquidityAxis <= 15 -> MetaEdgeVerdict.STRONG_SELL
            finalEdge <= -28 && efficiencyAxis < 0 && liquidityAxis <= 15 -> MetaEdgeVerdict.SELL_SETUP
            else -> MetaEdgeVerdict.WAIT_NEUTRAL
        }

        val dir = when (verdict) {
            MetaEdgeVerdict.STRONG_BUY, MetaEdgeVerdict.BUY_SETUP -> ApexDirection.BUY
            MetaEdgeVerdict.STRONG_SELL, MetaEdgeVerdict.SELL_SETUP -> ApexDirection.SELL
            else -> ApexDirection.NEUTRAL
        }

        val anchor = quote?.let {
            val side = if (dir == ApexDirection.BUY) it.ask else if (dir == ApexDirection.SELL) it.bid else it.mid
            if (side.isFinite() && side > 0.0) side else it.mid.takeIf { m -> m.isFinite() && m > 0.0 }
        } ?: lastClose

        val safeAnchor = if (dir == ApexDirection.BUY && (anchor - slDist <= 0.0 || !anchor.isFinite())) lastClose
            else if (dir == ApexDirection.SELL && (anchor + slDist <= 0.0 || anchor - tp1Dist <= 0.0 || !anchor.isFinite())) lastClose
            else anchor
        val stopLoss = when (dir) {
            ApexDirection.BUY -> (safeAnchor - slDist).coerceAtLeast(0.01)
            ApexDirection.SELL -> safeAnchor + slDist
            ApexDirection.NEUTRAL -> 0.0
        }
        val tp1 = when (dir) {
            ApexDirection.BUY -> safeAnchor + tp1Dist
            ApexDirection.SELL -> (safeAnchor - tp1Dist).coerceAtLeast(0.01)
            ApexDirection.NEUTRAL -> 0.0
        }
        val tp2 = when (dir) {
            ApexDirection.BUY -> safeAnchor + tp2Dist
            ApexDirection.SELL -> (safeAnchor - tp2Dist).coerceAtLeast(0.01)
            ApexDirection.NEUTRAL -> 0.0
        }

        val confidencePct = computeCalibratedConfidence(finalEdge, frictionAxis, alignedFamilies, volRegime, verdict)
        val (quarterKellyPct, recRiskPct) = computeQuarterKellyRisk(
            confidencePct = confidencePct,
            netRr1x = netRr1x,
            baseRiskPct = baseRiskPct,
            sampleTradesCount = sampleTradesCount,
            volRegime = volRegime,
            isPaxgFailover = isPaxgFailover,
            verdict = verdict
        )

        val invalidation = when (dir) {
            ApexDirection.BUY -> String.format(Locale.US, "Tutup H1 di bawah %.2f atau VR4 turun < 0.80", stopLoss)
            ApexDirection.SELL -> String.format(Locale.US, "Tutup H1 di atas %.2f atau VR4 turun < 0.80", stopLoss)
            ApexDirection.NEUTRAL -> "Menunggu keselarasan Efisiensi + Likuiditas + ≥2 keluarga."
        }

        val rationale = buildRationale(verdict, efficiencyAxis, liquidityAxis, coherenceAxis, alignedFamilies, totalFamilies, volRegime, costToSl1x, costToSl2x, globalSafety.blockingReason, session)

        return AurumMetaSignal(
            timestampMs = last.timestampMs,
            ready = true,
            barsUsed = valid.size,
            verdict = verdict,
            direction = dir,
            edgeScore = finalEdge,
            confidencePct = confidencePct,
            efficiencyAxis = efficiencyAxis,
            liquidityAxis = liquidityAxis,
            frictionAxis = frictionAxis,
            coherenceAxis = coherenceAxis,
            volRegime = volRegime,
            volRatio = volRatio,
            varianceRatio4 = vr4,
            atrRobustUsd = atrRobustUsd,
            entryPrice = if (dir != ApexDirection.NEUTRAL) anchor else lastClose,
            stopLoss = stopLoss,
            tp1Price = tp1,
            tp2Price = tp2,
            riskUsd = if (dir != ApexDirection.NEUTRAL) slDist else 0.0,
            netRr1x = netRr1x,
            netRr2x = netRr2x,
            costToSl1xPct = costToSl1x * 100.0,
            costToSl2xPct = costToSl2x * 100.0,
            breakevenWr1xPct = beWr1x,
            breakevenWr2xPct = beWr2x,
            quarterKellyPct = quarterKellyPct,
            recommendedRiskPct = recRiskPct,
            alignedFamilies = alignedFamilies,
            totalFamilies = totalFamilies,
            rationale = rationale,
            invalidationNote = invalidation
        )
    }

    /**
     * Spike-resistant volatility estimator blending MAD-winsorized log returns
     * and Garman-Klass OHLC range variance (skips weekend gaps > 6h).
     */
    internal fun computeRobustSigma(valid: List<Candle>, endIdx: Int, window: Int): Double {
        val start = max(1, endIdx - window + 1)
        val rets = ArrayList<Double>(window)
        val gkVars = ArrayList<Double>(window)
        val ln2 = ln(2.0)
        for (i in start..endIdx) {
            val prev = valid[i - 1]
            val cur = valid[i]
            if (cur.timestampMs - prev.timestampMs > GAP_CUTOFF_MS) continue
            val r = ln(cur.close / prev.close)
            if (r.isFinite()) rets.add(r)
            if (cur.high > 0.0 && cur.low > 0.0 && cur.open > 0.0 && cur.close > 0.0 && cur.high >= cur.low) {
                val hl = ln(cur.high / cur.low)
                val co = ln(cur.close / cur.open)
                val v = 0.5 * hl * hl - (2.0 * ln2 - 1.0) * co * co
                if (v.isFinite() && v >= 0.0) gkVars.add(v)
            }
        }
        if (rets.size < 4) return 0.0022
        val med = median(rets)
        val absDevs = rets.map { abs(it - med) }
        val mad = median(absDevs) * 1.4826
        val cap = max(mad * 3.5, 0.0005)
        var sumSq = 0.0
        for (r in rets) {
            val w = r.coerceIn(med - cap, med + cap)
            sumSq += w * w
        }
        val retSigma = sqrt(max(sumSq / rets.size.toDouble(), 1e-10))
        val gkSigma = if (gkVars.size >= 4) sqrt(max(median(gkVars), 1e-10)) else retSigma
        return (retSigma * 0.55 + gkSigma * 0.45).coerceIn(0.0004, 0.025)
    }

    private fun signedKaufmanEfficiency(valid: List<Candle>, endIdx: Int, period: Int): Double {
        val start = max(1, endIdx - period + 1)
        if (endIdx <= start) return 0.0
        val net = valid[endIdx].close - valid[start - 1].close
        var path = 0.0
        for (i in start..endIdx) {
            if (valid[i].timestampMs - valid[i - 1].timestampMs > GAP_CUTOFF_MS) continue
            path += abs(valid[i].close - valid[i - 1].close)
        }
        if (path <= EPS || !net.isFinite()) return 0.0
        return (net / path).coerceIn(-1.0, 1.0)
    }

    private fun computeVarianceRatio(valid: List<Candle>, endIdx: Int, window: Int, q: Int): Double {
        val start = max(q, endIdx - window + 1)
        val r1 = ArrayList<Double>(window)
        val rq = ArrayList<Double>(window)
        for (i in start..endIdx) {
            if (valid[i].timestampMs - valid[i - 1].timestampMs <= GAP_CUTOFF_MS) {
                val x1 = ln(valid[i].close / valid[i - 1].close)
                if (x1.isFinite()) r1.add(x1)
            }
            if (valid[i].timestampMs - valid[i - q].timestampMs <= GAP_CUTOFF_MS * q) {
                val xq = ln(valid[i].close / valid[i - q].close)
                if (xq.isFinite()) rq.add(xq)
            }
        }
        if (r1.size < 12 || rq.size < 8) return 1.0
        val v1 = sampleVar(r1)
        val vq = sampleVar(rq)
        if (v1 <= EPS) return 1.0
        return (vq / (q.toDouble() * v1)).coerceIn(0.3, 2.8)
    }

    private fun computeDecayedClvImbalance(valid: List<Candle>, endIdx: Int, window: Int): Double {
        val start = max(0, endIdx - window + 1)
        var num = 0.0
        var den = 0.0
        for (i in start..endIdx) {
            val c = valid[i]
            val range = (c.high - c.low)
            if (range <= EPS || !range.isFinite()) continue
            val clv = (((c.close - c.low) - (c.high - c.close)) / range).coerceIn(-1.0, 1.0)
            val age = (endIdx - i).toDouble()
            val w = exp(-0.18 * age) * range
            num += clv * w
            den += w
        }
        return if (den <= EPS) 0.0 else (num / den).coerceIn(-1.0, 1.0)
    }

    private fun computeWickAbsorptionBias(valid: List<Candle>, endIdx: Int, window: Int, atrUsd: Double): Double {
        val start = max(0, endIdx - window + 1)
        val denom = max(atrUsd, 0.5)
        var acc = 0.0
        var wSum = 0.0
        for (i in start..endIdx) {
            val c = valid[i]
            val bodyTop = max(c.open, c.close)
            val bodyBot = min(c.open, c.close)
            val upperWick = (c.high - bodyTop).coerceAtLeast(0.0)
            val lowerWick = (bodyBot - c.low).coerceAtLeast(0.0)
            val bias = ((lowerWick - upperWick) / denom).coerceIn(-1.2, 1.2)
            val w = exp(-0.30 * (endIdx - i).toDouble())
            acc += bias * w
            wSum += w
        }
        return if (wSum <= EPS) 0.0 else (acc / wSum).coerceIn(-1.0, 1.0)
    }

    private data class CoherenceResult(
        val score: Int,
        val alignedFamilies: Int,
        val totalFamilies: Int,
        val hasHardConflict: Boolean
    )

    private fun computeCrossEngineCoherence(
        tournamentSignals: List<ChallengerSignal>,
        orthogonalV2Signals: List<OrthogonalEngineSignal>,
        academicV3Signals: List<AcademicEngineSignal>,
        h1CoreVerdict: H1CoreVerdict
    ): CoherenceResult {
        val familySums = LinkedHashMap<StrategyFamily, Double>()
        val familyCounts = LinkedHashMap<StrategyFamily, Int>()
        val seenEngineIds = HashSet<String>(tournamentSignals.size)
        for (sig in tournamentSignals) {
            if (!seenEngineIds.add(sig.engineId)) continue
            if (!sig.isActionable || sig.direction == ApexDirection.NEUTRAL) continue
            val fam = DualEngineConfluence.familyFor(sig.engineId)
            val s = if (sig.direction == ApexDirection.BUY) 1.0 else -1.0
            familySums[fam] = (familySums[fam] ?: 0.0) + s
            familyCounts[fam] = (familyCounts[fam] ?: 0) + 1
        }
        var buyFams = 0
        var sellFams = 0
        var famScore = 0.0
        val totalFam = StrategyFamily.entries.size
        for ((fam, sum) in familySums) {
            val avg = sum / (familyCounts[fam] ?: 1).coerceAtLeast(1)
            famScore += avg
            if (avg > 0.2) buyFams++
            else if (avg < -0.2) sellFams++
        }
        val normFam = (famScore / totalFam.toDouble()) * 62.0

        val v2Buy = orthogonalV2Signals.count { it.isActionable && it.direction == ApexDirection.BUY }
        val v2Sell = orthogonalV2Signals.count { it.isActionable && it.direction == ApexDirection.SELL }
        val normV2 = if (orthogonalV2Signals.isNotEmpty()) ((v2Buy - v2Sell).toDouble() / orthogonalV2Signals.size.toDouble()) * 20.0 else 0.0

        val v3Buy = academicV3Signals.count { it.isActionable && it.direction == ApexDirection.BUY }
        val v3Sell = academicV3Signals.count { it.isActionable && it.direction == ApexDirection.SELL }
        val normV3 = if (academicV3Signals.isNotEmpty()) ((v3Buy - v3Sell).toDouble() / academicV3Signals.size.toDouble()) * 10.0 else 0.0

        val coreBonus = when (h1CoreVerdict.direction) {
            ApexDirection.BUY -> if (h1CoreVerdict.status == H1CoreStatus.BUY_H1) 12.0 else 0.0
            ApexDirection.SELL -> if (h1CoreVerdict.status == H1CoreStatus.SELL_H1) -12.0 else 0.0
            ApexDirection.NEUTRAL -> 0.0
        }

        val total = (normFam + normV2 + normV3 + coreBonus).roundToInt().coerceIn(-100, 100)
        val aligned = max(buyFams, sellFams)
        val hardConflict = buyFams >= 2 && sellFams >= 2
        return CoherenceResult(total, aligned, totalFam, hardConflict)
    }

    private fun computeCalibratedConfidence(
        edgeScore: Int,
        frictionAxis: Int,
        alignedFamilies: Int,
        volRegime: MetaVolRegime,
        verdict: MetaEdgeVerdict
    ): Int {
        if (verdict == MetaEdgeVerdict.BLOCKED_SAFETY || verdict == MetaEdgeVerdict.BLOCKED_SESSION || verdict == MetaEdgeVerdict.BLOCKED_COST) {
            return 0
        }
        val base = abs(edgeScore) * 0.65 + (frictionAxis.coerceAtLeast(0)) * 0.20 + alignedFamilies * 4.5
        val regAdj = when (volRegime) {
            MetaVolRegime.COIL -> -10.0
            MetaVolRegime.NORMAL -> 4.0
            MetaVolRegime.EXPANSION -> 0.0
            MetaVolRegime.CLIMAX -> -12.0
        }
        return (base + regAdj).roundToInt().coerceIn(5, 92)
    }

    private fun computeQuarterKellyRisk(
        confidencePct: Int,
        netRr1x: Double,
        baseRiskPct: Double,
        sampleTradesCount: Int,
        volRegime: MetaVolRegime,
        isPaxgFailover: Boolean,
        verdict: MetaEdgeVerdict
    ): Pair<Double, Double> {
        val actionable = verdict == MetaEdgeVerdict.STRONG_BUY ||
            verdict == MetaEdgeVerdict.BUY_SETUP ||
            verdict == MetaEdgeVerdict.STRONG_SELL ||
            verdict == MetaEdgeVerdict.SELL_SETUP
        if (!actionable || netRr1x <= 0.1) return 0.0 to 0.0

        val safeBase = baseRiskPct.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.10, 1.50) ?: 0.50
        // Conservative probability mapping capped to realistic live gold hit rates [0.35, 0.62]
        val p = (0.34 + (confidencePct / 100.0) * 0.28).coerceIn(0.35, 0.62)
        val b = netRr1x.coerceIn(0.5, 4.0)
        val fullKelly = max(0.0, (p * b - (1.0 - p)) / b) * 100.0
        val shrink = sampleTradesCount.coerceAtLeast(0).toDouble() / (sampleTradesCount.coerceAtLeast(0).toDouble() + 30.0)
        val effShrink = 0.35 + 0.65 * shrink // Never zero out completely on personal new account, but dampen cold start
        val qKelly = (fullKelly * 0.25 * effShrink).coerceIn(0.0, 2.0)

        val volMult = when (volRegime) {
            MetaVolRegime.COIL -> 0.70
            MetaVolRegime.NORMAL -> 1.00
            MetaVolRegime.EXPANSION -> 0.85
            MetaVolRegime.CLIMAX -> 0.50
        }
        val proxyMult = if (isPaxgFailover) 0.70 else 1.0
        val tierMult = if (verdict == MetaEdgeVerdict.STRONG_BUY || verdict == MetaEdgeVerdict.STRONG_SELL) 1.0 else 0.70
        val cap = (safeBase * tierMult * volMult * proxyMult).coerceIn(0.0, 1.00)
        val rawRec = if (qKelly > 0.01) qKelly else cap * 0.5
        val rec = min(rawRec, cap).coerceIn(0.0, cap)
        return qKelly to rec
    }

    private fun sessionLiquidityFactor(session: MarketSession): Double = when (session) {
        MarketSession.LDN_NY_OVERLAP -> 1.00
        MarketSession.LONDON_KILLZONE -> 0.95
        MarketSession.NY_LATE_DRAIN -> 0.80
        MarketSession.INTER_SESSION -> 0.75
        MarketSession.ASIA_ACCUMULATION -> 0.65
        MarketSession.ROLLOVER_BLACKOUT, MarketSession.WEEKEND_STANDBY -> 0.0
    }

    private fun buildRationale(
        verdict: MetaEdgeVerdict,
        eff: Int,
        liq: Int,
        coh: Int,
        alignedFams: Int,
        totalFams: Int,
        volRegime: MetaVolRegime,
        cost1x: Double,
        cost2x: Double,
        safetyBlock: String?,
        session: MarketSession
    ): String = when (verdict) {
        MetaEdgeVerdict.BLOCKED_SAFETY -> safetyBlock ?: "Filter risiko global aktif menahan eksekusi."
        MetaEdgeVerdict.BLOCKED_SESSION -> "Sesi ${session.label}: likuiditas ditutup/rollover."
        MetaEdgeVerdict.BLOCKED_COST -> String.format(Locale.US, "Friksi terlalu mahal: biaya 1× %.1f%% / 2× %.1f%% dari SL.", cost1x * 100.0, cost2x * 100.0)
        MetaEdgeVerdict.WAIT_CONFLICT -> String.format(Locale.US, "Arah bertabrakan (Eff %+d · Koheren %+d). Tunggu sepakat.", eff, coh)
        MetaEdgeVerdict.WAIT_COIL -> "Volatilitas kompresi (COIL) — tunggu ekspansi arah bersih."
        MetaEdgeVerdict.STRONG_BUY -> String.format(Locale.US, "BUY kuat: Eff %+d · Liq %+d · %d/%d keluarga selaras · %s.", eff, liq, alignedFams, totalFams, volRegime.label)
        MetaEdgeVerdict.BUY_SETUP -> String.format(Locale.US, "Setup BUY terukur: Eff %+d · Liq %+d · Koheren %+d.", eff, liq, coh)
        MetaEdgeVerdict.STRONG_SELL -> String.format(Locale.US, "SELL kuat: Eff %+d · Liq %+d · %d/%d keluarga selaras · %s.", eff, liq, alignedFams, totalFams, volRegime.label)
        MetaEdgeVerdict.SELL_SETUP -> String.format(Locale.US, "Setup SELL terukur: Eff %+d · Liq %+d · Koheren %+d.", eff, liq, coh)
        MetaEdgeVerdict.WAIT_NEUTRAL -> String.format(Locale.US, "Belum ada edge kuat (Eff %+d · Liq %+d · Koheren %+d).", eff, liq, coh)
    }

    private fun signOrZero(v: Int, threshold: Int): Int = when {
        v >= threshold -> 1
        v <= -threshold -> -1
        else -> 0
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) * 0.5
    }

    private fun sampleVar(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        var acc = 0.0
        for (v in values) {
            val d = v - mean
            acc += d * d
        }
        return acc / (values.size - 1).toDouble()
    }
}
