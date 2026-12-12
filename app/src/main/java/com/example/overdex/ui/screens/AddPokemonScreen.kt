package com.example.overdex.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.overdex.data.registration.TeamImport
import com.example.overdex.ui.ODXFi.ODXFiShell
import com.example.overdex.ui.PokedexViewModel
import com.example.overdex.ui.components.FilterSettings
import com.example.overdex.ui.components.TerminalHeader
import com.example.overdex.ui.components.TerminalMenuOption
import com.example.overdex.ui.theme.TerminalGreen

internal enum class GoImportEntry(val label: String, val startScan: Boolean) {
    START("Scan a team of 3", true),
    RESUME("Resume team scan", true),
    REVIEW("Review and save team", false),
}

internal fun goImportEntry(session: TeamImport?, scanning: Boolean): GoImportEntry = when {
    session?.complete == true && session.savedAt == null -> GoImportEntry.REVIEW
    scanning || (session != null && session.savedAt == null) -> GoImportEntry.RESUME
    else -> GoImportEntry.START
}

@Composable
internal fun AddPokemonScreen(
    viewModel: PokedexViewModel,
    filterSettings: FilterSettings,
    onFilterSettingsChange: (FilterSettings) -> Unit,
    onManual: () -> Unit,
    onGoImport: (Boolean) -> Unit,
    onBulkImport: (Boolean) -> Unit,
    onTools: () -> Unit,
    onBack: () -> Unit,
) {
    val controller = viewModel.guidedRegistration
    val state by controller.state.collectAsState()
    val session by controller.teamImport.session.collectAsState()
    val bulkSession by controller.importStore(true).session.collectAsState()
    val entry = goImportEntry(session, state.scanning && controller.teamMode)
    val actions = buildList {
        add("Enter by hand" to onManual)
        if (controller.readyToScan) add(entry.label to { onGoImport(entry.startScan) })
        if (controller.readyToScan) {
            add("Bulk import Pokémon" to { onBulkImport(true) })
            if (bulkSession?.deferred?.isNotEmpty() == true) add("Review unfinished imports" to { onBulkImport(false) })
        }
        add("Scan one Pokémon / screenshots" to onTools)
        add("Back" to onBack)
    }
    var selected by remember { mutableIntStateOf(0) }
    val index = selected.coerceIn(actions.indices)
    BackHandler(onBack = onBack)
    ODXFiShell(
        viewModel = viewModel, showBattleOverlay = false,
        filterSettings = filterSettings, onFilterSettingsChange = onFilterSettingsChange,
        onUp = { selected = (index - 1).coerceAtLeast(0) },
        onDown = { selected = (index + 1).coerceAtMost(actions.lastIndex) },
        onA = { actions[index].second() }, onB = onBack,
        lcdContent = {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(4.dp)) {
                actions.forEachIndexed { i, (label, action) ->
                    TerminalMenuOption(label, selected = i == index, onClick = action)
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TerminalHeader("add Pokémon")
            actions.forEachIndexed { i, (label, action) ->
                TerminalMenuOption(label, selected = i == index, onClick = action)
            }
            if (entry == GoImportEntry.RESUME && session != null) {
                Text("${session?.cards?.size ?: 0} of 3 team cards kept", color = TerminalGreen)
            }
            if (state.loading) Text("Loading GO importer…", color = TerminalGreen)
            else if (!controller.readyToScan) state.error?.let { Text(it, color = TerminalGreen) }
        }
    }
}
