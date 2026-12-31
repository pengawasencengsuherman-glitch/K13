package com.example.ui.screens.signals

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.MarketSessionClock
import com.example.core.SignalCopyFormatter
import com.example.core.SignalDirection
import com.example.core.SignalStatus
import com.example.core.TradingSignal
import com.example.data.local.SignalJournalNotesStore
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.components.regimeColor
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CrimsonDim
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.CyanDim
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.IceCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun SignalHistoryRow(
    signal: TradingSignal,
    brokerPriceOffsetUsd: Double = 0.0,
    journalNote: String = "",
    onSaveJournalNote: (String) -> Unit = {},
    onDeleteJournalNote: () -> Unit = {},
    onUpdateOutcome: (TradingSignal, SignalStatus, Double?) -> Unit
) {
    val isBuy = signal.direction == SignalDirection.BUY
    val dirColor = if (isBuy) EmeraldBuy else CrimsonSell
    val rColor = regimeColor(signal.regime)
    val off = if (brokerPriceOffsetUsd.isFinite()) brokerPriceOffsetUsd.coerceIn(-5.0, 5.0) else 0.0
    val hasOffset = kotlin.math.abs(off) >= 0.01
    val statusColors = when (signal.status) {
        SignalStatus.WIN -> EmeraldBuy to EmeraldDim
        SignalStatus.LOSS -> CrimsonSell to CrimsonDim
        SignalStatus.ACTIVE, SignalStatus.EXECUTED -> IceCyan to CyanDim
        SignalStatus.TIME_STOP -> AmberGate to AmberDim
        else -> InkSecondary to ElevatedGraphite
    }
    val realizedR = signal.realizedR?.takeIf { it.isFinite() }

    TerminalCard(contentPadding = 12) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                StatusPill(
                    text = "${signal.direction.label} ${signal.playbook.code}",
                    color = dirColor,
                    bgColor = if (isBuy) EmeraldDim else CrimsonDim
                )
                Spacer(modifier = Modifier.width(6.dp))
                StatusPill(
                    text = signal.regime.shortLabel,
                    color = rColor,
                    bgColor = rColor.copy(alpha = 0.14f)
                )
                if (hasOffset) {
                    Spacer(modifier = Modifier.width(6.dp))
                    StatusPill(
                        text = String.format(Locale.US, "MT5 %+.2f", off),
                        color = BullionGold,
                        bgColor = GoldContainer
                    )
                }
            }
            Spacer(modifier = Modifier.width(6.dp))
            StatusPill(
                text = if (realizedR != null) {
                    String.format(Locale.US, "%s %+.2fR", signal.status.label, realizedR)
                } else {
                    signal.status.label
                },
                color = statusColors.first,
                bgColor = statusColors.second
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "${MarketSessionClock.formatWibShortDateTime(signal.timestampMs)} · ${signal.session.label}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
            color = InkTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedGraphite)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SignalMiniLevel("ENTRY", String.format(Locale.US, "%.2f", signal.entryPrice + off), InkPrimary, Modifier.weight(1f))
            SignalMiniLevel("SL", String.format(Locale.US, "%.2f", signal.stopLoss + off), CrimsonSell, Modifier.weight(1f))
            SignalMiniLevel("TP1", String.format(Locale.US, "%.2f", signal.tp1Price + off), EmeraldBuy, Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedGraphite)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SignalMiniLevel("TP2", String.format(Locale.US, "%.2f", signal.tp2Price + off), EmeraldBuy, Modifier.weight(1f))
            SignalMiniLevel("LOT", String.format(Locale.US, "%.2f", signal.suggestedLots), IceCyan, Modifier.weight(1f))
            SignalMiniLevel("NET RR", String.format(Locale.US, "%.2fR", signal.netRr), BullionGold, Modifier.weight(1f))
        }
        if (signal.rationale.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = signal.rationale,
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        val copyContext = LocalContext.current
        var copied by remember(signal.idempotencyKey) { mutableStateOf(false) }
        LaunchedEffect(copied) {
            if (copied) {
                delay(1600L)
                copied = false
            }
        }
        OutlinedButton(
            onClick = {
                val cm = copyContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("GoldNote XAU Signal", SignalCopyFormatter.formatSignal(signal, brokerPriceOffsetUsd)))
                copied = true
            },
            border = BorderStroke(1.dp, (if (copied) EmeraldBuy else BullionGold).copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("copy_signal_${signal.idempotencyKey}")
        ) {
            Icon(
                imageVector = if (copied) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                contentDescription = null,
                tint = if (copied) EmeraldBuy else BullionGold,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (copied) "Tersalin untuk MT4/MT5" else "Salin Entry / SL / TP1 / TP2 / Lot",
                color = if (copied) EmeraldBuy else BullionGold,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }

        if (signal.status == SignalStatus.ACTIVE) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutcomeChip("Dieksekusi", EmeraldBuy, Modifier.weight(1f)) {
                    onUpdateOutcome(signal, SignalStatus.EXECUTED, null)
                }
                OutcomeChip("Dilewati", InkSecondary, Modifier.weight(1f)) {
                    onUpdateOutcome(signal, SignalStatus.EXPIRED, null)
                }
            }
        }

        if (signal.status == SignalStatus.ACTIVE || signal.status == SignalStatus.EXECUTED) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutcomeChip("WIN (+R)", EmeraldBuy, Modifier.weight(1f)) {
                    onUpdateOutcome(signal, SignalStatus.WIN, signal.netRr)
                }
                OutcomeChip("BE (0R)", IceCyan, Modifier.weight(1f)) {
                    onUpdateOutcome(signal, SignalStatus.BREAKEVEN, 0.0)
                }
                OutcomeChip("LOSS (-1R)", CrimsonSell, Modifier.weight(1f)) {
                    onUpdateOutcome(signal, SignalStatus.LOSS, -1.0)
                }
                OutcomeChip("T-STOP", AmberGate, Modifier.weight(1f)) {
                    onUpdateOutcome(signal, SignalStatus.TIME_STOP, -0.15)
                }
            }
        }

        val isClosed = signal.status in setOf(
            SignalStatus.WIN,
            SignalStatus.LOSS,
            SignalStatus.BREAKEVEN,
            SignalStatus.TIME_STOP,
            SignalStatus.EXPIRED
        )
        if (isClosed) {
            Spacer(modifier = Modifier.height(8.dp))
            SignalJournalNoteSection(
                signalKey = signal.idempotencyKey,
                savedNote = journalNote,
                onSave = onSaveJournalNote,
                onDelete = onDeleteJournalNote
            )
        }
    }
}

@Composable
private fun SignalJournalNoteSection(
    signalKey: String,
    savedNote: String,
    onSave: (String) -> Unit,
    onDelete: () -> Unit
) {
    var isEditing by remember(signalKey) { mutableStateOf(false) }
    var draft by remember(signalKey, savedNote) { mutableStateOf(savedNote) }

    if (!isEditing) {
        if (savedNote.isNotBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        draft = savedNote
                        isEditing = true
                    }
                    .testTag("edit_note_$signalKey"),
                shape = RoundedCornerShape(8.dp),
                color = ElevatedGraphite,
                border = BorderStroke(1.dp, BullionGold.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.EditNote,
                        contentDescription = "Edit catatan jurnal",
                        tint = BullionGold,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "CATATAN JURNAL",
                            style = MaterialTheme.typography.labelSmall,
                            color = BullionGold,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = savedNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = InkPrimary
                        )
                    }
                }
            }
        } else {
            OutlinedButton(
                onClick = {
                    draft = ""
                    isEditing = true
                },
                border = BorderStroke(1.dp, HairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("add_note_$signalKey")
            ) {
                Icon(
                    imageVector = Icons.Rounded.EditNote,
                    contentDescription = null,
                    tint = InkSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Tambah catatan jurnal",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkSecondary,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedGraphite)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.length <= SignalJournalNotesStore.MAX_NOTE_LENGTH) draft = it },
                maxLines = 2,
                placeholder = {
                    Text(
                        text = "Alasan entry, emosi, slip eksekusi…",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkTertiary
                    )
                },
                supportingText = {
                    Text(
                        text = "${draft.length}/${SignalJournalNotesStore.MAX_NOTE_LENGTH}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                        color = InkTertiary
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BullionGold,
                    unfocusedBorderColor = HairlineBorder,
                    focusedTextColor = InkPrimary,
                    unfocusedTextColor = InkPrimary,
                    cursorColor = BullionGold
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("note_input_$signalKey")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutcomeChip(
                    label = "Simpan",
                    color = EmeraldBuy,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("save_note_$signalKey")
                ) {
                    onSave(draft)
                    isEditing = false
                }
                OutcomeChip(
                    label = "Batal",
                    color = InkSecondary,
                    modifier = Modifier.weight(1f)
                ) {
                    draft = savedNote
                    isEditing = false
                }
                if (savedNote.isNotBlank()) {
                    IconButton(
                        onClick = {
                            onDelete()
                            draft = ""
                            isEditing = false
                        },
                        modifier = Modifier.testTag("delete_note_$signalKey")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Hapus catatan jurnal",
                            tint = CrimsonSell,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SignalMiniLevel(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = InkTertiary,
            maxLines = 1
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFont),
            color = valueColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun OutcomeChip(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = color.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, color.copy(alpha = 0.55f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = color,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}
