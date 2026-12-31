package com.example.aurum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dangerous
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.aurum.data.ExecutionTactic
import com.example.aurum.data.ResearchModel
import com.example.aurum.data.TacticCategory
import com.example.aurum.data.XauGuideRepository
import com.example.aurum.ui.components.AurumCard
import com.example.aurum.ui.components.MetricBar
import com.example.aurum.ui.components.SectionHeader
import com.example.aurum.ui.components.SegmentedSwitch
import com.example.aurum.ui.components.TelemetryBadge
import com.example.aurum.ui.components.bgColor
import com.example.aurum.ui.components.fgColor
import com.example.aurum.ui.theme.BullionGold
import com.example.aurum.ui.theme.BullionGoldContainer
import com.example.aurum.ui.theme.HairlineBorder
import com.example.aurum.ui.theme.MonoFontFamily
import com.example.aurum.ui.theme.ObsidianBg
import com.example.aurum.ui.theme.ParchmentText
import com.example.aurum.ui.theme.SecondaryText
import com.example.aurum.ui.theme.SignalAmber
import com.example.aurum.ui.theme.SignalCrimson
import com.example.aurum.ui.theme.SignalCrimsonBg
import com.example.aurum.ui.theme.SignalEmerald
import com.example.aurum.ui.theme.SignalEmeraldBg
import com.example.aurum.ui.theme.SignalSapphire
import com.example.aurum.ui.theme.SlateElevated
import com.example.aurum.ui.theme.SlateSurface
import com.example.aurum.ui.theme.TertiaryText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(
    modifier: Modifier = Modifier,
) {
    var selectedSegment by remember { mutableIntStateOf(0) } // 0 = 6 Model, 1 = 7 Taktik
    var selectedCategory by remember { mutableStateOf(TacticCategory.ALL) }
    var activeModel by remember { mutableStateOf<ResearchModel?>(null) }
    var activeTactic by remember { mutableStateOf<ExecutionTactic?>(null) }

    val filteredTactics = remember(selectedCategory) {
        if (selectedCategory == TacticCategory.ALL) {
            XauGuideRepository.executionTactics
        } else {
            XauGuideRepository.executionTactics.filter { it.category == selectedCategory }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .testTag("models_screen_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionHeader(
                kicker = "Bagian 1 & 2 • Pustaka Riset",
                title = if (selectedSegment == 0) "6 Keluarga Model" else "7 Taktik Eksekusi",
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (selectedSegment == 0) {
                    "Model yang paling bertahan bukanlah peramal harga kebal waktu, melainkan pembaca konteks, volatilitas, dan arus besar."
                } else {
                    "Pilih satu taktik sederhana dan uji ketat sebelum naik lot. Ketuk kartu untuk melihat detail eksekusi & risiko."
                },
                style = MaterialTheme.typography.bodySmall,
                color = SecondaryText,
            )
            Spacer(modifier = Modifier.height(14.dp))
            SegmentedSwitch(
                options = listOf("6 Model Riset", "7 Taktik Eksekusi"),
                selectedIndex = selectedSegment,
                onSelect = { selectedSegment = it },
                tagPrefix = "models_segment",
            )
        }

        if (selectedSegment == 0) {
            items(XauGuideRepository.researchModels, key = { it.id }) { model ->
                ResearchModelCard(
                    model = model,
                    onClick = { activeModel = model },
                )
            }
        } else {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TacticCategory.entries.forEach { cat ->
                        val selected = selectedCategory == cat
                        val accent = if (cat == TacticCategory.DANGER) SignalCrimson else BullionGold
                        FilterChip(
                            selected = selected,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accent.copy(alpha = 0.2f),
                                selectedLabelColor = accent,
                                containerColor = SlateSurface,
                                labelColor = SecondaryText,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = HairlineBorder,
                                selectedBorderColor = accent.copy(alpha = 0.6f),
                            ),
                            modifier = Modifier.testTag("tactic_filter_${cat.name.lowercase()}"),
                        )
                    }
                }
            }
            items(filteredTactics, key = { it.id }) { tactic ->
                ExecutionTacticCard(
                    tactic = tactic,
                    onClick = { activeTactic = tactic },
                )
            }
        }
    }

    // Model Detail ModalBottomSheet
    activeModel?.let { model ->
        ModalBottomSheet(
            onDismissRequest = { activeModel = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SlateSurface,
            contentColor = ParchmentText,
        ) {
            ModelDetailSheetContent(model = model)
        }
    }

    // Tactic Detail ModalBottomSheet
    activeTactic?.let { tactic ->
        ModalBottomSheet(
            onDismissRequest = { activeTactic = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SlateSurface,
            contentColor = ParchmentText,
        ) {
            TacticDetailSheetContent(tactic = tactic)
        }
    }
}

@Composable
private fun ResearchModelCard(
    model: ResearchModel,
    onClick: () -> Unit,
) {
    val fg = model.tone.fgColor()
    val bg = model.tone.bgColor()

    AurumCard(
        onClick = onClick,
        borderColor = if (model.isMostConsistent) SignalEmerald.copy(alpha = 0.6f) else HairlineBorder,
        modifier = Modifier.testTag("model_card_${model.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(bg)
                        .border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${model.number}",
                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
                        color = fg,
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                TelemetryBadge(text = model.roleTag, fg = fg, bg = bg)
            }
            if (model.isMostConsistent) {
                Spacer(modifier = Modifier.width(6.dp))
                TelemetryBadge(text = "KONSISTEN", fg = SignalEmerald, bg = SignalEmeraldBg)
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = model.title,
            style = MaterialTheme.typography.titleLarge,
            color = ParchmentText,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = model.core,
            style = MaterialTheme.typography.bodySmall,
            color = SecondaryText,
            maxLines = 2,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MetricBar(
                label = "Tren",
                value = model.regimeTrendScore,
                color = SignalSapphire,
                modifier = Modifier.weight(1f),
            )
            MetricBar(
                label = "Range",
                value = model.regimeRangeScore,
                color = SignalAmber,
                modifier = Modifier.weight(1f),
            )
            MetricBar(
                label = "Badai",
                value = model.regimeHighVolScore,
                color = SignalEmerald,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Horizon: ${model.horizon}  •  Ketuk untuk analisis lengkap",
            style = MaterialTheme.typography.labelSmall,
            color = TertiaryText,
        )
    }
}

@Composable
private fun ExecutionTacticCard(
    tactic: ExecutionTactic,
    onClick: () -> Unit,
) {
    val fg = tactic.tone.fgColor()
    val bg = tactic.tone.bgColor()

    AurumCard(
        onClick = onClick,
        containerColor = if (tactic.isDangerous) SignalCrimsonBg.copy(alpha = 0.6f) else SlateElevated,
        borderColor = if (tactic.isDangerous) SignalCrimson.copy(alpha = 0.7f) else HairlineBorder,
        modifier = Modifier.testTag("tactic_card_${tactic.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(bg)
                        .border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${tactic.number}",
                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
                        color = fg,
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                TelemetryBadge(
                    text = if (tactic.isDangerous) "BERBAHAYA • TAIL RISK" else tactic.category.label,
                    fg = fg,
                    bg = bg,
                )
            }
            if (tactic.isDangerous) {
                Icon(
                    imageVector = Icons.Rounded.Dangerous,
                    contentDescription = "Berbahaya",
                    tint = SignalCrimson,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = tactic.title,
            style = MaterialTheme.typography.titleLarge,
            color = if (tactic.isDangerous) SignalCrimson else ParchmentText,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = tactic.summary,
            style = MaterialTheme.typography.bodySmall,
            color = SecondaryText,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MetricBar(
                label = "Sensitivitas Spread",
                value = tactic.spreadSensitivity,
                color = if (tactic.spreadSensitivity >= 0.7f) SignalCrimson else SignalAmber,
                modifier = Modifier.weight(1f),
            )
            MetricBar(
                label = "Keamanan Statistik",
                value = tactic.statisticalSafety,
                color = when {
                    tactic.statisticalSafety >= 0.75f -> SignalEmerald
                    tactic.statisticalSafety >= 0.45f -> SignalAmber
                    else -> SignalCrimson
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ModelDetailSheetContent(model: ResearchModel) {
    val fg = model.tone.fgColor()
    val bg = model.tone.bgColor()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TelemetryBadge(text = "MODEL 0${model.number}", fg = fg, bg = bg)
            Spacer(modifier = Modifier.width(8.dp))
            TelemetryBadge(text = model.roleTag, fg = BullionGold, bg = BullionGoldContainer)
        }
        Text(
            text = model.title,
            style = MaterialTheme.typography.headlineMedium,
            color = ParchmentText,
        )
        Text(
            text = model.core,
            style = MaterialTheme.typography.bodyLarge,
            color = SecondaryText,
        )
        HorizontalDivider(color = HairlineBorder)
        DetailInfoBlock(title = "Horizon Utama", body = model.horizon, accent = fg)
        DetailInfoBlock(title = "Peran Dalam Sistem Sinyal", body = model.signalRole, accent = SignalSapphire)
        DetailInfoBlock(title = "Kelebihan", body = model.strength, accent = SignalEmerald)
        DetailInfoBlock(title = "Kelemahan & Risiko", body = model.weakness, accent = SignalCrimson)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(SlateElevated)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "SKOR KESESUAIAN REZIM PASAR",
                style = MaterialTheme.typography.labelSmall,
                color = BullionGold,
            )
            MetricBar("Pasar Tren Kuat", model.regimeTrendScore, SignalSapphire)
            MetricBar("Pasar Mendatar (Range)", model.regimeRangeScore, SignalAmber)
            MetricBar("Volatilitas Tinggi / Badai", model.regimeHighVolScore, SignalEmerald)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(BullionGoldContainer)
                .border(1.dp, BullionGold.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Rounded.Verified,
                contentDescription = null,
                tint = BullionGold,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = model.practicalTip,
                style = MaterialTheme.typography.bodySmall,
                color = ParchmentText,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TacticDetailSheetContent(tactic: ExecutionTactic) {
    val fg = tactic.tone.fgColor()
    val bg = tactic.tone.bgColor()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TelemetryBadge(text = "TAKTIK 0${tactic.number}", fg = fg, bg = bg)
            if (tactic.isDangerous) {
                Spacer(modifier = Modifier.width(8.dp))
                TelemetryBadge(text = "HINDARI DI XAU/USD", fg = SignalCrimson, bg = SignalCrimsonBg)
            }
        }
        Text(
            text = tactic.title,
            style = MaterialTheme.typography.headlineMedium,
            color = if (tactic.isDangerous) SignalCrimson else ParchmentText,
        )
        Text(
            text = tactic.summary,
            style = MaterialTheme.typography.bodyLarge,
            color = SecondaryText,
        )
        HorizontalDivider(color = HairlineBorder)
        DetailInfoBlock(title = "Konsep Eksekusi", body = tactic.entryConcept, accent = fg)
        DetailInfoBlock(title = "Kecocokan Pasar", body = tactic.marketFit, accent = SignalSapphire)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (tactic.isDangerous) SignalCrimsonBg else SignalAmber.copy(alpha = 0.12f))
                .border(
                    1.dp,
                    if (tactic.isDangerous) SignalCrimson.copy(alpha = 0.65f) else SignalAmber.copy(alpha = 0.4f),
                    RoundedCornerShape(12.dp),
                )
                .padding(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = if (tactic.isDangerous) Icons.Rounded.Dangerous else Icons.Rounded.Warning,
                contentDescription = null,
                tint = if (tactic.isDangerous) SignalCrimson else SignalAmber,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = tactic.riskWarning,
                style = MaterialTheme.typography.bodySmall,
                color = ParchmentText,
            )
        }

        if (tactic.recommendedModels.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "KOMBINASI MODEL YANG DISARANKAN",
                    style = MaterialTheme.typography.labelSmall,
                    color = BullionGold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    tactic.recommendedModels.forEach { mName ->
                        TelemetryBadge(
                            text = mName,
                            fg = ParchmentText,
                            bg = SlateElevated,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailInfoBlock(
    title: String,
    body: String,
    accent: androidx.compose.ui.graphics.Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = accent,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = ParchmentText,
        )
    }
}
