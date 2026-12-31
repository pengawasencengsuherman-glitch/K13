package com.example.core

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class DeskVote(val label: String) {
    BUY("BUY"),
    SELL("SELL"),
    CONFLICT("KONFLIK"),
    NEUTRAL("NETRAL"),
    VETO("VETO"),
    CLEAR("AMAN")
}

@Immutable
data class CommitteeSeat(
    val id: String,
    val title: String,
    val enginesLabel: String,
    val vote: DeskVote,
    val buyCount: Int,
    val sellCount: Int,
    val rationale: String
)

@Immutable
data class CommitteeVerdict(
    val overallVote: DeskVote,
    val headline: String,
    val seats: List<CommitteeSeat>,
    val evidenceStamp: String
)

@Immutable
data class BacktestHypothesisRecord(
    val id: String,
    val timestampMs: Long,
    val barsTested: Int,
    val spreadUsd: Double,
    val slippageUsd: Double,
    val commissionPerOzUsd: Double,
    val isNetR: Double,
    val oosNetR: Double,
    val oosWinRatePct: Double,
    val oosProfitFactor: Double,
    val oosMaxDdR: Double,
    val costDragPerTradeR: Double,
    val sourceTag: String,
    val basisAnomalySkipped: Boolean = false
)

/**
 * XAUUSD-focused Desk Committee grounded solely on the new orthogonal, V2 H1, and V3 H1 engines.
 * 100% deterministic Kotlin, zero server/API required.
 */
object XauCommittee {

    private val SEQ_TREND_IDS = setOf(
        BocpdHawkesEngine.ENGINE_ID,
        CusumSprtEngine.ENGINE_ID,
        TheilSenEngine.ENGINE_ID
    )
    private val FRACTAL_SPEC_IDS = setOf(
        DfaOuEngine.ENGINE_ID,
        VarianceRatioEngine.ENGINE_ID,
        GoertzelCycleEngine.ENGINE_ID,
        PermEntropyEngine.ENGINE_ID
    )
    private val STATE_MICRO_IDS = setOf(
        HmmFilterEngine.ENGINE_ID,
        MarkovChainEngine.ENGINE_ID,
        EvtGpdEngine.ENGINE_ID,
        VpinKyleEngine.ENGINE_ID
    )

    fun buildEvidenceStamp(snapshot: EngineSnapshot): String {
        val quote = snapshot.quote
        val feedLabel = quote?.source?.shortLabel ?: "OFFLINE"
        val ageText = if (quote != null) String.format(Locale.US, "%.0fs", snapshot.staleTickSec.coerceAtLeast(0.0)) else "—"
        val spreadText = if (quote != null) String.format(Locale.US, "$%.2f", quote.spreadPrice) else "—"
        val basisText = String.format(Locale.US, "%+.1f", snapshot.basisOffsetUsd)
        val safetyText = if (snapshot.globalSafety.isSafeForConfluenceAlert) "LOLOS" else "DITAHAN"
        val chk = snapshot.vaultChecksum.ifBlank { "-" }.take(8)
        return "BUKTI XAUUSD · $feedLabel (umur $ageText) · Spd $spreadText · M15 ${snapshot.candlesM15.size} / H1 ${snapshot.candlesH1.size} · Basis $basisText · Gate $safetyText · Vault#$chk"
    }

    fun evaluate(snapshot: EngineSnapshot): CommitteeVerdict {
        val v2StructActive = snapshot.orthogonalV2Signals.filter {
            it.isActionable && (it.engineName == OrthogonalQuantEngines.NAME_STRAT_X || it.engineName == OrthogonalQuantEngines.NAME_PULSE_V)
        }
        val v2StatActive = snapshot.orthogonalV2Signals.filter {
            it.isActionable && it.engineName == OrthogonalQuantEngines.NAME_ENTROPY_K
        }
        val v2ChronoActive = snapshot.orthogonalV2Signals.filter {
            it.isActionable && it.engineName == OrthogonalQuantEngines.NAME_CHRONO_F
        }
        val v3Active = snapshot.academicV3Signals.filter { it.isActionable }

        val seqTrendVotes = buildList {
            snapshot.tournamentSignals
                .filter { it.isActionable && it.engineId in SEQ_TREND_IDS }
                .forEach { add(it.direction.name) }
            v2StructActive.forEach { add(it.direction.name) }
        }
        val fractalSpecVotes = buildList {
            snapshot.tournamentSignals
                .filter { it.isActionable && it.engineId in FRACTAL_SPEC_IDS }
                .forEach { add(it.direction.name) }
            v2StatActive.forEach { add(it.direction.name) }
            v3Active.forEach { add(it.direction.name) }
        }
        val stateMicroVotes = buildList {
            snapshot.tournamentSignals
                .filter { it.isActionable && it.engineId in STATE_MICRO_IDS }
                .forEach { add(it.direction.name) }
            v2ChronoActive.forEach { add(it.direction.name) }
        }

        val seqSeat = buildDirectionalSeat(
            id = "SEQ_TREND",
            title = "Desk Sekuensial & Tren",
            enginesLabel = buildString {
                append("BOCPD-H · CUSUM-SPRT · THEIL-S")
                if (v2StructActive.isNotEmpty()) append(" + H1 V2")
            },
            votes = seqTrendVotes
        )
        val statSeat = buildDirectionalSeat(
            id = "FRACTAL_SPEC",
            title = "Desk Fraktal & Spektral",
            enginesLabel = buildString {
                append("DFA-OU · VAR-VR · GOERTZEL-P · PERM-E")
                if (v2StatActive.isNotEmpty()) append(" + V2")
                if (v3Active.isNotEmpty()) append(" + V3")
            },
            votes = fractalSpecVotes
        )
        val microSeat = buildDirectionalSeat(
            id = "STATE_MICRO",
            title = "Desk State & Mikrostruktur",
            enginesLabel = buildString {
                append("HMM-3 · MARKOV-T · EVT-GPD · VPIN-K")
                if (v2ChronoActive.isNotEmpty()) append(" + H1 V2")
            },
            votes = stateMicroVotes
        )

        val riskBlocked = !snapshot.globalSafety.isSafeForConfluenceAlert
        val riskSeat = CommitteeSeat(
            id = "RISK",
            title = "Risk Officer (Veto)",
            enginesLabel = "Spread · Berita USD · Stres · Cooldown",
            vote = if (riskBlocked) DeskVote.VETO else DeskVote.CLEAR,
            buyCount = 0,
            sellCount = 0,
            rationale = if (riskBlocked) {
                snapshot.globalSafety.blockingReason ?: "Filter risiko global menahan entry baru."
            } else {
                String.format(Locale.US, "Aman · Sesi %s · Stres %s (S_raw %.2f).", snapshot.session.label, snapshot.stress.tier.name, snapshot.stress.sRaw)
            }
        )

        val directionalSeats = listOf(seqSeat, statSeat, microSeat)
        val buySeats = directionalSeats.count { it.vote == DeskVote.BUY }
        val sellSeats = directionalSeats.count { it.vote == DeskVote.SELL }
        val conflictSeats = directionalSeats.count { it.vote == DeskVote.CONFLICT }

        val (overall, headline) = when {
            riskBlocked -> DeskVote.VETO to "VETO RISIKO: ${snapshot.globalSafety.blockingReason ?: "Entry baru ditahan."}"
            conflictSeats > 0 || (buySeats > 0 && sellSeats > 0) ->
                DeskVote.CONFLICT to "KONFLIK DESK: suara antar kursi XAUUSD berlawanan — tunggu sepakat."
            buySeats >= 2 && sellSeats == 0 ->
                DeskVote.BUY to "KOMITE BUY ($buySeats/3 desk ortogonal sepakat, Risk AMAN)."
            sellSeats >= 2 && buySeats == 0 ->
                DeskVote.SELL to "KOMITE SELL ($sellSeats/3 desk ortogonal sepakat, Risk AMAN)."
            buySeats == 1 && sellSeats == 0 ->
                DeskVote.NEUTRAL to "BIAS BUY AWAL (1/3 desk ortogonal) — tunggu konfirmasi desk lain."
            sellSeats == 1 && buySeats == 0 ->
                DeskVote.NEUTRAL to "BIAS SELL AWAL (1/3 desk ortogonal) — tunggu konfirmasi desk lain."
            else ->
                DeskVote.NEUTRAL to "NETRAL: belum ada kursi desk ortogonal XAUUSD yang aktif memberi arah."
        }

        return CommitteeVerdict(
            overallVote = overall,
            headline = headline,
            seats = listOf(seqSeat, statSeat, microSeat, riskSeat),
            evidenceStamp = buildEvidenceStamp(snapshot)
        )
    }

    private fun buildDirectionalSeat(
        id: String,
        title: String,
        enginesLabel: String,
        votes: List<String>
    ): CommitteeSeat {
        val buys = votes.count { it == "BUY" }
        val sells = votes.count { it == "SELL" }
        val vote = when {
            buys >= 3 && sells <= 1 -> DeskVote.BUY
            sells >= 3 && buys <= 1 -> DeskVote.SELL
            buys > 0 && sells > 0 -> DeskVote.CONFLICT
            buys > 0 -> DeskVote.BUY
            sells > 0 -> DeskVote.SELL
            else -> DeskVote.NEUTRAL
        }
        val rationale = when {
            vote == DeskVote.CONFLICT -> "$buys BUY vs $sells SELL dalam satu desk."
            vote == DeskVote.BUY && sells > 0 -> "$buys mesin sepakat BUY ($sells berbeda arah)."
            vote == DeskVote.SELL && buys > 0 -> "$sells mesin sepakat SELL ($buys berbeda arah)."
            vote == DeskVote.BUY -> "$buys mesin sepakat BUY."
            vote == DeskVote.SELL -> "$sells mesin sepakat SELL."
            else -> "Belum ada sinyal aktif pada desk ini."
        }
        return CommitteeSeat(
            id = id,
            title = title,
            enginesLabel = enginesLabel,
            vote = vote,
            buyCount = buys,
            sellCount = sells,
            rationale = rationale
        )
    }

    fun isClosedM15BarRegime(
        snapshot: EngineSnapshot,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val lastBar = snapshot.candlesM15.lastOrNull() ?: return false
        return snapshot.candlesM15.size >= 20 && (nowMs - lastBar.timestampMs) >= 15L * 60_000L
    }

    fun buildHakimVotes(snapshot: EngineSnapshot): List<HakimEngineVote> = buildList {
        snapshot.tournamentSignals
            .filter { it.isActionable && it.gateReason != "WARMUP" && it.gateReason != "STANDBY" }
            .forEach { sig ->
                val d = when (sig.direction) {
                    ApexDirection.BUY -> SignalDirection.BUY
                    ApexDirection.SELL -> SignalDirection.SELL
                    ApexDirection.NEUTRAL -> null
                } ?: return@forEach
                add(
                    HakimEngineVote(
                        engineName = sig.engineName,
                        family = DualEngineConfluence.familyFor(sig.engineId),
                        direction = d,
                        score = sig.convictionPct
                    )
                )
            }
    }
}

object HypothesisRegistryCodec {
    const val MAX_RECORDS = 10

    fun encode(records: List<BacktestHypothesisRecord>): String {
        val arr = JSONArray()
        records.take(MAX_RECORDS).forEach { r ->
            if (!r.isNetR.isFinite() || !r.oosNetR.isFinite() || !r.oosWinRatePct.isFinite() ||
                !r.oosProfitFactor.isFinite() || !r.oosMaxDdR.isFinite() || !r.costDragPerTradeR.isFinite()
            ) return@forEach
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("ts", r.timestampMs)
                    .put("bars", r.barsTested)
                    .put("spread", r.spreadUsd)
                    .put("slippage", r.slippageUsd)
                    .put("comm", r.commissionPerOzUsd)
                    .put("isR", r.isNetR)
                    .put("oosR", r.oosNetR)
                    .put("oosWr", r.oosWinRatePct)
                    .put("oosPf", r.oosProfitFactor)
                    .put("oosDd", r.oosMaxDdR)
                    .put("costR", r.costDragPerTradeR)
                    .put("src", r.sourceTag.take(32))
                    .put("anom", r.basisAnomalySkipped)
            )
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<BacktestHypothesisRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<BacktestHypothesisRecord>(minOf(arr.length(), MAX_RECORDS))
            for (i in 0 until minOf(arr.length(), MAX_RECORDS)) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val ts = o.optLong("ts", -1L)
                val bars = o.optInt("bars", 0)
                val spread = o.optDouble("spread", Double.NaN)
                val slippage = o.optDouble("slippage", Double.NaN)
                val comm = o.optDouble("comm", Double.NaN)
                val isR = o.optDouble("isR", Double.NaN)
                val oosR = o.optDouble("oosR", Double.NaN)
                val oosWr = o.optDouble("oosWr", Double.NaN)
                val oosPf = o.optDouble("oosPf", Double.NaN)
                val oosDd = o.optDouble("oosDd", Double.NaN)
                val costR = o.optDouble("costR", Double.NaN)
                if (id.isBlank() || ts <= 0L || bars < 0 ||
                    !spread.isFinite() || !slippage.isFinite() || !comm.isFinite() ||
                    !isR.isFinite() || !oosR.isFinite() || !oosWr.isFinite() ||
                    !oosPf.isFinite() || !oosDd.isFinite() || !costR.isFinite()
                ) continue
                out.add(
                    BacktestHypothesisRecord(
                        id = id.take(40),
                        timestampMs = ts,
                        barsTested = bars,
                        spreadUsd = spread.coerceIn(0.0, 20.0),
                        slippageUsd = slippage.coerceIn(0.0, 20.0),
                        commissionPerOzUsd = comm.coerceIn(0.0, 20.0),
                        isNetR = isR.coerceIn(-10_000.0, 10_000.0),
                        oosNetR = oosR.coerceIn(-10_000.0, 10_000.0),
                        oosWinRatePct = oosWr.coerceIn(0.0, 100.0),
                        oosProfitFactor = oosPf.coerceIn(0.0, 99.99),
                        oosMaxDdR = oosDd.coerceIn(0.0, 10_000.0),
                        costDragPerTradeR = costR.coerceIn(0.0, 5.0),
                        sourceTag = o.optString("src", "GC=F").take(32),
                        basisAnomalySkipped = o.optBoolean("anom", false)
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }
}
