package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Immutable
data class OverextensionCheck(
    val isOverextended: Boolean,
    val distanceAtr: Double,
    val reason: String? = null
)

@Immutable
data class PullbackEntryZone(
    val zoneLow: Double,
    val zoneHigh: Double,
    val invalidationPrice: Double,
    val label: String
)

@Immutable
data class GlobalSafetyCheck(
    val isSafeForConfluenceAlert: Boolean,
    val blockingReason: String? = null
)

@Immutable
data class MedianTradeGeometry(
    val entryPrice: Double,
    val stopLoss: Double,
    val tp1Price: Double,
    val slDistance: Double,
    val tp1Distance: Double,
    val sourceCount: Int
)

/**
 * Shared institutional safety & anti-chasing guards across ALL 11 independent engines.
 */
object MarketGuards {

    /**
     * Computes robust median SL & TP1 distances across agreeing actionable engines so a single
     * wide-stop engine (e.g. Supertrend outlier) cannot hijack consensus geometry in live or backtest.
     */
    fun buildMedianTradeGeometry(
        isBuy: Boolean,
        anchorEntry: Double,
        candidates: List<Triple<Double, Double, Double>>
    ): MedianTradeGeometry? {
        if (!anchorEntry.isFinite() || anchorEntry <= 0.0 || candidates.isEmpty()) return null
        val slDists = ArrayList<Double>(candidates.size)
        val tpDists = ArrayList<Double>(candidates.size)
        for ((entry, sl, tp1) in candidates) {
            if (!entry.isFinite() || !sl.isFinite() || !tp1.isFinite()) continue
            val sd = abs(entry - sl)
            val td = abs(tp1 - entry)
            if (sd > 0.1 && td > 0.1) {
                slDists.add(sd)
                tpDists.add(td)
            }
        }
        if (slDists.isEmpty() || tpDists.isEmpty()) return null
        val medSl = medianOf(slDists)
        val medTp = medianOf(tpDists)
        val sl = if (isBuy) anchorEntry - medSl else anchorEntry + medSl
        val tp1 = if (isBuy) anchorEntry + medTp else anchorEntry - medTp
        return MedianTradeGeometry(
            entryPrice = anchorEntry,
            stopLoss = sl,
            tp1Price = tp1,
            slDistance = medSl,
            tp1Distance = medTp,
            sourceCount = slDists.size
        )
    }

    private fun medianOf(values: List<Double>): Double {
        val sorted = values.sorted()
        val n = sorted.size
        return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0
    }

    /**
     * Prevents companion engines (APEX-Q, STRAT-X, PULSE-V) from screaming BUY/SELL
     * right after a blow-off spike candle or a sharp rejection wick (trap at top/bottom),
     * while still permitting healthy sustained trends.
     */
    fun checkOverextension(
        candlesM15: List<Candle>,
        entryPrice: Double,
        direction: ApexDirection,
        atr: Double,
        maxBlowoffRangeAtr: Double = 2.4
    ): OverextensionCheck {
        if (direction == ApexDirection.NEUTRAL) {
            return OverextensionCheck(false, 0.0, null)
        }
        if (!atr.isFinite() || atr <= 0.1 || !entryPrice.isFinite() || entryPrice <= 0.0) {
            return OverextensionCheck(true, 0.0, "Data ATR/harga tidak valid — entry ditahan (fail-closed).")
        }
        if (candlesM15.size < 22) {
            return OverextensionCheck(false, 0.0, null)
        }
        val startIdx = max(0, candlesM15.size - 60)
        val alpha = 2.0 / (20.0 + 1.0)
        var ema20 = candlesM15[startIdx].close
        for (i in (startIdx + 1) until candlesM15.size) {
            ema20 = alpha * candlesM15[i].close + (1.0 - alpha) * ema20
        }
        val signedDistAtr = (entryPrice - ema20) / atr

        val last = candlesM15.last()
        val liveJumpAtr = abs(entryPrice - last.close) / atr
        if (liveJumpAtr > 1.8) {
            return OverextensionCheck(
                true, abs(signedDistAtr),
                String.format(Locale.US, "Lonjakan live %.1f× ATR dari close M15 — rawan spike berita, tunggu retest!", liveJumpAtr)
            )
        }

        val range = max(last.high - last.low, 0.05)
        val body = abs(last.close - last.open)
        val upperWickRatio = (last.high - max(last.open, last.close)) / range
        val lowerWickRatio = (min(last.open, last.close) - last.low) / range

        val isBlowoffUp = direction == ApexDirection.BUY && last.close > last.open &&
            range >= atr * maxBlowoffRangeAtr && body >= atr * 1.8
        val isBlowoffDn = direction == ApexDirection.SELL && last.close < last.open &&
            range >= atr * maxBlowoffRangeAtr && body >= atr * 1.8

        if (isBlowoffUp || isBlowoffDn) {
            return OverextensionCheck(
                true, abs(signedDistAtr),
                String.format(Locale.US, "Candle lonjakan ekstrem (%.1f× ATR) — rawan koreksi tajam, tunggu retest!", range / atr)
            )
        }

        if (direction == ApexDirection.BUY && upperWickRatio > 0.58 && range > atr * 0.9) {
            return OverextensionCheck(
                true, abs(signedDistAtr),
                "Ekor penolakan atas ${(upperWickRatio * 100).toInt()}% — rawan jebakan pucuk!"
            )
        }
        if (direction == ApexDirection.SELL && lowerWickRatio > 0.58 && range > atr * 0.9) {
            return OverextensionCheck(
                true, abs(signedDistAtr),
                "Ekor penolakan bawah ${(lowerWickRatio * 100).toInt()}% — rawan jebakan dasar!"
            )
        }

        return OverextensionCheck(false, abs(signedDistAtr), null)
    }

    /**
     * Two-stage institutional entry zone: computes a realistic pullback discount band
     * so the trader does not chase market tops/bottoms blindly.
     */
    fun buildPullbackZone(
        direction: SignalDirection,
        entryPrice: Double,
        stopLoss: Double,
        atrM15: Double
    ): PullbackEntryZone {
        val safeAtr = if (atrM15.isFinite() && atrM15 > 0.0) atrM15.coerceAtLeast(1.5) else 1.5
        val safeEntry = if (entryPrice.isFinite()) entryPrice else 0.0
        val safeSl = if (stopLoss.isFinite()) stopLoss else safeEntry
        return if (direction == SignalDirection.BUY) {
            val low = max(safeSl + safeAtr * 0.35, safeEntry - safeAtr * 0.55)
            val high = safeEntry + safeAtr * 0.10
            PullbackEntryZone(
                zoneLow = min(low, high),
                zoneHigh = max(low, high),
                invalidationPrice = safeSl,
                label = String.format(Locale.US, "Area BUY ideal: %.2f – %.2f", min(low, high), max(low, high))
            )
        } else {
            val low = safeEntry - safeAtr * 0.10
            val high = min(safeSl - safeAtr * 0.35, safeEntry + safeAtr * 0.55)
            PullbackEntryZone(
                zoneLow = min(low, high),
                zoneHigh = max(low, high),
                invalidationPrice = safeSl,
                label = String.format(Locale.US, "Area SELL ideal: %.2f – %.2f", min(low, high), max(low, high))
            )
        }
    }

    const val NEWS_WINDOW_BEFORE_MIN = 30.0
    const val NEWS_WINDOW_AFTER_MIN = 20.0
    const val CALENDAR_STALE_MAX_MS = 6L * 60L * 60_000L
    const val MAX_SIGNAL_DELIVERY_DELAY_MS = 60_000L
    const val MAX_SIGNAL_DRIFT_R = 0.20

    enum class CalendarStatus(val label: String) {
        FRESH("SEGAR"),
        STALE("BASI"),
        UNKNOWN("TIDAK DIKETAHUI")
    }

    data class NewsSafetyResult(
        val safe: Boolean,
        val status: CalendarStatus,
        val blockingEvent: EconomicEvent? = null,
        val nextEvent: EconomicEvent? = null,
        val minutesToEvent: Double? = null,
        val reason: String? = null
    )

    private fun isoWeekYear(cal: java.util.Calendar, week: Int): Int {
        return if (cal.isWeekDateSupported) {
            cal.weekYear
        } else {
            val calYear = cal.get(java.util.Calendar.YEAR)
            val month = cal.get(java.util.Calendar.MONTH)
            when {
                month == java.util.Calendar.JANUARY && week >= 52 -> calYear - 1
                month == java.util.Calendar.DECEMBER && week == 1 -> calYear + 1
                else -> calYear
            }
        }
    }

    private fun isSameUtcIsoWeek(tsA: Long, tsB: Long): Boolean {
        val tz = java.util.TimeZone.getTimeZone("UTC")
        val a = java.util.Calendar.getInstance(tz).apply {
            firstDayOfWeek = java.util.Calendar.MONDAY
            minimalDaysInFirstWeek = 4
            timeInMillis = tsA
        }
        val b = java.util.Calendar.getInstance(tz).apply {
            firstDayOfWeek = java.util.Calendar.MONDAY
            minimalDaysInFirstWeek = 4
            timeInMillis = tsB
        }
        val weekA = a.get(java.util.Calendar.WEEK_OF_YEAR)
        val weekB = b.get(java.util.Calendar.WEEK_OF_YEAR)
        return isoWeekYear(a, weekA) == isoWeekYear(b, weekB) && weekA == weekB
    }

    fun evaluateCalendarStatus(
        events: List<EconomicEvent>,
        calendarUpdatedAtMs: Long,
        nowMs: Long
    ): CalendarStatus {
        if (events.isEmpty() || calendarUpdatedAtMs <= 0L) return CalendarStatus.UNKNOWN
        val ageMs = nowMs - calendarUpdatedAtMs
        if (ageMs < 0L || ageMs > CALENDAR_STALE_MAX_MS) return CalendarStatus.STALE
        if (!isSameUtcIsoWeek(calendarUpdatedAtMs, nowMs)) return CalendarStatus.STALE
        return CalendarStatus.FRESH
    }

    /**
     * Checks ALL high-impact USD events against the single canonical window [-20m, +30m]
     * and fails closed ("TIDAK DIKETAHUI") when calendar is empty, failed, or stale (>6h or changed week).
     */
    fun evaluateNewsSafety(
        events: List<EconomicEvent>,
        calendarUpdatedAtMs: Long,
        nowMs: Long
    ): NewsSafetyResult {
        val status = evaluateCalendarStatus(events, calendarUpdatedAtMs, nowMs)
        val highImpact = events.filter { it.isHighImpactUsd }
        val blockingCandidates = highImpact.mapNotNull { ev ->
            val mins = (ev.timestampMs - nowMs) / 60_000.0
            if (mins in -NEWS_WINDOW_AFTER_MIN..NEWS_WINDOW_BEFORE_MIN) ev to mins else null
        }.sortedBy { abs(it.second) }

        val blocking = blockingCandidates.firstOrNull()
        val nextUpcoming = highImpact
            .filter { it.timestampMs >= nowMs - (NEWS_WINDOW_AFTER_MIN * 60_000.0).toLong() }
            .minByOrNull { it.timestampMs }
        val minsToReport = blocking?.second ?: nextUpcoming?.let { (it.timestampMs - nowMs) / 60_000.0 }

        if (blocking != null) {
            return NewsSafetyResult(
                safe = false,
                status = status,
                blockingEvent = blocking.first,
                nextEvent = nextUpcoming ?: blocking.first,
                minutesToEvent = blocking.second,
                reason = String.format(
                    Locale.US,
                    "Berita USD High-Impact '%s' (%.0f mnt) dalam jendela T-%.0f/T+%.0f mnt.",
                    blocking.first.title,
                    blocking.second,
                    NEWS_WINDOW_BEFORE_MIN,
                    NEWS_WINDOW_AFTER_MIN
                )
            )
        }
        if (status != CalendarStatus.FRESH) {
            val detail = if (status == CalendarStatus.STALE) {
                "basi (>6 jam atau ganti minggu)"
            } else {
                "kosong/gagal diambil"
            }
            return NewsSafetyResult(
                safe = false,
                status = status,
                blockingEvent = null,
                nextEvent = nextUpcoming,
                minutesToEvent = minsToReport,
                reason = "TIDAK DIKETAHUI: kalender berita $detail — entry baru diblokir."
            )
        }
        return NewsSafetyResult(
            safe = true,
            status = status,
            blockingEvent = null,
            nextEvent = nextUpcoming,
            minutesToEvent = minsToReport,
            reason = null
        )
    }

    /**
     * Checks whether a delayed signal notification should be marked expired
     * (>60s late OR price drifted >0.20R from entry).
     */
    fun isSignalDeliveryExpired(
        signalTimestampMs: Long,
        nowMs: Long,
        entryPrice: Double,
        stopLoss: Double,
        livePrice: Double,
        maxDelayMs: Long = MAX_SIGNAL_DELIVERY_DELAY_MS,
        maxDriftR: Double = MAX_SIGNAL_DRIFT_R
    ): Pair<Boolean, String?> {
        val delayMs = nowMs - signalTimestampMs
        if (delayMs > maxDelayMs) {
            return true to String.format(
                Locale.US,
                "Sinyal kedaluwarsa: terlambat %.0f dtk (> %.0f dtk).",
                delayMs / 1000.0,
                maxDelayMs / 1000.0
            )
        }
        val slDist = abs(entryPrice - stopLoss)
        if (slDist > 1e-6 && livePrice.isFinite() && entryPrice.isFinite()) {
            val driftR = abs(livePrice - entryPrice) / slDist
            if (driftR > maxDriftR) {
                return true to String.format(
                    Locale.US,
                    "Sinyal kedaluwarsa: harga bergeser %.2fR (> %.2fR).",
                    driftR,
                    maxDriftR
                )
            }
        }
        return false to null
    }

    const val MAX_QUOTE_UPSTREAM_AGE_SEC = 45.0
    const val MAX_CANDLE_STALE_MS = 45L * 60_000L
    const val MAX_SPIKE_RANGE_MULT = 6.0
    const val MAX_SPIKE_CLOSE_ATR_MULT = 5.0
    const val MIN_ABS_SPIKE_USD = 8.0

    @Immutable
    data class DataQualityReport(
        val isUsable: Boolean,
        val blockingReasons: List<String> = emptyList(),
        val hasStaleCandles: Boolean = false,
        val hasSpikeBar: Boolean = false,
        val hasIntradayGap: Boolean = false,
        val hasDuplicateBars: Boolean = false,
        val hasSourceMismatch: Boolean = false,
        val sourceSwitched: Boolean = false,
        val quoteAgeSec: Double = 0.0,
        val clockDriftMs: Long = 0L,
        val hasClockSync: Boolean = false
    )

    /**
     * Computes effective quote age in seconds using the older of local receive time and
     * upstream server quote timestamp (when the feed supplies an authentic server timestamp).
     */
    fun computeEffectiveQuoteStaleSec(quote: LiveQuote, nowMs: Long): Double {
        val receivedAgeSec = (nowMs - quote.receivedAtMs) / 1000.0
        if (receivedAgeSec < -5.0) return receivedAgeSec
        val safeReceivedAge = max(receivedAgeSec, 0.0)
        if (!quote.hasServerTimestamp || quote.quoteTimestampMs <= 0L) {
            return safeReceivedAge
        }
        val serverAgeSec = (nowMs - quote.quoteTimestampMs) / 1000.0
        if (serverAgeSec < -5.0) return serverAgeSec
        return max(safeReceivedAge, max(serverAgeSec, 0.0))
    }

    /**
     * Evaluates price-data usability before allowing any new entry signal or confluence alert.
     * Unusable data blocks entries with explicit Bahasa Indonesia reasons for display.
     */
    fun evaluateDataQuality(
        candlesM15: List<Candle>,
        m5Source: FeedSource,
        m15Source: FeedSource,
        h1Source: FeedSource,
        quote: LiveQuote?,
        nowMs: Long,
        session: MarketSession,
        basisAnomalySkipped: Boolean,
        basisRawOffsetUsd: Double = 0.0,
        ntpDriftMs: Long = 0L,
        hasClockSync: Boolean = true,
        maxClockDriftMs: Long = ZfCoreEngine.MAX_HTTP_CLOCK_DRIFT_MS,
        sourceSwitchedNote: String? = null,
        sourceSwitchBlocked: Boolean = false,
        maxQuoteAgeSec: Double = MAX_QUOTE_UPSTREAM_AGE_SEC,
        maxCandleStaleMs: Long = MAX_CANDLE_STALE_MS,
        hasM5Data: Boolean = true,
        hasH1Data: Boolean = true,
        candlesH1: List<Candle> = emptyList(),
        candlesM5: List<Candle> = emptyList(),
        maxH1StaleMs: Long = 180L * 60_000L,
        maxM5StaleMs: Long = 20L * 60_000L
    ): DataQualityReport {
        val reasons = ArrayList<String>(8)
        val barMs = 15L * 60_000L
        val marketOpen = session != MarketSession.WEEKEND_STANDBY && session != MarketSession.ROLLOVER_BLACKOUT

        var hasStale = false
        var hasSpike = false
        var hasGap = false
        var hasDup = false

        // 1. Duplicate bar timestamps
        if (candlesM15.size > 1) {
            val distinctCount = candlesM15.asSequence().map { it.timestampMs }.distinct().count()
            if (distinctCount < candlesM15.size) {
                hasDup = true
                reasons.add("Candle M15 duplikat (${candlesM15.size - distinctCount} bar ganda).")
            }
        }

        // 2. Invalid / non-finite / wick-corrupt OHLCV in recent bars
        val recentCheck = candlesM15.takeLast(20)
        val hasBadOhlc = recentCheck.any { c ->
            !c.open.isFinite() || !c.high.isFinite() || !c.low.isFinite() || !c.close.isFinite() ||
                !c.volume.isFinite() || c.volume < 0.0 ||
                c.open <= 0.0 || c.high <= 0.0 || c.low <= 0.0 || c.close <= 0.0 ||
                c.high < c.low || c.high < max(c.open, c.close) || c.low > min(c.open, c.close)
        }
        if (hasBadOhlc) {
            hasSpike = true
            reasons.add("Data OHLCV M15 korup (NaN/nol/wick invalid/vol negatif).")
        }

        // 3. Stale or future M15 candles during active market hours
        val lastBar = candlesM15.lastOrNull()
        if (marketOpen && lastBar != null) {
            val lastCloseMs = lastBar.timestampMs + barMs
            val candleAgeMs = nowMs - lastCloseMs
            if (candleAgeMs > maxCandleStaleMs) {
                hasStale = true
                val ageMin = candleAgeMs / 60_000L
                reasons.add("Candle M15 basi (${ageMin} mnt) saat pasar buka.")
            } else if (candleAgeMs < -barMs) {
                hasStale = true
                val aheadMin = abs(candleAgeMs) / 60_000L
                reasons.add("Timestamp candle M15 di masa depan (+${aheadMin} mnt) — cek jam/feed.")
            }
        }

        // 3b. Optional secondary timeframe checks (H1 & M5)
        fun validateSecondaryTf(label: String, bars: List<Candle>, tfBarMs: Long, maxStaleMs: Long) {
            if (bars.isEmpty()) return
            if (bars.size > 1) {
                val distinctCount = bars.asSequence().map { it.timestampMs }.distinct().count()
                if (distinctCount < bars.size) {
                    hasDup = true
                    reasons.add("Candle $label duplikat (${bars.size - distinctCount} bar ganda).")
                }
            }
            val bad = bars.takeLast(20).any { c ->
                !c.open.isFinite() || !c.high.isFinite() || !c.low.isFinite() || !c.close.isFinite() ||
                    !c.volume.isFinite() || c.volume < 0.0 ||
                    c.open <= 0.0 || c.high <= 0.0 || c.low <= 0.0 || c.close <= 0.0 ||
                    c.high < c.low || c.high < max(c.open, c.close) || c.low > min(c.open, c.close)
            }
            if (bad) {
                hasSpike = true
                reasons.add("Data OHLCV $label korup (NaN/nol/wick invalid/vol negatif).")
            }
            if (marketOpen) {
                val ageMs = nowMs - (bars.last().timestampMs + tfBarMs)
                if (ageMs > maxStaleMs) {
                    hasStale = true
                    reasons.add("Candle $label basi (${ageMs / 60_000L} mnt) saat pasar buka.")
                } else if (ageMs < -tfBarMs) {
                    hasStale = true
                    reasons.add("Timestamp candle $label di masa depan (+${abs(ageMs) / 60_000L} mnt) — cek jam/feed.")
                }
            }
        }
        validateSecondaryTf("H1", candlesH1, 60L * 60_000L, maxH1StaleMs)
        validateSecondaryTf("M5", candlesM5, 5L * 60_000L, maxM5StaleMs)

        // 4. Extreme spike bar within the last 3 closed bars (range > 6x median OR close jump > 5x ATR, minimum $8)
        if (!hasBadOhlc && candlesM15.size >= 8) {
            val startCheckIdx = max(7, candlesM15.size - 3)
            for (idx in candlesM15.lastIndex downTo startCheckIdx) {
                val prevWindow = candlesM15.subList(max(0, idx - 20), idx).filter { c ->
                    c.open.isFinite() && c.high.isFinite() && c.low.isFinite() && c.close.isFinite() &&
                        c.high >= c.low && c.low > 0.0
                }
                val prevRanges = prevWindow.map { max(it.high - it.low, 0.0) }.filter { it.isFinite() && it > 0.0 }
                val bar = candlesM15[idx]
                val prev = candlesM15[idx - 1]
                val barRange = max(bar.high - bar.low, 0.0)
                val ageBars = candlesM15.lastIndex - idx
                val ageSuffix = if (ageBars == 0) "" else " (${ageBars} bar lalu)"
                if (prevRanges.size >= 5) {
                    val medRange = medianOf(prevRanges)
                    if (medRange > 0.2 && barRange > medRange * MAX_SPIKE_RANGE_MULT && barRange > MIN_ABS_SPIKE_USD) {
                        hasSpike = true
                        reasons.add(
                            String.format(
                                Locale.US,
                                "Lonjakan candle M15 ekstrem$ageSuffix ($%.2f = %.1f× median).",
                                barRange,
                                barRange / medRange
                            )
                        )
                        break
                    }
                }
                val prevAtr = Indicators.wilderAtr(prevWindow, min(14, prevWindow.size - 1))
                val closeJump = abs(bar.close - prev.close)
                if (prevAtr.isFinite() && prevAtr > 0.2 &&
                    closeJump > prevAtr * MAX_SPIKE_CLOSE_ATR_MULT && closeJump > MIN_ABS_SPIKE_USD
                ) {
                    hasSpike = true
                    reasons.add(
                        String.format(
                            Locale.US,
                            "Lompatan close M15 ekstrem$ageSuffix ($%.2f = %.1f× ATR).",
                            closeJump,
                            closeJump / prevAtr
                        )
                    )
                    break
                }
            }
        }

        // 5. Intraday missing-candle gap inside active market hours (last 16 bars)
        val gapCheck = candlesM15.takeLast(16)
        if (gapCheck.size >= 2) {
            for (i in 1 until gapCheck.size) {
                val prevTs = gapCheck[i - 1].timestampMs
                val currTs = gapCheck[i].timestampMs
                val delta = currTs - prevTs
                if (delta > barMs) {
                    val prevSess = MarketSessionClock.currentSession(prevTs + barMs)
                    val currSess = MarketSessionClock.currentSession(currTs)
                    val midSess = MarketSessionClock.currentSession(prevTs + delta / 2L)
                    val touchesClosed = prevSess == MarketSession.WEEKEND_STANDBY ||
                        prevSess == MarketSession.ROLLOVER_BLACKOUT ||
                        currSess == MarketSession.WEEKEND_STANDBY ||
                        currSess == MarketSession.ROLLOVER_BLACKOUT ||
                        midSess == MarketSession.WEEKEND_STANDBY ||
                        midSess == MarketSession.ROLLOVER_BLACKOUT
                    if (!touchesClosed) {
                        hasGap = true
                        reasons.add("Celah candle M15 hilang (${delta / 60_000L} mnt) di sesi aktif.")
                        break
                    }
                }
            }
        }

        // 6. Basis calibration anomaly (> $150)
        if (basisAnomalySkipped) {
            reasons.add(
                String.format(
                    Locale.US,
                    "Basis spot vs OHLCV anomali (%+.0f USD) — kalibrasi dilewati.",
                    basisRawOffsetUsd
                )
            )
        }

        // 7. Cross-source OHLCV mismatch
        val hasMismatch = (hasM5Data && m5Source != m15Source) || (hasH1Data && h1Source != m15Source)
        if (hasMismatch) {
            reasons.add(
                "Sumber OHLCV campuran (M5:${m5Source.shortLabel}/M15:${m15Source.shortLabel}/H1:${h1Source.shortLabel})."
            )
        }

        // 8. Device clock sync / drift
        if (!hasClockSync) {
            reasons.add("Jam perangkat belum tersinkron server (HTTP Date).")
        } else if (abs(ntpDriftMs) > maxClockDriftMs) {
            reasons.add("Jam perangkat meleset ${ntpDriftMs} ms (> ${maxClockDriftMs} ms).")
        }

        // 9. Frozen, stale, or future-skewed quote timestamp
        val quoteAgeSec = quote?.let { computeEffectiveQuoteStaleSec(it, nowMs) } ?: 0.0
        if (quote != null) {
            if (!quoteAgeSec.isFinite() || quoteAgeSec < -5.0) {
                hasStale = true
                reasons.add(
                    String.format(
                        Locale.US,
                        "Timestamp quote %s di masa depan/tidak valid (%.0f dtk) — cek jam/feed.",
                        quote.source.shortLabel,
                        quoteAgeSec
                    )
                )
            } else if (quoteAgeSec > maxQuoteAgeSec) {
                hasStale = true
                reasons.add(
                    String.format(
                        Locale.US,
                        "Timestamp quote %s basi/beku (%.0f dtk > %.0f dtk).",
                        quote.source.shortLabel,
                        quoteAgeSec,
                        maxQuoteAgeSec
                    )
                )
            }
        }

        // 10. Source switch stabilization cooldown
        val switched = !sourceSwitchedNote.isNullOrBlank()
        if (sourceSwitchBlocked && switched) {
            reasons.add(sourceSwitchedNote)
        }

        return DataQualityReport(
            isUsable = reasons.isEmpty(),
            blockingReasons = reasons,
            hasStaleCandles = hasStale,
            hasSpikeBar = hasSpike,
            hasIntradayGap = hasGap,
            hasDuplicateBars = hasDup,
            hasSourceMismatch = hasMismatch,
            sourceSwitched = switched,
            quoteAgeSec = quoteAgeSec,
            clockDriftMs = ntpDriftMs,
            hasClockSync = hasClockSync
        )
    }

    /**
     * Hard Global Safety Gate applied to ALL confluence push/voice alerts (including companion-only).
     * Eliminates false-alarm signals during NFP/CPI news spikes, rollover, weekend, cooldown,
     * narrow-SL noise, optional NY Open whipsaw window, bad data quality, clock drift, or wide spreads.
     */
    fun evaluateGlobalAlertSafety(
        session: MarketSession,
        minutesToHighImpactNews: Double?,
        spreadPrice: Double,
        atrM5: Double,
        systemState: SystemState,
        stressTier: StressTier,
        refEntryPrice: Double? = null,
        refStopLoss: Double? = null,
        minSlPct: Double = 0.0,
        onlyPrimeSessions: Boolean = false,
        epochMs: Long? = null,
        blockNyOpenWhipsaw: Boolean = false,
        staleTickSec: Double = 0.0,
        maxStaleSec: Double = ZfCoreEngine.MAX_STALE_TICK_SEC,
        quoteMissing: Boolean = false,
        blockFridayPreClose: Boolean = true,
        atrRef: Double? = null,
        calendarStatus: CalendarStatus = CalendarStatus.FRESH,
        ntpDriftMs: Long = 0L,
        hasClockSync: Boolean = true,
        basisAnomalySkipped: Boolean = false,
        dataQualityReasons: List<String> = emptyList()
    ): GlobalSafetyCheck {
        val slPct = if (
            minSlPct > 0.0 &&
            refEntryPrice != null && refStopLoss != null &&
            refEntryPrice.isFinite() && refStopLoss.isFinite() &&
            refEntryPrice > 0.0
        ) {
            (abs(refEntryPrice - refStopLoss) / refEntryPrice) * 100.0
        } else null
        val effectiveMinSlPct = if (
            minSlPct > 0.0 &&
            atrRef != null && atrRef.isFinite() && atrRef > 0.25 &&
            refEntryPrice != null && refEntryPrice.isFinite() && refEntryPrice > 0.0
        ) {
            min(minSlPct, ((atrRef * 1.40) / refEntryPrice) * 100.0)
        } else minSlPct

        val inNyWhipsaw = blockNyOpenWhipsaw && epochMs != null && MarketSessionClock.isNyOpenWhipsawWindow(epochMs)
        val inFridayPreClose = blockFridayPreClose && epochMs != null && MarketSessionClock.isFridayPreClose(epochMs)
        val safeMaxStale = maxStaleSec.coerceAtLeast(1.0)

        return when {
            quoteMissing ->
                GlobalSafetyCheck(false, "Feed harga offline/kosong — alert baru ditahan (fail-closed).")
            !staleTickSec.isFinite() || staleTickSec < -5.0 || staleTickSec > safeMaxStale ->
                GlobalSafetyCheck(false, if (!staleTickSec.isFinite()) "Umur tick tidak valid — alert baru ditahan." else if (staleTickSec < -5.0) String.format(Locale.US, "Timestamp tick di masa depan (%.0f dtk) — alert baru ditahan.", staleTickSec) else String.format(Locale.US, "Feed harga basi (%.0f dtk > %.0f dtk) — alert baru ditahan.", staleTickSec, safeMaxStale))
            dataQualityReasons.isNotEmpty() ->
                GlobalSafetyCheck(false, "Data tidak layak: ${dataQualityReasons.first()}")
            basisAnomalySkipped ->
                GlobalSafetyCheck(false, "Basis spot vs OHLCV anomali — alert baru ditahan.")
            !hasClockSync ->
                GlobalSafetyCheck(false, "Jam perangkat belum tersinkron server (HTTP Date) — alert baru ditahan.")
            abs(ntpDriftMs) > ZfCoreEngine.MAX_HTTP_CLOCK_DRIFT_MS ->
                GlobalSafetyCheck(false, "Jam perangkat meleset ${ntpDriftMs} ms (> ${ZfCoreEngine.MAX_HTTP_CLOCK_DRIFT_MS} ms) — alert baru ditahan.")
            session == MarketSession.WEEKEND_STANDBY ->
                GlobalSafetyCheck(false, "Pasar tutup akhir pekan (Standby 24/5).")
            inFridayPreClose ->
                GlobalSafetyCheck(false, "Menjelang tutup akhir pekan (Jumat <60 mnt) — alert baru ditahan agar bebas gap Minggu.")
            session == MarketSession.ROLLOVER_BLACKOUT ->
                GlobalSafetyCheck(false, "Jam Rollover Blackout — alert ditahan agar bebas spread ekstrem.")
            systemState == SystemState.COOLDOWN || systemState == SystemState.HALTED_LOCK ->
                GlobalSafetyCheck(false, "Proteksi ${systemState.label} aktif — alert baru dibekukan.")
            stressTier == StressTier.FRACTURE ->
                GlobalSafetyCheck(false, "Stres pasar ekstrem (Fracture ≥ P95) — alert dibekukan.")
            minutesToHighImpactNews != null && (!minutesToHighImpactNews.isFinite() || minutesToHighImpactNews in -NEWS_WINDOW_AFTER_MIN..NEWS_WINDOW_BEFORE_MIN) ->
                GlobalSafetyCheck(false, if (minutesToHighImpactNews.isFinite()) String.format(Locale.US, "Berita USD High-Impact (%.0f mnt) — alert ditahan!", minutesToHighImpactNews) else "TIDAK DIKETAHUI: waktu berita USD tidak valid — alert ditahan!")
            calendarStatus != CalendarStatus.FRESH ->
                GlobalSafetyCheck(false, "TIDAK DIKETAHUI: kalender berita ${calendarStatus.label} (>6 jam / kosong / ganti minggu) — alert ditahan!")
            !spreadPrice.isFinite() || spreadPrice < 0.0 ->
                GlobalSafetyCheck(false, "Data spread tidak valid — alert ditahan.")
            !atrM5.isFinite() || atrM5 < 0.0 ->
                GlobalSafetyCheck(false, "Data ATR_M5 tidak valid — alert ditahan.")
            atrM5 > 0.25 && spreadPrice > ZfCoreEngine.MAX_SPREAD_ATR_RATIO * atrM5 ->
                GlobalSafetyCheck(false, String.format(Locale.US, "Spread melebar (%.0f%% ATR_M5) — alert ditahan.", (spreadPrice / atrM5) * 100.0))
            atrM5 <= 0.25 && spreadPrice > 1.50 ->
                GlobalSafetyCheck(false, String.format(Locale.US, "Spread ekstrem ($%.2f) saat pasar datar/ATR rendah — alert ditahan.", spreadPrice))
            inNyWhipsaw ->
                GlobalSafetyCheck(false, "Guard Whipsaw NY (08:15–08:50 & 09:20–09:45 ET) aktif — alert ditahan saat rilis makro/COMEX open.")
            onlyPrimeSessions && !MarketSessionClock.isPrimeTradingSession(session) ->
                GlobalSafetyCheck(false, "Filter sesi aktif (${session.label}) — tunggu sesi utama London / Overlap / NY.")
            slPct != null && slPct < effectiveMinSlPct ->
                GlobalSafetyCheck(false, String.format(Locale.US, "SL terlalu sempit (%.2f%% < %.2f%%) — rawan tersapu noise M15!", slPct, effectiveMinSlPct))
            else -> GlobalSafetyCheck(true, null)
        }
    }
}
