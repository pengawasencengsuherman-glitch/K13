package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import com.example.core.ApexDirection
import com.example.core.ApkAuditGrade
import com.example.core.ApkSyncAudit
import com.example.core.AuditSeverity
import com.example.core.AurumMetaSignal
import com.example.core.MetaEdgeBacktestReport
import com.example.core.MetaEdgeBacktestStats
import com.example.core.MetaEdgeVerdict
import com.example.core.SyncAuditCheck
import com.example.ui.theme.AmberDim
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CarbonSurface
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.SlateMuted
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

@Composable
fun AurumMetaCockpitCard(
    meta: AurumMetaSignal,
    brokerPriceOffsetUsd: Double = 0.0,
    compactMode: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1800L)
            copied = false
        }
    }

    val accentTarget = when (meta.verdict) {
        MetaEdgeVerdict.STRONG_BUY, MetaEdgeVerdict.BUY_SETUP -> EmeraldBuy
        MetaEdgeVerdict.STRONG_SELL, MetaEdgeVerdict.SELL_SETUP -> CrimsonSell
        MetaEdgeVerdict.BLOCKED_COST, MetaEdgeVerdict.BLOCKED_SAFETY, MetaEdgeVerdict.BLOCKED_SESSION -> BullionGold
        MetaEdgeVerdict.WAIT_CONFLICT -> ChampagneGold
        else -> SlateMuted
    }
    val accent by animateColorAsState(accentTarget, animationSpec = tween(260), label = "meta_accent")
    val pillBg = when (meta.verdict) {
        MetaEdgeVerdict.STRONG_BUY, MetaEdgeVerdict.BUY_SETUP -> EmeraldDim
        MetaEdgeVerdict.STRONG_SELL, MetaEdgeVerdict.SELL_SETUP -> CrimsonDim
        else -> AmberDim
    }
    val off = if (brokerPriceOffsetUsd.isFinite()) brokerPriceOffsetUsd.coerceIn(-5.0, 5.0) else 0.0

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CarbonSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.48f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("aurum_meta_cockpit_card")
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.linearGradient(
                        colors = listOf(accent.copy(alpha = 0.11f), CarbonSurface, ElevatedGraphite.copy(alpha = 0.65f)),
                        start = Offset(0f, 0f),
                        end = Offset(900f, 650f)
                    )
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "AURA-XAU Meta-Edge",
                            tint = BullionGold,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "AURA-XAU · META-EDGE 4-SUMBU",
                            style = MaterialTheme.typography.labelSmall,
                            color = BullionGold,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = pillBg,
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.65f))
                        ) {
                            Text(
                                text = meta.verdict.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = accent,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Text(
                            text = String.format(Locale.US, "Edge %+d · %d%%", meta.edgeScore, meta.confidencePct),
                            fontFamily = MonoFont,
                            style = MaterialTheme.typography.labelMedium,
                            color = InkPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                IconButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("AURA-XAU", meta.formatTradeBlueprint(off)))
                        copied = true
                    },
                    modifier = Modifier.testTag("meta_edge_copy_button")
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = "Salin rencana trade Meta-Edge",
                        tint = if (copied) EmeraldBuy else BullionGold,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // 4-Axis Radar + Key Readings
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!compactMode || meta.ready) {
                    MetaEdgeDiamondRadar(
                        efficiency = meta.efficiencyAxis,
                        liquidity = meta.liquidityAxis,
                        friction = meta.frictionAxis,
                        coherence = meta.coherenceAxis,
                        accent = accent,
                        modifier = Modifier.size(92.dp)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AxisStatLine("Efisiensi · VR4", String.format(Locale.US, "%+d (VR %.2f)", meta.efficiencyAxis, meta.varianceRatio4), meta.efficiencyAxis)
                    AxisStatLine("Likuiditas · CLV", String.format(Locale.US, "%+d", meta.liquidityAxis), meta.liquidityAxis)
                    AxisStatLine("Friksi · BE WR", String.format(Locale.US, "%+d (%.0f%%/%.0f%%)", meta.frictionAxis, meta.breakevenWr1xPct, meta.breakevenWr2xPct), meta.frictionAxis)
                    AxisStatLine("Koherensi", String.format(Locale.US, "%+d · %d/%d kel", meta.coherenceAxis, meta.alignedFamilies, meta.totalFamilies), meta.coherenceAxis)
                }
            }

            // Trade Blueprint strip when actionable
            if (meta.isActionable && meta.entryPrice > 0.0) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ElevatedGraphite,
                    border = BorderStroke(1.dp, HairlineBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            LevelChip("ENTRY", meta.entryPrice + off, InkPrimary)
                            LevelChip("SL", meta.stopLoss + off, CrimsonSell)
                            LevelChip("TP1", meta.tp1Price + off, EmeraldBuy)
                            LevelChip("TP2", meta.tp2Price + off, BullionGold)
                        }
                        Text(
                            text = String.format(
                                Locale.US,
                                "Net %.2fR (2× %.2fR) · Risiko %.2f%% (¼-Kelly %.2f%%) · Vol %s (%.2f×)",
                                meta.netRr1x,
                                meta.netRr2x,
                                meta.recommendedRiskPct,
                                meta.quarterKellyPct,
                                meta.volRegime.label,
                                meta.volRatio
                            ),
                            fontFamily = MonoFont,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Text(
                text = meta.rationale,
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (meta.isActionable && meta.direction != ApexDirection.NEUTRAL) {
                Text(
                    text = "Batal: ${meta.formattedInvalidationNote(off)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AxisStatLine(label: String, value: String, score: Int) {
    val valColor = when {
        score >= 25 -> EmeraldBuy
        score <= -25 -> CrimsonSell
        else -> InkPrimary
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            fontFamily = MonoFont,
            style = MaterialTheme.typography.labelSmall,
            color = valColor,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun LevelChip(label: String, price: Double, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = InkTertiary)
        Text(
            text = String.format(Locale.US, "%.2f", price),
            fontFamily = MonoFont,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun MetaEdgeDiamondRadar(
    efficiency: Int,
    liquidity: Int,
    friction: Int,
    coherence: Int,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = (minOf(size.width, size.height) * 0.42f).coerceAtLeast(10f)

        // Outer & mid diamond grid
        listOf(1.0f, 0.5f).forEach { scale ->
            val p = Path().apply {
                moveTo(cx, cy - r * scale)
                lineTo(cx + r * scale, cy)
                lineTo(cx, cy + r * scale)
                lineTo(cx - r * scale, cy)
                close()
            }
            drawPath(p, color = HairlineBorder, style = Stroke(width = 1.4f))
        }
        drawLine(HairlineBorder, Offset(cx, cy - r), Offset(cx, cy + r), strokeWidth = 1f)
        drawLine(HairlineBorder, Offset(cx - r, cy), Offset(cx + r, cy), strokeWidth = 1f)

        fun norm(v: Int): Float = (0.18f + (abs(v).coerceIn(0, 100) / 100f) * 0.82f)
        val top = Offset(cx, cy - r * norm(efficiency))
        val right = Offset(cx + r * norm(liquidity), cy)
        val bottom = Offset(cx, cy + r * norm(friction))
        val left = Offset(cx - r * norm(coherence), cy)

        val shape = Path().apply {
            moveTo(top.x, top.y)
            lineTo(right.x, right.y)
            lineTo(bottom.x, bottom.y)
            lineTo(left.x, left.y)
            close()
        }
        drawPath(shape, color = accent.copy(alpha = 0.24f))
        drawPath(shape, color = accent, style = Stroke(width = 2.6f))
        fun axisDotColor(v: Int): Color = when {
            v >= 20 -> EmeraldBuy
            v <= -20 -> CrimsonSell
            else -> SlateMuted
        }
        listOf(
            top to efficiency,
            right to liquidity,
            bottom to friction,
            left to coherence
        ).forEach { (pt, v) ->
            drawCircle(color = CarbonSurface, radius = 5.2f, center = pt)
            drawCircle(color = axisDotColor(v), radius = 3.8f, center = pt)
        }
    }
}

@Composable
fun ApkSyncAuditCard(
    audit: ApkSyncAudit,
    modifier: Modifier = Modifier
) {
    val gradeColor = when (audit.grade) {
        ApkAuditGrade.READY -> EmeraldBuy
        ApkAuditGrade.CAUTION -> BullionGold
        ApkAuditGrade.HOLD -> CrimsonSell
    }
    val gradeBg = when (audit.grade) {
        ApkAuditGrade.READY -> EmeraldDim
        ApkAuditGrade.CAUTION -> AmberDim
        ApkAuditGrade.HOLD -> CrimsonDim
    }

    TerminalCard(
        contentPadding = 14,
        modifier = modifier
            .fillMaxWidth()
            .testTag("apk_sync_audit_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = "Audit sinkronisasi APK",
                        tint = gradeColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Audit Validasi · Kalibrasi · Sinkronisasi",
                            style = MaterialTheme.typography.titleSmall,
                            color = InkPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = audit.summary,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = gradeBg,
                    border = BorderStroke(1.dp, gradeColor.copy(alpha = 0.6f))
                ) {
                    Text(
                        text = "${audit.healthScore}/100 · ${audit.grade.label}",
                        fontFamily = MonoFont,
                        style = MaterialTheme.typography.labelSmall,
                        color = gradeColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { (audit.healthScore / 100f).coerceIn(0f, 1f) },
                color = gradeColor,
                trackColor = ElevatedGraphite,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )

            audit.checks.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pair.forEach { chk ->
                        AuditCheckTile(check = chk, modifier = Modifier.weight(1f))
                    }
                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun AuditCheckTile(check: SyncAuditCheck, modifier: Modifier = Modifier) {
    val (fg, icon) = when (check.status) {
        AuditSeverity.PASS -> EmeraldBuy to Icons.Rounded.CheckCircle
        AuditSeverity.WARN -> BullionGold to Icons.Rounded.Warning
        AuditSeverity.FAIL -> CrimsonSell to Icons.Rounded.ErrorOutline
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = ElevatedGraphite,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.30f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = check.status.name,
                    tint = fg,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = check.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = InkPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = check.valueText,
                fontFamily = MonoFont,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = check.hint,
                style = MaterialTheme.typography.labelSmall,
                color = InkTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun SyncAuditCompactBar(
    audit: ApkSyncAudit,
    onClickDetail: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gradeColor = when (audit.grade) {
        ApkAuditGrade.READY -> EmeraldBuy
        ApkAuditGrade.CAUTION -> BullionGold
        ApkAuditGrade.HOLD -> CrimsonSell
    }
    val gradeBg = when (audit.grade) {
        ApkAuditGrade.READY -> EmeraldDim
        ApkAuditGrade.CAUTION -> AmberDim
        ApkAuditGrade.HOLD -> CrimsonDim
    }
    val issueCount = audit.checks.count { it.status != AuditSeverity.PASS }
    val statusNote = when {
        audit.checks.isEmpty() -> "Audit sinkronisasi sedang memuat..."
        issueCount == 0 -> "${audit.checks.size}/${audit.checks.size} cek valid"
        else -> "$issueCount catatan · tap detail"
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = gradeBg.copy(alpha = 0.52f),
        border = BorderStroke(1.dp, gradeColor.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClickDetail() }
            .testTag("sync_audit_compact_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.VerifiedUser,
                contentDescription = "Status audit sinkronisasi",
                tint = gradeColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "Audit ${audit.healthScore}/100 · ${audit.grade.label}",
                fontFamily = MonoFont,
                style = MaterialTheme.typography.labelMedium,
                color = gradeColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = statusNote,
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "Detail",
                style = MaterialTheme.typography.labelSmall,
                color = BullionGold,
                fontWeight = FontWeight.Bold
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Buka detail audit di tab Engine",
                tint = BullionGold,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun MetaEdgeBacktestCard(
    report: MetaEdgeBacktestReport?,
    isRunning: Boolean,
    onRunBacktest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val verdictColor = when (report?.verdict) {
        "TERBUKTI" -> EmeraldBuy
        "MARGINAL" -> BullionGold
        "BELUM TERBUKTI" -> CrimsonSell
        else -> SlateMuted
    }
    TerminalCard(
        contentPadding = 14,
        modifier = modifier
            .fillMaxWidth()
            .testTag("meta_edge_backtest_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Assessment,
                        contentDescription = "Backtest AURA-XAU Meta-Edge",
                        tint = BullionGold,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Backtest Walk-Forward · Meta-Edge",
                            style = MaterialTheme.typography.titleSmall,
                            color = InkPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = report?.datasetLabel ?: "Uji kausal H1 (biaya 1× vs 2× · TP1 BE + swap)",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (report != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ElevatedGraphite,
                        border = BorderStroke(1.dp, verdictColor.copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = report.verdict,
                            fontFamily = MonoFont,
                            style = MaterialTheme.typography.labelSmall,
                            color = verdictColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (report != null && report.stats1x.trades > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetaBtColumn(title = "Biaya 1× (Real)", stats = report.stats1x, modifier = Modifier.weight(1f))
                    MetaBtColumn(title = "Biaya 2× (Stres)", stats = report.stats2x, modifier = Modifier.weight(1f))
                }
                Text(
                    text = report.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary
                )
            } else if (report != null) {
                Text(
                    text = report.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary
                )
            }

            OutlinedButton(
                onClick = onRunBacktest,
                enabled = !isRunning,
                border = BorderStroke(1.dp, BullionGold.copy(alpha = 0.65f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = BullionGold),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("run_meta_edge_backtest_button")
            ) {
                if (isRunning) {
                    CircularProgressIndicator(
                        color = BullionGold,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Menghitung Walk-Forward H1...", style = MaterialTheme.typography.labelMedium)
                } else {
                    Text(
                        text = if (report == null) "Jalankan Backtest H1 (1× & 2× Biaya)" else "Hitung Ulang Backtest H1",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun MetaBtColumn(title: String, stats: MetaEdgeBacktestStats, modifier: Modifier = Modifier) {
    val netColor = if (stats.netR > 0.0) EmeraldBuy else if (stats.netR < 0.0) CrimsonSell else InkPrimary
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = ElevatedGraphite,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(text = title, style = MaterialTheme.typography.labelSmall, color = BullionGold, fontWeight = FontWeight.Bold)
            MetaBtRow("Trade", "${stats.trades} (${stats.wins}W/${stats.losses}L)", InkPrimary)
            MetaBtRow("Win Rate", String.format(Locale.US, "%.1f%%", stats.winRatePct), InkPrimary)
            MetaBtRow("Net R", String.format(Locale.US, "%+.2fR", stats.netR), netColor)
            MetaBtRow("Profit Factor", String.format(Locale.US, "%.2f", stats.profitFactor), netColor)
            MetaBtRow("Max DD", String.format(Locale.US, "-%.2fR", stats.maxDrawdownR), InkSecondary)
            MetaBtRow("Avg Cost", String.format(Locale.US, "%.2fR", stats.avgCostR), InkTertiary)
        }
    }
}

@Composable
private fun MetaBtRow(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = InkTertiary)
        Text(
            text = value,
            fontFamily = MonoFont,
            style = MaterialTheme.typography.labelSmall,
            color = valueColor,
            fontWeight = FontWeight.SemiBold
        )
    }
}
