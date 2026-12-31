package com.example.core

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class OrthogonalHealthStatus(val label: String) {
    SELARAS("SELARAS"),
    INDEPENDEN("INDEPENDEN"),
    OUTLIER("OUTLIER"),
    DRIFT("DRIFT"),
    STANDBY("STANDBY")
}

@Immutable
data class EngineDeviationRow(
    val engineId: String,
    val engineName: String,
    val group: String,
    val familyTag: String,
    val direction: ApexDirection,
    val isActionable: Boolean,
    val signedVote: Double,
    val deviationFromConsensus: Double,
    val orthogonalIndexPct: Int,
    val entryPrice: Double,
    val stopLoss: Double,
    val riskUsd: Double,
    val netRr: Double,
    val slDistanceZ: Double,
    val rollingFlipCount: Int,
    val sampleBars: Int,
    val closedTrades: Int,
    val winRatePct: Double,
    val netR: Double,
    val weightMultiplier: Double,
    val status: OrthogonalHealthStatus,
    val statusReason: String
)

@Immutable
data class OrthogonalAutoAuditEvent(
    val key: String,
    val level: String,
    val title: String,
    val detail: String,
    val timestampMs: Long
)

@Immutable
data class OrthogonalDeviationSnapshot(
    val computedAtMs: Long = 0L,
    val totalEngines: Int = 0,
    val activeEngines: Int = 0,
    val buyCount: Int = 0,
    val sellCount: Int = 0,
    val neutralCount: Int = 0,
    val consensusBias: Double = 0.0,
    val fleetDispersion: Double = 0.0,
    val effectiveIndependentFamilies: Double = 0.0,
    val avgOrthogonalIndexPct: Int = 0,
    val outlierCount: Int = 0,
    val driftAlertCount: Int = 0,
    val stabilityScore: Int = 100,
    val regimeLabel: String = "SEPI SINYAL",
    val rows: List<EngineDeviationRow> = emptyList(),
    val recentAuditEvents: List<OrthogonalAutoAuditEvent> = emptyList()
)

data class DeviationEvaluationResult(
    val snapshot: OrthogonalDeviationSnapshot,
    val newAuditEvents: List<OrthogonalAutoAuditEvent>
)

private data class RawUnifiedEngine(
    val engineId: String,
    val engineName: String,
    val group: String,
    val familyTag: String,
    val familyKey: String,
    val direction: ApexDirection,
    val isActionable: Boolean,
    val conviction: Double,
    val entryPrice: Double,
    val stopLoss: Double,
    val riskUsd: Double,
    val netRr: Double,
    val closedTrades: Int,
    val winRatePct: Double,
    val netR: Double,
    val weightMultiplier: Double
)

private data class RollingVoteEntry(
    val barTsMs: Long,
    val vote: Double
)

/**
 * Real-time deep performance & orthogonal deviation tracker covering ALL 21 signal engines
 * (11 Orthogonal + 7 V2 H1 + 3 V3 H1) plus AURA-XAU Meta-Edge.
 * Computes causal rolling vote flips, pairwise orthogonality, MAD-standardized SL deviation,
 * Herfindahl effective independent families, and emits cooldown-gated automatic audit events.
 */
class OrthogonalDeviationTracker(
    private val maxHistoryBars: Int = 24,
    private val eventCooldownMs: Long = 15L * 60_000L,
    private val maxRecentEvents: Int = 12
) {
    private val historyByEngine = LinkedHashMap<String, ArrayDeque<RollingVoteEntry>>()
    private val lastEventAtMs = LinkedHashMap<String, Long>()
    private val recentEvents = ArrayDeque<OrthogonalAutoAuditEvent>()

    @Synchronized
    fun reset() {
        historyByEngine.clear()
        lastEventAtMs.clear()
        recentEvents.clear()
    }

    @Synchronized
    fun recordAndEvaluate(
        tournamentSignals: List<ChallengerSignal>,
        orthogonalV2Signals: List<OrthogonalEngineSignal>,
        academicV3Signals: List<AcademicEngineSignal>,
        metaEdge: AurumMetaSignal,
        soloStats: Map<String, EnginePerfStat> = emptyMap(),
        adaptiveMultipliers: Map<String, Double> = emptyMap(),
        barTimestampMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis()
    ): DeviationEvaluationResult {
        val unified = buildUnifiedList(
            tournamentSignals = tournamentSignals,
            orthogonalV2Signals = orthogonalV2Signals,
            academicV3Signals = academicV3Signals,
            metaEdge = metaEdge,
            soloStats = soloStats,
            adaptiveMultipliers = adaptiveMultipliers
        )
        if (unified.isEmpty()) {
            val emptySnap = OrthogonalDeviationSnapshot(computedAtMs = nowMs)
            return DeviationEvaluationResult(emptySnap, emptyList())
        }

        // Update causal rolling vote buffer (deduplicated by barTimestampMs)
        val recordTs = if (barTimestampMs > 0L) barTimestampMs else nowMs
        for (e in unified) {
            val vote = computeSignedVote(e.direction, e.isActionable, e.conviction)
            val deque = historyByEngine.getOrPut(e.engineId) { ArrayDeque() }
            if (deque.isEmpty() || deque.last().barTsMs != recordTs) {
                deque.addLast(RollingVoteEntry(recordTs, vote))
                while (deque.size > maxHistoryBars) deque.removeFirst()
            } else {
                deque.removeLast()
                deque.addLast(RollingVoteEntry(recordTs, vote))
            }
        }

        // Fleet vote stats across actionable engines
        val active = unified.filter { it.isActionable && it.direction != ApexDirection.NEUTRAL }
        val buyCount = active.count { it.direction == ApexDirection.BUY }
        val sellCount = active.count { it.direction == ApexDirection.SELL }
        val neutralCount = unified.size - active.size

        val activeVotes = active.map { computeSignedVote(it.direction, true, it.conviction) }
        val consensusBias = if (activeVotes.isNotEmpty()) activeVotes.average().coerceIn(-1.0, 1.0) else 0.0
        val fleetDispersion = if (activeVotes.size >= 2) {
            val varSum = activeVotes.sumOf { val d = it - consensusBias; d * d }
            sqrt(varSum / activeVotes.size.toDouble()).coerceIn(0.0, 1.0)
        } else 0.0

        // Effective independent families via Herfindahl-Hirschman diversity index (N_eff = 1 / sum(s_i^2))
        val famCounts = LinkedHashMap<String, Int>()
        active.forEach { e -> famCounts[e.familyKey] = (famCounts[e.familyKey] ?: 0) + 1 }
        val effFamilies = if (active.isNotEmpty()) {
            val n = active.size.toDouble()
            val hhi = famCounts.values.sumOf { c -> val s = c / n; s * s }
            if (hhi > 1e-9) (1.0 / hhi) else 0.0
        } else 0.0

        // MAD-winsorized SL distance distribution across actionable engines (spike-resistant)
        val validRisks = active.mapNotNull { it.riskUsd.takeIf { r -> r.isFinite() && r > 0.0 } }
        val riskMed = median(validRisks)
        val riskMad = if (validRisks.size >= 3) {
            max(median(validRisks.map { abs(it - riskMed) }) * 1.4826, riskMed * 0.12)
        } else 0.0

        val newEvents = ArrayList<OrthogonalAutoAuditEvent>()
        val rows = ArrayList<EngineDeviationRow>(unified.size)
        var outlierCount = 0
        var driftCount = 0

        for (e in unified) {
            val vote = computeSignedVote(e.direction, e.isActionable, e.conviction)
            val devFromConsensus = if (e.isActionable && active.isNotEmpty()) {
                abs(vote - consensusBias).coerceIn(0.0, 2.0)
            } else 0.0

            val deque = historyByEngine[e.engineId]
            val flips = countDirectionFlips(deque)
            val sampleBars = deque?.size ?: 0
            val orthPct = computeOrthogonalityIndexPct(e.engineId, unified, activeVotes, vote)

            val slZ = if (e.isActionable && riskMad > 1e-6 && e.riskUsd.isFinite() && e.riskUsd > 0.0) {
                ((e.riskUsd - riskMed) / riskMad).coerceIn(-6.0, 6.0)
            } else 0.0

            val isSlOutlier = e.isActionable && validRisks.size >= 4 && abs(slZ) >= 2.5
            val isOppOutlier = e.isActionable && active.size >= 4 && abs(consensusBias) >= 0.60 && devFromConsensus >= 1.35
            val isDrift = flips >= 3

            val status: OrthogonalHealthStatus
            val reason: String
            when {
                isSlOutlier -> {
                    status = OrthogonalHealthStatus.OUTLIER
                    reason = String.format(Locale.US, "Jarak SL menyimpang %+.1fσ dari median armada.", slZ)
                    outlierCount++
                    emitEvent(
                        newEvents = newEvents,
                        key = "outlier_sl:${e.engineId}",
                        level = "ORTH_AUDIT",
                        title = "OUTLIER SL · ${e.engineName}",
                        detail = String.format(Locale.US, "SL $%.2f (%+.1fσ vs median $%.2f) · dev %.2f.", e.riskUsd, slZ, riskMed, devFromConsensus),
                        nowMs = nowMs
                    )
                }
                isOppOutlier -> {
                    status = OrthogonalHealthStatus.OUTLIER
                    reason = String.format(Locale.US, "Melawan konsensus kuat (dev %.2f vs bias %+.2f).", devFromConsensus, consensusBias)
                    outlierCount++
                    emitEvent(
                        newEvents = newEvents,
                        key = "outlier_dir:${e.engineId}:${e.direction.name}",
                        level = "ORTH_AUDIT",
                        title = "DEVIASI ARAH · ${e.engineName}",
                        detail = String.format(Locale.US, "Sinyal %s melawan bias armada %+.2f (dev %.2f · Ort %d%%).", e.direction.label, consensusBias, devFromConsensus, orthPct),
                        nowMs = nowMs
                    )
                }
                isDrift -> {
                    status = OrthogonalHealthStatus.DRIFT
                    reason = "Whipsaw: $flips× bolak-balik arah dalam $sampleBars bar."
                    driftCount++
                    emitEvent(
                        newEvents = newEvents,
                        key = "drift_flip:${e.engineId}",
                        level = "ORTH_AUDIT",
                        title = "DRIFT WHIPSAW · ${e.engineName}",
                        detail = "Terdeteksi $flips× pergantian arah dalam $sampleBars bar terakhir — evaluasi ulang bobot.",
                        nowMs = nowMs
                    )
                }
                !e.isActionable -> {
                    status = OrthogonalHealthStatus.STANDBY
                    reason = if (e.closedTrades > 0) "Standby · histori ${e.closedTrades} trade (${String.format(Locale.US, "%+.2fR", e.netR)})." else "Menunggu setup valid."
                }
                orthPct >= 65 -> {
                    status = OrthogonalHealthStatus.INDEPENDEN
                    reason = "Suara independen (ortogonalitas $orthPct%)."
                }
                else -> {
                    status = OrthogonalHealthStatus.SELARAS
                    reason = String.format(Locale.US, "Selaras konsensus (dev %.2f · RR %.2f).", devFromConsensus, e.netRr)
                }
            }

            if (e.weightMultiplier <= 0.78 && e.closedTrades >= 3) {
                emitEvent(
                    newEvents = newEvents,
                    key = "weight_decay:${e.engineId}",
                    level = "ORTH_AUDIT",
                    title = "DEGRADASI BOBOT · ${e.engineName}",
                    detail = String.format(Locale.US, "Bobot adaptif turun ke %.2f× pasca %d trade (%+.2fR).", e.weightMultiplier, e.closedTrades, e.netR),
                    nowMs = nowMs
                )
            }

            rows.add(
                EngineDeviationRow(
                    engineId = e.engineId,
                    engineName = e.engineName,
                    group = e.group,
                    familyTag = e.familyTag,
                    direction = e.direction,
                    isActionable = e.isActionable,
                    signedVote = vote,
                    deviationFromConsensus = devFromConsensus,
                    orthogonalIndexPct = orthPct,
                    entryPrice = e.entryPrice,
                    stopLoss = e.stopLoss,
                    riskUsd = e.riskUsd,
                    netRr = e.netRr,
                    slDistanceZ = slZ,
                    rollingFlipCount = flips,
                    sampleBars = sampleBars,
                    closedTrades = e.closedTrades,
                    winRatePct = e.winRatePct,
                    netR = e.netR,
                    weightMultiplier = e.weightMultiplier,
                    status = status,
                    statusReason = reason
                )
            )
        }

        // Fleet-level automatic audit events
        if (active.size >= 4 && buyCount >= 2 && sellCount >= 2 && fleetDispersion >= 0.78) {
            emitEvent(
                newEvents = newEvents,
                key = "fleet_polarized:${buyCount}v${sellCount}",
                level = "ORTH_AUDIT",
                title = "POLARISASI ARMADA (${buyCount}B vs ${sellCount}S)",
                detail = String.format(Locale.US, "Dispersi naik %.2f · N_eff %.1f keluarga. Hindari entry terburu-buru.", fleetDispersion, effFamilies),
                nowMs = nowMs
            )
        } else if (active.size >= 5 && effFamilies >= 3.0 && fleetDispersion <= 0.30) {
            val domDir = if (buyCount >= sellCount) "BUY" else "SELL"
            emitEvent(
                newEvents = newEvents,
                key = "fleet_convergent:$domDir",
                level = "ORTH_AUDIT",
                title = "KONVERGEN KUAT · $domDir (${active.size} mesin)",
                detail = String.format(Locale.US, "Dispersi rendah %.2f · N_eff %.1f keluarga independen searah %s.", fleetDispersion, effFamilies, domDir),
                nowMs = nowMs
            )
        }

        val avgOrthPct = if (rows.isNotEmpty()) rows.map { it.orthogonalIndexPct }.average().roundToInt().coerceIn(0, 100) else 0
        val stabilityScore = (100 - outlierCount * 12 - driftCount * 10 - (fleetDispersion * 28.0).roundToInt()).coerceIn(0, 100)
        val regimeLabel = when {
            active.isEmpty() -> "SEPI SINYAL"
            fleetDispersion >= 0.78 && buyCount >= 2 && sellCount >= 2 -> "TERPOLARISASI"
            effFamilies >= 3.0 && fleetDispersion <= 0.35 && active.size >= 4 -> "KONVERGEN KUAT"
            else -> "TERDIVERSIFIKASI"
        }

        val sortedRows = rows.sortedWith(
            compareBy<EngineDeviationRow> { statusPriority(it.status) }
                .thenByDescending { it.isActionable }
                .thenByDescending { it.deviationFromConsensus }
                .thenBy { it.engineName }
        )

        val snap = OrthogonalDeviationSnapshot(
            computedAtMs = nowMs,
            totalEngines = rows.size,
            activeEngines = active.size,
            buyCount = buyCount,
            sellCount = sellCount,
            neutralCount = neutralCount,
            consensusBias = consensusBias,
            fleetDispersion = fleetDispersion,
            effectiveIndependentFamilies = effFamilies,
            avgOrthogonalIndexPct = avgOrthPct,
            outlierCount = outlierCount,
            driftAlertCount = driftCount,
            stabilityScore = stabilityScore,
            regimeLabel = regimeLabel,
            rows = sortedRows,
            recentAuditEvents = recentEvents.toList()
        )
        return DeviationEvaluationResult(snapshot = snap, newAuditEvents = newEvents)
    }

    private fun buildUnifiedList(
        tournamentSignals: List<ChallengerSignal>,
        orthogonalV2Signals: List<OrthogonalEngineSignal>,
        academicV3Signals: List<AcademicEngineSignal>,
        metaEdge: AurumMetaSignal,
        soloStats: Map<String, EnginePerfStat>,
        adaptiveMultipliers: Map<String, Double>
    ): List<RawUnifiedEngine> {
        val list = ArrayList<RawUnifiedEngine>(22)
        val seenIds = HashSet<String>()

        for (sig in tournamentSignals) {
            if (!seenIds.add(sig.engineId)) continue
            val stat = soloStats[sig.engineId] ?: EnginePerfStat()
            val wr = if (stat.totalDecisive > 0) (stat.wins.toDouble() / stat.totalDecisive.toDouble()) * 100.0 else 0.0
            val mult = adaptiveMultipliers[sig.engineId]?.takeIf { it.isFinite() } ?: 1.0
            val fam = DualEngineConfluence.familyFor(sig.engineId)
            list.add(
                RawUnifiedEngine(
                    engineId = sig.engineId,
                    engineName = sig.engineName,
                    group = "ORT-11",
                    familyTag = sig.familyTag,
                    familyKey = fam.name,
                    direction = sig.direction,
                    isActionable = sig.isActionable,
                    conviction = (sig.convictionPct / 100.0).coerceIn(0.2, 1.0),
                    entryPrice = sig.entryPrice.takeIf { it.isFinite() } ?: 0.0,
                    stopLoss = sig.stopLoss.takeIf { it.isFinite() } ?: 0.0,
                    riskUsd = sig.riskUsd.takeIf { it.isFinite() } ?: 0.0,
                    netRr = sig.netRr.takeIf { it.isFinite() } ?: 0.0,
                    closedTrades = stat.totalAll,
                    winRatePct = wr,
                    netR = stat.netR.takeIf { it.isFinite() } ?: 0.0,
                    weightMultiplier = mult
                )
            )
        }

        for (sig in orthogonalV2Signals) {
            val id = "V2_${sig.engineName}"
            if (!seenIds.add(id)) continue
            list.add(
                RawUnifiedEngine(
                    engineId = id,
                    engineName = sig.engineName,
                    group = "V2-H1",
                    familyTag = sig.tactic,
                    familyKey = "V2_${sig.tactic.take(12)}",
                    direction = sig.direction,
                    isActionable = sig.isActionable,
                    conviction = 0.78,
                    entryPrice = sig.entryPrice.takeIf { it.isFinite() } ?: 0.0,
                    stopLoss = sig.stopLoss.takeIf { it.isFinite() } ?: 0.0,
                    riskUsd = sig.riskUsd.takeIf { it.isFinite() } ?: 0.0,
                    netRr = sig.netRr.takeIf { it.isFinite() } ?: 0.0,
                    closedTrades = 0,
                    winRatePct = 0.0,
                    netR = 0.0,
                    weightMultiplier = 1.0
                )
            )
        }

        for (sig in academicV3Signals) {
            val id = "V3_${sig.engineName}"
            if (!seenIds.add(id)) continue
            list.add(
                RawUnifiedEngine(
                    engineId = id,
                    engineName = sig.engineName,
                    group = "V3-H1",
                    familyTag = sig.tactic,
                    familyKey = "V3_${sig.tactic.take(12)}",
                    direction = sig.direction,
                    isActionable = sig.isActionable,
                    conviction = 0.80,
                    entryPrice = sig.entryPrice.takeIf { it.isFinite() } ?: 0.0,
                    stopLoss = sig.stopLoss.takeIf { it.isFinite() } ?: 0.0,
                    riskUsd = sig.riskUsd.takeIf { it.isFinite() } ?: 0.0,
                    netRr = sig.netRr.takeIf { it.isFinite() } ?: 0.0,
                    closedTrades = 0,
                    winRatePct = 0.0,
                    netR = 0.0,
                    weightMultiplier = 1.0
                )
            )
        }

        if (metaEdge.ready) {
            list.add(
                RawUnifiedEngine(
                    engineId = "META_AURA",
                    engineName = "AURA-META",
                    group = "META",
                    familyTag = "4-Sumbu · Kelly",
                    familyKey = "META_4AXIS",
                    direction = metaEdge.direction,
                    isActionable = metaEdge.isActionable,
                    conviction = (metaEdge.confidencePct / 100.0).coerceIn(0.25, 1.0),
                    entryPrice = metaEdge.entryPrice.takeIf { it.isFinite() } ?: 0.0,
                    stopLoss = metaEdge.stopLoss.takeIf { it.isFinite() } ?: 0.0,
                    riskUsd = metaEdge.riskUsd.takeIf { it.isFinite() } ?: 0.0,
                    netRr = metaEdge.netRr1x.takeIf { it.isFinite() } ?: 0.0,
                    closedTrades = 0,
                    winRatePct = 0.0,
                    netR = 0.0,
                    weightMultiplier = 1.0
                )
            )
        }
        return list
    }

    private fun computeSignedVote(direction: ApexDirection, isActionable: Boolean, conviction: Double): Double {
        if (!isActionable || direction == ApexDirection.NEUTRAL) return 0.0
        val mag = conviction.takeIf { it.isFinite() }?.coerceIn(0.2, 1.0) ?: 0.7
        return if (direction == ApexDirection.BUY) mag else -mag
    }

    private fun countDirectionFlips(deque: ArrayDeque<RollingVoteEntry>?): Int {
        if (deque == null || deque.size < 2) return 0
        var flips = 0
        var lastSign = 0
        for (entry in deque) {
            val s = when {
                entry.vote > 0.05 -> 1
                entry.vote < -0.05 -> -1
                else -> 0
            }
            if (s != 0) {
                if (lastSign != 0 && s != lastSign) flips++
                lastSign = s
            }
        }
        return flips
    }

    private fun computeOrthogonalityIndexPct(
        engineId: String,
        unified: List<RawUnifiedEngine>,
        activeVotes: List<Double>,
        myVote: Double
    ): Int {
        val myHist = historyByEngine[engineId]
        if (myHist != null && myHist.size >= 4) {
            val myMap = myHist.associate { it.barTsMs to it.vote }
            var overlapSum = 0.0
            var peers = 0
            for (other in unified) {
                if (other.engineId == engineId) continue
                val oHist = historyByEngine[other.engineId] ?: continue
                var dot = 0.0
                var normA = 0.0
                var normB = 0.0
                for (oEntry in oHist) {
                    val a = myMap[oEntry.barTsMs] ?: continue
                    val b = oEntry.vote
                    dot += a * b
                    normA += a * a
                    normB += b * b
                }
                if (normA > 1e-6 && normB > 1e-6) {
                    val cosAbs = abs(dot / sqrt(normA * normB)).coerceIn(0.0, 1.0)
                    overlapSum += cosAbs
                    peers++
                }
            }
            if (peers > 0) {
                return ((1.0 - (overlapSum / peers.toDouble())) * 100.0).roundToInt().coerceIn(0, 100)
            }
        }
        // Fallback when history < 4 bars: cross-sectional independence against current active fleet
        if (activeVotes.isEmpty() || abs(myVote) <= 0.05) return 50
        val sameDirFrac = activeVotes.count { (it > 0 && myVote > 0) || (it < 0 && myVote < 0) }.toDouble() / activeVotes.size.toDouble()
        return ((1.0 - sameDirFrac * 0.75) * 100.0).roundToInt().coerceIn(15, 100)
    }

    private fun emitEvent(
        newEvents: MutableList<OrthogonalAutoAuditEvent>,
        key: String,
        level: String,
        title: String,
        detail: String,
        nowMs: Long
    ) {
        val lastAt = lastEventAtMs[key] ?: 0L
        if (lastAt > 0L && nowMs - lastAt < eventCooldownMs) return
        lastEventAtMs[key] = nowMs
        val ev = OrthogonalAutoAuditEvent(
            key = key,
            level = level,
            title = title,
            detail = detail,
            timestampMs = nowMs
        )
        newEvents.add(ev)
        recentEvents.addFirst(ev)
        while (recentEvents.size > maxRecentEvents) recentEvents.removeLast()
    }

    private fun statusPriority(status: OrthogonalHealthStatus): Int = when (status) {
        OrthogonalHealthStatus.OUTLIER -> 0
        OrthogonalHealthStatus.DRIFT -> 1
        OrthogonalHealthStatus.INDEPENDEN -> 2
        OrthogonalHealthStatus.SELARAS -> 3
        OrthogonalHealthStatus.STANDBY -> 4
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val m = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[m] else (sorted[m - 1] + sorted[m]) * 0.5
    }
}
