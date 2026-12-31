package com.example.core

import java.util.Locale
import kotlin.math.abs

data class AutoResolveOutcome(
    val signalKey: String,
    val newStatus: SignalStatus,
    val realizedR: Double,
    val reason: String,
    val crossedOneR: Boolean = false
)

/**
 * Pure Kotlin automatic signal outcome resolver using realistic Bid (BUY) / Ask (SELL) prices
 * plus closed M15 candle high/low catch-up when the app returns from background or offline gaps.
 * Conservative rule: if both SL and TP1 are touched in the same catch-up candle, SL triggers first.
 */
object SignalAutoResolver {

    private const val M15_BAR_MS = 15L * 60_000L

    fun evaluateSignal(
        signal: TradingSignal,
        quote: LiveQuote?,
        candlesM15AfterSignal: List<Candle>,
        nowMs: Long,
        alreadyMovedToBe: Boolean,
        costPerOzUsd: Double = 0.0,
        maxStaleSec: Double = ZfCoreEngine.MAX_STALE_TICK_SEC
    ): AutoResolveOutcome? {
        if (signal.status != SignalStatus.ACTIVE && signal.status != SignalStatus.EXECUTED) {
            return null
        }

        val isBuy = signal.direction == SignalDirection.BUY
        if (!signal.entryPrice.isFinite() || !signal.stopLoss.isFinite() || !signal.tp1Price.isFinite() ||
            signal.entryPrice <= 0.0 || signal.stopLoss <= 0.0 || signal.tp1Price <= 0.0
        ) {
            return null
        }
        val slDist = abs(signal.entryPrice - signal.stopLoss)
        if (!slDist.isFinite() || slDist < 0.25) return null

        // Always replay candles from original SL so alreadyMovedToBe NEVER retroactively causes false BE before +1R.
        var movedToBe = false
        var activeSl = signal.stopLoss
        val oneRPrice = if (isBuy) signal.entryPrice + slDist else signal.entryPrice - slDist

        val spreadRef = signal.spreadAtSignal.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        val effectiveCostUsd = costPerOzUsd.takeIf { it.isFinite() }?.coerceAtLeast(spreadRef) ?: spreadRef
        val costR = (effectiveCostUsd / slDist).coerceAtLeast(0.0)
        val signalCostR = (spreadRef / slDist).coerceAtLeast(0.0)
        val excessCostR = (costR - signalCostR).coerceAtLeast(0.0)
        val safeNetRr = signal.netRr.takeIf { it.isFinite() } ?: return null
        val winNetR = safeNetRr - excessCostR

        // 1. Check caller-supplied closed M15 candles including the signal-opening bar (prevents missed SL/TP if app died).
        for (bar in candlesM15AfterSignal) {
            val barCloseMs = bar.timestampMs + M15_BAR_MS
            if (barCloseMs <= signal.timestampMs) continue
            val isOpeningBar = bar.timestampMs < signal.timestampMs && signal.timestampMs < barCloseMs
            val openingNote = if (isOpeningBar) " [termasuk bar pembukaan sinyal, SL didahulukan]" else ""
            // Symmetric mid-basis candle check: full spread/slippage/commission is already deducted once via costR
            val exitHigh = bar.high
            val exitLow = bar.low
            if (!exitHigh.isFinite() || !exitLow.isFinite() || !bar.close.isFinite() || exitLow <= 0.0 || exitHigh < exitLow) {
                continue
            }
            val hitSl = if (isBuy) exitLow <= activeSl else exitHigh >= activeSl
            val hitTp = if (isBuy) exitHigh >= signal.tp1Price else exitLow <= signal.tp1Price
            if (hitSl) {
                return if (movedToBe) {
                    val beNetR = -costR
                    AutoResolveOutcome(
                        signalKey = signal.idempotencyKey,
                        newStatus = SignalStatus.BREAKEVEN,
                        realizedR = beNetR,
                        reason = String.format(Locale.US, "Otomatis BE (%+.2fR net biaya) setelah harga sempat mencapai +1.0R%s.", beNetR, openingNote),
                        crossedOneR = true
                    )
                } else {
                    val lossNetR = -(1.0 + costR)
                    AutoResolveOutcome(
                        signalKey = signal.idempotencyKey,
                        newStatus = SignalStatus.LOSS,
                        realizedR = lossNetR,
                        reason = String.format(Locale.US, "Otomatis LOSS (%+.2fR net biaya): SL tersentuh pada candle M15%s.", lossNetR, openingNote),
                        crossedOneR = false
                    )
                }
            }
            if (hitTp) {
                return AutoResolveOutcome(
                    signalKey = signal.idempotencyKey,
                    newStatus = SignalStatus.WIN,
                    realizedR = winNetR,
                    reason = "Otomatis WIN (+${String.format(Locale.US, "%.2f", winNetR)}R): TP1 tersentuh$openingNote.",
                    crossedOneR = true
                )
            }
            if (!movedToBe) {
                val hitOneR = if (isBuy) exitHigh >= oneRPrice else exitLow <= oneRPrice
                if (hitOneR) {
                    movedToBe = true
                    activeSl = signal.entryPrice
                }
            }
        }

        // Preserve BE armed earlier by a live tick (between closed candles) for live-tick / time-stop evaluation.
        if (!movedToBe && alreadyMovedToBe) {
            movedToBe = true
            activeSl = signal.entryPrice
        }

        // 2. Check fresh live Bid (BUY) / Ask (SELL) tick (skip stale, missing-timestamp, or future-skewed quotes)
        val maxStaleMs = (maxStaleSec.takeIf { it.isFinite() && it > 0.0 } ?: 20.0) * 1000.0
        val receivedAgeMs = if (quote != null && quote.receivedAtMs > 0L) nowMs - quote.receivedAtMs else Long.MAX_VALUE
        val serverAgeMs = if (quote != null && quote.hasServerTimestamp && quote.quoteTimestampMs > 0L) {
            nowMs - quote.quoteTimestampMs
        } else 0L
        val isQuoteFresh = quote != null &&
            quote.receivedAtMs > 0L &&
            receivedAgeMs >= -5_000L &&
            receivedAgeMs <= maxStaleMs.toLong() &&
            (!quote.hasServerTimestamp || (quote.quoteTimestampMs > 0L && serverAgeMs >= -5_000L && serverAgeMs <= maxStaleMs.toLong()))
        if (quote != null && isQuoteFresh) {
            val exitPrice = if (isBuy) quote.bid else quote.ask
            if (exitPrice.isFinite() && exitPrice > 0.0) {
            val hitSl = if (isBuy) exitPrice <= activeSl else exitPrice >= activeSl
            val hitTp = if (isBuy) exitPrice >= signal.tp1Price else exitPrice <= signal.tp1Price
            if (hitSl) {
                return if (movedToBe) {
                    val beNetR = -costR
                    AutoResolveOutcome(
                        signalKey = signal.idempotencyKey,
                        newStatus = SignalStatus.BREAKEVEN,
                        realizedR = beNetR,
                        reason = String.format(Locale.US, "Otomatis BE (%+.2fR net biaya): harga exit %.2f kembali ke entry %.2f.", beNetR, exitPrice, signal.entryPrice),
                        crossedOneR = true
                    )
                } else {
                    val lossNetR = -(1.0 + costR)
                    AutoResolveOutcome(
                        signalKey = signal.idempotencyKey,
                        newStatus = SignalStatus.LOSS,
                        realizedR = lossNetR,
                        reason = String.format(Locale.US, "Otomatis LOSS (%+.2fR net biaya): harga exit %.2f menyentuh SL %.2f.", lossNetR, exitPrice, signal.stopLoss),
                        crossedOneR = false
                    )
                }
            }
            if (hitTp) {
                return AutoResolveOutcome(
                    signalKey = signal.idempotencyKey,
                    newStatus = SignalStatus.WIN,
                    realizedR = winNetR,
                    reason = String.format(Locale.US, "Otomatis WIN (+%.2fR): harga exit %.2f mencapai TP1 %.2f.", winNetR, exitPrice, signal.tp1Price),
                    crossedOneR = true
                )
            }
            if (!movedToBe) {
                val hitOneR = if (isBuy) exitPrice >= oneRPrice else exitPrice <= oneRPrice
                if (hitOneR) {
                    movedToBe = true
                }
            }
            }
        }

        // 3. Time-stop expiration check (net of spread/slippage/commission cost)
        val timeStopMs = signal.playbook.timeStopBars.coerceAtLeast(4) * M15_BAR_MS
        if (!MarketSessionClock.isWeekendClosed(nowMs) && nowMs >= signal.timestampMs + timeStopMs) {
            val liveExit = quote?.takeIf { isQuoteFresh }?.let { if (isBuy) it.bid else it.ask }
            val exitRef = if (liveExit != null && liveExit.isFinite() && liveExit > 0.0) {
                liveExit
            } else {
                candlesM15AfterSignal
                    .lastOrNull { it.timestampMs >= signal.timestampMs && it.close.isFinite() && it.close > 0.0 }
                    ?.close ?: signal.entryPrice
            }
            val rawR = (if (isBuy) exitRef - signal.entryPrice else signal.entryPrice - exitRef) / slDist
            val netR = rawR - costR
            return AutoResolveOutcome(
                signalKey = signal.idempotencyKey,
                newStatus = SignalStatus.TIME_STOP,
                realizedR = netR,
                reason = String.format(Locale.US, "Otomatis TIME-STOP (%+.2fR net biaya) setelah %d bar M15.", netR, signal.playbook.timeStopBars),
                crossedOneR = movedToBe
            )
        }

        // Signal still open — report if it newly crossed +1.0R so caller can persist BE protection
        if (movedToBe && !alreadyMovedToBe) {
            return AutoResolveOutcome(
                signalKey = signal.idempotencyKey,
                newStatus = signal.status,
                realizedR = 0.0,
                reason = "BE_ARMED",
                crossedOneR = true
            )
        }
        return null
    }
}