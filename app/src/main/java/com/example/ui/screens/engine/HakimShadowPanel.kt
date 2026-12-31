package com.example.ui.screens.engine

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ApexDirection
import com.example.core.EngineSnapshot
import com.example.core.HakimConfig
import com.example.core.HakimDecision
import com.example.core.HakimShadowFilter
import com.example.core.SignalDirection
import com.example.core.XauCommittee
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
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun HakimShadowPanel(snapshot: EngineSnapshot) {
    var selectedThreshold by rememberSaveable { mutableStateOf(0.15) }
    var useDoubleCost by rememberSaveable { mutableStateOf(false) }

    val baseCost = snapshot.activeSignal?.spreadAtSignal
        ?: snapshot.quote?.spreadPrice
        ?: Double.NaN
    val effectiveCost = if (baseCost.isFinite() && baseCost >= 0.0) {
        if (useDoubleCost) baseCost * 2.0 else baseCost
    } else Double.NaN
    val slDistance = snapshot.activeSignal?.let { abs(it.entryPrice - it.stopLoss) }
        ?: (snapshot.indicators.atrM15 * 1.5).takeIf { it.isFinite() && it > 0.0 }
        ?: Double.NaN

    val votes = remember(snapshot) { XauCommittee.buildHakimVotes(snapshot) }
    val verdict = remember(votes, effectiveCost, slDistance, snapshot.regime, snapshot.candlesM15, selectedThreshold) {
        HakimShadowFilter.evaluate(
            votes = votes,
            costPerOzUsd = effectiveCost,
            slDistancePrice = slDistance,
            closedBarRegime = snapshot.regime,
            isClosedBarRegime = XauCommittee.isClosedM15BarRegime(snapshot),
            config = HakimConfig(maxCostToSlRatio = selectedThreshold, shadowMode = true)
        )
    }

    val decisionColor = when (verdict.decision) {
        HakimDecision.ALLOW -> EmeraldBuy
        HakimDecision.WAIT -> AmberGate
        HakimDecision.REJECT -> CrimsonSell
    }
    val decisionBg = when (verdict.decision) {
        HakimDecision.ALLOW -> EmeraldDim
        HakimDecision.WAIT -> AmberDim
        HakimDecision.REJECT -> CrimsonDim
    }

    TerminalCard(
        borderColor = decisionColor.copy(alpha = 0.5f),
        modifier = Modifier.testTag("hakim_shadow_panel")
    ) {
        SectionHeader(
            title = "Panel Penyaring HAKIM (Bayangan)",
            badge = verdict.decision.label,
            badgeColor = decisionColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = verdict.reason,
            style = MaterialTheme.typography.bodySmall,
            color = decisionColor,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Mode bayangan baca-saja (tidak mengubah alert live). 1 suara per keluarga strategi; konflik internal dinetralkan otomatis.",
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary
        )

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MetricCell(
                label = "Biaya / SL",
                value = if (verdict.costToSlRatio.isFinite()) {
                    String.format(Locale.US, "%.3f", verdict.costToSlRatio)
                } else "N/A",
                modifier = Modifier.weight(1f),
                valueColor = if (verdict.costToSlRatio.isFinite() && verdict.costToSlRatio <= selectedThreshold) EmeraldBuy else CrimsonSell,
                subtext = String.format(Locale.US, "Batas ≤ %.2f", selectedThreshold)
            )
            MetricCell(
                label = "Keluarga Sepakat",
                value = "${verdict.agreeingFamilyCount}/${verdict.familyVotes.size}",
                modifier = Modifier.weight(1f),
                valueColor = BullionGold,
                subtext = "${verdict.conflictingFamilyCount} konflik"
            )
            MetricCell(
                label = "E Ciut (k=50)",
                value = String.format(Locale.US, "%+.2fR", verdict.avgShrunkExpectancyR),
                modifier = Modifier.weight(1f),
                valueColor = if (verdict.avgShrunkExpectancyR > 0.0) EmeraldBuy else IceCyan,
                subtext = "n/(n+50)"
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Uji Sensitivitas Ambang Biaya/SL (Sweep)",
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            HakimShadowFilter.DEFAULT_COST_THRESHOLDS.forEach { thr ->
                val selected = abs(selectedThreshold - thr) < 0.001
                Surface(
                    onClick = { selectedThreshold = thr },
                    shape = RoundedCornerShape(8.dp),
                    color = if (selected) GoldContainer else ElevatedGraphite,
                    border = BorderStroke(1.dp, if (selected) BullionGold else HairlineBorder),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("hakim_threshold_${String.format(Locale.US, "%.2f", thr).replace(".", "")}")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                        Text(
                            text = String.format(Locale.US, "≤ %.2f", thr),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = if (selected) BullionGold else InkSecondary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(false to "Biaya 1× (Normal)", true to "Biaya 2× (Stres)").forEach { (is2x, label) ->
                val selected = useDoubleCost == is2x
                Surface(
                    onClick = { useDoubleCost = is2x },
                    shape = RoundedCornerShape(8.dp),
                    color = if (selected) (if (is2x) AmberDim else EmeraldDim) else ElevatedGraphite,
                    border = BorderStroke(1.dp, if (selected) (if (is2x) AmberGate else EmeraldBuy) else HairlineBorder),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(if (is2x) "hakim_cost_2x" else "hakim_cost_1x")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) (if (is2x) AmberGate else EmeraldBuy) else InkSecondary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        if (verdict.familyVotes.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Suara Per Keluarga Strategi (${votes.size} sinyal aktif)",
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                verdict.familyVotes.forEach { fv ->
                    val fvColor = when {
                        fv.hasInternalConflict -> AmberGate
                        fv.direction == SignalDirection.BUY -> EmeraldBuy
                        fv.direction == SignalDirection.SELL -> CrimsonSell
                        else -> InkTertiary
                    }
                    val fvBg = when {
                        fv.hasInternalConflict -> AmberDim
                        fv.direction == SignalDirection.BUY -> EmeraldDim
                        fv.direction == SignalDirection.SELL -> CrimsonDim
                        else -> ElevatedGraphite
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ElevatedGraphite)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = fv.family.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = InkPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${fv.engineCount} mesin · skor rata-rata ${fv.avgScore}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                color = InkTertiary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        StatusPill(
                            text = when {
                                fv.hasInternalConflict -> "KONFLIK"
                                fv.direction != null -> fv.direction.label
                                else -> "NETRAL"
                            },
                            color = fvColor,
                            bgColor = fvBg
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(decisionBg.copy(alpha = 0.55f))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Gerbang aktivasi live HAKIM: minimal ${HakimShadowFilter.MIN_OOS_TRADES_FOR_ACTIVATION} transaksi OOS & PF biaya 2× > ${HakimShadowFilter.MIN_PF_AT_2X_COST}.",
                style = MaterialTheme.typography.labelSmall,
                color = InkPrimary
            )
        }
    }
}
