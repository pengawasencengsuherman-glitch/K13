package com.example.core

import java.util.Locale

enum class SignalSortOrder(val label: String) {
    NEWEST("Terbaru"),
    HIGHEST_RR("RR Tertinggi"),
    LARGEST_LOT("Lot Terbesar"),
}

data class RegimePerformanceRow(
    val regime: MarketRegime,
    val totalSignals: Int,
    val activeCount: Int,
    val closedCount: Int,
    val wins: Int,
    val losses: Int,
    val winRatePct: Double,
    val netR: Double
)

object SignalFilterHelper {

    val filterTags: List<String> = listOf(
        "SEMUA", "AKTIF", "SELESAI", "WIN", "LOSS", "BE", "BUY", "SELL", "PB A", "PB B", "PB C", "PB D"
    )

    fun filterAndSort(
        signals: List<TradingSignal>,
        filterTag: String,
        query: String = "",
        sortOrder: SignalSortOrder = SignalSortOrder.NEWEST,
        regimeFilter: MarketRegime? = null,
    ): List<TradingSignal> {
        val byRegime = if (regimeFilter == null) {
            signals
        } else {
            signals.filter { it.regime == regimeFilter }
        }
        val byTag = when (filterTag) {
            "BUY" -> byRegime.filter { it.direction == SignalDirection.BUY }
            "SELL" -> byRegime.filter { it.direction == SignalDirection.SELL }
            "AKTIF" -> byRegime.filter { it.status == SignalStatus.ACTIVE || it.status == SignalStatus.EXECUTED }
            "SELESAI" -> byRegime.filter {
                it.status == SignalStatus.WIN || it.status == SignalStatus.LOSS ||
                    it.status == SignalStatus.BREAKEVEN || it.status == SignalStatus.TIME_STOP
            }
            "WIN" -> byRegime.filter { it.status == SignalStatus.WIN }
            "LOSS" -> byRegime.filter { it.status == SignalStatus.LOSS }
            "BE" -> byRegime.filter { it.status == SignalStatus.BREAKEVEN }
            "PB A" -> byRegime.filter { it.playbook == PlaybookType.A_TREND }
            "PB B" -> byRegime.filter { it.playbook == PlaybookType.B_SWEEP }
            "PB C" -> byRegime.filter { it.playbook == PlaybookType.C_MEAN_REV }
            "PB D" -> byRegime.filter { it.playbook == PlaybookType.D_BREAKOUT }
            else -> byRegime
        }

        val needle = query.trim().lowercase(Locale.US)
        val byQuery = if (needle.isEmpty()) {
            byTag
        } else {
            byTag.filter { sig ->
                val priceBlob = String.format(
                    Locale.US,
                    "%.2f %.2f %.2f %.2f",
                    sig.entryPrice, sig.stopLoss, sig.tp1Price, sig.suggestedLots
                )
                sig.idempotencyKey.lowercase(Locale.US).contains(needle) ||
                    sig.playbook.code.lowercase(Locale.US).contains(needle) ||
                    sig.playbook.title.lowercase(Locale.US).contains(needle) ||
                    sig.direction.label.lowercase(Locale.US).contains(needle) ||
                    sig.status.label.lowercase(Locale.US).contains(needle) ||
                    sig.regime.shortLabel.lowercase(Locale.US).contains(needle) ||
                    sig.rationale.lowercase(Locale.US).contains(needle) ||
                    priceBlob.contains(needle)
            }
        }

        return when (sortOrder) {
            SignalSortOrder.NEWEST -> byQuery.sortedByDescending { it.timestampMs }
            SignalSortOrder.HIGHEST_RR -> byQuery.sortedWith(
                compareByDescending<TradingSignal> { it.netRr }.thenByDescending { it.timestampMs }
            )
            SignalSortOrder.LARGEST_LOT -> byQuery.sortedWith(
                compareByDescending<TradingSignal> { it.suggestedLots }.thenByDescending { it.timestampMs }
            )
        }
    }

    fun computeRegimeStats(signals: List<TradingSignal>): List<RegimePerformanceRow> {
        return MarketRegime.entries.map { regime ->
            val group = signals.filter { it.regime == regime }
            val activeCount = group.count { it.status == SignalStatus.ACTIVE || it.status == SignalStatus.EXECUTED }
            val closed = group.filter {
                it.status == SignalStatus.WIN || it.status == SignalStatus.LOSS ||
                    it.status == SignalStatus.BREAKEVEN || it.status == SignalStatus.TIME_STOP
            }
            val wins = closed.count { it.status == SignalStatus.WIN }
            val losses = closed.count { it.status == SignalStatus.LOSS }
            val decisive = wins + losses
            val winRatePct = if (decisive > 0) (wins.toDouble() / decisive.toDouble()) * 100.0 else 0.0
            val netR = closed.sumOf { sig ->
                sig.realizedR ?: when (sig.status) {
                    SignalStatus.WIN -> sig.netRr
                    SignalStatus.LOSS -> -1.0
                    SignalStatus.TIME_STOP -> -0.15
                    else -> 0.0
                }
            }
            RegimePerformanceRow(
                regime = regime,
                totalSignals = group.size,
                activeCount = activeCount,
                closedCount = closed.size,
                wins = wins,
                losses = losses,
                winRatePct = winRatePct,
                netR = netR
            )
        }
    }
}
