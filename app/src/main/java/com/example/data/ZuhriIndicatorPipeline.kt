package com.example.data

import com.example.core.Candle
import com.example.core.FeedSource
import com.example.core.IndicatorSnapshot
import com.example.core.Indicators
import com.example.core.KeyPriceLevels
import com.example.core.LiveQuote
import com.example.core.MomentumState
import com.example.core.ZfCoreEngine
import kotlin.math.max

/**
 * Pure, stateless indicator computation & warmup seeding helpers extracted from
 * [ZuhriRepository]'s `recomputeEngineState` loop.
 */
internal object ZuhriIndicatorPipeline {

    data class IndicatorCacheKey(
        val evalM15Size: Int,
        val evalM15LastTs: Long,
        val evalM15LastCloseBits: Long,
        val evalH1Size: Int,
        val evalH1LastTs: Long,
        val alignedM5Size: Int,
        val alignedM5LastTs: Long,
        val offsetCents: Long,
        val spreadSampleCount: Int,
        val spreadLastBits: Long,
        val brokerPreset: String,
        val rangingSampleCount: Int,
        val m5Source: FeedSource,
        val m15Source: FeedSource,
        val h1Source: FeedSource
    )

    data class CachedIndicators(
        val key: IndicatorCacheKey,
        val atrM5: Double,
        val atrM15: Double,
        val adx14: Double,
        val closesM15: List<Double>,
        val er14: Double,
        val rsi14: Double,
        val bbUpper: Double,
        val bbMid: Double,
        val bbLower: Double,
        val vwapSeries: List<Double>,
        val vwap: Double,
        val ema50Htf: Double,
        val ema200Htf: Double,
        val htfBias: String,
        val asianHigh: Double,
        val asianLow: Double,
        val medVol: Double,
        val currentVol: Double,
        val medSpread: Double,
        val dynamicRangingZ90: Double,
        val momentum: MomentumState,
        val keyLevels: KeyPriceLevels?
    )

    data class IndicatorEvalResult(
        val bundle: CachedIndicators,
        val cacheHit: Boolean
    )

    fun computeOrReuseIndicators(
        prevCached: CachedIndicators?,
        evalM15: List<Candle>,
        evalH1: List<Candle>,
        alignedM5: List<Candle>,
        calM15Candles: List<Candle>,
        quote: LiveQuote?,
        offsetUsd: Double,
        spreadMeta: Pair<Int, Long>,
        spreadSampleList: List<Double>,
        brokerPreset: String,
        rangingZDriftSamples: List<Double>,
        m5Source: FeedSource,
        m15Source: FeedSource,
        h1Source: FeedSource
    ): IndicatorEvalResult {
        val indKey = IndicatorCacheKey(
            evalM15Size = evalM15.size,
            evalM15LastTs = evalM15.lastOrNull()?.timestampMs ?: 0L,
            evalM15LastCloseBits = (evalM15.lastOrNull()?.close ?: 0.0).toRawBits(),
            evalH1Size = evalH1.size,
            evalH1LastTs = evalH1.lastOrNull()?.timestampMs ?: 0L,
            alignedM5Size = alignedM5.size,
            alignedM5LastTs = alignedM5.lastOrNull()?.timestampMs ?: 0L,
            offsetCents = Math.round(offsetUsd * 100.0),
            spreadSampleCount = spreadMeta.first,
            spreadLastBits = spreadMeta.second,
            brokerPreset = brokerPreset,
            rangingSampleCount = rangingZDriftSamples.size,
            m5Source = m5Source,
            m15Source = m15Source,
            h1Source = h1Source
        )
        if (prevCached != null && prevCached.key == indKey) {
            return IndicatorEvalResult(prevCached, cacheHit = true)
        }

        val rawAtrM15 = if (evalM15.size >= 15) Indicators.wilderAtr(evalM15, 14) else 3.0
        val atrM15 = if (rawAtrM15.isFinite() && rawAtrM15 > 0.0) rawAtrM15 else 3.0
        val rawAtrM5 = if (alignedM5.size >= 15) Indicators.wilderAtr(alignedM5, 14) else (atrM15 * 0.55)
        val atrM5 = if (rawAtrM5.isFinite() && rawAtrM5 > 0.0) max(rawAtrM5, if (alignedM5.size >= 15) 0.0 else 1.5) else max(atrM15 * 0.55, 1.5)
        val rawAdx14 = if (evalM15.size >= 30) Indicators.wilderAdx(evalM15, 14) else 20.0
        val adx14 = if (rawAdx14.isFinite()) rawAdx14 else 20.0
        val closesM15 = evalM15.map { it.close }
        val er14 = Indicators.kaufmanEr(closesM15, 14)
        val rsi14 = Indicators.rsi14(closesM15, 14)
        val bb = Indicators.bollingerBands(closesM15, 20, 2.0)
        val vwapSeries = Indicators.sessionVwapSeries(evalM15)
        val vwap = vwapSeries.lastOrNull() ?: quote?.mid ?: closesM15.lastOrNull() ?: 0.0

        val closesH1 = evalH1.map { it.close }
        val useFastHtf = closesH1.size < 180
        val ema50Htf = when {
            closesH1.size >= 20 && useFastHtf -> Indicators.emaLast(closesH1, 21)
            closesH1.size >= 20 -> Indicators.emaLast(closesH1, 50)
            else -> vwap
        }
        val ema200Htf = when {
            closesH1.size >= 55 && useFastHtf -> Indicators.emaLast(closesH1, 55)
            closesH1.size >= 60 -> Indicators.emaLast(closesH1, 200)
            else -> ema50Htf
        }
        val htfBias = when {
            ema50Htf > ema200Htf + atrM15 * 0.05 -> "BULLISH"
            ema50Htf < ema200Htf - atrM15 * 0.05 -> "BEARISH"
            else -> "NETRAL"
        }

        val (asianHigh, asianLow) = Indicators.asianSessionRange(evalM15)
        val medVol = if (evalM15.isNotEmpty()) {
            Indicators.medianVolumeSameHour(evalM15, evalM15.last().timestampMs, 20)
        } else 100.0
        val rawLastVol = evalM15.lastOrNull()?.volume ?: 0.0
        val currentVol = if (rawLastVol > 0.0) rawLastVol else medVol

        val medSpread = if (spreadSampleList.size >= 20) {
            Indicators.median(spreadSampleList).coerceIn(0.08, 1.50)
        } else when (brokerPreset) {
            "ECN_RAW" -> 0.22
            "STANDARD" -> 0.35
            else -> 0.25
        }

        val cleanZDrifts = rangingZDriftSamples.filter { it.isFinite() }
        val dynamicRangingZ90 = if (cleanZDrifts.size >= 15) {
            max(1.8, Indicators.percentile(cleanZDrifts, 90.0))
        } else 1.9

        val computedMomentum = ZfCoreEngine.computeMomentumState(closesM15)
        val computedLevels = Indicators.computeKeyPriceLevels(calM15Candles)

        val bundle = CachedIndicators(
            key = indKey,
            atrM5 = atrM5,
            atrM15 = atrM15,
            adx14 = adx14,
            closesM15 = closesM15,
            er14 = er14,
            rsi14 = rsi14,
            bbUpper = bb.upper,
            bbMid = bb.mid,
            bbLower = bb.lower,
            vwapSeries = vwapSeries,
            vwap = vwap,
            ema50Htf = ema50Htf,
            ema200Htf = ema200Htf,
            htfBias = htfBias,
            asianHigh = asianHigh,
            asianLow = asianLow,
            medVol = medVol,
            currentVol = currentVol,
            medSpread = medSpread,
            dynamicRangingZ90 = dynamicRangingZ90,
            momentum = computedMomentum,
            keyLevels = computedLevels
        )
        return IndicatorEvalResult(bundle, cacheHit = false)
    }

    fun computeWarmupSRawSeed(
        evalM15: List<Candle>,
        vwapSeries: List<Double>
    ): List<Double> {
        if (evalM15.size < 60) return emptyList()
        val seedSamples = ArrayList<Double>()
        val seedStart = max(20, evalM15.size - 160)
        for (idx in seedStart until evalM15.size) {
            val bar = evalM15[idx]
            val window = evalM15.subList(max(0, idx - 20), idx + 1)
            val localAtr = max(Indicators.wilderAtr(window, 14), 0.5)
            val vwapAtBar = vwapSeries.getOrNull(idx) ?: bar.close
            val z = (bar.close - vwapAtBar) / localAtr
            val localMedVol = Indicators.medianVolumeSameHour(evalM15.subList(0, idx + 1), bar.timestampMs, 20)
            val vr = if (localMedVol > 1.0 && bar.volume > 0.0) bar.volume / localMedVol else 1.0
            val s = ZfCoreEngine.computeSRawValue(z, vr)
            if (s.isFinite()) seedSamples.add(s)
        }
        return if (seedSamples.size >= ZfCoreEngine.MIN_WARMUP_SESSIONS) {
            seedSamples.takeLast(1200)
        } else {
            emptyList()
        }
    }

    fun toSnapshot(bundle: CachedIndicators, vwap: Double): IndicatorSnapshot = IndicatorSnapshot(
        pAnchorVwap = vwap,
        atrM5 = bundle.atrM5,
        atrM15 = bundle.atrM15,
        adx14 = bundle.adx14,
        er14 = bundle.er14,
        rsi14 = bundle.rsi14,
        bbUpper = bundle.bbUpper,
        bbMid = bundle.bbMid,
        bbLower = bundle.bbLower,
        ema50Htf = bundle.ema50Htf,
        ema200Htf = bundle.ema200Htf,
        htfBias = bundle.htfBias,
        asianHigh = bundle.asianHigh,
        asianLow = bundle.asianLow,
        medianSpreadSameHour = bundle.medSpread,
        medianVolumeSameHour = bundle.medVol,
        currentVolumeM15 = bundle.currentVol,
        zDriftHistory90thRanging = bundle.dynamicRangingZ90
    )
}
