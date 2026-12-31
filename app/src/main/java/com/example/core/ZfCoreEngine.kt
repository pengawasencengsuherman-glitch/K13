package com.example.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Zuhri Formalism — XAUUSD Hardened (ZF-Core V3.0).
 * Zero undefined constants, zero hard clip() saturation, IANA America/New_York DST-aware,
 * single-law Inverse Volatility Parity risk sizing, 2x2 Regime Switcher with 3-bar hysteresis.
 */
object ZfCoreEngine {
    const val MAX_SPREAD_ATR_RATIO = 0.18
    const val MAX_SPREAD_MEDIAN_RATIO = 2.50
    const val MAX_STALE_TICK_SEC = 12.0
    const val MAX_NTP_DRIFT_MS = 250L
    const val MAX_HTTP_CLOCK_DRIFT_MS = 1200L

    fun maxAllowedStaleTickSec(pollingIntervalSec: Int): Double =
        max(MAX_STALE_TICK_SEC, pollingIntervalSec.coerceAtLeast(1) * 2.5)
    const val MIN_NET_RR = 1.35
    const val MAX_CORR_EXPOSURE_PCT = 1.50
    const val MIN_WARMUP_SESSIONS = 60
    const val ACTIVE_MEMORY_TARGET = 120
    const val STRESS_DECAY_ALPHA = 0.85
    const val HYSTERESIS_BARS_REQUIRED = 3

    const val DAILY_DD_LOCK_PCT = -2.0
    const val WEEKLY_DD_LOCK_PCT = -5.0
    const val MONTHLY_DD_LOCK_PCT = -10.0

    /** Single source of truth for S_raw used identically by warmup, instant seed, and live loop. */
    fun computeSRawValue(zDrift: Double, vRatio: Double): Double {
        val safeVr = vRatio.coerceIn(0.25, 4.0)
        return safeVr * abs(zDrift)
    }

    /**
     * Computes unclamped S_raw (for percentile ranking), monotonic S_norm = tanh(S_raw / P90),
     * and dimensionless StressImpulse (replaces V16.0 Decay_t).
     * Uses mild winsorization (capped at 4× median) on historical ranking so one news spike
     * does not corrupt P80/P90/P95 thresholds for weeks.
     */
    fun computeStressMetrics(
        pMarket: Double,
        pAnchor: Double,
        atrSetup: Double,
        vTick: Double,
        vMedianSameHour: Double,
        sRawHistory: List<Double>,
        recentSRawSeries: List<Double>
    ): StressMetrics {
        val atrValid = atrSetup.isFinite() && atrSetup > 0.0
        val safeAtr = if (atrValid) max(atrSetup, 1e-6) else 1.0
        val zDrift = if (atrValid && pMarket.isFinite() && pAnchor.isFinite()) (pMarket - pAnchor) / safeAtr else Double.NaN
        val safeVMed = if (vMedianSameHour.isFinite()) max(vMedianSameHour, 1.0) else 1.0
        val vRatio = max(0.0, if (vTick.isFinite()) vTick else 0.0) / safeVMed
        val sRaw = if (zDrift.isFinite() && vRatio.isFinite()) computeSRawValue(zDrift, vRatio) else Double.NaN

        // Single sort pass over DoubleArray instead of 5× List.sorted() allocations per tick
        val appendCurrent = sRawHistory.size < 10 && sRaw.isFinite()
        val nBase = if (appendCurrent) sRawHistory.size + 1 else sRawHistory.size
        val rawArr = DoubleArray(nBase)
        for (i in sRawHistory.indices) rawArr[i] = if (sRawHistory[i].isFinite()) sRawHistory[i] else 0.0
        if (appendCurrent) rawArr[nBase - 1] = sRaw
        rawArr.sort()

        fun sortedPct(arr: DoubleArray, p: Double): Double {
            if (arr.isEmpty()) return 0.0
            val idx = (p.coerceIn(0.0, 100.0) / 100.0) * (arr.size - 1)
            val lo = idx.toInt()
            val hi = min(lo + 1, arr.size - 1)
            val w = idx - lo
            return arr[lo] * (1.0 - w) + arr[hi] * w
        }

        val medBase = max(sortedPct(rawArr, 50.0), 0.35)
        val capOutlier = medBase * 4.5
        // Since rawArr is already sorted, clamping monotonically preserves sorted order!
        for (i in rawArr.indices) {
            if (rawArr[i] > capOutlier) rawArr[i] = capOutlier
        }
        val p50 = sortedPct(rawArr, 50.0)
        val p80 = sortedPct(rawArr, 80.0)
        val p90 = sortedPct(rawArr, 90.0)
        val p95 = sortedPct(rawArr, 95.0)
        val kDyn = max(p90, 0.25)
        val sNorm = if (sRaw.isFinite()) tanh(sRaw / kDyn).coerceIn(0.0, 0.9999) else 0.9999

        val tier = when {
            !sRaw.isFinite() -> StressTier.FRACTURE
            sRawHistory.size < MIN_WARMUP_SESSIONS -> StressTier.NORMAL
            sRaw >= p95 -> StressTier.FRACTURE
            sRaw >= p80 -> StressTier.DEFENSIVE
            sRaw >= p50 -> StressTier.MODERATE
            else -> StressTier.NORMAL
        }

        val impulse = computeStressImpulse(recentSRawSeries.takeLast(24), STRESS_DECAY_ALPHA)

        return StressMetrics(
            zDrift = zDrift,
            vRatio = vRatio,
            sRaw = sRaw,
            sNorm = sNorm,
            stressImpulse = impulse,
            p50 = p50,
            p80 = p80,
            p90 = p90,
            p95 = p95,
            tier = tier,
            historyCount = sRawHistory.size
        )
    }

    /** Discrete dimensionless exponential decay replacing V16.0 integral Decay_t. */
    fun computeStressImpulse(sRawSeries: List<Double>, alpha: Double = STRESS_DECAY_ALPHA): Double {
        if (sRawSeries.isEmpty()) return 0.0
        var sum = 0.0
        val lastIdx = sRawSeries.lastIndex
        for (i in sRawSeries.indices) {
            val v = sRawSeries[i]
            if (!v.isFinite()) continue
            val lag = lastIdx - i
            sum += v * alpha.pow(lag)
        }
        return if (sum.isFinite()) sum else 0.0
    }

    data class RegimeHysteresisState(
        val activeRegime: MarketRegime = MarketRegime.TRANSITION,
        val pendingRegime: MarketRegime? = null,
        val pendingStreak: Int = 0
    )

    /** Complete 2x2 Regime Switcher matrix with zero dead zones (ZF-AUD-08). */
    fun classifyRegime2x2(adx14: Double, er14: Double): MarketRegime {
        if (!adx14.isFinite() || !er14.isFinite()) return MarketRegime.TRANSITION
        return when {
            adx14 >= 25.0 && er14 >= 0.35 -> MarketRegime.TRENDING
            adx14 < 20.0 && er14 <= 0.25 -> MarketRegime.RANGING
            adx14 >= 25.0 && er14 <= 0.25 -> MarketRegime.CHOPPY
            adx14 < 25.0 && er14 >= 0.35 -> MarketRegime.EARLY_EXPANSION
            else -> MarketRegime.TRANSITION
        }
    }

    /**
     * Strict consecutive-bar hysteresis with zero initial-bar bypass.
     * Even from TRANSITION with pendingRegime == null, requires `requiredBars` consecutive
     * identical raw classifications before promoting `activeRegime`.
     */
    fun stepRegimeHysteresis(
        state: RegimeHysteresisState,
        rawRegime: MarketRegime,
        requiredBars: Int = HYSTERESIS_BARS_REQUIRED
    ): RegimeHysteresisState {
        val req = requiredBars.coerceAtLeast(1)
        return if (rawRegime == state.pendingRegime) {
            val nextStreak = (state.pendingStreak + 1).coerceAtMost(req)
            val nextActive = if (nextStreak >= req) rawRegime else state.activeRegime
            state.copy(
                activeRegime = nextActive,
                pendingRegime = rawRegime,
                pendingStreak = nextStreak
            )
        } else {
            val nextActive = if (req == 1) rawRegime else state.activeRegime
            state.copy(
                activeRegime = nextActive,
                pendingRegime = rawRegime,
                pendingStreak = 1
            )
        }
    }

    /**
     * Corrected momentum deceleration check (ZF-AUD-04):
     * d²P/dt² = 0 is an inflection point (max velocity), NOT a guaranteed reversal.
     * Requires |v_t| < |v_{t-1}| AND sign(a_t) = -sign(v_t) on EMA-3 smoothed close.
     */
    fun computeMomentumState(closes: List<Double>): MomentumState {
        if (closes.size < 6) return MomentumState()
        val smooth = Indicators.emaSeries(closes, 3)
        val n = smooth.size
        val vPrev = smooth[n - 2] - smooth[n - 3]
        val vCurr = smooth[n - 1] - smooth[n - 2]
        val aCurr = vCurr - vPrev
        val isDecel = abs(vCurr) < abs(vPrev) && (aCurr * vCurr < 0.0)
        val sign = when {
            vCurr > 1e-6 -> 1
            vCurr < -1e-6 -> -1
            else -> 0
        }
        return MomentumState(
            velocity = vCurr,
            prevVelocity = vPrev,
            acceleration = aCurr,
            isDecelerating = isDecel,
            directionSign = sign
        )
    }

    /** Checks SMT Divergence between XAUUSD and DXY aligned strictly by M15 timestamp buckets. */
    fun computeSmtDivergence(xauCandles: List<Candle>, dxyCandles: List<Candle>): SmtDivergenceState {
        if (xauCandles.size < 24 || dxyCandles.size < 24) return SmtDivergenceState.UNAVAILABLE
        val bucketMs = 15L * 60_000L
        val xWin = if (xauCandles.size > 48) xauCandles.subList(xauCandles.size - 48, xauCandles.size) else xauCandles
        val dWin = if (dxyCandles.size > 48) dxyCandles.subList(dxyCandles.size - 48, dxyCandles.size) else dxyCandles
        val xByBucket = xWin.associateBy { it.timestampMs / bucketMs }
        val dByBucket = dWin.associateBy { it.timestampMs / bucketMs }
        val commonBuckets = xByBucket.keys.intersect(dByBucket.keys).sorted()
        if (commonBuckets.size < 20) return SmtDivergenceState.UNAVAILABLE

        val window = commonBuckets.takeLast(24)
        val recentCount = (window.size * 10) / 24
        val priorBuckets = window.dropLast(recentCount.coerceAtLeast(6))
        val recentBuckets = window.takeLast(recentCount.coerceAtLeast(6))
        if (priorBuckets.size < 8 || recentBuckets.size < 6) return SmtDivergenceState.UNAVAILABLE

        val xRecent = recentBuckets.mapNotNull { xByBucket[it] }.filter { it.high.isFinite() && it.low.isFinite() && it.high >= it.low && it.low > 0.0 }
        val xPrior = priorBuckets.mapNotNull { xByBucket[it] }.filter { it.high.isFinite() && it.low.isFinite() && it.high >= it.low && it.low > 0.0 }
        val dRecent = recentBuckets.mapNotNull { dByBucket[it] }.filter { it.high.isFinite() && it.low.isFinite() && it.high >= it.low && it.low > 0.0 }
        val dPrior = priorBuckets.mapNotNull { dByBucket[it] }.filter { it.high.isFinite() && it.low.isFinite() && it.high >= it.low && it.low > 0.0 }
        if (xRecent.isEmpty() || xPrior.isEmpty() || dRecent.isEmpty() || dPrior.isEmpty()) {
            return SmtDivergenceState.UNAVAILABLE
        }

        val xauHH = xRecent.maxOf { it.high } > xPrior.maxOf { it.high }
        val xauLL = xRecent.minOf { it.low } < xPrior.minOf { it.low }
        val dxyHH = dRecent.maxOf { it.high } > dPrior.maxOf { it.high }
        val dxyLL = dRecent.minOf { it.low } < dPrior.minOf { it.low }

        return when {
            dxyLL && !xauHH -> SmtDivergenceState.BEARISH_SMT
            dxyHH && !xauLL -> SmtDivergenceState.BULLISH_SMT
            else -> SmtDivergenceState.NONE
        }
    }

    /**
     * Exact Volatility Parity Lot Sizing (ZF-AUD-03).
     * Always floors to lotStep; NEVER rounds up to minLot!
     */
    fun calculateSafeLotSize(
        equityUsd: Double,
        riskPct: Double,
        entry: Double,
        stopLoss: Double,
        slippageBufferUsd: Double = 0.20,
        contractSizeOz: Double = 100.0,
        commissionRtPerLot: Double = 7.0,
        lotStep: Double = 0.01,
        minLot: Double = 0.01,
        openCorrelatedRiskPct: Double = 0.0,
        maxCorrExposurePct: Double = MAX_CORR_EXPOSURE_PCT,
        spreadUsd: Double = 0.0
    ): LotCalculationResult {
        if (!equityUsd.isFinite() || !riskPct.isFinite() || !entry.isFinite() || !stopLoss.isFinite() ||
            !slippageBufferUsd.isFinite() || !spreadUsd.isFinite() || !contractSizeOz.isFinite() || !commissionRtPerLot.isFinite() ||
            !lotStep.isFinite() || !minLot.isFinite() || !openCorrelatedRiskPct.isFinite() ||
            !maxCorrExposurePct.isFinite() ||
            equityUsd <= 0.0 || entry <= 0.0 || stopLoss <= 0.0 || contractSizeOz <= 0.0 || lotStep <= 0.0 || minLot <= 0.0
        ) {
            return LotCalculationResult(
                effectiveRiskPct = 0.0,
                riskBudgetUsd = 0.0,
                slDistancePrice = 0.0,
                costPerLotUsd = 0.0,
                rawLots = 0.0,
                safeLots = 0.0,
                remainingCorrCapPct = 0.0,
                isSkippedBelowMinLot = true,
                warning = "Input kalkulasi lot tidak valid (NaN/Infinity/<= 0)."
            )
        }

        val safeMaxCorr = max(0.0, maxCorrExposurePct)
        val safeOpenCorr = max(0.0, openCorrelatedRiskPct)
        val remainingCap = max(0.0, safeMaxCorr - safeOpenCorr)
        val effRiskPct = min(max(0.0, riskPct), remainingCap)
        val slDist = abs(entry - stopLoss)
        val costPerLot = (slDist + max(0.0, spreadUsd) + max(0.0, slippageBufferUsd)) * contractSizeOz + max(0.0, commissionRtPerLot)
        val riskBudget = equityUsd * (effRiskPct / 100.0)

        if (!costPerLot.isFinite() || !riskBudget.isFinite() || effRiskPct <= 0.0 || costPerLot <= 0.0 || slDist <= 0.0) {
            return LotCalculationResult(
                effectiveRiskPct = effRiskPct,
                riskBudgetUsd = 0.0,
                slDistancePrice = slDist,
                costPerLotUsd = costPerLot,
                rawLots = 0.0,
                safeLots = 0.0,
                remainingCorrCapPct = remainingCap,
                isSkippedBelowMinLot = true,
                warning = "Batas risiko korelasi 1.50% penuh atau SL tidak valid."
            )
        }

        val rawLots = riskBudget / costPerLot
        val safeStep = max(lotStep, 0.001)
        val floored = floor((rawLots + 1e-12) / safeStep) * safeStep
        val isSkipped = floored + 1e-12 < minLot
        val safeLots = if (isSkipped) 0.0 else (floor((floored + 1e-12) * 10000.0) / 10000.0)

        return LotCalculationResult(
            effectiveRiskPct = effRiskPct,
            riskBudgetUsd = riskBudget,
            slDistancePrice = slDist,
            costPerLotUsd = costPerLot,
            rawLots = rawLots,
            safeLots = safeLots,
            remainingCorrCapPct = remainingCap,
            isSkippedBelowMinLot = isSkipped,
            warning = if (isSkipped) {
                "SKIP TRADE: Lot terhitung (${"%.4f".format(rawLots)}) < MinLot ($minLot). Dilarang bulatkan ke atas!"
            } else null
        )
    }

    /** Full Execution Realism Gate (Bab 2 & Bab 7.3) with clock-sync and data-quality enforcement. */
    fun evaluateExecutionGate(
        spreadPrice: Double,
        atrM5: Double,
        medianSpreadSameHour: Double,
        session: MarketSession,
        minutesToHighImpactNews: Double?,
        staleTickSec: Double,
        ntpDriftMs: Long,
        stress: StressMetrics,
        isWarmup: Boolean,
        pollingIntervalSec: Int = 3,
        calendarStatus: MarketGuards.CalendarStatus = MarketGuards.CalendarStatus.FRESH,
        hasClockSync: Boolean = true,
        dataQualityReasons: List<String> = emptyList()
    ): ExecutionGateResult {
        val atrM5Valid = atrM5.isFinite() && atrM5 > 0.0
        val safeAtrM5 = if (atrM5Valid) max(atrM5, 1e-6) else 1.0
        val safeMedSpread = if (medianSpreadSameHour.isFinite()) max(medianSpreadSameHour, 0.05) else 0.05
        val maxStaleAllowed = maxAllowedStaleTickSec(pollingIntervalSec)
        val spreadValid = spreadPrice.isFinite() && spreadPrice >= 0.0

        val spreadAtrOk = atrM5Valid && spreadValid && spreadPrice <= MAX_SPREAD_ATR_RATIO * safeAtrM5
        val spreadMedOk = spreadValid && spreadPrice <= MAX_SPREAD_MEDIAN_RATIO * safeMedSpread
        val sessionOk = session != MarketSession.ROLLOVER_BLACKOUT && session != MarketSession.WEEKEND_STANDBY
        val newsInWindow = minutesToHighImpactNews != null &&
            (!minutesToHighImpactNews.isFinite() ||
                minutesToHighImpactNews in -MarketGuards.NEWS_WINDOW_AFTER_MIN..MarketGuards.NEWS_WINDOW_BEFORE_MIN)
        val newsOk = !newsInWindow && calendarStatus == MarketGuards.CalendarStatus.FRESH
        val staleOk = staleTickSec.isFinite() && staleTickSec >= -5.0 && staleTickSec <= maxStaleAllowed
        val ntpOk = hasClockSync && abs(ntpDriftMs) <= MAX_HTTP_CLOCK_DRIFT_MS
        val stressOk = stress.sRaw.isFinite() && (isWarmup || stress.tier != StressTier.FRACTURE)

        val baseItems = listOf(
            GateCheckItem(
                id = "stress_p95",
                title = "Topological Fracture (S_raw < P95)",
                valueText = "%.2f / P95 %.2f".format(stress.sRaw, stress.p95),
                thresholdText = "< P95",
                passed = stressOk,
                isCritical = true
            ),
            GateCheckItem(
                id = "spread_atr",
                title = "Spread / ATR_M5(14)",
                valueText = "%.1f%%".format((spreadPrice / safeAtrM5) * 100.0),
                thresholdText = "≤ 18.0%",
                passed = spreadAtrOk
            ),
            GateCheckItem(
                id = "spread_med",
                title = "Spread / Median Sesi",
                valueText = "%.2f× ($%.2f)".format(spreadPrice / safeMedSpread, spreadPrice),
                thresholdText = "≤ 2.50×",
                passed = spreadMedOk
            ),
            GateCheckItem(
                id = "rollover_et",
                title = "Sesi & Rollover (America/New_York)",
                valueText = session.label,
                thresholdText = "Di luar 16:50–18:15 ET",
                passed = sessionOk
            ),
            GateCheckItem(
                id = "news_tier1",
                title = "Kalender Berita Merah USD",
                valueText = when {
                    minutesToHighImpactNews != null && !minutesToHighImpactNews.isFinite() -> "TIDAK VALID"
                    newsInWindow -> "${minutesToHighImpactNews.toInt()} mnt"
                    calendarStatus != MarketGuards.CalendarStatus.FRESH -> "TIDAK DIKETAHUI (${calendarStatus.label})"
                    minutesToHighImpactNews == null -> "Aman"
                    else -> "${minutesToHighImpactNews.toInt()} mnt"
                },
                thresholdText = "T-30 mnt s/d T+20 mnt",
                passed = newsOk
            ),
            GateCheckItem(
                id = "stale_tick",
                title = "Stale-Tick Heartbeat",
                valueText = "%.1f dtk".format(staleTickSec),
                thresholdText = "≤ %.1f dtk".format(maxStaleAllowed),
                passed = staleOk
            ),
            GateCheckItem(
                id = "ntp_drift",
                title = "Sinkronisasi Waktu Server",
                valueText = if (!hasClockSync) "BELUM SINKRON" else "$ntpDriftMs ms",
                thresholdText = "≤ 1200 ms",
                passed = ntpOk
            )
        )
        val items = if (dataQualityReasons.isNotEmpty()) {
            baseItems + GateCheckItem(
                id = "data_quality",
                title = "Kualitas Data Harga",
                valueText = dataQualityReasons.first(),
                thresholdText = "Data segar & valid",
                passed = false,
                isCritical = true
            )
        } else {
            baseItems
        }

        val blocking = items.filterNot { it.passed }.map { "${it.title}: ${it.valueText}" }
        val status = when {
            !stressOk -> "MODE_DINGIN"
            session == MarketSession.WEEKEND_STANDBY -> "WEEKEND"
            blocking.isEmpty() -> "LULUS"
            else -> "BLOKIR"
        }
        return ExecutionGateResult(
            passed = blocking.isEmpty(),
            status = status,
            items = items,
            blockingReasons = blocking
        )
    }

    /** Evaluates current drawdown lock status (Daily -2%, Weekly -5%, Monthly -10%). */
    fun checkDrawdownLock(config: EngineConfig): String? {
        if (config.manualHaltLocked) {
            return "Emergency Halt Lock (Berhenti Darurat Manual)"
        }
        if (!config.dailyRealizedPnlUsd.isFinite() ||
            !config.weeklyRealizedPnlUsd.isFinite() ||
            !config.monthlyRealizedPnlUsd.isFinite() ||
            !config.currentFloatingPnlUsd.isFinite() ||
            !config.dailyStartEquityUsd.isFinite() ||
            !config.weeklyStartEquityUsd.isFinite() ||
            !config.monthlyStartEquityUsd.isFinite()
        ) {
            return "Drawdown Data Invalid (NaN/Inf)"
        }
        val dailyPct = if (config.dailyStartEquityUsd > 0) {
            ((config.dailyRealizedPnlUsd + config.currentFloatingPnlUsd) / config.dailyStartEquityUsd) * 100.0
        } else 0.0
        val weeklyPct = if (config.weeklyStartEquityUsd > 0) {
            ((config.weeklyRealizedPnlUsd + config.currentFloatingPnlUsd) / config.weeklyStartEquityUsd) * 100.0
        } else 0.0
        val monthlyPct = if (config.monthlyStartEquityUsd > 0) {
            ((config.monthlyRealizedPnlUsd + config.currentFloatingPnlUsd) / config.monthlyStartEquityUsd) * 100.0
        } else 0.0

        return when {
            !monthlyPct.isFinite() || !weeklyPct.isFinite() || !dailyPct.isFinite() -> "Drawdown Data Invalid (NaN/Inf)"
            monthlyPct <= MONTHLY_DD_LOCK_PCT -> "Monthly Halt Lock (${"%.2f".format(monthlyPct)}%)"
            weeklyPct <= WEEKLY_DD_LOCK_PCT -> "Weekly Drawdown Lock (${"%.2f".format(weeklyPct)}%)"
            dailyPct <= DAILY_DD_LOCK_PCT -> "Daily Drawdown Lock (${"%.2f".format(dailyPct)}%)"
            else -> null
        }
    }

    // Legacy M15 Playbook A–D signal generation removed; shared risk, stress, regime, gate, and MC helpers remain active below.

    /** Decisive win rate excluding BREAKEVEN and TIME_STOP to match SignalRecapCalculator. */
    fun computeDecisiveWinRatePct(wins: Int, losses: Int): Double? {
        val decisive = wins + losses
        return if (decisive > 0) (wins.toDouble() / decisive.toDouble()) * 100.0 else null
    }

    /** Proportion Z-score test (Bab 9.2) for Resonance Mismatch Alert. */
    fun computeResonanceMismatch(
        oosWinRatePct: Double,
        liveWinRatePct: Double,
        liveTrades: Int
    ): ResonanceMismatchResult {
        val p = (oosWinRatePct / 100.0).coerceIn(0.05, 0.95)
        val pLive = (liveWinRatePct / 100.0).coerceIn(0.0, 1.0)
        val n = max(1, liveTrades)
        val se = sqrt(p * (1.0 - p) / n.toDouble())
        val z = (pLive - p) / se
        return ResonanceMismatchResult(
            oosWinRatePct = oosWinRatePct,
            liveWinRatePct = liveWinRatePct,
            liveTradesCount = liveTrades,
            zScore = z,
            isAlertTriggered = liveTrades >= 20 && z <= -2.0
        )
    }

    /**
     * Monte Carlo bootstrap simulation (>= 1,000 permutations) + 2x Cost Stress Test (Bab 9.1).
     */
    fun runMonteCarloSimulation(
        winRatePct: Double,
        avgRewardR: Double,
        riskPerTradePct: Double,
        costDragR: Double = 0.08,
        tradesPerRun: Int = 100,
        iterations: Int = 1000,
        seed: Long = 2026L,
        inputsAlreadyNet: Boolean = false
    ): MonteCarloResult {
        val safeIterations = iterations.coerceAtLeast(0)
        val safeTrades = tradesPerRun.coerceAtLeast(0)
        if (safeIterations == 0 || safeTrades == 0 ||
            !winRatePct.isFinite() || !avgRewardR.isFinite() ||
            !riskPerTradePct.isFinite() || !costDragR.isFinite()
        ) {
            return MonteCarloResult(
                iterations = safeIterations,
                tradesPerRun = safeTrades,
                medianFinalEquityPct = 100.0,
                p5FinalEquityPct = 100.0,
                p95FinalEquityPct = 100.0,
                maxDdP95Pct = 0.0,
                riskOfRuin10Pct = 0.0,
                profitFactor2xCost = 0.0,
                passesReleaseGates = false,
                sampleCurves = emptyList()
            )
        }
        val rng = Random(seed)
        val wr = (winRatePct / 100.0).coerceIn(0.05, 0.95)
        val safeRewardR = avgRewardR.coerceAtLeast(0.0)
        val safeRisk = riskPerTradePct.coerceIn(0.1, 5.0) / 100.0
        val safeCostDragR = costDragR.coerceAtLeast(0.0)
        val finalEquities = DoubleArray(safeIterations)
        val maxDrawdowns = DoubleArray(safeIterations)
        var ruinCount = 0
        var sumWin2x = 0.0
        var sumLoss2x = 0.0
        val sampleCurves = ArrayList<List<Double>>(12)
        // If inputs are already net of 1x cost, apply only 1x additional stress drag to avoid triple-charging.
        val step2xCost = if (inputsAlreadyNet) safeCostDragR else safeCostDragR * 2.0

        for (iter in 0 until safeIterations) {
            var equity = 100.0
            var peak = 100.0
            var maxDd = 0.0
            var hitRuin = false
            val curve = if (iter < 12) ArrayList<Double>(safeTrades + 1).apply { add(100.0) } else null

            for (t in 0 until safeTrades) {
                val isWin = rng.nextDouble() < wr
                val rMultiple = if (isWin) (safeRewardR - step2xCost) else -(1.0 + step2xCost)
                if (isWin && rMultiple > 0) sumWin2x += rMultiple else sumLoss2x += abs(rMultiple)
                equity *= (1.0 + rMultiple * safeRisk)
                equity = max(1.0, equity)
                if (equity > peak) peak = equity
                val ddPct = ((peak - equity) / peak) * 100.0
                if (ddPct > maxDd) maxDd = ddPct
                if (equity <= 90.0) hitRuin = true
                curve?.add(equity)
            }
            finalEquities[iter] = equity
            maxDrawdowns[iter] = maxDd
            if (hitRuin) ruinCount++
            if (curve != null) sampleCurves.add(curve)
        }

        val eqList = finalEquities.toList()
        val ddList = maxDrawdowns.toList()
        val pf2x = if (sumLoss2x > 1e-6) sumWin2x / sumLoss2x else 0.0
        val maxDdP95 = Indicators.percentile(ddList, 95.0)
        val ror10 = (ruinCount.toDouble() / safeIterations.toDouble()) * 100.0

        return MonteCarloResult(
            iterations = safeIterations,
            tradesPerRun = safeTrades,
            medianFinalEquityPct = Indicators.percentile(eqList, 50.0),
            p5FinalEquityPct = Indicators.percentile(eqList, 5.0),
            p95FinalEquityPct = Indicators.percentile(eqList, 95.0),
            maxDdP95Pct = maxDdP95,
            riskOfRuin10Pct = ror10,
            profitFactor2xCost = pf2x,
            passesReleaseGates = pf2x.isFinite() && maxDdP95.isFinite() && ror10.isFinite() &&
                pf2x > 1.20 && maxDdP95 <= 15.0 && ror10 < 2.0,
            sampleCurves = sampleCurves
        )
    }
}
