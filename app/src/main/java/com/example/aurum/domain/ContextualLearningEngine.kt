package com.example.aurum.domain

import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.PlaybookType
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.TradingSignal
import kotlin.math.abs
import kotlin.math.exp

enum class ContextVerdict(val badge: String) {
    ELITE("UNGGUL"),
    NEUTRAL("NETRAL"),
    QUARANTINE("KARANTINA"),
}

data class ContextEdgeCell(
    val label: String,
    val trades: Int,
    val wins: Int,
    val losses: Int,
    val netR: Double,
    val shrunkExpectancyR: Double,
    val confidenceWeight: Double, // Bayesian multiplicative weight in [0.40, 1.50]
    val verdict: ContextVerdict,
)

enum class SystemMaturityLevel(val levelNumber: Int, val title: String) {
    LEVEL_1(1, "Kalibrasi Awal"),
    LEVEL_2(2, "Pengenal Pola"),
    LEVEL_3(3, "Spesialis Rezim"),
    LEVEL_4(4, "Adaptif Penuh"),
}

data class LearningMemorySnapshot(
    val level: SystemMaturityLevel = SystemMaturityLevel.LEVEL_1,
    val maturityProgressPct: Int = 0,
    val totalClosedLearned: Int = 0,
    val activeRegimesCovered: Int = 0,
    val activeSessionsCovered: Int = 0,
    val topEdgeCells: List<ContextEdgeCell> = emptyList(),
    val quarantineCells: List<ContextEdgeCell> = emptyList(),
    val bestDirectionLabel: String = "Seimbang",
    val summaryLine: String = "Setiap trade tertutup di Vault otomatis melatih bobot konteks sesi, rezim, dan playbook.",
)

/**
 * Pure Bayesian contextual learner that continuously improves over time from real VaultDatabase outcomes.
 *
 * Uses strong prior shrinkage (pseudo-count = 8) so lucky/unlucky streaks of 2–3 trades
 * never corrupt its judgment, while genuine structural edges sharpen naturally at 15, 30, and 60+ trades.
 */
object ContextualLearningEngine {
    private const val PRIOR_WEIGHT = 8.0
    private const val MIN_TRADES_FOR_VERDICT = 5

    private val CLOSED_STATUSES = setOf(
        SignalStatus.WIN,
        SignalStatus.LOSS,
        SignalStatus.BREAKEVEN,
        SignalStatus.TIME_STOP,
    )

    fun analyze(signals: List<TradingSignal>): LearningMemorySnapshot {
        val closed = signals.filter { it.status in CLOSED_STATUSES }
        if (closed.isEmpty()) return LearningMemorySnapshot()

        val n = closed.size
        val distinctRegimes = closed.map { it.regime }.toSet().size
        val distinctSessions = closed.map { it.session }.toSet().size

        // Group 1: Session × Playbook
        val sessionPlaybookCells = closed
            .groupBy { it.session to it.playbook }
            .map { (key, list) ->
                buildCell(
                    label = "${shortSession(key.first)} • ${shortPlaybook(key.second)}",
                    list = list,
                )
            }

        // Group 2: Regime × Direction
        val regimeDirCells = closed
            .groupBy { it.regime to it.direction }
            .map { (key, list) ->
                buildCell(
                    label = "${shortRegime(key.first)} • ${key.second.name}",
                    list = list,
                )
            }

        val allCells = (sessionPlaybookCells + regimeDirCells)
        val topEdges = allCells
            .filter { it.verdict == ContextVerdict.ELITE }
            .sortedByDescending { it.shrunkExpectancyR }
            .take(3)
        val quarantined = allCells
            .filter { it.verdict == ContextVerdict.QUARANTINE }
            .sortedBy { it.shrunkExpectancyR }
            .take(3)

        // Direction tilt discovery
        val buyTrades = closed.filter { it.direction == SignalDirection.BUY }
        val sellTrades = closed.filter { it.direction == SignalDirection.SELL }
        val buyE = shrunkExpectancy(buyTrades)
        val sellE = shrunkExpectancy(sellTrades)
        val bestDir = when {
            buyTrades.size < 4 && sellTrades.size < 4 -> "Seimbang"
            buyE - sellE > 0.12 -> "BUY unggul (${fmtSign2(buyE)}R)"
            sellE - buyE > 0.12 -> "SELL unggul (${fmtSign2(sellE)}R)"
            else -> "Seimbang"
        }

        // Honest Maturity Level & Progress (0..100%) based on real experience breadth
        val scoreCount = (n.coerceAtMost(60).toDouble() / 60.0) * 65.0
        val scoreRegime = (distinctRegimes.coerceAtMost(4).toDouble() / 4.0) * 20.0
        val scoreSession = (distinctSessions.coerceAtMost(4).toDouble() / 4.0) * 15.0
        val maturityPct = (scoreCount + scoreRegime + scoreSession).toInt().coerceIn(1, 100)

        val level = when {
            n >= 60 && distinctRegimes >= 3 && distinctSessions >= 3 -> SystemMaturityLevel.LEVEL_4
            n >= 30 && distinctRegimes >= 2 -> SystemMaturityLevel.LEVEL_3
            n >= 10 -> SystemMaturityLevel.LEVEL_2
            else -> SystemMaturityLevel.LEVEL_1
        }

        val summary = when {
            topEdges.isNotEmpty() && quarantined.isNotEmpty() ->
                "Memori aktif dari $n trade: ${topEdges.size} zona unggulan ditemukan & ${quarantined.size} zona lemah otomatis dikarantina."
            topEdges.isNotEmpty() ->
                "Memori aktif dari $n trade: fokus ulang ke ${topEdges.first().label} (${fmtSign2(topEdges.first().shrunkExpectancyR)}R)."
            quarantined.isNotEmpty() ->
                "Memori aktif dari $n trade: waspadai ${quarantined.first().label} (${fmtSign2(quarantined.first().shrunkExpectancyR)}R)."
            else ->
                "Belajar dari $n trade lintas $distinctRegimes rezim & $distinctSessions sesi. Butuh ≥5 trade/konteks untuk pemisahan unggul vs karantina."
        }

        return LearningMemorySnapshot(
            level = level,
            maturityProgressPct = maturityPct,
            totalClosedLearned = n,
            activeRegimesCovered = distinctRegimes,
            activeSessionsCovered = distinctSessions,
            topEdgeCells = topEdges,
            quarantineCells = quarantined,
            bestDirectionLabel = bestDir,
            summaryLine = summary,
        )
    }

    private fun buildCell(label: String, list: List<TradingSignal>): ContextEdgeCell {
        val wins = list.count { it.status == SignalStatus.WIN }
        val losses = list.count { it.status == SignalStatus.LOSS }
        val netR = list.sumOf { realizedRFor(it) }
        val shrunkE = netR / (list.size.toDouble() + PRIOR_WEIGHT)
        val weight = exp((shrunkE * 1.15).coerceIn(-0.9, 0.41)).coerceIn(0.40, 1.50)

        val verdict = when {
            list.size < MIN_TRADES_FOR_VERDICT -> ContextVerdict.NEUTRAL
            shrunkE >= 0.12 && weight >= 1.12 -> ContextVerdict.ELITE
            shrunkE <= -0.10 && weight <= 0.89 -> ContextVerdict.QUARANTINE
            else -> ContextVerdict.NEUTRAL
        }

        return ContextEdgeCell(
            label = label,
            trades = list.size,
            wins = wins,
            losses = losses,
            netR = netR,
            shrunkExpectancyR = shrunkE,
            confidenceWeight = weight,
            verdict = verdict,
        )
    }

    private fun shrunkExpectancy(list: List<TradingSignal>): Double {
        if (list.isEmpty()) return 0.0
        val netR = list.sumOf { realizedRFor(it) }
        return netR / (list.size.toDouble() + PRIOR_WEIGHT)
    }

    private fun realizedRFor(sig: TradingSignal): Double {
        val explicit = sig.realizedR
        if (explicit != null && explicit.isFinite()) return explicit
        return when (sig.status) {
            SignalStatus.WIN -> if (sig.netRr.isFinite()) sig.netRr.coerceAtLeast(0.0) else 0.0
            SignalStatus.LOSS -> -1.0
            SignalStatus.TIME_STOP -> -0.15
            else -> 0.0
        }
    }

    private fun shortSession(session: MarketSession): String = when (session) {
        MarketSession.LDN_NY_OVERLAP -> "LDN-NY"
        MarketSession.LONDON_KILLZONE -> "London"
        MarketSession.ASIA_ACCUMULATION -> "Asia"
        MarketSession.NY_LATE_DRAIN -> "NY Akhir"
        MarketSession.ROLLOVER_BLACKOUT -> "Rollover"
        MarketSession.WEEKEND_STANDBY -> "Weekend"
        MarketSession.INTER_SESSION -> "Transisi"
    }

    private fun shortRegime(regime: MarketRegime): String = regime.name
        .lowercase()
        .replace('_', ' ')
        .replaceFirstChar { it.uppercase() }

    private fun shortPlaybook(playbook: PlaybookType): String = playbook.code

    private fun fmtSign2(v: Double): String = String.format(java.util.Locale.US, "%+.2f", v)
}
