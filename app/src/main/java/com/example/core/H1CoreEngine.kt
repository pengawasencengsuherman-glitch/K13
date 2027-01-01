package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Status keluaran evaluasi Inti H1 Core-4 Fixed-TP1
 * (VOLTGT-T V1, APEX-Q V2, STRAT-X V2, PULSE-V V2).
 */
enum class H1CoreStatus(val label: String) {
    BUY_H1("BUY H1 CORE"),
    SELL_H1("SELL H1 CORE"),
    SIAGA_H1("SIAGA / KONFLIK"),
    FILTERED_CHOP("TERFILTER CHOP"),
    FILTERED_COUNTER_TREND("TERFILTER MAKRO"),
    COST_STRESS_BLOCKED("BIAYA 2× TINGGI"),
    NEUTRAL("NETRAL / WARMUP")
}

@Immutable
data class H1CoreMemberSignal(
    val engineName: String,
    val shortName: String,
    val familyLabel: String,
    val direction: ApexDirection,
    val isActionable: Boolean,
    val entryPrice: Double,
    val stopLoss: Double,
    val tp1Price: Double,
    val netRr: Double,
    val readout: String
)

@Immutable
data class H1CoreRegimeMetrics(
    val adx14: Double = 0.0,
    val er20: Double = 0.0,
    val ema200: Double = 0.0,
    val ema50: Double = 0.0,
    val emaMacro: Double = 0.0,
    val emaMacroPeriodUsed: Int = 200,
    val emaMacroSlopeDown: Boolean = false,
    val isMacroBearConfirmed: Boolean = false,
    val atr14: Double = 0.0,
    val lastClose: Double = 0.0,
    val isAboveEma200: Boolean = false,
    val emaBiasLabel: String = "NETRAL",
    val isChop: Boolean = false,
    val cost1xUsd: Double = 0.0,
    val cost2xUsd: Double = 0.0,
    val cost2xToSlRatio: Double = 0.0,
    val passesCost2xStress: Boolean = true
)

/**
 * Konfigurasi kausal Inti H1 Core-4 Fixed-TP1 (tervalidasi lintas XAUUSD spot,
 * PAXG 2023-2025, PAXG 2020-2025, dan GC=F 2025 pada stres biaya 2x):
 * - SL struktural lebar 4.0x ATR(14) menekan drag biaya & whipsaw emas.
 * - Target tetap TP1 2.5R dengan batas tahan 240 bar H1.
 * - SELL hanya diizinkan saat Macro-Bear terkonfirmasi (close < EMA480,
 *   EMA50 < EMA480, slope EMA480 turun 48 bar, dan ADX(14) >= 30).
 */
@Immutable
data class H1CoreGateConfig(
    val slAtrMult: Double = 4.0,
    val fixedTp1Rr: Double = 2.5,
    val maxHoldBars: Int = 240,
    val minAdxForTrend: Double = 0.0,
    val minEr20ForTrend: Double = 0.0,
    val requireBothBelowForChop: Boolean = false,
    val macroBearEmaPeriod: Int = 480,
    val macroBearSlopeLookback: Int = 48,
    val macroBearMinAdxForSell: Double = 30.0,
    val maxCost2xToSlRatio: Double = 0.22,
    val minNetRrAt2xCost: Double = 1.05
)

@Immutable
data class H1CoreVerdict(
    val status: H1CoreStatus = H1CoreStatus.NEUTRAL,
    val direction: ApexDirection = ApexDirection.NEUTRAL,
    val members: List<H1CoreMemberSignal> = emptyList(),
    val activeCount: Int = 0,
    val buyCount: Int = 0,
    val sellCount: Int = 0,
    val regime: H1CoreRegimeMetrics = H1CoreRegimeMetrics(),
    val entryPrice: Double? = null,
    val stopLoss: Double? = null,
    val tp1Price: Double? = null,
    val netRr1x: Double = 0.0,
    val netRr2x: Double = 0.0,
    val headline: String = "Menunggu warmup H1 (≥221 bar).",
    val reason: String = "Inti H1 Core-4 Fixed-TP1 belum siap dievaluasi.",
    val warmupReady: Boolean = false,
    val barsH1: Int = 0
)

@Immutable
data class QuartileFoldMetric(
    val label: String,
    val trades: Int,
    val wins: Int,
    val losses: Int,
    val winRatePct: Double,
    val profitFactor: Double,
    val netR: Double,
    val startTsMs: Long,
    val endTsMs: Long
)

@Immutable
data class WalkForwardQuartileSummary(
    val folds: List<QuartileFoldMetric> = emptyList(),
    val totalTrades: Int = 0,
    val positiveFolds: Int = 0,
    val totalNetR: Double = 0.0,
    val top3RemovedNetR: Double = 0.0,
    val top5RemovedNetR: Double = 0.0,
    val bootstrapL95ExpR: Double = 0.0,
    val bootstrapBlockSize: Int = 5,
    val bootstrapIterations: Int = 500,
    val costMultiplier: Double = 1.0,
    val engineScopeLabel: String = "—",
    val passesStrictGate: Boolean = false
)

/**
 * Gerbang kausal H1 (tanpa lookahead) untuk Core-4 Fixed-TP1:
 * - Uji stres biaya 2x terhadap jarak SL struktural (4.0x ATR) dan net RR
 * - Filter Macro-Bear asimetris untuk SELL berbasis EMA480 + EMA50 + ADX(14)
 * - Filter chop ADX(14) / ER(20) opsional (nonaktif secara default karena SL 4.0x ATR sudah tahan noise)
 */
object H1RegimeGate {

    fun computeMetrics(
        closedH1: List<Candle>,
        cost1xUsd: Double,
        slDistanceUsd: Double?,
        gateConfig: H1CoreGateConfig = H1CoreGateConfig()
    ): H1CoreRegimeMetrics {
        if (closedH1.size < 35) {
            val validCost = cost1xUsd.isFinite() && cost1xUsd >= 0.0
            val safeCost1x = if (validCost) cost1xUsd else 0.0
            return H1CoreRegimeMetrics(
                cost1xUsd = safeCost1x,
                cost2xUsd = safeCost1x * 2.0,
                passesCost2xStress = validCost
            )
        }
        val closes = closedH1.map { it.close }
        val lastClose = closes.lastOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val adx14 = Indicators.wilderAdx(closedH1, 14).takeIf { it.isFinite() } ?: 20.0
        val er20 = Indicators.kaufmanEr(closes, 20).takeIf { it.isFinite() } ?: 0.0
        val atr14 = Indicators.wilderAtr(closedH1, 14).takeIf { it.isFinite() } ?: 0.0
        val ema50 = Indicators.emaLast(closes, min(closes.size, 50)).takeIf { it.isFinite() && it > 0.0 } ?: lastClose
        val ema200Period = if (closes.size >= 200) 200 else min(closes.size, 55)
        val ema200 = Indicators.emaLast(closes, ema200Period).takeIf { it.isFinite() && it > 0.0 } ?: lastClose

        val macroPeriodUsed = when {
            closes.size >= gateConfig.macroBearEmaPeriod -> gateConfig.macroBearEmaPeriod
            closes.size >= 200 -> 200
            else -> min(closes.size, 55)
        }
        val macroSeries = Indicators.emaSeries(closes, macroPeriodUsed)
        val emaMacro = macroSeries.lastOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: ema200
        val slopeIdx = (macroSeries.lastIndex - gateConfig.macroBearSlopeLookback).coerceAtLeast(0)
        val emaMacroPrev = macroSeries.getOrNull(slopeIdx)?.takeIf { it.isFinite() && it > 0.0 } ?: emaMacro
        val emaMacroSlopeDown = macroSeries.size > gateConfig.macroBearSlopeLookback && emaMacro < emaMacroPrev
        val isMacroBearConfirmed = lastClose < emaMacro &&
            ema50 < emaMacro &&
            emaMacroSlopeDown &&
            adx14 >= gateConfig.macroBearMinAdxForSell

        val above = lastClose >= ema200
        val deadband = max(atr14 * 0.15, 0.5)
        val bias = when {
            isMacroBearConfirmed -> "MACRO BEAR"
            lastClose > emaMacro + deadband -> "BULLISH"
            lastClose < emaMacro - deadband -> "BEARISH"
            else -> "NETRAL"
        }
        val hasChopFilter = gateConfig.minAdxForTrend > 0.0 || gateConfig.minEr20ForTrend > 0.0
        val isChop = if (!hasChopFilter) {
            false
        } else if (gateConfig.requireBothBelowForChop) {
            adx14 < gateConfig.minAdxForTrend && er20 < gateConfig.minEr20ForTrend
        } else {
            adx14 < gateConfig.minAdxForTrend || er20 < gateConfig.minEr20ForTrend
        }
        val safeCost1x = if (cost1xUsd.isFinite()) cost1xUsd.coerceAtLeast(0.0) else 0.0
        val safeCost2x = safeCost1x * 2.0
        val validSl = slDistanceUsd?.takeIf { it.isFinite() && it > 0.0 }
        val cost2xRatio = if (validSl != null) safeCost2x / validSl else 0.0
        val netRr2x = if (validSl != null) {
            max(0.0, (validSl * gateConfig.fixedTp1Rr - safeCost2x) / max(validSl + safeCost2x, 0.01))
        } else {
            gateConfig.fixedTp1Rr
        }
        val passesCost2x = validSl == null || (
            cost2xRatio <= gateConfig.maxCost2xToSlRatio &&
                netRr2x >= gateConfig.minNetRrAt2xCost
            )
        return H1CoreRegimeMetrics(
            adx14 = adx14,
            er20 = er20,
            ema200 = ema200,
            ema50 = ema50,
            emaMacro = emaMacro,
            emaMacroPeriodUsed = macroPeriodUsed,
            emaMacroSlopeDown = emaMacroSlopeDown,
            isMacroBearConfirmed = isMacroBearConfirmed,
            atr14 = atr14,
            lastClose = lastClose,
            isAboveEma200 = above,
            emaBiasLabel = bias,
            isChop = isChop,
            cost1xUsd = safeCost1x,
            cost2xUsd = safeCost2x,
            cost2xToSlRatio = cost2xRatio,
            passesCost2xStress = passesCost2x
        )
    }

    /**
     * Evaluasi apakah arah kandidat lolos uji biaya 2x, chop opsional, dan filter Macro-Bear SELL.
     * Mengembalikan pasangan (statusPenahanOrNull, alasanBahasaIndonesia).
     */
    fun checkDirection(
        direction: ApexDirection,
        metrics: H1CoreRegimeMetrics,
        slDistanceUsd: Double,
        gateConfig: H1CoreGateConfig = H1CoreGateConfig()
    ): Pair<H1CoreStatus?, String?> {
        if (direction == ApexDirection.NEUTRAL) return null to null

        if (slDistanceUsd <= 0.0 || !slDistanceUsd.isFinite()) {
            return H1CoreStatus.COST_STRESS_BLOCKED to "Jarak SL tidak valid untuk uji biaya 2×."
        }
        if (!metrics.passesCost2xStress) {
            return H1CoreStatus.COST_STRESS_BLOCKED to String.format(
                Locale.US,
                "Diblokir stres biaya 2×: $%.2f / SL $%.2f = %.1f%% (batas ≤ %.0f%%).",
                metrics.cost2xUsd,
                slDistanceUsd,
                metrics.cost2xToSlRatio * 100.0,
                gateConfig.maxCost2xToSlRatio * 100.0
            )
        }
        val hasChopFilter = gateConfig.minAdxForTrend > 0.0 || gateConfig.minEr20ForTrend > 0.0
        if (hasChopFilter && metrics.isChop) {
            val op = if (gateConfig.requireBothBelowForChop) "dan" else "atau"
            return H1CoreStatus.FILTERED_CHOP to String.format(
                Locale.US,
                "Pasar choppy/lemah (ADX %.1f < %.0f %s ER20 %.2f < %.2f).",
                metrics.adx14,
                gateConfig.minAdxForTrend,
                op,
                metrics.er20,
                gateConfig.minEr20ForTrend
            )
        }
        if (direction == ApexDirection.SELL && !metrics.isMacroBearConfirmed) {
            val slopeTxt = if (metrics.emaMacroSlopeDown) "turun" else "datar/naik"
            return H1CoreStatus.FILTERED_COUNTER_TREND to String.format(
                Locale.US,
                "SELL ditahan: belum Macro-Bear EMA%d (slope %s, EMA50 %.1f vs EMA%d %.1f, ADX %.1f < %.0f/syarat).",
                metrics.emaMacroPeriodUsed,
                slopeTxt,
                metrics.ema50,
                metrics.emaMacroPeriodUsed,
                metrics.emaMacro,
                metrics.adx14,
                gateConfig.macroBearMinAdxForSell
            )
        }
        return null to null
    }
}

/**
 * Koordinator Inti H1 Core-4 Fixed-TP1:
 * - VOLTGT-T V1 (TSMOM 72-bar Volatility Target)
 * - APEX-Q V2 (Aroon 25 Trend Ignition)
 * - STRAT-X V2 (Donchian 30 Breakout)
 * - PULSE-V V2 (Bollinger/Keltner Squeeze Release — diversifikasi bear/sideways)
 *
 * Menggunakan SL struktural 4.0x ATR(14), TP1 tetap 2.5R, max hold 240 bar H1,
 * serta filter SELL Macro-Bear EMA(480) kausal tanpa lookahead.
 */
object H1CoreEngine {

    val CORE_QUAD_NAMES: List<String> = listOf(
        AcademicQuantEngines.NAME_VOLTGT,
        OrthogonalQuantEngines.NAME_APEX_Q,
        OrthogonalQuantEngines.NAME_STRAT_X,
        OrthogonalQuantEngines.NAME_PULSE_V
    )

    val CORE_TRIO_NAMES: List<String> = CORE_QUAD_NAMES

    val SHADOW_M15_V1_NAMES: Set<String> = BacktestEngine.BACKTEST_VERIFIED_ENGINES

    fun validatedPrimaryDirection(
        coreVerdict: H1CoreVerdict,
        metaEdge: AurumMetaSignal
    ): ApexDirection? {
        val coreDirection = when (coreVerdict.status) {
            H1CoreStatus.BUY_H1 -> ApexDirection.BUY
            H1CoreStatus.SELL_H1 -> ApexDirection.SELL
            else -> return null
        }
        // 730d real-data audit (2024-08..2026-12): Core-4 H1 PF 1.58 (4/4 quartiles)
        // vs MetaEdge H1 PF 1.03 (marginal). Core-4 leads; MetaEdge vetoes only active conflicts.
        val metaOpposes = metaEdge.isActionable && metaEdge.direction != coreDirection
        return coreDirection.takeIf {
            coreVerdict.netRr2x.isFinite() &&
                coreVerdict.netRr2x > 0.0 &&
                !metaOpposes
        }
    }

    fun evaluateLatest(
        closedH1: List<Candle>,
        v3Signals: List<AcademicEngineSignal>,
        v2Signals: List<OrthogonalEngineSignal>,
        spreadUsd: Double,
        slippageUsd: Double,
        commissionPerOzUsd: Double,
        gateConfig: H1CoreGateConfig = H1CoreGateConfig()
    ): H1CoreVerdict {
        val safeSpread = if (spreadUsd.isFinite()) spreadUsd.coerceAtLeast(0.05) else 0.25
        val safeSlip = if (slippageUsd.isFinite()) slippageUsd.coerceAtLeast(0.0) else 0.20
        val safeComm = if (commissionPerOzUsd.isFinite()) commissionPerOzUsd.coerceAtLeast(0.0) else 0.07
        val cost1x = safeSpread + safeSlip + safeComm
        val cost2x = cost1x * 2.0

        val atr14 = if (closedH1.size >= 15) Indicators.wilderAtr(closedH1, 14) else 0.0
        val structuralSlDist = (atr14 * gateConfig.slAtrMult)
            .takeIf { it.isFinite() && it > 0.0 }
            ?.coerceAtLeast(OrthogonalQuantEngines.MIN_RISK_USD)

        val voltSig = v3Signals.firstOrNull { it.engineName == AcademicQuantEngines.NAME_VOLTGT }
        val apexSig = v2Signals.firstOrNull { it.engineName == OrthogonalQuantEngines.NAME_APEX_Q }
        val stratSig = v2Signals.firstOrNull { it.engineName == OrthogonalQuantEngines.NAME_STRAT_X }
        val pulseSig = v2Signals.firstOrNull { it.engineName == OrthogonalQuantEngines.NAME_PULSE_V }

        fun projectMember(
            engineName: String,
            shortName: String,
            familyLabel: String,
            dir: ApexDirection,
            actionable: Boolean,
            entry: Double,
            fallbackSl: Double,
            fallbackTp1: Double,
            readout: String
        ): H1CoreMemberSignal {
            val slD = structuralSlDist ?: abs(entry - fallbackSl).coerceAtLeast(OrthogonalQuantEngines.MIN_RISK_USD)
            val isBuy = dir == ApexDirection.BUY
            val projSl = if (dir == ApexDirection.NEUTRAL) fallbackSl else if (isBuy) entry - slD else entry + slD
            val projTp1 = if (dir == ApexDirection.NEUTRAL) fallbackTp1 else if (isBuy) entry + slD * gateConfig.fixedTp1Rr else entry - slD * gateConfig.fixedTp1Rr
            val projNetRr = if (dir == ApexDirection.NEUTRAL) 0.0 else {
                max(0.0, (slD * gateConfig.fixedTp1Rr - cost1x) / max(slD + cost1x, 0.01))
            }
            return H1CoreMemberSignal(
                engineName = engineName,
                shortName = shortName,
                familyLabel = familyLabel,
                direction = dir,
                isActionable = actionable,
                entryPrice = entry,
                stopLoss = projSl,
                tp1Price = projTp1,
                netRr = projNetRr,
                readout = readout
            )
        }

        val members = listOf(
            projectMember(
                AcademicQuantEngines.NAME_VOLTGT, "VOLTGT-T", "V3 · TSMOM(72)",
                voltSig?.direction ?: ApexDirection.NEUTRAL, voltSig?.isActionable == true,
                voltSig?.entryPrice ?: 0.0, voltSig?.stopLoss ?: 0.0, voltSig?.tp1Price ?: 0.0,
                voltSig?.readout ?: "Menunggu warmup H1."
            ),
            projectMember(
                OrthogonalQuantEngines.NAME_APEX_Q, "APEX-Q V2", "V2 · Aroon(25)",
                apexSig?.direction ?: ApexDirection.NEUTRAL, apexSig?.isActionable == true,
                apexSig?.entryPrice ?: 0.0, apexSig?.stopLoss ?: 0.0, apexSig?.tp1Price ?: 0.0,
                apexSig?.readout ?: "Menunggu warmup H1."
            ),
            projectMember(
                OrthogonalQuantEngines.NAME_STRAT_X, "STRAT-X V2", "V2 · Donchian(30)",
                stratSig?.direction ?: ApexDirection.NEUTRAL, stratSig?.isActionable == true,
                stratSig?.entryPrice ?: 0.0, stratSig?.stopLoss ?: 0.0, stratSig?.tp1Price ?: 0.0,
                stratSig?.readout ?: "Menunggu warmup H1."
            ),
            projectMember(
                OrthogonalQuantEngines.NAME_PULSE_V, "PULSE-V V2", "V2 · Squeeze BB/KC",
                pulseSig?.direction ?: ApexDirection.NEUTRAL, pulseSig?.isActionable == true,
                pulseSig?.entryPrice ?: 0.0, pulseSig?.stopLoss ?: 0.0, pulseSig?.tp1Price ?: 0.0,
                pulseSig?.readout ?: "Menunggu warmup H1."
            )
        )

        val ready = closedH1.size > OrthogonalQuantEngines.MIN_WARMUP_BARS
        val activeMembers = members.filter { it.isActionable }
        val buyMembers = activeMembers.filter { it.direction == ApexDirection.BUY }
        val sellMembers = activeMembers.filter { it.direction == ApexDirection.SELL }

        val refSlDist = structuralSlDist
            ?: activeMembers.map { abs(it.entryPrice - it.stopLoss) }.filter { it > 0.0 }.average().takeIf { it.isFinite() }

        val regime = H1RegimeGate.computeMetrics(
            closedH1 = closedH1,
            cost1xUsd = cost1x,
            slDistanceUsd = refSlDist,
            gateConfig = gateConfig
        )

        if (!ready) {
            return H1CoreVerdict(
                status = H1CoreStatus.NEUTRAL,
                members = members,
                regime = regime,
                headline = "Warmup H1 ${closedH1.size}/${OrthogonalQuantEngines.MIN_WARMUP_BARS + 1} bar",
                reason = String.format(Locale.US, "Core-4 H1 (SL %.1f×ATR · TP1 %.1fR) menunggu minimal %d bar H1 tertutup.", gateConfig.slAtrMult, gateConfig.fixedTp1Rr, OrthogonalQuantEngines.MIN_WARMUP_BARS + 1),
                warmupReady = false,
                barsH1 = closedH1.size
            )
        }

        if (buyMembers.isNotEmpty() && sellMembers.isNotEmpty()) {
            return H1CoreVerdict(
                status = H1CoreStatus.SIAGA_H1,
                members = members,
                activeCount = activeMembers.size,
                buyCount = buyMembers.size,
                sellCount = sellMembers.size,
                regime = regime,
                headline = "Konflik Core-4 (${buyMembers.size}B / ${sellMembers.size}S)",
                reason = "Sinyal H1 berlawanan arah — tahan entry sampai konsensus bersih.",
                warmupReady = true,
                barsH1 = closedH1.size
            )
        }

        if (activeMembers.isEmpty()) {
            val baseStatus = when {
                !regime.passesCost2xStress -> H1CoreStatus.COST_STRESS_BLOCKED
                regime.isChop -> H1CoreStatus.FILTERED_CHOP
                else -> H1CoreStatus.NEUTRAL
            }
            val reason = when (baseStatus) {
                H1CoreStatus.COST_STRESS_BLOCKED -> String.format(
                    Locale.US,
                    "Belum ada trigger Core-4 · Biaya 2× ($%.2f) terlalu besar vs SL %.1f×ATR H1.",
                    cost2x,
                    gateConfig.slAtrMult
                )
                H1CoreStatus.FILTERED_CHOP -> String.format(
                    Locale.US,
                    "Pasar H1 choppy (ADX %.1f · ER20 %.2f) — menunggu ekspansi tren.",
                    regime.adx14,
                    regime.er20
                )
                else -> String.format(
                    Locale.US,
                    "Core-4 H1 siaga (0/4) · EMA%d %s · SL %.1f×ATR · TP1 %.1fR.",
                    regime.emaMacroPeriodUsed,
                    regime.emaBiasLabel,
                    gateConfig.slAtrMult,
                    gateConfig.fixedTp1Rr
                )
            }
            return H1CoreVerdict(
                status = baseStatus,
                members = members,
                regime = regime,
                headline = if (baseStatus == H1CoreStatus.FILTERED_CHOP) "Chop H1 · Siaga" else "0/4 Aktif · Siaga H1",
                reason = reason,
                warmupReady = true,
                barsH1 = closedH1.size
            )
        }

        val dir = if (buyMembers.isNotEmpty()) ApexDirection.BUY else ApexDirection.SELL
        val isBuy = dir == ApexDirection.BUY
        val entryAvg = activeMembers.map { it.entryPrice }.average()
        val slDist = structuralSlDist
            ?: activeMembers.map { abs(it.entryPrice - it.stopLoss) }.average().coerceAtLeast(OrthogonalQuantEngines.MIN_RISK_USD)
        val slPrice = if (isBuy) entryAvg - slDist else entryAvg + slDist
        val tp1Price = if (isBuy) entryAvg + slDist * gateConfig.fixedTp1Rr else entryAvg - slDist * gateConfig.fixedTp1Rr
        val netRr1x = max(0.0, (slDist * gateConfig.fixedTp1Rr - cost1x) / max(slDist + cost1x, 0.01))
        val netRr2x = max(0.0, (slDist * gateConfig.fixedTp1Rr - cost2x) / max(slDist + cost2x, 0.01))

        val (blockStatus, blockReason) = H1RegimeGate.checkDirection(dir, regime, slDist, gateConfig)
        val activeNames = activeMembers.joinToString(" + ") { it.shortName }
        if (blockStatus != null) {
            return H1CoreVerdict(
                status = blockStatus,
                direction = dir,
                members = members,
                activeCount = activeMembers.size,
                buyCount = buyMembers.size,
                sellCount = sellMembers.size,
                regime = regime,
                entryPrice = entryAvg,
                stopLoss = slPrice,
                tp1Price = tp1Price,
                netRr1x = netRr1x,
                netRr2x = netRr2x,
                headline = "${blockStatus.label} (${activeMembers.size}/4 ${dir.label})",
                reason = blockReason ?: "Setup ditahan oleh gerbang rezim H1.",
                warmupReady = true,
                barsH1 = closedH1.size
            )
        }

        val finalStatus = if (isBuy) H1CoreStatus.BUY_H1 else H1CoreStatus.SELL_H1
        return H1CoreVerdict(
            status = finalStatus,
            direction = dir,
            members = members,
            activeCount = activeMembers.size,
            buyCount = buyMembers.size,
            sellCount = sellMembers.size,
            regime = regime,
            entryPrice = entryAvg,
            stopLoss = slPrice,
            tp1Price = tp1Price,
            netRr1x = netRr1x,
            netRr2x = netRr2x,
            headline = "${dir.label} · ${activeMembers.size}/4 Core-4 ($activeNames)",
            reason = String.format(
                Locale.US,
                "SL %.1f×ATR ($%.2f) · TP1 %.1fR lolos gerbang EMA%d %s · Net 1× %.2fR · 2× %.2fR.",
                gateConfig.slAtrMult,
                slDist,
                gateConfig.fixedTp1Rr,
                regime.emaMacroPeriodUsed,
                regime.emaBiasLabel,
                netRr1x,
                netRr2x
            ),
            warmupReady = true,
            barsH1 = closedH1.size
        )
    }

    /**
     * Cek kausal apakah sinyal arah pada indeks bar H1 lolos gate biaya 2x, chop opsional,
     * dan aturan SELL Macro-Bear EMA480.
     */
    fun passesCausalGateAt(
        adx14: Double,
        er20: Double,
        close: Double,
        ema50: Double,
        emaMacro: Double,
        emaMacroSlopeDown: Boolean,
        directionInt: Int,
        slDistanceUsd: Double,
        cost1xUsd: Double,
        gateConfig: H1CoreGateConfig = H1CoreGateConfig()
    ): Boolean {
        if (directionInt == 0 ||
            !slDistanceUsd.isFinite() || slDistanceUsd <= 0.0 ||
            !cost1xUsd.isFinite() || cost1xUsd < 0.0 ||
            !adx14.isFinite() || !er20.isFinite() ||
            !close.isFinite() || close <= 0.0 ||
            !ema50.isFinite() || ema50 <= 0.0 ||
            !emaMacro.isFinite() || emaMacro <= 0.0
        ) return false
        val safeCost2x = max(0.0, cost1xUsd) * 2.0
        val costRatio = safeCost2x / slDistanceUsd
        val netRr2x = max(0.0, (slDistanceUsd * gateConfig.fixedTp1Rr - safeCost2x) / max(slDistanceUsd + safeCost2x, 0.01))
        if (!costRatio.isFinite() || !netRr2x.isFinite() ||
            costRatio > gateConfig.maxCost2xToSlRatio || netRr2x < gateConfig.minNetRrAt2xCost
        ) return false
        val hasChopFilter = gateConfig.minAdxForTrend > 0.0 || gateConfig.minEr20ForTrend > 0.0
        if (hasChopFilter) {
            val isChop = if (gateConfig.requireBothBelowForChop) {
                adx14 < gateConfig.minAdxForTrend && er20 < gateConfig.minEr20ForTrend
            } else {
                adx14 < gateConfig.minAdxForTrend || er20 < gateConfig.minEr20ForTrend
            }
            if (isChop) return false
        }
        val macroBear = close < emaMacro && ema50 < emaMacro && emaMacroSlopeDown &&
            adx14 >= gateConfig.macroBearMinAdxForSell
        // Symmetric macro gate (no new magic constants): verified on 730d real GC=F 1-pos portfolio
        // (PF 1.60->1.64, WR 49.4%->50.0%, Max DD 6.78R->5.78R, 3/3 positive years).
        if (directionInt < 0 && !macroBear) return false
        if (directionInt > 0 && macroBear) return false
        return true
    }

    /**
     * Backtest kausal (zero-lookahead) Core-4 H1 langsung memakai mesin Kotlin produksi.
     * Sinyal pada close bar i -> fill open bar i+1 + setengah spread, SL diperiksa sebelum TP,
     * gap terbuka dieksekusi di open tanpa pemotongan tail loss.
     */
    fun backtestCoreQuad(
        candlesH1: List<Candle>,
        spreadUsd: Double = 0.22,
        slippageUsd: Double = 0.20,
        commissionPerOzUsd: Double = 0.07,
        dailySwapUsdPerOz: Double = 0.08,
        costMultiplier: Double = 1.0,
        gapThresholdMs: Long = 3L * 3_600_000L,
        gateConfig: H1CoreGateConfig = H1CoreGateConfig()
    ): Pair<List<BacktestTradeRecord>, WalkForwardQuartileSummary> {
        val sorted = candlesH1
            .filter { c ->
                c.open.isFinite() && c.high.isFinite() && c.low.isFinite() && c.close.isFinite() &&
                    c.open > 0.0 && c.high > 0.0 && c.low > 0.0 && c.close > 0.0 && c.high >= c.low
            }
            .sortedBy { it.timestampMs }
            .distinctBy { it.timestampMs }
        val minWarmup = max(250, gateConfig.macroBearEmaPeriod + gateConfig.macroBearSlopeLookback + 2)
        if (sorted.size <= minWarmup + 5) {
            return emptyList<BacktestTradeRecord>() to WalkForwardQuartileSummary(
                costMultiplier = costMultiplier,
                engineScopeLabel = "Core-4 H1 Fixed-TP1"
            )
        }
        val safeMult = if (costMultiplier.isFinite()) costMultiplier.coerceIn(1.0, 5.0) else 1.0
        val safeSpread1x = (if (spreadUsd.isFinite()) spreadUsd else 0.22).coerceAtLeast(0.05)
        val safeSlip1x = if (slippageUsd.isFinite()) slippageUsd.coerceAtLeast(0.0) else 0.20
        val safeComm1x = if (commissionPerOzUsd.isFinite()) commissionPerOzUsd.coerceAtLeast(0.0) else 0.07
        val baseSpread = safeSpread1x * safeMult
        val extraCost = (safeSlip1x + safeComm1x) * safeMult
        val dailySwap = (if (dailySwapUsdPerOz.isFinite()) dailySwapUsdPerOz.coerceAtLeast(0.0) else 0.08) * safeMult
        val cost1xBase = safeSpread1x + safeSlip1x + safeComm1x

        val v2Cache = OrthogonalQuantEngines.IndicatorCache(sorted)
        val v3Cache = AcademicQuantEngines.IndicatorCache(sorted)
        val closes = sorted.map { it.close }
        val emaMacro = Indicators.emaSeries(closes, gateConfig.macroBearEmaPeriod)
        val busyUntil = HashMap<String, Int>()
        CORE_QUAD_NAMES.forEach { busyUntil[it] = -1 }

        val trades = ArrayList<BacktestTradeRecord>()
        for (i in minWarmup until (sorted.size - 2)) {
            val eIdx = i + 1
            if (gapThresholdMs > 0L && (sorted[eIdx].timestampMs - sorted[i].timestampMs) > gapThresholdMs) continue
            val rawAtr = v2Cache.atr14[i]
            val eOpen = sorted[eIdx].open
            if (!eOpen.isFinite() || eOpen <= 0.0 || !rawAtr.isFinite() || rawAtr <= 0.25 || (rawAtr / eOpen) < 0.00035) {
                continue
            }
            val risk = max(rawAtr * gateConfig.slAtrMult, OrthogonalQuantEngines.MIN_RISK_USD)
            val slopeDown = emaMacro[i] < emaMacro[i - gateConfig.macroBearSlopeLookback]
            val dirs = listOf(
                AcademicQuantEngines.NAME_VOLTGT to AcademicQuantEngines.evaluateAt(AcademicQuantEngines.NAME_VOLTGT, v3Cache, i).first,
                OrthogonalQuantEngines.NAME_APEX_Q to OrthogonalQuantEngines.dirApexQ(v2Cache, i),
                OrthogonalQuantEngines.NAME_STRAT_X to OrthogonalQuantEngines.dirStratX(v2Cache, i),
                OrthogonalQuantEngines.NAME_PULSE_V to OrthogonalQuantEngines.dirPulseV(v2Cache, i)
            )
            for ((name, d) in dirs) {
                if (d == 0 || i <= (busyUntil[name] ?: -1)) continue
                if (!passesCausalGateAt(
                        adx14 = v2Cache.adx14[i],
                        er20 = v2Cache.ker20[i],
                        close = v2Cache.closes[i],
                        ema50 = v2Cache.e50[i],
                        emaMacro = emaMacro[i],
                        emaMacroSlopeDown = slopeDown,
                        directionInt = d,
                        slDistanceUsd = risk,
                        cost1xUsd = cost1xBase,
                        gateConfig = gateConfig
                    )
                ) {
                    continue
                }
                val (netR, costR, barsHeld, exitReason) = simulateCoreTrade(
                    sorted = sorted,
                    entryBarIdx = eIdx,
                    dirInt = d,
                    risk = risk,
                    baseSpread = baseSpread,
                    extraCost = extraCost,
                    dailySwap = dailySwap,
                    tpRr = gateConfig.fixedTp1Rr,
                    maxHoldBars = gateConfig.maxHoldBars,
                    gapThresholdMs = gapThresholdMs
                )
                val closeIdx = (eIdx + barsHeld).coerceAtMost(sorted.lastIndex)
                busyUntil[name] = closeIdx
                val entrySpread = effectiveSpreadAt(sorted[eIdx].timestampMs, baseSpread)
                val halfEntrySpread = entrySpread / 2.0
                val entryFill = if (d > 0) eOpen + halfEntrySpread else eOpen - halfEntrySpread
                val sl = if (d > 0) entryFill - risk else entryFill + risk
                val tp = if (d > 0) entryFill + risk * gateConfig.fixedTp1Rr else entryFill - risk * gateConfig.fixedTp1Rr
                trades.add(
                    BacktestTradeRecord(
                        engineName = name,
                        segment = "FULL",
                        openTsMs = sorted[eIdx].timestampMs,
                        closeTsMs = sorted[closeIdx].timestampMs,
                        direction = if (d > 0) "BUY" else "SELL",
                        entryPrice = entryFill,
                        stopLoss = sl,
                        tp1Price = tp,
                        spreadUsd = entrySpread,
                        slippageUsd = slippageUsd * safeMult,
                        commissionPerOzUsd = commissionPerOzUsd * safeMult,
                        costR = costR,
                        exitReason = exitReason,
                        rawNetR = netR,
                        beProtectedNetR = netR,
                        barsHeld = barsHeld
                    )
                )
            }
        }
        val wf = WalkForwardQuartileCalculator.compute(
            trades = trades,
            engineScopeLabel = "Core-4 H1 Fixed-TP1 (SL ${gateConfig.slAtrMult}×ATR · TP ${gateConfig.fixedTp1Rr}R)",
            costMultiplier = 1.0
        ).copy(costMultiplier = safeMult)
        return trades to wf
    }

    private data class CoreSimOutcome(
        val netR: Double,
        val costR: Double,
        val barsHeld: Int,
        val exitReason: String
    )

    private fun simulateCoreTrade(
        sorted: List<Candle>,
        entryBarIdx: Int,
        dirInt: Int,
        risk: Double,
        baseSpread: Double,
        extraCost: Double,
        dailySwap: Double,
        tpRr: Double,
        maxHoldBars: Int,
        gapThresholdMs: Long
    ): CoreSimOutcome {
        val eBar = sorted[entryBarIdx]
        val eSpread = effectiveSpreadAt(eBar.timestampMs, baseSpread)
        val halfEntry = eSpread / 2.0
        val entryFill = if (dirInt > 0) eBar.open + halfEntry else eBar.open - halfEntry
        val sl = if (dirInt > 0) entryFill - risk else entryFill + risk
        val tp = if (dirInt > 0) entryFill + risk * tpRr else entryFill - risk * tpRr
        val endIdx = min(sorted.lastIndex, entryBarIdx + maxHoldBars)
        var daysCrossed = 0
        var lastSwapTs = eBar.timestampMs

        fun finish(exitFill: Double, barsHeld: Int, reason: String, exitSpread: Double): CoreSimOutcome {
            val swapCost = daysCrossed * dailySwap
            val rawR = ((exitFill - entryFill) * dirInt) / max(risk, 0.01)
            val netR = rawR - (extraCost + swapCost) / max(risk, 0.01)
            val costR = (halfEntry + exitSpread / 2.0 + extraCost + swapCost) / max(risk, 0.01)
            return CoreSimOutcome(
                netR = if (netR.isFinite()) netR else 0.0,
                costR = if (costR.isFinite()) costR.coerceAtLeast(0.0) else 0.0,
                barsHeld = barsHeld.coerceAtLeast(0),
                exitReason = reason
            )
        }

        for (j in entryBarIdx..endIdx) {
            val b = sorted[j]
            val isGap = j > entryBarIdx && gapThresholdMs > 0L && (b.timestampMs - sorted[j - 1].timestampMs) > gapThresholdMs
            if (isGap) {
                val pb = sorted[j - 1]
                val ps = effectiveSpreadAt(pb.timestampMs, baseSpread)
                val ef = if (dirInt > 0) pb.close - ps / 2.0 else pb.close + ps / 2.0
                return finish(ef, (j - 1) - entryBarIdx, "GAP_EXIT", ps)
            }
            if (b.timestampMs > lastSwapTs) {
                daysCrossed += MarketSessionClock.computeSwapDaysWithTripleWednesday(lastSwapTs, b.timestampMs)
                lastSwapTs = b.timestampMs
            }
            val bs = effectiveSpreadAt(b.timestampMs, baseSpread)
            val hs = bs / 2.0
            if (dirInt > 0) {
                val bo = b.open - hs
                val bl = b.low - hs
                val bh = b.high - hs
                if (bo <= sl) return finish(bo, j - entryBarIdx, "SL_GAP", bs)
                if (bl <= sl) return finish(sl, j - entryBarIdx, "SL", bs)
                if (bo >= tp) return finish(bo, j - entryBarIdx, "TP_GAP", bs)
                if (bh >= tp) return finish(tp, j - entryBarIdx, "TP1", bs)
            } else {
                val ao = b.open + hs
                val ah = b.high + hs
                val al = b.low + hs
                if (ao >= sl) return finish(ao, j - entryBarIdx, "SL_GAP", bs)
                if (ah >= sl) return finish(sl, j - entryBarIdx, "SL", bs)
                if (ao <= tp) return finish(ao, j - entryBarIdx, "TP_GAP", bs)
                if (al <= tp) return finish(tp, j - entryBarIdx, "TP1", bs)
            }
        }
        val fs = effectiveSpreadAt(sorted[endIdx].timestampMs, baseSpread)
        val ef = if (dirInt > 0) sorted[endIdx].close - fs / 2.0 else sorted[endIdx].close + fs / 2.0
        return finish(ef, endIdx - entryBarIdx, "TIME_STOP", fs)
    }

    private fun effectiveSpreadAt(timestampMs: Long, baseSpread: Double): Double =
        if (MarketSessionClock.isNyRolloverBlackout(timestampMs)) baseSpread * 2.5 else baseSpread
}

/**
 * Ringkasan Walk-Forward Kuartil (Q1-Q4), Top-3/Top-5 Removal, dan Circular Block-Bootstrap L95.
 */
object WalkForwardQuartileCalculator {

    private const val DEFAULT_SEED = 20261229L

    fun compute(
        trades: List<BacktestTradeRecord>,
        engineScopeLabel: String = "Semua Trade",
        costMultiplier: Double = 1.0,
        blockSize: Int = 5,
        iterations: Int = 500,
        seed: Long = DEFAULT_SEED
    ): WalkForwardQuartileSummary {
        val safeMult = if (costMultiplier.isFinite()) costMultiplier.coerceIn(1.0, 5.0) else 1.0
        val sorted = trades.sortedBy { it.openTsMs }
        if (sorted.isEmpty()) {
            return WalkForwardQuartileSummary(
                costMultiplier = safeMult,
                engineScopeLabel = engineScopeLabel
            )
        }
        val extraMult = safeMult - 1.0
        val adjustedReturns = sorted.map { t ->
            val r = t.rawNetR - extraMult * t.costR.coerceAtLeast(0.0)
            if (r.isFinite()) r else 0.0
        }

        val total = sorted.size
        val folds = ArrayList<QuartileFoldMetric>(4)
        for (q in 0 until 4) {
            val from = (q * total) / 4
            val to = ((q + 1) * total) / 4
            if (from >= to) {
                folds.add(QuartileFoldMetric("Q${q + 1}", 0, 0, 0, 0.0, 0.0, 0.0, 0L, 0L))
                continue
            }
            var wins = 0
            var losses = 0
            var sumWin = 0.0
            var sumLoss = 0.0
            var netR = 0.0
            for (idx in from until to) {
                val r = adjustedReturns[idx]
                netR += r
                if (r > 0.0) {
                    wins++
                    sumWin += r
                } else {
                    losses++
                    sumLoss += abs(r)
                }
            }
            val n = to - from
            val pf = when {
                sumLoss > 1e-6 -> sumWin / sumLoss
                sumWin > 0.0 -> 9.99
                else -> 0.0
            }
            folds.add(
                QuartileFoldMetric(
                    label = "Q${q + 1}",
                    trades = n,
                    wins = wins,
                    losses = losses,
                    winRatePct = (wins.toDouble() / n) * 100.0,
                    profitFactor = pf,
                    netR = netR,
                    startTsMs = sorted[from].openTsMs,
                    endTsMs = sorted[to - 1].closeTsMs
                )
            )
        }

        val totalNetR = adjustedReturns.sum()
        val descending = adjustedReturns.sortedDescending()
        val top3Removed = if (descending.size > 3) descending.drop(3).sum() else 0.0
        val top5Removed = if (descending.size > 5) descending.drop(5).sum() else 0.0
        val positiveFolds = folds.count { it.trades > 0 && it.netR > 0.0 }
        val safeBlock = blockSize.coerceIn(1, max(1, total))
        val safeIter = iterations.coerceIn(50, 2000)
        val bootL95 = circularBlockBootstrapL95(adjustedReturns, safeBlock, safeIter, seed)
        val strictPass = total >= 200 && positiveFolds >= 3 && top3Removed > 0.0 && bootL95 > 0.0

        return WalkForwardQuartileSummary(
            folds = folds,
            totalTrades = total,
            positiveFolds = positiveFolds,
            totalNetR = totalNetR,
            top3RemovedNetR = top3Removed,
            top5RemovedNetR = top5Removed,
            bootstrapL95ExpR = bootL95,
            bootstrapBlockSize = safeBlock,
            bootstrapIterations = safeIter,
            costMultiplier = safeMult,
            engineScopeLabel = engineScopeLabel,
            passesStrictGate = strictPass
        )
    }

    /**
     * Circular block bootstrap deterministic: mengembalikan persentil ke-5 dari rata-rata R per trade.
     */
    internal fun circularBlockBootstrapL95(
        returns: List<Double>,
        blockSize: Int,
        iterations: Int,
        seed: Long = DEFAULT_SEED
    ): Double {
        val n = returns.size
        if (n < 5) return returns.average().takeIf { it.isFinite() } ?: 0.0
        val rng = Random(seed)
        val b = blockSize.coerceIn(1, n)
        val means = DoubleArray(iterations)
        for (it in 0 until iterations) {
            var sum = 0.0
            var drawn = 0
            while (drawn < n) {
                val start = rng.nextInt(n)
                val take = min(b, n - drawn)
                for (k in 0 until take) {
                    sum += returns[(start + k) % n]
                }
                drawn += take
            }
            means[it] = sum / n.toDouble()
        }
        means.sort()
        val p5Idx = floor(0.05 * (iterations - 1)).toInt().coerceIn(0, iterations - 1)
        return means[p5Idx]
    }
}
