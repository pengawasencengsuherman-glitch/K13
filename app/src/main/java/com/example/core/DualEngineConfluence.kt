package com.example.core

import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt

enum class ConfluenceStatus(val label: String, val shortLabel: String) {
    CONFLUENCE_BUY("KONFLUENSI SEARAH · BUY", "SEARAH BUY"),
    CONFLUENCE_SELL("KONFLUENSI SEARAH · SELL", "SEARAH SELL"),
    CONFLICT("ARAH BERLAWANAN", "KONFLIK"),
    ALIGNED_BIAS_WAIT("BIAS SEARAH (TUNGGU KONFIRMASI)", "BIAS SEARAH"),
    SINGLE_MAIN("SINYAL H1 V2 AKTIF", "H1 V2"),
    SINGLE_COMPANION("SINYAL ORTOGONAL TUNGGAL", "TUNGGAL"),
    NEUTRAL_WAIT("MENUNGGU SINYAL", "NETRAL")
}

enum class StrategyFamily(val label: String) {
    CHANGE_POINT("Change-Point/CUSUM"),
    FRACTAL_MR("Fraktal/VR"),
    TAIL_MICRO("EVT/VPIN"),
    MARKOV_STATE("HMM/Markov"),
    SPECTRAL_ENTROPY("DFT/Entropi"),
    NONPARAM_TREND("Theil-Sen/τ")
}

@Immutable
data class DualEngineComparison(
    val status: ConfluenceStatus = ConfluenceStatus.NEUTRAL_WAIT,
    val direction: SignalDirection? = null,
    val pairIdempotencyKey: String? = null,
    val engineLabels: Map<String, String> = emptyMap(),
    val agreementCount: Int = 0,
    val totalEngines: Int = 11,
    val weightedConfidencePct: Int = 0,
    val familyCount: Int = 0,
    val totalFamilies: Int = 6,
    val calibratedEdgeScore: Int = 0,
    val sameFamilyDampened: Boolean = false,
    val dissentCount: Int = 0,
    val paxgBasisHaircutApplied: Boolean = false,
    val v2Summary: String = "",
    val v3Summary: String = "",
    val summary: String = "Membandingkan 11 mesin ortogonal baru (6 keluarga statistik) & riset H1 V2/V3."
) {
    val isStrongConfluence: Boolean
        get() = status == ConfluenceStatus.CONFLUENCE_BUY || status == ConfluenceStatus.CONFLUENCE_SELL

    fun isEligibleForLiveAlert(minRequiredAgreement: Int): Boolean =
        isStrongConfluence &&
            agreementCount >= minRequiredAgreement.coerceIn(2, 11) &&
            familyCount >= 2

    val isTripleConfluence: Boolean get() = isStrongConfluence && agreementCount >= 3
    val isQuadConfluence: Boolean get() = isStrongConfluence && agreementCount >= 4
    val isPentaConfluence: Boolean get() = isStrongConfluence && agreementCount >= 5
    val isHexaConfluence: Boolean get() = isStrongConfluence && agreementCount >= 6
    val isHeptaConfluence: Boolean get() = isStrongConfluence && agreementCount >= 7
    val isOctaConfluence: Boolean get() = isStrongConfluence && agreementCount >= 8
    val isNonaConfluence: Boolean get() = isStrongConfluence && agreementCount >= 9
    val isDecaConfluence: Boolean get() = isStrongConfluence && agreementCount >= 10
    val isUndecaConfluence: Boolean get() = isStrongConfluence && agreementCount >= 11
}

object DualEngineConfluence {

    const val PAXG_BASIS_HAIRCUT_FACTOR = 0.85

    fun familyFor(engineId: String): StrategyFamily = when (engineId) {
        BocpdHawkesEngine.ENGINE_ID, CusumSprtEngine.ENGINE_ID -> StrategyFamily.CHANGE_POINT
        DfaOuEngine.ENGINE_ID, VarianceRatioEngine.ENGINE_ID -> StrategyFamily.FRACTAL_MR
        EvtGpdEngine.ENGINE_ID, VpinKyleEngine.ENGINE_ID -> StrategyFamily.TAIL_MICRO
        HmmFilterEngine.ENGINE_ID, MarkovChainEngine.ENGINE_ID -> StrategyFamily.MARKOV_STATE
        GoertzelCycleEngine.ENGINE_ID, PermEntropyEngine.ENGINE_ID -> StrategyFamily.SPECTRAL_ENTROPY
        TheilSenEngine.ENGINE_ID -> StrategyFamily.NONPARAM_TREND
        else -> StrategyFamily.CHANGE_POINT
    }

    private fun baseWeightFor(engineId: String, regime: MarketRegime): Double = when (regime) {
        MarketRegime.TRENDING -> when (engineId) {
            BocpdHawkesEngine.ENGINE_ID -> 0.12
            CusumSprtEngine.ENGINE_ID -> 0.12
            TheilSenEngine.ENGINE_ID -> 0.13
            HmmFilterEngine.ENGINE_ID -> 0.11
            MarkovChainEngine.ENGINE_ID -> 0.09
            DfaOuEngine.ENGINE_ID -> 0.08
            VarianceRatioEngine.ENGINE_ID -> 0.08
            GoertzelCycleEngine.ENGINE_ID -> 0.07
            PermEntropyEngine.ENGINE_ID -> 0.07
            EvtGpdEngine.ENGINE_ID -> 0.07
            VpinKyleEngine.ENGINE_ID -> 0.06
            else -> 0.09
        }
        MarketRegime.RANGING -> when (engineId) {
            DfaOuEngine.ENGINE_ID -> 0.13
            VarianceRatioEngine.ENGINE_ID -> 0.12
            GoertzelCycleEngine.ENGINE_ID -> 0.11
            EvtGpdEngine.ENGINE_ID -> 0.11
            VpinKyleEngine.ENGINE_ID -> 0.09
            PermEntropyEngine.ENGINE_ID -> 0.09
            MarkovChainEngine.ENGINE_ID -> 0.08
            HmmFilterEngine.ENGINE_ID -> 0.08
            BocpdHawkesEngine.ENGINE_ID -> 0.07
            CusumSprtEngine.ENGINE_ID -> 0.06
            TheilSenEngine.ENGINE_ID -> 0.06
            else -> 0.09
        }
        MarketRegime.EARLY_EXPANSION -> when (engineId) {
            BocpdHawkesEngine.ENGINE_ID -> 0.14
            CusumSprtEngine.ENGINE_ID -> 0.13
            HmmFilterEngine.ENGINE_ID -> 0.11
            TheilSenEngine.ENGINE_ID -> 0.10
            VpinKyleEngine.ENGINE_ID -> 0.09
            PermEntropyEngine.ENGINE_ID -> 0.08
            MarkovChainEngine.ENGINE_ID -> 0.08
            VarianceRatioEngine.ENGINE_ID -> 0.08
            DfaOuEngine.ENGINE_ID -> 0.07
            EvtGpdEngine.ENGINE_ID -> 0.06
            GoertzelCycleEngine.ENGINE_ID -> 0.06
            else -> 0.09
        }
        MarketRegime.CHOPPY -> when (engineId) {
            PermEntropyEngine.ENGINE_ID -> 0.13
            EvtGpdEngine.ENGINE_ID -> 0.12
            VpinKyleEngine.ENGINE_ID -> 0.11
            DfaOuEngine.ENGINE_ID -> 0.10
            VarianceRatioEngine.ENGINE_ID -> 0.10
            HmmFilterEngine.ENGINE_ID -> 0.09
            MarkovChainEngine.ENGINE_ID -> 0.08
            BocpdHawkesEngine.ENGINE_ID -> 0.08
            GoertzelCycleEngine.ENGINE_ID -> 0.07
            CusumSprtEngine.ENGINE_ID -> 0.06
            TheilSenEngine.ENGINE_ID -> 0.06
            else -> 0.09
        }
        MarketRegime.TRANSITION -> when (engineId) {
            BocpdHawkesEngine.ENGINE_ID -> 0.11
            CusumSprtEngine.ENGINE_ID -> 0.10
            DfaOuEngine.ENGINE_ID -> 0.10
            VarianceRatioEngine.ENGINE_ID -> 0.09
            HmmFilterEngine.ENGINE_ID -> 0.10
            MarkovChainEngine.ENGINE_ID -> 0.09
            TheilSenEngine.ENGINE_ID -> 0.09
            EvtGpdEngine.ENGINE_ID -> 0.08
            VpinKyleEngine.ENGINE_ID -> 0.08
            GoertzelCycleEngine.ENGINE_ID -> 0.08
            PermEntropyEngine.ENGINE_ID -> 0.08
            else -> 0.09
        }
    }

    private fun isEngineOnline(sig: ChallengerSignal): Boolean =
        sig.gateReason != "WARMUP" &&
            sig.gateReason != "STANDBY" &&
            sig.gateReason != "OFFLINE" &&
            sig.gateReason != "ERROR" &&
            sig.gateReason != "CIRCUIT_OPEN" &&
            sig.gateReason != "INVALID_DATA" &&
            sig.gateReason != "INVALID_BRACKET"

    private data class EngineVote(
        val id: String,
        val name: String,
        val family: StrategyFamily,
        val dir: SignalDirection,
        val key: String,
        val detail: String,
        val weight: Double,
        val convictionPct: Int
    )

    fun compare(
        tournamentSignals: List<ChallengerSignal>,
        activeSignal: TradingSignal? = null,
        mainHtfBias: String = "NETRAL",
        orthogonalV2Signals: List<OrthogonalEngineSignal> = emptyList(),
        academicV3Signals: List<AcademicEngineSignal> = emptyList(),
        regime: MarketRegime = MarketRegime.TRANSITION,
        adaptiveMultipliers: Map<String, Double> = emptyMap(),
        isPaxgFailover: Boolean = false
    ): DualEngineComparison {
        fun safeMult(key: String): Double {
            val v = adaptiveMultipliers[key]
            return if (v != null && v.isFinite()) v.coerceIn(0.55, 1.45) else 1.0
        }

        val labels = LinkedHashMap<String, String>(tournamentSignals.size)
        val onlineSignals = ArrayList<ChallengerSignal>(tournamentSignals.size)
        val activeVotes = ArrayList<EngineVote>(tournamentSignals.size)

        for (sig in tournamentSignals) {
            val online = isEngineOnline(sig)
            labels[sig.engineId] = when {
                sig.gateReason == "ERROR" || sig.gateReason == "CIRCUIT_OPEN" -> "TERISOLASI"
                sig.gateReason == "INVALID_DATA" || sig.gateReason == "INVALID_BRACKET" -> "DATA CACAT"
                !online -> "WARMUP"
                sig.direction == ApexDirection.NEUTRAL -> "NETRAL (skor ${sig.convictionPct})"
                else -> "${sig.direction.label} (skor ${sig.convictionPct})"
            }
            if (!online) continue
            onlineSignals.add(sig)
            if (!sig.isActionable) continue
            val dir = when (sig.direction) {
                ApexDirection.BUY -> SignalDirection.BUY
                ApexDirection.SELL -> SignalDirection.SELL
                ApexDirection.NEUTRAL -> null
            } ?: continue
            val validBracket = sig.netRr.isFinite() && sig.riskUsd.isFinite() && sig.riskUsd > 0.0 &&
                LiveEngineRecapCalculator.isValidBracket(dir, sig.entryPrice, sig.stopLoss, sig.tp1Price)
            if (!validBracket) continue
            val w = baseWeightFor(sig.engineId, regime) * safeMult(sig.engineId)
            activeVotes.add(
                EngineVote(
                    id = sig.engineId,
                    name = sig.engineName,
                    family = familyFor(sig.engineId),
                    dir = dir,
                    key = "${sig.engineId}|${sig.timestampMs}|${sig.direction.name}",
                    detail = "skor ${sig.convictionPct}",
                    weight = w,
                    convictionPct = sig.convictionPct
                )
            )
        }

        val v2Buy = orthogonalV2Signals.count { it.isActionable && it.direction == ApexDirection.BUY }
        val v2Sell = orthogonalV2Signals.count { it.isActionable && it.direction == ApexDirection.SELL }
        val v2Summary = when {
            orthogonalV2Signals.isEmpty() -> ""
            v2Buy > 0 && v2Sell == 0 -> "V2 H1: $v2Buy/7 BUY"
            v2Sell > 0 && v2Buy == 0 -> "V2 H1: $v2Sell/7 SELL"
            v2Buy > 0 && v2Sell > 0 -> "V2 H1: $v2Buy B / $v2Sell S"
            else -> "V2 H1: Netral"
        }
        val v3Buy = academicV3Signals.count { it.isActionable && it.direction == ApexDirection.BUY }
        val v3Sell = academicV3Signals.count { it.isActionable && it.direction == ApexDirection.SELL }
        val v3Summary = when {
            academicV3Signals.isEmpty() -> ""
            v3Buy > 0 && v3Sell == 0 -> "V3 H1: $v3Buy/3 BUY"
            v3Sell > 0 && v3Buy == 0 -> "V3 H1: $v3Sell/3 SELL"
            v3Buy > 0 && v3Sell > 0 -> "V3 H1: $v3Buy B / $v3Sell S"
            else -> "V3 H1: Netral"
        }

        val totalPresent = onlineSignals.size
        val availFamilies = onlineSignals.map { familyFor(it.engineId) }.toSet()
        val totalFamilies = availFamilies.size.coerceAtLeast(1)

        // Family-capped diminishing-returns weighting across the 6 orthogonal families
        fun familyCapSum(weights: List<Double>): Double {
            if (weights.isEmpty()) return 0.0
            val sorted = weights.sortedDescending()
            var sum = 0.0
            for (idx in sorted.indices) {
                val factor = when (idx) {
                    0 -> 1.0
                    1 -> 0.60
                    else -> 0.40
                }
                sum += sorted[idx] * factor
            }
            return sum
        }

        fun familyCapConvPower(votes: List<EngineVote>): Double {
            if (votes.isEmpty()) return 0.0
            return votes.groupBy { it.family }.values.sumOf { famVotes ->
                val scaled = famVotes.map { it.weight * (it.convictionPct.coerceIn(40, 100) / 100.0) }
                familyCapSum(scaled)
            }
        }

        val availWeightSum = onlineSignals
            .map { familyFor(it.engineId) to (baseWeightFor(it.engineId, regime) * safeMult(it.engineId)) }
            .groupBy({ it.first }, { it.second })
            .values
            .sumOf { familyCapSum(it) }
            .coerceAtLeast(0.01)

        val buyList = activeVotes.filter { it.dir == SignalDirection.BUY }
        val sellList = activeVotes.filter { it.dir == SignalDirection.SELL }
        val buyVotes = buyList.size
        val sellVotes = sellList.size
        val buyPower = familyCapConvPower(buyList)
        val sellPower = familyCapConvPower(sellList)
        val totalPower = (buyPower + sellPower).coerceAtLeast(1e-6)

        val hasAnyConflict = buyVotes > 0 && sellVotes > 0
        val majorList = if (buyPower >= sellPower) buyList else sellList
        val minorList = if (buyPower >= sellPower) sellList else buyList
        val majorFamilies = majorList.map { it.family }.toSet().size
        val dominanceRatio = if (hasAnyConflict) maxOf(buyPower, sellPower) / totalPower else 1.0

        val allowSupermajority = hasAnyConflict && (
            ((majorList.size >= 4 && minorList.size <= 1) || (majorList.size >= 7 && minorList.size <= 2)) &&
                majorFamilies >= 3 &&
                dominanceRatio >= 0.78
            )
        val hasHardConflict = hasAnyConflict && !allowSupermajority
        val effectiveVotes = if (allowSupermajority) majorList else activeVotes
        val dissentCount = if (allowSupermajority) minorList.size else 0
        val dissentPenalty = when (dissentCount) {
            0 -> 1.0
            1 -> 0.88
            else -> 0.80
        }

        val activeFamilies = effectiveVotes.map { it.family }.toSet()
        val familyCount = activeFamilies.size
        val sameFamilyOnly = effectiveVotes.size >= 2 && familyCount == 1
        val paxgHaircut = if (isPaxgFailover) PAXG_BASIS_HAIRCUT_FACTOR else 1.0
        val dampingFactor = (if (sameFamilyOnly) 0.75 else 1.0) * dissentPenalty * paxgHaircut

        val activeWeightSum = effectiveVotes.groupBy({ it.family }, { it.weight }).values.sumOf { familyCapSum(it) }
        val rawWeightedPct = (activeWeightSum / availWeightSum) * 100.0
        val weightedPct = (rawWeightedPct * dampingFactor).roundToInt().coerceIn(0, 100)
        val familyDiversityPct = (familyCount.toDouble() / totalFamilies.toDouble()) * 100.0
        val calibratedEdgeScore = if (hasHardConflict || effectiveVotes.isEmpty()) {
            0
        } else {
            ((rawWeightedPct * 0.60 + familyDiversityPct * 0.40) * dampingFactor).roundToInt().coerceIn(0, 100)
        }

        val paxgSuffix = if (isPaxgFailover) " · ⚠ PAXG failover (haircut 0.85×)" else ""
        val dissentSuffix = if (dissentCount > 0) {
            val domPct = (dominanceRatio * 100.0).roundToInt()
            " · ⚠ minoritas lawan ${minorList.joinToString(", ") { it.name }} (dominansi $domPct%)"
        } else ""
        val famSuffix = if (sameFamilyOnly) {
            " · 1/$totalFamilies keluarga (redaman 0.75×)$paxgSuffix"
        } else {
            " · $familyCount/$totalFamilies keluarga · Skor Edge $calibratedEdgeScore$dissentSuffix$paxgSuffix"
        }

        fun buildAligned(prefix: String, headline: String, dir: SignalDirection): DualEngineComparison {
            val status = if (dir == SignalDirection.BUY) ConfluenceStatus.CONFLUENCE_BUY else ConfluenceStatus.CONFLUENCE_SELL
            return DualEngineComparison(
                status = status,
                direction = dir,
                pairIdempotencyKey = "$prefix|${effectiveVotes.sortedBy { it.id }.joinToString("|") { it.key }}",
                engineLabels = labels,
                agreementCount = effectiveVotes.size,
                totalEngines = totalPresent,
                weightedConfidencePct = weightedPct,
                familyCount = familyCount,
                totalFamilies = totalFamilies,
                calibratedEdgeScore = calibratedEdgeScore,
                sameFamilyDampened = sameFamilyOnly,
                dissentCount = dissentCount,
                paxgBasisHaircutApplied = isPaxgFailover,
                v2Summary = v2Summary,
                v3Summary = v3Summary,
                summary = headline
            )
        }

        val alignedCount = effectiveVotes.size
        val alignedDir = effectiveVotes.firstOrNull()?.dir

        return when {
            hasHardConflict -> DualEngineComparison(
                status = ConfluenceStatus.CONFLICT,
                direction = null,
                pairIdempotencyKey = null,
                engineLabels = labels,
                agreementCount = 0,
                totalEngines = totalPresent,
                weightedConfidencePct = 0,
                familyCount = 0,
                totalFamilies = totalFamilies,
                calibratedEdgeScore = 0,
                sameFamilyDampened = false,
                dissentCount = minorList.size,
                paxgBasisHaircutApplied = isPaxgFailover,
                v2Summary = v2Summary,
                v3Summary = v3Summary,
                summary = "Peringatan Konflik (Veto): $buyVotes mesin BUY vs $sellVotes mesin SELL (dominansi ${(dominanceRatio * 100.0).roundToInt()}%). Tahan entry sampai arah sepakat."
            )

            alignedCount >= 11 && alignedDir != null -> buildAligned(
                prefix = "UNDECA",
                headline = "KONFLUENSI TINGGI 11/11 ($weightedPct%$famSuffix): seluruh 11 mesin ortogonal ($totalFamilies/6 keluarga) searah ${alignedDir.label}.",
                dir = alignedDir
            )
            alignedCount == 10 && alignedDir != null -> buildAligned(
                prefix = "DECA",
                headline = "KONFLUENSI TINGGI 10/$totalPresent ($weightedPct%$famSuffix): ${effectiveVotes.joinToString(", ") { it.name }} searah ${alignedDir.label}.",
                dir = alignedDir
            )
            alignedCount == 9 && alignedDir != null -> buildAligned(
                prefix = "NONA",
                headline = "KONFLUENSI TINGGI 9/$totalPresent ($weightedPct%$famSuffix): ${effectiveVotes.joinToString(", ") { it.name }} searah ${alignedDir.label}.",
                dir = alignedDir
            )
            alignedCount == 8 && alignedDir != null -> buildAligned(
                prefix = "OCTA",
                headline = "KONFLUENSI TINGGI 8/$totalPresent ($weightedPct%$famSuffix): ${effectiveVotes.joinToString(", ") { it.name }} searah ${alignedDir.label}.",
                dir = alignedDir
            )
            alignedCount == 7 && alignedDir != null -> buildAligned(
                prefix = "HEPTA",
                headline = "KONFLUENSI KUAT 7/$totalPresent ($weightedPct%$famSuffix): ${effectiveVotes.joinToString(", ") { it.name }} searah ${alignedDir.label}.",
                dir = alignedDir
            )
            alignedCount == 6 && alignedDir != null -> buildAligned(
                prefix = "HEXA",
                headline = "KONFLUENSI KUAT 6/$totalPresent ($weightedPct%$famSuffix): ${effectiveVotes.joinToString(", ") { it.name }} searah ${alignedDir.label}.",
                dir = alignedDir
            )
            alignedCount == 5 && alignedDir != null -> buildAligned(
                prefix = "PENTA",
                headline = "KONFLUENSI KUAT 5/$totalPresent ($weightedPct%$famSuffix): ${effectiveVotes.joinToString(", ") { it.name }} searah ${alignedDir.label}.",
                dir = alignedDir
            )
            alignedCount == 4 && alignedDir != null -> buildAligned(
                prefix = "QUAD",
                headline = "KONFLUENSI 4/$totalPresent ($weightedPct%$famSuffix): ${effectiveVotes.joinToString(", ") { it.name }} sepakat ${alignedDir.label}.",
                dir = alignedDir
            )
            alignedCount == 3 && alignedDir != null -> buildAligned(
                prefix = "TRI",
                headline = "KUAT 3/$totalPresent ($weightedPct%$famSuffix): ${effectiveVotes.joinToString(", ") { "${it.name} (${it.detail})" }} sepakat ${alignedDir.label}.",
                dir = alignedDir
            )
            alignedCount == 2 && alignedDir != null -> {
                val label = if (sameFamilyOnly) "SEARAH 1-KELUARGA" else "SEARAH"
                buildAligned(
                    prefix = "DUO",
                    headline = "$label 2/$totalPresent ($weightedPct%$famSuffix): ${effectiveVotes.joinToString(" & ") { "${it.name} (${it.detail})" }} sepakat ${alignedDir.label}.",
                    dir = alignedDir
                )
            }
            alignedCount == 1 && (
                (alignedDir == SignalDirection.BUY && mainHtfBias == "BULLISH") ||
                    (alignedDir == SignalDirection.SELL && mainHtfBias == "BEARISH")
                ) -> {
                val lead = effectiveVotes.first()
                DualEngineComparison(
                    status = ConfluenceStatus.ALIGNED_BIAS_WAIT,
                    direction = lead.dir,
                    pairIdempotencyKey = null,
                    engineLabels = labels,
                    agreementCount = 1,
                    totalEngines = totalPresent,
                    weightedConfidencePct = weightedPct,
                    familyCount = 1,
                    totalFamilies = totalFamilies,
                    calibratedEdgeScore = calibratedEdgeScore,
                    paxgBasisHaircutApplied = isPaxgFailover,
                    v2Summary = v2Summary,
                    v3Summary = v3Summary,
                    summary = "${lead.name} (${lead.detail}) searah HTF $mainHtfBias. Menunggu konfirmasi keluarga ortogonal lain.$paxgSuffix"
                )
            }
            alignedCount == 1 -> {
                val lead = effectiveVotes.first()
                DualEngineComparison(
                    status = ConfluenceStatus.SINGLE_COMPANION,
                    direction = lead.dir,
                    pairIdempotencyKey = null,
                    engineLabels = labels,
                    agreementCount = 1,
                    totalEngines = totalPresent,
                    weightedConfidencePct = weightedPct,
                    familyCount = 1,
                    totalFamilies = totalFamilies,
                    calibratedEdgeScore = calibratedEdgeScore,
                    paxgBasisHaircutApplied = isPaxgFailover,
                    v2Summary = v2Summary,
                    v3Summary = v3Summary,
                    summary = "${lead.name} (${lead.detail}) mendeteksi ${lead.dir.label} mandiri, menunggu validasi keluarga statistik lain.$paxgSuffix"
                )
            }
            activeSignal != null -> DualEngineComparison(
                status = ConfluenceStatus.SINGLE_MAIN,
                direction = activeSignal.direction,
                pairIdempotencyKey = null,
                engineLabels = labels,
                agreementCount = 1,
                totalEngines = totalPresent,
                weightedConfidencePct = weightedPct,
                familyCount = 1,
                totalFamilies = totalFamilies,
                calibratedEdgeScore = calibratedEdgeScore,
                paxgBasisHaircutApplied = isPaxgFailover,
                v2Summary = v2Summary,
                v3Summary = v3Summary,
                summary = "Sinyal H1 V2 aktif ${activeSignal.direction.label}. Menunggu konfirmasi mesin ortogonal baru.$paxgSuffix"
            )
            else -> DualEngineComparison(
                status = ConfluenceStatus.NEUTRAL_WAIT,
                direction = null,
                pairIdempotencyKey = null,
                engineLabels = labels,
                agreementCount = 0,
                totalEngines = totalPresent,
                weightedConfidencePct = 0,
                familyCount = 0,
                totalFamilies = totalFamilies,
                calibratedEdgeScore = 0,
                paxgBasisHaircutApplied = isPaxgFailover,
                v2Summary = v2Summary,
                v3Summary = v3Summary,
                summary = if (totalPresent == 0) {
                    "Mesin ortogonal baru masih warmup data H1."
                } else {
                    "Ke-$totalPresent mesin ortogonal ($totalFamilies keluarga) belum menunjukkan konfirmasi entry searah."
                }
            )
        }
    }
}