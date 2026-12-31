package com.example.ui.screens.calculator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.MonteCarloResult
import com.example.ui.components.MetricCell
import com.example.ui.components.MonteCarloFanChart
import com.example.ui.components.SectionHeader
import com.example.ui.components.TerminalCard
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.VoidObsidian
import java.util.Locale

@Composable
internal fun MonteCarloLabCard(
    mcWrText: String,
    mcRrText: String,
    mcCostText: String,
    cappedRisk: Double,
    monteCarloResult: MonteCarloResult?,
    isRunningMc: Boolean,
    onWrChange: (String) -> Unit,
    onRrChange: (String) -> Unit,
    onCostChange: (String) -> Unit,
    onRunMonteCarlo: (Double, Double, Double, Double, Int) -> Unit,
    isFracture: Boolean = false
) {
    TerminalCard {
        SectionHeader(
            title = "Lab Monte Carlo Cepat (1.000× • 2× Cost)",
            badge = if (monteCarloResult?.passesReleaseGates == true) "LULUS" else "UJI",
            badgeColor = if (monteCarloResult?.passesReleaseGates == true) EmeraldBuy else AmberGate
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            CalcNumField("WR %", mcWrText, onWrChange, Modifier.weight(1f))
            CalcNumField("Avg R*", mcRrText, onRrChange, Modifier.weight(1f))
            CalcNumField("Drag R", mcCostText, onCostChange, Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "*Isi Avg R bruto (sebelum biaya); simulasi otomatis memotong 2× Drag R.",
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary
        )
        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = {
                onRunMonteCarlo(
                    mcWrText.toDoubleOrNull() ?: 44.0,
                    mcRrText.toDoubleOrNull() ?: 1.65,
                    if (isFracture) 0.0 else cappedRisk.coerceAtLeast(0.1),
                    mcCostText.toDoubleOrNull() ?: 0.08,
                    1000
                )
            },
            enabled = !isRunningMc,
            colors = ButtonDefaults.buttonColors(containerColor = BullionGold, contentColor = VoidObsidian),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("run_monte_carlo_button")
        ) {
            if (isRunningMc) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = VoidObsidian, strokeWidth = 2.dp)
            } else {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("Jalankan 1.000 Permutasi (2× Cost)", fontWeight = FontWeight.Bold)
        }

        if (monteCarloResult != null) {
            Spacer(modifier = Modifier.height(10.dp))
            MonteCarloFanChart(curves = monteCarloResult.sampleCurves)
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                MetricCell(
                    "PF 2× Cost",
                    String.format(Locale.US, "%.2f", monteCarloResult.profitFactor2xCost),
                    Modifier.weight(1f),
                    if (monteCarloResult.profitFactor2xCost > 1.20) EmeraldBuy else CrimsonSell,
                    "> 1.20"
                )
                MetricCell(
                    "Max DD P95",
                    String.format(Locale.US, "%.1f%%", monteCarloResult.maxDdP95Pct),
                    Modifier.weight(1f),
                    if (monteCarloResult.maxDdP95Pct <= 15.0) EmeraldBuy else CrimsonSell,
                    "≤ 15.0%"
                )
                MetricCell(
                    "RoR (−10%)",
                    String.format(Locale.US, "%.1f%%", monteCarloResult.riskOfRuin10Pct),
                    Modifier.weight(1f),
                    if (monteCarloResult.riskOfRuin10Pct < 2.0) EmeraldBuy else CrimsonSell,
                    "< 2.0%"
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (monteCarloResult.passesReleaseGates) EmeraldDim else AmberDim)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (monteCarloResult.passesReleaseGates) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = if (monteCarloResult.passesReleaseGates) EmeraldBuy else AmberGate,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = String.format(
                        Locale.US,
                        "Ekuitas Akhir (100 trade): P5 %.0f%% · Median %.0f%% · P95 %.0f%%",
                        monteCarloResult.p5FinalEquityPct,
                        monteCarloResult.medianFinalEquityPct,
                        monteCarloResult.p95FinalEquityPct
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = InkPrimary
                )
            }
        }
    }
}
