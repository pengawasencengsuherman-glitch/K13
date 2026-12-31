package com.example.ui.screens.live

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.EngineSnapshot
import com.example.core.LiveQuote
import com.example.core.MarketSessionClock
import com.example.core.SignalCopyFormatter
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.SimpleActionVerdict
import com.example.core.SimpleSignalCardState
import com.example.core.TradingSignal
import com.example.ui.components.MetricCell
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.components.regimeColor
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.IceCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.VoidObsidian
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Compact 1-glance execution summary strip at top of LiveScreen.
 */
@Composable
fun QuickExecutionSummaryBar(
    snapshot: EngineSnapshot,
    nowTickMs: Long,
    onOpenEngineTab: () -> Unit,
    onOpenControlTab: () -> Unit
) {
    val gatePassed = snapshot.gate.items.count { it.passed }
    val gateTotal = snapshot.gate.items.size
    val nextNews = snapshot.nextHighImpactNews
    val newsDiffMs = nextNews?.let { (it.timestampMs - nowTickMs).coerceAtLeast(0L) }
    val newsDanger = newsDiffMs != null && newsDiffMs <= 30 * 60_000L

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quick_execution_summary_bar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        MetricCell(
            label = "GATE",
            value = "$gatePassed/$gateTotal",
            valueColor = if (snapshot.gate.passed) EmeraldBuy else AmberGate,
            subtext = if (snapshot.gate.passed) "SIAP" else "DITAHAN",
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable { onOpenEngineTab() }
        )
        MetricCell(
            label = "11 MESIN",
            value = if (snapshot.confluence.isStrongConfluence) {
                "${snapshot.confluence.agreementCount}/11"
            } else snapshot.confluence.status.shortLabel,
            valueColor = when (snapshot.confluence.direction) {
                SignalDirection.BUY -> EmeraldBuy
                SignalDirection.SELL -> CrimsonSell
                null -> BullionGold
            },
            subtext = "${snapshot.confluence.familyCount}/${snapshot.confluence.totalFamilies} kel.",
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable { onOpenEngineTab() }
        )
        val calUnknown = snapshot.calendarStatus != com.example.core.MarketGuards.CalendarStatus.FRESH
        MetricCell(
            label = "BERITA USD",
            value = when {
                nextNews != null && newsDiffMs != null -> MarketSessionClock.formatCountdown(newsDiffMs)
                calUnknown -> "UNKNOWN"
                else -> "AMAN"
            },
            valueColor = when {
                newsDanger -> CrimsonSell
                calUnknown -> AmberGate
                nextNews != null -> BullionGold
                else -> EmeraldBuy
            },
            subtext = if (calUnknown) "KALENDER ${snapshot.calendarStatus.label}" else snapshot.regime.shortLabel,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable { onOpenControlTab() }
        )
    }
}

@Composable
fun ActiveSignalCard(
    signal: TradingSignal,
    nowTickMs: Long,
    brokerPriceOffsetUsd: Double = 0.0,
    liveQuote: LiveQuote? = null,
    onExecuted: () -> Unit,
    onDismiss: () -> Unit
) {
    val isBuy = signal.direction == SignalDirection.BUY
    val accent = if (isBuy) EmeraldBuy else CrimsonSell
    val accentBg = if (isBuy) EmeraldDim else CrimsonDim
    val remainingMs = (signal.expiresAtMs - nowTickMs).coerceAtLeast(0L)
    val off = if (brokerPriceOffsetUsd.isFinite()) brokerPriceOffsetUsd.coerceIn(-5.0, 5.0) else 0.0
    val hasOffset = kotlin.math.abs(off) >= 0.01

    val calEntry = signal.entryPrice + off
    val calSl = signal.stopLoss + off
    val calTp1 = signal.tp1Price + off
    val calTp2 = signal.tp2Price + off
    val slDist = kotlin.math.abs(signal.entryPrice - signal.stopLoss).coerceAtLeast(0.01)
    val tp1Dist = kotlin.math.abs(signal.tp1Price - signal.entryPrice)
    val tp2Dist = kotlin.math.abs(signal.tp2Price - signal.entryPrice)
    val bePrice = if (isBuy) calEntry + slDist else calEntry - slDist

    val liveExit = liveQuote?.let { if (isBuy) it.bid else it.ask }?.takeIf { it.isFinite() && it > 0.0 }
    val liveEntry = liveQuote?.let { if (isBuy) it.ask else it.bid }?.takeIf { it.isFinite() && it > 0.0 }
    val floatingR = liveExit?.let { px ->
        ((if (isBuy) px - signal.entryPrice else signal.entryPrice - px) / slDist)
    }
    val entryDriftUsd = liveEntry?.let { it - signal.entryPrice }
    val adverseSlippageAtr = if (entryDriftUsd != null && signal.atrM15 > 0.0) {
        val adverse = if (isBuy) entryDriftUsd else -entryDriftUsd
        adverse / signal.atrM15
    } else 0.0
    val showDriftWarn = signal.status == SignalStatus.ACTIVE && adverseSlippageAtr >= 0.35

    val copyContext = LocalContext.current
    var copiedActive by remember(signal.idempotencyKey) { mutableStateOf(false) }
    LaunchedEffect(copiedActive) {
        if (copiedActive) {
            delay(1600L)
            copiedActive = false
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("active_signal_card"),
        shape = RoundedCornerShape(14.dp),
        color = accentBg.copy(alpha = 0.55f),
        border = BorderStroke(1.5.dp, accent)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = if (isBuy) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "SINYAL ${signal.direction.label} · PLAYBOOK ${signal.playbook.code}",
                            style = MaterialTheme.typography.titleMedium,
                            color = accent,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${signal.playbook.title} · ${signal.idempotencyKey}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                StatusPill(
                    text = if (signal.status == SignalStatus.EXECUTED) "DIEKSEKUSI" else "TTL ${MarketSessionClock.formatCountdown(remainingMs)}",
                    color = ChampagneGold,
                    bgColor = GoldContainer
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val rColor = regimeColor(signal.regime)
                StatusPill(
                    text = signal.regime.shortLabel,
                    color = rColor,
                    bgColor = rColor.copy(alpha = 0.14f),
                    showDot = true
                )
                StatusPill(
                    text = String.format(Locale.US, "BE+1R %.2f", bePrice),
                    color = IceCyan,
                    bgColor = IceCyan.copy(alpha = 0.12f)
                )
                if (hasOffset) {
                    StatusPill(
                        text = String.format(Locale.US, "MT5 %+.2f", off),
                        color = BullionGold,
                        bgColor = GoldContainer
                    )
                }
            }

            // Live SL -> Entry -> TP1 Canvas Progress Gauge
            if (floatingR != null && liveExit != null) {
                Spacer(modifier = Modifier.height(10.dp))
                val rangeLo = -1.0
                val rangeHi = signal.grossRr.coerceAtLeast(1.5)
                val entryFrac = ((0.0 - rangeLo) / (rangeHi - rangeLo)).toFloat().coerceIn(0f, 1f)
                val liveFrac = ((floatingR - rangeLo) / (rangeHi - rangeLo)).toFloat().coerceIn(0f, 1f)
                val floatColor = when {
                    floatingR >= 0.0 -> EmeraldBuy
                    else -> CrimsonSell
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(VoidObsidian.copy(alpha = 0.45f))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = String.format(Locale.US, "POSISI LIVE (%.2f)", liveExit + off),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = InkSecondary
                        )
                        Text(
                            text = String.format(Locale.US, "%+.2fR", floatingR),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFont),
                            color = floatColor,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(12.dp)
                    ) {
                        val cy = size.height / 2f
                        val pad = 6.dp.toPx()
                        val w = (size.width - pad * 2f).coerceAtLeast(1f)
                        val xEntry = pad + entryFrac * w
                        val xLive = pad + liveFrac * w
                        drawLine(
                            color = HairlineBorder,
                            start = Offset(pad, cy),
                            end = Offset(pad + w, cy),
                            strokeWidth = 4.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = floatColor,
                            start = Offset(xEntry, cy),
                            end = Offset(xLive, cy),
                            strokeWidth = 5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawCircle(color = InkSecondary, radius = 3.dp.toPx(), center = Offset(xEntry, cy))
                        drawCircle(color = floatColor, radius = 5.dp.toPx(), center = Offset(xLive, cy))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("SL -1R", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont), color = CrimsonSell)
                        Text("ENTRY 0R", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont), color = InkSecondary)
                        Text(String.format(Locale.US, "TP1 +%.1fR", rangeHi), style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont), color = EmeraldBuy)
                    }
                }
            }

            if (showDriftWarn && entryDriftUsd != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = String.format(
                        Locale.US,
                        "Peringatan slippage: harga masuk live bergeser %+.2f USD (%.2f× ATR) dari Entry sinyal.",
                        entryDriftUsd,
                        adverseSlippageAtr
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberGate,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(AmberDim.copy(alpha = 0.7f))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCell(
                    label = if (hasOffset) "ENTRY (MT5)" else "ENTRY",
                    value = String.format(Locale.US, "%.2f", calEntry),
                    modifier = Modifier.weight(1f),
                    valueColor = InkPrimary,
                    subtext = String.format(Locale.US, "Spread $%.2f", signal.spreadAtSignal)
                )
                MetricCell(
                    label = "STOP LOSS",
                    value = String.format(Locale.US, "%.2f", calSl),
                    modifier = Modifier.weight(1f),
                    valueColor = CrimsonSell,
                    subtext = String.format(Locale.US, "-$%.2f / oz", slDist)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCell(
                    label = "TP1 (50%)",
                    value = String.format(Locale.US, "%.2f", calTp1),
                    modifier = Modifier.weight(1f),
                    valueColor = EmeraldBuy,
                    subtext = String.format(Locale.US, "+$%.2f / oz", tp1Dist)
                )
                MetricCell(
                    label = "TP2 RUNNER",
                    value = String.format(Locale.US, "%.2f", calTp2),
                    modifier = Modifier.weight(1f),
                    valueColor = EmeraldBuy,
                    subtext = String.format(Locale.US, "+$%.2f / oz", tp2Dist)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCell(
                    label = "NET RR",
                    value = String.format(Locale.US, "%.2fR", signal.netRr),
                    modifier = Modifier.weight(1f),
                    valueColor = BullionGold,
                    subtext = String.format(Locale.US, "Gross %.2fR", signal.grossRr)
                )
                MetricCell(
                    label = "LOT AMAN",
                    value = String.format(Locale.US, "%.2f", signal.suggestedLots),
                    modifier = Modifier.weight(1f),
                    valueColor = IceCyan,
                    subtext = String.format(Locale.US, "%.2f%% risk", signal.riskPctUsed)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = signal.rationale,
                style = MaterialTheme.typography.bodySmall,
                color = InkPrimary
            )

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    val cm = copyContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(
                        ClipData.newPlainText("GoldNote XAU Signal", SignalCopyFormatter.formatSignal(signal, brokerPriceOffsetUsd))
                    )
                    copiedActive = true
                },
                border = BorderStroke(1.dp, (if (copiedActive) EmeraldBuy else BullionGold).copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("copy_active_signal_button")
            ) {
                Icon(
                    imageVector = if (copiedActive) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    tint = if (copiedActive) EmeraldBuy else BullionGold,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                val copyLabel = when {
                    copiedActive -> "Tersalin untuk MT4/MT5"
                    hasOffset -> String.format(Locale.US, "Salin MT4/MT5 (%+.2f)", off)
                    else -> "Salin Entry / SL / TP1 / TP2 / Lot"
                }
                Text(
                    text = copyLabel,
                    color = if (copiedActive) EmeraldBuy else BullionGold,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onExecuted,
                    enabled = signal.status != SignalStatus.EXECUTED,
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = VoidObsidian),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("mark_executed_button")
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (signal.status == SignalStatus.EXECUTED) "Sudah Dieksekusi" else "Tandai Eksekusi", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onDismiss,
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("dismiss_signal_button")
                ) {
                    Text("Lewati", color = InkSecondary)
                }
            }
        }
    }
}

@Composable
fun ConfluenceStandbyCard(
    snapshot: EngineSnapshot,
    onOpenEngineTab: () -> Unit
) {
    val gate = snapshot.gate
    val passedCount = gate.items.count { it.passed }
    val totalCount = gate.items.size
    val accent = when {
        gate.passed -> EmeraldBuy
        snapshot.systemState.name == "COOLDOWN" || snapshot.systemState.name == "HALTED_LOCK" -> CrimsonSell
        else -> AmberGate
    }

    TerminalCard(
        borderColor = accent.copy(alpha = 0.45f),
        modifier = Modifier.clickable { onOpenEngineTab() }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = if (gate.passed) Icons.Rounded.CheckCircle else Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = if (gate.passed) "SIAP EKSEKUSI · MENUNGGU TRIGGER" else "FILTER PROTEKSI AKTIF",
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (gate.passed) {
                            snapshot.zfDiagnosticNote
                        } else {
                            gate.blockingReasons.firstOrNull() ?: "Memvalidasi kondisi pasar 24/5…"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            StatusPill(
                text = "$passedCount/$totalCount GATE",
                color = if (passedCount == totalCount) EmeraldBuy else AmberGate,
                bgColor = if (passedCount == totalCount) EmeraldDim else AmberDim
            )
        }
    }
}

@Composable
fun SimpleVerdictCard(
    state: SimpleSignalCardState,
    basisOffsetUsd: Double,
    brokerPriceOffsetUsd: Double = 0.0
) {
    var showGuide by rememberSaveable { mutableStateOf(false) }

    val (accent, accentBg, icon) = when (state.verdict) {
        SimpleActionVerdict.UNDECA_BUY,
        SimpleActionVerdict.DECA_BUY,
        SimpleActionVerdict.NONA_BUY,
        SimpleActionVerdict.OCTA_BUY,
        SimpleActionVerdict.HEPTA_BUY,
        SimpleActionVerdict.HEXA_BUY,
        SimpleActionVerdict.PENTA_BUY,
        SimpleActionVerdict.QUAD_BUY,
        SimpleActionVerdict.TRIPLE_BUY,
        SimpleActionVerdict.STRONG_BUY -> Triple(EmeraldBuy, EmeraldDim, Icons.AutoMirrored.Rounded.TrendingUp)
        SimpleActionVerdict.SINGLE_BUY -> Triple(EmeraldBuy, EmeraldDim.copy(alpha = 0.65f), Icons.AutoMirrored.Rounded.TrendingUp)
        SimpleActionVerdict.UNDECA_SELL,
        SimpleActionVerdict.DECA_SELL,
        SimpleActionVerdict.NONA_SELL,
        SimpleActionVerdict.OCTA_SELL,
        SimpleActionVerdict.HEPTA_SELL,
        SimpleActionVerdict.HEXA_SELL,
        SimpleActionVerdict.PENTA_SELL,
        SimpleActionVerdict.QUAD_SELL,
        SimpleActionVerdict.TRIPLE_SELL,
        SimpleActionVerdict.STRONG_SELL -> Triple(CrimsonSell, CrimsonDim, Icons.AutoMirrored.Rounded.TrendingDown)
        SimpleActionVerdict.SINGLE_SELL -> Triple(CrimsonSell, CrimsonDim.copy(alpha = 0.65f), Icons.AutoMirrored.Rounded.TrendingDown)
        SimpleActionVerdict.AVOID_CONFLICT -> Triple(AmberGate, AmberDim, Icons.Rounded.Block)
        SimpleActionVerdict.WAIT -> Triple(BullionGold, GoldContainer.copy(alpha = 0.7f), Icons.Rounded.HourglassTop)
    }

    val isPenta = state.verdict in setOf(
        SimpleActionVerdict.UNDECA_BUY, SimpleActionVerdict.UNDECA_SELL,
        SimpleActionVerdict.DECA_BUY, SimpleActionVerdict.DECA_SELL,
        SimpleActionVerdict.NONA_BUY, SimpleActionVerdict.NONA_SELL,
        SimpleActionVerdict.OCTA_BUY, SimpleActionVerdict.OCTA_SELL,
        SimpleActionVerdict.HEPTA_BUY, SimpleActionVerdict.HEPTA_SELL,
        SimpleActionVerdict.HEXA_BUY, SimpleActionVerdict.HEXA_SELL,
        SimpleActionVerdict.PENTA_BUY, SimpleActionVerdict.PENTA_SELL
    )
    val isTriple = isPenta || state.verdict in setOf(
        SimpleActionVerdict.QUAD_BUY, SimpleActionVerdict.QUAD_SELL,
        SimpleActionVerdict.TRIPLE_BUY, SimpleActionVerdict.TRIPLE_SELL
    )
    val isStrong = isTriple || state.verdict == SimpleActionVerdict.STRONG_BUY || state.verdict == SimpleActionVerdict.STRONG_SELL

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("simple_verdict_card"),
        shape = RoundedCornerShape(16.dp),
        color = accentBg.copy(alpha = if (isPenta) 0.92f else if (isTriple) 0.85f else if (isStrong) 0.72f else 0.42f),
        border = BorderStroke(if (isPenta) 3.dp else if (isTriple) 2.5.dp else if (isStrong) 2.dp else 1.2.dp, accent.copy(alpha = if (isStrong) 1f else 0.7f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "AKSI SEKARANG",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkSecondary,
                    fontWeight = FontWeight.Bold
                )
                StatusPill(
                    text = state.verdict.badge,
                    color = accent,
                    bgColor = VoidObsidian.copy(alpha = 0.55f),
                    showDot = isStrong
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = state.verdict.headline,
                        tint = accent,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.verdict.headline,
                        style = MaterialTheme.typography.headlineSmall,
                        color = accent,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = state.checklistSummary,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                        color = InkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = state.oneLineReason,
                style = MaterialTheme.typography.bodyMedium,
                color = InkPrimary
            )

            if (state.entryPrice != null && state.stopLoss != null && state.takeProfit != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("ENTRY", String.format(Locale.US, "%.2f", state.entryPrice), Modifier.weight(1f), InkPrimary)
                    MetricCell("SL WAJIB", String.format(Locale.US, "%.2f", state.stopLoss), Modifier.weight(1f), CrimsonSell)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("TP1", String.format(Locale.US, "%.2f", state.takeProfit), Modifier.weight(1f), EmeraldBuy)
                    MetricCell(
                        label = if (state.safeLots != null) "LOT AMAN" else "NET RR",
                        value = state.safeLots?.let { String.format(Locale.US, "%.2f", it) }
                            ?: state.netRr?.let { String.format(Locale.US, "%.2fR", it) } ?: "—",
                        modifier = Modifier.weight(1f),
                        valueColor = IceCyan,
                        subtext = if (state.safeLots != null) {
                            state.netRr?.let { String.format(Locale.US, "NET RR %.2fR", it) }
                        } else null
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                val copyContext = LocalContext.current
                var copiedVerdict by remember { mutableStateOf(false) }
                LaunchedEffect(copiedVerdict) {
                    if (copiedVerdict) {
                        delay(1800L)
                        copiedVerdict = false
                    }
                }
                val off = if (brokerPriceOffsetUsd.isFinite()) brokerPriceOffsetUsd.coerceIn(-5.0, 5.0) else 0.0
                OutlinedButton(
                    onClick = {
                        val txt = SignalCopyFormatter.formatLevels(
                            headline = state.verdict.headline,
                            entry = state.entryPrice,
                            stopLoss = state.stopLoss,
                            tp1 = state.takeProfit,
                            lots = state.safeLots,
                            netRr = state.netRr,
                            zoneText = state.zoneText,
                            brokerPriceOffsetUsd = off
                        )
                        val cm = copyContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("GoldNote XAU Setup", txt))
                        copiedVerdict = true
                    },
                    border = BorderStroke(1.dp, (if (copiedVerdict) EmeraldBuy else BullionGold).copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("copy_verdict_levels_button")
                ) {
                    Icon(
                        imageVector = if (copiedVerdict) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = if (copiedVerdict) EmeraldBuy else BullionGold,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    val verdictCopyLabel = when {
                        copiedVerdict -> "Tersalin — siap tempel ke MT4/MT5"
                        kotlin.math.abs(off) >= 0.01 -> String.format(Locale.US, "Salin MT4/MT5 (%+.2f)", off)
                        else -> "Salin Entry / SL / TP1 / Lot"
                    }
                    Text(
                        text = verdictCopyLabel,
                        color = if (copiedVerdict) EmeraldBuy else BullionGold,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (state.zoneText != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(VoidObsidian.copy(alpha = 0.55f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.zoneText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                        color = ChampagneGold,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showGuide = !showGuide }
                    .padding(horizontal = 4.dp)
                    .testTag("simple_guide_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                        contentDescription = null,
                        tint = ChampagneGold,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Cara baca cepat (3 langkah)",
                        style = MaterialTheme.typography.labelLarge,
                        color = ChampagneGold
                    )
                }
                Icon(
                    imageVector = if (showGuide) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (showGuide) "Tutup panduan" else "Buka panduan",
                    tint = ChampagneGold
                )
            }

            AnimatedVisibility(visible = showGuide) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(VoidObsidian.copy(alpha = 0.55f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GuideStepRow("1", "Lihat Judul Utama", "11/11–8/11 = Konfluensi tinggi lintas 6 keluarga strategi. 7–5/11 = Konfluensi kuat. 4–2/11 = Searah (redaman 0.75× bila 1 keluarga saja). 1 = setengah lot. TUNGGU / KONFLIK = jangan entry.")
                    GuideStepRow("2", "Pasang 3 Angka Wajib", "Salin ENTRY, SL WAJIB, dan TP1. Saat TP1 tercapai, ambil 50% profit lalu geser SL ke BE (modal aman).")
                    GuideStepRow("3", "Patuhi LOT & Kalibrasi", "Pakai angka LOT agar risiko tetap terkendali. Harga candle sudah dikalibrasi otomatis ke Spot (${if (kotlin.math.abs(basisOffsetUsd) > 0.05) String.format(Locale.US, "%+.2f", basisOffsetUsd) else "$0.00"}).")
                }
            }
        }
    }
}

@Composable
private fun GuideStepRow(step: String, title: String, desc: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(GoldContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = step,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = BullionGold,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.labelLarge, color = InkPrimary, fontWeight = FontWeight.Bold)
            Text(text = desc, style = MaterialTheme.typography.bodySmall, color = InkSecondary)
        }
    }
}
