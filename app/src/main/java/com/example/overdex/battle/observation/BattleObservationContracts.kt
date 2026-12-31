package com.example.overdex.battle.observation

import android.graphics.Bitmap
import com.example.overdex.battle.custody.CountdownGlyphWitnessed
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.ActivePokemonTypesWitnessed
import com.example.overdex.battle.custody.ActiveHpBarMeasured
import com.example.overdex.battle.custody.ActiveHpBarMotionCadenceMeasured
import com.example.overdex.battle.custody.PlayerChargeMoveEnergyFillIncreased
import com.example.overdex.battle.custody.PlayerChargeMoveEnergyFillCadenceMeasured
import com.example.overdex.battle.custody.ActiveHpBarBorderCadenceMeasured
import com.example.overdex.battle.custody.HpBarBorderPulse
import com.example.overdex.battle.custody.ActiveHpBarDamageTickMeasured
import com.example.overdex.battle.custody.FastMoveRecipientVisualArtifactMeasured
import com.example.overdex.battle.custody.FastMoveRecipientVisualCadenceMeasured
import com.example.overdex.battle.custody.SupportingMatchStart
import com.example.overdex.battle.custody.TestimonyPayload
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.VsScreenWitnessed
import com.example.overdex.battle.custody.GetReadyWitnessed
import com.example.overdex.battle.custody.ChargeMoveUsedAnnounced
import com.example.overdex.battle.custody.PlayerBenchHpMeasured
import com.example.overdex.battle.custody.PlayerInactiveSpeciesSpriteFingerprintMeasured
import com.example.overdex.data.BattleCalibration
import com.example.overdex.model.AnchorRegion
import com.example.overdex.model.observation.CapturedVisualFrame
import kotlin.reflect.KClass

/** Geographic territories in the published battle frame. */
enum class BattleRegionId {
    ANNOUNCEMENT,
    PLAYER_TEAM_INFO,
    PLAYER_SPECIES_NAME,
    OPPONENT_TEAM_INFO,
    PLAYER_ACTIVE_TYPE,
    OPPONENT_ACTIVE_TYPE,
    PLAYER_HP,
    OPPONENT_HP,
    CHARGE_MOVE_EXECUTION,
    QTE_PROGRESS_TEXT,
    QTE_TYPE_ICONS,
    EXIT_ICON,
    PLAYER_CHARGE_MOVE_CONTROLS,
    POINTER_COORDINATES,
    DECISION_TIMER,
    PLAYER_CHARGE_MOVE_NAME_LEFT,
    PLAYER_CHARGE_MOVE_NAME_RIGHT,
    PLAYER_CHARGE_MOVE_NAME_CENTER,
    PLAYER_CHARGE_MOVE_EFFECTIVENESS_LEFT,
    PLAYER_CHARGE_MOVE_EFFECTIVENESS_RIGHT,
    PLAYER_CHARGE_MOVE_EFFECTIVENESS_CENTER,
    PLAYER_INACTIVE_POKEMON,
    COUNTDOWN,
    VS_SCREEN,
    MATCH_OUTCOME,
    ROCKET_VICTORY_SUMMARY,
    OUT_OF_BATTLE_MENU,
    BATTLE_PARTY_TABS,
    OPPONENT_SPECIES_NAME,
    PLAYER_POKE_BALLS,
    OPPONENT_POKE_BALLS,
    PLAYER_SHIELDS,
    OPPONENT_SHIELDS,
    OPPONENT_TRAINER_HAND,
    CHARGED_IMPACT_HP,
    FORCED_REPLACEMENT_MESSAGE,
    PLAYER_TERMINAL_VISUAL,
    OPPONENT_TERMINAL_VISUAL,
    PLAYER_APPEARANCE,
    APPEARANCE_COLOR_REFERENCE,
    APPEARANCE_BACKGROUND;

    fun regionIn(calibration: BattleCalibration): AnchorRegion = when (this) {
        ANNOUNCEMENT -> calibration.announcementRegion
        PLAYER_TEAM_INFO -> calibration.playerTeamInfoRegion
        PLAYER_SPECIES_NAME -> calibration.playerSpeciesNameRegion
        OPPONENT_TEAM_INFO -> calibration.opponentTeamInfoRegion
        PLAYER_ACTIVE_TYPE -> calibration.trainerActiveTypeRegion
        OPPONENT_ACTIVE_TYPE -> calibration.opponentActiveTypeRegion
        PLAYER_HP -> calibration.trainerHpRegion
        OPPONENT_HP -> calibration.opponentHpRegion
        CHARGE_MOVE_EXECUTION -> calibration.chargeMoveExecutionRegion
        QTE_PROGRESS_TEXT -> calibration.qteProgressTextRegion
        QTE_TYPE_ICONS -> calibration.qteTypeIconsRegion
        EXIT_ICON -> calibration.exitIconRegion
        PLAYER_CHARGE_MOVE_CONTROLS -> calibration.trainerChargeMoveControlsRegion
        POINTER_COORDINATES -> calibration.pointerCoordinatesRegion
        DECISION_TIMER -> calibration.decisionTimerRegion
        PLAYER_CHARGE_MOVE_NAME_LEFT -> calibration.playerChargeMoveNameLeftRegion
        PLAYER_CHARGE_MOVE_EFFECTIVENESS_LEFT -> calibration.playerChargeMoveEffectivenessLeftRegion
        PLAYER_CHARGE_MOVE_NAME_RIGHT -> calibration.playerChargeMoveNameRightRegion
        PLAYER_CHARGE_MOVE_NAME_CENTER -> PlayerChargeControlLayout.centeredRegion(
            calibration.playerChargeMoveNameLeftRegion, calibration.playerChargeMoveNameRightRegion)
        PLAYER_CHARGE_MOVE_EFFECTIVENESS_RIGHT -> calibration.playerChargeMoveEffectivenessRightRegion
        PLAYER_CHARGE_MOVE_EFFECTIVENESS_CENTER -> PlayerChargeControlLayout.centeredRegion(
            calibration.playerChargeMoveEffectivenessLeftRegion, calibration.playerChargeMoveEffectivenessRightRegion)
        PLAYER_INACTIVE_POKEMON -> calibration.trainerInactivePokemonRegion
        COUNTDOWN -> calibration.countdownRegion
        VS_SCREEN -> calibration.vsScreenRegion
        MATCH_OUTCOME -> calibration.matchOutcomeRegion
        ROCKET_VICTORY_SUMMARY -> calibration.rocketVictorySummaryRegion
        OUT_OF_BATTLE_MENU -> calibration.outOfBattleMenuRegion
        BATTLE_PARTY_TABS -> calibration.battlePartyTabsRegion
        OPPONENT_SPECIES_NAME -> calibration.opponentSpeciesNameRegion
        PLAYER_POKE_BALLS -> calibration.playerPokeBallsRegion
        OPPONENT_POKE_BALLS -> calibration.opponentPokeBallsRegion
        PLAYER_SHIELDS -> calibration.playerShieldsRegion
        OPPONENT_SHIELDS -> calibration.opponentShieldsRegion
        OPPONENT_TRAINER_HAND -> calibration.opponentTrainerHandRegion
        CHARGED_IMPACT_HP -> calibration.chargedImpactHpRegion
        FORCED_REPLACEMENT_MESSAGE -> calibration.forcedReplacementMessageRegion
        PLAYER_TERMINAL_VISUAL -> calibration.playerTerminalVisualRegion
        PLAYER_APPEARANCE -> calibration.playerAppearanceRegion
        APPEARANCE_COLOR_REFERENCE -> calibration.appearanceColorReferenceRegion
        APPEARANCE_BACKGROUND -> calibration.appearanceBackgroundRegion
        OPPONENT_TERMINAL_VISUAL -> calibration.opponentTerminalVisualRegion
    }
}

/**
 * A crop has an observation purpose and a geographic source. It is not itself
 * a region and does not claim an interpreted battle event.
 */
data class BattleCropContract(
    val cropName: String,
    val region: BattleRegionId,
    val minimumSize: Int = 1,
    val areaInRegion: CropAreaInRegion = CropAreaInRegion()
) {
    internal fun measuredRegion(calibration: BattleCalibration, frame: CapturedVisualFrame): AnchorRegion =
        measurementArea(TeamBadgeCropLocator.locate(region, calibration, frame))

    internal fun measurementArea(located: AnchorRegion): AnchorRegion {
        // Ready buttons grow and push their names down. Retain a bounded lower
        // margin in the reading, with its actual geometry in crop provenance.
        // Saved coordinates and the calibration preview are never rewritten.
        return if (region == BattleRegionId.PLAYER_CHARGE_MOVE_NAME_LEFT ||
            region == BattleRegionId.PLAYER_CHARGE_MOVE_NAME_RIGHT ||
            region == BattleRegionId.PLAYER_CHARGE_MOVE_NAME_CENTER) {
            located.copy(height = minOf(1f - located.y, located.height + minOf(located.height, 65f / 2400f)))
        } else located
    }

    /** An unverified resource row is unavailable, not a crop of the sky or our HUD. */
    internal fun observableRegion(calibration: BattleCalibration, frame: CapturedVisualFrame): AnchorRegion? =
        if (TeamBadgeCropLocator.isResourceRegion(region))
            TeamBadgeCropLocator.verifiedRegion(region, calibration, frame)?.let(::measurementArea)
        else measuredRegion(calibration, frame)

    internal fun bounds(calibration: BattleCalibration, frame: CapturedVisualFrame): BattleCropBounds? =
        observableRegion(calibration, frame)?.let {
            BattleCropResolver.resolveBounds(it, frame.bitmap.width, frame.bitmap.height, minimumSize, areaInRegion)
        }

    /** Retained badge pixels belong to our presentation, not a live game observation. */
    fun resolve(calibration: BattleCalibration, frame: CapturedVisualFrame): ResolvedBattleCrop? {
        val measuredRegion = observableRegion(calibration, frame) ?: return null
        if (!frame.canObserve(measuredRegion)) return null
        return BattleCropResolver.resolve(cropName, measuredRegion, frame, minimumSize, areaInRegion)
    }

    fun resolve(calibration: BattleCalibration, source: Bitmap): ResolvedBattleCrop? =
        BattleCropResolver.resolve(cropName, region.regionIn(calibration), source, minimumSize, areaInRegion)

    fun resolveRect(calibration: BattleCalibration, sourceWidth: Int, sourceHeight: Int) =
        BattleCropResolver.resolveRect(region.regionIn(calibration), sourceWidth, sourceHeight, minimumSize, areaInRegion)
}

/** Established crop purposes. Additional phenomena belong here only after measurement is defined. */
object BattleCropContracts {
    val playerActiveTypeIcons = BattleCropContract(
        "PlayerActiveTypeIconsCrop", BattleRegionId.PLAYER_ACTIVE_TYPE, minimumSize = 24
    )
    val opponentActiveTypeIcons = BattleCropContract(
        "OpponentActiveTypeIconsCrop", BattleRegionId.OPPONENT_ACTIVE_TYPE, minimumSize = 24
    )
    val playerActiveSpeciesText = BattleCropContract(
        "PlayerActiveSpeciesTextCrop",
        BattleRegionId.PLAYER_SPECIES_NAME,
        // The capture service publishes at 62.5% scale, so the measured badge
        // strip can be 30 px high. OCR pads and enlarges it before recognition.
        minimumSize = 16
    )
    val opponentActiveSpeciesText = BattleCropContract(
        "OpponentActiveSpeciesTextCrop", BattleRegionId.OPPONENT_SPECIES_NAME, minimumSize = 16
    )
    val playerPokeBalls = BattleCropContract(
        "PlayerPokeBallsCrop", BattleRegionId.PLAYER_POKE_BALLS, minimumSize = 16
    )
    val opponentPokeBalls = BattleCropContract(
        "OpponentPokeBallsCrop", BattleRegionId.OPPONENT_POKE_BALLS, minimumSize = 16
    )
    val playerShields = BattleCropContract(
        "PlayerShieldsCrop", BattleRegionId.PLAYER_SHIELDS, minimumSize = 16
    )
    val opponentShields = BattleCropContract(
        "OpponentShieldsCrop", BattleRegionId.OPPONENT_SHIELDS, minimumSize = 16
    )
    val countdownGlyph = BattleCropContract("CountdownGlyphCrop", BattleRegionId.COUNTDOWN, minimumSize = 32)
    val vsScreen = BattleCropContract("VsScreenCrop", BattleRegionId.VS_SCREEN, minimumSize = 32)
    val trainerInactiveTimerOverlayClearance = BattleCropContract(
        "TrainerInactiveTimerOverlayClearanceCrop", BattleRegionId.PLAYER_INACTIVE_POKEMON
    )
    // The inactive-card territory is bisected horizontally. Upper and lower
    // witnesses receive separate artifacts and never inspect the other card.
    val playerInactiveSpritePair = BattleCropContract(
        "PlayerInactiveSpritePairCrop", BattleRegionId.PLAYER_INACTIVE_POKEMON
    )
    val playerInactiveUpperSpeciesSprite = BattleCropContract(
        "PlayerInactiveUpperSpeciesSpriteCrop", BattleRegionId.PLAYER_INACTIVE_POKEMON,
        areaInRegion = CropAreaInRegion(y = 0f, height = 0.5f)
    )
    val playerInactiveLowerSpeciesSprite = BattleCropContract(
        "PlayerInactiveLowerSpeciesSpriteCrop", BattleRegionId.PLAYER_INACTIVE_POKEMON,
        areaInRegion = CropAreaInRegion(y = 0.5f, height = 0.5f)
    )
    val playerInactiveUpperHpBar = BattleCropContract(
        "PlayerInactiveUpperHpBarCrop", BattleRegionId.PLAYER_INACTIVE_POKEMON,
        areaInRegion = CropAreaInRegion(y = 0f, height = 0.5f)
    )
    val playerInactiveLowerHpBar = BattleCropContract(
        "PlayerInactiveLowerHpBarCrop", BattleRegionId.PLAYER_INACTIVE_POKEMON,
        areaInRegion = CropAreaInRegion(y = 0.5f, height = 0.5f)
    )
    val inactiveMatchStartTimer = BattleCropContract(
        "InactiveMatchStartTimerCrop", BattleRegionId.PLAYER_INACTIVE_POKEMON
    )
    val switchLockoutTimer = BattleCropContract(
        "SwitchLockoutTimerCrop", BattleRegionId.PLAYER_INACTIVE_POKEMON
    )
    val opponentHpEvidence = BattleCropContract("OpponentHpEvidenceCrop", BattleRegionId.OPPONENT_HP)
    val playerHpEvidence = BattleCropContract("PlayerHpEvidenceCrop", BattleRegionId.PLAYER_HP)
    val playerTeamStatus = BattleCropContract("PlayerTeamStatusCrop", BattleRegionId.PLAYER_TEAM_INFO)
    val opponentTeamStatus = BattleCropContract("OpponentTeamStatusCrop", BattleRegionId.OPPONENT_TEAM_INFO)
    val chargeMoveExecution = BattleCropContract("ChargeMoveExecutionCrop", BattleRegionId.CHARGE_MOVE_EXECUTION)
    val qteProgressText = BattleCropContract("QteProgressTextCrop", BattleRegionId.QTE_PROGRESS_TEXT)
    // Raw calibration samples; moving glyph classification requires measured examples.
    val qteTypeIcons = BattleCropContract("QteTypeIconsCrop", BattleRegionId.QTE_TYPE_ICONS)
    val exitIcon = BattleCropContract("ExitIconCrop", BattleRegionId.EXIT_ICON)
    val playerChargeMoveControls = BattleCropContract("PlayerChargeMoveControlsCrop", BattleRegionId.PLAYER_CHARGE_MOVE_CONTROLS)
    val pointerCoordinates = BattleCropContract("PointerCoordinatesCrop", BattleRegionId.POINTER_COORDINATES)
    val decisionTimer = BattleCropContract("DecisionTimerCrop", BattleRegionId.DECISION_TIMER, minimumSize = 16)
    val playerChargeMoveNameLeft = BattleCropContract("PlayerChargeMoveNameLeftCrop", BattleRegionId.PLAYER_CHARGE_MOVE_NAME_LEFT)
    val playerChargeMoveEffectivenessLeft = BattleCropContract("PlayerChargeMoveEffectivenessLeftCrop", BattleRegionId.PLAYER_CHARGE_MOVE_EFFECTIVENESS_LEFT)
    val playerChargeMoveNameRight = BattleCropContract("PlayerChargeMoveNameRightCrop", BattleRegionId.PLAYER_CHARGE_MOVE_NAME_RIGHT)
    val playerChargeMoveEffectivenessRight = BattleCropContract("PlayerChargeMoveEffectivenessRightCrop", BattleRegionId.PLAYER_CHARGE_MOVE_EFFECTIVENESS_RIGHT)
    val playerChargeMoveNameCenter = BattleCropContract("PlayerChargeMoveNameCenterCrop", BattleRegionId.PLAYER_CHARGE_MOVE_NAME_CENTER)
    val playerChargeMoveEffectivenessCenter = BattleCropContract("PlayerChargeMoveEffectivenessCenterCrop", BattleRegionId.PLAYER_CHARGE_MOVE_EFFECTIVENESS_CENTER)
    val announcement = BattleCropContract("AnnouncementCrop", BattleRegionId.ANNOUNCEMENT, minimumSize = 32)
    val matchOutcome = BattleCropContract("MatchOutcomeCrop", BattleRegionId.MATCH_OUTCOME, minimumSize = 32)
    val rocketVictorySummary = BattleCropContract("RocketVictorySummaryCrop", BattleRegionId.ROCKET_VICTORY_SUMMARY, minimumSize = 32)
    val outOfBattleMenu = BattleCropContract("OutOfBattleMenuCrop", BattleRegionId.OUT_OF_BATTLE_MENU, minimumSize = 32)
    val battlePartyTabs = BattleCropContract("BattlePartyTabsCrop", BattleRegionId.BATTLE_PARTY_TABS, minimumSize = 32)
    // Experimental raw pixels only: hand movement is not a witnessed recall or send-out.
    val opponentTrainerHand = BattleCropContract("OpponentTrainerHandCrop", BattleRegionId.OPPONENT_TRAINER_HAND)
    val chargedImpactHp = BattleCropContract("ChargedImpactHpCrop", BattleRegionId.CHARGED_IMPACT_HP)
    val forcedReplacementMessage = BattleCropContract("ForcedReplacementMessageCrop", BattleRegionId.FORCED_REPLACEMENT_MESSAGE, minimumSize = 24)
    val playerAppearance = BattleCropContract("PlayerAppearanceCrop", BattleRegionId.PLAYER_APPEARANCE)
    val appearanceColorReference = BattleCropContract("AppearanceColorReferenceCrop", BattleRegionId.APPEARANCE_COLOR_REFERENCE)
    val appearanceBackground = BattleCropContract("AppearanceBackgroundCrop", BattleRegionId.APPEARANCE_BACKGROUND)
    val playerTerminalVisual = BattleCropContract("PlayerTerminalVisualCrop", BattleRegionId.PLAYER_TERMINAL_VISUAL)
    val opponentTerminalVisual = BattleCropContract("OpponentTerminalVisualCrop", BattleRegionId.OPPONENT_TERMINAL_VISUAL)
}

/** A Witness produces exactly one kind of testimony. */
data class BattleWitnessContract<T : TestimonyPayload>(
    val witnessId: String,
    val crop: BattleCropContract,
    val testimonyType: KClass<T>
)

object BattleWitnessContracts {
    val forcedReplacementMessageCapture = BattleWitnessContract(
        witnessId = "FORCED_REPLACEMENT_MESSAGE_CAPTURE", crop = BattleCropContracts.forcedReplacementMessage,
        testimonyType = CropCaptured::class
    )
    val playerTerminalVisualCapture = BattleWitnessContract(
        witnessId = "PLAYER_TERMINAL_VISUAL_CAPTURE", crop = BattleCropContracts.playerTerminalVisual,
        testimonyType = CropCaptured::class
    )
    val opponentTerminalVisualCapture = BattleWitnessContract(
        witnessId = "OPPONENT_TERMINAL_VISUAL_CAPTURE", crop = BattleCropContracts.opponentTerminalVisual,
        testimonyType = CropCaptured::class
    )
    val chargedImpactHpCapture = BattleWitnessContract(
        witnessId = "CHARGED_IMPACT_HP_CAPTURE", crop = BattleCropContracts.chargedImpactHp,
        testimonyType = CropCaptured::class
    )
    val opponentTrainerHandCapture = BattleWitnessContract(
        witnessId = "OPPONENT_TRAINER_HAND_CAPTURE", crop = BattleCropContracts.opponentTrainerHand,
        testimonyType = CropCaptured::class
    )
    val qteTypeIconsCapture = BattleWitnessContract(
        witnessId = "QTE_TYPE_ICONS_CAPTURE", crop = BattleCropContracts.qteTypeIcons,
        testimonyType = CropCaptured::class
    )
    val decisionTimerCapture = BattleWitnessContract(
        witnessId = "DECISION_TIMER_CAPTURE", crop = BattleCropContracts.decisionTimer,
        testimonyType = CropCaptured::class
    )
    val playerActiveTypeIconsCapture = BattleWitnessContract(
        witnessId = "PLAYER_ACTIVE_TYPE_ICONS_CAPTURE",
        crop = BattleCropContracts.playerActiveTypeIcons,
        testimonyType = CropCaptured::class
    )
    val opponentActiveTypeIconsCapture = BattleWitnessContract(
        witnessId = "OPPONENT_ACTIVE_TYPE_ICONS_CAPTURE",
        crop = BattleCropContracts.opponentActiveTypeIcons,
        testimonyType = CropCaptured::class
    )
    val playerActiveTypeIcons = BattleWitnessContract(
        witnessId = "PLAYER_ACTIVE_TYPE_ICONS_WITNESS",
        crop = BattleCropContracts.playerActiveTypeIcons,
        testimonyType = ActivePokemonTypesWitnessed::class
    )
    val opponentActiveTypeIcons = BattleWitnessContract(
        witnessId = "OPPONENT_ACTIVE_TYPE_ICONS_WITNESS",
        crop = BattleCropContracts.opponentActiveTypeIcons,
        testimonyType = ActivePokemonTypesWitnessed::class
    )
    val playerActiveSpeciesTextCapture = BattleWitnessContract(
        witnessId = "PLAYER_ACTIVE_SPECIES_TEXT_CAPTURE",
        crop = BattleCropContracts.playerActiveSpeciesText,
        testimonyType = CropCaptured::class
    )
    val opponentActiveSpeciesTextCapture = BattleWitnessContract(
        witnessId = "OPPONENT_ACTIVE_SPECIES_TEXT_CAPTURE",
        crop = BattleCropContracts.opponentActiveSpeciesText,
        testimonyType = CropCaptured::class
    )
    val playerPokeBallsCapture = BattleWitnessContract(
        witnessId = "PLAYER_POKE_BALLS_CAPTURE",
        crop = BattleCropContracts.playerPokeBalls,
        testimonyType = CropCaptured::class
    )
    val opponentPokeBallsCapture = BattleWitnessContract(
        witnessId = "OPPONENT_POKE_BALLS_CAPTURE",
        crop = BattleCropContracts.opponentPokeBalls,
        testimonyType = CropCaptured::class
    )
    val playerShieldsCapture = BattleWitnessContract(
        witnessId = "PLAYER_SHIELDS_CAPTURE",
        crop = BattleCropContracts.playerShields,
        testimonyType = CropCaptured::class
    )
    val opponentShieldsCapture = BattleWitnessContract(
        witnessId = "OPPONENT_SHIELDS_CAPTURE",
        crop = BattleCropContracts.opponentShields,
        testimonyType = CropCaptured::class
    )
    val countdownCropCapture = BattleWitnessContract(
        witnessId = "COUNTDOWN_CROP_CAPTURE",
        crop = BattleCropContracts.countdownGlyph,
        testimonyType = CropCaptured::class
    )
    val countdownGlyph = BattleWitnessContract(
        witnessId = "COUNTDOWN_GLYPH_WITNESS",
        crop = BattleCropContracts.countdownGlyph,
        testimonyType = CountdownGlyphWitnessed::class
    )
    val vsScreenCapture = BattleWitnessContract(
        witnessId = "VS_SCREEN_CAPTURE",
        crop = BattleCropContracts.vsScreen,
        testimonyType = CropCaptured::class
    )
    val opponentHpEvidenceCapture = BattleWitnessContract(
        witnessId = "OPPONENT_HP_EVIDENCE_CAPTURE",
        crop = BattleCropContracts.opponentHpEvidence,
        testimonyType = CropCaptured::class
    )
    val playerHpEvidenceCapture = BattleWitnessContract("PLAYER_HP_EVIDENCE_CAPTURE", BattleCropContracts.playerHpEvidence, CropCaptured::class)
    val playerTeamStatusCapture = BattleWitnessContract("PLAYER_TEAM_STATUS_CAPTURE", BattleCropContracts.playerTeamStatus, CropCaptured::class)
    val opponentTeamStatusCapture = BattleWitnessContract("OPPONENT_TEAM_STATUS_CAPTURE", BattleCropContracts.opponentTeamStatus, CropCaptured::class)
    val chargeMoveExecutionCapture = BattleWitnessContract("CHARGE_MOVE_EXECUTION_CAPTURE", BattleCropContracts.chargeMoveExecution, CropCaptured::class)
    val qteProgressTextCapture = BattleWitnessContract("QTE_PROGRESS_TEXT_CAPTURE", BattleCropContracts.qteProgressText, CropCaptured::class)
    val playerChargeMoveControlsCapture = BattleWitnessContract("PLAYER_CHARGE_MOVE_CONTROLS_CAPTURE", BattleCropContracts.playerChargeMoveControls, CropCaptured::class)
    val matchOutcomeCropCapture = BattleWitnessContract(
        witnessId = "MATCH_OUTCOME_CROP_CAPTURE",
        crop = BattleCropContracts.matchOutcome,
        testimonyType = CropCaptured::class
    )
    val matchOutcomeProbeCapture = BattleWitnessContract(
        witnessId = "MATCH_OUTCOME_PROBE_CAPTURE",
        crop = BattleCropContracts.matchOutcome,
        testimonyType = CropCaptured::class
    )
    val outOfBattleMenuCapture = BattleWitnessContract("OUT_OF_BATTLE_MENU_CAPTURE", BattleCropContracts.outOfBattleMenu, CropCaptured::class)
    val battlePartyTabsCapture = BattleWitnessContract("BATTLE_PARTY_TABS_CAPTURE", BattleCropContracts.battlePartyTabs, CropCaptured::class)
    val announcementCropCapture = BattleWitnessContract(
        witnessId = "ANNOUNCEMENT_CROP_CAPTURE",
        crop = BattleCropContracts.announcement,
        testimonyType = CropCaptured::class
    )
    val chargedImpactAnnouncementCapture = announcementCropCapture.copy(
        witnessId = "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE",
    )
    val playerInactiveSpritePairCapture = BattleWitnessContract(
        witnessId = "PLAYER_INACTIVE_SPRITE_PAIR_CAPTURE",
        crop = BattleCropContracts.playerInactiveSpritePair,
        testimonyType = CropCaptured::class
    )
    val playerInactiveUpperSpeciesSpriteCapture = BattleWitnessContract(
        witnessId = "PLAYER_INACTIVE_UPPER_SPECIES_SPRITE_CAPTURE",
        crop = BattleCropContracts.playerInactiveUpperSpeciesSprite,
        testimonyType = CropCaptured::class
    )
    val playerInactiveLowerSpeciesSpriteCapture = BattleWitnessContract(
        witnessId = "PLAYER_INACTIVE_LOWER_SPECIES_SPRITE_CAPTURE",
        crop = BattleCropContracts.playerInactiveLowerSpeciesSprite,
        testimonyType = CropCaptured::class
    )
    val playerInactiveUpperHpBarCapture = BattleWitnessContract(
        witnessId = "PLAYER_INACTIVE_UPPER_HP_BAR_CAPTURE",
        crop = BattleCropContracts.playerInactiveUpperHpBar,
        testimonyType = CropCaptured::class
    )
    val playerInactiveLowerHpBarCapture = BattleWitnessContract(
        witnessId = "PLAYER_INACTIVE_LOWER_HP_BAR_CAPTURE",
        crop = BattleCropContracts.playerInactiveLowerHpBar,
        testimonyType = CropCaptured::class
    )
    val inactiveMatchStartTimerCapture = BattleWitnessContract(
        witnessId = "INACTIVE_MATCH_START_TIMER_CAPTURE",
        crop = BattleCropContracts.inactiveMatchStartTimer,
        testimonyType = CropCaptured::class
    )
    val switchLockoutTimerCapture = BattleWitnessContract(
        witnessId = "SWITCH_LOCKOUT_TIMER_CAPTURE",
        crop = BattleCropContracts.switchLockoutTimer,
        testimonyType = CropCaptured::class
    )
    val trainerInactiveTimerOverlayClearanceCapture = BattleWitnessContract(
        witnessId = "TRAINER_INACTIVE_TIMER_OVERLAY_CAPTURE",
        crop = BattleCropContracts.trainerInactiveTimerOverlayClearance,
        testimonyType = CropCaptured::class
    )
    val trainerInactiveTimerOverlayClearance = BattleWitnessContract(
        witnessId = "TRAINER_INACTIVE_TIMER_OVERLAY",
        crop = BattleCropContracts.trainerInactiveTimerOverlayClearance,
        testimonyType = SupportingMatchStart::class
    )
    val vsScreen = BattleWitnessContract(
        witnessId = "VS_SCREEN_WITNESS",
        crop = BattleCropContracts.countdownGlyph,
        testimonyType = VsScreenWitnessed::class
    )
    val announcementText = BattleWitnessContract(
        witnessId = "ANNOUNCEMENT_WITNESS",
        crop = BattleCropContracts.announcement,
        testimonyType = RawTestimony::class
    )
    val attackIncoming = BattleWitnessContract(
        witnessId = "ATTACK_INCOMING_WITNESS",
        crop = BattleCropContracts.announcement,
        testimonyType = com.example.overdex.battle.custody.AttackIncoming::class
    )
    val getReady = BattleWitnessContract(
        witnessId = "GET_READY_WITNESS",
        crop = BattleCropContracts.announcement,
        testimonyType = GetReadyWitnessed::class
    )
    val chargeMoveUsedAnnouncement = BattleWitnessContract(
        witnessId = "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS",
        crop = BattleCropContracts.announcement,
        testimonyType = ChargeMoveUsedAnnounced::class
    )
    val playerActiveSpeciesText = BattleWitnessContract(
        witnessId = "PLAYER_ACTIVE_SPECIES_WITNESS",
        crop = BattleCropContracts.playerActiveSpeciesText,
        testimonyType = RawTestimony::class
    )
    val opponentActiveSpeciesText = BattleWitnessContract(
        witnessId = "OPPONENT_ACTIVE_SPECIES_WITNESS",
        crop = BattleCropContracts.opponentActiveSpeciesText,
        testimonyType = RawTestimony::class
    )
    val playerActiveHpBar = BattleWitnessContract(
        witnessId = "PLAYER_ACTIVE_HP_BAR_WITNESS",
        crop = BattleCropContracts.playerHpEvidence,
        testimonyType = ActiveHpBarMeasured::class
    )
    val opponentActiveHpBar = BattleWitnessContract(
        witnessId = "OPPONENT_ACTIVE_HP_BAR_WITNESS",
        crop = BattleCropContracts.opponentHpEvidence,
        testimonyType = ActiveHpBarMeasured::class
    )
    val playerActiveHpBarCadence = BattleWitnessContract(
        witnessId = "PLAYER_ACTIVE_HP_BAR_CADENCE_WITNESS",
        crop = BattleCropContracts.playerHpEvidence,
        testimonyType = ActiveHpBarMotionCadenceMeasured::class
    )
    val opponentActiveHpBarCadence = BattleWitnessContract(
        witnessId = "OPPONENT_ACTIVE_HP_BAR_CADENCE_WITNESS",
        crop = BattleCropContracts.opponentHpEvidence,
        testimonyType = ActiveHpBarMotionCadenceMeasured::class
    )
    val playerChargeButtonFillHeight = BattleWitnessContract(
        witnessId = "PLAYER_CHARGE_BUTTON_FILL_HEIGHT_WITNESS",
        crop = BattleCropContracts.playerChargeMoveControls,
        testimonyType = com.example.overdex.battle.custody.PlayerChargeButtonFillHeightMeasured::class
    )
    val playerChargeMoveEnergyFill = BattleWitnessContract(
        witnessId = "PLAYER_CHARGE_MOVE_ENERGY_FILL_WITNESS",
        crop = BattleCropContracts.playerChargeMoveControls,
        testimonyType = PlayerChargeMoveEnergyFillIncreased::class
    )
    val playerChargeMoveEnergyFillCadence = BattleWitnessContract(
        witnessId = "PLAYER_CHARGE_MOVE_ENERGY_FILL_CADENCE_WITNESS",
        crop = BattleCropContracts.playerChargeMoveControls,
        testimonyType = PlayerChargeMoveEnergyFillCadenceMeasured::class
    )
    val playerActiveHpBarBorderCadence = BattleWitnessContract(
        witnessId = "PLAYER_ACTIVE_HP_BAR_BORDER_CADENCE_WITNESS",
        crop = BattleCropContracts.playerHpEvidence,
        testimonyType = ActiveHpBarBorderCadenceMeasured::class
    )
    val opponentActiveHpBarBorderCadence = BattleWitnessContract(
        witnessId = "OPPONENT_ACTIVE_HP_BAR_BORDER_CADENCE_WITNESS",
        crop = BattleCropContracts.opponentHpEvidence,
        testimonyType = ActiveHpBarBorderCadenceMeasured::class
    )
    val playerActiveHpBarBorderPulse = BattleWitnessContract(
        witnessId = "PLAYER_ACTIVE_HP_BAR_BORDER_PULSE_WITNESS",
        crop = BattleCropContracts.playerHpEvidence,
        testimonyType = HpBarBorderPulse::class
    )
    val opponentActiveHpBarBorderPulse = BattleWitnessContract(
        witnessId = "OPPONENT_ACTIVE_HP_BAR_BORDER_PULSE_WITNESS",
        crop = BattleCropContracts.opponentHpEvidence,
        testimonyType = HpBarBorderPulse::class
    )
    val playerActiveHpBarDamageTick = BattleWitnessContract(
        witnessId = "PLAYER_ACTIVE_HP_BAR_DAMAGE_TICK_WITNESS",
        crop = BattleCropContracts.playerHpEvidence,
        testimonyType = ActiveHpBarDamageTickMeasured::class
    )
    val opponentActiveHpBarDamageTick = BattleWitnessContract(
        witnessId = "OPPONENT_ACTIVE_HP_BAR_DAMAGE_TICK_WITNESS",
        crop = BattleCropContracts.opponentHpEvidence,
        testimonyType = ActiveHpBarDamageTickMeasured::class
    )
    val playerFastMoveRecipientVisualArtifact = BattleWitnessContract(
        witnessId = "PLAYER_FAST_MOVE_RECIPIENT_VISUAL_ARTIFACT_WITNESS",
        crop = BattleCropContracts.playerHpEvidence,
        testimonyType = FastMoveRecipientVisualArtifactMeasured::class
    )
    val opponentFastMoveRecipientVisualArtifact = BattleWitnessContract(
        witnessId = "OPPONENT_FAST_MOVE_RECIPIENT_VISUAL_ARTIFACT_WITNESS",
        crop = BattleCropContracts.opponentHpEvidence,
        testimonyType = FastMoveRecipientVisualArtifactMeasured::class
    )
    val playerFastMoveRecipientVisualCadence = BattleWitnessContract(
        witnessId = "PLAYER_FAST_MOVE_RECIPIENT_VISUAL_CADENCE_WITNESS",
        crop = BattleCropContracts.playerHpEvidence,
        testimonyType = FastMoveRecipientVisualCadenceMeasured::class
    )
    val opponentFastMoveRecipientVisualCadence = BattleWitnessContract(
        witnessId = "OPPONENT_FAST_MOVE_RECIPIENT_VISUAL_CADENCE_WITNESS",
        crop = BattleCropContracts.opponentHpEvidence,
        testimonyType = FastMoveRecipientVisualCadenceMeasured::class
    )
    val playerInactiveUpperHpBar = BattleWitnessContract(
        witnessId = "PLAYER_INACTIVE_UPPER_HP_BAR_WITNESS",
        crop = BattleCropContracts.playerInactiveUpperHpBar,
        testimonyType = PlayerBenchHpMeasured::class
    )
    val playerInactiveLowerHpBar = BattleWitnessContract(
        witnessId = "PLAYER_INACTIVE_LOWER_HP_BAR_WITNESS",
        crop = BattleCropContracts.playerInactiveLowerHpBar,
        testimonyType = PlayerBenchHpMeasured::class
    )
    val playerInactiveUpperSpeciesSprite = BattleWitnessContract(
        witnessId = "PLAYER_INACTIVE_UPPER_SPECIES_SPRITE_WITNESS",
        crop = BattleCropContracts.playerInactiveUpperSpeciesSprite,
        testimonyType = PlayerInactiveSpeciesSpriteFingerprintMeasured::class
    )
    val youWinText = BattleWitnessContract(
        witnessId = "YOU_WIN_WITNESS",
        crop = BattleCropContracts.matchOutcome,
        testimonyType = RawTestimony::class
    )
    val goodEffortText = BattleWitnessContract(
        witnessId = "GOOD_EFFORT_WITNESS",
        crop = BattleCropContracts.matchOutcome,
        testimonyType = RawTestimony::class
    )
}
