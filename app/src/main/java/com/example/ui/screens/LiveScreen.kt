package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.example.core.AuditLogItem
import com.example.core.ApexDirection
import com.example.core.BasisCalibrator
import com.example.core.ChartTimeframe
import com.example.core.EngineConfig
import com.example.core.EngineSnapshot
import com.example.core.H1CoreEngine
import com.example.core.MarketGuards
import com.example.core.MarketSessionClock
import com.example.core.isClosedAt
import com.example.core.SignalStatus
import com.example.core.StressTier
import com.example.core.SystemState
import com.example.core.TradingSignal
import com.example.core.ZfCoreEngine
import com.example.ui.components.AurumMetaCockpitCard
import com.example.ui.components.H1CoreVerdictCard
import com.example.ui.components.LiveCandlestickChart
import com.example.ui.components.MetricCell
import com.example.ui.components.SectionHeader
import com.example.ui.components.SyncAuditCompactBar
import com.example.ui.components.TerminalCard
import com.example.ui.components.regimeColor
import com.example.ui.components.stressTierColor
import com.example.ui.components.systemStateColors
import com.example.ui.screens.live.ActiveSignalCard
import com.example.ui.screens.live.ConfluenceStandbyCard
import com.example.ui.screens.live.LiveHeroCard
import com.example.ui.screens.live.MacroAndNewsCard
import com.example.ui.screens.live.QuickExecutionSummaryBar
import com.example.ui.screens.live.RegimeHistoryCard
import com.example.ui.screens.live.SimpleVerdictCard
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CarbonSurface
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.SlateMuted
import java.util.Locale

@Composable
fun LiveScreen(
    snapshot: EngineSnapshot,
    config: EngineConfig,
    selectedTimeframe: ChartTimeframe,
    nowTickMs: Long,
    onSelectTimeframe: (ChartTimeframe) -> Unit,
    onMarkSignalOutcome: (TradingSignal, SignalStatus, Double?) -> Unit,
    onOpenEngineTab: () -> Unit,
    onOpenControlTab: () -> Unit,
    isRefreshingCalendar: Boolean = false,
    onRefreshCalendar: () -> Unit = {},
    onRefreshNow: () -> Unit = {},
    auditLogs: List<AuditLogItem> = emptyList()
) {
    val quote = snapshot.quote
    val primaryDirection = H1CoreEngine.validatedPrimaryDirection(snapshot.h1CoreVerdict, snapshot.metaEdge)
    val primaryCore = snapshot.h1CoreVerdict.takeIf { primaryDirection != null }
    val primarySignalDirection = when (primaryDirection) {
        ApexDirection.BUY -> com.example.core.SignalDirection.BUY
        ApexDirection.SELL -> com.example.core.SignalDirection.SELL
        else -> null
    }
    val approvedActiveSignal = snapshot.activeSignal?.takeIf {
        primarySignalDirection != null && it.direction == primarySignalDirection
    }
    val tickDelta = if (quote != null && snapshot.prevMidPrice != null) {
        quote.mid - snapshot.prevMidPrice
    } else 0.0

    val priceFlashColor by animateColorAsState(
        targetValue = when {
            tickDelta > 0.001 -> EmeraldBuy
            tickDelta < -0.001 -> CrimsonSell
            else -> ChampagneGold
        },
        animationSpec = tween(durationMillis = 320),
        label = "price_flash"
    )

    val (stateFg, stateBg) = systemStateColors(snapshot.systemState)
    val clampedBrokerOffset = if (config.brokerPriceOffsetUsd.isFinite()) {
        config.brokerPriceOffsetUsd.coerceIn(-5.0, 5.0)
    } else 0.0
    val hasBrokerOffset = kotlin.math.abs(clampedBrokerOffset) >= 0.01
    var useMt5Price by rememberSaveable(hasBrokerOffset) { mutableStateOf(hasBrokerOffset) }
    val activePriceOffset = if (hasBrokerOffset && useMt5Price) clampedBrokerOffset else 0.0

    val rawCandles = when (selectedTimeframe) {
        ChartTimeframe.M5 -> snapshot.candlesM5
        ChartTimeframe.M15 -> snapshot.candlesM15
        ChartTimeframe.H1 -> snapshot.candlesH1
    }
    val spotBasisBucket = remember(rawCandles.lastOrNull()?.close, quote?.mid) {
        val refClose = rawCandles.lastOrNull()?.close
        val mid = quote?.mid
        if (refClose != null && mid != null && refClose.isFinite() && mid.isFinite()) {
            kotlin.math.round((mid - refClose) * 4.0).toLong()
        } else 0L
    }
    val candles = remember(rawCandles, spotBasisBucket, activePriceOffset) {
        val aligned = BasisCalibrator.alignToSpot(rawCandles, quote).candles
        if (kotlin.math.abs(activePriceOffset) < 1e-6) {
            aligned
        } else {
            aligned.map { c ->
                c.copy(
                    open = c.open + activePriceOffset,
                    high = c.high + activePriceOffset,
                    low = c.low + activePriceOffset,
                    close = c.close + activePriceOffset
                )
            }
        }
    }
    val shiftedActiveSignal = remember(approvedActiveSignal, activePriceOffset) {
        approvedActiveSignal?.let { sig ->
            if (kotlin.math.abs(activePriceOffset) < 1e-6) sig
            else sig.copy(
                entryPrice = sig.entryPrice + activePriceOffset,
                stopLoss = sig.stopLoss + activePriceOffset,
                tp1Price = sig.tp1Price + activePriceOffset,
                tp2Price = sig.tp2Price + activePriceOffset
            )
        }
    }
    val shiftedPullbackZone = remember(snapshot.pullbackZone, activePriceOffset) {
        snapshot.pullbackZone?.let { pb ->
            if (kotlin.math.abs(activePriceOffset) < 1e-6) pb
            else pb.copy(
                zoneLow = pb.zoneLow + activePriceOffset,
                zoneHigh = pb.zoneHigh + activePriceOffset,
                invalidationPrice = pb.invalidationPrice + activePriceOffset
            )
        }
    }
    val shiftedKeyLevels = remember(snapshot.keyLevels, activePriceOffset) {
        snapshot.keyLevels?.let { kl ->
            if (kotlin.math.abs(activePriceOffset) < 1e-6) {
                kl
            } else {
                kl.copy(
                    asianHigh = kl.asianHigh?.plus(activePriceOffset),
                    asianLow = kl.asianLow?.plus(activePriceOffset),
                    prevDayHigh = kl.prevDayHigh?.plus(activePriceOffset),
                    prevDayLow = kl.prevDayLow?.plus(activePriceOffset)
                )
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isTwoColumn = maxWidth >= 720.dp

    var showAdvancedDetails by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("live_screen_list"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. Obsidian Minimalist Top Decision Card (Action, Regime + streak, Entry/SL/TP, 1-line gates)
        item {
            ObsidianLiveDecisionCard(
                snapshot = snapshot,
                activePriceOffset = activePriceOffset
            )
        }

        // 0b. Compact 1-line Validation/Calibration/Sync Audit Bar -> tap opens Engine detail
        if (showAdvancedDetails) {
            item {
                SyncAuditCompactBar(
                    audit = snapshot.syncAudit,
                    onClickDetail = onOpenEngineTab
                )
            }
        }

        // 1. Live Hero Quote Card
        item {
            LiveHeroCard(
                snapshot = snapshot,
                quote = quote,
                priceFlashColor = priceFlashColor,
                stateFg = stateFg,
                stateBg = stateBg,
                nowTickMs = nowTickMs,
                hasBrokerOffset = hasBrokerOffset,
                clampedBrokerOffset = clampedBrokerOffset,
                useMt5Price = useMt5Price,
                activePriceOffset = activePriceOffset,
                onTogglePriceMode = { useMt5Price = !useMt5Price }
            )
        }

        // 1b. Quick Manual Refresh & Real Feed Error Info
        item {
            TerminalCard(contentPadding = 12) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = when {
                            snapshot.isSyncing -> "Menyegarkan harga live..."
                            !snapshot.lastError.isNullOrBlank() -> snapshot.lastError!!
                            quote == null -> "Belum ada data harga. Ketuk Muat Ulang."
                            else -> "Feed aktif · Tekan jika ingin cek harga terbaru"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (quote == null || !snapshot.lastError.isNullOrBlank()) AmberGate else InkSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = AmberDim.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, AmberGate.copy(alpha = 0.65f)),
                        modifier = Modifier.clickable(enabled = !snapshot.isSyncing) { onRefreshNow() }
                    ) {
                        Text(
                            text = if (snapshot.isSyncing) "..." else "↻ Muat Ulang",
                            style = MaterialTheme.typography.labelLarge,
                            color = InkPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        // 1.1 AURA-XAU Meta-Edge 4-Axis Institutional Cockpit
        if (showAdvancedDetails) {
            item {
                AurumMetaCockpitCard(
                    meta = snapshot.metaEdge,
                    brokerPriceOffsetUsd = activePriceOffset,
                    compactMode = true
                )
            }
        }

        // 1a. Fail-Closed News Calendar Refresh Banner (when STALE or UNKNOWN)
        if (snapshot.calendarStatus != MarketGuards.CalendarStatus.FRESH) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AmberDim.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, AmberGate.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calendar_stale_refresh_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = "Kalender berita tidak segar",
                            tint = AmberGate,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Entry Baru Diblokir · Kalender ${snapshot.calendarStatus.label}",
                                style = MaterialTheme.typography.labelMedium,
                                color = AmberGate,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Kalender berita USD kosong atau basi (>6 jam). Segarkan sebelum entry.",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkPrimary
                            )
                        }
                        OutlinedButton(
                            onClick = onRefreshCalendar,
                            enabled = !isRefreshingCalendar,
                            border = BorderStroke(1.dp, AmberGate.copy(alpha = 0.8f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("refresh_calendar_banner_button")
                        ) {
                            if (isRefreshingCalendar) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = AmberGate,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh kalender berita",
                                    tint = AmberGate,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Refresh", color = AmberGate, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // 1b. Collapsible Secondary Cards (streamlined Live layout for faster decisions)
        item {
            var showSecondarySignals by rememberSaveable { mutableStateOf(false) }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CarbonSurface,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { showSecondarySignals = !showSecondarySignals }
                    .testTag("live_secondary_cards_toggle")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Detail Tambahan · Core-4 & Ringkasan",
                                style = MaterialTheme.typography.titleSmall,
                                color = InkPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Core-4 H1, kartu Aksi Sekarang, dan pintasan status sesi",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (showSecondarySignals) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "Tampilkan atau sembunyikan kartu tambahan Live",
                            tint = BullionGold,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    AnimatedVisibility(visible = showSecondarySignals) {
                        Column(
                            modifier = Modifier.padding(top = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            QuickExecutionSummaryBar(
                                snapshot = snapshot,
                                nowTickMs = nowTickMs,
                                onOpenEngineTab = onOpenEngineTab,
                                onOpenControlTab = onOpenControlTab
                            )
                            H1CoreVerdictCard(
                                verdict = snapshot.h1CoreVerdict,
                                brokerPriceOffsetUsd = activePriceOffset,
                                muteM15V1Alerts = config.muteM15V1Alerts,
                                config = config,
                                onClickDetails = onOpenEngineTab
                            )
                            SimpleVerdictCard(
                                state = snapshot.simpleVerdict,
                                basisOffsetUsd = snapshot.basisOffsetUsd,
                                brokerPriceOffsetUsd = activePriceOffset
                            )
                        }
                    }
                }
            }
        }

        // 2. Active Signal OR Confluence Guard Card
        item {
            val sig = approvedActiveSignal
            if (sig != null) {
                ActiveSignalCard(
                    signal = sig,
                    nowTickMs = nowTickMs,
                    brokerPriceOffsetUsd = activePriceOffset,
                    liveQuote = quote,
                    onExecuted = { onMarkSignalOutcome(sig, SignalStatus.EXECUTED, null) },
                    onDismiss = { onMarkSignalOutcome(sig, SignalStatus.EXPIRED, null) }
                )
            } else {
                ConfluenceStandbyCard(
                    snapshot = snapshot,
                    onOpenEngineTab = onOpenEngineTab
                )
            }
        }

        // 2b. Clean separation: Live Core-4 stays here, 11-engine shadow & 17-engine backtest live in Engine tab
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CarbonSurface,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { onOpenEngineTab() }
                    .testTag("open_research_engines_card")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Riset & Backtest Terpisah",
                            style = MaterialTheme.typography.titleSmall,
                            color = InkPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Monitor 11 mesin ortogonal & 21 evaluasi riset V2/V3/Ortogonal ada di tab Engine.",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Buka tab Engine",
                        tint = BullionGold,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // 3. Interactive Candlestick Chart with Inline Price Pills
        item {
            var showKeyLevels by rememberSaveable { mutableStateOf(false) }
            TerminalCard(contentPadding = 12) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "GRAFIK LIVE & OVERLAY VWAP",
                        style = MaterialTheme.typography.labelLarge,
                        color = InkSecondary
                    )
                    val basisNote = when {
                        snapshot.basisAnomalySkipped -> String.format(Locale.US, " · ANOMALI %+.0f", snapshot.basisRawOffsetUsd)
                        kotlin.math.abs(snapshot.basisOffsetUsd) > 0.05 -> String.format(Locale.US, " · Basis %+.2f", snapshot.basisOffsetUsd)
                        else -> ""
                    }
                    val mismatchTag = if (
                        snapshot.candlesM5.isNotEmpty() && snapshot.ohlcvM5Source != snapshot.ohlcvSource ||
                        snapshot.candlesH1.isNotEmpty() && snapshot.ohlcvH1Source != snapshot.ohlcvSource
                    ) {
                        " · CAMPUR(M5:${snapshot.ohlcvM5Source.shortLabel}/H1:${snapshot.ohlcvH1Source.shortLabel})"
                    } else ""
                    val modeTag = when {
                        !hasBrokerOffset -> ""
                        useMt5Price -> String.format(Locale.US, " · MT5 %+.2f", clampedBrokerOffset)
                        else -> " · SPOT"
                    }
                    Text(
                        text = "Sumber OHLCV: ${snapshot.ohlcvSource.displayName}$basisNote$mismatchTag$modeTag",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (snapshot.basisAnomalySkipped || mismatchTag.isNotEmpty()) CrimsonSell else InkTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (snapshot.dataQualityReasons.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = CrimsonSell.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, CrimsonSell.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("data_quality_block_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Warning,
                                    contentDescription = "Peringatan kualitas data harga",
                                    tint = CrimsonSell,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Entry diblokir — data tidak layak: ${snapshot.dataQualityReasons.joinToString(" · ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CrimsonSell,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    } else if (!snapshot.sourceSwitchedNote.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = snapshot.sourceSwitchedNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberGate
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(min = 48.dp)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showKeyLevels = !showKeyLevels }
                                .testTag("toggle_key_levels_chip"),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (showKeyLevels) AmberDim else ElevatedGraphite)
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "LVL",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = if (showKeyLevels) AmberGate else InkSecondary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        ChartTimeframe.entries.forEach { tf ->
                            val selected = tf == selectedTimeframe
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .widthIn(min = 48.dp)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onSelectTimeframe(tf) },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (selected) GoldContainer else ElevatedGraphite)
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = tf.label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                        color = if (selected) BullionGold else InkSecondary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                LiveCandlestickChart(
                    candles = candles,
                    livePrice = quote?.let { it.mid + activePriceOffset },
                    activeSignal = shiftedActiveSignal,
                    pullbackZone = shiftedPullbackZone,
                    refEntry = (primaryCore?.entryPrice ?: snapshot.simpleVerdict.entryPrice)?.plus(activePriceOffset),
                    refSl = (primaryCore?.stopLoss ?: snapshot.simpleVerdict.stopLoss)?.plus(activePriceOffset),
                    refTp1 = (primaryCore?.tp1Price ?: snapshot.simpleVerdict.takeProfit)?.plus(activePriceOffset),
                    keyLevels = shiftedKeyLevels,
                    showKeyLevels = showKeyLevels
                )
            }
        }

        item {
            TerminalCard(contentPadding = 12) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdvancedDetails = !showAdvancedDetails },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (showAdvancedDetails) {
                            "Sembunyikan Detail Teknis"
                        } else {
                            "Tampilkan Detail Teknis (Audit, Meta-Edge, Makro & Rezim)"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = InkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (showAdvancedDetails) "▴" else "▾",
                        style = MaterialTheme.typography.labelLarge,
                        color = InkSecondary
                    )
                }
            }
        }

        if (showAdvancedDetails) {
        // 4. Regime & Stress Quick Strip
        item {
            TerminalCard {
                SectionHeader(
                    title = "Telemetri ZF-Core V3.0",
                    badge = snapshot.regime.shortLabel,
                    badgeColor = regimeColor(snapshot.regime)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell(
                        label = "S_raw / P95",
                        value = String.format(Locale.US, "%.2f", snapshot.stress.sRaw),
                        valueColor = stressTierColor(snapshot.stress.tier),
                        subtext = "P95: ${String.format(Locale.US, "%.2f", snapshot.stress.p95)}",
                        modifier = Modifier.weight(1f)
                    )
                    MetricCell(
                        label = "z_drift",
                        value = String.format(Locale.US, "%+.2fσ", snapshot.stress.zDrift),
                        valueColor = if (kotlin.math.abs(snapshot.stress.zDrift) >= 1.8) AmberGate else InkPrimary,
                        subtext = "V_ratio ${String.format(Locale.US, "%.2f×", snapshot.stress.vRatio)}",
                        modifier = Modifier.weight(1f)
                    )
                    MetricCell(
                        label = "HTF Bias",
                        value = snapshot.indicators.htfBias,
                        valueColor = when (snapshot.indicators.htfBias) {
                            "BULLISH" -> EmeraldBuy
                            "BEARISH" -> CrimsonSell
                            else -> InkSecondary
                        },
                        subtext = "ATR15 $${String.format(Locale.US, "%.1f", snapshot.indicators.atrM15)}",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 5. Macro Proxy & SMT Divergence Strip + Regime Shift History (2-column on wide screens)
        if (isTwoColumn) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        MacroAndNewsCard(snapshot = snapshot, nowTickMs = nowTickMs, onOpenControlTab = onOpenControlTab)
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        RegimeHistoryCard(
                            currentRegime = snapshot.regime,
                            regimeStreak = snapshot.regimeStreak,
                            auditLogs = auditLogs
                        )
                    }
                }
            }
        } else {
            item {
                MacroAndNewsCard(snapshot = snapshot, nowTickMs = nowTickMs, onOpenControlTab = onOpenControlTab)
            }
            item {
                RegimeHistoryCard(
                    currentRegime = snapshot.regime,
                    regimeStreak = snapshot.regimeStreak,
                    auditLogs = auditLogs
                )
            }
        }

        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }
    }
}

@Composable
private fun ObsidianLiveDecisionCard(
    snapshot: EngineSnapshot,
    activePriceOffset: Double
) {
    val hasQuote = snapshot.quote != null
    val h1 = snapshot.h1CoreVerdict
    val primaryDirection = H1CoreEngine.validatedPrimaryDirection(h1, snapshot.metaEdge)
    val actionLabel: String
    val actionColor: androidx.compose.ui.graphics.Color
    val rawEntry: Double?
    val rawSl: Double?
    val rawTp: Double?

    when {
        primaryDirection == ApexDirection.BUY && hasQuote && snapshot.dataQualityReasons.isEmpty() -> {
            actionLabel = "BUY"
            actionColor = EmeraldBuy
            rawEntry = h1.entryPrice
            rawSl = h1.stopLoss
            rawTp = h1.tp1Price
        }
        primaryDirection == ApexDirection.SELL && hasQuote && snapshot.dataQualityReasons.isEmpty() -> {
            actionLabel = "SELL"
            actionColor = CrimsonSell
            rawEntry = h1.entryPrice
            rawSl = h1.stopLoss
            rawTp = h1.tp1Price
        }
        else -> {
            actionLabel = "HOLD"
            actionColor = SlateMuted
            rawEntry = null
            rawSl = null
            rawTp = null
        }
    }

    val isHold = actionLabel == "HOLD"
    val entryText = if (!isHold && rawEntry != null && rawEntry.isFinite()) {
        String.format(Locale.US, "%.2f", rawEntry + activePriceOffset)
    } else "—"
    val slText = if (!isHold && rawSl != null && rawSl.isFinite()) {
        String.format(Locale.US, "%.2f", rawSl + activePriceOffset)
    } else "—"
    val tpText = if (!isHold && rawTp != null && rawTp.isFinite()) {
        String.format(Locale.US, "%.2f", rawTp + activePriceOffset)
    } else "—"

    val sesiOk = snapshot.session.isTradable
    val dataOk = hasQuote && snapshot.dataQualityReasons.isEmpty() && snapshot.staleTickSec.isFinite() && snapshot.staleTickSec <= snapshot.maxAllowedStaleTickSec
    val remOk = snapshot.systemState != SystemState.COOLDOWN &&
        snapshot.systemState != SystemState.HALTED_LOCK &&
        snapshot.stress.tier != StressTier.FRACTURE &&
        snapshot.calendarStatus == MarketGuards.CalendarStatus.FRESH &&
        snapshot.gate.passed

    val signalNowMs = System.currentTimeMillis()
    val isGoldenHour = sesiOk && MarketSessionClock.isGoldenHour(signalNowMs)
    val sessionBadge = when {
        !sesiOk -> "SEPI"
        isGoldenHour -> "JAM EMAS"
        else -> "WASPADA"
    }
    val sessionBadgeColor = when (sessionBadge) {
        "JAM EMAS" -> EmeraldBuy
        "WASPADA" -> AmberGate
        else -> SlateMuted
    }
    val closedM15 = snapshot.candlesM15.filter { it.isClosedAt(15L * 60_000L, signalNowMs) }
    val sweepLabel: String? = if (closedM15.size >= 21) {
        val m15 = closedM15
        val last = m15.last()
        val prior = m15.subList(kotlin.math.max(0, m15.size - 21), m15.size - 1)
        val pHigh = prior.maxOf { it.high }
        val pLow = prior.minOf { it.low }
        val body = kotlin.math.abs(last.close - last.open).coerceAtLeast(0.05)
        val upWick = last.high - kotlin.math.max(last.open, last.close)
        val dnWick = kotlin.math.min(last.open, last.close) - last.low
        when {
            last.high >= pHigh && last.close < pHigh && upWick >= body * 1.8 -> "SWEEP ATAS"
            last.low <= pLow && last.close > pLow && dnWick >= body * 1.8 -> "SWEEP BAWAH"
            else -> null
        }
    } else null
    val htfAligned = (actionLabel == "BUY" && snapshot.indicators.htfBias == "BULLISH") ||
        (actionLabel == "SELL" && snapshot.indicators.htfBias == "BEARISH")
    val confConflict = snapshot.confluence.status == com.example.core.ConfluenceStatus.CONFLICT
    val gradeLabel = when {
        isHold || !dataOk || !remOk || confConflict -> "SKIP"
        isGoldenHour && htfAligned && snapshot.confluence.agreementCount >= 3 && sweepLabel == null -> "A+"
        htfAligned && snapshot.confluence.agreementCount >= 2 && sweepLabel == null -> "A"
        else -> "B"
    }
    val gradeColor = when (gradeLabel) {
        "A+" -> EmeraldBuy
        "A" -> EmeraldBuy
        "B" -> AmberGate
        else -> SlateMuted
    }

    val holdReason = when {
        !hasQuote -> "Menunggu harga live dari server..."
        snapshot.dataQualityReasons.isNotEmpty() -> snapshot.dataQualityReasons.first().take(90)
        snapshot.staleTickSec.isFinite() && snapshot.staleTickSec > snapshot.maxAllowedStaleTickSec ->
            "Harga terlambat ${snapshot.staleTickSec.toInt()} dtk (batas ${snapshot.maxAllowedStaleTickSec.toInt()} dtk)."
        !sesiOk -> "Di luar sesi trading aktif (${snapshot.session.label})."
        snapshot.calendarStatus != MarketGuards.CalendarStatus.FRESH ->
            "Menunggu kalender berita terbaru (${snapshot.calendarStatus.name})."
        snapshot.systemState == SystemState.COOLDOWN -> "Mode pendinginan aktif sementara."
        snapshot.systemState == SystemState.HALTED_LOCK -> "Terkunci oleh batas risiko harian/mingguan."
        snapshot.stress.tier == StressTier.FRACTURE -> "Volatilitas ekstrem — tahan entry."
        !snapshot.gate.passed -> "Filter proteksi aktif menahan entry."
        isHold -> "Menunggu kesepakatan sinyal BUY/SELL yang kuat."
        else -> null
    }

    TerminalCard(
        containerColor = CarbonSurface,
        borderColor = HairlineBorder,
        contentPadding = 14,
        modifier = Modifier.testTag("live_decision_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (!hasQuote) "MENUNGGU DATA" else "AKSI LIVE",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkSecondary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = MonoFont,
                        fontFeatureSettings = "tnum"
                    ),
                    color = actionColor,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Text(
                    text = "M15 OOS PF 0.57 (<1): nonaktif sebagai pemicu entry/alert.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberGate,
                    maxLines = 2,
                    modifier = Modifier.testTag("m15_oos_disabled_notice")
                )
                if (!holdReason.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = holdReason,
                        style = MaterialTheme.typography.labelSmall,
                        color = InkSecondary,
                        maxLines = 2
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = ElevatedGraphite,
                        border = BorderStroke(1.dp, gradeColor.copy(alpha = 0.65f))
                    ) {
                        Text(
                            text = "GRADE $gradeLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = gradeColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = ElevatedGraphite,
                        border = BorderStroke(1.dp, sessionBadgeColor.copy(alpha = 0.65f))
                    ) {
                        Text(
                            text = sessionBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = sessionBadgeColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (sweepLabel != null) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = AmberDim.copy(alpha = 0.72f),
                            border = BorderStroke(1.dp, AmberGate.copy(alpha = 0.75f))
                        ) {
                            Text(
                                text = "⚠ $sweepLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberGate,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = ElevatedGraphite,
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier.testTag("live_regime_streak_badge")
            ) {
                Text(
                    text = "${snapshot.regime.shortLabel} · ${snapshot.regimeStreak}/${ZfCoreEngine.HYSTERESIS_BARS_REQUIRED}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = MonoFont,
                        fontFeatureSettings = "tnum"
                    ),
                    color = BullionGold,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MetricCell(
                label = "ENTRY",
                value = entryText,
                valueColor = if (isHold) SlateMuted else InkPrimary,
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "SL",
                value = slText,
                valueColor = if (isHold) SlateMuted else CrimsonSell,
                modifier = Modifier.weight(1f)
            )
            MetricCell(
                label = "TP",
                value = tpText,
                valueColor = if (isHold) SlateMuted else EmeraldBuy,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedGraphite)
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .testTag("live_gates_strip"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            GateInlineToken(label = "Sesi", ok = sesiOk)
            Text("·", color = InkTertiary, style = MaterialTheme.typography.labelSmall)
            GateInlineToken(label = "Data", ok = dataOk, waiting = !hasQuote)
            Text("·", color = InkTertiary, style = MaterialTheme.typography.labelSmall)
            GateInlineToken(label = "Rem", ok = remOk)
        }
    }
}

@Composable
private fun GateInlineToken(
    label: String,
    ok: Boolean,
    waiting: Boolean = false
) {
    val statusText = when {
        waiting -> "HOLD"
        ok -> "OK"
        else -> "BLOCK"
    }
    val statusColor = when {
        waiting -> SlateMuted
        ok -> EmeraldBuy
        else -> CrimsonSell
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary,
            maxLines = 1
        )
        Text(
            text = statusText,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = MonoFont,
                fontFeatureSettings = "tnum"
            ),
            color = statusColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}