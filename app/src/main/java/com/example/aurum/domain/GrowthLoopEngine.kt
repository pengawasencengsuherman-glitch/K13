package com.example.aurum.domain

import com.example.core.SignalStatus
import com.example.core.TradingSignal
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

enum class GrowthGear(val label: String, val badge: String) {
    COMPOUND_BOOST("Akselerasi Majemuk", "BOOST"),
    STANDARD("Pertumbuhan Standar", "STANDAR"),
    RECOVERY("Pemulihan Defensif", "REM"),
    HALT("Berhenti Sementara", "STOP"),
}

/**
 * Live closed-loop compounding snapshot derived directly from VaultDatabase closed signals.
 */
data class GrowthLoopSnapshot(
    val closedTradesCount: Int = 0,
    val recentTradesCount: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val winRatePct: Double = 0.0,
    val expectancyR: Double = 0.0,
    val recentExpectancyR: Double = 0.0,
    val profitFactor: Double = 0.0,
    val avgWinR: Double = 0.0,
    val avgLossR: Double = 1.0,
    val currentWinStreak: Int = 0,
    val currentLossStreak: Int = 0,
    val totalNetR: Double = 0.0,
    val baseEquityUsd: Double = 10_000.0,
    val compoundedEquityUsd: Double = 10_000.0,
    val highWaterMarkUsd: Double = 10_000.0,
    val totalReturnPct: Double = 0.0,
    val currentDrawdownPct: Double = 0.0,
    val dailyLossPct: Double = 0.0,
    val dailyNetPct: Double = 0.0,
    val kellyQuarterPct: Double = 0.0,
    val kellyHalfPct: Double = 0.0,
    val gear: GrowthGear = GrowthGear.STANDARD,
    val recommendedRiskPct: Double = 0.75,
    val riskMultiplier: Double = 1.0,
    val projected20TradeGrowthPct: Double = 0.0,
    val realizedRDistribution: List<Double> = emptyList(),
    val statusSummary: String = "Menunggu minimal 10 trade tertutup di Vault untuk kalibrasi otomatis.",
    val hasEmpiricalEdge: Boolean = false,
    val canUseRealMonteCarlo: Boolean = false,
)

/**
 * Asymmetric Anti-Martingale Compounding Engine.
 * Goal: Maximize geometric capital growth during proven positive-expectancy regimes
 * while throttling down rapidly during drawdowns or cold streaks so gains keep compounding.
 */
object GrowthLoopEngine {
    private const val MIN_TRADES_FOR_REAL_MC = 10
    private const val MIN_TRADES_FOR_BOOST = 15
    private const val MAX_SAFE_GROWTH_RISK_PCT = 1.50
    private const val MIN_FLOOR_RISK_PCT = 0.25

    private val CLOSED_STATUSES = setOf(
        SignalStatus.WIN,
        SignalStatus.LOSS,
        SignalStatus.BREAKEVEN,
        SignalStatus.TIME_STOP,
    )

    fun evaluate(
        signals: List<TradingSignal>,
        baseEquityUsd: Double,
        baseRiskPct: Double,
        dailyLimitPct: Double,
        mcP95DrawdownPct: Double,
        slippageRatio: Double,
        nowMs: Long = System.currentTimeMillis(),
    ): GrowthLoopSnapshot {
        val inputsInvalid = !baseEquityUsd.isFinite() ||
            !baseRiskPct.isFinite() ||
            !dailyLimitPct.isFinite() ||
            !mcP95DrawdownPct.isFinite() ||
            !slippageRatio.isFinite() ||
            baseEquityUsd <= 0.0 ||
            baseRiskPct <= 0.0 ||
            dailyLimitPct <= 0.0 ||
            mcP95DrawdownPct <= 0.0
        val safeBaseEquity = if (baseEquityUsd.isFinite()) baseEquityUsd.coerceAtLeast(10.0) else 10_000.0
        val safeBaseRisk = if (baseRiskPct.isFinite()) baseRiskPct.coerceIn(0.10, 2.50) else 0.0

        val closed = signals
            .filter { it.status in CLOSED_STATUSES }
            .sortedBy { it.timestampMs }

        if (closed.isEmpty()) {
            return if (inputsInvalid) {
                GrowthLoopSnapshot(
                    baseEquityUsd = safeBaseEquity,
                    compoundedEquityUsd = safeBaseEquity,
                    highWaterMarkUsd = safeBaseEquity,
                    gear = GrowthGear.HALT,
                    recommendedRiskPct = 0.0,
                    riskMultiplier = 0.0,
                    statusSummary = "Parameter risiko atau batas proteksi tidak valid (NaN/∞/≤0). Sistem gagal-aman (HALT).",
                )
            } else {
                GrowthLoopSnapshot(
                    baseEquityUsd = safeBaseEquity,
                    compoundedEquityUsd = safeBaseEquity,
                    highWaterMarkUsd = safeBaseEquity,
                    recommendedRiskPct = safeBaseRisk.coerceAtMost(1.0),
                    statusSummary = "Belum ada trade tertutup di Vault. Menggunakan risiko dasar ${fmt2(safeBaseRisk)}% sampai data asli terkumpul.",
                )
            }
        }

        val rValues = ArrayList<Double>(closed.size)
        var equity = safeBaseEquity
        var hwm = safeBaseEquity
        var totalNetR = 0.0
        var sumWins = 0.0
        var sumLosses = 0.0
        var wins = 0
        var losses = 0
        var curWinStreak = 0
        var curLossStreak = 0

        val wibTodayStartMs = startOfWibDayMs(nowMs)
        var dailyStartEquity = safeBaseEquity
        var capturedTodayStart = false

        closed.forEach { sig ->
            if (!capturedTodayStart && sig.timestampMs >= wibTodayStartMs) {
                dailyStartEquity = equity
                capturedTodayStart = true
            }
            val r = realizedRFor(sig)
            rValues.add(r)
            totalNetR += r

            when (sig.status) {
                SignalStatus.WIN -> {
                    wins++
                    sumWins += abs(r)
                    curWinStreak++
                    curLossStreak = 0
                }
                SignalStatus.LOSS -> {
                    losses++
                    sumLosses += abs(r)
                    curLossStreak++
                    curWinStreak = 0
                }
                else -> {
                    if (r >= 0.0) sumWins += r else sumLosses += abs(r)
                    curWinStreak = 0
                    curLossStreak = 0
                }
            }

            // Realized compounding equity curve using the actual risk % stored with each signal (or safeBaseRisk fallback)
            val tradeRiskPct = sig.riskPctUsed.takeIf { it.isFinite() && it in 0.05..3.0 } ?: safeBaseRisk
            equity *= (1.0 + (tradeRiskPct / 100.0) * r).coerceAtLeast(0.05)
            if (equity > hwm) hwm = equity
        }

        if (!capturedTodayStart) {
            dailyStartEquity = equity
        }

        val totalReturnPct = ((equity - safeBaseEquity) / safeBaseEquity) * 100.0
        val currentDrawdownPct = if (hwm > 1e-6) (((hwm - equity) / hwm) * 100.0).coerceAtLeast(0.0) else 0.0
        val dailyNetPct = if (dailyStartEquity > 1e-6) ((equity - dailyStartEquity) / dailyStartEquity) * 100.0 else 0.0
        val dailyLossPct = (-dailyNetPct).coerceAtLeast(0.0)

        val decisive = wins + losses
        val winRatePct = if (decisive > 0) (wins.toDouble() / decisive.toDouble()) * 100.0 else 0.0
        val expectancyR = rValues.average()
        val recentSlice = rValues.takeLast(min(10, rValues.size))
        val recentExpectancyR = recentSlice.average()
        val profitFactor = when {
            sumLosses > 1e-6 -> sumWins / sumLosses
            sumWins > 0.0 -> 9.99
            else -> 0.0
        }
        val avgWinR = if (wins > 0) sumWins / wins else 0.0
        val avgLossR = if (losses > 0) sumLosses / losses else 1.0

        // Empirical Kelly fraction from realized Vault distribution
        val p = if (decisive > 0) wins.toDouble() / decisive.toDouble() else 0.0
        val b = if (avgLossR > 1e-6) avgWinR / avgLossR else 0.0
        val fullKellyPct = if (b > 0.0) ((p - (1.0 - p) / b) * 100.0).coerceAtLeast(0.0) else 0.0
        val kellyQuarterPct = (fullKellyPct * 0.25).coerceIn(0.0, MAX_SAFE_GROWTH_RISK_PCT)
        val kellyHalfPct = (fullKellyPct * 0.50).coerceIn(0.0, MAX_SAFE_GROWTH_RISK_PCT)

        val canUseRealMc = closed.size >= MIN_TRADES_FOR_REAL_MC
        val hasEmpiricalEdge = closed.size >= MIN_TRADES_FOR_BOOST && expectancyR > 0.10 && profitFactor >= 1.25

        // Determine asymmetric compounding gear (fail-closed on non-finite or invalid limits)
        val killSwitchHit = inputsInvalid ||
            !dailyLossPct.isFinite() ||
            !currentDrawdownPct.isFinite() ||
            dailyLossPct >= dailyLimitPct ||
            currentDrawdownPct >= mcP95DrawdownPct ||
            slippageRatio >= 1.8

        val gear: GrowthGear
        val multiplier: Double
        val recommendedRiskPct: Double
        val summary: String

        when {
            killSwitchHit -> {
                gear = GrowthGear.HALT
                multiplier = 0.0
                recommendedRiskPct = 0.0
                summary = "Batas proteksi tercapai (DD ${fmt1(currentDrawdownPct)}% / Rugi harian ${fmt1(dailyLossPct)}%). Hentikan entry baru untuk lindungi hasil profit."
            }
            currentDrawdownPct >= 4.0 || curLossStreak >= 3 || (closed.size >= 10 && recentExpectancyR < -0.15) -> {
                gear = GrowthGear.RECOVERY
                multiplier = 0.50
                recommendedRiskPct = (safeBaseRisk * 0.50).coerceIn(MIN_FLOOR_RISK_PCT, 0.75)
                summary = "Anti-Martingale aktif: risiko dipangkas ke ${fmt2(recommendedRiskPct)}% (${fmt1(multiplier)}×) selama fase pemulihan agar drawdown tidak membesar."
            }
            hasEmpiricalEdge && currentDrawdownPct < 2.5 && curLossStreak < 2 -> {
                gear = GrowthGear.COMPOUND_BOOST
                val targetBoost = (safeBaseRisk * 1.35).coerceAtMost(MAX_SAFE_GROWTH_RISK_PCT)
                val kellyCap = if (kellyHalfPct > 0.0) max(kellyQuarterPct, min(targetBoost, kellyHalfPct)) else targetBoost
                recommendedRiskPct = min(targetBoost, kellyCap).coerceIn(safeBaseRisk, MAX_SAFE_GROWTH_RISK_PCT)
                multiplier = recommendedRiskPct / safeBaseRisk
                summary = "Edge terbukti (PF ${fmt2(profitFactor)}, E ${fmtSign2(expectancyR)}R). Akselerasi majemuk ke ${fmt2(recommendedRiskPct)}% dari ekuitas terealisasi ${fmtUsdShort(equity)}!"
            }
            else -> {
                gear = GrowthGear.STANDARD
                val safeTarget = if (canUseRealMc && kellyQuarterPct >= MIN_FLOOR_RISK_PCT) {
                    min(safeBaseRisk, max(kellyQuarterPct, safeBaseRisk * 0.85))
                } else {
                    safeBaseRisk
                }
                recommendedRiskPct = safeTarget.coerceIn(MIN_FLOOR_RISK_PCT, 1.00)
                multiplier = recommendedRiskPct / safeBaseRisk
                summary = if (canUseRealMc) {
                    "Data asli (${closed.size} trade) aktif. Pertumbuhan majemuk stabil pada ${fmt2(recommendedRiskPct)}% • Butuh PF ≥ 1.25 & E > +0.10R untuk mode BOOST."
                } else {
                    "Kalibrasi ${closed.size}/$MIN_TRADES_FOR_REAL_MC trade. Risiko dijaga di ${fmt2(recommendedRiskPct)}% sambil mengumpulkan distribusi R asli."
                }
            }
        }

        // Exact geometric growth projection over next 20 trades using empirical log-return
        val riskFrac = (recommendedRiskPct / 100.0).coerceAtLeast(0.0)
        val projected20Pct = if (riskFrac > 0.0 && rValues.isNotEmpty()) {
            val meanLog = rValues.sumOf { r ->
                ln((1.0 + riskFrac * r).coerceAtLeast(0.05))
            } / rValues.size.toDouble()
            (exp(meanLog * 20.0) - 1.0) * 100.0
        } else {
            0.0
        }

        return GrowthLoopSnapshot(
            closedTradesCount = closed.size,
            recentTradesCount = recentSlice.size,
            wins = wins,
            losses = losses,
            winRatePct = winRatePct,
            expectancyR = expectancyR,
            recentExpectancyR = recentExpectancyR,
            profitFactor = profitFactor,
            avgWinR = avgWinR,
            avgLossR = avgLossR,
            currentWinStreak = curWinStreak,
            currentLossStreak = curLossStreak,
            totalNetR = totalNetR,
            baseEquityUsd = safeBaseEquity,
            compoundedEquityUsd = equity,
            highWaterMarkUsd = hwm,
            totalReturnPct = totalReturnPct,
            currentDrawdownPct = currentDrawdownPct,
            dailyLossPct = dailyLossPct,
            dailyNetPct = dailyNetPct,
            kellyQuarterPct = kellyQuarterPct,
            kellyHalfPct = kellyHalfPct,
            gear = gear,
            recommendedRiskPct = recommendedRiskPct,
            riskMultiplier = multiplier,
            projected20TradeGrowthPct = projected20Pct,
            realizedRDistribution = rValues,
            statusSummary = summary,
            hasEmpiricalEdge = hasEmpiricalEdge,
            canUseRealMonteCarlo = canUseRealMc,
        )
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

    // Rollover anchor standardized to MarketSessionClock.ROLLOVER_TIME_ZONE (America/New_York, DST-aware).
    private fun startOfWibDayMs(nowMs: Long): Long {
        val cal = Calendar.getInstance(com.example.core.MarketSessionClock.ROLLOVER_TIME_ZONE).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun fmt1(v: Double): String = String.format(java.util.Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(java.util.Locale.US, "%.2f", v)
    private fun fmtSign2(v: Double): String = String.format(java.util.Locale.US, "%+.2f", v)
    private fun fmtUsdShort(v: Double): String = String.format(java.util.Locale.US, "$%,.0f", v)
}
