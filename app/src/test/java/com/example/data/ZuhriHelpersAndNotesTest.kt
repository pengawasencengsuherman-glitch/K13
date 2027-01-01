package com.example.data

import com.example.core.Candle
import com.example.core.FeedSource
import com.example.core.LiveQuote
import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.PlaybookType
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.SmtDivergenceState
import com.example.core.TradingSignal
import com.example.data.local.SignalJournalNotesStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZuhriHelpersAndNotesTest {

    @Test
    fun cacheSourceSidecar_doesNotAssumeYahooWhenMissingOrInvalid() {
        val sidecar = File.createTempFile("warmup-source", ".txt")
        try {
            assertNull(ZuhriRepositoryHelpers.readCacheSourceSidecar(File(sidecar.parentFile, "missing-source")))
            sidecar.writeText("UNKNOWN_SOURCE")
            assertNull(ZuhriRepositoryHelpers.readCacheSourceSidecar(sidecar))
            sidecar.writeText(FeedSource.BINANCE_PAXG.name)
            assertEquals(FeedSource.BINANCE_PAXG, ZuhriRepositoryHelpers.readCacheSourceSidecar(sidecar))
        } finally {
            sidecar.delete()
        }
    }

    private fun sampleSignal(
        key: String = "sig_1",
        direction: SignalDirection = SignalDirection.BUY,
        entry: Double = 3000.0,
        sl: Double = 2990.0,
        tp1: Double = 3015.0,
        tp2: Double = 3025.0
    ) = TradingSignal(
        idempotencyKey = key,
        timestampMs = 1_700_000_000_000L,
        expiresAtMs = 1_700_005_400_000L,
        playbook = PlaybookType.A_TREND,
        direction = direction,
        entryPrice = entry,
        stopLoss = sl,
        tp1Price = tp1,
        tp2Price = tp2,
        netRr = 1.5,
        grossRr = 1.55,
        suggestedLots = 0.05,
        riskPctUsed = 1.0,
        atrM15 = 5.0,
        spreadAtSignal = 0.30,
        sRawAtSignal = 1.1,
        sNormAtSignal = 0.55,
        regime = MarketRegime.TRENDING,
        session = MarketSession.LONDON_KILLZONE,
        htfBias = "BULLISH",
        smtState = SmtDivergenceState.NONE,
        status = SignalStatus.ACTIVE,
        rationale = "Test setup"
    )

    private fun sampleQuote(bid: Double, ask: Double) = LiveQuote(
        bid = bid,
        ask = ask,
        source = FeedSource.SWISSQUOTE_BBO,
        quoteTimestampMs = 1_700_000_000_000L,
        receivedAtMs = 1_700_000_000_000L,
        latencyMs = 120L,
        spreadProfile = "RAW"
    )

    @Test
    fun journalNoteSanitize_collapsesNewlinesTrimsAndCapsLength() {
        val raw = "  Alasan entry\nbaris dua\r\nbaris tiga   "
        assertEquals("Alasan entry baris dua baris tiga", SignalJournalNotesStore.sanitize(raw))
        val tooLong = "x".repeat(SignalJournalNotesStore.MAX_NOTE_LENGTH + 45)
        assertEquals(SignalJournalNotesStore.MAX_NOTE_LENGTH, SignalJournalNotesStore.sanitize(tooLong).length)
        assertEquals("", SignalJournalNotesStore.sanitize("   \n\r  "))
    }

    @Test
    fun evaluateMilestoneAlert_handlesSlBeTp1OneRAndStaleFailClosed() {
        val sig = sampleSignal()

        // Stale quote -> fail closed (null)
        assertNull(
            ZuhriShadowCoordinator.evaluateMilestoneAlert(
                activeSig = sig,
                effectiveQuote = sampleQuote(bid = 2989.0, ask = 2989.3),
                staleSec = 60.0,
                maxStaleAllowedSec = 25.0,
                brokerPriceOffsetUsd = 0.0,
                isBeArmed = false,
                lastMilestoneSlKey = null,
                lastMilestoneTp1Key = null,
                lastMilestoneBeKey = null
            )
        )

        // Stop loss hit
        val slHit = ZuhriShadowCoordinator.evaluateMilestoneAlert(
            activeSig = sig,
            effectiveQuote = sampleQuote(bid = 2989.5, ask = 2989.8),
            staleSec = 1.0,
            maxStaleAllowedSec = 25.0,
            brokerPriceOffsetUsd = 0.5,
            isBeArmed = false,
            lastMilestoneSlKey = null,
            lastMilestoneTp1Key = null,
            lastMilestoneBeKey = null
        )
        assertNotNull(slHit)
        assertEquals(ZuhriShadowCoordinator.MilestoneType.SL_OR_BE, slHit?.type)
        assertTrue(slHit!!.notificationTitle.contains("Stop Loss"))

        // Duplicate SL suppressed by idempotency key
        assertNull(
            ZuhriShadowCoordinator.evaluateMilestoneAlert(
                activeSig = sig,
                effectiveQuote = sampleQuote(bid = 2989.5, ask = 2989.8),
                staleSec = 1.0,
                maxStaleAllowedSec = 25.0,
                brokerPriceOffsetUsd = 0.0,
                isBeArmed = false,
                lastMilestoneSlKey = sig.idempotencyKey,
                lastMilestoneTp1Key = null,
                lastMilestoneBeKey = null
            )
        )

        // BE-armed stop hit at entry
        val beHit = ZuhriShadowCoordinator.evaluateMilestoneAlert(
            activeSig = sig,
            effectiveQuote = sampleQuote(bid = 2999.9, ask = 3000.2),
            staleSec = 1.0,
            maxStaleAllowedSec = 25.0,
            brokerPriceOffsetUsd = 0.0,
            isBeArmed = true,
            lastMilestoneSlKey = null,
            lastMilestoneTp1Key = null,
            lastMilestoneBeKey = null
        )
        assertNotNull(beHit)
        assertTrue(beHit!!.notificationTitle.contains("BE"))

        // +1.0R nudge (entry 3000, SL 2990 => +1R = 3010)
        val oneR = ZuhriShadowCoordinator.evaluateMilestoneAlert(
            activeSig = sig,
            effectiveQuote = sampleQuote(bid = 3010.2, ask = 3010.5),
            staleSec = 1.0,
            maxStaleAllowedSec = 25.0,
            brokerPriceOffsetUsd = 0.0,
            isBeArmed = false,
            lastMilestoneSlKey = null,
            lastMilestoneTp1Key = null,
            lastMilestoneBeKey = null
        )
        assertNotNull(oneR)
        assertEquals(ZuhriShadowCoordinator.MilestoneType.ONE_R_BE, oneR?.type)

        // TP1 hit
        val tp1 = ZuhriShadowCoordinator.evaluateMilestoneAlert(
            activeSig = sig,
            effectiveQuote = sampleQuote(bid = 3015.5, ask = 3015.8),
            staleSec = 1.0,
            maxStaleAllowedSec = 25.0,
            brokerPriceOffsetUsd = 0.0,
            isBeArmed = false,
            lastMilestoneSlKey = null,
            lastMilestoneTp1Key = null,
            lastMilestoneBeKey = null
        )
        assertNotNull(tp1)
        assertEquals(ZuhriShadowCoordinator.MilestoneType.TP1, tp1?.type)
    }

    @Test
    fun checkV2DeliveryExpiry_flagsExpiredBarAndDriftedPrice() {
        val barStart = 1_700_000_000_000L
        val barClose = barStart + 60L * 60_000L
        val fresh = ZuhriRepositoryHelpers.checkV2DeliveryExpiry(
            latestH1BarTs = barStart,
            fallbackNowMs = barStart,
            entryPrice = 3000.0,
            stopLoss = 2990.0,
            livePrice = 3000.5,
            nowMs = barClose + 60_000L
        )
        assertFalse(fresh.first)

        val stale = ZuhriRepositoryHelpers.checkV2DeliveryExpiry(
            latestH1BarTs = barStart,
            fallbackNowMs = barStart,
            entryPrice = 3000.0,
            stopLoss = 2990.0,
            livePrice = 3000.5,
            nowMs = barClose + 3L * 60L * 60_000L
        )
        assertTrue(stale.first)
    }

    @Test
    fun indicatorPipeline_reusesCacheOnMatchingKeyAndInvalidatesOnChange() {
        val candles = (0 until 40).map { i ->
            val base = 3000.0 + i * 0.5
            Candle(
                timestampMs = 1_700_000_000_000L + i * 900_000L,
                open = base,
                high = base + 2.0,
                low = base - 1.5,
                close = base + 0.8,
                volume = 120.0 + i
            )
        }
        val first = ZuhriIndicatorPipeline.computeOrReuseIndicators(
            prevCached = null,
            evalM15 = candles,
            evalH1 = candles,
            alignedM5 = candles,
            calM15Candles = candles,
            quote = sampleQuote(3020.0, 3020.3),
            offsetUsd = 0.0,
            spreadMeta = 0 to 0L,
            spreadSampleList = emptyList(),
            brokerPreset = "ECN_RAW",
            rangingZDriftSamples = emptyList(),
            m5Source = FeedSource.YAHOO_GCF,
            m15Source = FeedSource.YAHOO_GCF,
            h1Source = FeedSource.YAHOO_GCF
        )
        assertFalse(first.cacheHit)

        val second = ZuhriIndicatorPipeline.computeOrReuseIndicators(
            prevCached = first.bundle,
            evalM15 = candles,
            evalH1 = candles,
            alignedM5 = candles,
            calM15Candles = candles,
            quote = sampleQuote(3020.0, 3020.3),
            offsetUsd = 0.0,
            spreadMeta = 0 to 0L,
            spreadSampleList = emptyList(),
            brokerPreset = "ECN_RAW",
            rangingZDriftSamples = emptyList(),
            m5Source = FeedSource.YAHOO_GCF,
            m15Source = FeedSource.YAHOO_GCF,
            h1Source = FeedSource.YAHOO_GCF
        )
        assertTrue(second.cacheHit)

        val third = ZuhriIndicatorPipeline.computeOrReuseIndicators(
            prevCached = second.bundle,
            evalM15 = candles,
            evalH1 = candles,
            alignedM5 = candles,
            calM15Candles = candles,
            quote = sampleQuote(3020.0, 3020.3),
            offsetUsd = 0.0,
            spreadMeta = 0 to 0L,
            spreadSampleList = emptyList(),
            brokerPreset = "STANDARD",
            rangingZDriftSamples = emptyList(),
            m5Source = FeedSource.YAHOO_GCF,
            m15Source = FeedSource.YAHOO_GCF,
            h1Source = FeedSource.YAHOO_GCF
        )
        assertFalse(third.cacheHit)
        assertEquals(0.35, third.bundle.medSpread, 1e-6)
        assertEquals(third.bundle.atrM15, ZuhriIndicatorPipeline.toSnapshot(third.bundle, third.bundle.vwap).atrM15, 1e-9)
    }
}
