package com.example.core

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * DST-aware canonical clock anchored to IANA America/New_York (API 24+ safe via java.util.TimeZone).
 * Replaces static WIB rollover windows that broke across EDT/EST transitions (ZF-AUD-07).
 */
object MarketSessionClock {
    val ROLLOVER_TIME_ZONE: TimeZone = TimeZone.getTimeZone("America/New_York")
    private val NY_TZ: TimeZone = ROLLOVER_TIME_ZONE
    private val WIB_TZ: TimeZone = TimeZone.getTimeZone("Asia/Jakarta")
    private val UTC_TZ: TimeZone = TimeZone.getTimeZone("UTC")

    private val NY_CAL = ThreadLocal.withInitial { Calendar.getInstance(NY_TZ) }
    private val WIB_CAL = ThreadLocal.withInitial { Calendar.getInstance(WIB_TZ) }
    private val NY_TIME_FMT = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss", Locale.US).apply { timeZone = NY_TZ } }
    private val WIB_TIME_FMT = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss", Locale.US).apply { timeZone = WIB_TZ } }
    private val WIB_SHORT_DT_FMT = ThreadLocal.withInitial { SimpleDateFormat("dd MMM HH:mm", Locale.US).apply { timeZone = WIB_TZ } }
    private val UTC_ISO_FMT = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm'Z'", Locale.US).apply { timeZone = UTC_TZ } }
    private val NY_DAY_FMT = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = NY_TZ } }

    private fun nyCal(epochMs: Long): Calendar = (NY_CAL.get() ?: Calendar.getInstance(NY_TZ)).apply { timeInMillis = epochMs }
    private fun wibCal(epochMs: Long): Calendar = (WIB_CAL.get() ?: Calendar.getInstance(WIB_TZ)).apply { timeInMillis = epochMs }
    private fun fmt(tl: ThreadLocal<SimpleDateFormat>, pattern: String, tz: TimeZone, epochMs: Long): String =
        (tl.get() ?: SimpleDateFormat(pattern, Locale.US).apply { timeZone = tz }).format(Date(epochMs))

    fun currentSession(epochMs: Long): MarketSession {
        val cal = nyCal(epochMs)
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        val minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

        // XAUUSD 24/5 market closure: Friday 17:00 ET -> Sunday 18:00 ET
        val isWeekendClosed = when (dayOfWeek) {
            Calendar.SATURDAY -> true
            Calendar.FRIDAY -> minutes >= 17 * 60
            Calendar.SUNDAY -> minutes < 18 * 60
            else -> false
        }
        if (isWeekendClosed) return MarketSession.WEEKEND_STANDBY

        // Rollover Blackout: 16:50 – 18:15 America/New_York (auto EDT/EST)
        if (minutes in (16 * 60 + 50)..(18 * 60 + 15)) {
            return MarketSession.ROLLOVER_BLACKOUT
        }

        // Asia Range / Accumulation: 19:00 – 02:00 ET
        if (minutes >= 19 * 60 || minutes < 2 * 60) {
            return MarketSession.ASIA_ACCUMULATION
        }

        // London Killzone: 02:00 – 05:00 ET
        if (minutes in (2 * 60) until (5 * 60)) {
            return MarketSession.LONDON_KILLZONE
        }

        // LDN–NY Overlap (Primary): 08:00 – 11:30 ET
        if (minutes in (8 * 60) until (11 * 60 + 30)) {
            return MarketSession.LDN_NY_OVERLAP
        }

        // NY Late / Drain: 13:00 – 16:50 ET
        if (minutes in (13 * 60) until (16 * 60 + 50)) {
            return MarketSession.NY_LATE_DRAIN
        }

        return MarketSession.INTER_SESSION
    }

    fun isNyRolloverBlackout(epochMs: Long): Boolean =
        currentSession(epochMs) == MarketSession.ROLLOVER_BLACKOUT

    fun isWeekendClosed(epochMs: Long): Boolean =
        currentSession(epochMs) == MarketSession.WEEKEND_STANDBY

    fun isInAsianSession(epochMs: Long): Boolean {
        val cal = nyCal(epochMs)
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return hour >= 19 || hour < 2
    }

    fun nyHourOfDay(epochMs: Long): Int {
        val cal = nyCal(epochMs)
        return cal.get(Calendar.HOUR_OF_DAY)
    }

    fun isGoldenHour(epochMs: Long): Boolean {
        val cal = nyCal(epochMs)
        val minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        // Preserve the former EST-equivalent WIB windows while letting ET follow DST.
        return minutes in (2 * 60)..(5 * 60) || minutes in (7 * 60 + 30)..(11 * 60)
    }

    /**
     * Prime high-liquidity XAU/USD trading sessions: London Killzone, LDN-NY Overlap (Primary), and NY Late.
     */
    fun isPrimeTradingSession(session: MarketSession): Boolean =
        session == MarketSession.LONDON_KILLZONE ||
            session == MarketSession.LDN_NY_OVERLAP ||
            session == MarketSession.NY_LATE_DRAIN

    /**
     * DST-aware surgical NY whipsaw windows protecting against US 08:30 macro releases (08:15-08:50 ET)
     * and the 09:30 COMEX/NYSE open (09:20-09:45 ET), freeing the rest of prime LDN-NY Overlap.
     */
    fun isNyOpenWhipsawWindow(epochMs: Long): Boolean {
        val cal = nyCal(epochMs)
        val mins = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return mins in (8 * 60 + 15)..(8 * 60 + 50) ||
            mins in (9 * 60 + 20)..(9 * 60 + 45)
    }

    /**
     * True during final 60 minutes before Friday 17:00 ET weekend closure.
     */
    fun isFridayPreClose(epochMs: Long): Boolean {
        val cal = nyCal(epochMs)
        if (cal.get(Calendar.DAY_OF_WEEK) != Calendar.FRIDAY) return false
        val mins = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return mins in (16 * 60) until (17 * 60)
    }

    fun isWednesdayTripleSwap(epochMs: Long): Boolean {
        val cal = nyCal(epochMs)
        return cal.get(Calendar.DAY_OF_WEEK) == Calendar.WEDNESDAY
    }

    /**
     * Counts rollover swap-days crossed between [fromMs] and [toMs], weighting Wednesday NY rollover as 3×.
     * Capped at 60 calendar days to guard against degenerate timestamp jumps.
     */
    fun computeSwapDaysWithTripleWednesday(fromMs: Long, toMs: Long): Int {
        if (toMs <= fromMs) return 0
        val cappedToMs = minOf(toMs, fromMs + 60L * 86_400_000L)
        val cal = Calendar.getInstance(NY_TZ)
        cal.timeInMillis = fromMs
        cal.set(Calendar.HOUR_OF_DAY, 17)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= fromMs) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
            cal.set(Calendar.HOUR_OF_DAY, 17)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
        }
        var weightedDays = 0
        var guard = 0
        while (cal.timeInMillis <= cappedToMs && guard < 65) {
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            weightedDays += if (dow == Calendar.WEDNESDAY) 3 else 1
            cal.add(Calendar.DAY_OF_YEAR, 1)
            cal.set(Calendar.HOUR_OF_DAY, 17)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            guard++
        }
        return weightedDays
    }

    fun nyOffsetLabel(epochMs: Long): String {
        val inDst = NY_TZ.inDaylightTime(Date(epochMs))
        return if (inDst) "EDT (UTC-4)" else "EST (UTC-5)"
    }

    fun formatNyTime(epochMs: Long): String = fmt(NY_TIME_FMT, "HH:mm:ss", NY_TZ, epochMs)

    fun formatWibTime(epochMs: Long): String = fmt(WIB_TIME_FMT, "HH:mm:ss", WIB_TZ, epochMs)

    fun formatWibShortDateTime(epochMs: Long): String = "${fmt(WIB_SHORT_DT_FMT, "dd MMM HH:mm", WIB_TZ, epochMs)} WIB"

    fun formatUtcIsoShort(epochMs: Long): String = fmt(UTC_ISO_FMT, "yyyy-MM-dd HH:mm'Z'", UTC_TZ, epochMs)

    fun formatCountdown(diffMs: Long): String {
        if (diffMs <= 0) return "00:00"
        val totalSec = diffMs / 1000L
        val days = totalSec / 86400L
        val hours = (totalSec % 86400L) / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return when {
            days > 0 -> "${days}h ${hours}j ${mins}m"
            hours > 0 -> String.format(Locale.US, "%dj %02dm", hours, mins)
            else -> String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    fun nyDayKey(epochMs: Long): String {
        // Trading day rolls strictly at 17:00 America/New_York (DST-exact)
        val cal = nyCal(epochMs)
        if (cal.get(Calendar.HOUR_OF_DAY) >= 17) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return fmt(NY_DAY_FMT, "yyyy-MM-dd", NY_TZ, cal.timeInMillis)
    }

    fun isWithinQuietHoursWib(epochMs: Long, startHourWib: Int, endHourWib: Int): Boolean {
        val start = startHourWib.coerceIn(0, 23)
        val end = endHourWib.coerceIn(0, 23)
        if (start == end) return false
        val cal = wibCal(epochMs)
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return if (start < end) {
            hour in start until end
        } else {
            hour >= start || hour < end
        }
    }
}
