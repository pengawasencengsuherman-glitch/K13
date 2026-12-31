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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dangerous
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.aurum.data.XauGuideRepository
import com.example.aurum.data.local.KillSwitchConfigEntity
import com.example.aurum.domain.GrowthLoopSnapshot
import com.example.aurum.domain.KillSwitchEvaluation
import com.example.aurum.domain.KillSwitchLevel
import com.example.aurum.ui.components.AurumCard
import com.example.aurum.ui.components.ProgressRingGauge
import com.example.aurum.ui.components.TelemetryBadge
import com.example.aurum.ui.components.bgColor
import com.example.aurum.ui.components.fgColor
import com.example.aurum.ui.theme.BullionGold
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
import com.example.aurum.ui.theme.SlateHighest
import com.example.aurum.ui.theme.TertiaryText
import java.util.Locale

@Composable
fun AuditKillSwitchTab(
    checklistState: Map<String, Boolean>,
    killSwitchConfig: KillSwitchConfigEntity,
    killSwitchEval: KillSwitchEvaluation,
    growthSnapshot: GrowthLoopSnapshot = GrowthLoopSnapshot(),
    onSyncFromVault: () -> Unit = {},
    onToggleChecklist: (String, Boolean) -> Unit,
    onResetChecklist: () -> Unit,
    onUpdateKillSwitch: ((KillSwitchConfigEntity) -> KillSwitchConfigEntity) -> Unit,
) {
    val checkedCount = XauGuideRepository.auditChecklistItems.count { checklistState[it.id] == true }
    val totalItems = XauGuideRepository.auditChecklistItems.size
    val allPassed = checkedCount == totalItems

    val (ksFg, ksBg, ksIcon) = when (killSwitchEval.level) {
        KillSwitchLevel.SAFE -> Triple(SignalEmerald, SignalEmeraldBg, Icons.Rounded.CheckCircle)
        KillSwitchLevel.CAUTION -> Triple(SignalAmber, SignalAmberBg, Icons.Rounded.Warning)
        KillSwitchLevel.HALT -> Triple(SignalCrimson, SignalCrimsonBg, Icons.Rounded.Dangerous)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Live Kill-Switch Status Banner
        AurumCard(
            containerColor = ksBg.copy(alpha = 0.72f),
            borderColor = ksFg.copy(alpha = 0.65f),
            modifier = Modifier.testTag("killswitch_status_banner"),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = ksIcon,
                    contentDescription = "Status Kill-Switch",
                    tint = ksFg,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = killSwitchEval.headline,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = ksFg,
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = killSwitchEval.actionAdvice,
                        style = MaterialTheme.typography.bodySmall,
                        color = ParchmentText,
                    )
                }
            }
        }

        // Interactive Kill-Switch Telemetry Monitor
        AurumCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = BullionGold,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Simulasi Monitor Kill-Switch",
                        style = MaterialTheme.typography.titleMedium,
                        color = ParchmentText,
                    )
                }
                IconButton(
                    onClick = {
                        onUpdateKillSwitch {
                            it.copy(
                                dailyLossPct = 0.0,
                                currentDrawdownPct = 0.0,
                                slippageRatio = 1.0,
                            )
                        }
                    },
                    modifier = Modifier.testTag("killswitch_reset_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Reset parameter kill-switch",
                        tint = SecondaryText,
                    )
                }
            }
            Text(
                text = "Geser kondisi akun nyata atau tarik otomatis dari riwayat Vault tertutup.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondaryText,
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onSyncFromVault,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("ks_sync_vault_btn"),
            ) {
                Text(
                    text = "Tarik Data Nyata Vault (${growthSnapshot.closedTradesCount} trade • DD ${String.format(Locale.US, "%.1f", growthSnapshot.currentDrawdownPct)}%)",
                    color = BullionGold,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            LabeledSlider(
                label = "Rugi Harian Saat Ini",
                valueText = "${String.format(Locale.US, "%.1f", killSwitchConfig.dailyLossPct)}%  (Batas ${String.format(Locale.US, "%.1f", killSwitchConfig.dailyLimitPct)}%)",
                value = killSwitchConfig.dailyLossPct.toFloat(),
                range = 0f..5f,
                accent = if (killSwitchEval.dailyTriggered) SignalCrimson else BullionGold,
                onValueChange = { v ->
                    onUpdateKillSwitch { it.copy(dailyLossPct = v.toDouble()) }
                },
                tag = "ks_daily_slider",
            )
            LabeledSlider(
                label = "Drawdown Berjalan",
                valueText = "${String.format(Locale.US, "%.1f", killSwitchConfig.currentDrawdownPct)}%  (P95 MC ${String.format(Locale.US, "%.0f", killSwitchConfig.mcP95DrawdownPct)}%)",
                value = killSwitchConfig.currentDrawdownPct.toFloat(),
                range = 0f..30f,
                accent = if (killSwitchEval.drawdownTriggered) SignalCrimson else SignalAmber,
                onValueChange = { v ->
                    onUpdateKillSwitch { it.copy(currentDrawdownPct = v.toDouble()) }
                },
                tag = "ks_dd_slider",
            )
            LabeledSlider(
                label = "Batas Drawdown P95 Monte Carlo",
                valueText = "${String.format(Locale.US, "%.0f", killSwitchConfig.mcP95DrawdownPct)}%",
                value = killSwitchConfig.mcP95DrawdownPct.toFloat(),
                range = 6f..28f,
                accent = SignalSapphireColor,
                onValueChange = { v ->
                    onUpdateKillSwitch { it.copy(mcP95DrawdownPct = v.toDouble()) }
                },
                tag = "ks_p95_slider",
            )
            LabeledSlider(
                label = "Rasio Slippage / Spread Nyata vs Backtest",
                valueText = "${String.format(Locale.US, "%.1f", killSwitchConfig.slippageRatio)}× asumsi",
                value = killSwitchConfig.slippageRatio.toFloat(),
                range = 0.8f..3.0f,
                accent = if (killSwitchEval.executionTriggered) SignalCrimson else SignalEmerald,
                onValueChange = { v ->
                    onUpdateKillSwitch { it.copy(slippageRatio = v.toDouble()) }
                },
                tag = "ks_slippage_slider",
            )

            HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                XauGuideRepository.killSwitchRules.forEach { rule ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(rule.tone.bgColor().copy(alpha = 0.55f))
                            .border(0.75.dp, rule.tone.fgColor().copy(alpha = 0.3f), RoundedCornerShape(9.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(rule.title, style = MaterialTheme.typography.titleSmall, color = rule.tone.fgColor())
                                Text(rule.thresholdLabel, style = MaterialTheme.typography.labelSmall, color = ParchmentText)
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(rule.actionText, style = MaterialTheme.typography.bodySmall, color = SecondaryText)
                        }
                    }
                }
            }
        }

        // Pre-Live Audit Checklist Header Card
        AurumCard(borderColor = if (allPassed) SignalEmerald.copy(alpha = 0.6f) else BullionGold.copy(alpha = 0.35f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProgressRingGauge(
                    progress = checkedCount.toFloat() / totalItems.toFloat(),
                    centerLabel = "$checkedCount/$totalItems",
                    accentColor = if (allPassed) SignalEmerald else BullionGold,
                    size = 62.dp,
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    TelemetryBadge(
                        text = if (allPassed) "SIAP FORWARD / LIVE MIKRO" else "BELUM LOLOS AUDIT",
                        fg = if (allPassed) SignalEmerald else SignalAmber,
                        bg = if (allPassed) SignalEmeraldBg else SignalAmberBg,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Checklist Sebelum Turun Live",
                        style = MaterialTheme.typography.titleMedium,
                        color = ParchmentText,
                    )
                    Text(
                        text = "Wajib centang semua 7 syarat sebelum risiko dinaikkan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondaryText,
                    )
                }
                IconButton(
                    onClick = onResetChecklist,
                    modifier = Modifier.testTag("checklist_reset_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Reset checklist audit",
                        tint = SecondaryText,
                    )
                }
            }
        }

        // 7 Checklist Items
        XauGuideRepository.auditChecklistItems.forEach { item ->
            val checked = checklistState[item.id] == true
            AurumCard(
                onClick = { onToggleChecklist(item.id, !checked) },
                borderColor = if (checked) SignalEmerald.copy(alpha = 0.55f) else HairlineBorder,
                modifier = Modifier.testTag("checklist_item_${item.id}"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { onToggleChecklist(item.id, it) },
                        colors = CheckboxDefaults.colors(
                            checkedColor = SignalEmerald,
                            checkmarkColor = ObsidianBg,
                            uncheckedColor = SecondaryText,
                        ),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (checked) SignalEmerald else ParchmentText,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            TelemetryBadge(
                                text = item.tag,
                                fg = if (checked) SignalEmerald else TertiaryText,
                                bg = if (checked) SignalEmeraldBg else ObsidianBg,
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = item.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondaryText,
                        )
                    }
                }
            }
        }
    }
}

private val SignalSapphireColor = com.example.aurum.ui.theme.SignalSapphire

@Composable
fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accent: androidx.compose.ui.graphics.Color,
    onValueChange: (Float) -> Unit,
    tag: String,
    steps: Int = 0,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = SecondaryText)
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = MonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = accent,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = SlateHighest,
            ),
            modifier = Modifier.testTag(tag),
        )
    }
}
