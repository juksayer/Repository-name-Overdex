package com.example.overdex.ui.screens.observatory

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.example.overdex.battle.replay.ReplayCorrectionKind
import com.example.overdex.battle.replay.ReplayCorrectionSide
import com.example.overdex.battle.replay.ReplayTrainerCorrection
import java.util.UUID

@Composable
internal fun ReplayCorrectionDialog(
    matchId: String,
    offsetNanos: Long,
    priorEntries: List<ReplayTrainerCorrection>,
    onEditSaved: (() -> Unit)?,
    onDismiss: () -> Unit,
    onSave: (ReplayTrainerCorrection) -> Unit,
    movesOnly: Boolean = false,
    reviewedFaintMarkerId: String? = null,
    expectedAttackerSide: ReplayCorrectionSide = ReplayCorrectionSide.PLAYER,
    suggestedAttacker: String = "",
) {
    var side by remember { mutableStateOf(expectedAttackerSide) }
    var kind by remember { mutableStateOf(if (reviewedFaintMarkerId == null) ReplayCorrectionKind.FAST_MOVE else ReplayCorrectionKind.CHARGED_MOVE) }
    var species by remember { mutableStateOf(suggestedAttacker) }
    var move by remember { mutableStateOf("") }
    var author by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var finishingMoveId by remember { mutableStateOf<String?>(null) }
    var concedingSide by remember { mutableStateOf(ReplayCorrectionSide.OPPONENT) }
    val isConcession = kind == ReplayCorrectionKind.CONCESSION
    val valid = (isConcession || (species.isNotBlank() && species.length <= 100)) &&
        author.isNotBlank() && author.length <= 100 && note.length <= 2000 &&
        (!kind.isMove || (move.isNotBlank() && move.length <= 100))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (reviewedFaintMarkerId != null) "Trainer Correction" else if (movesOnly) "Report a move" else "Add a missing event") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (reviewedFaintMarkerId != null)
                    "Your report updates the displayed cause for this faint. Overdex’s evidence and KO credit stay unchanged."
                else "Saved as a trainer report at the selected Replay time, separate from what Overdex observed.")
                onEditSaved?.let { edit ->
                    TextButton(onClick = edit) { Text("Edit a saved species") }
                }
                Row {
                    listOf(ReplayCorrectionKind.FAST_MOVE to "Fast", ReplayCorrectionKind.CHARGED_MOVE to "Charged",
                        ReplayCorrectionKind.FAINT to "Faint").filter { !movesOnly || it.first.isMove }.forEach { (option, label) ->
                        TextButton(onClick = { kind = option }) { Text((if (kind == option) "✓ " else "") + label) }
                    }
                }
                if (!movesOnly) listOf(ReplayCorrectionSide.OPPONENT, ReplayCorrectionSide.PLAYER).forEach { option ->
                    TextButton(onClick = { concedingSide = option; kind = ReplayCorrectionKind.CONCESSION }) {
                        Text((if (isConcession && concedingSide == option) "✓ " else "") + option.concessionLabel)
                    }
                }
                if (!isConcession) {
                    if (reviewedFaintMarkerId == null) Row {
                        TextButton(onClick = { side = ReplayCorrectionSide.PLAYER }) { Text(if (side == ReplayCorrectionSide.PLAYER) "✓ Your team" else "Your team") }
                        TextButton(onClick = { side = ReplayCorrectionSide.OPPONENT }) { Text(if (side == ReplayCorrectionSide.OPPONENT) "✓ Opponent" else "Opponent") }
                    }
                    OutlinedTextField(species, { species = it }, label = { Text("Pokémon") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (kind.isMove) OutlinedTextField(move, { move = it }, label = { Text("Move") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (kind == ReplayCorrectionKind.FAINT) {
                    Text("Credit a move only if you know it caused this faint:")
                    TextButton(onClick = { finishingMoveId = null }) { Text(if (finishingMoveId == null) "✓ Cause unknown" else "Cause unknown") }
                    priorEntries.filter { it.kind.isMove && it.reviewedFaintMarkerId == null && it.side != side && it.matchOffsetNanos <= offsetNanos }
                        .sortedByDescending { it.matchOffsetNanos }.forEach { candidate ->
                            TextButton(onClick = { finishingMoveId = candidate.id }) {
                                Text((if (finishingMoveId == candidate.id) "✓ " else "") + "${formatReplayTime(candidate.matchOffsetNanos)} · ${candidate.speciesName} · ${candidate.moveName}")
                            }
                        }
                }
                OutlinedTextField(author, { author = it }, label = { Text("Your trainer name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it }, label = { Text("Note (optional)") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = {
            val entrySide = if (isConcession) concedingSide else side
            onSave(ReplayTrainerCorrection(UUID.randomUUID().toString(), matchId, offsetNanos, kind, entrySide,
                if (isConcession) "" else species.trim(), move.trim().takeIf { kind.isMove }, note.trim(), author.trim(), System.currentTimeMillis(),
                finishingMoveId = finishingMoveId.takeIf { id -> kind == ReplayCorrectionKind.FAINT && priorEntries.any {
                    it.id == id && it.kind.isMove && it.reviewedFaintMarkerId == null && it.side != side && it.matchOffsetNanos <= offsetNanos
                } }, reviewedFaintMarkerId = reviewedFaintMarkerId))
        }) { Text(if (movesOnly) "Save trainer report" else "Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
