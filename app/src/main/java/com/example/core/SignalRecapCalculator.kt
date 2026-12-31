package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

enum class RecapPeriod(val label: String) {
    TODAY("Hari Ini"),
    DAYS_7("7 Hari"),
    DAYS_30("30 Hari"),
    ALL("Semua")
}

@Immutable
data class PlaybookRecapRow(
    val playbook: PlaybookType,
    val totalClosed: Int,
    val wins: Int,
    val losses: Int,
    val breakevens: Int,
    val timeStops: Int,
    val winRatePct: Double,
    val netR: Double
)

@Immutable
data class SessionRecapRow(
    val session: MarketSession,
    val shortLabel: String,
    val totalClosed: Int,
    val wins: Int,
    val losses: Int,
    val winRatePct: Double,
    val netR: Double
)

@Immutable
data class SignalRecapSummary(
    val period: RecapPeriod,
    val totalSignals: Int = 0,
    val activeCount: Int = 0,
    val closedCount: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val breakevens: Int = 0,
    val timeStops: Int = 0,
    val expiredCount: Int = 0,
    val winRatePct: Double = 0.0,
    val profitFactor: Double = 0.0,
    val totalNetR: Double = 0.0,
    val expectancyR: Double = 0.0,
    val maxDrawdownR: Double = 0.0,
    val bestWinStreak: Int = 0,
    val worstLossStreak: Int = 0,
    val buyClosed: Int = 0,
    val buyNetR: Double = 0.0,
    val sellClosed: Int = 0,
    val sellNetR: Double = 0.0,
    val playbookRows: List<PlaybookRecapRow> = emptyList(),
    val sessionRows: List<SessionRecapRow> = emptyList(),
    val equityCurveR: List<Double> = emptyList(),
    val legacyBeWarningCount: Int = 0
)

/**
 * Pure Kotlin calculator computing auditable signal performance recaps from Room history.
 * Zero external API calls, zero approximations — uses exact realizedR (or fallback netRr / -1.0 / -0.15).
 */
object SignalRecapCalculator {

    const val LEGACY_BE_FIX_EPOCH_MS = 1_798_526_400_000L // 2026-12-29T06:40:00Z (FASE 1 false-BE fix)

    private val CLOSED_STATUSES = setOf(
        SignalStatus.WIN,
        SignalStatus.LOSS,
        SignalStatus.BREAKEVEN,
        SignalStatus.TIME_STOP
    )

    fun startOfPeriodMs(period: RecapPeriod, nowMs: Long): Long {
        return when (period) {
            RecapPeriod.ALL -> 0L
            RecapPeriod.DAYS_7 -> nowMs - 7L * 24L * 60L * 60L * 1000L
            RecapPeriod.DAYS_30 -> nowMs - 30L * 24L * 60L * 60L * 1000L
            RecapPeriod.TODAY -> {
                val cal = Calendar.getInstance(MarketSessionClock.ROLLOVER_TIME_ZONE).apply {
                    timeInMillis = nowMs
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                cal.timeInMillis
            }
        }
    }

    fun compute(
        signals: List<TradingSignal>,
        period: RecapPeriod,
        nowMs: Long
    ): SignalRecapSummary {
        val cutoffMs = startOfPeriodMs(period, nowMs)
        val scoped = signals
            .filter { it.timestampMs >= cutoffMs }
            .sortedBy { it.timestampMs }

        val activeCount = scoped.count { it.status == SignalStatus.ACTIVE || it.status == SignalStatus.EXECUTED }
        val expiredCount = scoped.count { it.status == SignalStatus.EXPIRED }
        val closed = scoped.filter { it.status in CLOSED_STATUSES }

        var wins = 0
        var losses = 0
        var breakevens = 0
        var legacyBeWarningCount = 0
        var timeStops = 0
        var sumWinR = 0.0
        var sumLossR = 0.0
        var equityR = 0.0
        var peakR = 0.0
        var maxDdR = 0.0
        var curWinStreak = 0
        var bestWinStreak = 0
        var curLossStreak = 0
        var worstLossStreak = 0
        var buyClosed = 0
        var buyNetR = 0.0
        var sellClosed = 0
        var sellNetR = 0.0

        val curve = ArrayList<Double>(closed.size + 1)
        curve.add(0.0)

        closed.forEach { sig ->
            val r = realizedRFor(sig)
            when (sig.status) {
                SignalStatus.WIN -> {
                    wins++
                    if (r >= 0.0) sumWinR += r else sumLossR += abs(r)
                    curWinStreak++
                    curLossStreak = 0
                    if (curWinStreak > bestWinStreak) bestWinStreak = curWinStreak
                }
                SignalStatus.LOSS -> {
                    losses++
                    if (r >= 0.0) sumWinR += r else sumLossR += abs(r)
                    curLossStreak++
                    curWinStreak = 0
                    if (curLossStreak > worstLossStreak) worstLossStreak = curLossStreak
                }
                SignalStatus.BREAKEVEN -> {
                    breakevens++
                    if (sig.timestampMs < LEGACY_BE_FIX_EPOCH_MS) legacyBeWarningCount++
                    if (r >= 0.0) sumWinR += r else sumLossR += abs(r)
                    curWinStreak = 0
                    curLossStreak = 0
                }
                SignalStatus.TIME_STOP -> {
                    timeStops++
                    if (r >= 0.0) sumWinR += r else sumLossR += abs(r)
                    curWinStreak = 0
                    curLossStreak = 0
                }
                else -> Unit
            }

            if (sig.direction == SignalDirection.BUY) {
                buyClosed++
                buyNetR += r
            } else {
                sellClosed++
                sellNetR += r
            }

            equityR += r
            if (equityR > peakR) peakR = equityR
            val dd = peakR - equityR
            if (dd > maxDdR) maxDdR = dd
            curve.add(equityR)
        }

        val decisive = wins + losses
        val winRatePct = if (decisive > 0) (wins.toDouble() / decisive.toDouble()) * 100.0 else 0.0
        val profitFactor = when {
            sumLossR > 1e-6 -> sumWinR / sumLossR
            sumWinR > 0.0 -> 9.99
            else -> 0.0
        }
        val expectancyR = if (closed.isNotEmpty()) equityR / closed.size.toDouble() else 0.0

        val playbookRows = PlaybookType.entries.map { pb ->
            val pbClosed = closed.filter { it.playbook == pb && !it.idempotencyKey.startsWith("V2H1|") }
            val pbWins = pbClosed.count { it.status == SignalStatus.WIN }
            val pbLosses = pbClosed.count { it.status == SignalStatus.LOSS }
            val pbBe = pbClosed.count { it.status == SignalStatus.BREAKEVEN }
            val pbTs = pbClosed.count { it.status == SignalStatus.TIME_STOP }
            val pbDecisive = pbWins + pbLosses
            val pbWr = if (pbDecisive > 0) (pbWins.toDouble() / pbDecisive.toDouble()) * 100.0 else 0.0
            val pbNetR = pbClosed.sumOf { realizedRFor(it) }
            PlaybookRecapRow(
                playbook = pb,
                totalClosed = pbClosed.size,
                wins = pbWins,
                losses = pbLosses,
                breakevens = pbBe,
                timeStops = pbTs,
                winRatePct = pbWr,
                netR = pbNetR
            )
        }

        val trackedSessions = listOf(
            MarketSession.ASIA_ACCUMULATION to "ASIA",
            MarketSession.LONDON_KILLZONE to "LONDON",
            MarketSession.LDN_NY_OVERLAP to "OVERLAP",
            MarketSession.NY_LATE_DRAIN to "NY LATE"
        )
        val sessionRows = trackedSessions.map { (sess, shortLabel) ->
            val sessClosed = closed.filter { MarketSessionClock.currentSession(it.timestampMs) == sess }
            val sWins = sessClosed.count { it.status == SignalStatus.WIN }
            val sLosses = sessClosed.count { it.status == SignalStatus.LOSS }
            val sDecisive = sWins + sLosses
            val sWr = if (sDecisive > 0) (sWins.toDouble() / sDecisive.toDouble()) * 100.0 else 0.0
            val sNetR = sessClosed.sumOf { realizedRFor(it) }
            SessionRecapRow(
                session = sess,
                shortLabel = shortLabel,
                totalClosed = sessClosed.size,
                wins = sWins,
                losses = sLosses,
                winRatePct = sWr,
                netR = sNetR
            )
        }

        return SignalRecapSummary(
            period = period,
            totalSignals = scoped.size,
            activeCount = activeCount,
            closedCount = closed.size,
            wins = wins,
            losses = losses,
            breakevens = breakevens,
            timeStops = timeStops,
            expiredCount = expiredCount,
            winRatePct = winRatePct,
            profitFactor = profitFactor,
            totalNetR = equityR,
            expectancyR = expectancyR,
            maxDrawdownR = maxDdR,
            bestWinStreak = bestWinStreak,
            worstLossStreak = worstLossStreak,
            buyClosed = buyClosed,
            buyNetR = buyNetR,
            sellClosed = sellClosed,
            sellNetR = sellNetR,
            playbookRows = playbookRows,
            sessionRows = sessionRows,
            equityCurveR = curve,
            legacyBeWarningCount = legacyBeWarningCount
        )
    }

    private fun realizedRFor(sig: TradingSignal): Double {
        val explicit = sig.realizedR
        if (explicit != null && explicit.isFinite()) return explicit
        return when (sig.status) {
            SignalStatus.WIN -> sig.netRr.coerceAtLeast(0.0)
            SignalStatus.LOSS -> -1.0
            SignalStatus.TIME_STOP -> -0.15
            else -> 0.0
        }
    }
}
