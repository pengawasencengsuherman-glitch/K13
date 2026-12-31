package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs

enum class HakimDecision(val label: String) {
    ALLOW("LOLOS"),
    WAIT("TUNGGU"),
    REJECT("TOLAK")
}

@Immutable
data class HakimEngineVote(
    val engineName: String,
    val family: StrategyFamily,
    val direction: SignalDirection,
    val score: Int = 50,
    val sampleCountN: Int = 0,
    val rawExpectancyR: Double = 0.0
)

@Immutable
data class HakimFamilyVote(
    val family: StrategyFamily,
    val direction: SignalDirection?,
    val hasInternalConflict: Boolean,
    val engineCount: Int,
    val avgScore: Int,
    val shrunkExpectancyR: Double,
    val sampleCountN: Int
)

@Immutable
data class HakimConfig(
    val maxCostToSlRatio: Double = 0.15,
    val shrinkageK: Double = 50.0,
    val minFamiliesAgreed: Int = 2,
    val minShrunkExpectancyR: Double = 0.0,
    val shadowMode: Boolean = true
)

@Immutable
data class HakimVerdict(
    val decision: HakimDecision,
    val direction: SignalDirection? = null,
    val reason: String,
    val costToSlRatio: Double = Double.NaN,
    val agreeingFamilyCount: Int = 0,
    val opposingFamilyCount: Int = 0,
    val conflictingFamilyCount: Int = 0,
    val familyVotes: List<HakimFamilyVote> = emptyList(),
    val avgShrunkExpectancyR: Double = 0.0,
    val isShadowMode: Boolean = true
)

@Immutable
data class HakimTradeCandidate(
    val votes: List<HakimEngineVote>,
    val costPerOzUsd: Double,
    val slDistancePrice: Double,
    val closedBarRegime: MarketRegime,
    val grossR: Double,
    val isClosedBarRegime: Boolean = true
)

@Immutable
data class HakimOutcomeSummary(
    val acceptedTrades: Int,
    val totalNetR: Double,
    val expectancyR: Double,
    val profitFactor: Double
)

@Immutable
data class HakimThresholdSweepRow(
    val threshold: Double,
    val normalCost: HakimOutcomeSummary,
    val doubleCost: HakimOutcomeSummary
)

@Immutable
data class HakimActivationGate(
    val canActivate: Boolean,
    val reason: String
)

/**
 * Penyaring "HAKIM" — strictly shadow mode by default (does not alter live signal alerts).
 *
 * Rules:
 * 1. One vote per correlated [StrategyFamily] (internal family conflict neutralizes that family).
 * 2. Reject when cost per oz / SL distance exceeds [HakimConfig.maxCostToSlRatio] (default 0.15; sweep 0.10/0.15/0.20).
 * 3. Filter using market regime derived strictly from closed candles (unclosed or CHOPPY -> WAIT).
 * 4. Shrink expectancy using n / (n + 50).
 * 5. Emit WAIT ("TUNGGU") with explicit reason when quorum/clarity/regime is insufficient.
 * 6. Activate live ONLY after >=200 OOS trades beat baseline at both 1x and 2x cost (PF > 1.2 at 2x).
 */
object HakimShadowFilter {
    val DEFAULT_COST_THRESHOLDS = listOf(0.10, 0.15, 0.20)
    const val MIN_OOS_TRADES_FOR_ACTIVATION = 200
    const val MIN_PF_AT_2X_COST = 1.2

    fun shrinkExpectancy(rawExpectancyR: Double, sampleCountN: Int, k: Double = 50.0): Double {
        if (!rawExpectancyR.isFinite() || !k.isFinite() || k <= 0.0 || sampleCountN <= 0) return 0.0
        val n = sampleCountN.toDouble()
        return rawExpectancyR * (n / (n + k))
    }

    fun evaluate(
        votes: List<HakimEngineVote>,
        costPerOzUsd: Double,
        slDistancePrice: Double,
        closedBarRegime: MarketRegime,
        isClosedBarRegime: Boolean = true,
        config: HakimConfig = HakimConfig()
    ): HakimVerdict {
        val shadow = config.shadowMode

        if (!config.maxCostToSlRatio.isFinite() || config.maxCostToSlRatio <= 0.0) {
            return HakimVerdict(
                decision = HakimDecision.REJECT,
                reason = "Konfigurasi ambang biaya/SL HAKIM tidak valid.",
                isShadowMode = shadow
            )
        }
        if (!costPerOzUsd.isFinite() || costPerOzUsd < 0.0 || !slDistancePrice.isFinite() || slDistancePrice <= 0.0) {
            return HakimVerdict(
                decision = HakimDecision.REJECT,
                reason = "Biaya per oz atau jarak SL tidak valid (NaN/∞/≤0) — ditolak gagal-aman.",
                isShadowMode = shadow
            )
        }

        val ratio = costPerOzUsd / slDistancePrice
        if (!ratio.isFinite() || ratio > config.maxCostToSlRatio) {
            return HakimVerdict(
                decision = HakimDecision.REJECT,
                reason = String.format(
                    Locale.US,
                    "Biaya/SL terlalu mahal (%.3f > %.2f).",
                    ratio,
                    config.maxCostToSlRatio
                ),
                costToSlRatio = ratio,
                isShadowMode = shadow
            )
        }

        if (!isClosedBarRegime) {
            return HakimVerdict(
                decision = HakimDecision.WAIT,
                reason = "Rezim belum berasal dari candle tertutup — TUNGGU konfirmasi penutupan.",
                costToSlRatio = ratio,
                isShadowMode = shadow
            )
        }

        if (closedBarRegime == MarketRegime.CHOPPY) {
            return HakimVerdict(
                decision = HakimDecision.WAIT,
                reason = "Rezim CHOPPY pada candle tertutup — TUNGGU struktur pasar lebih bersih.",
                costToSlRatio = ratio,
                isShadowMode = shadow
            )
        }

        // Collapse correlated engines into strictly ONE vote per StrategyFamily
        val familyVotes = votes
            .groupBy { it.family }
            .entries
            .sortedBy { it.key.ordinal }
            .map { (family, members) ->
                val hasBuy = members.any { it.direction == SignalDirection.BUY }
                val hasSell = members.any { it.direction == SignalDirection.SELL }
                val conflict = hasBuy && hasSell
                val dir = when {
                    conflict -> null
                    hasBuy -> SignalDirection.BUY
                    hasSell -> SignalDirection.SELL
                    else -> null
                }
                val totalN = members.sumOf { it.sampleCountN.coerceAtLeast(0) }
                val shrunkAvg = members.map {
                    shrinkExpectancy(it.rawExpectancyR, it.sampleCountN, config.shrinkageK)
                }.average().takeIf { it.isFinite() } ?: 0.0
                val avgScore = members.map { it.score.coerceIn(0, 100) }.average().toInt()
                HakimFamilyVote(
                    family = family,
                    direction = dir,
                    hasInternalConflict = conflict,
                    engineCount = members.size,
                    avgScore = avgScore,
                    shrunkExpectancyR = shrunkAvg,
                    sampleCountN = totalN
                )
            }

        val conflictCount = familyVotes.count { it.hasInternalConflict }
        val buyFamilies = familyVotes.filter { it.direction == SignalDirection.BUY }
        val sellFamilies = familyVotes.filter { it.direction == SignalDirection.SELL }

        if (buyFamilies.isEmpty() && sellFamilies.isEmpty()) {
            val detail = if (conflictCount > 0) {
                " ($conflictCount keluarga konflik internal)"
            } else ""
            return HakimVerdict(
                decision = HakimDecision.WAIT,
                reason = "Belum ada suara keluarga mesin yang bersih$detail — TUNGGU.",
                costToSlRatio = ratio,
                conflictingFamilyCount = conflictCount,
                familyVotes = familyVotes,
                isShadowMode = shadow
            )
        }

        if (buyFamilies.isNotEmpty() && sellFamilies.isNotEmpty()) {
            return HakimVerdict(
                decision = HakimDecision.WAIT,
                reason = "Konflik antar keluarga mesin (${buyFamilies.size} BUY vs ${sellFamilies.size} SELL) — TUNGGU.",
                costToSlRatio = ratio,
                agreeingFamilyCount = maxOf(buyFamilies.size, sellFamilies.size),
                opposingFamilyCount = minOf(buyFamilies.size, sellFamilies.size),
                conflictingFamilyCount = conflictCount,
                familyVotes = familyVotes,
                isShadowMode = shadow
            )
        }

        val chosenDir = if (buyFamilies.isNotEmpty()) SignalDirection.BUY else SignalDirection.SELL
        val agreeing = if (chosenDir == SignalDirection.BUY) buyFamilies else sellFamilies
        val avgShrunkE = agreeing.map { it.shrunkExpectancyR }.average().takeIf { it.isFinite() } ?: 0.0
        val hasHistoricalSamples = agreeing.any { it.sampleCountN > 0 }

        if (agreeing.size < config.minFamiliesAgreed) {
            return HakimVerdict(
                decision = HakimDecision.WAIT,
                direction = chosenDir,
                reason = "Baru ${agreeing.size}/${config.minFamiliesAgreed} keluarga sepakat ${chosenDir.label} — TUNGGU.",
                costToSlRatio = ratio,
                agreeingFamilyCount = agreeing.size,
                conflictingFamilyCount = conflictCount,
                familyVotes = familyVotes,
                avgShrunkExpectancyR = avgShrunkE,
                isShadowMode = shadow
            )
        }

        if (hasHistoricalSamples && avgShrunkE < config.minShrunkExpectancyR) {
            return HakimVerdict(
                decision = HakimDecision.WAIT,
                direction = chosenDir,
                reason = String.format(
                    Locale.US,
                    "Skor expectancy diciutkan negatif (%+.3fR < %+.3fR) — TUNGGU.",
                    avgShrunkE,
                    config.minShrunkExpectancyR
                ),
                costToSlRatio = ratio,
                agreeingFamilyCount = agreeing.size,
                conflictingFamilyCount = conflictCount,
                familyVotes = familyVotes,
                avgShrunkExpectancyR = avgShrunkE,
                isShadowMode = shadow
            )
        }

        return HakimVerdict(
            decision = HakimDecision.ALLOW,
            direction = chosenDir,
            reason = String.format(
                Locale.US,
                "LOLOS (bayangan): %d keluarga sepakat %s · biaya/SL %.3f ≤ %.2f · E_ciut %+.3fR.",
                agreeing.size,
                chosenDir.label,
                ratio,
                config.maxCostToSlRatio,
                avgShrunkE
            ),
            costToSlRatio = ratio,
            agreeingFamilyCount = agreeing.size,
            conflictingFamilyCount = conflictCount,
            familyVotes = familyVotes,
            avgShrunkExpectancyR = avgShrunkE,
            isShadowMode = shadow
        )
    }

    fun sweepCostThresholds(
        candidates: List<HakimTradeCandidate>,
        thresholds: List<Double> = DEFAULT_COST_THRESHOLDS,
        baseConfig: HakimConfig = HakimConfig()
    ): List<HakimThresholdSweepRow> = thresholds.map { threshold ->
        val cfg = baseConfig.copy(maxCostToSlRatio = threshold, shadowMode = true)
        val normalNetRs = ArrayList<Double>()
        val doubleNetRs = ArrayList<Double>()
        for (c in candidates) {
            if (!c.grossR.isFinite() || !c.costPerOzUsd.isFinite() || !c.slDistancePrice.isFinite() || c.slDistancePrice <= 0.0) {
                continue
            }
            val costR = c.costPerOzUsd / c.slDistancePrice
            val v1 = evaluate(c.votes, c.costPerOzUsd, c.slDistancePrice, c.closedBarRegime, c.isClosedBarRegime, cfg)
            if (v1.decision == HakimDecision.ALLOW) {
                normalNetRs.add(c.grossR - costR)
            }
            val v2 = evaluate(c.votes, c.costPerOzUsd * 2.0, c.slDistancePrice, c.closedBarRegime, c.isClosedBarRegime, cfg)
            if (v2.decision == HakimDecision.ALLOW) {
                doubleNetRs.add(c.grossR - costR * 2.0)
            }
        }
        HakimThresholdSweepRow(
            threshold = threshold,
            normalCost = summarizeOutcomes(normalNetRs),
            doubleCost = summarizeOutcomes(doubleNetRs)
        )
    }

    fun summarizeOutcomes(netRList: List<Double>): HakimOutcomeSummary {
        val clean = netRList.filter { it.isFinite() }
        if (clean.isEmpty()) {
            return HakimOutcomeSummary(acceptedTrades = 0, totalNetR = 0.0, expectancyR = 0.0, profitFactor = 0.0)
        }
        val total = clean.sum()
        val grossWin = clean.filter { it > 0.0 }.sum()
        val grossLoss = clean.filter { it < 0.0 }.sumOf { abs(it) }
        val pf = when {
            grossLoss > 1e-9 -> grossWin / grossLoss
            grossWin > 0.0 -> 9.99
            else -> 0.0
        }
        return HakimOutcomeSummary(
            acceptedTrades = clean.size,
            totalNetR = total,
            expectancyR = total / clean.size.toDouble(),
            profitFactor = pf
        )
    }

    fun shouldActivateLive(
        baselineNormal: HakimOutcomeSummary,
        baselineDouble: HakimOutcomeSummary,
        hakimNormal: HakimOutcomeSummary,
        hakimDouble: HakimOutcomeSummary
    ): HakimActivationGate {
        if (hakimNormal.acceptedTrades < MIN_OOS_TRADES_FOR_ACTIVATION ||
            hakimDouble.acceptedTrades < MIN_OOS_TRADES_FOR_ACTIVATION
        ) {
            return HakimActivationGate(
                canActivate = false,
                reason = "Tetap mode bayangan: transaksi OOS belum mencapai $MIN_OOS_TRADES_FOR_ACTIVATION (1×: ${hakimNormal.acceptedTrades}, 2×: ${hakimDouble.acceptedTrades})."
            )
        }
        val beatsNormal = hakimNormal.expectancyR > baselineNormal.expectancyR &&
            hakimNormal.profitFactor > baselineNormal.profitFactor
        val beatsDouble = hakimDouble.expectancyR > baselineDouble.expectancyR &&
            hakimDouble.profitFactor > baselineDouble.profitFactor &&
            hakimDouble.profitFactor > MIN_PF_AT_2X_COST

        return if (beatsNormal && beatsDouble) {
            HakimActivationGate(
                canActivate = true,
                reason = "HAKIM memenuhi syarat aktivasi OOS (≥$MIN_OOS_TRADES_FOR_ACTIVATION trade, unggul pada biaya 1× dan 2×, PF 2× > $MIN_PF_AT_2X_COST)."
            )
        } else {
            HakimActivationGate(
                canActivate = false,
                reason = "Tetap mode bayangan: belum unggul secara konsisten atas baseline pada biaya 1× dan 2× (PF 2× harus > $MIN_PF_AT_2X_COST)."
            )
        }
    }
}
