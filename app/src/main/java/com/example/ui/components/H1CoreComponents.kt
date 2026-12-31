package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ApexDirection
import com.example.core.EngineConfig
import com.example.core.H1CoreStatus
import com.example.core.H1CoreVerdict
import com.example.core.QuickLotCalculator
import com.example.core.SignalCopyFormatter
import com.example.core.WalkForwardQuartileSummary
import kotlinx.coroutines.delay
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.ChampagneGold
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

/**
 * Kartu Core-4 Inti H1 Setara Fixed-TP1 (VOLTGT-T V1 · APEX-Q V2 · STRAT-X V2 · PULSE-V V2)
 * dengan gate ADX(14), EMA480 Macro-Bear, stres biaya 2x, auto-lot anti-Martingale, dan salin MT4/MT5.
 */
@Composable
fun H1CoreVerdictCard(
    verdict: H1CoreVerdict,
    brokerPriceOffsetUsd: Double = 0.0,
    muteM15V1Alerts: Boolean = true,
    config: EngineConfig? = null,
    onClickDetails: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val (accent, accentBg) = when (verdict.status) {
        H1CoreStatus.BUY_H1 -> EmeraldBuy to EmeraldDim
        H1CoreStatus.SELL_H1 -> CrimsonSell to CrimsonDim
        H1CoreStatus.SIAGA_H1,
        H1CoreStatus.FILTERED_CHOP,
        H1CoreStatus.FILTERED_COUNTER_TREND -> AmberGate to AmberDim
        H1CoreStatus.COST_STRESS_BLOCKED -> CrimsonSell to CrimsonDim
        H1CoreStatus.NEUTRAL -> IceCyan to ElevatedGraphite
    }

    TerminalCard(
        borderColor = accent.copy(alpha = 0.55f),
        modifier = modifier
            .then(
                if (onClickDetails != null) {
                    Modifier
                        .heightIn(min = 48.dp)
                        .clickable { onClickDetails() }
                } else Modifier
            )
            .testTag("h1_core_verdict_card")
    ) {
        SectionHeader(
            title = "Inti H1 Core-4 (SL 4.0× · TP1 2.5R)",
            badge = verdict.status.label,
            badgeColor = accent
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = verdict.headline,
            style = MaterialTheme.typography.titleSmall,
            color = accent,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = verdict.reason,
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (verdict.members.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            verdict.members.chunked(2).forEachIndexed { rowIdx, pair ->
                if (rowIdx > 0) Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    pair.forEach { m ->
                        val mc = when {
                            m.isActionable && m.direction == ApexDirection.BUY -> EmeraldBuy
                            m.isActionable && m.direction == ApexDirection.SELL -> CrimsonSell
                            else -> InkTertiary
                        }
                        val mbg = when {
                            m.isActionable && m.direction == ApexDirection.BUY -> EmeraldDim
                            m.isActionable && m.direction == ApexDirection.SELL -> CrimsonDim
                            else -> ElevatedGraphite
                        }
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            color = mbg,
                            border = BorderStroke(1.dp, mc.copy(alpha = if (m.isActionable) 0.55f else 0.25f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = m.shortName,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = InkPrimary,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (m.isActionable) m.direction.label else "WAIT",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = mc,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MetricCell(
                label = "ADX14 / ER20",
                value = String.format(Locale.US, "%.1f / %.2f", verdict.regime.adx14, verdict.regime.er20),
                valueColor = if (verdict.regime.adx14 >= 30.0) EmeraldBuy else InkSecondary,
                subtext = if (verdict.regime.adx14 >= 30.0) "KUAT" else "RINGAN",
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "EMA${verdict.regime.emaMacroPeriodUsed} Makro",
                value = verdict.regime.emaBiasLabel,
                valueColor = when (verdict.regime.emaBiasLabel) {
                    "BULLISH" -> EmeraldBuy
                    "MACRO BEAR", "BEARISH" -> CrimsonSell
                    else -> InkSecondary
                },
                subtext = if (verdict.regime.emaMacro > 0.0) {
                    String.format(Locale.US, "%.1f", verdict.regime.emaMacro + brokerPriceOffsetUsd)
                } else "—",
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "Biaya 2×/SL",
                value = String.format(Locale.US, "%.1f%%", verdict.regime.cost2xToSlRatio * 100.0),
                valueColor = if (verdict.regime.passesCost2xStress) EmeraldBuy else CrimsonSell,
                subtext = if (verdict.regime.passesCost2xStress) "LOLOS" else "BLOK",
                modifier = Modifier.weight(1f)
            )
        }

        if (verdict.entryPrice != null && verdict.stopLoss != null && verdict.tp1Price != null) {
            val lotPreview = remember(verdict.entryPrice, verdict.stopLoss, config) {
                config?.let { QuickLotCalculator.compute(it.equityUsd, verdict.entryPrice, verdict.stopLoss, it) }
            }
            val copyCtx = LocalContext.current
            var copiedCore by remember(verdict.entryPrice, verdict.stopLoss, verdict.tp1Price) { mutableStateOf(false) }
            LaunchedEffect(copiedCore) {
                if (copiedCore) {
                    delay(1600L)
                    copiedCore = false
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(accentBg.copy(alpha = 0.65f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        "E %.2f · SL %.2f · TP1 %.2f",
                        verdict.entryPrice + brokerPriceOffsetUsd,
                        verdict.stopLoss + brokerPriceOffsetUsd,
                        verdict.tp1Price + brokerPriceOffsetUsd
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = ChampagneGold,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = String.format(Locale.US, "2× %.2fR", verdict.netRr2x),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            }
            if (lotPreview != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(ElevatedGraphite)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (lotPreview.isValid) {
                            String.format(Locale.US, "Lot Aman %.2f (%.2f%% · $%.2f)", lotPreview.lots, lotPreview.riskPctApplied, lotPreview.riskUsd)
                        } else {
                            String.format(Locale.US, "Lot < min (risiko %.2f%% · SL $%.1f)", lotPreview.riskPctApplied, lotPreview.slDistanceUsd)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                        color = if (lotPreview.isValid) IceCyan else AmberGate,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    val txt = SignalCopyFormatter.formatLevels(
                        headline = "Core-4 H1 ${verdict.direction.label}",
                        entry = verdict.entryPrice,
                        stopLoss = verdict.stopLoss,
                        tp1 = verdict.tp1Price,
                        lots = lotPreview?.takeIf { it.isValid }?.lots,
                        netRr = verdict.netRr2x,
                        zoneText = null,
                        brokerPriceOffsetUsd = brokerPriceOffsetUsd
                    )
                    val cm = copyCtx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("GoldNote XAU Core-4", txt))
                    copiedCore = true
                },
                border = BorderStroke(1.dp, (if (copiedCore) EmeraldBuy else BullionGold).copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("copy_h1_core_setup_button")
            ) {
                Icon(
                    imageVector = if (copiedCore) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    tint = if (copiedCore) EmeraldBuy else BullionGold,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (copiedCore) "Setup Core-4 Tersalin" else "Salin Setup Core-4 + Lot Aman",
                    color = if (copiedCore) EmeraldBuy else BullionGold,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedGraphite)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (muteM15V1Alerts) Icons.Rounded.Shield else Icons.Rounded.Warning,
                contentDescription = "Status alert M15 V1",
                tint = if (muteM15V1Alerts) IceCyan else AmberGate,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = if (muteM15V1Alerts) {
                    "M15 V1: Shadow / Riset · Notifikasi & suara V1 disenyapkan."
                } else {
                    "M15 V1: Alert aktif (peringatan: PF historis 2023–2025 < 1.0)."
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (muteM15V1Alerts) InkSecondary else AmberGate,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Banner peringatan pemisah antara mesin Inti H1 dan kelompok M15 V1 (Shadow / Riset).
 */
@Composable
fun M15V1ShadowBanner(
    muteM15V1Alerts: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("m15_v1_shadow_banner"),
        shape = RoundedCornerShape(12.dp),
        color = AmberDim,
        border = BorderStroke(1.dp, AmberGate.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = "Peringatan mesin M15 V1 shadow-only",
                tint = AmberGate,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "M15 V1 · SHADOW / RISET ONLY",
                    style = MaterialTheme.typography.labelMedium,
                    color = AmberGate,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Uji historis 2023–2025 (52.506 bar): seluruh mesin M15 V1 rugi pasca-biaya (PF 0.77–0.87). " +
                        if (muteM15V1Alerts) "Alert V1 disenyapkan secara default — gunakan hanya untuk observasi."
                        else "Alert V1 sedang aktif manual dari tab Kontrol.",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkPrimary
                )
            }
        }
    }
}

/**
 * Kartu hasil Walk-Forward Kuartil (Q1–Q4), Top-3/Top-5 Removal, dan Block-Bootstrap L95.
 */
@Composable
fun WalkForwardQuartileCard(
    summary: WalkForwardQuartileSummary,
    modifier: Modifier = Modifier
) {
    val gateOk = summary.passesStrictGate
    val accent = if (gateOk) EmeraldBuy else AmberGate
    TerminalCard(
        borderColor = accent.copy(alpha = 0.45f),
        modifier = modifier.testTag("walk_forward_quartile_card")
    ) {
        SectionHeader(
            title = "Walk-Forward Kuartil (${String.format(Locale.US, "%.0f× Biaya", summary.costMultiplier)})",
            badge = "${summary.positiveFolds}/4 POSITIF",
            badgeColor = accent
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "${summary.engineScopeLabel} · N=${summary.totalTrades} trade · Net ${String.format(Locale.US, "%+.2fR", summary.totalNetR)}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
            color = InkSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))

        if (summary.folds.size == 4) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                summary.folds.take(2).forEach { q -> QuartileCell(q, Modifier.weight(1f)) }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                summary.folds.drop(2).take(2).forEach { q -> QuartileCell(q, Modifier.weight(1f)) }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricCell(
                label = "Top-3 Rem.",
                value = String.format(Locale.US, "%+.2fR", summary.top3RemovedNetR),
                valueColor = if (summary.top3RemovedNetR > 0.0) EmeraldBuy else CrimsonSell,
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "Top-5 Rem.",
                value = String.format(Locale.US, "%+.2fR", summary.top5RemovedNetR),
                valueColor = if (summary.top5RemovedNetR > 0.0) EmeraldBuy else CrimsonSell,
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "Boot L95",
                value = String.format(Locale.US, "%+.3fR", summary.bootstrapL95ExpR),
                valueColor = if (summary.bootstrapL95ExpR > 0.0) EmeraldBuy else CrimsonSell,
                subtext = "blk=${summary.bootstrapBlockSize}",
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (gateOk) EmeraldDim else AmberDim)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (gateOk) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                contentDescription = if (gateOk) "Lolos uji ketahanan" else "Belum lolos uji ketahanan",
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = if (gateOk) {
                    "LOLOS uji ketat: N≥200, ≥3/4 kuartil +, Top-3 Rem >0, Boot L95 >0."
                } else {
                    "BELUM LOLOS uji ketat (syarat: N≥200 · ≥3/4 Q+ · Top-3 Rem >0 · Boot L95 >0)."
                },
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun QuartileCell(
    q: com.example.core.QuartileFoldMetric,
    modifier: Modifier = Modifier
) {
    val c = when {
        q.trades == 0 -> InkTertiary
        q.netR > 0.0 -> EmeraldBuy
        else -> CrimsonSell
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = ElevatedGraphite,
        border = BorderStroke(1.dp, if (q.netR > 0.0) EmeraldBuy.copy(alpha = 0.35f) else HairlineBorder)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(q.label, style = MaterialTheme.typography.labelSmall, color = BullionGold, fontWeight = FontWeight.Bold)
                Text("${q.trades}t", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont), color = InkTertiary)
            }
            Text(
                text = String.format(Locale.US, "%+.2fR", q.netR),
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFont),
                color = c,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = String.format(Locale.US, "WR %.0f%% · PF %.2f", q.winRatePct, q.profitFactor),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = InkSecondary,
                maxLines = 1
            )
        }
    }
}
