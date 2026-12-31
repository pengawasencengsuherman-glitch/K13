package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import com.example.core.CandidateVerdict
import com.example.core.EngineRole
import com.example.core.ForensicUiSummary
import com.example.core.ImportedOhlcDataset
import com.example.core.VerificationTag
import com.example.ui.components.SectionHeader
import com.example.ui.components.TerminalCard
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.IceCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.VoidObsidian
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ForensicDiagnosticsCard(
    forensicSummary: ForensicUiSummary?,
    importedDataset: ImportedOhlcDataset?,
    selectiveBeV1Enabled: Boolean,
    importStatusMsg: Pair<String, Boolean>?,
    onToggleSelectiveBeV1: (Boolean) -> Unit,
    onPickCsvClick: () -> Unit,
    onClearCsvClick: () -> Unit
) {
    var showCorrelationMatrix by remember { mutableStateOf(false) }

    TerminalCard {
        SectionHeader(
            title = "Diagnostik Forensik & Data CSV",
            badge = forensicSummary?.verdict?.label ?: "HOLD_DATA",
            badgeColor = when (forensicSummary?.verdict) {
                CandidateVerdict.PROMOTE_SHADOW -> EmeraldBuy
                CandidateVerdict.KEEP_BASELINE -> CrimsonSell
                else -> AmberGate
            }
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Paritas aktif: Swap Rabu 3× · Lock Jumat 16:00 ET · Simulasi BE terpisah V2/V3/Ortogonal.",
            style = MaterialTheme.typography.labelSmall,
            color = IceCyan
        )

        Spacer(modifier = Modifier.height(10.dp))
        // Toggle BE Selektif V1
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(ElevatedGraphite)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "BE Selektif (Nonaktif PULSE-V V2 & ENTROPY-K V2)",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Hindari BE dini pada 2 mesin yang paling terdampak stop-out.",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkTertiary
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = selectiveBeV1Enabled,
                onCheckedChange = onToggleSelectiveBeV1,
                modifier = Modifier.testTag("toggle_selective_be_v1"),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = VoidObsidian,
                    checkedTrackColor = BullionGold
                )
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        // Zero-permission SAF CSV OHLC import controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onPickCsvClick,
                border = BorderStroke(1.dp, if (importedDataset != null) EmeraldBuy else HairlineBorder),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("import_ohlc_csv_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.UploadFile,
                    contentDescription = "Impor CSV OHLC M15 atau H1",
                    modifier = Modifier.size(18.dp),
                    tint = if (importedDataset != null) EmeraldBuy else BullionGold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (importedDataset != null) "Ganti CSV OHLC" else "Impor CSV OHLC (2023–2025)",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (importedDataset != null) EmeraldBuy else ChampagneGold,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            if (importedDataset != null) {
                IconButton(
                    onClick = onClearCsvClick,
                    modifier = Modifier.testTag("clear_ohlc_csv_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Hapus dataset CSV impor",
                        tint = InkSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        importedDataset?.let { ds ->
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (ds.has2023To2025Coverage) EmeraldBuy.copy(alpha = 0.14f) else AmberDim)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = ds.summaryLabel + if (ds.skippedRows > 0) " · ${ds.skippedRows} dilewati" else "",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = if (ds.has2023To2025Coverage) EmeraldBuy else AmberGate
                )
            }
        }
        importStatusMsg?.let { (msg, ok) ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = if (ok) EmeraldBuy else CrimsonSell
            )
        }

        if (forensicSummary != null) {
            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = HairlineBorder)
            Spacer(modifier = Modifier.height(8.dp))

            val tagColor = if (forensicSummary.verificationTag == VerificationTag.VERIFIED_ON_DATA) EmeraldBuy else AmberGate
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = forensicSummary.verificationTag.label,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = tagColor,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = forensicSummary.datasetLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = InkTertiary
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MetricMiniBox(
                    label = "2× Cost Net",
                    value = String.format(Locale.US, "%+.2fR", forensicSummary.stress2xNetR),
                    valueColor = if (forensicSummary.stress2xNetR > 0.0) EmeraldBuy else CrimsonSell,
                    modifier = Modifier.weight(1f)
                )
                MetricMiniBox(
                    label = "Top-3 Rem",
                    value = String.format(Locale.US, "%+.2fR", forensicSummary.top3RemainingNetR),
                    valueColor = if (forensicSummary.top3RemainingNetR > 0.0) EmeraldBuy else CrimsonSell,
                    modifier = Modifier.weight(1f)
                )
                MetricMiniBox(
                    label = "BE − Raw Δ",
                    value = String.format(Locale.US, "%+.2fR", forensicSummary.beDeltaR),
                    valueColor = if (forensicSummary.beDeltaR >= 0.0) IceCyan else AmberGate,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = String.format(
                    Locale.US,
                    "Rata-rata biaya: %.3fR/trade · BE divergen: %d trade · Pasangan redundan: %d",
                    forensicSummary.avgCostR,
                    forensicSummary.beDivergedTrades,
                    forensicSummary.redundantPairCount
                ),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                color = InkSecondary
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Status Peran Mesin",
                style = MaterialTheme.typography.labelSmall,
                color = InkTertiary
            )
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                forensicSummary.roleAssessments.forEach { role ->
                    val (bg, fg) = when (role.role) {
                        EngineRole.ACTIVE -> EmeraldBuy.copy(alpha = 0.14f) to EmeraldBuy
                        EngineRole.SHADOW_ONLY -> AmberDim to AmberGate
                        EngineRole.MUTED -> CrimsonSell.copy(alpha = 0.14f) to CrimsonSell
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = bg,
                        border = BorderStroke(1.dp, fg.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = "${role.engineName} · ${role.role.label}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                            color = fg,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (forensicSummary.familyCorrelations.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    onClick = { showCorrelationMatrix = !showCorrelationMatrix },
                    shape = RoundedCornerShape(8.dp),
                    color = GoldContainer,
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("toggle_correlation_matrix_button")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Science, contentDescription = null, tint = ChampagneGold, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Matriks Korelasi V2/V3/Ortogonal (${forensicSummary.familyCorrelations.size} grup)",
                                style = MaterialTheme.typography.labelSmall,
                                color = ChampagneGold,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Icon(
                            imageVector = if (showCorrelationMatrix) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (showCorrelationMatrix) "Tutup matriks korelasi" else "Buka matriks korelasi",
                            tint = ChampagneGold,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                AnimatedVisibility(visible = showCorrelationMatrix) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ElevatedGraphite)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        forensicSummary.familyCorrelations.forEach { fc ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${fc.familyPair} (${fc.pairCount}p)",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = InkPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Jac %.2f/%.2f · |r| %.2f/%.2f",
                                        fc.avgJaccard,
                                        fc.maxJaccard,
                                        fc.avgAbsPearsonDir,
                                        fc.maxAbsPearsonDir
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = if (fc.maxJaccard >= 0.35 || fc.maxAbsPearsonDir >= 0.40) AmberGate else IceCyan
                                )
                            }
                        }
                        if (forensicSummary.topCorrelatedPairs.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            HorizontalDivider(color = HairlineBorder)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Pasangan Overlap Tertinggi:",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkTertiary
                            )
                            forensicSummary.topCorrelatedPairs.forEach { line ->
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = InkSecondary
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Jalankan backtest di atas untuk menghitung role mesin, 2× cost, Top-3 removal, dan korelasi V2/V3/Ortogonal.",
                style = MaterialTheme.typography.labelSmall,
                color = InkTertiary
            )
        }
    }
}

@Composable
private fun MetricMiniBox(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ElevatedGraphite)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = InkTertiary, maxLines = 1)
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFont),
            color = valueColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}
