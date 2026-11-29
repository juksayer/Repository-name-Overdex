package com.example.overdex.data

import android.content.Context
import com.example.overdex.battle.observation.TeamSelectCalibration
import com.example.overdex.model.AnchorRegion
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One named, device-described snapshot of every Draggy Box on Match Calibration. */
data class MatchCalibrationProfile(
    val id: String,
    val name: String,
    val deviceModel: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val savedAtMillis: Long,
    val battleCalibration: BattleCalibration,
    val teamSelectCalibration: TeamSelectCalibration,
    /** Explicitly kept by the user; ordinary edits never replace this restore point. */
    val workingCheckpoint: MatchCalibrationWorkingCheckpoint? = null
)

data class MatchCalibrationWorkingCheckpoint(
    val confirmedAtMillis: Long,
    val battleCalibration: BattleCalibration,
    val teamSelectCalibration: TeamSelectCalibration
)

data class MatchCalibrationProfileSummary(
    val id: String,
    val name: String,
    val deviceModel: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val savedAtMillis: Long,
    val workingConfirmedAtMillis: Long? = null,
    val differsFromWorkingCheckpoint: Boolean = false
)

/**
 * App-private calibration profiles survive ordinary APK installs and updates.
 * A profile is a complete user-owned snapshot. Custom coordinates remain exact.
 * Coordinate upgrades affect only exact older factory boxes: the pre-v3 QTE
 * grade strip and pre-v4 announcement strip, including working checkpoints.
 * Current-version saved boxes remain authoritative at historical coordinates.
 */
class MatchCalibrationProfileStore(context: Context) {
    private val appContext = context.applicationContext
    private val directory = File(appContext.filesDir, DIRECTORY)
    private val prefs = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    fun activeProfile(): MatchCalibrationProfile? =
        prefs.getString(ACTIVE_PROFILE_ID, null)?.let(::load)

    fun activeSummary(): MatchCalibrationProfileSummary? = activeProfile()?.summary()

    fun list(): List<MatchCalibrationProfileSummary> = directory
        .listFiles { file -> file.isFile && file.extension == "json" }
        .orEmpty()
        .mapNotNull { file -> runCatching { decode(file.readText()).summary() }.getOrNull() }
        .sortedByDescending { it.savedAtMillis }

    fun saveAs(
        name: String,
        deviceModel: String,
        screenWidth: Int,
        screenHeight: Int,
        battleCalibration: BattleCalibration,
        teamSelectCalibration: TeamSelectCalibration
    ): MatchCalibrationProfile? = synchronized(profileLock) {
        val cleanName = name.trim().ifEmpty { "$deviceModel ${screenWidth}x$screenHeight" }
        val existing = list().firstOrNull {
            it.name.equals(cleanName, ignoreCase = true) &&
                it.deviceModel.equals(deviceModel.trim(), ignoreCase = true) &&
                it.screenWidth == screenWidth && it.screenHeight == screenHeight
        }
        val profile = MatchCalibrationProfile(
            id = existing?.id ?: UUID.randomUUID().toString(),
            name = cleanName,
            deviceModel = deviceModel.trim(),
            screenWidth = screenWidth.coerceAtLeast(1),
            screenHeight = screenHeight.coerceAtLeast(1),
            savedAtMillis = System.currentTimeMillis(),
            battleCalibration = battleCalibration,
            teamSelectCalibration = teamSelectCalibration,
            workingCheckpoint = existing?.let { load(it.id)?.workingCheckpoint }
        )
        if (write(profile) == null) return@synchronized null
        if (!prefs.edit().putString(ACTIVE_PROFILE_ID, profile.id).commit()) return@synchronized null
        profile
    }

    /** Update the same snapshot that load() reads, without stale copies of its other half. */
    fun updateBattleCalibration(calibration: BattleCalibration): Boolean =
        updateActive { it.copy(battleCalibration = calibration) }

    fun updateTeamSelectCalibration(calibration: TeamSelectCalibration): Boolean =
        updateActive { it.copy(teamSelectCalibration = calibration) }

    private fun updateActive(transform: (MatchCalibrationProfile) -> MatchCalibrationProfile): Boolean =
        synchronized(profileLock) {
            val id = prefs.getString(ACTIVE_PROFILE_ID, null) ?: return@synchronized true
            // A selected but unreadable profile is a failed save, not permission
            // to write elsewhere and report success while load() uses old data.
            val current = load(id) ?: return@synchronized false
            write(transform(current).copy(savedAtMillis = System.currentTimeMillis())) != null
        }

    fun activate(id: String): MatchCalibrationProfile? = synchronized(profileLock) {
        val profile = load(id) ?: return@synchronized null
        if (!prefs.edit().putString(ACTIVE_PROFILE_ID, id).commit()) return@synchronized null
        profile
    }

    /** A deliberate user confirmation, never inferred from a save or a target-free screenshot. */
    fun confirmWorking(id: String): MatchCalibrationProfile? = synchronized(profileLock) {
        val profile = load(id) ?: return@synchronized null
        write(profile.copy(workingCheckpoint = MatchCalibrationWorkingCheckpoint(
            confirmedAtMillis = System.currentTimeMillis(),
            battleCalibration = profile.battleCalibration,
            teamSelectCalibration = profile.teamSelectCalibration
        )))
    }

    fun restoreWorking(id: String): MatchCalibrationProfile? = synchronized(profileLock) {
        val profile = load(id) ?: return@synchronized null
        val checkpoint = profile.workingCheckpoint ?: return@synchronized null
        val restored = profile.copy(
            savedAtMillis = System.currentTimeMillis(),
            battleCalibration = checkpoint.battleCalibration,
            teamSelectCalibration = checkpoint.teamSelectCalibration
        )
        if (write(restored) == null) return@synchronized null
        if (!prefs.edit().putString(ACTIVE_PROFILE_ID, id).commit()) return@synchronized null
        restored
    }

    private fun load(id: String): MatchCalibrationProfile? {
        val file = File(directory, "$id.json")
        return runCatching { decode(file.readText()) }.getOrNull()
    }

    private fun write(profile: MatchCalibrationProfile): MatchCalibrationProfile? = runCatching {
        check(directory.isDirectory || directory.mkdirs()) { "Could not create calibration directory" }
        val target = File(directory, "${profile.id}.json")
        val temporary = File.createTempFile("${profile.id}-", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(json.encodeToString(StoredProfile.serializer(), profile.toStored()).toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            // Never delete the last good profile before publishing its replacement.
            // Readers see either the complete old snapshot or the complete new one.
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
        profile
    }.getOrNull()

    private fun decode(encoded: String): MatchCalibrationProfile =
        decodeStored(encoded).toProfile()

    private fun decodeStored(encoded: String): StoredProfile =
        json.decodeFromString(StoredProfile.serializer(), encoded)

    private fun MatchCalibrationProfile.summary() = MatchCalibrationProfileSummary(
        id, name, deviceModel, screenWidth, screenHeight, savedAtMillis,
        workingCheckpoint?.confirmedAtMillis,
        workingCheckpoint?.let {
            battleCalibration != it.battleCalibration || teamSelectCalibration != it.teamSelectCalibration
        } ?: false
    )

    private companion object {
        const val DIRECTORY = "calibration_profiles"
        const val PREFERENCES = "match_calibration_profile_selection"
        const val ACTIVE_PROFILE_ID = "active_profile_id"
        val profileLock = Any()
    }
}

@Serializable
private data class StoredProfile(
    val schemaVersion: Int = 1,
    val id: String,
    val name: String,
    val deviceModel: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val savedAtMillis: Long,
    val battleRegions: Map<String, StoredRegion>,
    val teamSelectRegions: Map<String, StoredRegion>,
    val workingCheckpoint: StoredWorkingCheckpoint? = null
)

@Serializable
private data class StoredWorkingCheckpoint(
    val confirmedAtMillis: Long,
    val battleRegions: Map<String, StoredRegion>,
    val teamSelectRegions: Map<String, StoredRegion>
)

@Serializable
private data class StoredRegion(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun toRegion() = AnchorRegion(x, y, width, height)
}

private fun AnchorRegion.stored() = StoredRegion(x, y, width, height)

private fun MatchCalibrationProfile.toStored() = StoredProfile(
    schemaVersion = MATCH_CALIBRATION_PROFILE_SCHEMA_VERSION,
    id = id,
    name = name,
    deviceModel = deviceModel,
    screenWidth = screenWidth,
    screenHeight = screenHeight,
    savedAtMillis = savedAtMillis,
    battleRegions = battleCalibration.toRegionMap(),
    teamSelectRegions = teamSelectCalibration.toRegionMap(),
    workingCheckpoint = workingCheckpoint?.let {
        StoredWorkingCheckpoint(it.confirmedAtMillis, it.battleCalibration.toRegionMap(), it.teamSelectCalibration.toRegionMap())
    }
)

private fun StoredProfile.toProfile(): MatchCalibrationProfile {
    val battleDefaults = BattleCalibration()
    val teamDefaults = TeamSelectCalibration.measured1080x2400
    fun Map<String, StoredRegion>.region(name: String, fallback: AnchorRegion) =
        get(name)?.toRegion() ?: fallback
    val storedBattleCalibration = BattleCalibration(
        enemyNameRegion = battleRegions.region("enemy_name", battleDefaults.enemyNameRegion),
        hpBarRegion = battleRegions.region("hp_bar", battleDefaults.hpBarRegion),
        teamIconsRegion = battleRegions.region("team_icons", battleDefaults.teamIconsRegion),
        moveBannerRegion = battleRegions.region("move_banner", battleDefaults.moveBannerRegion),
        countdownRegion = battleRegions.region("countdown", battleDefaults.countdownRegion),
        vsScreenRegion = battleRegions.region("vs_screen", battleDefaults.vsScreenRegion),
        youWinRegion = battleRegions.region("you_win", battleDefaults.youWinRegion),
        goodEffortRegion = battleRegions.region("good_effort", battleDefaults.goodEffortRegion),
        playerShieldsRegion = battleRegions.region("player_shields", battleRegions.region("opponent_shields", battleDefaults.opponentShieldsRegion).let {
            it.copy(x = (1f - it.x - it.width).coerceAtLeast(0f))
        }),
        opponentShieldsRegion = battleRegions.region("opponent_shields", battleDefaults.opponentShieldsRegion),
        playerTeamInfoRegion = battleRegions.region("player_team_info", battleDefaults.playerTeamInfoRegion),
        announcementRegion = battleRegions.region("announcement", battleDefaults.announcementRegion).let {
            if (schemaVersion < 4) BattleCalibration.correctPreviousAnnouncementDefault(it) else it
        },
        opponentTeamInfoRegion = battleRegions.region("opponent_team_info", battleDefaults.opponentTeamInfoRegion),
        playerSpeciesNameRegion = battleRegions.region("player_species_name", battleDefaults.playerSpeciesNameRegion),
        opponentSpeciesNameRegion = battleRegions.region("opponent_species_name", battleDefaults.opponentSpeciesNameRegion),
        playerPokeBallsRegion = battleRegions.region("player_poke_balls", battleDefaults.playerPokeBallsRegion),
        opponentPokeBallsRegion = battleRegions.region("opponent_poke_balls", battleDefaults.opponentPokeBallsRegion),
        trainerActiveTypeRegion = battleRegions.region("trainer_active_type", battleDefaults.trainerActiveTypeRegion),
        opponentActiveTypeRegion = battleRegions.region("opponent_active_type", battleDefaults.opponentActiveTypeRegion),
        trainerHpRegion = battleRegions.region("trainer_hp", battleDefaults.trainerHpRegion),
        opponentHpRegion = battleRegions.region("opponent_hp", battleDefaults.opponentHpRegion),
        chargeMoveExecutionRegion = battleRegions.region("charge_move_execution", battleDefaults.chargeMoveExecutionRegion),
        qteProgressTextRegion = battleRegions.region("qte_progress_text", battleDefaults.qteProgressTextRegion).let {
            if (schemaVersion < 3) BattleCalibration.widenPreviousQteProgressDefault(it) else it
        },
        qteTypeIconsRegion = battleRegions.region("qte_type_icons", battleDefaults.qteTypeIconsRegion),
        qteGlyphRegions = QteGlyphCrop.entries.mapNotNull { crop ->
            battleRegions[crop.storageKey]?.let { crop to battleRegions.region(crop.storageKey, crop.defaultRegion) }
        }.filter { (crop, region) -> region != crop.defaultRegion }.toMap(),
        exitIconRegion = battleRegions.region("exit_icon", battleDefaults.exitIconRegion),
        trainerChargeMoveControlsRegion = battleRegions.region("trainer_charge_move_controls", battleDefaults.trainerChargeMoveControlsRegion),
        pointerCoordinatesRegion = battleRegions.region("pointer_coordinates", battleDefaults.pointerCoordinatesRegion),
        decisionTimerRegion = battleRegions.region("decision_timer", battleDefaults.decisionTimerRegion),
        playerChargeMoveNameLeftRegion = battleRegions.region("player_charge_move_name_left", battleDefaults.playerChargeMoveNameLeftRegion),
        playerChargeMoveEffectivenessLeftRegion = battleRegions.region("player_charge_move_effectiveness_left", battleDefaults.playerChargeMoveEffectivenessLeftRegion),
        playerChargeMoveNameRightRegion = battleRegions.region("player_charge_move_name_right", battleDefaults.playerChargeMoveNameRightRegion),
        playerChargeMoveEffectivenessRightRegion = battleRegions.region("player_charge_move_effectiveness_right", battleDefaults.playerChargeMoveEffectivenessRightRegion),
        trainerInactivePokemonRegion = battleRegions.region("trainer_inactive_pokemon", battleDefaults.trainerInactivePokemonRegion),
        battlePartyTabsRegion = battleRegions.region("battle_party_tabs", battleDefaults.battlePartyTabsRegion),
        outOfBattleMenuRegion = battleRegions.region("out_of_battle_menu", battleDefaults.outOfBattleMenuRegion),
        matchOutcomeRegion = battleRegions.region("match_outcome", battleDefaults.matchOutcomeRegion),
        rocketVictorySummaryRegion = battleRegions.region("rocket_victory_summary", battleDefaults.rocketVictorySummaryRegion),
        battleHudRegion = BattleCalibration.updateBattleHudDefault(
            battleRegions.region("battle_hud", battleDefaults.battleHudRegion)),
        opponentTrainerHandRegion = battleRegions.region("opponent_trainer_hand", battleDefaults.opponentTrainerHandRegion),
        chargedImpactHpRegion = battleRegions.region("charged_impact_hp", battleDefaults.chargedImpactHpRegion),
        forcedReplacementMessageRegion = battleRegions.region("forced_replacement_message", battleDefaults.forcedReplacementMessageRegion),
        playerTerminalVisualRegion = battleRegions.region("player_terminal_visual", battleDefaults.playerTerminalVisualRegion),
        playerAppearanceRegion = battleRegions.region("player_appearance", battleDefaults.playerAppearanceRegion),
        appearanceColorReferenceRegion = battleRegions.region("appearance_color_reference", battleDefaults.appearanceColorReferenceRegion),
        appearanceBackgroundRegion = battleRegions.region("appearance_background", battleDefaults.appearanceBackgroundRegion),
        opponentTerminalVisualRegion = battleRegions.region("opponent_terminal_visual", battleDefaults.opponentTerminalVisualRegion)
    )
    return MatchCalibrationProfile(
        id = id,
        name = name,
        deviceModel = deviceModel,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        savedAtMillis = savedAtMillis,
        battleCalibration = storedBattleCalibration,
        teamSelectCalibration = TeamSelectCalibration(
            rosterSlot1 = teamSelectRegions.region("roster_1", teamDefaults.rosterSlot1),
            rosterSlot2 = teamSelectRegions.region("roster_2", teamDefaults.rosterSlot2),
            rosterSlot3 = teamSelectRegions.region("roster_3", teamDefaults.rosterSlot3),
            rosterName1 = teamSelectRegions.region("roster_name_1", teamDefaults.rosterName1),
            rosterName2 = teamSelectRegions.region("roster_name_2", teamDefaults.rosterName2),
            rosterName3 = teamSelectRegions.region("roster_name_3", teamDefaults.rosterName3),
            leagueBadge = teamSelectRegions.region("league_badge", teamDefaults.leagueBadge),
            leagueText = teamSelectRegions.region("league_text", teamDefaults.leagueText),
            restrictions = teamSelectRegions.region("restrictions", teamDefaults.restrictions),
            useThisParty = teamSelectRegions.region("use_this_party", teamDefaults.useThisParty)
        ),
        workingCheckpoint = workingCheckpoint?.let { checkpoint ->
            val restored = copy(
                battleRegions = checkpoint.battleRegions,
                teamSelectRegions = checkpoint.teamSelectRegions,
                workingCheckpoint = null
            ).toProfile()
            MatchCalibrationWorkingCheckpoint(checkpoint.confirmedAtMillis, restored.battleCalibration, restored.teamSelectCalibration)
        }
    )
}

internal const val MATCH_CALIBRATION_PROFILE_SCHEMA_VERSION = 4

private fun BattleCalibration.toRegionMap(): Map<String, StoredRegion> = linkedMapOf(
    "enemy_name" to enemyNameRegion.stored(),
    "hp_bar" to hpBarRegion.stored(),
    "team_icons" to teamIconsRegion.stored(),
    "move_banner" to moveBannerRegion.stored(),
    "countdown" to countdownRegion.stored(),
    "vs_screen" to vsScreenRegion.stored(),
    "you_win" to youWinRegion.stored(),
    "good_effort" to goodEffortRegion.stored(),
    "player_shields" to playerShieldsRegion.stored(),
    "opponent_shields" to opponentShieldsRegion.stored(),
    "player_team_info" to playerTeamInfoRegion.stored(),
    "announcement" to announcementRegion.stored(),
    "opponent_team_info" to opponentTeamInfoRegion.stored(),
    "player_species_name" to playerSpeciesNameRegion.stored(),
    "opponent_species_name" to opponentSpeciesNameRegion.stored(),
    "player_poke_balls" to playerPokeBallsRegion.stored(),
    "opponent_poke_balls" to opponentPokeBallsRegion.stored(),
    "trainer_active_type" to trainerActiveTypeRegion.stored(),
    "opponent_active_type" to opponentActiveTypeRegion.stored(),
    "trainer_hp" to trainerHpRegion.stored(),
    "opponent_hp" to opponentHpRegion.stored(),
    "charge_move_execution" to chargeMoveExecutionRegion.stored(),
    "qte_progress_text" to qteProgressTextRegion.stored(),
    "qte_type_icons" to qteTypeIconsRegion.stored(),
    "exit_icon" to exitIconRegion.stored(),
    "trainer_charge_move_controls" to trainerChargeMoveControlsRegion.stored(),
    "pointer_coordinates" to pointerCoordinatesRegion.stored(),
    "decision_timer" to decisionTimerRegion.stored(),
    "player_charge_move_name_left" to playerChargeMoveNameLeftRegion.stored(),
    "player_charge_move_effectiveness_left" to playerChargeMoveEffectivenessLeftRegion.stored(),
    "player_charge_move_name_right" to playerChargeMoveNameRightRegion.stored(),
    "player_charge_move_effectiveness_right" to playerChargeMoveEffectivenessRightRegion.stored(),
    "trainer_inactive_pokemon" to trainerInactivePokemonRegion.stored(),
    "battle_party_tabs" to battlePartyTabsRegion.stored(),
    "out_of_battle_menu" to outOfBattleMenuRegion.stored(),
    "match_outcome" to matchOutcomeRegion.stored(),
    "rocket_victory_summary" to rocketVictorySummaryRegion.stored(),
    "battle_hud" to battleHudRegion.stored(),
    "opponent_trainer_hand" to opponentTrainerHandRegion.stored(),
    "charged_impact_hp" to chargedImpactHpRegion.stored(),
    "forced_replacement_message" to forcedReplacementMessageRegion.stored(),
    "player_terminal_visual" to playerTerminalVisualRegion.stored(),
    "player_appearance" to playerAppearanceRegion.stored(),
    "appearance_color_reference" to appearanceColorReferenceRegion.stored(),
    "appearance_background" to appearanceBackgroundRegion.stored(),
    "opponent_terminal_visual" to opponentTerminalVisualRegion.stored()
) + qteGlyphRegions.mapKeys { it.key.storageKey }.mapValues { it.value.stored() }

private fun TeamSelectCalibration.toRegionMap(): Map<String, StoredRegion> = linkedMapOf(
    "roster_1" to rosterSlot1.stored(),
    "roster_2" to rosterSlot2.stored(),
    "roster_3" to rosterSlot3.stored(),
    "roster_name_1" to rosterName1.stored(),
    "roster_name_2" to rosterName2.stored(),
    "roster_name_3" to rosterName3.stored(),
    "league_badge" to leagueBadge.stored(),
    "league_text" to leagueText.stored(),
    "restrictions" to restrictions.stored(),
    "use_this_party" to useThisParty.stored()
)
