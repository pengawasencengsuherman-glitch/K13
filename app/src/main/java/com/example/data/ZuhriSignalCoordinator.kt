package com.example.data

import com.example.BuildConfig
import com.example.core.ApexDirection
import com.example.core.BasisCalibrator
import com.example.core.ChallengerSignal
import com.example.core.DualEngineComparison
import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.PlaybookType
import com.example.core.ShadowPositionRecord
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.SmtDivergenceState
import com.example.core.TradingSignal
import java.util.Locale

/**
 * Pure signal-assembly, confluence formatting, and shadow-summary helpers extracted from
 * [ZuhriRepository.recomputeEngineState]. Zero IO, locks, or side effects.
 */
internal object ZuhriSignalCoordinator {

    data class V2LiveNotificationText(
        val title: String,
        val body: String,
        val extra: String
    )

    data class ConfluenceAuditLog(
        val title: String,
        val detail: String
    )

    fun hasOpposingDirection(
        v2LivePlan: BasisCalibrator.CoreV2Plan?,
        tournamentSignals: List<ChallengerSignal>
    ): Boolean {
        val oppDir = v2LivePlan?.let {
            if (it.direction == SignalDirection.BUY) ApexDirection.SELL else ApexDirection.BUY
        } ?: return false
        return tournamentSignals.any { it.isActionable && it.direction == oppDir }
    }

    fun buildV2LiveTradingSignal(
        v2Key: String,
        v2BarCloseMs: Long,
        v2LivePlan: BasisCalibrator.CoreV2Plan,
        atrM15: Double,
        effectiveSpread: Double,
        sRaw: Double,
        sNorm: Double,
        activeRegime: MarketRegime,
        session: MarketSession,
        freshSmt: SmtDivergenceState
    ): TradingSignal {
        val v2Rationale = String.format(
            Locale.US,
            "[V2 H1 LIVE] Inti %s (%d/4) · Risiko %.2f%% · Tutup pra-Jumat · %s",
            v2LivePlan.coreTag,
            v2LivePlan.activeEngines.size,
            v2LivePlan.riskPctUsed,
            v2LivePlan.lead.readout
        )
        return TradingSignal(
            idempotencyKey = v2Key,
            timestampMs = v2BarCloseMs,
            expiresAtMs = v2BarCloseMs + 6L * 3_600_000L,
            playbook = PlaybookType.A_TREND,
            direction = v2LivePlan.direction,
            entryPrice = v2LivePlan.entryPrice,
            stopLoss = v2LivePlan.stopLoss,
            tp1Price = v2LivePlan.tp1Price,
            tp2Price = v2LivePlan.tp2Price,
            netRr = v2LivePlan.netRr,
            grossRr = v2LivePlan.grossRr,
            suggestedLots = v2LivePlan.safeLots ?: 0.0,
            riskPctUsed = v2LivePlan.riskPctUsed,
            atrM15 = atrM15,
            spreadAtSignal = effectiveSpread,
            sRawAtSignal = sRaw,
            sNormAtSignal = sNorm,
            regime = activeRegime,
            session = session,
            htfBias = "H1-V2",
            smtState = freshSmt,
            status = SignalStatus.ACTIVE,
            rationale = v2Rationale
        )
    }

    fun buildV2LiveNotificationText(
        v2LivePlan: BasisCalibrator.CoreV2Plan,
        offset: Double,
        isPaxgFailover: Boolean = false,
        isEstimatedSpread: Boolean = false
    ): V2LiveNotificationText {
        val safeOffset = if (offset.isFinite()) offset else 0.0
        val proxyTag = buildString {
            if (isPaxgFailover) append(" [PAXG 0.85×]")
            if (isEstimatedSpread) append(" [EST. SPREAD]")
        }
        val title = "[V2 H1 LIVE] Inti ${v2LivePlan.coreTag} ${v2LivePlan.direction.label} · XAUUSD$proxyTag"
        val lotTxt = v2LivePlan.safeLots?.let { String.format(Locale.US, "%.2f", it) } ?: "—"
        val body = String.format(
            Locale.US,
            "%d/4 inti H1 searah | Entry %.2f · SL %.2f · TP1 %.2f · Net %.2fR",
            v2LivePlan.activeEngines.size,
            v2LivePlan.entryPrice + safeOffset,
            v2LivePlan.stopLoss + safeOffset,
            v2LivePlan.tp1Price + safeOffset,
            v2LivePlan.netRr
        )
        val proxyNote = when {
            isPaxgFailover && isEstimatedSpread -> "\n⚠ Data proxy PAXG (haircut 0.85×) & spread estimasi — cek harga/spread riil di MT5."
            isPaxgFailover -> "\n⚠ Data proxy PAXG (haircut 0.85×) — cek selisih harga vs MT5 sebelum eksekusi."
            isEstimatedSpread -> "\n⚠ Spread estimasi (Gold-API) — cek spread riil broker di MT5 sebelum eksekusi."
            else -> ""
        }
        val extra = String.format(
            Locale.US,
            "Lot Aman: %s (risiko %.2f%%) · Tutup pra-Jumat.",
            lotTxt,
            v2LivePlan.riskPctUsed
        ) + proxyNote
        return V2LiveNotificationText(title = title, body = body, extra = extra)
    }

    fun buildConfluenceAuditLog(
        confluence: DualEngineComparison,
        activeRegime: MarketRegime,
        effectiveSpread: Double,
        atrM15: Double
    ): ConfluenceAuditLog {
        val title = when {
            confluence.isUndecaConfluence -> "KONFLUENSI 11/11 · ${confluence.direction?.label}"
            confluence.isDecaConfluence -> "KONFLUENSI 10/${confluence.totalEngines} · ${confluence.direction?.label}"
            confluence.isNonaConfluence -> "KONFLUENSI 9/${confluence.totalEngines} · ${confluence.direction?.label}"
            confluence.isOctaConfluence -> "KONFLUENSI 8/${confluence.totalEngines} · ${confluence.direction?.label}"
            confluence.isHeptaConfluence -> "KONFLUENSI 7/${confluence.totalEngines} · ${confluence.direction?.label}"
            confluence.isHexaConfluence -> "KONFLUENSI 6/${confluence.totalEngines} · ${confluence.direction?.label}"
            confluence.isPentaConfluence -> "KONFLUENSI 5/${confluence.totalEngines} · ${confluence.direction?.label}"
            confluence.isQuadConfluence -> "KONFLUENSI 4/${confluence.totalEngines} · ${confluence.direction?.label}"
            confluence.isTripleConfluence -> "KUAT 3/${confluence.totalEngines} · ${confluence.direction?.label}"
            else -> "SEARAH ${confluence.agreementCount}/${confluence.totalEngines} · ${confluence.direction?.label}"
        }
        val detail = confluence.summary + String.format(
            Locale.US,
            " [v%s | %s | spd $%.2f | ATR %.2f | %d/%d]",
            BuildConfig.VERSION_NAME,
            activeRegime.name,
            effectiveSpread,
            atrM15,
            confluence.agreementCount,
            confluence.totalEngines
        )
        return ConfluenceAuditLog(title = title, detail = detail)
    }

    fun collectConfluenceParticipants(
        refDir: SignalDirection,
        tournamentSignals: List<ChallengerSignal>
    ): Set<String> = tournamentSignals
        .filter { it.isActionable && it.direction.name == refDir.name }
        .map { it.engineId }
        .toSet()

    fun formatShadowSummary(
        shadowWins: Int,
        shadowLosses: Int,
        shadowNetR: Double,
        activeShadows: List<ShadowPositionRecord>
    ): String {
        val shadowTotal = shadowWins + shadowLosses
        val beCount = activeShadows.count { it.movedToBe }
        return when {
            shadowTotal == 0 && activeShadows.isNotEmpty() -> {
                val first = activeShadows.first()
                val beTag = if (first.movedToBe) " [BE]" else ""
                if (activeShadows.size == 1) {
                    "Aktif: ${first.dir.label}$beTag @ ${String.format(Locale.US, "%.2f", first.entry)}"
                } else {
                    "Aktif: ${activeShadows.size} posisi (${beCount} BE)"
                }
            }
            shadowTotal == 0 -> "Belum ada hasil shadow live (menunggu sinyal searah aman)."
            else -> {
                val wr = (shadowWins.toDouble() / shadowTotal) * 100.0
                val activeTag = when {
                    activeShadows.isEmpty() -> ""
                    beCount > 0 -> " · ${activeShadows.size} Aktif ($beCount BE)"
                    else -> " · ${activeShadows.size} Aktif"
                }
                String.format(Locale.US, "%dW/%dL (%.0f%% · %+.2fR)%s", shadowWins, shadowLosses, wr, shadowNetR, activeTag)
            }
        }
    }
}
