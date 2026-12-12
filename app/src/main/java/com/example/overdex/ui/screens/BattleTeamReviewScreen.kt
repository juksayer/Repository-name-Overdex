package com.example.overdex.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.overdex.battle.team.BattleTeamReview
import com.example.overdex.battle.team.CurrentBattleTeam
import com.example.overdex.battle.team.SwapReview
import com.example.overdex.model.BinderLeague
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.ODXFi.ODXFiShell
import com.example.overdex.ui.PokedexViewModel
import com.example.overdex.ui.components.FilterSettings
import com.example.overdex.ui.components.TerminalHeader
import com.example.overdex.ui.components.TerminalMenuOption
import com.example.overdex.ui.theme.TerminalGreen
import kotlinx.coroutines.launch

@Composable
internal fun BattleTeamReviewScreen(
    viewModel: PokedexViewModel,
    name: String,
    team: CurrentBattleTeam,
    filterSettings: FilterSettings,
    onFilterSettingsChange: (FilterSettings) -> Unit,
    onBack: () -> Unit,
    saveLabel: String? = null,
    onSave: (() -> Unit)? = null,
    importStatus: String? = null,
    onRevise: (() -> Unit)? = null,
    onReviewReady: (() -> Unit)? = null,
) {
    val review by produceState<BattleTeamReview?>(null, team) {
        value = viewModel.reviewBattleTeam(team)
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val resumed by lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(review, resumed) {
        if (review != null && resumed == androidx.lifecycle.Lifecycle.State.RESUMED) {
            withFrameNanos { }
            onReviewReady?.invoke()
        }
    }
    var page by remember(team) { mutableIntStateOf(0) }
    val swapPage = team.members.size + 1
    val leagues = listOf(BinderLeague.GREAT, BinderLeague.ULTRA, BinderLeague.MASTER)
    var league by remember(team) { mutableStateOf(BinderLeague.GREAT) }
    fun nextLeague() { league = leagues[(leagues.indexOf(league) + 1) % leagues.size] }
    val scroll = key(page, league) { rememberScrollState() }
    val scope = rememberCoroutineScope()
    fun turn(delta: Int) { page = (page + delta).coerceIn(0, swapPage) }
    fun scrollByPage(direction: Int) {
        scope.launch { scroll.animateScrollBy(scroll.viewportSize * 0.8f * direction) }
    }
    BackHandler(onBack = onBack)
    ODXFiShell(
        viewModel = viewModel, showBattleOverlay = false,
        filterSettings = filterSettings, onFilterSettingsChange = onFilterSettingsChange,
        onLeft = { turn(-1) }, onRight = { turn(1) }, onUp = { scrollByPage(-1) }, onDown = { scrollByPage(1) },
        onA = { if (page == 0) page = swapPage else if (page == swapPage) nextLeague() },
        onStart = onSave, startLabel = if (onSave != null) "SAVE" else null,
        onB = onBack, lcdContent = {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(4.dp)) {
                Text(name, color = TerminalGreen, fontWeight = FontWeight.Bold)
                if (onSave != null && saveLabel != null) TerminalMenuOption(saveLabel, onClick = onSave)
                if (onRevise != null) TerminalMenuOption("Change last pick", onClick = onRevise)
                importStatus?.let { Text(it, color = TerminalGreen) }
                if (page == 0) TerminalMenuOption("Suggest one swap", onClick = { page = swapPage })
                if (page == swapPage) TerminalMenuOption("League · ${league.label}", onClick = ::nextLeague)
                Row {
                    if (page > 0) TerminalMenuOption("Previous", Modifier.weight(1f), onClick = { turn(-1) })
                    if (page < swapPage) TerminalMenuOption("Next", Modifier.weight(1f), onClick = { turn(1) })
                }
                TerminalMenuOption("Back to teams", onClick = onBack)
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            TerminalHeader(when (page) { 0 -> "shared weaknesses"; swapPage -> "suggest one swap"; else -> "selected moves" })
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val result = review
                if (result == null) {
                    ReviewText("Reading team…")
                } else if (page == 0) {
                    val unknown = result.members.filter { it.types.isEmpty() }
                    if (unknown.isNotEmpty()) ReviewText("Typing unavailable for ${unknown.joinToString { it.name }}.")
                    if (result.shared.isEmpty()) ReviewText("No shared weakness among the known typings.")
                    result.shared.forEach { risk ->
                        ReviewText(risk.type.label(), heading = true)
                        ReviewText("Weak to ${risk.type.label()} · ${risk.weak.joinToString()}")
                        ReviewText(if (risk.resists.isEmpty()) "No known teammate resists it."
                            else "Resists · ${risk.resists.joinToString()}")
                    }
                } else if (page == swapPage) {
                    key(team, league) {
                        val swap by produceState<SwapReview?>(null) { value = viewModel.suggestTeamSwap(team, league) }
                        SwapDetails(swap, league)
                    }
                } else {
                    val member = result.members[page - 1]
                    ReviewText(member.name, heading = true)
                    ReviewText("Super-effective targets by single defending type")
                    member.moves.forEachIndexed { index, move ->
                        val slot = if (index == 0) "Fast" else "Charged $index"
                        ReviewText("$slot · ${move.name}", heading = true)
                        ReviewText(when {
                            move.type == null -> "Move type unknown"
                            move.targets.isEmpty() -> "${move.type.label()} · No super-effective targets"
                            else -> "${move.type.label()} → ${move.targets.joinToString { it.label() }}"
                        })
                    }
                }
            }
        }
    }
}

private fun PokemonType.label() = name.lowercase().replaceFirstChar(Char::uppercase)

@Composable
private fun ReviewText(text: String, heading: Boolean = false) {
    Text(text, color = TerminalGreen, fontSize = if (heading) 17.sp else 15.sp,
        fontWeight = if (heading) FontWeight.Bold else FontWeight.Normal)
}

@Composable
private fun SwapDetails(review: SwapReview?, league: BinderLeague) {
    ReviewText("Open ${league.label}" + (league.maxCp?.let { " · up to $it CP" } ?: " · no CP cap"))
    when (review) {
        null -> ReviewText("Comparing owned cards…")
        is SwapReview.Unavailable -> ReviewText(review.reason)
        is SwapReview.Suggestion -> {
            val incoming = review.incoming
            val nickname = review.card.displayName?.takeIf { it.isNotBlank() && !it.equals(incoming.speciesName, true) }
            val cardName = listOfNotNull(if (review.card.isShadow) "Shadow" else null, incoming.speciesName).joinToString(" ")
            ReviewText("Slot ${incoming.slot} · ${review.outgoing.speciesName} → $cardName", heading = true)
            ReviewText(listOfNotNull(nickname, review.card.cp?.let { "$it CP" }).joinToString(" · ").ifEmpty { "CP unrecorded" })
            ReviewText((listOf(incoming.fastMoveName) + incoming.chargedMoveNames).joinToString(" · "))
            ReviewText("Shared weakness covered", heading = true)
            review.covered.forEach { cover ->
                val type = cover.risk.type.label()
                ReviewText("$type · shared by ${cover.risk.weak.joinToString()}")
                if (cover.resists) ReviewText("$cardName resists $type.")
                else ReviewText("$cardName takes neutral damage from $type. ${cover.moves.joinToString(" / ")} hits $type super effectively.")
            }
            ReviewText("Super-effective coverage lost", heading = true)
            ReviewText(review.lostTargets.joinToString { it.label() }.ifEmpty { "None" } + " · by single defending type")
            if (review.incompleteCoverage) ReviewText("Coverage compares only moves with known types.")
            if (review.worsenedWeaknesses.isNotEmpty()) ReviewText("Added or increased shared weakness · " +
                review.worsenedWeaknesses.joinToString { it.type.label() })
            ReviewText("Kept as saved", heading = true)
            review.kept.forEach { slot ->
                ReviewText("Slot ${slot.slot} · ${slot.speciesName}")
                ReviewText((listOf(slot.fastMoveName) + slot.chargedMoveNames).joinToString(" · "))
            }
            if (review.missingCp.isNotEmpty()) ReviewText("Check CP for ${review.missingCp.joinToString()} before entering.")
        }
    }
}
