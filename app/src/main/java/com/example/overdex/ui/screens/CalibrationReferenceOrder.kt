package com.example.overdex.ui.screens

import com.example.overdex.data.CalibrationScreenshotLibrary
import com.example.overdex.ui.components.CalibrationRegion
import com.example.overdex.ui.components.CalibrationRegion.*

/** Shared order for the Draggy Box rail and bundled references. */
internal val matchCalibrationRegions = listOf(
    CalibrationRegion.COUNTDOWN,
    CalibrationRegion.TEAM_SELECT_LEAGUE_BADGE,
    CalibrationRegion.TEAM_SELECT_LEAGUE_TEXT,
    CalibrationRegion.TEAM_SELECT_RESTRICTIONS,
    CalibrationRegion.TEAM_SELECT_USE_THIS_PARTY,
    CalibrationRegion.TEAM_SELECT_ROSTER_1,
    CalibrationRegion.TEAM_SELECT_ROSTER_2,
    CalibrationRegion.TEAM_SELECT_ROSTER_3,
    CalibrationRegion.TEAM_SELECT_ROSTER_NAME_1,
    CalibrationRegion.TEAM_SELECT_ROSTER_NAME_2,
    CalibrationRegion.TEAM_SELECT_ROSTER_NAME_3,
    CalibrationRegion.VS_SCREEN,
    CalibrationRegion.ANNOUNCEMENT,
    CalibrationRegion.TRAINER_TEAM_INFO,
    CalibrationRegion.OPPONENT_TEAM_INFO,
    CalibrationRegion.PLAYER_SPECIES_NAME,
    CalibrationRegion.OPPONENT_SPECIES_NAME,
    CalibrationRegion.PLAYER_SHIELDS,
    CalibrationRegion.OPPONENT_SHIELDS,
    CalibrationRegion.PLAYER_POKE_BALLS,
    CalibrationRegion.OPPONENT_POKE_BALLS,
    CalibrationRegion.TRAINER_ACTIVE_TYPE,
    CalibrationRegion.OPPONENT_ACTIVE_TYPE,
    CalibrationRegion.TRAINER_HP,
    CalibrationRegion.OPPONENT_HP,
    CalibrationRegion.CHARGE_MOVE_EXECUTION,
    CalibrationRegion.QTE_PROGRESS_TEXT,
    CalibrationRegion.QTE_TYPE_ICONS,
    CalibrationRegion.QTE_GLYPH_LEFT,
    CalibrationRegion.QTE_GLYPH_MIDDLE,
    CalibrationRegion.QTE_GLYPH_RIGHT,
    CalibrationRegion.QTE_GLYPH_LOW_CENTER,
    CalibrationRegion.EXIT_ICON,
    CalibrationRegion.TRAINER_CHARGE_MOVE_CONTROLS,
    CalibrationRegion.POINTER_COORDINATES,
    CalibrationRegion.DECISION_TIMER,
    CalibrationRegion.PLAYER_CHARGE_MOVE_NAME_LEFT,
    CalibrationRegion.PLAYER_CHARGE_MOVE_EFFECTIVENESS_LEFT,
    CalibrationRegion.PLAYER_CHARGE_MOVE_NAME_RIGHT,
    CalibrationRegion.PLAYER_CHARGE_MOVE_EFFECTIVENESS_RIGHT,

    CalibrationRegion.TRAINER_INACTIVE_POKEMON,
    CalibrationRegion.MATCH_OUTCOME,
    CalibrationRegion.ROCKET_VICTORY_SUMMARY,
    CalibrationRegion.BATTLE_HUD,
    CalibrationRegion.OPPONENT_TRAINER_HAND,
    CalibrationRegion.CHARGED_IMPACT_HP,
    CalibrationRegion.FORCED_REPLACEMENT_MESSAGE,
    CalibrationRegion.PLAYER_TERMINAL_VISUAL,
    CalibrationRegion.OPPONENT_TERMINAL_VISUAL,
    CalibrationRegion.PLAYER_APPEARANCE,
    CalibrationRegion.APPEARANCE_COLOR_REFERENCE,
    CalibrationRegion.APPEARANCE_BACKGROUND
)

/** Keep personal captures in their original order; group bundled scenes by their first matching box. */
internal fun orderCalibrationReferences(samples: List<CalibrationSample>): List<CalibrationSample> {
    val (tagged, other) = samples.partition { it.tags.isNotEmpty() }
    return other + tagged.sortedBy { sample ->
        matchCalibrationRegions.indexOfFirst { region ->
            calibrationSceneTags(region).any(sample.tags::contains)
        }.takeIf { it >= 0 } ?: Int.MAX_VALUE
    }
}

/** Catalogue scene tags rank suggestions only. Existing geometry checks still govern edits. */
internal fun calibrationSuggestions(
    samples: List<CalibrationSample>,
    crop: CalibrationRegion,
    deviceModel: String,
    screenWidth: Int,
    screenHeight: Int,
): List<CalibrationSample> {
    val tags = calibrationSceneTags(crop)
    val phone = deviceModel.filter(Char::isLetterOrDigit)
    return samples.filter { sample ->
        val reference = sample.reference
        CalibrationScreenshotLibrary.matchesScreen(reference, screenWidth, screenHeight) &&
            (reference.deviceLabel == null || reference.deviceLabel.filter(Char::isLetterOrDigit).equals(phone, ignoreCase = true)) &&
            sample.tags.any(tags::contains)
    }.sortedBy { it.reference.deviceLabel == null }
}

private fun calibrationSceneTags(crop: CalibrationRegion): Set<String> = when (crop) {
    COUNTDOWN -> setOf("countdown_overlay", "countdown", "go")
    TEAM_SELECT_LEAGUE_BADGE, TEAM_SELECT_LEAGUE_TEXT, TEAM_SELECT_RESTRICTIONS,
    TEAM_SELECT_USE_THIS_PARTY, TEAM_SELECT_ROSTER_1, TEAM_SELECT_ROSTER_2, TEAM_SELECT_ROSTER_3,
    TEAM_SELECT_ROSTER_NAME_1, TEAM_SELECT_ROSTER_NAME_2, TEAM_SELECT_ROSTER_NAME_3 -> setOf("team_select")
    VS_SCREEN -> setOf("versus")
    ANNOUNCEMENT -> setOf("announcement", "charge_announcement", "get_ready", "shield_choice", "opponent_entry")
    TRAINER_TEAM_INFO, OPPONENT_TEAM_INFO, PLAYER_SPECIES_NAME, OPPONENT_SPECIES_NAME,
    TRAINER_ACTIVE_TYPE, OPPONENT_ACTIVE_TYPE, PLAYER_SHIELDS, OPPONENT_SHIELDS,
    PLAYER_POKE_BALLS, OPPONENT_POKE_BALLS -> setOf("team_badges", "resources")
    TRAINER_HP, OPPONENT_HP -> setOf("ordinary_hp", "hp", "fast_play", "low_hp")
    CHARGE_MOVE_EXECUTION -> setOf("shield_choice", "charge_announcement", "get_ready")
    QTE_PROGRESS_TEXT -> setOf("qte_progress")
    QTE_TYPE_ICONS, QTE_GLYPH_LEFT, QTE_GLYPH_MIDDLE, QTE_GLYPH_RIGHT, QTE_GLYPH_LOW_CENTER ->
        setOf("qte_type_icons", "poison_qte")
    EXIT_ICON -> setOf("exit_control", "fast_play")
    TRAINER_CHARGE_MOVE_CONTROLS, PLAYER_CHARGE_MOVE_NAME_LEFT, PLAYER_CHARGE_MOVE_NAME_RIGHT,
    PLAYER_CHARGE_MOVE_EFFECTIVENESS_LEFT, PLAYER_CHARGE_MOVE_EFFECTIVENESS_RIGHT ->
        setOf("charged_controls", "two_charged_moves")
    POINTER_COORDINATES -> setOf("pointer_coordinates")
    DECISION_TIMER -> setOf("decision_timer")
    TRAINER_INACTIVE_POKEMON -> setOf("inactive_cards", "forced_replacement")
    MATCH_OUTCOME -> setOf("result")
    ROCKET_VICTORY_SUMMARY -> setOf("rocket_victory_summary")
    BATTLE_HUD -> setOf("team_badges", "exit_control")
    OPPONENT_TRAINER_HAND -> setOf("trainer_arm", "trainer_throw", "opponent_entry")
    CHARGED_IMPACT_HP -> setOf("charged_impact_hp", "charge_damage")
    FORCED_REPLACEMENT_MESSAGE -> setOf("forced_replacement")
    PLAYER_TERMINAL_VISUAL -> setOf("player_faint", "forced_replacement")
    OPPONENT_TERMINAL_VISUAL -> setOf("faint", "faint_animation", "recall_particles")
    PLAYER_APPEARANCE -> setOf("player_entry", "fast_play")
    APPEARANCE_COLOR_REFERENCE -> setOf("go", "fast_play")
    APPEARANCE_BACKGROUND -> setOf("empty_landscape")
    else -> emptySet()
}
