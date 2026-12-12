package com.example.overdex.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.overdex.data.local.toDomain
import com.example.overdex.ui.ODXFi.ODXFiShell
import com.example.overdex.ui.PokedexViewModel
import com.example.overdex.ui.components.*
import com.example.overdex.ui.theme.TerminalGreen

@Composable
internal fun TeamImportScreen(viewModel: PokedexViewModel, filterSettings: FilterSettings,
    onFilterSettingsChange: (FilterSettings) -> Unit, autoScan: Boolean, bulk: Boolean = false,
    onReturnToGo: () -> Unit, onBack: () -> Unit) {
    val controller = viewModel.guidedRegistration
    val state by controller.state.collectAsState()
    val store = controller.importStore(bulk)
    val session by store.session.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var selected by remember(picking, session?.cards?.size) { mutableIntStateOf(0) }
    val openedAt = remember { System.currentTimeMillis() }
    LaunchedEffect(state.loading) {
        if (!state.loading && controller.readyToScan) controller.prepareTeam(openedAt, bulk)
    }
    var startOnEntry by rememberSaveable(autoScan) { mutableStateOf(autoScan) }
    val s = session
    LaunchedEffect(startOnEntry, s?.id, s?.savedAt, s?.complete, state.loading, state.scanning) {
        if (startOnEntry && !state.loading && s != null && s.savedAt == null) {
            startOnEntry = false
            if (!s.complete) {
                if (state.scanning && controller.teamMode && controller.bulkMode == bulk) onReturnToGo()
                else if (!state.scanning) viewModel.startGuidedRegistration(team = true, bulk = bulk)
            }
        }
    }
    val lineup = remember(s?.cards) { s?.takeIf { !bulk && it.complete }?.lineup }
    if (lineup != null && s != null) {
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        val lifecycleState by lifecycle.currentStateFlow.collectAsState()
        LaunchedEffect(s.id, lifecycleState) {
            if (lifecycleState == androidx.lifecycle.Lifecycle.State.RESUMED) viewModel.stopGuidedRegistration()
        }
        val timing = listOfNotNull(s.reviewAt?.let { "Review in ${(it - s.startedAt) / 1000.0} s" },
            s.savedAt?.let { "Saved in ${(it - s.startedAt) / 1000.0} s" }).joinToString(" · ")
        BattleTeamReviewScreen(viewModel, s.cards.joinToString(" / ") { it.speciesName.orEmpty() }, lineup,
            filterSettings, onFilterSettingsChange, onBack,
            saveLabel = "Save team and cards", onSave = if (s.savedAt == null) viewModel::saveImportedTeam else null,
            importStatus = state.error ?: timing,
            onRevise = if (s.savedAt == null) ({ controller.undoTeamPick(s.draft.cardId) }) else null,
            onReviewReady = { controller.markTeamReviewed(System.currentTimeMillis()) })
        return
    }
    val rows = if (picking) store.binder.collectAsState(initial = emptyList()).value else emptyList()
    var editCp by remember(s?.draft?.cardId) { mutableStateOf(false) }
    val resolution by store.resolution.collectAsState()
    val forms by store.forms.collectAsState()
    if (editCp && s != null) ImportCpDialog(resolution?.cp, { editCp = false }) {
        controller.setImportCp(s.draft.cardId, it, team = true, bulk = bulk); editCp = false
    }
    var lookingUp by remember(s?.draft?.cardId) { mutableStateOf(false) }
    var reviewingLater by rememberSaveable { mutableStateOf(false) }
    if (lookingUp && s != null) {
        ImportSpeciesDialog(controller::teamSpeciesChoices, onDismiss = { lookingUp = false }) { species ->
            controller.chooseTeamSpecies(s.draft.cardId, species, bulk)
            lookingUp = false
        }
    }
    val finish = if (bulk && !picking && !reviewingLater) ({ controller.finishBulkImport(); onBack() }) else null
    val options = buildList<Pair<String, () -> Unit>> {
        if (reviewingLater && s != null) {
            s.deferred.forEach { item ->
                val cp = item.draft.trainerCp?.value?.toString() ?: item.draft.observed("CP").singleOrNull()
                val label = listOfNotNull(controller.deferredBulkCardName(item), cp?.let { "$it CP" }).joinToString(" · ")
                add(label to {
                    viewModel.stopGuidedRegistration()
                    controller.reviewDeferredBulkCard(item.draft.cardId)
                    reviewingLater = false
                    selected = 0
                })
            }
            add("Back" to { reviewingLater = false })
        } else if (picking && s != null) {
            rows.forEach { row ->
                val card = row.owned.toDomain()
                val species = card.speciesName ?: row.speciesName ?: return@forEach
                if (s.cards.none { it.id == card.id } && !card.fastMove.isNullOrBlank() && !card.chargedMove1.isNullOrBlank()) {
                    add("${card.displayName ?: species} · ${card.cp ?: "?"} CP · ${card.fastMove} / ${listOfNotNull(card.chargedMove1, card.chargedMove2).joinToString(" / ")}" to {
                        controller.useBinderCard(s.draft.cardId, card.copy(speciesName = species)); picking = false
                    })
                }
            }
            add("Back" to { picking = false })
        } else {
            if (s != null && (store.currentCard() != null || bulk && s.draft.hasContent && !store.needsFormChoice(s.draft.cardId))) {
                add((if (bulk) "Save & next" else if (s.cards.size == 2) "Keep & review" else "Keep & next") to { controller.keepTeamCard(s.draft.cardId, bulk) })
            }
            if (bulk && s?.deferred?.isNotEmpty() == true) {
                add("Review later · ${s.deferred.size}" to { reviewingLater = true; selected = 0 })
            }
            if (s != null && forms.size > 1 && s.selectedForm !in forms) {
                forms.forEach { form -> add("Use $form" to { controller.chooseTeamForm(s.draft.cardId, form, bulk) }) }
            }
            if (s != null && !state.scanning) add("Start GO scan" to { viewModel.startGuidedRegistration(team = true, bulk = bulk) })
            if (state.scanning && controller.teamMode && controller.bulkMode == bulk) {
                add("Return to Pokémon GO" to onReturnToGo)
                add("Pause scan" to { viewModel.stopGuidedRegistration() })
            }
            if (s != null && !bulk) add("Choose a Binder card" to { viewModel.stopGuidedRegistration(); picking = true })
            if (s != null) {
                add("Edit CP" to { editCp = true })
                add("Type species" to { lookingUp = true })
                if (s.draft.evidence.isNotEmpty()) add("Start this slot over" to { controller.rescanTeamSlot(s.draft.cardId, bulk) })
            }
            if (s != null && !bulk && s.cards.isNotEmpty()) add("Remove last pick" to { controller.undoTeamPick(s.draft.cardId) })
            if (finish != null) add("Finish bulk import" to finish)
            else add("Back" to onBack)
        }
    }
    val back = { if (lookingUp) lookingUp = false else if (reviewingLater) reviewingLater = false else if (picking) picking = false else onBack() }
    BackHandler(onBack = back)
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(selected, options.size) {
        selected = selected.coerceIn(0, options.lastIndex)
        listState.scrollToItem(selected)
    }
    ODXFiShell(viewModel = viewModel, showBattleOverlay = false, filterSettings = filterSettings,
        onFilterSettingsChange = onFilterSettingsChange, onB = back,
        onStart = finish, startLabel = if (finish != null) "DONE" else null,
        onUp = { selected = (selected - 1).coerceAtLeast(0) },
        onDown = { selected = (selected + 1).coerceAtMost(options.lastIndex) },
        onA = { options.getOrNull(selected)?.second?.invoke() },
        lcdContent = {
            Column {
                androidx.compose.foundation.lazy.LazyColumn(state = listState) {
                    items(options.size) { i ->
                        TerminalMenuOption(options[i].first, selected = selected == i, onClick = options[i].second)
                    }
                }
            }
        }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
            TerminalHeader(if (bulk) "bulk import" else "import team")
            if (bulk) {
                Text("${s?.bulkSavedCount ?: 0} saved to All Owned", color = TerminalGreen)
                s?.deferred?.size?.takeIf { it > 0 }?.let { Text("$it waiting for review", color = TerminalGreen) }
            }
            if (s != null && !picking && !reviewingLater) resolution?.let {
                Text(listOfNotNull(it.species?.name ?: it.title ?: "Species unknown", it.cp?.let { cp -> "$cp CP" } ?: "CP unknown",
                    it.fastMove, *it.chargedMoves.toTypedArray()).joinToString(" · "), color = TerminalGreen)
            }
            if (!bulk) s?.cards?.forEachIndexed { i, card ->
                Text("${i + 1}. ${card.speciesName} · ${listOfNotNull(card.fastMove, card.chargedMove1, card.chargedMove2).joinToString(" / ")}", color = TerminalGreen)
            }
            Text(state.error ?: if (s == null) "Loading…" else if (picking) "Choose a card with equipped moves."
                else if (reviewingLater) "Choose a draft to finish it."
                else if (bulk) "Save & next files a complete card or keeps an unfinished draft for review."
                else "Pokémon ${s.cards.size + 1} of 3 · Open its detail page in GO and scroll to its moves.", color = TerminalGreen)
        }
    }
}
