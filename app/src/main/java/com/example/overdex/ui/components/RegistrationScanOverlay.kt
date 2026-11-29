package com.example.overdex.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.overdex.data.registration.GuidedRegistrationController
import com.example.overdex.data.registration.RegistrationFields

@Composable
fun RegistrationScanOverlay(
    controller: GuidedRegistrationController,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onDrag: (Float, Float) -> Unit,
    bulkHeightLimit: Dp? = null,
    onReview: () -> Unit,
) {
    val state by controller.state.collectAsState()
    if (controller.teamMode) {
        TeamScanOverlay(controller, expanded, onExpandedChange, onDrag, bulkHeightLimit, onReview)
        return
    }
    val alignment by controller.alignment.state.collectAsState()
    val cry by controller.cry.collectAsState()
    val field by controller.fieldReview.collectAsState()
    var confirmNext by remember(state.draft?.cardId) { mutableStateOf(false) }
    val ink = Color(0xFF315E61)
    Column(Modifier.width(if (expanded) 176.dp else 108.dp).heightIn(max = 440.dp).verticalScroll(rememberScrollState())
        .background(Color(0xF2E8F5EE), RoundedCornerShape(10.dp)).padding(6.dp)) {
        Text("Single card", color = ink, fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).pointerInput(Unit) {
                detectDragGestures { change, drag -> change.consume(); onDrag(drag.x, drag.y) }
            })
        Text(state.resolution?.species?.name ?: state.resolution?.title ?: "Open detail page", color = ink, fontSize = 11.sp)
        TextButton(onClick = { onExpandedChange(!expanded) }) {
            Text(if (state.draft?.saved == true) "SAVED ✓" else if (expanded) "LESS" else "Details", fontSize = 11.sp, color = ink)
        }
        if (alignment.editing) {
            Text("Drag a box to ${if (alignment.resizing) "resize" else "move"} it. All fields share this layout.", color = ink, fontSize = 11.sp)
            TextButton(onClick = { controller.alignment.toggleResize() }) { Text(if (alignment.resizing) "MOVE" else "RESIZE", color = ink) }
            TextButton(onClick = { controller.alignment.save() }) { Text("SAVE BOXES", color = ink) }
            TextButton(onClick = { controller.alignment.cancelEdit() }) { Text("CANCEL", color = ink) }
            alignment.error?.let { Text(it, color = Color.Red, fontSize = 11.sp) }
        } else if (field != null) {
            FieldReading(controller, requireNotNull(field))
        } else {
            if (state.draft?.saved != true) {
                TextButton(onClick = controller::saveCard, enabled = state.resolution?.ready == true && !state.saving) {
                    Text("Save card")
                }
                state.resolution?.takeUnless { it.ready }?.let { Text(state.message, color = ink, fontSize = 11.sp) }
                ScanHeaderActions(controller, onReview)
            }
            Text("Scroll between boxes. Tap a box to read its field.", color = ink, fontSize = 10.sp)
            if (expanded) {
                Text(state.message, color = ink, fontSize = 12.sp)
                state.resolution?.let { r ->
                    Text("CP ${r.cp ?: "…"}\n${r.fastMove ?: "Fast move…"}\n${r.chargedMoves.joinToString("\n")}", color = ink, fontSize = 11.sp)
                }
                if (state.draft?.saved == true) TextButton(onClick = onReview) { Text("Open saved card in Overdex", color = ink, fontSize = 11.sp) }
                if (state.draft?.saved != true) {
                    TextButton(onClick = { controller.alignment.edit() }) { Text("ADJUST BOXES", color = ink, fontSize = 11.sp) }
                    TextButton(onClick = { controller.listenForCry() }, enabled = !cry.busy) { Text("LISTEN FOR CRY", color = ink, fontSize = 11.sp) }
                    if (cry.message.isNotBlank()) Text(cry.message, color = ink, fontSize = 11.sp)
                    cry.evidence?.candidates?.forEach { candidate ->
                        TextButton(onClick = { controller.confirmCrySpecies(candidate.speciesId) }) { Text("CONFIRM ${candidate.speciesName}", color = ink, fontSize = 11.sp) }
                    }
                }
                if (state.draft?.saved == true || !state.draft?.evidence.isNullOrEmpty() || !state.draft?.cries.isNullOrEmpty() || state.draft?.confirmedSpeciesId != null) {
                    if (confirmNext) {
                        Text("This card is unfinished. Keep its draft and start another Pokémon?", color = ink, fontSize = 11.sp)
                        TextButton(onClick = { controller.newCard() }) { Text("START NEXT", color = ink, fontSize = 11.sp) }
                        TextButton(onClick = { confirmNext = false }) { Text("KEEP SCANNING", color = ink, fontSize = 11.sp) }
                    } else TextButton(onClick = {
                        if (state.draft?.saved == true) controller.newCard() else confirmNext = true
                    }) { Text("NEXT POKÉMON", color = ink, fontSize = 11.sp) }
                }
            }
        }
    }
}

@Composable
private fun TeamScanOverlay(
    controller: GuidedRegistrationController,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onDrag: (Float, Float) -> Unit,
    bulkHeightLimit: Dp?,
    onReview: () -> Unit,
) {
    val bulk = controller.bulkMode
    val store = controller.importStore(bulk)
    val session by store.session.collectAsState()
    val resolution by store.resolution.collectAsState()
    val forms by store.forms.collectAsState()
    val repeated by store.repeatHeader.collectAsState()
    val state by controller.state.collectAsState()
    val s = session ?: return
    val r = resolution ?: return
    val id = s.draft.cardId
    val field by controller.fieldReview.collectAsState()
    val card = store.currentCard()
    val needsForm = store.needsFormChoice(id)
    val ink = Color(0xFF234C50)
    LaunchedEffect(s.complete) { if (s.complete) onReview() }
    val scroll = Modifier.verticalScroll(rememberScrollState())
    val labelSize = 11.sp
    val buttonPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
    val body: @Composable () -> Unit = body@{
        if (s.complete) {
            TextButton(onClick = onReview) { Text("Review team") }
            return@body
        }
        field?.let {
            FieldReading(controller, it)
            if (!it.busy && it.region.id == "SpeciesName") {
                TextButton(onClick = { controller.dismissField(); onReview() }) { Text("Type species in Overdex") }
            }
            return@body
        }
        val draft = s.draft
        val shadow = draft.observed("STATUS").singleOrNull()?.replaceFirstChar(Char::uppercase)
            ?: "Shadow".takeIf { draft.observed("SHADOW").isNotEmpty() }
        val species = card?.speciesName ?: r.species?.name
        val name = listOfNotNull(species, r.title?.takeUnless { it.equals(species, ignoreCase = true) })
            .joinToString(" / ").ifBlank { null }
        val fields = listOf(
            Triple("CombatPower", "CP", r.cp?.toString() ?: "Unknown".takeIf { draft.trainerCp != null }),
            Triple("SpeciesName", "Name", name),
            Triple("HpRow", "HP", draft.observed("HP").lastOrNull()),
            Triple("FastMoveRow", "Fast Move", r.fastMove),
            Triple("ChargedMoveRowA", "Charged Move A", r.chargedMoves.getOrNull(0)),
            Triple("ChargedMoveRowB", "Charged Move B", r.chargedMoves.getOrNull(1)
                ?: "None".takeIf { draft.observed("MOVES_END").isNotEmpty() }),
            Triple("ShadowStatus", "Shadow Status", shadow),
        )
        Column(
            Modifier.fillMaxWidth().border(1.dp, ink.copy(alpha = .35f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp)
        ) {
            for ((region, label, value) in fields) {
                Text("$label · ${value ?: "—"}", color = ink, fontSize = 11.sp,
                    modifier = Modifier.fillMaxWidth().clickable { controller.readField(region) }.padding(vertical = 4.dp))
            }
        }
        state.error?.let { Text(it, color = ink) }
        TextButton(onClick = { controller.keepTeamCard(id) }, enabled = card != null || bulk && draft.hasContent && !needsForm,
            contentPadding = buttonPadding) {
            Text(if (bulk) "Save & next" else if (s.cards.size == 2) "Keep & review" else "Keep & next", fontSize = labelSize)
        }
        if (bulk && card == null && draft.hasContent && !needsForm) Text("Incomplete cards go to Review later.", color = ink, fontSize = 11.sp)
        when {
            needsForm -> {
                Text("Choose a form to finish the card.", color = ink, fontSize = 11.sp)
                forms.forEach { name ->
                    TextButton(onClick = { controller.chooseTeamForm(id, name) }) { Text(name, fontSize = 11.sp) }
                }
            }
            card != null -> Text(if (bulk) "Saves to All Owned." else "Save all three in Team Review.", color = ink)
            repeated -> TextButton(onClick = { controller.allowMatchingHeader(id) }) { Text("This is a different Pokémon") }
            r.conflict != null || s.draft.boundaryConflict -> {
                Text(r.conflict.orEmpty(), color = ink)
                TextButton(onClick = { controller.rescanTeamSlot(id) }) { Text("Start this slot over") }
            }
            r.cp == null && s.draft.trainerCp == null -> Text("Show CP or edit it in Overdex.", color = ink)
            r.fastMove == null || r.chargedMoves.isEmpty() -> Text("Scroll to the full move list.", color = ink)
            r.missing.contains("bottom of the move list") -> Text("Show the bottom of the moves.", color = ink)
            r.species == null && r.candidates.isNotEmpty() -> {
                Text("Which species?", color = ink)
                r.candidates.forEach { p ->
                    TextButton(onClick = { controller.chooseTeamSpecies(id, p.id) }) { Text(p.name) }
                }
            }
            else -> Text(r.conflict ?: if (r.ready) "Check species and moves against the reference." else "Show ${r.missing.joinToString()}.", color = ink)
        }
        TextButton(onClick = onReview, contentPadding = buttonPadding) {
            Text(if (bulk) "Review or finish" else "Review in Overdex", fontSize = labelSize)
        }
    }
    Column(Modifier.width(150.dp).heightIn(max = if (bulk) bulkHeightLimit ?: 320.dp else 320.dp)
        .then(if (bulk) Modifier else scroll)
        .background(Color(0xF5E8F5EE), RoundedCornerShape(8.dp)).padding(5.dp)) {
        Text(if (bulk) "${s.bulkSavedCount} saved · ${if (expanded) "Minimize" else "Open card"}"
            else "Team · ${(s.cards.size + 1).coerceAtMost(3)} of 3", color = ink, fontSize = 11.sp,
            modifier = Modifier.fillMaxWidth().pointerInput(Unit) {
                detectDragGestures { change, drag -> change.consume(); onDrag(drag.x, drag.y) }
            }.then(if (bulk) Modifier.clickable { onExpandedChange(!expanded) } else Modifier)
                .padding(vertical = 4.dp))
        if (!bulk || expanded || field != null) {
            Column(if (bulk) Modifier.weight(1f, fill = false).then(scroll) else Modifier) { body() }
        } else if (needsForm) {
            TextButton(onClick = { onExpandedChange(true) }) { Text("Choose form", fontSize = 11.sp) }
        } else if (card != null || s.draft.hasContent) {
            TextButton(onClick = { controller.keepTeamCard(id) }, contentPadding = buttonPadding) {
                Text("Save & next", fontSize = labelSize)
            }
        }
    }
}

@Composable
private fun FieldReading(controller: GuidedRegistrationController, review: com.example.overdex.data.registration.RegistrationFieldReview) {
    val state by controller.state.collectAsState()
    val ink = Color(0xFF315E61)
    Text(RegistrationFields.label(review.region.id), color = ink, fontSize = 12.sp)
    Text(review.message, color = ink, fontSize = 11.sp)
    review.read?.fields?.forEach { Text(it.value, color = ink, fontSize = 13.sp) }
    if (review.read?.fields.isNullOrEmpty() && review.rawText.isNotBlank() && !controller.teamMode) Text("Read: ${review.rawText}", color = ink, fontSize = 10.sp)
    if (!review.busy) {
        if (!review.read?.fields.isNullOrEmpty()) {
            val team by controller.importStore(controller.bulkMode).session.collectAsState()
            val draft = if (controller.teamMode) team?.draft else state.draft
            val changes = draft?.identityChanges(requireNotNull(review.read)).orEmpty()
            if (changes.isEmpty()) {
                TextButton(onClick = { controller.confirmField() }) { Text("USE READING", color = ink, fontSize = 11.sp) }
            } else {
                Text("This reading differs from the current card. Check which Pokémon is open.", color = ink, fontSize = 11.sp)
                TextButton(onClick = { controller.confirmField(updateExisting = true) }) { Text("UPDATE THIS CARD", color = ink, fontSize = 11.sp) }
                if (!controller.teamMode) TextButton(onClick = { controller.confirmField(startNewCard = true) }) { Text("NEW POKÉMON", color = ink, fontSize = 11.sp) }
            }
        }
        RegistrationFields.choices(review.region.id).forEach { (label, value) ->
            TextButton(onClick = { controller.confirmField(value) }) { Text(label, color = ink, fontSize = 11.sp) }
        }
        TextButton(onClick = { controller.dismissField(); controller.readField(review.region.id) }) { Text("RETRY", color = ink, fontSize = 11.sp) }
    }
    TextButton(onClick = { controller.dismissField() }) { Text("CANCEL", color = ink, fontSize = 11.sp) }
}

@Composable
private fun ScanHeaderActions(controller: GuidedRegistrationController, onReview: () -> Unit) {
    var showRetries by remember { mutableStateOf(false) }
    TextButton(onClick = { showRetries = !showRetries }) { Text(if (showRetries) "Hide corrections" else "Correct name or CP") }
    if (!showRetries) return
    TextButton(onClick = { controller.readField("SpeciesName") }) { Text("Retry name") }
    TextButton(onClick = { controller.readField("CombatPower") }) { Text("Retry CP") }
    TextButton(onClick = onReview) { Text("Choose species or enter CP in Overdex") }
}
