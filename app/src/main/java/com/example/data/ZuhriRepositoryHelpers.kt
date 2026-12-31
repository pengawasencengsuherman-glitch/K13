package com.example.data

import com.example.core.ApexDirection
import com.example.core.BacktestEngine
import com.example.core.Candle
import com.example.core.ChallengerSignal
import com.example.core.FeedSource
import com.example.core.LiveQuote
import com.example.core.MarketGuards
import com.example.core.SignalDirection
import com.example.core.TradingSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

/**
 * Pure, stateless helpers extracted from [ZuhriRepository]:
 * - Warmup OHLCV disk cache JSON & feed-source sidecar I/O
 * - Consensus trade-geometry reference resolution across the 11 new orthogonal engines
 * - V2 H1 delivery-expiry check
 * - Verified backtested confluence voter check
 */
internal object ZuhriRepositoryHelpers {

    fun readCacheSourceSidecar(file: File): FeedSource {
        if (!file.exists() || !file.isFile) return FeedSource.YAHOO_GCF
        val raw = runCatching { file.readText(Charsets.UTF_8).trim() }.getOrDefault("")
        return FeedSource.entries.firstOrNull { it.name == raw } ?: FeedSource.YAHOO_GCF
    }

    fun writeCacheSourceSidecar(cacheDir: File?, fileName: String, source: FeedSource) {
        val dir = cacheDir ?: return
        runCatching {
            val target = File(dir, fileName)
            val tmp = File(dir, "$fileName.tmp")
            tmp.writeText(source.name, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(source.name, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    suspend fun saveWarmupCacheToDisk(
        cacheDir: File?,
        fileName: String,
        candles: List<Candle>
    ) = withContext(Dispatchers.IO) {
        val dir = cacheDir ?: return@withContext
        runCatching {
            val arr = JSONArray()
            candles.forEach { c ->
                val row = JSONArray()
                    .put(c.timestampMs)
                    .put(c.open)
                    .put(c.high)
                    .put(c.low)
                    .put(c.close)
                    .put(c.volume)
                arr.put(row)
            }
            val tmp = File(dir, "$fileName.tmp")
            val target = File(dir, fileName)
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(arr.toString())
                tmp.delete()
            }
        }
    }

    fun readCandlesJson(file: File): List<Candle> {
        if (!file.exists() || !file.isFile || file.length() > 4L * 1024L * 1024L) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val out = ArrayList<Candle>(arr.length())
            for (i in 0 until arr.length()) {
                val r = arr.getJSONArray(i)
                if (r.length() < 6) continue
                val ts = r.optLong(0, -1L)
                val o = r.optDouble(1)
                val h = r.optDouble(2)
                val l = r.optDouble(3)
                val c = r.optDouble(4)
                val v = r.optDouble(5, 0.0)
                if (ts > 0L && o.isFinite() && h.isFinite() && l.isFinite() && c.isFinite() &&
                    v.isFinite() && v >= 0.0 &&
                    minOf(o, h, l, c) > 0.0 &&
                    h >= l && h >= maxOf(o, c) && l <= minOf(o, c)
                ) {
                    out.add(Candle(ts, o, h, l, c, v))
                }
            }
            out.sortedBy { it.timestampMs }.distinctBy { it.timestampMs }
        }.getOrDefault(emptyList())
    }

    fun resolveConsensusReference(
        refDir: SignalDirection?,
        activeSig: TradingSignal?,
        anchorQuote: LiveQuote?,
        tournamentSignals: List<ChallengerSignal>
    ): Triple<Double?, Double?, Double?> {
        if (activeSig != null) {
            return Triple(activeSig.entryPrice, activeSig.stopLoss, activeSig.tp1Price)
        }
        val actionable = tournamentSignals.filter { it.isActionable }
        if (refDir != null) {
            val wantDir = if (refDir == SignalDirection.BUY) ApexDirection.BUY else ApexDirection.SELL
            val candidates = actionable
                .filter { it.direction == wantDir }
                .map { Triple(it.entryPrice, it.stopLoss, it.tp1Price) }
            if (candidates.isNotEmpty()) {
                val isBuy = refDir == SignalDirection.BUY
                val anchor = anchorQuote?.let {
                    val side = if (isBuy) it.ask else it.bid
                    if (side.isFinite() && side > 0.0) side else it.mid.takeIf { m -> m.isFinite() && m > 0.0 }
                } ?: candidates.first().first
                val med = MarketGuards.buildMedianTradeGeometry(isBuy, anchor, candidates)
                if (med != null) return Triple(med.entryPrice, med.stopLoss, med.tp1Price)
            }
        }
        val fallback = actionable.firstOrNull()?.let { Triple(it.entryPrice, it.stopLoss, it.tp1Price) }
        return Triple(fallback?.first, fallback?.second, fallback?.third)
    }

    fun checkV2DeliveryExpiry(
        latestH1BarTs: Long,
        fallbackNowMs: Long,
        entryPrice: Double,
        stopLoss: Double,
        livePrice: Double,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<Boolean, String?> {
        val barCloseMs = if (latestH1BarTs > 0L) latestH1BarTs + 60L * 60_000L else fallbackNowMs
        return MarketGuards.isSignalDeliveryExpired(
            signalTimestampMs = barCloseMs,
            nowMs = nowMs,
            entryPrice = entryPrice,
            stopLoss = stopLoss,
            livePrice = livePrice
        )
    }

    fun hasBacktestedConfluenceVoter(
        targetDir: SignalDirection?,
        tournamentSignals: List<ChallengerSignal>
    ): Boolean {
        if (targetDir == null) return false
        val names = tournamentSignals
            .filter { it.isActionable && it.direction.name == targetDir.name }
            .map { it.engineName }
        return BacktestEngine.hasVerifiedEntryEngine(names)
    }
}
