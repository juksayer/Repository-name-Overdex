package com.example.overdex

import android.content.Context
import android.util.Log
import com.example.overdex.data.BattleCalibration
import com.example.overdex.data.QteGlyphCrop
import com.example.overdex.data.qteGlyphRegion
import com.example.overdex.data.MatchCalibrationProfileStore
import com.example.overdex.model.AnchorRegion

/**
 * Manages the persistence of user-defined calibration offsets for battle UI regions.
 */
class CalibrationManager(context: Context) {

    private val appContext = context.applicationContext

    //overmon is historical artifact. a reminder of where we came from
    private val prefs =
        context.getSharedPreferences("overmon_calibration", Context.MODE_PRIVATE)

    private companion object {
        const val CALIBRATION_PROFILE_VERSION = "calibration_profile_version"
        const val CALIBRATION_SAVED_AT_MILLIS = "calibration_saved_at_millis"
        const val MATCH_OUTCOME_CALIBRATED = "match_outcome_calibrated"
        const val ENEMY_X = "enemy_x"
        const val ENEMY_Y = "enemy_y"
        const val ENEMY_W = "enemy_w"
        const val ENEMY_H = "enemy_h"

        const val HP_X = "hp_x"
        const val HP_Y = "hp_y"
        const val HP_W = "hp_w"
        const val HP_H = "hp_h"

        const val TEAM_X = "team_x"
        const val TEAM_Y = "team_y"
        const val TEAM_W = "team_w"
        const val TEAM_H = "team_h"

        const val MOVE_X = "move_x"
        const val MOVE_Y = "move_y"
        const val MOVE_W = "move_w"
        const val MOVE_H = "move_h"
    }

    /** True only after the user has explicitly adjusted the Match Outcome region. */
    fun hasMatchOutcomeCalibration(): Boolean = prefs.getBoolean(MATCH_OUTCOME_CALIBRATED, false)

    /**
     * A profile is written into the application's persistent device storage. It survives
     * ordinary app updates and installs over the existing app; clearing app data or
     * uninstalling the app deliberately removes it.
     */
    fun hasSavedProfile(): Boolean =
        MatchCalibrationProfileStore(appContext).activeProfile() != null ||
            prefs.contains(CALIBRATION_SAVED_AT_MILLIS) ||
            // Profiles saved before explicit profile metadata was introduced are still
            // user calibration, not factory defaults.
            prefs.contains("countdown_w") || prefs.contains("opponent_species_name_w")

    fun lastSavedAtMillis(): Long? =
        prefs.takeIf { it.contains(CALIBRATION_SAVED_AT_MILLIS) }
            ?.getLong(CALIBRATION_SAVED_AT_MILLIS, 0L)
            ?.takeIf { it > 0L }

    fun recordMatchOutcomeCalibration() {
        prefs.edit().putBoolean(MATCH_OUTCOME_CALIBRATED, true).apply()
    }

    /**
     * Commits before returning so a completed Draggy Box adjustment cannot be lost if the
     * process is reclaimed immediately after the user leaves Match Calibration.
     */
    fun save(calibration: BattleCalibration): Boolean {
        if (!MatchCalibrationProfileStore(appContext).updateBattleCalibration(calibration)) return false
        val savedAtMillis = System.currentTimeMillis()
        return prefs.edit()
            .putFloat(ENEMY_X, calibration.enemyNameRegion.x)
            .putFloat(ENEMY_Y, calibration.enemyNameRegion.y)
            .putFloat(ENEMY_W, calibration.enemyNameRegion.width)
            .putFloat(ENEMY_H, calibration.enemyNameRegion.height)

            .putFloat(HP_X, calibration.hpBarRegion.x)
            .putFloat(HP_Y, calibration.hpBarRegion.y)
            .putFloat(HP_W, calibration.hpBarRegion.width)
            .putFloat(HP_H, calibration.hpBarRegion.height)

            .putFloat(TEAM_X, calibration.teamIconsRegion.x)
            .putFloat(TEAM_Y, calibration.teamIconsRegion.y)
            .putFloat(TEAM_W, calibration.teamIconsRegion.width)
            .putFloat(TEAM_H, calibration.teamIconsRegion.height)

            .putFloat(MOVE_X, calibration.moveBannerRegion.x)
            .putFloat(MOVE_Y, calibration.moveBannerRegion.y)
            .putFloat(MOVE_W, calibration.moveBannerRegion.width)
            .putFloat(MOVE_H, calibration.moveBannerRegion.height)

            .putFloat("countdown_x", calibration.countdownRegion.x)
            .putFloat("countdown_y", calibration.countdownRegion.y)
            .putFloat("countdown_w", calibration.countdownRegion.width)
            .putFloat("countdown_h", calibration.countdownRegion.height)
            .putFloat("vs_screen_x", calibration.vsScreenRegion.x)
            .putFloat("vs_screen_y", calibration.vsScreenRegion.y)
            .putFloat("vs_screen_w", calibration.vsScreenRegion.width)
            .putFloat("vs_screen_h", calibration.vsScreenRegion.height)

            .putFloat("you_win_x", calibration.youWinRegion.x)
            .putFloat("you_win_y", calibration.youWinRegion.y)
            .putFloat("you_win_w", calibration.youWinRegion.width)
            .putFloat("you_win_h", calibration.youWinRegion.height)

            .putFloat("good_effort_x", calibration.goodEffortRegion.x)
            .putFloat("good_effort_y", calibration.goodEffortRegion.y)
            .putFloat("good_effort_w", calibration.goodEffortRegion.width)
            .putFloat("good_effort_h", calibration.goodEffortRegion.height)

            .putFloat("player_shield_x", calibration.playerShieldsRegion.x)
            .putFloat("player_shield_y", calibration.playerShieldsRegion.y)
            .putFloat("player_shield_w", calibration.playerShieldsRegion.width)
            .putFloat("player_shield_h", calibration.playerShieldsRegion.height)
            .putFloat("opponent_shield_x", calibration.opponentShieldsRegion.x)
            .putFloat("opponent_shield_y", calibration.opponentShieldsRegion.y)
            .putFloat("opponent_shield_w", calibration.opponentShieldsRegion.width)
            .putFloat("opponent_shield_h", calibration.opponentShieldsRegion.height)

            .putFloat("player_team_info_x", calibration.playerTeamInfoRegion.x)
            .putFloat("player_team_info_y", calibration.playerTeamInfoRegion.y)
            .putFloat("player_team_info_w", calibration.playerTeamInfoRegion.width)
            .putFloat("player_team_info_h", calibration.playerTeamInfoRegion.height)

            .putFloat("announcement_x", calibration.announcementRegion.x)
            .putFloat("announcement_y", calibration.announcementRegion.y)
            .putFloat("announcement_w", calibration.announcementRegion.width)
            .putFloat("announcement_h", calibration.announcementRegion.height)

            .putFloat("opponent_team_info_x", calibration.opponentTeamInfoRegion.x)
            .putFloat("opponent_team_info_y", calibration.opponentTeamInfoRegion.y)
            .putFloat("opponent_team_info_w", calibration.opponentTeamInfoRegion.width)
            .putFloat("opponent_team_info_h", calibration.opponentTeamInfoRegion.height)

            .putFloat("player_species_name_x", calibration.playerSpeciesNameRegion.x)
            .putFloat("player_species_name_y", calibration.playerSpeciesNameRegion.y)
            .putFloat("player_species_name_w", calibration.playerSpeciesNameRegion.width)
            .putFloat("player_species_name_h", calibration.playerSpeciesNameRegion.height)

            .putFloat("opponent_species_name_x", calibration.opponentSpeciesNameRegion.x)
            .putFloat("opponent_species_name_y", calibration.opponentSpeciesNameRegion.y)
            .putFloat("opponent_species_name_w", calibration.opponentSpeciesNameRegion.width)
            .putFloat("opponent_species_name_h", calibration.opponentSpeciesNameRegion.height)

            .putFloat("player_poke_balls_x", calibration.playerPokeBallsRegion.x)
            .putFloat("player_poke_balls_y", calibration.playerPokeBallsRegion.y)
            .putFloat("player_poke_balls_w", calibration.playerPokeBallsRegion.width)
            .putFloat("player_poke_balls_h", calibration.playerPokeBallsRegion.height)

            .putFloat("opponent_poke_balls_x", calibration.opponentPokeBallsRegion.x)
            .putFloat("opponent_poke_balls_y", calibration.opponentPokeBallsRegion.y)
            .putFloat("opponent_poke_balls_w", calibration.opponentPokeBallsRegion.width)
            .putFloat("opponent_poke_balls_h", calibration.opponentPokeBallsRegion.height)

            .putFloat("trainer_active_type_x", calibration.trainerActiveTypeRegion.x)
            .putFloat("trainer_active_type_y", calibration.trainerActiveTypeRegion.y)
            .putFloat("trainer_active_type_w", calibration.trainerActiveTypeRegion.width)
            .putFloat("trainer_active_type_h", calibration.trainerActiveTypeRegion.height)

            .putFloat("opponent_active_type_x", calibration.opponentActiveTypeRegion.x)
            .putFloat("opponent_active_type_y", calibration.opponentActiveTypeRegion.y)
            .putFloat("opponent_active_type_w", calibration.opponentActiveTypeRegion.width)
            .putFloat("opponent_active_type_h", calibration.opponentActiveTypeRegion.height)

            .putFloat("trainer_hp_x", calibration.trainerHpRegion.x)
            .putFloat("trainer_hp_y", calibration.trainerHpRegion.y)
            .putFloat("trainer_hp_w", calibration.trainerHpRegion.width)
            .putFloat("trainer_hp_h", calibration.trainerHpRegion.height)

            .putFloat("opponent_hp_x", calibration.opponentHpRegion.x)
            .putFloat("opponent_hp_y", calibration.opponentHpRegion.y)
            .putFloat("opponent_hp_w", calibration.opponentHpRegion.width)
            .putFloat("opponent_hp_h", calibration.opponentHpRegion.height)

            .putFloat("charge_move_execution_x", calibration.chargeMoveExecutionRegion.x)
            .putFloat("charge_move_execution_y", calibration.chargeMoveExecutionRegion.y)
            .putFloat("charge_move_execution_w", calibration.chargeMoveExecutionRegion.width)
            .putFloat("charge_move_execution_h", calibration.chargeMoveExecutionRegion.height)

            .putFloat("qte_progress_text_x", calibration.qteProgressTextRegion.x)
            .putFloat("qte_progress_text_y", calibration.qteProgressTextRegion.y)
            .putFloat("qte_progress_text_w", calibration.qteProgressTextRegion.width)
            .putFloat("qte_progress_text_h", calibration.qteProgressTextRegion.height)

            .putFloat("qte_type_icons_x", calibration.qteTypeIconsRegion.x)
            .putFloat("qte_type_icons_y", calibration.qteTypeIconsRegion.y)
            .putFloat("qte_type_icons_w", calibration.qteTypeIconsRegion.width)
            .putFloat("qte_type_icons_h", calibration.qteTypeIconsRegion.height)

            .putFloat("exit_icon_x", calibration.exitIconRegion.x)
            .putFloat("exit_icon_y", calibration.exitIconRegion.y)
            .putFloat("exit_icon_w", calibration.exitIconRegion.width)
            .putFloat("exit_icon_h", calibration.exitIconRegion.height)

            .putFloat("battle_hud_x", calibration.battleHudRegion.x)
            .putFloat("battle_hud_y", calibration.battleHudRegion.y)
            .putFloat("battle_hud_w", calibration.battleHudRegion.width)
            .putFloat("battle_hud_h", calibration.battleHudRegion.height)
            .putFloat("opponent_trainer_hand_x", calibration.opponentTrainerHandRegion.x)
            .putFloat("opponent_trainer_hand_y", calibration.opponentTrainerHandRegion.y)
            .putFloat("opponent_trainer_hand_w", calibration.opponentTrainerHandRegion.width)
            .putFloat("opponent_trainer_hand_h", calibration.opponentTrainerHandRegion.height)

            .putFloat("charged_impact_hp_x", calibration.chargedImpactHpRegion.x)
            .putFloat("charged_impact_hp_y", calibration.chargedImpactHpRegion.y)
            .putFloat("charged_impact_hp_w", calibration.chargedImpactHpRegion.width)
            .putFloat("charged_impact_hp_h", calibration.chargedImpactHpRegion.height)

            .putFloat("forced_replacement_message_x", calibration.forcedReplacementMessageRegion.x)
            .putFloat("forced_replacement_message_y", calibration.forcedReplacementMessageRegion.y)
            .putFloat("forced_replacement_message_w", calibration.forcedReplacementMessageRegion.width)
            .putFloat("forced_replacement_message_h", calibration.forcedReplacementMessageRegion.height)

            .putFloat("player_appearance_x", calibration.playerAppearanceRegion.x)
            .putFloat("player_appearance_y", calibration.playerAppearanceRegion.y)
            .putFloat("player_appearance_w", calibration.playerAppearanceRegion.width)
            .putFloat("player_appearance_h", calibration.playerAppearanceRegion.height)
            .putFloat("appearance_color_reference_x", calibration.appearanceColorReferenceRegion.x)
            .putFloat("appearance_color_reference_y", calibration.appearanceColorReferenceRegion.y)
            .putFloat("appearance_color_reference_w", calibration.appearanceColorReferenceRegion.width)
            .putFloat("appearance_color_reference_h", calibration.appearanceColorReferenceRegion.height)
            .putFloat("appearance_background_x", calibration.appearanceBackgroundRegion.x)
            .putFloat("appearance_background_y", calibration.appearanceBackgroundRegion.y)
            .putFloat("appearance_background_w", calibration.appearanceBackgroundRegion.width)
            .putFloat("appearance_background_h", calibration.appearanceBackgroundRegion.height)
            .putFloat("player_terminal_visual_x", calibration.playerTerminalVisualRegion.x)
            .putFloat("player_terminal_visual_y", calibration.playerTerminalVisualRegion.y)
            .putFloat("player_terminal_visual_w", calibration.playerTerminalVisualRegion.width)
            .putFloat("player_terminal_visual_h", calibration.playerTerminalVisualRegion.height)

            .putFloat("opponent_terminal_visual_x", calibration.opponentTerminalVisualRegion.x)
            .putFloat("opponent_terminal_visual_y", calibration.opponentTerminalVisualRegion.y)
            .putFloat("opponent_terminal_visual_w", calibration.opponentTerminalVisualRegion.width)
            .putFloat("opponent_terminal_visual_h", calibration.opponentTerminalVisualRegion.height)

            .putFloat("trainer_charge_move_controls_x", calibration.trainerChargeMoveControlsRegion.x)
            .putFloat("trainer_charge_move_controls_y", calibration.trainerChargeMoveControlsRegion.y)
            .putFloat("trainer_charge_move_controls_w", calibration.trainerChargeMoveControlsRegion.width)
            .putFloat("trainer_charge_move_controls_h", calibration.trainerChargeMoveControlsRegion.height)

            .putFloat("pointer_coordinates_x", calibration.pointerCoordinatesRegion.x)
            .putFloat("pointer_coordinates_y", calibration.pointerCoordinatesRegion.y)
            .putFloat("pointer_coordinates_w", calibration.pointerCoordinatesRegion.width)
            .putFloat("pointer_coordinates_h", calibration.pointerCoordinatesRegion.height)
            .putFloat("decision_timer_x", calibration.decisionTimerRegion.x)
            .putFloat("decision_timer_y", calibration.decisionTimerRegion.y)
            .putFloat("decision_timer_w", calibration.decisionTimerRegion.width)
            .putFloat("decision_timer_h", calibration.decisionTimerRegion.height)

            .putFloat("player_charge_move_name_left_x", calibration.playerChargeMoveNameLeftRegion.x)
            .putFloat("player_charge_move_effectiveness_left_x", calibration.playerChargeMoveEffectivenessLeftRegion.x)
            .putFloat("player_charge_move_name_left_y", calibration.playerChargeMoveNameLeftRegion.y)
            .putFloat("player_charge_move_effectiveness_left_y", calibration.playerChargeMoveEffectivenessLeftRegion.y)
            .putFloat("player_charge_move_name_left_w", calibration.playerChargeMoveNameLeftRegion.width)
            .putFloat("player_charge_move_effectiveness_left_w", calibration.playerChargeMoveEffectivenessLeftRegion.width)
            .putFloat("player_charge_move_name_left_h", calibration.playerChargeMoveNameLeftRegion.height)
            .putFloat("player_charge_move_effectiveness_left_h", calibration.playerChargeMoveEffectivenessLeftRegion.height)

            .putFloat("player_charge_move_name_right_x", calibration.playerChargeMoveNameRightRegion.x)
            .putFloat("player_charge_move_effectiveness_right_x", calibration.playerChargeMoveEffectivenessRightRegion.x)
            .putFloat("player_charge_move_name_right_y", calibration.playerChargeMoveNameRightRegion.y)
            .putFloat("player_charge_move_effectiveness_right_y", calibration.playerChargeMoveEffectivenessRightRegion.y)
            .putFloat("player_charge_move_name_right_w", calibration.playerChargeMoveNameRightRegion.width)
            .putFloat("player_charge_move_effectiveness_right_w", calibration.playerChargeMoveEffectivenessRightRegion.width)
            .putFloat("player_charge_move_name_right_h", calibration.playerChargeMoveNameRightRegion.height)
            .putFloat("player_charge_move_effectiveness_right_h", calibration.playerChargeMoveEffectivenessRightRegion.height)

            .putFloat("trainer_inactive_pokemon_x", calibration.trainerInactivePokemonRegion.x)
            .putFloat("trainer_inactive_pokemon_y", calibration.trainerInactivePokemonRegion.y)
            .putFloat("trainer_inactive_pokemon_w", calibration.trainerInactivePokemonRegion.width)
            .putFloat("trainer_inactive_pokemon_h", calibration.trainerInactivePokemonRegion.height)

            .putFloat("match_outcome_x", calibration.matchOutcomeRegion.x)
            .putFloat("match_outcome_y", calibration.matchOutcomeRegion.y)
            .putFloat("match_outcome_w", calibration.matchOutcomeRegion.width)
            .putFloat("match_outcome_h", calibration.matchOutcomeRegion.height)
            .putFloat("rocket_victory_summary_x", calibration.rocketVictorySummaryRegion.x)
            .putFloat("rocket_victory_summary_y", calibration.rocketVictorySummaryRegion.y)
            .putFloat("rocket_victory_summary_w", calibration.rocketVictorySummaryRegion.width)
            .putFloat("rocket_victory_summary_h", calibration.rocketVictorySummaryRegion.height)

            .putFloat("battle_party_tabs_x", calibration.battlePartyTabsRegion.x)
            .putFloat("battle_party_tabs_y", calibration.battlePartyTabsRegion.y)
            .putFloat("battle_party_tabs_w", calibration.battlePartyTabsRegion.width)
            .putFloat("battle_party_tabs_h", calibration.battlePartyTabsRegion.height)

            .putFloat("out_of_battle_menu_x", calibration.outOfBattleMenuRegion.x)
            .putFloat("out_of_battle_menu_y", calibration.outOfBattleMenuRegion.y)
            .putFloat("out_of_battle_menu_w", calibration.outOfBattleMenuRegion.width)
            .putFloat("out_of_battle_menu_h", calibration.outOfBattleMenuRegion.height)
            .putInt(CALIBRATION_PROFILE_VERSION, 3)
            .putLong(CALIBRATION_SAVED_AT_MILLIS, savedAtMillis)
            .apply {
                for (crop in QteGlyphCrop.entries) {
                    val region = calibration.qteGlyphRegion(crop)
                    putFloat("${crop.storageKey}_x", region.x)
                    putFloat("${crop.storageKey}_y", region.y)
                    putFloat("${crop.storageKey}_w", region.width)
                    putFloat("${crop.storageKey}_h", region.height)
                }
            }
            .commit()
    }

    fun load(): BattleCalibration =
        MatchCalibrationProfileStore(appContext).activeProfile()?.battleCalibration ?: loadPreferences()

    internal fun loadPreferences(): BattleCalibration {
        val enemyWidth = prefs.getFloat(ENEMY_W, 0f)
        val enemyRegion = if (enemyWidth > 0f) {
            AnchorRegion(
                x = prefs.getFloat(ENEMY_X, 0.75f),
                y = prefs.getFloat(ENEMY_Y, 0.10f),
                width = enemyWidth,
                height = prefs.getFloat(ENEMY_H, 0.04f)
            )
        } else {
            AnchorRegion(x = 0.75f, y = 0.10f, width = 0.20f, height = 0.04f)
        }

        val hpWidth = prefs.getFloat(HP_W, 0f)
        val hpRegion = if (hpWidth > 0f) {
            AnchorRegion(
                x = prefs.getFloat(HP_X, 0.65f),
                y = prefs.getFloat(HP_Y, 0.14f),
                width = hpWidth,
                height = prefs.getFloat(HP_H, 0.02f)
            )
        } else {
            AnchorRegion(x = 0.65f, y = 0.14f, width = 0.30f, height = 0.02f)
        }

        val teamWidth = prefs.getFloat(TEAM_W, 0f)
        val teamRegion = if (teamWidth > 0f) {
            AnchorRegion(
                x = prefs.getFloat(TEAM_X, 0.65f),
                y = prefs.getFloat(TEAM_Y, 0.16f),
                width = teamWidth,
                height = prefs.getFloat(TEAM_H, 0.04f)
            )
        } else {
            AnchorRegion(x = 0.65f, y = 0.16f, width = 0.30f, height = 0.04f)
        }

        val moveWidth = prefs.getFloat(MOVE_W, 0f)
        val moveRegion = if (moveWidth > 0f) {
            AnchorRegion(
                x = prefs.getFloat(MOVE_X, 0.000926f),
                y = prefs.getFloat(MOVE_Y, 0.288618f),
                width = moveWidth,
                height = prefs.getFloat(MOVE_H, 0.065041f)
            )
        } else {
            AnchorRegion(
                x = 0.000926f,
                y = 0.288618f,
                width = 0.999074f,
                height = 0.065041f
            )
        }

        val countdownWidth = prefs.getFloat("countdown_w", 0f)
        val storedCountdownRegion = if (countdownWidth > 0f && countdownWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("countdown_x", BattleCalibration.LEGACY_COUNTDOWN_REGION.x).coerceIn(0f, 1f),
                y = prefs.getFloat("countdown_y", BattleCalibration.LEGACY_COUNTDOWN_REGION.y).coerceIn(0f, 1f),
                width = countdownWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("countdown_h", BattleCalibration.LEGACY_COUNTDOWN_REGION.height).coerceIn(0.01f, 1f)
            )
        } else null
        // Saved coordinates are user data, including positions that happen to
        // match an older default. Loading must not recalibrate a box.
        val countdownRegion = storedCountdownRegion ?: BattleCalibration.DEFAULT_COUNTDOWN_REGION

        val vsScreenWidth = prefs.getFloat("vs_screen_w", 0f)
        val storedVsScreenRegion = if (vsScreenWidth > 0f && vsScreenWidth <= 1f) {
            AnchorRegion(
                x = prefs.getFloat("vs_screen_x", BattleCalibration.PREVIOUS_DEFAULT_VS_SCREEN_REGION.x).coerceIn(0f, 1f),
                y = prefs.getFloat("vs_screen_y", BattleCalibration.PREVIOUS_DEFAULT_VS_SCREEN_REGION.y).coerceIn(0f, 1f),
                width = vsScreenWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("vs_screen_h", BattleCalibration.PREVIOUS_DEFAULT_VS_SCREEN_REGION.height).coerceIn(0.01f, 1f)
            )
        } else null
        val vsScreenRegion = storedVsScreenRegion ?: BattleCalibration.DEFAULT_VS_SCREEN_REGION

        val youWinWidth = prefs.getFloat("you_win_w", 0f)
        val youWinRegion = if (youWinWidth > 0f && youWinWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("you_win_x", 0.1389f).coerceIn(0f, 1f),
                y = prefs.getFloat("you_win_y", 0.4750f).coerceIn(0f, 1f),
                width = youWinWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("you_win_h", 0.0563f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 0.1389f,
                y = 0.4750f,
                width = 0.7037f,
                height = 0.0563f
            )
        }

        val goodEffortWidth = prefs.getFloat("good_effort_w", 0f)
        val goodEffortRegion = if (goodEffortWidth > 0f && goodEffortWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("good_effort_x", 0.1944f).coerceIn(0f, 1f),
                y = prefs.getFloat("good_effort_y", 0.4333f).coerceIn(0f, 1f),
                width = goodEffortWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("good_effort_h", 0.1333f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 0.1944f,
                y = 0.4333f,
                width = 0.5926f,
                height = 0.1333f
            )
        }

        val opponentShieldWidth = prefs.getFloat("opponent_shield_w", 0f)
        val opponentShieldsRegion = if (opponentShieldWidth > 0f && opponentShieldWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("opponent_shield_x", 0.7037f).coerceIn(0f, 1f),
                y = prefs.getFloat("opponent_shield_y", 0.1208f).coerceIn(0f, 1f),
                width = opponentShieldWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("opponent_shield_h", 0.0167f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 0.7037f,
                y = 0.1208f,
                width = 0.0787f,
                height = 0.0167f
            )
        }

        val playerTeamInfoWidth = prefs.getFloat("player_team_info_w", 0f)
        val playerTeamInfoRegion = if (playerTeamInfoWidth > 0f && playerTeamInfoWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("player_team_info_x", 20f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("player_team_info_y", 225f / 2400f).coerceIn(0f, 1f),
                width = playerTeamInfoWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("player_team_info_h", (350f - 225f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 20f / 1080f,
                y = 225f / 2400f,
                width = (445f - 20f) / 1080f,
                height = (350f - 225f) / 2400f
            )
        }

        val announcementWidth = prefs.getFloat("announcement_w", 0f)
        val announcementRegion = if (announcementWidth > 0f && announcementWidth <= 1.0f) {
            val fallback = BattleCalibration.PREVIOUS_DEFAULT_ANNOUNCEMENT_REGION
            val stored = AnchorRegion(
                x = prefs.getFloat("announcement_x", fallback.x).coerceIn(0f, 1f),
                y = prefs.getFloat("announcement_y", fallback.y).coerceIn(0f, 1f),
                width = announcementWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("announcement_h", fallback.height).coerceIn(0.01f, 1f)
            )
            if (prefs.getInt(CALIBRATION_PROFILE_VERSION, 0) < 3)
                BattleCalibration.correctPreviousAnnouncementDefault(stored) else stored
        } else BattleCalibration.DEFAULT_ANNOUNCEMENT_REGION

        val opponentTeamInfoWidth = prefs.getFloat("opponent_team_info_w", 0f)
        val opponentTeamInfoRegion = if (opponentTeamInfoWidth > 0f && opponentTeamInfoWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("opponent_team_info_x", 645f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("opponent_team_info_y", 225f / 2400f).coerceIn(0f, 1f),
                width = opponentTeamInfoWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("opponent_team_info_h", (350f - 225f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 645f / 1080f,
                y = 225f / 2400f,
                width = (1060f - 645f) / 1080f,
                height = (350f - 225f) / 2400f
            )
        }

        val playerSpeciesNameWidth = prefs.getFloat("player_species_name_w", 0f)
        val persistedPlayerSpeciesNameRegion = if (playerSpeciesNameWidth > 0f && playerSpeciesNameWidth <= 1f) {
            AnchorRegion(
                x = prefs.getFloat("player_species_name_x", 20f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("player_species_name_y", 145f / 2400f).coerceIn(0f, 1f),
                width = playerSpeciesNameWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("player_species_name_h", (205f - 145f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else null
        val playerSpeciesNameRegion = persistedPlayerSpeciesNameRegion ?: BattleCalibration().playerSpeciesNameRegion

        val opponentSpeciesNameWidth = prefs.getFloat("opponent_species_name_w", 0f)
        val persistedOpponentSpeciesNameRegion = if (opponentSpeciesNameWidth > 0f && opponentSpeciesNameWidth <= 1f) {
            AnchorRegion(
                x = prefs.getFloat("opponent_species_name_x", 788f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("opponent_species_name_y", 145f / 2400f).coerceIn(0f, 1f),
                width = opponentSpeciesNameWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("opponent_species_name_h", (205f - 145f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else null
        val opponentSpeciesNameRegion = persistedOpponentSpeciesNameRegion ?: BattleCalibration().opponentSpeciesNameRegion

        val defaultPlayerShields = opponentShieldsRegion.copy(
            x = (1f - opponentShieldsRegion.x - opponentShieldsRegion.width).coerceAtLeast(0f)
        )
        val playerShieldsRegion = AnchorRegion(
            x = prefs.getFloat("player_shield_x", defaultPlayerShields.x),
            y = prefs.getFloat("player_shield_y", defaultPlayerShields.y),
            width = prefs.getFloat("player_shield_w", defaultPlayerShields.width),
            height = prefs.getFloat("player_shield_h", defaultPlayerShields.height),
        )
        val playerPokeBallsWidth = prefs.getFloat("player_poke_balls_w", 0f)
        val playerPokeBallsRegion = if (playerPokeBallsWidth > 0f && playerPokeBallsWidth <= 1f) {
            AnchorRegion(
                x = prefs.getFloat("player_poke_balls_x", 20f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("player_poke_balls_y", 280f / 2400f).coerceIn(0f, 1f),
                width = playerPokeBallsWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("player_poke_balls_h", (340f - 280f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else BattleCalibration().playerPokeBallsRegion

        val opponentPokeBallsWidth = prefs.getFloat("opponent_poke_balls_w", 0f)
        val opponentPokeBallsRegion = if (opponentPokeBallsWidth > 0f && opponentPokeBallsWidth <= 1f) {
            AnchorRegion(
                x = prefs.getFloat("opponent_poke_balls_x", 875f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("opponent_poke_balls_y", 280f / 2400f).coerceIn(0f, 1f),
                width = opponentPokeBallsWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("opponent_poke_balls_h", (340f - 280f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else BattleCalibration().opponentPokeBallsRegion

        val trainerActiveTypeWidth = prefs.getFloat("trainer_active_type_w", 0f)
        val trainerActiveTypeRegion = if (trainerActiveTypeWidth > 0f && trainerActiveTypeWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("trainer_active_type_x", 20f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("trainer_active_type_y", 165f / 2400f).coerceIn(0f, 1f),
                width = trainerActiveTypeWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("trainer_active_type_h", (213f - 165f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 20f / 1080f,
                y = 165f / 2400f,
                width = (125f - 20f) / 1080f,
                height = (213f - 165f) / 2400f
            )
        }

        val opponentActiveTypeWidth = prefs.getFloat("opponent_active_type_w", 0f)
        val opponentActiveTypeRegion = if (opponentActiveTypeWidth > 0f && opponentActiveTypeWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("opponent_active_type_x", 640f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("opponent_active_type_y", 165f / 2400f).coerceIn(0f, 1f),
                width = opponentActiveTypeWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("opponent_active_type_h", (213f - 165f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 640f / 1080f,
                y = 165f / 2400f,
                width = (1060f - 640f) / 1080f,
                height = (213f - 165f) / 2400f
            )
        }

        val trainerHpWidth = prefs.getFloat("trainer_hp_w", 0f)
        val trainerHpRegion = if (trainerHpWidth > 0f && trainerHpWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("trainer_hp_x", 25f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("trainer_hp_y", 350f / 2400f).coerceIn(0f, 1f),
                width = trainerHpWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("trainer_hp_h", (1940f - 350f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 25f / 1080f,
                y = 350f / 2400f,
                width = (539f - 25f) / 1080f,
                height = (1940f - 350f) / 2400f
            )
        }

        val opponentHpWidth = prefs.getFloat("opponent_hp_w", 0f)
        val opponentHpRegion = if (opponentHpWidth > 0f && opponentHpWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("opponent_hp_x", 540f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("opponent_hp_y", 350f / 2400f).coerceIn(0f, 1f),
                width = opponentHpWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("opponent_hp_h", (1940f - 350f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 540f / 1080f,
                y = 350f / 2400f,
                width = (1055f - 540f) / 1080f,
                height = (1940f - 350f) / 2400f
            )
        }

        val chargeMoveExecutionWidth = prefs.getFloat("charge_move_execution_w", 0f)
        val chargeMoveExecutionRegion = if (chargeMoveExecutionWidth > 0f && chargeMoveExecutionWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("charge_move_execution_x", 5f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("charge_move_execution_y", 500f / 2400f).coerceIn(0f, 1f),
                width = chargeMoveExecutionWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("charge_move_execution_h", (1940f - 500f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 5f / 1080f,
                y = 500f / 2400f,
                width = (1075f - 5f) / 1080f,
                height = (1940f - 500f) / 2400f
            )
        }

        val trainerChargeMoveControlsWidth = prefs.getFloat("trainer_charge_move_controls_w", 0f)
        val trainerChargeMoveControlsRegion = if (trainerChargeMoveControlsWidth > 0f && trainerChargeMoveControlsWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("trainer_charge_move_controls_x", 100f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("trainer_charge_move_controls_y", 1940f / 2400f).coerceIn(0f, 1f),
                width = trainerChargeMoveControlsWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("trainer_charge_move_controls_h", (2245f - 1940f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 100f / 1080f,
                y = 1940f / 2400f,
                width = (980f - 100f) / 1080f,
                height = (2245f - 1940f) / 2400f
            )
        }

        val trainerInactivePokemonWidth = prefs.getFloat("trainer_inactive_pokemon_w", 0f)
        val trainerInactivePokemonRegion = if (trainerInactivePokemonWidth > 0f && trainerInactivePokemonWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("trainer_inactive_pokemon_x", 890f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("trainer_inactive_pokemon_y", 1370f / 2400f).coerceIn(0f, 1f),
                width = trainerInactivePokemonWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("trainer_inactive_pokemon_h", (1750f - 1370f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 890f / 1080f,
                y = 1370f / 2400f,
                width = (1050f - 890f) / 1080f,
                height = (1750f - 1370f) / 2400f
            )
        }

        val battlePartyTabsWidth = prefs.getFloat("battle_party_tabs_w", 0f)
        val battlePartyTabsRegion = if (battlePartyTabsWidth > 0f && battlePartyTabsWidth <= 1f) {
            AnchorRegion(
                x = prefs.getFloat("battle_party_tabs_x", 0f).coerceIn(0f, 1f),
                y = prefs.getFloat("battle_party_tabs_y", 100f / 2400f).coerceIn(0f, 1f),
                width = battlePartyTabsWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("battle_party_tabs_h", 150f / 2400f).coerceIn(0.01f, 1f)
            )
        } else BattleCalibration().battlePartyTabsRegion

        val outOfBattleMenuWidth = prefs.getFloat("out_of_battle_menu_w", 0f)
        val outOfBattleMenuRegion = if (outOfBattleMenuWidth > 0f && outOfBattleMenuWidth <= 1f) {
            AnchorRegion(
                x = prefs.getFloat("out_of_battle_menu_x", 645f / 1080f).coerceIn(0f, 1f),
                y = prefs.getFloat("out_of_battle_menu_y", 350f / 2400f).coerceIn(0f, 1f),
                width = outOfBattleMenuWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("out_of_battle_menu_h", (550f - 350f) / 2400f).coerceIn(0.01f, 1f)
            )
        } else BattleCalibration().outOfBattleMenuRegion

        val matchOutcomeWidth = prefs.getFloat("match_outcome_w", 0f)
        val matchOutcomeRegion = if (matchOutcomeWidth > 0f && matchOutcomeWidth <= 1.0f) {
            AnchorRegion(
                x = prefs.getFloat("match_outcome_x", 0.2f).coerceIn(0f, 1f),
                y = prefs.getFloat("match_outcome_y", 0.4f).coerceIn(0f, 1f),
                width = matchOutcomeWidth.coerceIn(0.01f, 1f),
                height = prefs.getFloat("match_outcome_h", 0.2f).coerceIn(0.01f, 1f)
            )
        } else {
            AnchorRegion(
                x = 0.2f,
                y = 0.4f,
                width = 0.6f,
                height = 0.2f
            )
        }

        fun loadExtraRegion(key: String, fallback: AnchorRegion) = AnchorRegion(
            x = prefs.getFloat("${key}_x", fallback.x),
            y = prefs.getFloat("${key}_y", fallback.y),
            width = prefs.getFloat("${key}_w", fallback.width),
            height = prefs.getFloat("${key}_h", fallback.height)
        )
        return BattleCalibration(
            enemyNameRegion = enemyRegion,
            hpBarRegion = hpRegion,
            teamIconsRegion = teamRegion,
            moveBannerRegion = moveRegion,
            countdownRegion = countdownRegion,
            vsScreenRegion = vsScreenRegion,
            youWinRegion = youWinRegion,
            goodEffortRegion = goodEffortRegion,
            opponentShieldsRegion = opponentShieldsRegion,
            playerShieldsRegion = playerShieldsRegion,
            playerTeamInfoRegion = playerTeamInfoRegion,
            announcementRegion = announcementRegion,
            opponentTeamInfoRegion = opponentTeamInfoRegion,
            playerSpeciesNameRegion = playerSpeciesNameRegion,
            opponentSpeciesNameRegion = opponentSpeciesNameRegion,
            playerPokeBallsRegion = playerPokeBallsRegion,
            opponentPokeBallsRegion = opponentPokeBallsRegion,
            trainerActiveTypeRegion = trainerActiveTypeRegion,
            opponentActiveTypeRegion = opponentActiveTypeRegion,
            trainerHpRegion = trainerHpRegion,
            opponentHpRegion = opponentHpRegion,
            chargeMoveExecutionRegion = chargeMoveExecutionRegion,
            qteProgressTextRegion = loadExtraRegion("qte_progress_text", BattleCalibration().qteProgressTextRegion).let {
                // Upgrade only the exact earlier factory grade box. Current saves,
                // including a deliberate box at the historical coordinates, win.
                if (prefs.getInt(CALIBRATION_PROFILE_VERSION, 0) < 2)
                    BattleCalibration.widenPreviousQteProgressDefault(it) else it
            },
            qteTypeIconsRegion = loadExtraRegion("qte_type_icons", BattleCalibration().qteTypeIconsRegion),
            qteGlyphRegions = QteGlyphCrop.entries.mapNotNull { crop ->
                val region = loadExtraRegion(crop.storageKey, crop.defaultRegion)
                region.takeIf { it != crop.defaultRegion }?.let { crop to it }
            }.toMap(),
            exitIconRegion = loadExtraRegion("exit_icon", BattleCalibration().exitIconRegion),
            trainerChargeMoveControlsRegion = trainerChargeMoveControlsRegion,
            pointerCoordinatesRegion = loadExtraRegion("pointer_coordinates", BattleCalibration().pointerCoordinatesRegion),
            decisionTimerRegion = loadExtraRegion("decision_timer", BattleCalibration().decisionTimerRegion),
            playerChargeMoveNameLeftRegion = loadExtraRegion("player_charge_move_name_left", BattleCalibration().playerChargeMoveNameLeftRegion),
            playerChargeMoveEffectivenessLeftRegion = loadExtraRegion("player_charge_move_effectiveness_left", BattleCalibration().playerChargeMoveEffectivenessLeftRegion),
            playerChargeMoveNameRightRegion = loadExtraRegion("player_charge_move_name_right", BattleCalibration().playerChargeMoveNameRightRegion),
            playerChargeMoveEffectivenessRightRegion = loadExtraRegion("player_charge_move_effectiveness_right", BattleCalibration().playerChargeMoveEffectivenessRightRegion),
            trainerInactivePokemonRegion = trainerInactivePokemonRegion,
            battlePartyTabsRegion = battlePartyTabsRegion,
            outOfBattleMenuRegion = outOfBattleMenuRegion,
            matchOutcomeRegion = matchOutcomeRegion,
            rocketVictorySummaryRegion = loadExtraRegion("rocket_victory_summary", BattleCalibration().rocketVictorySummaryRegion),
            battleHudRegion = BattleCalibration.updateBattleHudDefault(
                loadExtraRegion("battle_hud", BattleCalibration.DEFAULT_BATTLE_HUD_REGION)),
            opponentTrainerHandRegion = loadExtraRegion("opponent_trainer_hand", BattleCalibration().opponentTrainerHandRegion),
            chargedImpactHpRegion = loadExtraRegion("charged_impact_hp", BattleCalibration().chargedImpactHpRegion),
            forcedReplacementMessageRegion = loadExtraRegion("forced_replacement_message", BattleCalibration().forcedReplacementMessageRegion),
            playerTerminalVisualRegion = loadExtraRegion("player_terminal_visual", BattleCalibration().playerTerminalVisualRegion),
            playerAppearanceRegion = loadExtraRegion("player_appearance", BattleCalibration().playerAppearanceRegion),
            appearanceColorReferenceRegion = loadExtraRegion("appearance_color_reference", BattleCalibration().appearanceColorReferenceRegion),
            appearanceBackgroundRegion = loadExtraRegion("appearance_background", BattleCalibration().appearanceBackgroundRegion),
            opponentTerminalVisualRegion = loadExtraRegion("opponent_terminal_visual", BattleCalibration().opponentTerminalVisualRegion)
        )
    }
}
