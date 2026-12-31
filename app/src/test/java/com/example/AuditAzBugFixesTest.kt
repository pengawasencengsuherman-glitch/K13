package com.example

import com.example.core.BackupPayload
import com.example.core.BackupSerializer
import com.example.core.EconomicEvent
import com.example.core.EngineConfig
import com.example.core.MarketGuards
import com.example.core.QuickLotCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class AuditAzBugFixesTest {

    @Test
    fun calendarStatus_staysFreshAcrossNewYearSameIsoWeek() {
        val utc = TimeZone.getTimeZone("UTC")
        val updatedCal = Calendar.getInstance(utc).apply {
            set(2025, Calendar.DECEMBER, 31, 23, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nowCal = Calendar.getInstance(utc).apply {
            set(2026, Calendar.JANUARY, 1, 1, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val ev = EconomicEvent(
            title = "US Jobless Claims",
            country = "USD",
            timestampMs = nowCal.timeInMillis + 4L * 3_600_000L,
            impact = "High",
            forecast = "220K",
            previous = "225K"
        )
        val status = MarketGuards.evaluateCalendarStatus(
            events = listOf(ev),
            calendarUpdatedAtMs = updatedCal.timeInMillis,
            nowMs = nowCal.timeInMillis
        )
        assertEquals(MarketGuards.CalendarStatus.FRESH, status)
    }

    @Test
    fun quickLotCalculator_avoidsFloatingPointFloorTruncationAndIncludesSpread() {
        val cfg = EngineConfig(
            equityUsd = 6000.0,
            baseRiskPct = 0.50, // $30 risk budget
            contractSizeOz = 100.0,
            commissionRtPerLot = 0.0,
            slippageBufferUsd = 0.0,
            lotStep = 0.01,
            minLot = 0.01,
            consecutiveLosses = 0
        )
        // Exact boundary: $30 / ($10 * 100) = 0.03 lots
        val exact = QuickLotCalculator.compute(
            equityUsd = 6000.0,
            entryPrice = 2900.0,
            stopLoss = 2890.0,
            config = cfg,
            spreadUsd = 0.0
        )
        assertTrue(exact.isValid)
        assertEquals(0.03, exact.lots, 1e-6)

        // Adding $0.50 spread increases effective SL/oz to $10.50 -> rawLots = 0.02857 -> floors to 0.02
        val withSpread = QuickLotCalculator.compute(
            equityUsd = 6000.0,
            entryPrice = 2900.0,
            stopLoss = 2890.0,
            config = cfg,
            spreadUsd = 0.50
        )
        assertTrue(withSpread.isValid)
        assertEquals(0.02, withSpread.lots, 1e-6)
        assertEquals(50.0, withSpread.estCostUsdPerLot, 1e-6)
    }

    @Test
    fun backupSerializer_validatesOptionalJsonFieldsStrictly() {
        val validPayload = BackupPayload(
            equityUsd = 2000.0,
            baseRiskPct = 0.5,
            soloEngineStatsJson = """{"ZF_CORE":{"wins":3,"losses":1,"netR":2.5}}""",
            hypothesisRegistryJson = "[]",
            signalJournalNotesJson = """{"KEY1":"Setup rapi di London"}"""
        )
        val encoded = BackupSerializer.encode(validPayload)
        val decoded = BackupSerializer.decode(encoded)
        assertNotNull(decoded)
        assertEquals(validPayload.signalJournalNotesJson, decoded!!.signalJournalNotesJson)

        // Corrupt JSON in soloEngineStatsJson with recomputed SHA-256 must still be rejected
        val badPayload = validPayload.copy(soloEngineStatsJson = "not-valid-json")
        val badEncoded = BackupSerializer.encode(badPayload)
        assertNull(BackupSerializer.decode(badEncoded))

        // Corrupt JSON in signalJournalNotesJson must be rejected
        val badNotes = validPayload.copy(signalJournalNotesJson = "broken{")
        val badNotesEncoded = BackupSerializer.encode(badNotes)
        assertNull(BackupSerializer.decode(badNotesEncoded))
    }

    @Test
    fun signalJournalNotesStore_roundTripsAndPrunesOrphans() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = com.example.data.local.SignalJournalNotesStore
        store.saveNote(ctx, "KEEP_1", "Disiplin entry")
        store.saveNote(ctx, "OLD_ORPHAN", "Catatan lama")

        val exported = store.exportNotesJson(ctx)
        assertTrue(exported.contains("KEEP_1"))

        store.deleteNote(ctx, "KEEP_1")
        assertEquals("", store.getNote(ctx, "KEEP_1"))

        val importedCount = store.importNotesJson(ctx, exported)
        assertEquals(2, importedCount)
        assertEquals("Disiplin entry", store.getNote(ctx, "KEEP_1"))

        val pruned = store.pruneOrphanNotes(ctx, validKeys = setOf("KEEP_1"))
        assertEquals(1, pruned)
        assertEquals("Disiplin entry", store.getNote(ctx, "KEEP_1"))
        assertEquals("", store.getNote(ctx, "OLD_ORPHAN"))
    }
}
