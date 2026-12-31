package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.EngineSnapshot
import com.example.core.MarketRegime
import com.example.core.RecapPeriod
import com.example.core.SignalFilterHelper
import com.example.core.SignalRecapCalculator
import com.example.core.SignalSortOrder
import com.example.core.SignalStatus
import com.example.core.TradingSignal
import com.example.data.local.SignalJournalNotesStore
import com.example.ui.components.TerminalCard
import com.example.ui.components.regimeColor
import com.example.ui.screens.signals.PlaybookEligibilityCard
import com.example.ui.screens.signals.RegimeFilterChip
import com.example.ui.screens.signals.RegimePerformanceCard
import com.example.ui.screens.signals.SignalHistoryRow
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CyanDim
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.IceCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import java.util.Locale

@Composable
fun SignalsScreen(
    snapshot: EngineSnapshot,
    signals: List<TradingSignal>,
    nowTickMs: Long,
    onUpdateOutcome: (TradingSignal, SignalStatus, Double?) -> Unit,
    brokerPriceOffsetUsd: Double = 0.0
) {
    val screenContext = LocalContext.current
    var journalNotes by remember {
        mutableStateOf(SignalJournalNotesStore.getAllNotes(screenContext))
    }
    var filter by remember { mutableStateOf("SEMUA") }
    var regimeFilter by remember { mutableStateOf<MarketRegime?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(SignalSortOrder.NEWEST) }
    var recapPeriod by remember { mutableStateOf(RecapPeriod.DAYS_30) }
    val recap = remember(signals, recapPeriod, nowTickMs / 60_000L) {
        SignalRecapCalculator.compute(signals, recapPeriod, nowTickMs)
    }
    val regimeStats = remember(signals) {
        SignalFilterHelper.computeRegimeStats(signals)
    }
    val filtered = remember(signals, filter, searchQuery, sortOrder, regimeFilter) {
        SignalFilterHelper.filterAndSort(signals, filter, searchQuery, sortOrder, regimeFilter)
    }
    val onSaveJournalNote: (String, String) -> Unit = { key, text ->
        val saved = SignalJournalNotesStore.saveNote(screenContext, key, text)
        journalNotes = journalNotes.toMutableMap().apply {
            if (saved.isEmpty()) remove(key) else put(key, saved)
        }
    }
    val onDeleteJournalNote: (String) -> Unit = { key ->
        SignalJournalNotesStore.deleteNote(screenContext, key)
        journalNotes = journalNotes.toMutableMap().apply { remove(key) }
    }

    var showDetails by rememberSaveable { mutableStateOf(false) }
    val holdCount = recap.activeCount + recap.expiredCount

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isTwoColumn = maxWidth >= 720.dp
        val signalPairs = remember(filtered, isTwoColumn) {
            if (isTwoColumn) filtered.chunked(2) else emptyList()
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("signals_screen_list"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Signal Performance Recap Card (100% real data from Room Vault)
            item {
                SignalRecapCard(
                    recap = recap,
                    selectedPeriod = recapPeriod,
                    shadowSummary = snapshot.shadowSummary,
                    onSelectPeriod = { recapPeriod = it },
                    holdCount = holdCount,
                    totalSignalsCount = recap.totalSignals
                )
            }

            val unconfirmedSignals = signals.filter { it.status == SignalStatus.ACTIVE }
            val unconfirmedCount = unconfirmedSignals.size
            if (unconfirmedCount > 0) {
                val unconfirmedRiskPct = unconfirmedSignals.sumOf { s ->
                    s.riskPctUsed.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                }
                val riskNote = if (unconfirmedRiskPct > 0.0) {
                    String.format(Locale.US, " (eksposur maks. %.2f%% bila semua dieksekusi)", unconfirmedRiskPct)
                } else ""
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unconfirmed_signals_warning"),
                        shape = RoundedCornerShape(10.dp),
                        color = AmberDim.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, AmberGate.copy(alpha = 0.7f))
                    ) {
                        Text(
                            text = "Konfirmasi dibutuhkan: $unconfirmedCount sinyal belum dijawab$riskNote. Batas rugi harian/mingguan hanya menghitung sinyal berstatus DIEKSEKUSI.",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberGate,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            // 2. Collapsible Secondary Analytics ("Detail Teknis") so Recap + compact history stay uncluttered
            item {
                TerminalCard(
                    contentPadding = 12,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable { showDetails = !showDetails }
                        .testTag("signals_detail_teknis_toggle")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Detail Teknis · Peringkat & Rezim",
                            style = MaterialTheme.typography.titleSmall,
                            color = InkPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Icon(
                            imageVector = if (showDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "Tampilkan detail teknis sinyal",
                            tint = BullionGold,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    AnimatedVisibility(visible = showDetails) {
                        Column(
                            modifier = Modifier.padding(top = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            LiveEngineLeaderboardCard(
                                soloRows = snapshot.liveEngineLeaderboard,
                                confluenceRows = snapshot.confluenceEngineLeaderboard,
                                soloClosedTotal = snapshot.soloLiveTradesTotal,
                                soloActiveCount = snapshot.soloLiveActiveCount
                            )
                            if (isTwoColumn) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        RegimePerformanceCard(
                                            rows = regimeStats,
                                            selectedRegime = regimeFilter,
                                            onSelectRegime = { regimeFilter = it }
                                        )
                                    }
                                    Box(modifier = Modifier.weight(1f)) {
                                        PlaybookEligibilityCard(snapshot = snapshot)
                                    }
                                }
                            } else {
                                RegimePerformanceCard(
                                    rows = regimeStats,
                                    selectedRegime = regimeFilter,
                                    onSelectRegime = { regimeFilter = it }
                                )
                                PlaybookEligibilityCard(snapshot = snapshot)
                            }
                        }
                    }
                }
            }

            // 3. Search, Sort, Status & Regime Filter Controls
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = "Cari playbook, rezim, harga, alasan, atau ID sinyal…",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "Cari sinyal",
                                tint = BullionGold,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.testTag("signal_search_clear")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Bersihkan pencarian",
                                        tint = InkSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BullionGold,
                            unfocusedBorderColor = HairlineBorder,
                            focusedTextColor = InkPrimary,
                            unfocusedTextColor = InkPrimary,
                            cursorColor = BullionGold
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("signal_search_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Menampilkan ${filtered.size} dari ${signals.size} sinyal" +
                                (regimeFilter?.let { " · Rezim ${it.shortLabel}" } ?: ""),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = InkSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SignalSortOrder.entries.forEach { order ->
                                val selected = sortOrder == order
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (selected) CyanDim else ElevatedGraphite,
                                    border = BorderStroke(1.dp, if (selected) IceCyan else HairlineBorder),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clickable { sortOrder = order }
                                        .testTag("signal_sort_${order.name.lowercase()}")
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = order.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) IceCyan else InkSecondary,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Market Regime filter chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val allSelected = regimeFilter == null
                        RegimeFilterChip(
                            label = "SEMUA REZIM",
                            selected = allSelected,
                            activeColor = BullionGold,
                            testTag = "signal_regime_filter_all"
                        ) { regimeFilter = null }

                        MarketRegime.entries.forEach { regime ->
                            RegimeFilterChip(
                                label = regime.shortLabel,
                                selected = regimeFilter == regime,
                                activeColor = regimeColor(regime),
                                testTag = "signal_regime_filter_${regime.name.lowercase()}"
                            ) {
                                regimeFilter = if (regimeFilter == regime) null else regime
                            }
                        }
                    }

                    // Status / direction / playbook chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SignalFilterHelper.filterTags.forEach { tag ->
                            val selected = filter == tag
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { filter = tag }
                                    .testTag("signal_filter_$tag"),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (selected) GoldContainer else ElevatedGraphite,
                                    border = BorderStroke(1.dp, if (selected) BullionGold else HairlineBorder)
                                ) {
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) BullionGold else InkSecondary,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Signal History List (2-column grid on tablets / unfolded foldables)
            if (filtered.isEmpty()) {
                val hasFilter = filter != "SEMUA" || regimeFilter != null || searchQuery.isNotBlank()
                item {
                    TerminalCard {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoGraph,
                                contentDescription = null,
                                tint = BullionGold.copy(alpha = 0.7f),
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = if (hasFilter) "Tidak Ada Sinyal yang Cocok" else "Belum Ada Sinyal Terarsip",
                                style = MaterialTheme.typography.titleMedium,
                                color = InkPrimary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (hasFilter) {
                                    "Coba reset filter status, rezim, atau gunakan kata kunci lain."
                                } else {
                                    "Hanya menyimpan sinyal terverifikasi yang lolos seluruh 7 gerbang Execution Realism dan memiliki Net RR ≥ 1.35R."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                            if (hasFilter) {
                                Spacer(modifier = Modifier.height(12.dp))
                                OutlinedButton(
                                    onClick = {
                                        filter = "SEMUA"
                                        regimeFilter = null
                                        searchQuery = ""
                                        sortOrder = SignalSortOrder.NEWEST
                                    },
                                    border = BorderStroke(1.dp, BullionGold.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("signal_reset_filter_button")
                                ) {
                                    Text("Reset Filter & Pencarian", color = BullionGold, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            } else if (isTwoColumn) {
                items(signalPairs, key = { pair -> pair.joinToString("|") { it.idempotencyKey } }) { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            SignalHistoryRow(
                                signal = pair[0],
                                brokerPriceOffsetUsd = brokerPriceOffsetUsd,
                                journalNote = journalNotes[pair[0].idempotencyKey].orEmpty(),
                                onSaveJournalNote = { onSaveJournalNote(pair[0].idempotencyKey, it) },
                                onDeleteJournalNote = { onDeleteJournalNote(pair[0].idempotencyKey) },
                                onUpdateOutcome = onUpdateOutcome
                            )
                        }
                        if (pair.size > 1) {
                            Box(modifier = Modifier.weight(1f)) {
                                SignalHistoryRow(
                                    signal = pair[1],
                                    brokerPriceOffsetUsd = brokerPriceOffsetUsd,
                                    journalNote = journalNotes[pair[1].idempotencyKey].orEmpty(),
                                    onSaveJournalNote = { onSaveJournalNote(pair[1].idempotencyKey, it) },
                                    onDeleteJournalNote = { onDeleteJournalNote(pair[1].idempotencyKey) },
                                    onUpdateOutcome = onUpdateOutcome
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            } else {
                items(filtered, key = { it.idempotencyKey }) { sig ->
                    SignalHistoryRow(
                        signal = sig,
                        brokerPriceOffsetUsd = brokerPriceOffsetUsd,
                        journalNote = journalNotes[sig.idempotencyKey].orEmpty(),
                        onSaveJournalNote = { onSaveJournalNote(sig.idempotencyKey, it) },
                        onDeleteJournalNote = { onDeleteJournalNote(sig.idempotencyKey) },
                        onUpdateOutcome = onUpdateOutcome
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }
}
