package com.example.aurum.ui.screens.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.aurum.data.local.ExperimentLogEntity
import com.example.aurum.domain.MonteCarloParams
import com.example.aurum.domain.MonteCarloResult
import com.example.aurum.ui.components.AurumCard
import com.example.aurum.ui.components.MonteCarloFanChart
import com.example.aurum.ui.components.TelemetryBadge
import com.example.aurum.ui.components.formatPct
import com.example.aurum.ui.theme.BullionGold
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
import com.example.aurum.ui.theme.SlateSurface
import com.example.aurum.ui.theme.TertiaryText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MonteCarloTab(
    params: MonteCarloParams,
    result: MonteCarloResult,
    isSimulating: Boolean,
    experiments: List<ExperimentLogEntity>,
    vaultClosedCount: Int = 0,
    useVaultEmpiricalR: Boolean = true,
    onToggleUseVaultR: (Boolean) -> Unit = {},
    onUpdateParams: ((MonteCarloParams) -> MonteCarloParams) -> Unit,
    onRunSimulation: (Boolean) -> Unit,
    onSaveExperiment: (String, String, String, String) -> Unit,
    onDeleteExperiment: (Long) -> Unit,
) {
    var showSaveDialog by remember { mutableStateOf(false) }

    val verdictFg = if (result.passesStressTest) SignalEmerald else SignalCrimson
    val verdictBg = if (result.passesStressTest) SignalEmeraldBg else SignalCrimsonBg

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Fan Chart & Key Stress Metrics
        AurumCard(borderColor = verdictFg.copy(alpha = 0.45f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = if (result.usedEmpiricalData) {
                            "DATA ASLI VAULT ($vaultClosedCount T) • BLOCK BOOTSTRAP"
                        } else {
                            "SIMULASI MANUAL • TOP-N & KELLY¼ (${params.simulations}×)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (result.usedEmpiricalData) SignalEmerald else BullionGold,
                    )
                    Text(
                        text = "Kurva Ekuitas & Stress Test",
                        style = MaterialTheme.typography.titleMedium,
                        color = ParchmentText,
                    )
                }
                TelemetryBadge(
                    text = if (result.passesStressTest) "LOLOS UJI" else "RENTAN",
                    fg = verdictFg,
                    bg = verdictBg,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = useVaultEmpiricalR,
                    onClick = { onToggleUseVaultR(true) },
                    label = { Text("Data Asli Vault ($vaultClosedCount)") },
                    enabled = vaultClosedCount >= 10,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SignalEmeraldBg,
                        selectedLabelColor = SignalEmerald,
                        containerColor = SlateSurface,
                        labelColor = SecondaryText,
                    ),
                    modifier = Modifier.testTag("mc_source_vault"),
                )
                FilterChip(
                    selected = !useVaultEmpiricalR || vaultClosedCount < 10,
                    onClick = { onToggleUseVaultR(false) },
                    label = { Text("Slider Manual") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SignalSapphire.copy(alpha = 0.2f),
                        selectedLabelColor = SignalSapphire,
                        containerColor = SlateSurface,
                        labelColor = SecondaryText,
                    ),
                    modifier = Modifier.testTag("mc_source_manual"),
                )
            }
            Spacer(modifier = Modifier.height(8.dp))

            MonteCarloFanChart(result = result)

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                McStatItem(
                    label = "Expectancy",
                    value = String.format(Locale.US, "%+.2fR", result.expectancyR),
                    color = if (result.expectancyR > 0) SignalEmerald else SignalCrimson,
                )
                McStatItem(
                    label = "DD Median",
                    value = String.format(Locale.US, "%.1f%%", result.medianMaxDrawdownPct),
                    color = SignalAmber,
                )
                McStatItem(
                    label = "DD P95",
                    value = String.format(Locale.US, "%.1f%%", result.p95MaxDrawdownPct),
                    color = if (result.p95MaxDrawdownPct <= 25.0) BullionGold else SignalCrimson,
                )
                McStatItem(
                    label = "Risk of Ruin",
                    value = String.format(Locale.US, "%.1f%%", result.riskOfRuinPct),
                    color = if (result.riskOfRuinPct <= 15.0) SignalEmerald else SignalCrimson,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(ObsidianBg.copy(alpha = 0.65f))
                    .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                McStatItem(
                    label = "Profit Factor",
                    value = String.format(Locale.US, "%.2f", result.profitFactor),
                    color = when {
                        result.profitFactor >= 1.15 -> SignalEmerald
                        result.profitFactor >= 1.0 -> SignalAmber
                        else -> SignalCrimson
                    },
                )
                McStatItem(
                    label = "Streak P95",
                    value = "${result.maxLosingStreakP95}×",
                    color = if (result.maxLosingStreakP95 <= 7) SignalAmber else SignalCrimson,
                )
                McStatItem(
                    label = "Ret / DD",
                    value = String.format(Locale.US, "%.2f", result.returnToDdRatio),
                    color = when {
                        result.returnToDdRatio >= 1.0 -> SignalEmerald
                        result.returnToDdRatio > 0.0 -> BullionGold
                        else -> SignalCrimson
                    },
                )
                McStatItem(
                    label = "Optimal Tumbuh",
                    value = if (result.optimalGrowthRiskPct > 0.0) {
                        String.format(Locale.US, "%.2f%%", result.optimalGrowthRiskPct)
                    } else {
                        "0%"
                    },
                    color = if (result.optimalGrowthRiskPct > 0.0) SignalEmerald else SignalCrimson,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Lolos bila E > 0, PF ≥ 1.15, Ruin ≤ 15%, DD P95 ≤ 25% • Risiko Optimal Tumbuh memaksimalkan median ekuitas majemuk dalam batas DD P95 ≤ 25%.",
                style = MaterialTheme.typography.bodySmall,
                color = TertiaryText,
            )

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { onRunSimulation(true) },
                    enabled = !isSimulating,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BullionGold,
                        contentColor = ObsidianBg,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("mc_run_btn"),
                ) {
                    if (isSimulating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = ObsidianBg,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Jalankan Acak")
                    }
                }
                OutlinedButton(
                    onClick = { showSaveDialog = true },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("mc_save_log_btn"),
                ) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = "Simpan ke Log", tint = BullionGold, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Simpan", color = BullionGold)
                }
            }
        }

        // Simulation Parameter Sliders
        AurumCard {
            Text("Parameter Strategi & Uji Ekstrem", style = MaterialTheme.typography.titleMedium, color = ParchmentText)
            Spacer(modifier = Modifier.height(10.dp))

            LabeledSlider(
                label = "Win Rate Asumsi",
                valueText = "${params.winRatePct.toInt()}%",
                value = params.winRatePct.toFloat(),
                range = 25f..70f,
                accent = SignalSapphire,
                onValueChange = { v -> onUpdateParams { it.copy(winRatePct = v.toDouble()) } },
                tag = "mc_winrate_slider",
            )
            LabeledSlider(
                label = "Rata-rata Win (R-Multiple)",
                valueText = "${String.format(Locale.US, "%.1f", params.avgWinR)}R",
                value = params.avgWinR.toFloat(),
                range = 1.0f..4.0f,
                accent = SignalEmerald,
                onValueChange = { v ->
                    val r = (v * 10).toInt() / 10.0
                    onUpdateParams { it.copy(avgWinR = r) }
                },
                tag = "mc_avgr_slider",
            )
            LabeledSlider(
                label = "Risiko per Transaksi",
                valueText = "${String.format(Locale.US, "%.2f", params.riskPerTradePct)}%",
                value = params.riskPerTradePct.toFloat(),
                range = 0.25f..2.0f,
                accent = BullionGold,
                onValueChange = { v ->
                    val r = (v * 20).toInt() / 20.0
                    onUpdateParams { it.copy(riskPerTradePct = r) }
                },
                tag = "mc_risk_slider",
            )
            LabeledSlider(
                label = "Penalti Slippage Rugi",
                valueText = "${String.format(Locale.US, "%.1f", params.slippageMultiplier)}×",
                value = params.slippageMultiplier.toFloat(),
                range = 1.0f..3.0f,
                accent = if (params.slippageMultiplier >= 2.0) SignalCrimson else SignalAmber,
                onValueChange = { v ->
                    val r = (v * 2).toInt() / 2.0
                    onUpdateParams { it.copy(slippageMultiplier = r) }
                },
                tag = "mc_slip_slider",
            )

            Spacer(modifier = Modifier.height(6.dp))
            Text("Hapus Trade Terbaik (Top-N Removal)", style = MaterialTheme.typography.bodySmall, color = SecondaryText)
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 5, 10).forEach { n ->
                    val selected = params.topNRemoved == n
                    FilterChip(
                        selected = selected,
                        onClick = {
                            onUpdateParams { it.copy(topNRemoved = n) }
                            onRunSimulation(false)
                        },
                        label = { Text(if (n == 0) "Tanpa Hapus" else "Hapus $n") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SignalCrimsonBg,
                            selectedLabelColor = SignalCrimson,
                            containerColor = SlateSurface,
                            labelColor = SecondaryText,
                        ),
                        modifier = Modifier.testTag("mc_topn_$n"),
                    )
                }
            }
        }

        // Local Experiment Log (Room)
        AurumCard {
            Text(
                text = "Log Eksperimen Tersimpan (${experiments.size})",
                style = MaterialTheme.typography.titleMedium,
                color = ParchmentText,
            )
            Text(
                text = "Catat semua percobaan agar Anda tidak tertipu oleh seleksi bias (data mining).",
                style = MaterialTheme.typography.bodySmall,
                color = SecondaryText,
            )
            Spacer(modifier = Modifier.height(10.dp))
            if (experiments.isEmpty()) {
                Text(
                    text = "Belum ada catatan eksperimen. Tekan \"Simpan\" setelah menjalankan simulasi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TertiaryText,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    experiments.forEach { log ->
                        ExperimentLogRow(
                            log = log,
                            onDelete = { onDeleteExperiment(log.id) },
                        )
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        SaveExperimentDialog(
            onDismiss = { showSaveDialog = false },
            onSave = { name, model, tactic, note ->
                onSaveExperiment(name, model, tactic, note)
                showSaveDialog = false
            },
        )
    }
}

@Composable
private fun McStatItem(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TertiaryText)
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Bold,
            ),
            color = color,
        )
    }
}

@Composable
private fun ExperimentLogRow(
    log: ExperimentLogEntity,
    onDelete: () -> Unit,
) {
    val dateStr = remember(log.timestampMs) {
        SimpleDateFormat("dd MMM • HH:mm", Locale.getDefault()).format(Date(log.timestampMs))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianBg.copy(alpha = 0.7f))
            .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(log.strategyName, style = MaterialTheme.typography.titleSmall, color = ParchmentText)
                Text(dateStr, style = MaterialTheme.typography.labelSmall, color = TertiaryText)
            }
            Text(
                text = "${log.tacticName}  •  ${log.modelName}",
                style = MaterialTheme.typography.bodySmall,
                color = SecondaryText,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "WR ${log.winRatePct.toInt()}% • E ${String.format(Locale.US, "%+.2fR", log.expectancyR)} • P95 DD ${formatPct(-log.maxDrawdownP95Pct)} • Top-${log.topNRemoved}",
                style = MaterialTheme.typography.labelSmall,
                color = BullionGold,
            )
            if (log.notes.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(log.notes, style = MaterialTheme.typography.bodySmall, color = TertiaryText)
            }
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.testTag("exp_delete_${log.id}"),
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = "Hapus log eksperimen",
                tint = SignalCrimson.copy(alpha = 0.8f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SaveExperimentDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("Volatility & Regime") }
    var tactic by remember { mutableStateOf("Trend Pullback") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        titleContentColor = ParchmentText,
        textContentColor = SecondaryText,
        title = { Text("Simpan Log Eksperimen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nama Hipotesis / Versi") },
                    placeholder = { Text("mis. Pullback London H1 v2") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("exp_name_input"),
                )
                OutlinedTextField(
                    value = tactic,
                    onValueChange = { tactic = it },
                    label = { Text("Taktik") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model Riset Utama") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Catatan (Opsional)") },
                    placeholder = { Text("Kondisi rezim / observasi spread") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name, model, tactic, notes) },
                modifier = Modifier.testTag("exp_confirm_save_btn"),
            ) {
                Text("Simpan", color = BullionGold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal", color = SecondaryText)
            }
        },
    )
}
