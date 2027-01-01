package com.example.data

import com.example.core.Candle
import com.example.core.ChartTimeframe
import com.example.core.EconomicEvent
import com.example.core.FeedSource
import com.example.core.FeedSourceHealth
import com.example.core.LiveQuote
import com.example.core.MarketSessionClock
import com.example.core.isClosedAt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 100% Free, Zero-API-Key Redundant Live Data Client for XAUUSD (24/5 resilient).
 * Uses OkHttp connection pooling, tight timeouts, exponential backoff per failing source,
 * and automatic failover so no single endpoint can ever lag or freeze the app.
 */
data class MarketEndpointUrls(
    val swissquoteBbo: String = "https://forex-data-feed.swissquote.com/public-quotes/bboquotes/instrument/XAU/USD",
    val goldApiPrice: String = "https://api.gold-api.com/price/XAU",
    val binanceBookTicker: String = "https://api.binance.com/api/v3/ticker/bookTicker?symbol=PAXGUSDT"
)

class FreeMarketClient internal constructor(
    private val client: OkHttpClient,
    private val endpoints: MarketEndpointUrls
) {
    constructor() : this(defaultOkHttpClient(), MarketEndpointUrls())

    private val healthMap = ConcurrentHashMap<String, FeedSourceHealth>()
    private val backoffUntilMap = ConcurrentHashMap<String, Long>()
    private val failureCountMap = ConcurrentHashMap<String, Int>()
    private val clockDriftSamples = ArrayDeque<Long>()
    private val quoteInFlightLock = Any()
    private var quoteInFlight: CompletableDeferred<LiveQuote?>? = null

    @Volatile
    var lastClockDriftMs: Long = 0L
        private set

    @Volatile
    var hasClockSync: Boolean = false
        private set

    @Volatile
    var lastClockSyncMs: Long = 0L
        private set

    private val httpDateFmt = ThreadLocal.withInitial {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
    }
    private val isoFormats = listOf(
        ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US) },
        ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US) },
        ThreadLocal.withInitial {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        },
        ThreadLocal.withInitial {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        }
    )

    init {
        registerDefault("SQ_BBO", "Swissquote MT5 BBO", "Spot Bid/Ask Primer")
        registerDefault("GOLD_API", "Gold-API Spot", "Failover Spot #1")
        registerDefault("PAXG_BBO", "Binance PAXG BBO", "Failover Proxy #2")
        registerDefault("PAXG_KLINES", "Binance PAXG Klines", "Failover OHLCV #2")
        registerDefault("YAHOO_GCF", "Yahoo COMEX GC=F", "OHLCV & Vol Proxy")
        registerDefault("YAHOO_MACRO", "Yahoo DXY/XAG/US10Y", "Filter Makro & SMT")
        registerDefault("FF_CAL", "FairEconomy Calendar", "Kalender Berita USD")
    }

    private fun registerDefault(key: String, name: String, role: String) {
        healthMap[key] = FeedSourceHealth(
            name = name,
            role = role,
            lastSuccessMs = 0L,
            latencyMs = 0L,
            isHealthy = false,
            isActive = false
        )
    }

    fun getHealthSnapshot(): List<FeedSourceHealth> = listOfNotNull(
        healthMap["SQ_BBO"],
        healthMap["GOLD_API"],
        healthMap["PAXG_BBO"],
        healthMap["PAXG_KLINES"],
        healthMap["YAHOO_GCF"],
        healthMap["YAHOO_MACRO"],
        healthMap["FF_CAL"]
    )

    private fun shouldTry(key: String, nowMs: Long): Boolean {
        val until = backoffUntilMap[key] ?: 0L
        return nowMs >= until
    }

    /** Clears all endpoint backoff timers immediately when device connectivity returns. */
    fun resetBackoff() {
        backoffUntilMap.clear()
        failureCountMap.clear()
    }

    fun lastQuoteErrorSummary(): String? {
        val parts = listOf("SQ_BBO", "GOLD_API", "PAXG_BBO").mapNotNull { key ->
            val err = healthMap[key]?.lastError?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            "$key: $err"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" | ")?.take(180)
    }

    private fun markSuccess(key: String, latencyMs: Long, isActive: Boolean) {
        failureCountMap[key] = 0
        backoffUntilMap[key] = 0L
        val old = healthMap[key] ?: return
        healthMap[key] = old.copy(
            lastSuccessMs = System.currentTimeMillis(),
            latencyMs = latencyMs,
            isHealthy = true,
            isActive = isActive,
            lastError = null
        )
    }

    internal fun computeBackoffMs(
        fails: Int,
        jitterUnit: Double = ThreadLocalRandom.current().nextDouble(-1.0, 1.0)
    ): Long {
        val safeFails = fails.coerceIn(1, 5)
        val baseMs = (2L shl safeFails).coerceAtMost(60L) * 1000L
        val clampedJitter = jitterUnit.takeIf { it.isFinite() }?.coerceIn(-1.0, 1.0) ?: 0.0
        val factor = 1.0 + clampedJitter * 0.20
        return (baseMs * factor).roundToLong().coerceIn(1_000L, 60_000L)
    }

    private fun markFailure(key: String, error: String) {
        val fails = (failureCountMap[key] ?: 0) + 1
        failureCountMap[key] = fails
        backoffUntilMap[key] = System.currentTimeMillis() + computeBackoffMs(fails)
        val old = healthMap[key] ?: return
        healthMap[key] = old.copy(
            isHealthy = false,
            isActive = false,
            lastError = error.take(90)
        )
    }

    private fun readBodyBounded(body: okhttp3.ResponseBody, maxBytes: Int = MAX_HTTP_RESPONSE_BYTES): String {
        val declaredLen = body.contentLength()
        if (declaredLen > maxBytes.toLong()) {
            throw IllegalStateException("Respons HTTP melebihi batas ${maxBytes / (1024 * 1024)} MB")
        }
        body.byteStream().use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) {
                    throw IllegalStateException("Respons HTTP melebihi batas ${maxBytes / (1024 * 1024)} MB")
                }
                out.write(buf, 0, n)
            }
            if (total == 0) throw IllegalStateException("Empty body")
            return out.toString(Charsets.UTF_8.name())
        }
    }

    private fun executeGet(url: String, measureClockDrift: Boolean = false): Triple<String, Long, Long?> {
        require(url.startsWith("https://")) { "Hanya URL HTTPS yang diizinkan" }
        val start = System.currentTimeMillis()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "GoldNoteXAU/${com.example.BuildConfig.VERSION_NAME} (Android; OkHttp)")
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            val end = System.currentTimeMillis()
            val latency = end - start
            val serverDateHeader = response.header("Date")
            val serverEpoch = serverDateHeader?.let { parseHttpDate(it) }
            val cacheAgeSec = response.header("Age")?.toLongOrNull() ?: 0L
            // Calibrate clock drift against uncached live quote HTTP Date headers (without clamping true drift)
            if (measureClockDrift && serverEpoch != null) {
                val rawDrift = computeClockDriftMs(
                    serverEpochMs = serverEpoch,
                    cacheAgeSec = cacheAgeSec,
                    latencyMs = latency,
                    endMs = end
                )
                if (rawDrift != null) {
                    recordClockDriftSample(rawDrift, end)
                }
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}")
            }
            val responseBody = response.body ?: throw IllegalStateException("Empty body")
            val body = readBodyBounded(responseBody)
            return Triple(body, latency, serverEpoch)
        }
    }

    companion object {
        const val MAX_HTTP_RESPONSE_BYTES = 4 * 1024 * 1024 // 4 MB
        const val MAX_SANE_CLOCK_DRIFT_MS = 24L * 3600_000L

        internal fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .build()
    }

    internal fun computeClockDriftMs(
        serverEpochMs: Long,
        cacheAgeSec: Long,
        latencyMs: Long,
        endMs: Long
    ): Long? {
        if (serverEpochMs <= 0L || cacheAgeSec != 0L) return null
        val estimatedServerMidSec = serverEpochMs + 500L + (latencyMs.coerceAtLeast(0L) / 2L)
        val rawDrift = endMs - estimatedServerMidSec
        if (abs(rawDrift) > MAX_SANE_CLOCK_DRIFT_MS) return null
        // On slow requests (>=1500ms), still report severe clock skew (>5s) instead of silently ignoring it.
        if (latencyMs >= 1500L && abs(rawDrift) <= 5_000L) return null
        return rawDrift
    }

    internal fun recordClockDriftSample(rawDriftMs: Long, nowMs: Long) {
        synchronized(clockDriftSamples) {
            clockDriftSamples.addLast(rawDriftMs)
            while (clockDriftSamples.size > 5) clockDriftSamples.removeFirst()
            val sorted = clockDriftSamples.sorted()
            lastClockDriftMs = sorted[sorted.size / 2]
            hasClockSync = true
            lastClockSyncMs = nowMs
        }
    }

    private fun parseHttpDate(raw: String): Long? {
        return try {
            httpDateFmt.get()?.parse(raw)?.time
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fetches real-time XAUUSD quote with instant 3-tier zero-cost failover:
     * 1. Swissquote MT5 BBO (real live bid/ask/spread)
     * 2. Gold-API Spot
     * 3. Binance PAXGUSDT BookTicker (1:1 gold token BBO proxy)
     */
    suspend fun fetchLiveQuote(preferredFallbackSpread: Double = 0.25): LiveQuote? {
        val existing: CompletableDeferred<LiveQuote?>?
        val created: CompletableDeferred<LiveQuote?>?
        synchronized(quoteInFlightLock) {
            val active = quoteInFlight
            if (active != null && active.isActive) {
                existing = active
                created = null
            } else {
                val fresh = CompletableDeferred<LiveQuote?>()
                quoteInFlight = fresh
                existing = null
                created = fresh
            }
        }
        if (existing != null) {
            return existing.await()
        }
        val deferred = created ?: return fetchLiveQuoteInternal(preferredFallbackSpread)
        return try {
            val result = fetchLiveQuoteInternal(preferredFallbackSpread)
            deferred.complete(result)
            result
        } catch (ce: CancellationException) {
            deferred.complete(null)
            throw ce
        } catch (_: Throwable) {
            deferred.complete(null)
            null
        } finally {
            synchronized(quoteInFlightLock) {
                if (quoteInFlight === deferred) {
                    quoteInFlight = null
                }
            }
        }
    }

    private suspend fun fetchLiveQuoteInternal(preferredFallbackSpread: Double): LiveQuote? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()

        // Tier 1: Swissquote public MT5 BBO
        if (shouldTry("SQ_BBO", now)) {
            try {
                val (body, latency, serverEpoch) = executeGet(
                    endpoints.swissquoteBbo,
                    measureClockDrift = true
                )
                val parsed = parseSwissquoteBbo(body, latency, serverEpoch)
                if (parsed != null) {
                    markSuccess("SQ_BBO", latency, isActive = true)
                    deactivateOthers("SQ_BBO", listOf("GOLD_API", "PAXG_BBO"))
                    return@withContext parsed
                }
                markFailure("SQ_BBO", "JSON BBO kosong")
            } catch (e: Exception) {
                markFailure("SQ_BBO", e.message ?: "Error koneksi")
            }
        }

        // Tier 2: Gold-API Spot
        if (shouldTry("GOLD_API", now)) {
            try {
                val (body, latency, serverEpoch) = executeGet(
                    endpoints.goldApiPrice,
                    measureClockDrift = true
                )
                val parsed = parseGoldApi(body, latency, preferredFallbackSpread, serverEpoch)
                if (parsed != null) {
                    markSuccess("GOLD_API", latency, isActive = true)
                    deactivateOthers("GOLD_API", listOf("SQ_BBO", "PAXG_BBO"))
                    return@withContext parsed
                }
                markFailure("GOLD_API", "Harga tidak valid")
            } catch (e: Exception) {
                markFailure("GOLD_API", e.message ?: "Error koneksi")
            }
        }

        // Tier 3: Binance PAXGUSDT BBO proxy
        if (shouldTry("PAXG_BBO", now)) {
            try {
                val (body, latency, serverEpoch) = executeGet(
                    endpoints.binanceBookTicker,
                    measureClockDrift = true
                )
                val parsed = parseBinanceBookTicker(body, latency, serverEpoch)
                if (parsed != null) {
                    markSuccess("PAXG_BBO", latency, isActive = true)
                    deactivateOthers("PAXG_BBO", listOf("SQ_BBO", "GOLD_API"))
                    return@withContext parsed
                }
                markFailure("PAXG_BBO", "PAXG ticker kosong")
            } catch (e: Exception) {
                markFailure("PAXG_BBO", e.message ?: "Error koneksi")
            }
        }

        null
    }

    private fun deactivateOthers(activeKey: String, keys: List<String>) {
        keys.forEach { k ->
            if (k != activeKey) {
                healthMap[k]?.let { healthMap[k] = it.copy(isActive = false) }
            }
        }
    }

    internal fun parseSwissquoteBbo(body: String, latencyMs: Long, serverEpochMs: Long? = null): LiveQuote? {
        val arr = JSONArray(body)
        if (arr.length() == 0) return null
        val obj = arr.getJSONObject(0)
        val nowMs = System.currentTimeMillis()
        val rawTs = obj.optLong("ts", -1L)
        val safeServerEpoch = serverEpochMs?.takeIf { it > 0L }
        val ts = when {
            rawTs <= 0L -> safeServerEpoch ?: nowMs
            rawTs < 1_000_000_000_000L -> rawTs * 1000L
            else -> rawTs
        }
        val profiles = obj.optJSONArray("spreadProfilePrices") ?: return null
        if (profiles.length() == 0) return null

        var bestProfile: JSONObject = profiles.getJSONObject(0)
        for (i in 0 until profiles.length()) {
            val p = profiles.getJSONObject(i)
            if (p.optString("spreadProfile").equals("prime", ignoreCase = true)) {
                bestProfile = p
                break
            }
        }
        val bid = bestProfile.optDouble("bid", Double.NaN)
        val ask = bestProfile.optDouble("ask", Double.NaN)
        if (!bid.isFinite() || !ask.isFinite() || bid <= 100.0 || bid > 100_000.0 || ask > 100_000.0 || ask < bid) return null
        if ((ask - bid) > bid * 0.05) return null

        val hasServerTs = rawTs > 0L || safeServerEpoch != null
        return LiveQuote(
            bid = bid,
            ask = ask,
            mid = (bid + ask) / 2.0,
            spreadPrice = (ask - bid).coerceAtLeast(0.0),
            quoteTimestampMs = ts,
            receivedAtMs = System.currentTimeMillis(),
            source = FeedSource.SWISSQUOTE_BBO,
            spreadProfile = bestProfile.optString("spreadProfile", "prime"),
            latencyMs = latencyMs,
            isEstimatedSpread = false,
            hasServerTimestamp = hasServerTs
        )
    }

    internal fun parseGoldApi(body: String, latencyMs: Long, fallbackSpread: Double, serverEpochMs: Long? = null): LiveQuote? {
        val obj = JSONObject(body)
        val price = obj.optDouble("price", Double.NaN)
        if (!price.isFinite() || price <= 100.0 || price > 100_000.0) return null
        val safeFallback = if (fallbackSpread.isFinite()) fallbackSpread else 0.25
        val halfSpread = (safeFallback.coerceIn(0.10, 1.50)) / 2.0
        val updatedAtRaw = obj.optString("updatedAt", "")
        val parsedTs = parseIsoTimestamp(updatedAtRaw)?.takeIf { it > 0L }
        val safeServerEpoch = serverEpochMs?.takeIf { it > 0L }
        val ts = parsedTs ?: safeServerEpoch ?: System.currentTimeMillis()
        return LiveQuote(
            bid = price - halfSpread,
            ask = price + halfSpread,
            mid = price,
            spreadPrice = halfSpread * 2.0,
            quoteTimestampMs = ts,
            receivedAtMs = System.currentTimeMillis(),
            source = FeedSource.GOLD_API,
            spreadProfile = "est.",
            latencyMs = latencyMs,
            isEstimatedSpread = true,
            hasServerTimestamp = parsedTs != null || safeServerEpoch != null
        )
    }

    internal fun parseBinanceBookTicker(body: String, latencyMs: Long, serverEpochMs: Long? = null): LiveQuote? {
        val obj = JSONObject(body)
        val bid = obj.optString("bidPrice").toDoubleOrNull() ?: return null
        val ask = obj.optString("askPrice").toDoubleOrNull() ?: return null
        if (!bid.isFinite() || !ask.isFinite() || bid <= 100.0 || bid > 100_000.0 || ask > 100_000.0 || ask < bid) return null
        if ((ask - bid) > bid * 0.05) return null
        val safeServerEpoch = serverEpochMs?.takeIf { it > 0L }
        val nowMs = System.currentTimeMillis()
        return LiveQuote(
            bid = bid,
            ask = ask,
            mid = (bid + ask) / 2.0,
            spreadPrice = (ask - bid).coerceAtLeast(0.0),
            quoteTimestampMs = safeServerEpoch ?: nowMs,
            receivedAtMs = nowMs,
            source = FeedSource.BINANCE_PAXG,
            spreadProfile = "PAXG",
            latencyMs = latencyMs,
            isEstimatedSpread = false,
            hasServerTimestamp = safeServerEpoch != null
        )
    }

    /**
     * Fetches OHLCV candles from Yahoo Finance COMEX GC=F (primary institutional volume proxy),
     * failing over to query2 or Binance PAXGUSDT klines.
     */
    suspend fun fetchGoldCandles(timeframe: ChartTimeframe): Pair<List<Candle>, FeedSource>? =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val yKey = "YAHOO_GCF_${timeframe.yahooInterval}"
            if (shouldTry(yKey, now)) {
                val hosts = listOf("query1.finance.yahoo.com", "query2.finance.yahoo.com")
                var yahooFailure: String? = null
                for (host in hosts) {
                    try {
                        val url = "https://$host/v8/finance/chart/GC%3DF?interval=${timeframe.yahooInterval}&range=${timeframe.yahooRange}"
                        val (body, latency, _) = executeGet(url)
                        val candles = parseYahooCandles(body)
                        if (candles.size >= 10) {
                            markSuccess(yKey, latency, isActive = true)
                            markSuccess("YAHOO_GCF", latency, isActive = true)
                            return@withContext candles to FeedSource.YAHOO_GCF
                        }
                        yahooFailure = "Yahoo ${timeframe.label} < 10 bar"
                    } catch (e: Exception) {
                        yahooFailure = e.message ?: "Yahoo error"
                    }
                }
                yahooFailure?.let { markFailure(yKey, it) }
            }

            // Failover: Binance PAXGUSDT klines
            if (shouldTry("PAXG_KLINES", System.currentTimeMillis())) {
                try {
                    val url = "https://api.binance.com/api/v3/klines?symbol=PAXGUSDT&interval=${timeframe.binanceInterval}&limit=360"
                    val (body, latency, _) = executeGet(url)
                    val candles = parseBinanceKlines(body)
                    if (candles.size >= 10) {
                        markSuccess("PAXG_KLINES", latency, isActive = true)
                        return@withContext candles to FeedSource.BINANCE_PAXG
                    }
                    markFailure("PAXG_KLINES", "PAXG klines < 10 bar")
                } catch (e: Exception) {
                    markFailure("PAXG_KLINES", e.message ?: "PAXG klines error")
                }
            }
            null
        }

    /** Fetches closed M15 history from Yahoo only; used to repair proxy-backed warmup caches. */
    suspend fun fetchYahooWarmupHistoryWithSource(force: Boolean = false): Pair<List<Candle>, FeedSource>? = withContext(Dispatchers.IO) {
        fetchYahooWarmupHistoryOnIo(
            warmupKey = "YAHOO_GCF_WARMUP_M15",
            interval = "15m",
            range = "60d",
            intervalMs = 15L * 60_000L,
            label = "M15",
            force = force
        )
    }

    private fun fetchYahooWarmupHistoryOnIo(
        warmupKey: String,
        interval: String,
        range: String,
        intervalMs: Long,
        label: String,
        force: Boolean = false
    ): Pair<List<Candle>, FeedSource>? {
        if (!force && !shouldTry(warmupKey, System.currentTimeMillis())) return null
        val hosts = listOf("query1.finance.yahoo.com", "query2.finance.yahoo.com")
        var yahooFailure: String? = null
        for (host in hosts) {
            try {
                val url = "https://$host/v8/finance/chart/GC%3DF?interval=$interval&range=$range"
                val (body, latency, _) = executeGet(url)
                val candles = retainClosedCandles(
                    parseYahooCandles(body),
                    intervalMs,
                    System.currentTimeMillis()
                )
                if (candles.isNotEmpty()) {
                    failureCountMap[warmupKey] = 0
                    backoffUntilMap[warmupKey] = 0L
                    markSuccess("YAHOO_GCF", latency, isActive = true)
                    return candles to FeedSource.YAHOO_GCF
                }
                yahooFailure = "Yahoo $label warmup tidak memiliki bar tertutup"
            } catch (e: Exception) {
                yahooFailure = e.message ?: "Yahoo $label warmup error"
            }
        }
        markFailure(warmupKey, yahooFailure ?: "Yahoo $label warmup error")
        return null
    }

    /** Fetches 60 days of closed 15m GC=F candles, falling back to Binance PAXG klines. */
    suspend fun fetchWarmupHistoryWithSource(): Pair<List<Candle>, FeedSource>? = withContext(Dispatchers.IO) {
        fetchYahooWarmupHistoryOnIo(
            warmupKey = "YAHOO_GCF_WARMUP_M15",
            interval = "15m",
            range = "60d",
            intervalMs = 15L * 60_000L,
            label = "M15"
        )?.let { return@withContext it }

        if (shouldTry("PAXG_KLINES", System.currentTimeMillis())) {
            try {
                val url = "https://api.binance.com/api/v3/klines?symbol=PAXGUSDT&interval=15m&limit=500"
                val (body, latency, _) = executeGet(url)
                val candles = retainClosedCandles(
                    parseBinanceKlines(body),
                    15L * 60_000L,
                    System.currentTimeMillis()
                )
                if (candles.size >= 100) {
                    markSuccess("PAXG_KLINES", latency, isActive = true)
                    return@withContext candles to FeedSource.BINANCE_PAXG
                }
            } catch (e: Exception) {
                markFailure("PAXG_KLINES", e.message ?: "PAXG M15 warmup error")
            }
        }
        null
    }

    /** Backwards-compatible wrapper returning M15 warmup candles without source tag. */
    suspend fun fetchWarmupHistory(): List<Candle> = fetchWarmupHistoryWithSource()?.first ?: emptyList()

    /** Fetches 1 year of 1h GC=F candles (with Binance PAXGUSDT 1h failover) and reports the actual feed source. */
    suspend fun fetchWarmupH1HistoryWithSource(): Pair<List<Candle>, FeedSource>? = withContext(Dispatchers.IO) {
        fetchYahooWarmupHistoryOnIo(
            warmupKey = "YAHOO_GCF_WARMUP_H1",
            interval = "1h",
            range = "1y",
            intervalMs = 60L * 60_000L,
            label = "H1"
        )?.let { return@withContext it }

        // Failover: Binance PAXGUSDT 1h klines (limit=500 exceeds 220-bar warmup)
        if (shouldTry("PAXG_KLINES", System.currentTimeMillis())) {
            try {
                val url = "https://api.binance.com/api/v3/klines?symbol=PAXGUSDT&interval=1h&limit=500"
                val (body, latency, _) = executeGet(url)
                val candles = retainClosedCandles(
                    parseBinanceKlines(body),
                    60L * 60_000L,
                    System.currentTimeMillis()
                )
                if (candles.size >= 220) {
                    markSuccess("PAXG_KLINES", latency, isActive = true)
                    return@withContext candles to FeedSource.BINANCE_PAXG
                }
            } catch (e: Exception) {
                markFailure("PAXG_KLINES", e.message ?: "PAXG H1 warmup error")
            }
        }
        null
    }

    /** Backwards-compatible wrapper returning H1 warmup candles without source tag. */
    suspend fun fetchWarmupH1History(): List<Candle> = fetchWarmupH1HistoryWithSource()?.first ?: emptyList()

    /** Fetches macro proxy quote & optional candle series (DXY, XAGUSD, US10Y). */
    suspend fun fetchYahooSymbol(
        symbol: String,
        interval: String = "15m",
        range: String = "2d"
    ): Pair<Double, Pair<Double, List<Candle>>>? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val backoffKey = "YAHOO_MACRO_$symbol"
        if (!shouldTry(backoffKey, now)) return@withContext null
        val encoded = java.net.URLEncoder.encode(symbol, "UTF-8")
        val hosts = listOf("query1.finance.yahoo.com", "query2.finance.yahoo.com")
        for (host in hosts) {
            try {
                val url = "https://$host/v8/finance/chart/$encoded?interval=$interval&range=$range"
                val (body, latency, _) = executeGet(url)
                val root = JSONObject(body)
                val chart = root.getJSONObject("chart")
                val resultArr = chart.optJSONArray("result") ?: continue
                if (resultArr.length() == 0) continue
                val result = resultArr.getJSONObject(0)
                val meta = result.getJSONObject("meta")
                val price = meta.optDouble("regularMarketPrice", Double.NaN)
                val candles = parseYahooCandlesFromResult(result)
                val changePct = computeYahooDailyChangePct(price, meta, candles)
                if (price.isFinite() && price > 0.0) {
                    failureCountMap[backoffKey] = 0
                    backoffUntilMap[backoffKey] = 0L
                    markSuccess("YAHOO_MACRO", latency, isActive = true)
                    return@withContext price to (changePct to candles)
                }
            } catch (e: Exception) {
                if (host == hosts.last()) {
                    val fails = (failureCountMap[backoffKey] ?: 0) + 1
                    failureCountMap[backoffKey] = fails
                    backoffUntilMap[backoffKey] = System.currentTimeMillis() + computeBackoffMs(fails)
                    val lastMacroOk = healthMap["YAHOO_MACRO"]?.lastSuccessMs ?: 0L
                    if (System.currentTimeMillis() - lastMacroOk > 10L * 60_000L) {
                        markFailure("YAHOO_MACRO", "$symbol: ${e.message ?: "Macro error"}")
                    }
                }
            }
        }
        null
    }

    /** Fetches this week's free ForexFactory/FairEconomy economic calendar JSON. */
    suspend fun fetchEconomicCalendar(): List<EconomicEvent> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!shouldTry("FF_CAL", now)) return@withContext emptyList()
        try {
            val (body, latency, _) = executeGet("https://nfs.faireconomy.media/ff_calendar_thisweek.json")
            val arr = JSONArray(body)
            val events = ArrayList<EconomicEvent>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val country = obj.optString("country", "")
                val impact = obj.optString("impact", "")
                val isUsdRelevant = country.equals("USD", ignoreCase = true) &&
                    (impact.equals("High", ignoreCase = true) || impact.equals("Medium", ignoreCase = true))
                val isMajorHighImpact = impact.equals("High", ignoreCase = true) &&
                    country.uppercase(Locale.US) in setOf("EUR", "GBP", "JPY", "CNY")
                if (!isUsdRelevant && !isMajorHighImpact) {
                    continue
                }
                val dateRaw = obj.optString("date", "")
                val ts = parseIsoTimestamp(dateRaw) ?: continue
                events.add(
                    EconomicEvent(
                        title = obj.optString("title", "Economic Event"),
                        country = country,
                        timestampMs = ts,
                        impact = impact,
                        forecast = obj.optString("forecast", "-").ifBlank { "-" },
                        previous = obj.optString("previous", "-").ifBlank { "-" }
                    )
                )
            }
            markSuccess("FF_CAL", latency, isActive = true)
            events.sortedBy { it.timestampMs }
        } catch (e: Exception) {
            markFailure("FF_CAL", e.message ?: "Calendar error")
            emptyList()
        }
    }

    internal fun parseYahooCandles(body: String): List<Candle> {
        val root = JSONObject(body)
        val resultArr = root.getJSONObject("chart").optJSONArray("result") ?: return emptyList()
        if (resultArr.length() == 0) return emptyList()
        return parseYahooCandlesFromResult(resultArr.getJSONObject(0))
    }

    // Keep current bars for live charts; warmup/history callers must explicitly filter closed bars.
    internal fun retainClosedCandles(candles: List<Candle>, intervalMs: Long, nowMs: Long): List<Candle> =
        candles.filter { it.isClosedAt(intervalMs, nowMs) }

    private fun parseYahooCandlesFromResult(result: JSONObject): List<Candle> {
        val timestamps = result.optJSONArray("timestamp") ?: return emptyList()
        val indicators = result.optJSONObject("indicators") ?: return emptyList()
        val quoteArr = indicators.optJSONArray("quote") ?: return emptyList()
        if (quoteArr.length() == 0) return emptyList()
        val q = quoteArr.getJSONObject(0)
        val opens = q.optJSONArray("open") ?: return emptyList()
        val highs = q.optJSONArray("high") ?: return emptyList()
        val lows = q.optJSONArray("low") ?: return emptyList()
        val closes = q.optJSONArray("close") ?: return emptyList()
        val volumes = q.optJSONArray("volume")

        val out = ArrayList<Candle>(timestamps.length())
        for (i in 0 until timestamps.length()) {
            if (opens.isNull(i) || highs.isNull(i) || lows.isNull(i) || closes.isNull(i)) continue
            val tsSec = timestamps.optLong(i, -1L)
            if (tsSec <= 0L) continue
            val o = opens.optDouble(i)
            val h = highs.optDouble(i)
            val l = lows.optDouble(i)
            val c = closes.optDouble(i)
            val v = if (volumes != null && !volumes.isNull(i)) volumes.optDouble(i, 0.0) else 0.0
            if (o.isFinite() && h.isFinite() && l.isFinite() && c.isFinite() && minOf(o, h, l, c) > 0.0) {
                val safeHigh = maxOf(h, o, c)
                val safeLow = minOf(l, o, c)
                val safeVol = if (v.isFinite() && v >= 0.0) v else 0.0
                out.add(Candle(tsSec * 1000L, o, safeHigh, safeLow, c, safeVol))
            }
        }
        return out.sortedBy { it.timestampMs }.distinctBy { it.timestampMs }
    }

    private fun parseBinanceKlines(body: String): List<Candle> {
        val arr = JSONArray(body)
        val out = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val row = arr.getJSONArray(i)
            val ts = row.getLong(0)
            val o = row.getString(1).toDoubleOrNull() ?: continue
            val h = row.getString(2).toDoubleOrNull() ?: continue
            val l = row.getString(3).toDoubleOrNull() ?: continue
            val c = row.getString(4).toDoubleOrNull() ?: continue
            val v = row.getString(5).toDoubleOrNull() ?: 0.0
            if (o.isFinite() && h.isFinite() && l.isFinite() && c.isFinite() && minOf(o, h, l, c) > 0.0) {
                val safeHigh = maxOf(h, o, c)
                val safeLow = minOf(l, o, c)
                val safeVol = if (v.isFinite() && v >= 0.0) v else 0.0
                out.add(Candle(ts, o, safeHigh, safeLow, c, safeVol))
            }
        }
        return out.sortedBy { it.timestampMs }.distinctBy { it.timestampMs }
    }

    /** API 24+ safe ISO-8601 timestamp parser supporting 'Z' and '+/-HH:mm' offsets. */
    private fun parseIsoTimestamp(raw: String): Long? {
        if (raw.isBlank()) return null
        val cleaned = raw.trim()
        for (tl in isoFormats) {
            try {
                val parsed = tl.get()?.parse(cleaned)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
                // try next pattern
            }
        }
        return null
    }

    /**
     * Computes daily % change strictly from meta.previousClose or the last candle close of the
     * previous America/New_York trading day. Never falls back to multi-day chartPreviousClose.
     */
    internal fun computeYahooDailyChangePct(
        price: Double,
        meta: JSONObject,
        candles: List<Candle>
    ): Double {
        if (!price.isFinite() || price <= 0.0) return 0.0
        val explicitPrevClose = meta.optDouble("previousClose", Double.NaN)
            .takeIf { it.isFinite() && it > 0.0 }
        val prevDayClose = explicitPrevClose ?: findPreviousNyTradingDayClose(candles)
        return if (prevDayClose != null && prevDayClose.isFinite() && abs(prevDayClose) > 1e-6) {
            ((price - prevDayClose) / prevDayClose) * 100.0
        } else {
            0.0
        }
    }

    private fun findPreviousNyTradingDayClose(candles: List<Candle>): Double? {
        if (candles.isEmpty()) return null
        // Use canonical 17:00 ET trading-day rollover matching MarketSessionClock
        val latestDay = MarketSessionClock.nyDayKey(candles.last().timestampMs)
        for (i in candles.lastIndex - 1 downTo 0) {
            val c = candles[i]
            val cDay = MarketSessionClock.nyDayKey(c.timestampMs)
            if (cDay != latestDay && c.close.isFinite() && c.close > 0.0) {
                return c.close
            }
        }
        return null
    }
}