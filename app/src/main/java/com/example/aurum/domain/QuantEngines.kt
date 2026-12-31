package com.example.aurum.domain

import com.example.aurum.data.local.KillSwitchConfigEntity
import com.example.core.MarketSession
import com.example.core.MarketSessionClock
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

enum class SessionStatus {
    OPTIMAL, NORMAL, CAUTION, NO_TRADE
}

data class GoldSessionSnapshot(
    val utcHour: Int,
    val utcMinute: Int,
    val wibHour: Int,
    val wibMinute: Int,
    val fractionalUtcHour: Float,
    val sessionName: String,
    val guidance: String,
    val spreadProfile: String,
    val status: SessionStatus,
)

object SessionClockEngine {
    // 24-hour relative liquidity profile (0..1) for XAU/USD across UTC hours 0..23
    val hourlyLiquidity: List<Float> = listOf(
        0.28f, 0.34f, 0.38f, 0.35f, 0.30f, 0.32f, 0.45f, // 00-06 Asia
        0.68f, 0.78f, 0.74f, 0.68f, 0.72f,               // 07-11 London
        0.95f, 1.00f, 0.98f, 0.90f,                      // 12-15 London-NY Overlap
        0.74f, 0.62f, 0.50f, 0.38f, 0.25f,               // 16-20 NY Late
        0.10f, 0.08f, 0.14f,                             // 21-23 Rollover / Spread Lebar
    )

    /**
     * Synchronized directly with GoldNote XAU's DST-aware canonical clock (America/New_York, auto EDT/EST).
     */
    fun currentSnapshot(timeMs: Long = System.currentTimeMillis()): GoldSessionSnapshot {
        val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = timeMs
        }
        val utcHour = utcCal.get(Calendar.HOUR_OF_DAY)
        val utcMin = utcCal.get(Calendar.MINUTE)
        val wibHour = (utcHour + 7) % 24
        val fractionalUtc = utcHour + utcMin / 60f

        val canonicalSession = MarketSessionClock.currentSession(timeMs)
        val dstLabel = MarketSessionClock.nyOffsetLabel(timeMs)
        val swapNote = if (MarketSessionClock.isWednesdayTripleSwap(timeMs)) " • Waspada Triple Swap Rabu" else ""
        val friNote = if (MarketSessionClock.isFridayPreClose(timeMs)) " • Tutup akhir pekan <60 mnt!" else ""

        return when (canonicalSession) {
            MarketSession.WEEKEND_STANDBY -> GoldSessionSnapshot(
                utcHour, utcMin, wibHour, utcMin, fractionalUtc,
                sessionName = "Akhir Pekan — Pasar Tutup",
                guidance = "Pasar XAU/USD libur (Jum 17:00 – Min 18:00 $dstLabel). Fokus evaluasi jurnal & riset.",
                spreadProfile = "Tutup",
                status = SessionStatus.NO_TRADE,
            )
            MarketSession.ROLLOVER_BLACKOUT -> GoldSessionSnapshot(
                utcHour, utcMin, wibHour, utcMin, fractionalUtc,
                sessionName = "Rollover Blackout ($dstLabel)",
                guidance = "NO-TRADE ZONE! Blokir entry baru 16:50–18:15 ET. Spread melebar ekstrem.$swapNote",
                spreadProfile = "Ekstrem / Lebar",
                status = SessionStatus.NO_TRADE,
            )
            MarketSession.LDN_NY_OVERLAP -> GoldSessionSnapshot(
                utcHour, utcMin, wibHour, utcMin, fractionalUtc,
                sessionName = "Overlap London – New York ($dstLabel)",
                guidance = "Likuiditas terdalam & spread paling bersih (08:00–11:30 ET). Fokus eksekusi utama.$friNote",
                spreadProfile = "Sangat Rapat",
                status = SessionStatus.OPTIMAL,
            )
            MarketSession.LONDON_KILLZONE -> GoldSessionSnapshot(
                utcHour, utcMin, wibHour, utcMin, fractionalUtc,
                sessionName = "London Killzone ($dstLabel)",
                guidance = "Volatilitas terbuka (02:00–05:00 ET). Waspadai liquidity sweep awal pembukaan.$swapNote",
                spreadProfile = "Rapat",
                status = SessionStatus.NORMAL,
            )
            MarketSession.INTER_SESSION -> GoldSessionSnapshot(
                utcHour, utcMin, wibHour, utcMin, fractionalUtc,
                sessionName = "Transisi Sesi ($dstLabel)",
                guidance = "Likuiditas sedang. Seleksi setup ketat & hindari mengejar candle tipis.$friNote",
                spreadProfile = "Normal",
                status = SessionStatus.CAUTION,
            )
            MarketSession.NY_LATE_DRAIN -> GoldSessionSnapshot(
                utcHour, utcMin, wibHour, utcMin, fractionalUtc,
                sessionName = "Sesi New York Akhir ($dstLabel)",
                guidance = "Arus melambat menjelang penutupan (13:00–16:50 ET). Prioritas trailing & Time-Stop.$friNote",
                spreadProfile = "Normal – Melebar",
                status = if (MarketSessionClock.isFridayPreClose(timeMs)) SessionStatus.NO_TRADE else SessionStatus.CAUTION,
            )
            MarketSession.ASIA_ACCUMULATION -> GoldSessionSnapshot(
                utcHour, utcMin, wibHour, utcMin, fractionalUtc,
                sessionName = "Sesi Asia / Akumulasi ($dstLabel)",
                guidance = "Cenderung range tenang (19:00–02:00 ET). Tandai batas Asian High/Low.$swapNote",
                spreadProfile = "Sedang",
                status = SessionStatus.CAUTION,
            )
        }
    }
}

data class PositionSizingInput(
    val equityUsd: Double = 10_000.0,
    val riskPct: Double = 0.75,
    val stopLossDollars: Double = 8.0, // Price move in $/oz (e.g., 2650 -> 2642 = $8.0)
    val rewardRatioR: Double = 2.2,
    val totalCostDollarsPerOz: Double = 0.45, // Spread + commission + slippage equivalent in $/oz
)

data class PositionSizingResult(
    val maxRiskUsd: Double,
    val rawLotSize: Double,
    val safeLotSize: Double, // Rounded down to 0.01 lot step
    val effectiveRiskUsd: Double,
    val executionCostUsd: Double,
    val costShareOfRiskPct: Double,
    val grossProfitTargetUsd: Double,
    val netProfitTargetUsd: Double,
    val netRewardToRisk: Double,
    val breakEvenWinRatePct: Double,
    val isRiskSafe: Boolean,
    val isCostWarning: Boolean,
    val isSlTooTight: Boolean,
)

object PositionRiskCalculator {
    // Standard XAU/USD contract size: 1.00 lot = 100 troy oz -> $1.00 move = $100 per lot
    private const val CONTRACT_OZ_PER_LOT = 100.0

    fun calculate(input: PositionSizingInput): PositionSizingResult {
        val allFinite = input.equityUsd.isFinite() &&
            input.riskPct.isFinite() &&
            input.stopLossDollars.isFinite() &&
            input.rewardRatioR.isFinite() &&
            input.totalCostDollarsPerOz.isFinite()
        if (!allFinite) {
            return PositionSizingResult(
                maxRiskUsd = 0.0,
                rawLotSize = 0.0,
                safeLotSize = 0.0,
                effectiveRiskUsd = 0.0,
                executionCostUsd = 0.0,
                costShareOfRiskPct = 0.0,
                grossProfitTargetUsd = 0.0,
                netProfitTargetUsd = 0.0,
                netRewardToRisk = 0.0,
                breakEvenWinRatePct = 100.0,
                isRiskSafe = false,
                isCostWarning = true,
                isSlTooTight = true,
            )
        }
        val equity = input.equityUsd.coerceAtLeast(10.0)
        val riskPct = input.riskPct.coerceIn(0.1, 5.0)
        val slDollars = input.stopLossDollars.coerceAtLeast(0.5)
        val rr = input.rewardRatioR.coerceIn(0.5, 10.0)
        val costPerOz = input.totalCostDollarsPerOz.coerceIn(0.0, 5.0)

        val maxRiskUsd = equity * (riskPct / 100.0)
        val trueRiskPerLot = (slDollars + costPerOz) * CONTRACT_OZ_PER_LOT
        val rawLot = maxRiskUsd / trueRiskPerLot
        val safeLot = floor(rawLot * 100.0) / 100.0
        val effectiveLot = safeLot.coerceAtLeast(0.0)

        val effectiveRiskUsd = effectiveLot * trueRiskPerLot
        val executionCostUsd = effectiveLot * costPerOz * CONTRACT_OZ_PER_LOT
        val costSharePct = if (slDollars + costPerOz > 0.0) {
            (costPerOz / (slDollars + costPerOz)) * 100.0
        } else {
            0.0
        }

        val grossProfit = effectiveLot * (slDollars * rr) * CONTRACT_OZ_PER_LOT
        val netProfit = (grossProfit - executionCostUsd).coerceAtLeast(0.0)
        val netRr = if (effectiveRiskUsd > 0.0) netProfit / effectiveRiskUsd else {
            ((slDollars * rr) - costPerOz).coerceAtLeast(0.0) / (slDollars + costPerOz)
        }
        val beWinRate = if (netRr > 0.0) (1.0 / (1.0 + netRr)) * 100.0 else 100.0

        return PositionSizingResult(
            maxRiskUsd = maxRiskUsd,
            rawLotSize = rawLot,
            safeLotSize = effectiveLot,
            effectiveRiskUsd = effectiveRiskUsd,
            executionCostUsd = executionCostUsd,
            costShareOfRiskPct = costSharePct,
            grossProfitTargetUsd = grossProfit,
            netProfitTargetUsd = netProfit,
            netRewardToRisk = netRr,
            breakEvenWinRatePct = beWinRate,
            isRiskSafe = riskPct <= 1.0,
            isCostWarning = costSharePct >= 10.0,
            isSlTooTight = slDollars < 3.0,
        )
    }
}

data class MonteCarloParams(
    val winRatePct: Double = 46.0,
    val avgWinR: Double = 2.0,
    val avgLossR: Double = 1.0,
    val riskPerTradePct: Double = 0.75,
    val numTrades: Int = 100,
    val simulations: Int = 150,
    val slippageMultiplier: Double = 1.5, // 1.0 = normal, 2-3x = stress
    val topNRemoved: Int = 5, // 0, 5, or 10 best trades removed
    val blockLength: Int = 4, // block bootstrap to preserve loss clustering
    val seed: Int = 42,
)

data class MonteCarloResult(
    val samplePaths: List<List<Float>>,
    val p5Curve: List<Float>,
    val p50Curve: List<Float>,
    val p95Curve: List<Float>,
    val medianFinalEquityPct: Double,
    val p5FinalEquityPct: Double,
    val p95FinalEquityPct: Double,
    val medianMaxDrawdownPct: Double,
    val p95MaxDrawdownPct: Double,
    val riskOfRuinPct: Double,
    val expectancyR: Double,
    val profitFactor: Double = 0.0,
    val maxLosingStreakP95: Int = 0,
    val returnToDdRatio: Double = 0.0,
    val quarterKellyRiskPct: Double = 0.0,
    val optimalGrowthRiskPct: Double = 0.0,
    val usedEmpiricalData: Boolean = false,
    val passesStressTest: Boolean,
)

object MonteCarloSimulator {
    private const val RUIN_DRAWDOWN_PCT = 25.0

    fun run(
        params: MonteCarloParams,
        empiricalRPool: List<Double>? = null,
        empiricalAlreadyNet: Boolean = true,
    ): MonteCarloResult {
        val allFinite = params.winRatePct.isFinite() &&
            params.avgWinR.isFinite() &&
            params.avgLossR.isFinite() &&
            params.riskPerTradePct.isFinite() &&
            params.slippageMultiplier.isFinite()
        if (!allFinite) {
            return MonteCarloResult(
                samplePaths = emptyList(),
                p5Curve = emptyList(),
                p50Curve = emptyList(),
                p95Curve = emptyList(),
                medianFinalEquityPct = 0.0,
                p5FinalEquityPct = 0.0,
                p95FinalEquityPct = 0.0,
                medianMaxDrawdownPct = 0.0,
                p95MaxDrawdownPct = 0.0,
                riskOfRuinPct = 100.0,
                expectancyR = 0.0,
                profitFactor = 0.0,
                maxLosingStreakP95 = 0,
                returnToDdRatio = 0.0,
                quarterKellyRiskPct = 0.0,
                optimalGrowthRiskPct = 0.0,
                usedEmpiricalData = false,
                passesStressTest = false,
            )
        }
        val rng = Random(params.seed)
        val nTrades = params.numTrades.coerceIn(30, 250)
        val sims = params.simulations.coerceIn(40, 300)
        val winProb = (params.winRatePct / 100.0).coerceIn(0.10, 0.90)
        val riskFrac = (params.riskPerTradePct / 100.0).coerceIn(0.002, 0.03)
        val blockLen = params.blockLength.coerceIn(1, 10)

        // Base slippage drag modeled in R-units: baseline 0.04R, multiplied by stress factor on losses
        val baseSlipR = 0.04
        val lossSlipDragR = baseSlipR * (params.slippageMultiplier - 1.0).coerceAtLeast(0.0)
        val winAfterCostR = (params.avgWinR - baseSlipR * 0.5).coerceAtLeast(0.1)
        val lossAfterStressR = params.avgLossR.coerceAtLeast(0.05) + lossSlipDragR

        val validEmpirical = empiricalRPool?.filter { it.isFinite() }?.takeIf { it.size >= 10 }
        val usedEmpirical = validEmpirical != null

        // Build empirical pool from real Vault trades (with additional slippage stress) or synthetic clustered pool
        val poolSize: Int
        val pool: DoubleArray
        if (validEmpirical != null) {
            poolSize = validEmpirical.size
            pool = DoubleArray(poolSize) { idx ->
                val rawR = validEmpirical[idx]
                when {
                    empiricalAlreadyNet -> when {
                        rawR < 0.0 -> rawR - lossSlipDragR * 0.75
                        rawR > 0.0 && lossSlipDragR > 0.0 -> (rawR - lossSlipDragR * 0.25).coerceAtLeast(0.05)
                        else -> rawR
                    }
                    rawR > 0.0 -> (rawR - baseSlipR * 0.25).coerceAtLeast(0.05)
                    rawR < 0.0 -> rawR - lossSlipDragR * 0.75
                    else -> 0.0
                }
            }
        } else {
            poolSize = nTrades
            pool = DoubleArray(poolSize)
            var streakBias = 0.0
            for (i in 0 until poolSize) {
                val effectiveWinProb = (winProb + streakBias).coerceIn(0.08, 0.92)
                val isWin = rng.nextDouble() < effectiveWinProb
                if (isWin) {
                    val noise = (rng.nextDouble() - 0.35) * 0.6
                    pool[i] = (winAfterCostR + noise).coerceAtLeast(0.4)
                    streakBias = 0.06
                } else {
                    val slipShock = if (rng.nextDouble() < 0.15) lossSlipDragR * 0.6 else 0.0
                    pool[i] = -(lossAfterStressR + slipShock)
                    streakBias = -0.06
                }
            }
        }

        // Top-N removal: neutralize the N biggest winning trades to test tail dependency
        val topN = params.topNRemoved.coerceIn(0, min(15, poolSize / 3))
        if (topN > 0) {
            val topIndices = pool.indices.sortedByDescending { pool[it] }.take(topN)
            for (idx in topIndices) {
                if (pool[idx] > 0.0) pool[idx] = 0.0
            }
        }

        val expectancy = pool.average()
        val grossWins = pool.filter { it > 0.0 }.sum()
        val grossLosses = pool.filter { it < 0.0 }.sumOf { abs(it) }
        val profitFactor = if (grossLosses > 1e-9) grossWins / grossLosses else if (grossWins > 0.0) 9.99 else 0.0

        // Empirical post-stress Quarter-Kelly safe risk recommendation (capped to 0.25%..1.00% survival zone)
        val effWinCount = pool.count { it > 0.0 }
        val effLossCount = pool.count { it < 0.0 }
        val pEff = if (effWinCount + effLossCount > 0) effWinCount.toDouble() / (effWinCount + effLossCount) else 0.0
        val avgWinEff = if (effWinCount > 0) grossWins / effWinCount else 0.0
        val avgLossEff = if (effLossCount > 0) grossLosses / effLossCount else 1.0
        val bRatio = if (avgLossEff > 1e-9) avgWinEff / avgLossEff else 0.0
        val rawKelly = if (bRatio > 0.0) pEff - ((1.0 - pEff) / bRatio) else 0.0
        val quarterKellyPct = if (rawKelly > 0.0) (rawKelly * 0.25 * 100.0).coerceIn(0.25, 1.00) else 0.0

        // Block bootstrap resampling
        val allCurves = Array(sims) { FloatArray(nTrades + 1) }
        val maxDrawdowns = DoubleArray(sims)
        val maxStreaks = IntArray(sims)
        var ruinCount = 0

        for (s in 0 until sims) {
            var equity = 100.0
            var peak = 100.0
            var maxDd = 0.0
            var curStreak = 0
            var worstStreak = 0
            allCurves[s][0] = 100f

            var t = 0
            while (t < nTrades) {
                val startIdx = rng.nextInt(poolSize)
                for (b in 0 until blockLen) {
                    if (t >= nTrades) break
                    val rVal = pool[(startIdx + b) % poolSize]
                    if (rVal < 0.0) {
                        curStreak++
                        if (curStreak > worstStreak) worstStreak = curStreak
                    } else if (rVal > 0.0) {
                        curStreak = 0
                    }
                    equity *= (1.0 + rVal * riskFrac).coerceAtLeast(0.05)
                    if (equity > peak) peak = equity
                    val dd = ((peak - equity) / peak) * 100.0
                    if (dd > maxDd) maxDd = dd
                    allCurves[s][t + 1] = equity.toFloat()
                    t++
                }
            }

            maxDrawdowns[s] = maxDd
            maxStreaks[s] = worstStreak
            if (maxDd >= RUIN_DRAWDOWN_PCT) ruinCount++
        }

        // Compute percentile curves
        val p5Curve = ArrayList<Float>(nTrades + 1)
        val p50Curve = ArrayList<Float>(nTrades + 1)
        val p95Curve = ArrayList<Float>(nTrades + 1)
        val colValues = FloatArray(sims)

        for (step in 0..nTrades) {
            for (s in 0 until sims) colValues[s] = allCurves[s][step]
            colValues.sort()
            p5Curve.add(colValues[((sims - 1) * 0.05).toInt()])
            p50Curve.add(colValues[((sims - 1) * 0.50).toInt()])
            p95Curve.add(colValues[((sims - 1) * 0.95).toInt()])
        }

        maxDrawdowns.sort()
        maxStreaks.sort()
        val medianDd = maxDrawdowns[((sims - 1) * 0.50).toInt()]
        val p95Dd = maxDrawdowns[((sims - 1) * 0.95).toInt()]
        val p95Streak = maxStreaks[((sims - 1) * 0.95).toInt()]
        val riskOfRuin = (ruinCount.toDouble() / sims.toDouble()) * 100.0

        val sampleCount = min(14, sims)
        val samplePaths = (0 until sampleCount).map { idx ->
            val pick = (idx * sims) / max(1, sampleCount)
            allCurves[pick].toList()
        }

        val medFinalPct = p50Curve.last().toDouble() - 100.0
        val p5FinalPct = p5Curve.last().toDouble() - 100.0
        val p95FinalPct = p95Curve.last().toDouble() - 100.0
        val returnToDd = if (p95Dd > 0.5) medFinalPct / p95Dd else 0.0

        // Find highest compounding risk % (0.25%..1.50%) that stays inside DD P95 <= 25% & Ruin <= 15%
        val optimalGrowthRiskPct = if (expectancy > 0.0 && profitFactor >= 1.15) {
            val candidates = listOf(0.25, 0.50, 0.75, 1.00, 1.25, 1.50)
            val probeSims = min(60, sims)
            var bestRisk = 0.25
            var bestMedEq = Double.NEGATIVE_INFINITY
            for (candPct in candidates) {
                val candFrac = candPct / 100.0
                val pRng = Random(params.seed + 77)
                val endEqs = DoubleArray(probeSims)
                val dds = DoubleArray(probeSims)
                var ruins = 0
                for (s in 0 until probeSims) {
                    var eq = 100.0
                    var pk = 100.0
                    var mdd = 0.0
                    var t = 0
                    while (t < nTrades) {
                        val st = pRng.nextInt(poolSize)
                        for (b in 0 until blockLen) {
                            if (t >= nTrades) break
                            eq *= (1.0 + pool[(st + b) % poolSize] * candFrac).coerceAtLeast(0.05)
                            if (eq > pk) pk = eq
                            val dd = ((pk - eq) / pk) * 100.0
                            if (dd > mdd) mdd = dd
                            t++
                        }
                    }
                    endEqs[s] = eq
                    dds[s] = mdd
                    if (mdd >= RUIN_DRAWDOWN_PCT) ruins++
                }
                endEqs.sort()
                dds.sort()
                val candP95Dd = dds[((probeSims - 1) * 0.95).toInt()]
                val candRuin = (ruins.toDouble() / probeSims.toDouble()) * 100.0
                val candMedEq = endEqs[((probeSims - 1) * 0.50).toInt()]
                if (candP95Dd <= 25.0 && candRuin <= 15.0 && candMedEq > bestMedEq) {
                    bestMedEq = candMedEq
                    bestRisk = candPct
                }
            }
            bestRisk
        } else {
            0.0
        }

        val passes = expectancy > 0.0 && profitFactor >= 1.15 && riskOfRuin <= 15.0 && p95Dd <= 25.0

        return MonteCarloResult(
            samplePaths = samplePaths,
            p5Curve = p5Curve,
            p50Curve = p50Curve,
            p95Curve = p95Curve,
            medianFinalEquityPct = medFinalPct,
            p5FinalEquityPct = p5FinalPct,
            p95FinalEquityPct = p95FinalPct,
            medianMaxDrawdownPct = medianDd,
            p95MaxDrawdownPct = p95Dd,
            riskOfRuinPct = riskOfRuin,
            expectancyR = expectancy,
            profitFactor = profitFactor,
            maxLosingStreakP95 = p95Streak,
            returnToDdRatio = returnToDd,
            quarterKellyRiskPct = quarterKellyPct,
            optimalGrowthRiskPct = optimalGrowthRiskPct,
            usedEmpiricalData = usedEmpirical,
            passesStressTest = passes,
        )
    }
}

enum class KillSwitchLevel {
    SAFE, CAUTION, HALT
}

data class KillSwitchEvaluation(
    val level: KillSwitchLevel,
    val headline: String,
    val actionAdvice: String,
    val dailyTriggered: Boolean,
    val drawdownTriggered: Boolean,
    val executionTriggered: Boolean,
)

object KillSwitchEvaluator {
    fun evaluate(config: KillSwitchConfigEntity): KillSwitchEvaluation {
        val invalidTelemetry = !config.dailyLossPct.isFinite() ||
            !config.dailyLimitPct.isFinite() ||
            !config.currentDrawdownPct.isFinite() ||
            !config.mcP95DrawdownPct.isFinite() ||
            !config.slippageRatio.isFinite() ||
            config.dailyLimitPct <= 0.0 ||
            config.mcP95DrawdownPct <= 0.0
        if (invalidTelemetry) {
            return KillSwitchEvaluation(
                level = KillSwitchLevel.HALT,
                headline = "KILL-SWITCH AKTIF • DATA RISIKO TIDAK VALID",
                actionAdvice = "Telemetri atau batas kill-switch tidak valid (NaN/∞/≤0). Sistem gagal-aman (HALT) sampai konfigurasi risiko diperbaiki.",
                dailyTriggered = !config.dailyLossPct.isFinite() || !config.dailyLimitPct.isFinite() || config.dailyLimitPct <= 0.0,
                drawdownTriggered = !config.currentDrawdownPct.isFinite() || !config.mcP95DrawdownPct.isFinite() || config.mcP95DrawdownPct <= 0.0,
                executionTriggered = !config.slippageRatio.isFinite(),
            )
        }

        val dailyHit = config.dailyLossPct >= config.dailyLimitPct
        val ddHit = config.currentDrawdownPct >= config.mcP95DrawdownPct
        val execHit = config.slippageRatio >= 1.8

        val dailyNear = config.dailyLossPct >= config.dailyLimitPct * 0.7
        val ddNear = config.currentDrawdownPct >= config.mcP95DrawdownPct * 0.75
        val execNear = config.slippageRatio >= 1.4

        return when {
            dailyHit -> KillSwitchEvaluation(
                level = KillSwitchLevel.HALT,
                headline = "KILL-SWITCH AKTIF • STOP HARIAN",
                actionAdvice = "Kerugian harian mencapai batas (${fmt1(config.dailyLossPct)}% ≥ ${fmt1(config.dailyLimitPct)}%). Tutup layar, berhenti transaksi sampai besok.",
                dailyTriggered = true,
                drawdownTriggered = ddHit,
                executionTriggered = execHit,
            )
            ddHit -> KillSwitchEvaluation(
                level = KillSwitchLevel.HALT,
                headline = "KILL-SWITCH AKTIF • AUDIT STRATEGI",
                actionAdvice = "Drawdown berjalan menembus P95 Monte Carlo (${fmt1(config.currentDrawdownPct)}% ≥ ${fmt1(config.mcP95DrawdownPct)}%). Turunkan lot ke minimum atau hentikan untuk audit.",
                dailyTriggered = false,
                drawdownTriggered = true,
                executionTriggered = execHit,
            )
            execHit -> KillSwitchEvaluation(
                level = KillSwitchLevel.HALT,
                headline = "KILL-SWITCH AKTIF • DRIFT EKSEKUSI",
                actionAdvice = "Slippage/spread nyata ${fmt1(config.slippageRatio)}× asumsi backtest. Ganti jam eksekusi, tipe akun/broker, atau pensiunkan strategi.",
                dailyTriggered = false,
                drawdownTriggered = false,
                executionTriggered = true,
            )
            dailyNear || ddNear || execNear -> KillSwitchEvaluation(
                level = KillSwitchLevel.CAUTION,
                headline = "WASPADA • DEKAT AMBANG BATAS",
                actionAdvice = "Kurangi ukuran lot sementara, perketat filter no-trade zone, dan siapkan evaluasi jurnal.",
                dailyTriggered = false,
                drawdownTriggered = false,
                executionTriggered = false,
            )
            else -> KillSwitchEvaluation(
                level = KillSwitchLevel.SAFE,
                headline = "SISTEM AMAN • KORIDOR NORMAL",
                actionAdvice = "Semua parameter harian, drawdown, dan kualitas eksekusi berada dalam batas toleransi simulasi.",
                dailyTriggered = false,
                drawdownTriggered = false,
                executionTriggered = false,
            )
        }
    }

    private fun fmt1(value: Double): String = String.format(java.util.Locale.US, "%.1f", value)
}
