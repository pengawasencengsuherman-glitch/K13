package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

enum class EngineRole(val label: String) {
    ACTIVE("ACTIVE"),
    SHADOW_ONLY("SHADOW_ONLY"),
    MUTED("MUTED")
}

enum class CandidateVerdict(val label: String) {
    PROMOTE_SHADOW("PROMOTE_SHADOW"),
    KEEP_BASELINE("KEEP_BASELINE"),
    HOLD_DATA("HOLD_DATA")
}

enum class VerificationTag(val label: String) {
    VERIFIED_ON_DATA("VERIFIED_ON_DATA"),
    HYPOTHESIS_UNVERIFIED("HYPOTHESIS_UNVERIFIED")
}

@Immutable
data class CostStressMetrics(
    val multiplier: Double,
    val netR: Double,
    val profitFactor: Double,
    val tradeCount: Int
)

@Immutable
data class TopNRemovalResult(
    val removedCount: Int,
    val baselineNetR: Double,
    val remainingNetR: Double,
    val remainingProfitFactor: Double
)

@Immutable
data class BlockBootstrapResult(
    val iterations: Int,
    val blockSize: Int,
    val p5NetR: Double,
    val medianNetR: Double,
    val p95NetR: Double,
    val probPositivePct: Double
)

@Immutable
data class AntiOverfitGateResult(
    val verdict: CandidateVerdict,
    val verificationTag: VerificationTag,
    val baselineOosNetR: Double,
    val candidateOosNetR: Double,
    val baseline2xCostNetR: Double,
    val candidate2xCostNetR: Double,
    val baselineTopNNetR: Double,
    val candidateTopNNetR: Double,
    val bootstrapProbPositivePct: Double,
    val reasons: List<String>
)

@Immutable
data class EngineRoleDecision(
    val engineName: String,
    val role: EngineRole,
    val avgCostR: Double,
    val maxOverlapWithBetter: Double,
    val reason: String
)

/**
 * Pure deterministic research, orthogonality diagnostics, and fail-closed anti-overfit gate.
 * Does NOT modify live frozen contracts (0.25%–0.50% anti-Martingale ceiling, DB, prefs, service).
 */
object QuantDiagnostics {

    /**
     * Symmetric directional overlap between two signal streams (-1, 0, +1 per bar):
     * overlap = matchingNonZeroBars / unionNonZeroBars in [0.0, 1.0].
     */
    fun directionalOverlap(a: IntArray, b: IntArray): Double {
        val len = min(a.size, b.size)
        if (len == 0) return 0.0
        var union = 0
        var match = 0
        for (i in 0 until len) {
            val sa = a[i]
            val sb = b[i]
            if (sa != 0 || sb != 0) {
                union++
                if (sa != 0 && sa == sb) match++
            }
        }
        return if (union > 0) match.toDouble() / union.toDouble() else 0.0
    }

    /**
     * Pearson correlation across aligned trade/bar return vectors, safe against zero variance & NaN/Inf.
     */
    fun pearsonCorrelation(x: DoubleArray, y: DoubleArray): Double {
        val n = min(x.size, y.size)
        if (n < 3) return 0.0
        var sx = 0.0
        var sy = 0.0
        var count = 0
        for (i in 0 until n) {
            if (x[i].isFinite() && y[i].isFinite()) {
                sx += x[i]
                sy += y[i]
                count++
            }
        }
        if (count < 3) return 0.0
        val mx = sx / count
        val my = sy / count
        var cov = 0.0
        var vx = 0.0
        var vy = 0.0
        for (i in 0 until n) {
            if (!x[i].isFinite() || !y[i].isFinite()) continue
            val dx = x[i] - mx
            val dy = y[i] - my
            cov += dx * dy
            vx += dx * dx
            vy += dy * dy
        }
        val denom = sqrt(vx * vy)
        return if (denom > 1e-12 && denom.isFinite()) (cov / denom).coerceIn(-1.0, 1.0) else 0.0
    }

    /**
     * Bounded anti-Martingale volatility-parity multiplier strictly in [0.50, 1.00].
     * Never scales UP above the frozen 0.25%–0.50% risk ceiling.
     */
    fun volatilityParityMultiplier(currentAtr: Double, baselineAtr: Double): Double {
        if (!currentAtr.isFinite() || !baselineAtr.isFinite() || currentAtr <= 0.0 || baselineAtr <= 0.0) {
            return 0.50
        }
        return (baselineAtr / currentAtr).coerceIn(0.50, 1.00)
    }

    /**
     * Continuous disagreement penalty in [0.0, 1.0] when directional votes split.
     * Unanimous (minor == 0) -> 1.0; balanced split (major == minor) -> 0.0.
     */
    fun disagreementPenalty(buyVotes: Int, sellVotes: Int): Double {
        val b = buyVotes.coerceAtLeast(0)
        val s = sellVotes.coerceAtLeast(0)
        val total = b + s
        if (total == 0) return 0.0
        val margin = abs(b - s).toDouble() / total.toDouble()
        return (margin * margin).coerceIn(0.0, 1.0)
    }

    /**
     * Adaptive cooldown bars scaled by loss streak and market stress tier.
     */
    fun adaptiveCooldownBars(consecutiveLosses: Int, stressTier: StressTier): Int {
        val base = when {
            consecutiveLosses <= 0 -> 1
            consecutiveLosses == 1 -> 2
            consecutiveLosses == 2 -> 4
            else -> 6
        }
        val stressExtra = when (stressTier) {
            StressTier.NORMAL -> 0
            StressTier.MODERATE -> 1
            StressTier.DEFENSIVE -> 3
            StressTier.FRACTURE -> 8
        }
        return (base + stressExtra).coerceIn(1, 16)
    }

    fun evaluateCostStress(
        trades: List<BacktestTradeRecord>,
        multiplier: Double,
        useBeNetR: Boolean = false
    ): CostStressMetrics {
        if (trades.isEmpty()) return CostStressMetrics(multiplier, 0.0, 0.0, 0)
        val extraMult = if (multiplier.isFinite()) (multiplier - 1.0).coerceAtLeast(0.0) else 0.0
        var net = 0.0
        var grossWin = 0.0
        var grossLoss = 0.0
        var validCount = 0
        for (t in trades) {
            val baseR = if (useBeNetR) t.beProtectedNetR else t.rawNetR
            if (!baseR.isFinite() || !t.costR.isFinite()) continue
            val stressedR = baseR - extraMult * t.costR
            net += stressedR
            validCount++
            if (stressedR > 0.0) grossWin += stressedR else grossLoss += abs(stressedR)
        }
        val pf = when {
            grossLoss > 1e-6 -> grossWin / grossLoss
            grossWin > 0.0 -> 9.99
            else -> 0.0
        }
        return CostStressMetrics(multiplier, net, pf, validCount)
    }

    fun evaluateTopNRemoval(
        trades: List<BacktestTradeRecord>,
        removeTopN: Int = 3,
        useBeNetR: Boolean = false
    ): TopNRemovalResult {
        val nRemove = removeTopN.coerceAtLeast(0)
        val returns = trades.mapNotNull { t ->
            val v = if (useBeNetR) t.beProtectedNetR else t.rawNetR
            if (v.isFinite()) v else null
        }
        if (returns.isEmpty()) return TopNRemovalResult(0, 0.0, 0.0, 0.0)
        val baselineNet = returns.sum()
        val sortedDesc = returns.sortedDescending()
        val remaining = if (nRemove >= sortedDesc.size) emptyList() else sortedDesc.drop(nRemove)
        var remNet = 0.0
        var remWin = 0.0
        var remLoss = 0.0
        for (r in remaining) {
            remNet += r
            if (r > 0.0) remWin += r else remLoss += abs(r)
        }
        val remPf = when {
            remLoss > 1e-6 -> remWin / remLoss
            remWin > 0.0 -> 9.99
            else -> 0.0
        }
        return TopNRemovalResult(
            removedCount = min(nRemove, sortedDesc.size),
            baselineNetR = baselineNet,
            remainingNetR = remNet,
            remainingProfitFactor = remPf
        )
    }

    /**
     * Circular block-bootstrap preserving short-range autocorrelation in trade returns.
     */
    fun evaluateBlockBootstrap(
        returns: List<Double>,
        blockSize: Int = 4,
        iterations: Int = 250,
        seed: Long = 20261226L
    ): BlockBootstrapResult {
        val clean = returns.filter { it.isFinite() }
        val n = clean.size
        if (n < 4) {
            val s = clean.sum()
            return BlockBootstrapResult(0, blockSize.coerceAtLeast(1), s, s, s, if (s > 0.0) 100.0 else 0.0)
        }
        val blk = blockSize.coerceIn(1, n)
        val iters = iterations.coerceIn(20, 2_000)
        val rng = Random(seed)
        val samples = DoubleArray(iters)
        var positiveCount = 0
        for (it in 0 until iters) {
            var sum = 0.0
            var drawn = 0
            while (drawn < n) {
                val start = rng.nextInt(n)
                var k = 0
                while (k < blk && drawn < n) {
                    sum += clean[(start + k) % n]
                    drawn++
                    k++
                }
            }
            samples[it] = sum
            if (sum > 0.0) positiveCount++
        }
        samples.sort()
        fun pct(p: Double): Double {
            val idx = ((p / 100.0) * (iters - 1)).coerceIn(0.0, (iters - 1).toDouble())
            val lo = idx.toInt()
            val hi = min(lo + 1, iters - 1)
            return samples[lo] + (samples[hi] - samples[lo]) * (idx - lo)
        }
        return BlockBootstrapResult(
            iterations = iters,
            blockSize = blk,
            p5NetR = pct(5.0),
            medianNetR = pct(50.0),
            p95NetR = pct(95.0),
            probPositivePct = (positiveCount.toDouble() / iters.toDouble()) * 100.0
        )
    }

    /**
     * Classifies an engine into ACTIVE, SHADOW_ONLY, or MUTED using sample sufficiency, cost drag,
     * profit factor, and redundancy overlap.
     */
    fun classifyEngineRole(
        engineName: String,
        totalTrades: Int,
        profitFactor: Double,
        totalNetR: Double,
        avgCostR: Double,
        maxOverlapWithBetter: Double,
        minTradesForActive: Int = 20,
        maxAcceptableCostR: Double = 0.35,
        redundancyThreshold: Double = 0.75
    ): EngineRoleDecision {
        return when {
            totalTrades < minTradesForActive -> EngineRoleDecision(
                engineName = engineName,
                role = EngineRole.SHADOW_ONLY,
                avgCostR = avgCostR,
                maxOverlapWithBetter = maxOverlapWithBetter,
                reason = "Sampel kurang ($totalTrades < $minTradesForActive trade)"
            )
            avgCostR > maxAcceptableCostR && totalNetR <= 0.0 -> EngineRoleDecision(
                engineName = engineName,
                role = EngineRole.MUTED,
                avgCostR = avgCostR,
                maxOverlapWithBetter = maxOverlapWithBetter,
                reason = "Cost drag tinggi (${String.format(Locale.US, "%.2fR", avgCostR)}) & Net R negatif"
            )
            maxOverlapWithBetter >= redundancyThreshold -> EngineRoleDecision(
                engineName = engineName,
                role = EngineRole.SHADOW_ONLY,
                avgCostR = avgCostR,
                maxOverlapWithBetter = maxOverlapWithBetter,
                reason = "Redundan (overlap ${(maxOverlapWithBetter * 100).toInt()}% >= ${(redundancyThreshold * 100).toInt()}%)"
            )
            totalNetR > 0.0 && profitFactor >= 1.15 -> EngineRoleDecision(
                engineName = engineName,
                role = EngineRole.ACTIVE,
                avgCostR = avgCostR,
                maxOverlapWithBetter = maxOverlapWithBetter,
                reason = "Lolos PF ≥ 1.15, Net R positif, & independen"
            )
            else -> EngineRoleDecision(
                engineName = engineName,
                role = EngineRole.SHADOW_ONLY,
                avgCostR = avgCostR,
                maxOverlapWithBetter = maxOverlapWithBetter,
                reason = "Edge belum terbukti (PF ${String.format(Locale.US, "%.2f", profitFactor)})"
            )
        }
    }

    /**
     * Fail-closed anti-overfit gate comparing baseline vs candidate trades.
     * Automatically rejects (`KEEP_BASELINE`) if candidate loses on 2x cost stress or top-N removal.
     * Returns `HOLD_DATA` when real multi-regime 2023–2025 dataset flag is false or sample < minTrades.
     */
    fun evaluateAntiOverfitGate(
        baselineOosTrades: List<BacktestTradeRecord>,
        candidateOosTrades: List<BacktestTradeRecord>,
        hasMultiRegime2023To2025Data: Boolean,
        removeTopN: Int = 3,
        minTrades: Int = 20
    ): AntiOverfitGateResult {
        val b1 = evaluateCostStress(baselineOosTrades, 1.0)
        val c1 = evaluateCostStress(candidateOosTrades, 1.0)
        val b2 = evaluateCostStress(baselineOosTrades, 2.0)
        val c2 = evaluateCostStress(candidateOosTrades, 2.0)
        val bTop = evaluateTopNRemoval(baselineOosTrades, removeTopN)
        val cTop = evaluateTopNRemoval(candidateOosTrades, removeTopN)
        val boot = evaluateBlockBootstrap(candidateOosTrades.map { it.rawNetR })

        val reasons = ArrayList<String>()
        val verification = if (hasMultiRegime2023To2025Data) {
            VerificationTag.VERIFIED_ON_DATA
        } else {
            VerificationTag.HYPOTHESIS_UNVERIFIED
        }

        if (c2.netR < b2.netR) {
            reasons.add("DITOLAK: kandidat kalah di uji stres biaya 2.0× (${String.format(Locale.US, "%+.2fR", c2.netR)} < ${String.format(Locale.US, "%+.2fR", b2.netR)}).")
        }
        if (cTop.remainingNetR < bTop.remainingNetR) {
            reasons.add("DITOLAK: kandidat kalah di top-$removeTopN trade removal (${String.format(Locale.US, "%+.2fR", cTop.remainingNetR)} < ${String.format(Locale.US, "%+.2fR", bTop.remainingNetR)}).")
        }
        if (c1.netR < b1.netR) {
            reasons.add("DITOLAK: Net R OOS kandidat lebih rendah dari baseline (${String.format(Locale.US, "%+.2fR", c1.netR)} < ${String.format(Locale.US, "%+.2fR", b1.netR)}).")
        }

        val verdict = when {
            reasons.isNotEmpty() -> CandidateVerdict.KEEP_BASELINE
            !hasMultiRegime2023To2025Data || c1.tradeCount < minTrades -> {
                if (!hasMultiRegime2023To2025Data) {
                    reasons.add("Data historis multi-rezim 2023–2025 belum tersedia di repo.")
                }
                if (c1.tradeCount < minTrades) {
                    reasons.add("Jumlah trade OOS belum memadai (${c1.tradeCount} < $minTrades).")
                }
                CandidateVerdict.HOLD_DATA
            }
            boot.probPositivePct >= 60.0 -> {
                reasons.add("LULUS semua gate OOS, 2× cost, top-$removeTopN removal, dan block-bootstrap.")
                CandidateVerdict.PROMOTE_SHADOW
            }
            else -> {
                reasons.add("Bootstrap P(netR > 0) = ${String.format(Locale.US, "%.1f%%", boot.probPositivePct)} < 60%.")
                CandidateVerdict.KEEP_BASELINE
            }
        }

        return AntiOverfitGateResult(
            verdict = verdict,
            verificationTag = verification,
            baselineOosNetR = b1.netR,
            candidateOosNetR = c1.netR,
            baseline2xCostNetR = b2.netR,
            candidate2xCostNetR = c2.netR,
            baselineTopNNetR = bTop.remainingNetR,
            candidateTopNNetR = cTop.remainingNetR,
            bootstrapProbPositivePct = boot.probPositivePct,
            reasons = reasons
        )
    }
}
