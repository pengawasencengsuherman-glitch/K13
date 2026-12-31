package com.example

import com.example.core.AppHealthMonitor
import com.example.core.MarketGuards
import com.example.core.MarketSession
import com.example.core.StressTier
import com.example.core.SystemState
import com.example.data.FreeMarketClient
import com.example.data.MarketEndpointUrls
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class ReliabilityGuardsAuditTest {

    private fun newTlsPair(): Pair<MockWebServer, OkHttpClient> {
        val localHost = InetAddress.getByName("127.0.0.1").canonicalHostName
        val cert = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .addSubjectAlternativeName(localHost)
            .build()
        val serverCerts = HandshakeCertificates.Builder()
            .heldCertificate(cert)
            .build()
        val clientCerts = HandshakeCertificates.Builder()
            .addTrustedCertificate(cert.certificate)
            .build()
        val server = MockWebServer()
        server.useHttps(serverCerts.sslSocketFactory())
        server.start(InetAddress.getByName("127.0.0.1"), 0)

        val client = OkHttpClient.Builder()
            .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
            .hostnameVerifier { hostname, _ -> hostname == "127.0.0.1" || hostname == "localhost" }
            .connectTimeout(1, TimeUnit.SECONDS)
            .readTimeout(1, TimeUnit.SECONDS)
            .callTimeout(1500, TimeUnit.MILLISECONDS)
            .build()
        return server to client
    }

    private fun httpDateNow(): String {
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
        return fmt.format(Date(System.currentTimeMillis()))
    }

    private fun clientFor(server: MockWebServer, okHttp: OkHttpClient): FreeMarketClient =
        FreeMarketClient(
            client = okHttp,
            endpoints = MarketEndpointUrls(
                swissquoteBbo = server.url("/sq").toString(),
                goldApiPrice = server.url("/goldapi").toString(),
                binanceBookTicker = server.url("/binance").toString()
            )
        )

    private fun validSwissquoteJson(bid: Double = 2650.0, ask: Double = 2650.4, tsMs: Long = System.currentTimeMillis()): String =
        """[{"ts":$tsMs,"spreadProfilePrices":[{"spreadProfile":"prime","bid":$bid,"ask":$ask}]}]"""

    @Test
    fun http429AcrossAllTiers_failsClosedToHoldAndMarksBackoff() = runBlocking {
        val (server, okHttp) = newTlsPair()
        try {
            repeat(3) {
                server.enqueue(
                    MockResponse.Builder()
                        .code(429)
                        .addHeader("Content-Type", "application/json")
                        .body("""{"error":"rate_limited"}""")
                        .build()
                )
            }
            val market = clientFor(server, okHttp)
            val quote = market.fetchLiveQuote()
            assertNull("All HTTP 429 tiers must fail closed (null quote)", quote)
            assertEquals(3, server.requestCount)

            val safety = MarketGuards.evaluateGlobalAlertSafety(
                session = MarketSession.LDN_NY_OVERLAP,
                minutesToHighImpactNews = 120.0,
                spreadPrice = 0.25,
                atrM5 = 2.0,
                systemState = SystemState.ACTIVE,
                stressTier = StressTier.NORMAL,
                quoteMissing = (quote == null)
            )
            assertFalse("Missing quote after 429 must stay HOLD", safety.isSafeForConfluenceAlert)
            assertTrue(market.getHealthSnapshot().take(3).all { !it.isHealthy && it.lastError?.contains("429") == true })
        } finally {
            server.close()
        }
    }

    @Test
    fun timeoutAndTruncatedBody_failClosedWithoutThrowing() = runBlocking {
        val (server, okHttp) = newTlsPair()
        try {
            // Tier 1: slow body exceeds OkHttp read/call timeout
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body(validSwissquoteJson())
                    .bodyDelay(3, TimeUnit.SECONDS)
                    .build()
            )
            // Tier 2: truncated JSON
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"price":2650.5""")
                    .build()
            )
            // Tier 3: empty body
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("")
                    .build()
            )

            val market = clientFor(server, okHttp)
            val start = System.currentTimeMillis()
            val quote = market.fetchLiveQuote()
            val elapsedMs = System.currentTimeMillis() - start

            assertNull("Timeout + truncated + empty responses must fail closed", quote)
            assertTrue("Timeout must abort promptly (< 4s), took ${elapsedMs}ms", elapsedMs < 4_000L)
            assertEquals(3, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun badTickSpreadOver5PercentAndStaleQuote_failClosedToHold() = runBlocking {
        val (server, okHttp) = newTlsPair()
        try {
            // Tier 1: Swissquote spread > 5% (2650 -> 2850 = 7.5%)
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Date", httpDateNow())
                    .body(validSwissquoteJson(bid = 2650.0, ask = 2850.0))
                    .build()
            )
            // Tier 2: Gold-API invalid negative price
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Date", httpDateNow())
                    .body("""{"price":-5.0}""")
                    .build()
            )
            // Tier 3: Binance PAXG spread > 5% (2600 -> 2800 = 7.69%)
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Date", httpDateNow())
                    .body("""{"symbol":"PAXGUSDT","bidPrice":"2600.00","askPrice":"2800.00"}""")
                    .build()
            )

            val market = clientFor(server, okHttp)
            assertNull("Spread >5% and negative price must all be rejected", market.fetchLiveQuote())

            // Stale quote (>45s) check stays HOLD
            val staleSafety = MarketGuards.evaluateGlobalAlertSafety(
                session = MarketSession.LDN_NY_OVERLAP,
                minutesToHighImpactNews = 120.0,
                spreadPrice = 0.25,
                atrM5 = 2.0,
                systemState = SystemState.ACTIVE,
                stressTier = StressTier.NORMAL,
                staleTickSec = 90.0,
                maxStaleSec = 45.0,
                quoteMissing = false
            )
            assertFalse("Stale tick >45s must fail closed (HOLD)", staleSafety.isSafeForConfluenceAlert)
        } finally {
            server.close()
        }
    }

    @Test
    fun concurrentFetchLiveQuote_deduplicatesIntoSingleFlightHttpRequest() = runBlocking {
        val (server, okHttp) = newTlsPair()
        try {
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Date", httpDateNow())
                    .addHeader("Content-Type", "application/json")
                    .body(validSwissquoteJson(bid = 2660.1, ask = 2660.5))
                    .headersDelay(250, TimeUnit.MILLISECONDS)
                    .build()
            )
            val market = clientFor(server, okHttp)
            val results = (1..5).map {
                async { market.fetchLiveQuote() }
            }.awaitAll()

            assertEquals("Concurrent calls must coalesce to exactly 1 HTTP request", 1, server.requestCount)
            results.forEach { q ->
                assertNotNull(q)
                assertEquals(2660.3, q!!.mid, 1e-6)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun appHealthMonitor_recordAnr_writesAtomicallyAndPersistsAcrossRestart() {
        val dir = Files.createTempDirectory("anr_audit_test").toFile()
        try {
            AppHealthMonitor.resetForTest()
            AppHealthMonitor.init(dir)
            val fakeStack = Array(80) { i ->
                StackTraceElement("com.example.ui.MainScreen", "renderLoop$i", "MainScreen.kt", 100 + i)
            }
            AppHealthMonitor.recordAnr(fakeStack, stalledMs = 5_420L, nowMs = 1_765_000_000_000L)
            AppHealthMonitor.flushPendingWrites()

            val anrFile = File(dir, AppHealthMonitor.ANR_LOG_FILE)
            assertTrue("ANR log file must exist", anrFile.exists())
            assertTrue("ANR log must be capped at MAX_ANR_BYTES", anrFile.length() <= AppHealthMonitor.MAX_ANR_BYTES)
            val snap1 = AppHealthMonitor.snapshot()
            assertEquals(1_765_000_000_000L, snap1.lastAnrTimestampMs)
            assertTrue(snap1.lastAnrSummary.contains("5420ms"))

            // Reload from disk simulating fresh process start
            AppHealthMonitor.resetForTest()
            AppHealthMonitor.init(dir)
            val snap2 = AppHealthMonitor.snapshot()
            assertEquals(1_765_000_000_000L, snap2.lastAnrTimestampMs)
            assertTrue(snap2.lastAnrSummary.contains("UI-FREEZE"))

            AppHealthMonitor.clearAnrLog()
            AppHealthMonitor.flushPendingWrites()
            assertEquals(0L, AppHealthMonitor.snapshot().lastAnrTimestampMs)
            assertFalse(anrFile.exists())
        } finally {
            AppHealthMonitor.resetForTest()
            dir.deleteRecursively()
        }
    }
}
