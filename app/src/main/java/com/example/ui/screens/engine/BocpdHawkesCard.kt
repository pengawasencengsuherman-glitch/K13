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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ApexDirection
import com.example.core.BocpdHawkesBacktestStats
import com.example.core.BocpdHawkesEngine
import com.example.core.BocpdHawkesSignal
import com.example.core.BocpdHeadToHeadReport
import com.example.core.EnginePerfStat
import com.example.core.EngineSnapshot
import com.example.ui.components.MetricCell
import com.example.ui.components.SectionHeader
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
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.SlateMuted
import java.util.Locale

@Composable
internal fun BocpdHawkesCard(
    snapshot: EngineSnapshot,
    h2hReport: BocpdHeadToHeadReport?,
    isRunningH2h: Boolean,
    onRunHeadToHead: () -> Unit,
    brokerPriceOffsetUsd: Double = 0.0
) {
    val sig: BocpdHawkesSignal? = snapshot.bocpdSignal

    val isActionable = sig?.isActionable == true
    val badgeText = when {
        sig == null || sig.gateReason == "WARMUP" -> "WARMUP"
        isActionable && sig.direction == ApexDirection.BUY -> "BUY · ${sig.convictionPct}%"
        isActionable && sig.direction == ApexDirection.SELL -> "SELL · ${sig.convictionPct}%"
        sig.isIsolatedSpike -> "FILTERED"
        else -> "WAIT"
    }
    val accentColor = when {
        isActionable && sig?.direction == ApexDirection.BUY -> EmeraldBuy
        isActionable && sig?.direction == ApexDirection.SELL -> CrimsonSell
        sig?.isIsolatedSpike == true -> AmberGate
        else -> BullionGold
    }
    val pillBg = when {
        isActionable && sig?.direction == ApexDirection.BUY -> EmeraldDim
        isActionable && sig?.direction == ApexDirection.SELL -> CrimsonDim
        sig?.isIsolatedSpike == true -> AmberDim
        else -> GoldContainer
    }

    TerminalCard(
        borderColor = accentColor.copy(alpha = 0.45f),
        modifier = Modifier.testTag("bocpd_hawkes_card")
    ) {
        SectionHeader(
            title = "${BocpdHawkesEngine.ENGINE_NAME} · Penantang Ortogonal",
            badge = badgeText,
            badgeColor = accentColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Kombinasi Change-Point (BOCPD) · Jump Cluster (Hawkes) · Skew Semivarians GK — kausal & guard gap akhir pekan.",
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = pillBg,
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = sig?.rationale ?: "Menunggu evaluasi candle H1 tertutup…",
                style = MaterialTheme.typography.bodySmall,
                color = InkPrimary,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MetricCell(
                label = "P(CP) 3-BAR",
                value = if (sig != null && sig.gateReason != "WARMUP") {
                    String.format(Locale.US, "%.0f%%", sig.changePointProb * 100.0)
                } else "—",
                valueColor = if ((sig?.changePointProb ?: 0.0) >= 0.30) BullionGold else InkPrimary,
                subtext = if (sig != null && sig.gateReason != "WARMUP") "rMAP ${sig.mapRunLength}" else "Warmup",
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "λ HAWKES",
                value = if (sig != null && sig.gateReason != "WARMUP") {
                    String.format(Locale.US, "%.2f", sig.hawkesLambda)
                } else "—",
                valueColor = when {
                    sig?.isIsolatedSpike == true -> AmberGate
                    (sig?.hawkesLambda ?: 0.0) >= 0.80 -> EmeraldBuy
                    else -> InkPrimary
                },
                subtext = if (sig != null && sig.gateReason != "WARMUP") "${sig.recentJumpCount} jump/6b" else "Warmup",
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "RS± SKEW",
                value = if (sig != null && sig.gateReason != "WARMUP") {
                    String.format(Locale.US, "%+.2f", sig.semivarianceSkew)
                } else "—",
                valueColor = when {
                    (sig?.semivarianceSkew ?: 0.0) >= 0.16 -> EmeraldBuy
                    (sig?.semivarianceSkew ?: 0.0) <= -0.16 -> CrimsonSell
                    else -> InkPrimary
                },
                subtext = if (sig != null && sig.gateReason != "WARMUP") {
                    String.format(Locale.US, "GK %.2f%%", sig.gkVolPct)
                } else "Warmup",
                modifier = Modifier.weight(1f)
            )
        }

        if (isActionable && sig != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MetricCell(
                    label = "ENTRY",
                    value = String.format(Locale.US, "%.2f", sig.entryPrice + brokerPriceOffsetUsd),
                    valueColor = InkPrimary,
                    subtext = String.format(Locale.US, "Net %.2fR", sig.netRr),
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = "SL",
                    value = String.format(Locale.US, "%.2f", sig.stopLoss + brokerPriceOffsetUsd),
                    valueColor = CrimsonSell,
                    subtext = String.format(Locale.US, "-$%.1f", sig.riskUsd),
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = "TP1 / TP2",
                    value = String.format(Locale.US, "%.1f", sig.tp1Price + brokerPriceOffsetUsd),
                    valueColor = EmeraldBuy,
                    subtext = String.format(Locale.US, "TP2 %.1f", sig.tp2Price + brokerPriceOffsetUsd),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "STATUS SHADOW LIVE",
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        ShadowStatMiniBox(
            title = "BOCPD-H",
            stat = snapshot.bocpdShadowStat,
            openDir = snapshot.bocpdOpenShadowDir,
            openBe = snapshot.bocpdOpenShadowBe,
            highlightColor = BullionGold,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = onRunHeadToHead,
            enabled = !isRunningH2h,
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = GoldContainer,
                contentColor = BullionGold,
                disabledContainerColor = ElevatedGraphite,
                disabledContentColor = SlateMuted
            ),
            border = BorderStroke(1.dp, BullionGold.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("bocpd_run_h2h_button")
        ) {
            if (isRunningH2h) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = BullionGold
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Menjalankan Walk-Forward 1×/2×…", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            } else {
                Text("Uji Walk-Forward BOCPD-H (1× / 2× Biaya)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
        }

        if (h2hReport != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ElevatedGraphite)
                    .padding(10.dp)
                    .testTag("bocpd_h2h_report_box")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Dataset: ${h2hReport.datasetLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkSecondary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    BacktestHeaderRow()
                    BocpdStatRow(label = "BOCPD 1×", s = h2hReport.bocpd1x, accent = BullionGold)
                    BocpdStatRow(label = "BOCPD 2×", s = h2hReport.bocpd2x, accent = AmberGate)
                    Text(
                        text = h2hReport.note,
                        style = MaterialTheme.typography.labelSmall,
                        color = InkTertiary
                    )
                }
            }
        }
    }
}

@Composable
private fun ShadowStatMiniBox(
    title: String,
    stat: EnginePerfStat,
    openDir: String?,
    openBe: Boolean,
    highlightColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    val wr = if (stat.totalDecisive > 0) (stat.wins.toDouble() / stat.totalDecisive) * 100.0 else 0.0
    val netColor = when {
        stat.totalAll == 0 -> SlateMuted
        stat.netR > 0.0 -> EmeraldBuy
        stat.netR < 0.0 -> CrimsonSell
        else -> BullionGold
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = ElevatedGraphite,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.labelSmall, color = highlightColor, fontWeight = FontWeight.Bold)
                if (openDir != null) {
                    Text(
                        text = if (openBe) "$openDir·BE" else "LIVE $openDir",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (openDir == "BUY") EmeraldBuy else CrimsonSell,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (stat.totalAll > 0) String.format(Locale.US, "%+.2fR", stat.netR) else "—",
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFont),
                color = netColor,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (stat.totalAll > 0) {
                    String.format(Locale.US, "WR %.0f%% · %d trade", wr, stat.totalAll)
                } else "0 closed shadow",
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BacktestHeaderRow() {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text("Model", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(1.2f))
        Text("N", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(0.55f))
        Text("WR", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(0.75f))
        Text("NetR", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(0.95f))
        Text("PF", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(0.65f))
        Text("DD", style = MaterialTheme.typography.labelSmall, color = InkTertiary, modifier = Modifier.weight(0.75f))
    }
}

@Composable
private fun BocpdStatRow(
    label: String,
    s: BocpdHawkesBacktestStats,
    accent: androidx.compose.ui.graphics.Color
) {
    GenericStatRow(
        label = label,
        trades = s.trades,
        wrPct = s.winRatePct,
        netR = s.netR,
        pf = s.profitFactor,
        maxDd = s.maxDrawdownR,
        accent = accent
    )
}

@Composable
private fun GenericStatRow(
    label: String,
    trades: Int,
    wrPct: Double,
    netR: Double,
    pf: Double,
    maxDd: Double,
    accent: androidx.compose.ui.graphics.Color
) {
    val netColor = when {
        trades == 0 -> SlateMuted
        netR > 0.0 -> EmeraldBuy
        netR < 0.0 -> CrimsonSell
        else -> BullionGold
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.2f)
        )
        Text(
            "$trades",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
            color = InkPrimary,
            modifier = Modifier.weight(0.55f)
        )
        Text(
            if (trades > 0) String.format(Locale.US, "%.0f%%", wrPct) else "—",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
            color = InkPrimary,
            modifier = Modifier.weight(0.75f)
        )
        Text(
            if (trades > 0) String.format(Locale.US, "%+.1f", netR) else "—",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont, fontWeight = FontWeight.Bold),
            color = netColor,
            modifier = Modifier.weight(0.95f)
        )
        Text(
            if (trades > 0) String.format(Locale.US, "%.2f", pf) else "—",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
            color = InkPrimary,
            modifier = Modifier.weight(0.65f)
        )
        Text(
            if (trades > 0) String.format(Locale.US, "%.1f", maxDd) else "—",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
            color = InkSecondary,
            modifier = Modifier.weight(0.75f)
        )
    }
}
