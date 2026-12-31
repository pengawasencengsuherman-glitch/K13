package com.example.core

import androidx.compose.runtime.Immutable
import org.json.JSONObject
import java.util.Locale
import kotlin.math.exp

@Immutable
data class EnginePerfStat(
    val wins: Int = 0,
    val losses: Int = 0,
    val breakevens: Int = 0,
    val netR: Double = 0.0
) {
    val totalDecisive: Int get() = wins + losses
    val totalAll: Int get() = wins + losses + breakevens
    val expectancyR: Double get() = if (totalAll > 0) netR / totalAll else 0.0

    /**
     * Bounded Bayesian-shrunk Multiplicative-Weights multiplier in [0.55, 1.45].
     * Stays neutral (1.00) until at least 3 decisive shadow trades exist for this engine,
     * and applies pseudo-count shrinkage so small samples cannot swing weights violently.
     */
    fun weightMultiplier(): Double {
        if (totalDecisive < 3) return 1.0
        val priorWeight = 16.0
        val n = totalDecisive.toDouble()
        val shrunkWinRate = (wins.toDouble() + priorWeight * 0.45) / (n + priorWeight)
        val rawAvgR = if (totalAll > 0) (netR / totalAll.toDouble()).coerceIn(-1.5, 1.5) else 0.0
        val shrunkExpectancy = rawAvgR * (totalAll.toDouble() / (totalAll.toDouble() + priorWeight))
        val signal = (shrunkWinRate - 0.45) * 1.15 + shrunkExpectancy * 0.32
        return exp(signal.coerceIn(-0.6, 0.4)).coerceIn(0.55, 1.45)
    }
}

/**
 * Online lightweight adaptive weighting across all 11 engines.
 * Zero external servers, zero heavy ML libraries — pure Bayesian/multiplicative feedback.
 */
object AdaptiveWeightTracker {
    val ENGINE_IDS = listOf(
        "BOCPDH", "DFAOU", "EVTGPD", "VARVR", "HMM3", "GOERTZ",
        "VPINK", "MARKOV", "THEILS", "PERME", "CUSUM"
    )

    fun emptyMap(): Map<String, EnginePerfStat> = ENGINE_IDS.associateWith { EnginePerfStat() }

    fun recordOutcome(
        current: Map<String, EnginePerfStat>,
        participatingEngines: Set<String>,
        realizedR: Double
    ): Map<String, EnginePerfStat> {
        if (!realizedR.isFinite()) return current
        val next = current.toMutableMap()
        ENGINE_IDS.forEach { id ->
            if (id in participatingEngines) {
                val old = next[id] ?: EnginePerfStat()
                next[id] = when {
                    realizedR > 0.05 -> old.copy(wins = old.wins + 1, netR = old.netR + realizedR)
                    realizedR < -0.05 -> old.copy(losses = old.losses + 1, netR = old.netR + realizedR)
                    else -> old.copy(breakevens = old.breakevens + 1, netR = old.netR + realizedR)
                }
            }
        }
        return next
    }

    fun multipliers(stats: Map<String, EnginePerfStat>): Map<String, Double> =
        ENGINE_IDS.associateWith { id -> (stats[id] ?: EnginePerfStat()).weightMultiplier() }

    /**
     * Combines confluence shadow outcomes (weight 1.0) with independent solo engine outcomes
     * (weight 0.6) so persistently losing engines decay promptly even when confluence is rare.
     */
    fun blendForWeighting(
        confluenceStats: Map<String, EnginePerfStat>,
        soloStats: Map<String, EnginePerfStat>,
        soloWeight: Double = 0.60
    ): Map<String, EnginePerfStat> = ENGINE_IDS.associateWith { id ->
        val c = confluenceStats[id] ?: EnginePerfStat()
        val s = soloStats[id] ?: EnginePerfStat()
        if (s.totalAll <= 0) {
            c
        } else {
            val w = soloWeight.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.60
            EnginePerfStat(
                wins = (c.wins + Math.round(s.wins.coerceAtLeast(0) * w).toInt()).coerceAtLeast(0),
                losses = (c.losses + Math.round(s.losses.coerceAtLeast(0) * w).toInt()).coerceAtLeast(0),
                breakevens = (c.breakevens + Math.round(s.breakevens.coerceAtLeast(0) * w).toInt()).coerceAtLeast(0),
                netR = (if (c.netR.isFinite()) c.netR else 0.0) + (if (s.netR.isFinite()) s.netR * w else 0.0)
            )
        }
    }

    @Immutable
    data class CalibrationHealth(
        val calibratedCount: Int,
        val totalEngines: Int,
        val avgMultiplier: Double,
        val bestEngineId: String?,
        val worstEngineId: String?
    )

    fun calibrationHealth(stats: Map<String, EnginePerfStat>): CalibrationHealth {
        val mults = multipliers(stats)
        val calibrated = ENGINE_IDS.filter { (stats[it]?.totalDecisive ?: 0) >= 3 }
        val avg = if (mults.isNotEmpty()) mults.values.average() else 1.0
        val best = calibrated.maxByOrNull { mults[it] ?: 1.0 }
        val worst = calibrated.minByOrNull { mults[it] ?: 1.0 }
        return CalibrationHealth(
            calibratedCount = calibrated.size,
            totalEngines = ENGINE_IDS.size,
            avgMultiplier = if (avg.isFinite()) avg else 1.0,
            bestEngineId = best,
            worstEngineId = worst
        )
    }

    fun formatSummary(stats: Map<String, EnginePerfStat>): String {
        val health = calibrationHealth(stats)
        if (health.calibratedCount == 0) {
            return "Bobot adaptif: 1.00× netral (kalibrasi aktif setelah ≥3 shadow/mesin)."
        }
        return ENGINE_IDS.joinToString(" · ") { id ->
            val short = when (id) {
                "BOCPDH" -> "BCP"
                "DFAOU" -> "DFA"
                "EVTGPD" -> "EVT"
                "VARVR" -> "VR"
                "HMM3" -> "HMM"
                "GOERTZ" -> "GRZ"
                "VPINK" -> "VPN"
                "MARKOV" -> "MKV"
                "THEILS" -> "THS"
                "PERME" -> "PME"
                "CUSUM" -> "CSM"
                else -> id.take(3)
            }
            val m = (stats[id] ?: EnginePerfStat()).weightMultiplier()
            String.format(Locale.US, "%s %.2f×", short, m)
        }
    }

    fun serialize(stats: Map<String, EnginePerfStat>): String {
        val root = JSONObject()
        ENGINE_IDS.forEach { id ->
            val s = stats[id] ?: EnginePerfStat()
            root.put(
                id,
                JSONObject()
                    .put("w", s.wins)
                    .put("l", s.losses)
                    .put("b", s.breakevens)
                    .put("r", if (s.netR.isFinite()) s.netR else 0.0)
            )
        }
        return root.toString()
    }

    fun deserialize(raw: String?): Map<String, EnginePerfStat> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            ENGINE_IDS.associateWith { id ->
                val obj = root.optJSONObject(id)
                if (obj == null) EnginePerfStat()
                else EnginePerfStat(
                    wins = obj.optInt("w", 0).coerceAtLeast(0),
                    losses = obj.optInt("l", 0).coerceAtLeast(0),
                    breakevens = obj.optInt("b", 0).coerceAtLeast(0),
                    netR = obj.optDouble("r", 0.0).let { if (it.isFinite()) it else 0.0 }
                )
            }
        }.getOrDefault(emptyMap())
    }

    /**
     * Strict variant for backup import: returns null on malformed JSON, wrong value types,
     * negative win/loss/BE counts, or non-finite netR values so corrupt backups are rejected
     * instead of silently wiping adaptive weights.
     */
    fun deserializeStrict(raw: String): Map<String, EnginePerfStat>? {
        return try {
            val root = JSONObject(raw)
            val result = LinkedHashMap<String, EnginePerfStat>(ENGINE_IDS.size)
            for (id in ENGINE_IDS) {
                if (!root.has(id) || root.isNull(id)) {
                    result[id] = EnginePerfStat()
                    continue
                }
                val obj = root.optJSONObject(id) ?: return null
                val wins = obj.optInt("w", 0)
                val losses = obj.optInt("l", 0)
                val breakevens = obj.optInt("b", 0)
                val netR = obj.optDouble("r", 0.0)
                if (wins < 0 || losses < 0 || breakevens < 0 || !netR.isFinite()) return null
                result[id] = EnginePerfStat(wins = wins, losses = losses, breakevens = breakevens, netR = netR)
            }
            result
        } catch (_: Exception) {
            null
        }
    }
}