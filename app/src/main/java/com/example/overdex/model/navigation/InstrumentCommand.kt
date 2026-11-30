package com.example.overdex.model.navigation

import com.example.overdex.model.OwnedPokemonBinder

/**
 * Represents a command that can be executed by the instrument terminal.
 */
sealed interface InstrumentCommand {
    /** Deploy Droidball and begin the pre-battle assistance session. */
    data object LaunchDroidball : InstrumentCommand
    data object OpenSearch : InstrumentCommand
    data object OpenGettingStarted : InstrumentCommand
    data object OpenFieldNotes : InstrumentCommand
    data object OpenCollection : InstrumentCommand
    data class OpenOwnedBinder(val binder: OwnedPokemonBinder) : InstrumentCommand
    data object ManageBinders : InstrumentCommand
    data object OpenCurrentTeam : InstrumentCommand
    data object AddSpecimen : InstrumentCommand
    data class EditNewOwnedPokemon(val field: com.example.overdex.model.OwnedPokemonField) : InstrumentCommand
    data object OpenBattleHistory : InstrumentCommand
    data object OpenBattleRecords : InstrumentCommand
    data object OpenBattleLogs : InstrumentCommand
    data object OpenMatchReplay : InstrumentCommand
    data object OpenReplayEditor : InstrumentCommand
    data class OpenTeamImport(val bulk: Boolean) : InstrumentCommand
    data object OpenCapture : InstrumentCommand
    data object OpenCalibration : InstrumentCommand
    data object OpenProfile : InstrumentCommand
    data object OpenTimeline : InstrumentCommand
    data object OpenChat : InstrumentCommand
    data object OpenAccessibilityProbe : InstrumentCommand
    data object OpenSignalObservatory : InstrumentCommand
    data object OpenBattlePreview : InstrumentCommand
    data object OpenMatchCalibration : InstrumentCommand
    /** Review captured battle crops on the directory LCD, without deploying Droidball. */
    data object OpenDirectoryCalibration : InstrumentCommand
    data object OpenTournament : InstrumentCommand
    data object OpenFilterSettings : InstrumentCommand
    /** Choose the shell's home launcher without changing any module or saved data. */
    data object OpenHomeSettings : InstrumentCommand
}
