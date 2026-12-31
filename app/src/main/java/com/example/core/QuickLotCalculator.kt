package com.example.core

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.floor

/**
 * Pure Kotlin anti-Martingale auto-lot calculator for quick execution previews
 * on Live Core-4 setups. Strictly enforces 0.25%–0.50% risk cap and NaN/Inf/div0 guards.
 */
@Immutable
data class QuickLotPreview(
    val lots: Double,
    val riskPctApplied: Double,
    val riskUsd: Double,
    val slDistanceUsd: Double,
    val estCostUsdPerLot: Double,
    val isCappedByMinLot: Boolean,
    val isValid: Boolean
)

object QuickLotCalculator {
    const val MIN_ANTI_MARTINGALE_PCT = 0.25
    const val MAX_ANTI_MARTINGALE_PCT = 0.50

    /**
     * Computes a conservative anti-Martingale risk % strictly inside [0.25%, 0.50%]
     * stepping down toward 0.25% after consecutive losses.
     */
    fun effectiveAntiMartingaleRiskPct(
        configuredRiskPct: Double,
        consecutiveLosses: Int
    ): Double {
        val base = if (configuredRiskPct.isFinite()) {
            configuredRiskPct.coerceIn(MIN_ANTI_MARTINGALE_PCT, MAX_ANTI_MARTINGALE_PCT)
        } else {
            MIN_ANTI_MARTINGALE_PCT
        }
        return when {
            consecutiveLosses >= 2 -> MIN_ANTI_MARTINGALE_PCT
            consecutiveLosses == 1 -> ((base + MIN_ANTI_MARTINGALE_PCT) * 0.5)
                .coerceIn(MIN_ANTI_MARTINGALE_PCT, MAX_ANTI_MARTINGALE_PCT)
            else -> base
        }
    }

    fun compute(
        equityUsd: Double,
        entryPrice: Double,
        stopLoss: Double,
        config: EngineConfig,
        spreadUsd: Double = 0.0
    ): QuickLotPreview {
        if (!equityUsd.isFinite() || equityUsd <= 0.0 ||
            !entryPrice.isFinite() || !stopLoss.isFinite() ||
            entryPrice <= 0.0 || stopLoss <= 0.0
        ) {
            return QuickLotPreview(0.0, MIN_ANTI_MARTINGALE_PCT, 0.0, 0.0, 0.0, false, false)
        }
        val slDist = abs(entryPrice - stopLoss)
        val contractOz = config.contractSizeOz.takeIf { it.isFinite() && it > 0.0 } ?: 100.0
        if (!slDist.isFinite() || slDist < 0.05) {
            return QuickLotPreview(0.0, MIN_ANTI_MARTINGALE_PCT, 0.0, slDist, 0.0, false, false)
        }
        val riskPct = effectiveAntiMartingaleRiskPct(config.baseRiskPct, config.consecutiveLosses)
        val riskUsdBudget = equityUsd * (riskPct / 100.0)
        val commissionPerOz = (config.commissionRtPerLot.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0) / contractOz
        val slipPerOz = config.slippageBufferUsd.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val spreadPerOz = spreadUsd.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val effectiveSlPerOz = slDist + spreadPerOz + commissionPerOz + slipPerOz
        if (!effectiveSlPerOz.isFinite() || effectiveSlPerOz <= 0.0) {
            return QuickLotPreview(0.0, riskPct, 0.0, slDist, 0.0, false, false)
        }
        val rawLots = riskUsdBudget / (effectiveSlPerOz * contractOz)
        val step = config.lotStep.takeIf { it.isFinite() && it > 0.0 } ?: 0.01
        val minLot = config.minLot.takeIf { it.isFinite() && it > 0.0 } ?: 0.01
        // Add tiny epsilon before floor to prevent IEEE-754 truncation (e.g. 0.03 / 0.01 -> 2.9999999999999996 -> 0.02)
        val stepCount = floor((rawLots / step) + 1e-9)
        val floored = (stepCount * step).let { raw ->
            java.math.BigDecimal.valueOf(raw)
                .setScale(4, java.math.RoundingMode.HALF_UP)
                .toDouble()
        }
        val isMinCapped = floored + 1e-9 < minLot
        val finalLots = if (isMinCapped) 0.0 else floored.coerceAtLeast(0.0)
        val actualRiskUsd = if (finalLots > 0.0) finalLots * effectiveSlPerOz * contractOz else 0.0
        val estCostPerLot = (spreadPerOz + commissionPerOz + slipPerOz) * contractOz

        return QuickLotPreview(
            lots = finalLots,
            riskPctApplied = riskPct,
            riskUsd = actualRiskUsd,
            slDistanceUsd = slDist,
            estCostUsdPerLot = estCostPerLot,
            isCappedByMinLot = isMinCapped,
            isValid = finalLots > 0.0
        )
    }
}
