package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

@Immutable
data class MetaEdgeBacktestStats(
    val costMultiplier: Double = 1.0,
    val barsEvaluated: Int = 0,
    val trades: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val breakevens: Int = 0,
    val winRatePct: Double = 0.0,
    val netR: Double = 0.0,
    val profitFactor: Double = 0.0,
    val maxDrawdownR: Double = 0.0,
    val expectancyR: Double = 0.0,
    val avgCostR: Double = 0.0,
    val strongSignals: Int = 0,
    val setupSignals: Int = 0,
    val gapThroughStops: Int = 0
)

@Immutable
data class MetaEdgeBacktestReport(
    val computedAtMs: Long = 0L,
    val datasetLabel: String = "—",
    val barsTotal: Int = 0,
    val stats1x: MetaEdgeBacktestStats = MetaEdgeBacktestStats(costMultiplier = 1.0),
    val stats2x: MetaEdgeBacktestStats = MetaEdgeBacktestStats(costMultiplier = 2.0),
    val verdict: String = "SAMPEL KURANG",
    val note: String = "Jalankan backtest H1 untuk memvalidasi performa historis AURA-XAU Meta-Edge."
)

/**
 * Strictly causal walk-forward H1 backtest harness for AURA-XAU Meta-Edge.
 * Signal is computed on closed bar `i`; fill occurs at next bar `i+1` open.
 * Exits use 50% TP1 (1.9R) + move SL to BE, runner to TP2 (2.9R) or 36-bar time stop,
 * with realistic spread, slippage, commission, and triple-Wednesday swap accrual.
 */
object MetaEdgeBacktestEngine {
    private const val MAX_HOLD_BARS = 36
    private const val TP1_RR = 1.9
    private const val TP2_RR = 2.9

    fun run(
        candlesH1: List<Candle>,
        spreadUsd: Double = 0.25,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        dailySwapUsdPerOz: Double = 0.08,
        datasetLabel: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): MetaEdgeBacktestReport {
        val valid = sanitizeChallengerCandles(candlesH1)
        val label = datasetLabel ?: "H1 ${valid.size} bar (Biaya 1× vs 2×)"
        if (valid.size < AurumMetaEdgeEngine.MIN_WARMUP_BARS + 4) {
            return MetaEdgeBacktestReport(
                computedAtMs = nowMs,
                datasetLabel = label,
                barsTotal = valid.size,
                verdict = "DATA KURANG",
                note = "Butuh minimal ${AurumMetaEdgeEngine.MIN_WARMUP_BARS + 4} bar H1 tertutup (tersedia ${valid.size}). Tunggu warmup atau impor CSV."
            )
        }
        val s1 = simulate(
            valid = valid,
            spreadUsd = spreadUsd,
            slippageUsd = slippageUsd,
            commissionPerOzUsd = commissionPerOzUsd,
            dailySwapUsdPerOz = dailySwapUsdPerOz,
            costMultiplier = 1.0
        )
        val s2 = simulate(
            valid = valid,
            spreadUsd = spreadUsd,
            slippageUsd = slippageUsd,
            commissionPerOzUsd = commissionPerOzUsd,
            dailySwapUsdPerOz = dailySwapUsdPerOz,
            costMultiplier = 2.0
        )
        val verdict = when {
            s1.trades < 12 -> "SAMPEL KURANG"
            s2.netR > 0.0 && s2.profitFactor >= 1.15 -> "TERBUKTI"
            s1.netR > 0.0 && s2.netR >= -1.0 -> "MARGINAL"
            else -> "BELUM TERBUKTI"
        }
        val note = when (verdict) {
            "TERBUKTI" -> String.format(
                Locale.US,
                "Kausal walk-forward positif bahkan di 2× biaya (%+.2fR, PF %.2f). Gunakan tetap dengan batas risiko.",
                s2.netR,
                s2.profitFactor
            )
            "MARGINAL" -> String.format(
                Locale.US,
                "Positif di 1× biaya (%+.2fR) tapi tipis di 2× biaya (%+.2fR). Fokus eksekusi saat spread tipis & STRONG.",
                s1.netR,
                s2.netR
            )
            "SAMPEL KURANG" -> String.format(
                Locale.US,
                "Hanya %d trade pada %d bar H1. Impor CSV H1 lebih panjang untuk validasi statistik kuat.",
                s1.trades,
                valid.size
            )
            else -> String.format(
                Locale.US,
                "Hasil pasca-biaya belum menguntungkan (1× %+.2fR, 2× %+.2fR). Gunakan sebagai konfluensi pendukung.",
                s1.netR,
                s2.netR
            )
        }
        return MetaEdgeBacktestReport(
            computedAtMs = nowMs,
            datasetLabel = label,
            barsTotal = valid.size,
            stats1x = s1,
            stats2x = s2,
            verdict = verdict,
            note = note
        )
    }

    private fun simulate(
        valid: List<Candle>,
        spreadUsd: Double,
        slippageUsd: Double,
        commissionPerOzUsd: Double,
        dailySwapUsdPerOz: Double,
        costMultiplier: Double
    ): MetaEdgeBacktestStats {
        val safeMult = costMultiplier.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val effSpread = (spreadUsd.takeIf { it.isFinite() && it >= 0.0 } ?: 0.25) * safeMult
        val effSlip = (slippageUsd.takeIf { it.isFinite() && it >= 0.0 } ?: 0.20) * safeMult
        val effComm = (commissionPerOzUsd.takeIf { it.isFinite() && it >= 0.0 } ?: 0.07) * safeMult
        val effSwap = (dailySwapUsdPerOz.takeIf { it.isFinite() && it >= 0.0 } ?: 0.08) * safeMult
        val baseCostUsd = effSpread + effSlip + effComm

        var inPos = false
        var dir = ApexDirection.NEUTRAL
        var entry = 0.0
        var sl = 0.0
        var tp1 = 0.0
        var tp2 = 0.0
        var slDist = 0.0
        var hitTp1 = false
        var barsHeld = 0
        var swapDays = 0
        var lastSwapTs = 0L

        var wins = 0
        var losses = 0
        var bes = 0
        var netR = 0.0
        var grossWin = 0.0
        var grossLoss = 0.0
        var peakR = 0.0
        var maxDdR = 0.0
        var totalCostR = 0.0
        var strongCount = 0
        var setupCount = 0
        var gapThroughStops = 0
        var barsEval = 0

        fun settleTrade(rawR: Double) {
            val costR = if (slDist > 0.0) ((baseCostUsd + swapDays * effSwap) / slDist).coerceAtLeast(0.0) else 0.0
            val tradeNetR = rawR - costR
            totalCostR += costR
            netR += tradeNetR
            when {
                tradeNetR > 0.05 -> {
                    wins++
                    grossWin += tradeNetR
                }
                tradeNetR < -0.05 -> {
                    losses++
                    grossLoss += abs(tradeNetR)
                }
                else -> bes++
            }
            if (netR > peakR) peakR = netR
            val dd = peakR - netR
            if (dd > maxDdR) maxDdR = dd
            inPos = false
        }

        val lastEntryIdx = valid.lastIndex - 1
        for (i in AurumMetaEdgeEngine.MIN_WARMUP_BARS..valid.lastIndex) {
            val bar = valid[i]
            if (inPos) {
                barsHeld++
                if (bar.timestampMs > lastSwapTs) {
                    swapDays += MarketSessionClock.computeSwapDaysWithTripleWednesday(lastSwapTs, bar.timestampMs)
                    lastSwapTs = bar.timestampMs
                }
                val isBuy = dir == ApexDirection.BUY
                val stopHit = if (isBuy) bar.low <= sl else bar.high >= sl
                val tp1Hit = !hitTp1 && if (isBuy) bar.high >= tp1 else bar.low <= tp1
                val tp2Hit = if (isBuy) bar.high >= tp2 else bar.low <= tp2
                val gapStopR = gapStopRawR(dir, bar.open, sl, entry, slDist, hitTp1)

                // Conservative intrabar ordering: stop-first if both touched on same bar
                when {
                    gapStopR != null -> {
                        gapThroughStops++
                        settleTrade(gapStopR)
                    }
                    stopHit -> {
                        val realized = if (hitTp1) TP1_RR * 0.5 else -1.0
                        settleTrade(realized)
                    }
                    tp1Hit && tp2Hit -> settleTrade(TP1_RR * 0.5 + TP2_RR * 0.5)
                    tp2Hit && hitTp1 -> settleTrade(TP1_RR * 0.5 + TP2_RR * 0.5)
                    tp1Hit -> {
                        hitTp1 = true
                        sl = entry // Move SL to breakeven
                    }
                    barsHeld >= MAX_HOLD_BARS -> {
                        val markR = ((if (isBuy) bar.close - entry else entry - bar.close) / slDist).coerceIn(-1.5, TP2_RR)
                        val realized = if (hitTp1) TP1_RR * 0.5 + markR * 0.5 else markR
                        settleTrade(realized)
                    }
                }
                continue
            }

            if (i > lastEntryIdx) continue
            barsEval++
            val sliceStart = max(0, i - 95)
            val window = valid.subList(sliceStart, i + 1)
            val sig = AurumMetaEdgeEngine.evaluate(
                candlesH1 = window,
                quote = null,
                session = MarketSessionClock.currentSession(bar.timestampMs),
                globalSafety = GlobalSafetyCheck(true, null),
                spreadUsd = effSpread,
                slippageUsd = effSlip,
                commissionPerOzUsd = effComm,
                dailySwapUsdPerOz = effSwap
            )
            if (sig.verdict == MetaEdgeVerdict.STRONG_BUY || sig.verdict == MetaEdgeVerdict.STRONG_SELL) strongCount++
            if (sig.isActionable && sig.riskUsd > 0.0 && sig.direction != ApexDirection.NEUTRAL) {
                setupCount++
                val nextBar = valid[i + 1]
                if (!nextBar.open.isFinite() || nextBar.open <= 0.0) continue
                inPos = true
                dir = sig.direction
                entry = nextBar.open
                slDist = sig.riskUsd
                sl = if (dir == ApexDirection.BUY) entry - slDist else entry + slDist
                tp1 = if (dir == ApexDirection.BUY) entry + slDist * TP1_RR else entry - slDist * TP1_RR
                tp2 = if (dir == ApexDirection.BUY) entry + slDist * TP2_RR else entry - slDist * TP2_RR
                hitTp1 = false
                barsHeld = 0
                swapDays = 0
                lastSwapTs = nextBar.timestampMs
            }
        }

        val totalTrades = wins + losses + bes
        val wr = if (wins + losses > 0) (wins.toDouble() / (wins + losses).toDouble()) * 100.0 else 0.0
        val pf = when {
            grossLoss > 1e-9 -> (grossWin / grossLoss).coerceAtMost(9.99)
            grossWin > 0.0 -> 9.99
            else -> 0.0
        }
        val expR = if (totalTrades > 0) netR / totalTrades.toDouble() else 0.0
        val avgCost = if (totalTrades > 0) totalCostR / totalTrades.toDouble() else 0.0
        return MetaEdgeBacktestStats(
            costMultiplier = safeMult,
            barsEvaluated = barsEval,
            trades = totalTrades,
            wins = wins,
            losses = losses,
            breakevens = bes,
            winRatePct = wr,
            netR = netR,
            profitFactor = pf,
            maxDrawdownR = maxDdR,
            expectancyR = expR,
            avgCostR = avgCost,
            strongSignals = strongCount,
            setupSignals = setupCount,
            gapThroughStops = gapThroughStops
        )
    }

    internal fun gapStopRawR(
        direction: ApexDirection,
        openPrice: Double,
        stopPrice: Double,
        entryPrice: Double,
        riskUsd: Double,
        hitTp1: Boolean
    ): Double? {
        if (direction == ApexDirection.NEUTRAL ||
            !openPrice.isFinite() || !stopPrice.isFinite() || !entryPrice.isFinite() ||
            !riskUsd.isFinite() || riskUsd <= 0.0
        ) return null
        val gapThroughStop = if (direction == ApexDirection.BUY) openPrice < stopPrice else openPrice > stopPrice
        if (!gapThroughStop) return null
        val runnerR = (if (direction == ApexDirection.BUY) openPrice - entryPrice else entryPrice - openPrice) / riskUsd
        return if (hitTp1) TP1_RR * 0.5 + runnerR * 0.5 else runnerR
    }
}
