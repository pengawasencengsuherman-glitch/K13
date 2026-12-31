package com.example.aurum.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.aurum.data.AccentTone
import com.example.aurum.domain.MonteCarloResult
import com.example.aurum.domain.SessionClockEngine
import com.example.aurum.ui.theme.BullionGold
import com.example.aurum.ui.theme.BullionGoldContainer
import com.example.aurum.ui.theme.HairlineBorder
import com.example.aurum.ui.theme.MonoFontFamily
import com.example.aurum.ui.theme.ObsidianBg
import com.example.aurum.ui.theme.ParchmentText
import com.example.aurum.ui.theme.SecondaryText
import com.example.aurum.ui.theme.SignalAmber
import com.example.aurum.ui.theme.SignalAmberBg
import com.example.aurum.ui.theme.SignalCrimson
import com.example.aurum.ui.theme.SignalCrimsonBg
import com.example.aurum.ui.theme.SignalEmerald
import com.example.aurum.ui.theme.SignalEmeraldBg
import com.example.aurum.ui.theme.SignalSapphire
import com.example.aurum.ui.theme.SignalSapphireBg
import com.example.aurum.ui.theme.SignalViolet
import com.example.aurum.ui.theme.SignalVioletBg
import com.example.aurum.ui.theme.SlateElevated
import com.example.aurum.ui.theme.SlateHighest
import com.example.aurum.ui.theme.SlateSurface
import com.example.aurum.ui.theme.TertiaryText
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

fun AccentTone.fgColor(): Color = when (this) {
    AccentTone.GOLD -> BullionGold
    AccentTone.EMERALD -> SignalEmerald
    AccentTone.SAPPHIRE -> SignalSapphire
    AccentTone.AMBER -> SignalAmber
    AccentTone.CRIMSON -> SignalCrimson
    AccentTone.VIOLET -> SignalViolet
}

fun AccentTone.bgColor(): Color = when (this) {
    AccentTone.GOLD -> BullionGoldContainer
    AccentTone.EMERALD -> SignalEmeraldBg
    AccentTone.SAPPHIRE -> SignalSapphireBg
    AccentTone.AMBER -> SignalAmberBg
    AccentTone.CRIMSON -> SignalCrimsonBg
    AccentTone.VIOLET -> SignalVioletBg
}

@Composable
fun AurumCard(
    modifier: Modifier = Modifier,
    containerColor: Color = SlateElevated,
    borderColor: Color = HairlineBorder,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            border = BorderStroke(1.dp, borderColor),
            tonalElevation = 2.dp,
        ) {
            Column(modifier = Modifier.padding(16.dp), content = content)
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            border = BorderStroke(1.dp, borderColor),
            tonalElevation = 1.dp,
        ) {
            Column(modifier = Modifier.padding(16.dp), content = content)
        }
    }
}

@Composable
fun TelemetryBadge(
    text: String,
    fg: Color,
    bg: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(0.75.dp, fg.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.uppercase(Locale.ROOT),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.7.sp,
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SectionHeader(
    kicker: String,
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = kicker.uppercase(Locale.ROOT),
                style = MaterialTheme.typography.labelMedium,
                color = BullionGold,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = ParchmentText,
            )
        }
        if (trailing != null) {
            trailing()
        }
    }
}

@Composable
fun SegmentedSwitch(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    tagPrefix: String = "segment",
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SlateSurface)
            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            val bg by animateColorAsState(
                targetValue = if (selected) BullionGoldContainer else Color.Transparent,
                animationSpec = spring(stiffness = 500f),
                label = "seg_bg_$idx",
            )
            val fg by animateColorAsState(
                targetValue = if (selected) BullionGold else SecondaryText,
                animationSpec = spring(stiffness = 500f),
                label = "seg_fg_$idx",
            )
            val borderCol = if (selected) BullionGold.copy(alpha = 0.55f) else Color.Transparent
            Box(
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .height(48.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(bg)
                    .border(1.dp, borderCol, RoundedCornerShape(9.dp))
                    .clickable { onSelect(idx) }
                    .testTag("${tagPrefix}_$idx"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun MetricBar(
    label: String,
    value: Float,
    color: Color,
    modifier: Modifier = Modifier,
    valueLabel: String = "${(value * 100).toInt()}%",
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = SecondaryText,
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = color,
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(SlateHighest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(value.coerceIn(0.03f, 1f))
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(color.copy(alpha = 0.65f), color)
                        )
                    )
            )
        }
    }
}

@Composable
fun ProgressRingGauge(
    progress: Float,
    centerLabel: String,
    accentColor: Color,
    size: Dp = 64.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 6.dp.toPx()
            val inset = stroke / 2f
            drawArc(
                color = SlateHighest,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(this.size.width - stroke, this.size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            drawArc(
                color = accentColor,
                startAngle = -90f,
                sweepAngle = (progress.coerceIn(0f, 1f)) * 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(this.size.width - stroke, this.size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Text(
            text = centerLabel,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Bold,
            ),
            color = ParchmentText,
        )
    }
}

@Composable
fun SessionLiquidityChart(
    fractionalUtcHour: Float,
    modifier: Modifier = Modifier,
) {
    val bars = SessionClockEngine.hourlyLiquidity
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
        ) {
            val barCount = bars.size
            val gap = 3.dp.toPx()
            val totalGap = gap * (barCount - 1)
            val barWidth = (size.width - totalGap) / barCount

            bars.forEachIndexed { hour, weight ->
                val barColor = when (hour) {
                    in 12..15 -> SignalEmerald
                    in 7..11 -> SignalSapphire
                    in 21..23 -> SignalCrimson
                    else -> SignalAmber.copy(alpha = 0.72f)
                }
                val isCurrent = hour == fractionalUtcHour.toInt().coerceIn(0, 23)
                val barHeight = max(6.dp.toPx(), size.height * weight)
                val x = hour * (barWidth + gap)
                val y = size.height - barHeight
                drawRoundRect(
                    color = if (isCurrent) BullionGold else barColor.copy(alpha = 0.78f),
                    topLeft = Offset(x, y),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                )
            }

            // Current UTC marker line
            val markerX = (fractionalUtcHour / 24f).coerceIn(0f, 1f) * size.width
            drawLine(
                color = BullionGold,
                start = Offset(markerX, 0f),
                end = Offset(markerX, size.height),
                strokeWidth = 2.dp.toPx(),
            )
            drawCircle(
                color = BullionGold,
                radius = 4.dp.toPx(),
                center = Offset(markerX, 4.dp.toPx()),
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("00 UTC\n07 WIB", style = MaterialTheme.typography.labelSmall, color = TertiaryText)
            Text("07 UTC\n14 WIB", style = MaterialTheme.typography.labelSmall, color = SignalSapphire)
            Text("12–16\nOverlap", style = MaterialTheme.typography.labelSmall, color = SignalEmerald)
            Text("21–24\nRollover", style = MaterialTheme.typography.labelSmall, color = SignalCrimson)
        }
    }
}

@Composable
fun MonteCarloFanChart(
    result: MonteCarloResult,
    modifier: Modifier = Modifier,
) {
    val p5 = result.p5Curve
    val p50 = result.p50Curve
    val p95 = result.p95Curve
    if (p50.size < 2) return

    val (minVal, maxVal, span) = remember(p5, p95) {
        val mn = min(p5.minOrNull() ?: 80f, 85f) * 0.96f
        val mx = max(p95.maxOrNull() ?: 120f, 115f) * 1.04f
        Triple(mn, mx, (mx - mn).coerceAtLeast(10f))
    }
    val bandPath = remember { Path() }
    val samplePath = remember { Path() }
    val p5Path = remember { Path() }
    val p95Path = remember { Path() }
    val p50Path = remember { Path() }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "P95: ${formatPct(result.p95FinalEquityPct)}",
                style = MaterialTheme.typography.labelSmall,
                color = SignalEmerald,
            )
            Text(
                text = "Median: ${formatPct(result.medianFinalEquityPct)}",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = BullionGold,
            )
            Text(
                text = "P5: ${formatPct(result.p5FinalEquityPct)}",
                style = MaterialTheme.typography.labelSmall,
                color = SignalCrimson,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(175.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianBg)
                .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                .padding(8.dp)
        ) {
            val w = size.width
            val h = size.height
            val steps = p50.size - 1

            fun toX(i: Int): Float = (i.toFloat() / steps) * w
            fun toY(v: Float): Float = h - (((v - minVal) / span) * h)

            // Baseline 100% line
            val baseY = toY(100f)
            drawLine(
                color = HairlineBorder,
                start = Offset(0f, baseY),
                end = Offset(w, baseY),
                strokeWidth = 1.dp.toPx(),
            )
            // Ruin threshold line (-25%)
            if (75f >= minVal && 75f <= maxVal) {
                val ruinY = toY(75f)
                drawLine(
                    color = SignalCrimson.copy(alpha = 0.45f),
                    start = Offset(0f, ruinY),
                    end = Offset(w, ruinY),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            // Shaded P5..P95 band (reused Path)
            bandPath.reset()
            bandPath.moveTo(toX(0), toY(p95[0]))
            for (i in 1..steps) bandPath.lineTo(toX(i), toY(p95[i]))
            for (i in steps downTo 0) bandPath.lineTo(toX(i), toY(p5[i]))
            bandPath.close()
            drawPath(
                path = bandPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        BullionGold.copy(alpha = 0.16f),
                        BullionGold.copy(alpha = 0.04f),
                    )
                ),
            )

            // Sample simulation paths (reused Path)
            val sampleStroke = Stroke(width = 1.dp.toPx())
            result.samplePaths.forEach { curve ->
                samplePath.reset()
                samplePath.moveTo(toX(0), toY(curve[0]))
                for (i in 1 until curve.size) samplePath.lineTo(toX(i), toY(curve[i]))
                drawPath(
                    path = samplePath,
                    color = SecondaryText.copy(alpha = 0.16f),
                    style = sampleStroke,
                )
            }

            // P5 curve
            p5Path.reset()
            p5Path.moveTo(toX(0), toY(p5[0]))
            for (i in 1..steps) p5Path.lineTo(toX(i), toY(p5[i]))
            drawPath(p5Path, color = SignalCrimson.copy(alpha = 0.85f), style = Stroke(width = 1.6.dp.toPx()))

            // P95 curve
            p95Path.reset()
            p95Path.moveTo(toX(0), toY(p95[0]))
            for (i in 1..steps) p95Path.lineTo(toX(i), toY(p95[i]))
            drawPath(p95Path, color = SignalEmerald.copy(alpha = 0.85f), style = Stroke(width = 1.6.dp.toPx()))

            // Median P50 curve
            p50Path.reset()
            p50Path.moveTo(toX(0), toY(p50[0]))
            for (i in 1..steps) p50Path.lineTo(toX(i), toY(p50[i]))
            drawPath(p50Path, color = BullionGold, style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
fun FunnelStepPill(
    label: String,
    countTag: String,
    widthFraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(widthFraction)
                .clip(RoundedCornerShape(8.dp))
                .background(color.copy(alpha = 0.16f))
                .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = ParchmentText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = countTag,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = color,
                )
            }
        }
    }
}

@Composable
fun StatusDot(color: Color, size: Dp = 8.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
    )
}

fun formatPct(value: Double): String {
    val sign = if (value > 0.0) "+" else ""
    return String.format(Locale.US, "%s%.1f%%", sign, value)
}

fun formatUsd(value: Double): String = String.format(Locale.US, "$%,.2f", value)

fun formatLot(value: Double): String = String.format(Locale.US, "%.2f", value)
