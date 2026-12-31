package com.example.ui.screens.engine

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ApexDirection
import com.example.core.ChallengerSignal
import com.example.core.DualEngineConfluence
import com.example.core.EngineSnapshot
import com.example.core.QuantTournamentEngine
import com.example.core.TournamentStatus
import com.example.ui.components.MetricCell
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.IceCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.SlateMuted
import java.util.Locale

@Composable
internal fun ResearchV2V3LiveCard(snapshot: EngineSnapshot) {
    val v3 = snapshot.academicV3Signals
    val v2 = snapshot.orthogonalV2Signals
    val activeCount = v3.count { it.isActionable } + v2.count { it.isActionable }
    TerminalCard(
        borderColor = if (activeCount > 0) IceCyan.copy(alpha = 0.55f) else HairlineBorder,
        modifier = Modifier.testTag("research_v2_v3_live_card")
    ) {
        SectionHeader(
            title = "Riset V3 (3) & V2 Ortogonal (7) · H1",
            badge = if (v3.isEmpty() && v2.isEmpty()) "WARMUP" else "$activeCount AKTIF",
            badgeColor = if (activeCount > 0) EmeraldBuy else IceCyan
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "${snapshot.researchConsensusLabel} · Bagian dari 21 evaluasi backtest (3 V3 + 7 V2 + 11 Ortogonal).",
            style = MaterialTheme.typography.bodySmall,
            color = if (activeCount > 0) EmeraldBuy else InkSecondary,
            fontWeight = FontWeight.SemiBold
        )
        if (v3.isNotEmpty() || v2.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                v3.forEach { sig ->
                    val c = when {
                        sig.isActionable && sig.direction == ApexDirection.BUY -> EmeraldBuy
                        sig.isActionable && sig.direction == ApexDirection.SELL -> CrimsonSell
                        else -> InkTertiary
                    }
                    val bg = when {
                        sig.isActionable && sig.direction == ApexDirection.BUY -> EmeraldDim
                        sig.isActionable && sig.direction == ApexDirection.SELL -> CrimsonDim
                        else -> ElevatedGraphite
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ElevatedGraphite)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${sig.engineName} · V3",
                                style = MaterialTheme.typography.labelMedium,
                                color = InkPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                sig.readout,
                                style = MaterialTheme.typography.labelSmall,
                                color = InkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        StatusPill(text = if (sig.isActionable) sig.direction.label else "WAIT", color = c, bgColor = bg)
                    }
                }
                if (v2.isNotEmpty()) {
                    val v2Buy = v2.count { it.isActionable && it.direction == ApexDirection.BUY }
                    val v2Sell = v2.count { it.isActionable && it.direction == ApexDirection.SELL }
                    val v2Summary = buildString {
                        append("V2 Ortogonal: ")
                        append(if (v2Buy == 0 && v2Sell == 0) "7/7 netral" else "$v2Buy BUY · $v2Sell SELL")
                        val activeNames = v2.filter { it.isActionable }
                            .joinToString(", ") { "${it.engineName.substringBefore(" ")}:${it.direction.label.first()}" }
                        if (activeNames.isNotEmpty()) append(" ($activeNames)")
                    }
                    Text(
                        text = v2Summary,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                        color = IceCyan
                    )
                }
            }
        }
    }
}

@Composable
internal fun OrthogonalChallengersListCard(
    snapshot: EngineSnapshot,
    brokerPriceOffsetUsd: Double = 0.0
) {
    val signalsById = snapshot.tournamentSignals.associateBy { it.engineId }
    val liveById = snapshot.tournamentLiveRows.associateBy { it.engineId }
    val activeCount = snapshot.tournamentSignals.count { it.isActionable }

    val grouped = QuantTournamentEngine.ALL_IDS.groupBy { DualEngineConfluence.familyFor(it) }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.testTag("orthogonal_challengers_list")
    ) {
        TerminalCard(borderColor = BullionGold.copy(alpha = 0.45f)) {
            SectionHeader(
                title = "11 Mesin Sinyal Ortogonal Baru",
                badge = if (activeCount > 0) "$activeCount AKTIF" else "STANDBY",
                badgeColor = if (activeCount > 0) EmeraldBuy else IceCyan
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Seluruh mesin lama M15 V1 telah dihapus. Evaluasi live sekarang murni memakai 11 mesin statistik/mikrostruktur baru dalam 6 keluarga independen (kausal, tanpa lookahead).",
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary
            )
        }

        grouped.forEach { (family, ids) ->
            TerminalCard(contentPadding = 12) {
                SectionHeader(
                    title = family.label,
                    badge = "${ids.size} MESIN",
                    badgeColor = BullionGold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ids.forEach { id ->
                        val sig = signalsById[id]
                        val liveRow = liveById[id]
                        val (fallbackName, fallbackTag) = QuantTournamentEngine.metaFor(id)
                        OrthogonalEngineItem(
                            engineId = id,
                            engineName = sig?.engineName ?: fallbackName,
                            familyTag = sig?.familyTag ?: fallbackTag,
                            signal = sig,
                            status = liveRow?.status ?: TournamentStatus.WARMUP,
                            eliminationReason = liveRow?.eliminationReason,
                            brokerPriceOffsetUsd = brokerPriceOffsetUsd
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OrthogonalEngineItem(
    engineId: String,
    engineName: String,
    familyTag: String,
    signal: ChallengerSignal?,
    status: TournamentStatus,
    eliminationReason: String?,
    brokerPriceOffsetUsd: Double
) {
    val isElim = status == TournamentStatus.ELIMINATED
    val isActive = !isElim && signal?.isActionable == true
    val badgeColor: Color = when {
        isElim -> CrimsonSell
        isActive && signal?.direction == ApexDirection.BUY -> EmeraldBuy
        isActive && signal?.direction == ApexDirection.SELL -> CrimsonSell
        signal?.gateReason == "WARMUP" || signal == null -> SlateMuted
        else -> IceCyan
    }
    val badgeBg: Color = when {
        isElim -> CrimsonDim
        isActive && signal?.direction == ApexDirection.BUY -> EmeraldDim
        isActive && signal?.direction == ApexDirection.SELL -> CrimsonDim
        signal?.gateReason == "WARMUP" || signal == null -> ElevatedGraphite
        else -> GoldContainer
    }
    val badgeText = when {
        isElim -> "GUGUR"
        isActive && signal != null -> "${signal.direction.label} · ${signal.convictionPct}%"
        signal?.gateReason == "WARMUP" || signal == null -> "WARMUP"
        else -> "WAIT"
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = ElevatedGraphite,
        border = BorderStroke(
            1.dp,
            if (isActive) badgeColor.copy(alpha = 0.55f) else HairlineBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("orthogonal_engine_item_${engineId.lowercase(Locale.US)}")
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = engineName,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isElim) SlateMuted else InkPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = familyTag,
                        style = MaterialTheme.typography.labelSmall,
                        color = InkTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                StatusPill(text = badgeText, color = badgeColor, bgColor = badgeBg)
            }

            if (signal != null && signal.gateReason != "WARMUP") {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MetricCell(
                        label = signal.primaryMetricLabel,
                        value = signal.primaryMetricValue,
                        valueColor = if (isActive) badgeColor else InkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCell(
                        label = signal.secondaryMetricLabel,
                        value = signal.secondaryMetricValue,
                        valueColor = InkSecondary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (isActive && signal != null && signal.entryPrice > 0.0) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MetricCell(
                        label = "ENTRY",
                        value = String.format(Locale.US, "%.2f", signal.entryPrice + brokerPriceOffsetUsd),
                        valueColor = InkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCell(
                        label = "SL",
                        value = String.format(Locale.US, "%.2f", signal.stopLoss + brokerPriceOffsetUsd),
                        valueColor = CrimsonSell,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCell(
                        label = String.format(Locale.US, "TP1 (%.1fR)", signal.netRr),
                        value = String.format(Locale.US, "%.2f", signal.tp1Price + brokerPriceOffsetUsd),
                        valueColor = EmeraldBuy,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (isElim && !eliminationReason.isNullOrBlank()) {
                    "Gugur: $eliminationReason"
                } else {
                    signal?.rationale ?: "Menunggu evaluasi candle tertutup…"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (isElim) CrimsonSell.copy(alpha = 0.85f) else InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal fun directionBorderColor(direction: ApexDirection?, enabled: Boolean = true): Color = when {
    !enabled -> HairlineBorder
    direction == ApexDirection.BUY -> EmeraldBuy.copy(alpha = 0.55f)
    direction == ApexDirection.SELL -> CrimsonSell.copy(alpha = 0.55f)
    else -> HairlineBorder
}

internal fun directionBadgeColor(direction: ApexDirection?, fallback: Color = IceCyan): Color = when (direction) {
    ApexDirection.BUY -> EmeraldBuy
    ApexDirection.SELL -> CrimsonSell
    else -> fallback
}

internal fun statusBadgeBg(status: TournamentStatus): Color = when (status) {
    TournamentStatus.CHAMPION -> EmeraldDim
    TournamentStatus.SURVIVOR -> GoldContainer
    TournamentStatus.WARMUP -> AmberDim
    TournamentStatus.ELIMINATED -> CrimsonDim
}

internal fun statusBadgeFg(status: TournamentStatus): Color = when (status) {
    TournamentStatus.CHAMPION -> EmeraldBuy
    TournamentStatus.SURVIVOR -> AmberGate
    TournamentStatus.WARMUP -> IceCyan
    TournamentStatus.ELIMINATED -> CrimsonSell
}
