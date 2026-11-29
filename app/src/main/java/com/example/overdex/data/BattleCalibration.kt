package com.example.overdex.data

import com.example.overdex.model.AnchorRegion

/**
 * Defines the user-calibrated regions for different battle UI elements.
 *
 * These regions are used to offset the standard observation regions for
 * devices with unusual aspect ratios or UI scales.
 */
data class BattleCalibration(
    val enemyNameRegion: AnchorRegion = AnchorRegion(),
    val hpBarRegion: AnchorRegion = AnchorRegion(),
    val teamIconsRegion: AnchorRegion = AnchorRegion(),
    val moveBannerRegion: AnchorRegion = AnchorRegion(
        x = 0.000926f,
        y = 0.288618f,
        width = 0.999074f,
        height = 0.065041f
    ),
    // Measured from the 1080 x 2280 captured frame: this contains the central
    // 3 / 2 / 1 / GO glyph while leaving the team badges and battlefield out.
    val countdownRegion: AnchorRegion = DEFAULT_COUNTDOWN_REGION,
    // VS occupies the central transition surface, distinct from the upper glyph.
    val vsScreenRegion: AnchorRegion = DEFAULT_VS_SCREEN_REGION,
    val youWinRegion: AnchorRegion = AnchorRegion(
        x = 0.1389f,
        y = 0.4750f,
        width = 0.7037f,
        height = 0.0563f
    ),
    val goodEffortRegion: AnchorRegion = AnchorRegion(
        x = 0.1944f,
        y = 0.4333f,
        width = 0.5926f,
        height = 0.1333f
    ),
    val opponentShieldsRegion: AnchorRegion = AnchorRegion(
        x = 0.7037f,
        y = 0.1208f,
        width = 0.0787f,
        height = 0.0167f
    ),
    val playerShieldsRegion: AnchorRegion = opponentShieldsRegion.copy(
        x = 1f - opponentShieldsRegion.x - opponentShieldsRegion.width
    ),
    val playerTeamInfoRegion: AnchorRegion = AnchorRegion(
        x = 20f / 1080f,
        y = 225f / 2400f,
        width = (445f - 20f) / 1080f,
        height = (350f - 225f) / 2400f
    ),
    // The move/entry toast sits above the QTE grade, around Y .20–.24 in
    // whole-display Pixel captures. It is a separate field from effectiveness.
    val announcementRegion: AnchorRegion = DEFAULT_ANNOUNCEMENT_REGION,
    val opponentTeamInfoRegion: AnchorRegion = AnchorRegion(
        x = 645f / 1080f,
        y = 225f / 2400f,
        width = (1060f - 645f) / 1080f,
        height = (350f - 225f) / 2400f
    ),
    val playerSpeciesNameRegion: AnchorRegion = AnchorRegion(
        // Measured against the captured frame, where the name row occupies
        // source Y 145..205. The former 237..285 default landed below the text.
        x = 20f / 1080f, y = 145f / 2400f,
        width = (292f - 20f) / 1080f, height = (205f - 145f) / 2400f
    ),
    // Purpose-specific crops inside the opponent badge. They are independently
    // calibrated so a text adjustment cannot disturb shield or ball evidence.
    val opponentSpeciesNameRegion: AnchorRegion = AnchorRegion(
        x = 788f / 1080f, y = 145f / 2400f,
        width = (1060f - 788f) / 1080f, height = (205f - 145f) / 2400f
    ),
    val playerPokeBallsRegion: AnchorRegion = AnchorRegion(
        x = 20f / 1080f, y = 280f / 2400f,
        width = (205f - 20f) / 1080f, height = (340f - 280f) / 2400f
    ),
    val opponentPokeBallsRegion: AnchorRegion = AnchorRegion(
        x = 875f / 1080f, y = 280f / 2400f,
        width = (1060f - 875f) / 1080f, height = (340f - 280f) / 2400f
    ),
    val trainerActiveTypeRegion: AnchorRegion = AnchorRegion(
        x = 20f / 1080f,
        y = 145f / 2400f,
        width = (135f - 20f) / 1080f,
        height = (205f - 145f) / 2400f
    ),
    val opponentActiveTypeRegion: AnchorRegion = AnchorRegion(
        // Two badges plus a modest margin, matching the player-side default.
        x = 795f / 1080f,
        y = 145f / 2400f,
        width = (925f - 795f) / 1080f,
        height = (205f - 145f) / 2400f
    ),
    val trainerHpRegion: AnchorRegion = AnchorRegion(
        x = 25f / 1080f,
        y = 350f / 2400f,
        width = (539f - 25f) / 1080f,
        height = (1940f - 350f) / 2400f
    ),
    val opponentHpRegion: AnchorRegion = AnchorRegion(
        x = 540f / 1080f,
        y = 350f / 2400f,
        width = (1055f - 540f) / 1080f,
        height = (1940f - 350f) / 2400f
    ),
    val chargeMoveExecutionRegion: AnchorRegion = AnchorRegion(
        x = 5f / 1080f,
        y = 500f / 2400f,
        width = (1075f - 5f) / 1080f,
        height = (1940f - 500f) / 2400f
    ),
    // NICE!, GREAT!, and EXCELLENT! bounce vertically during their reveal.
    // Keep that motion inside the visible, editable box rather than adding
    // unshown padding only at capture time.
    val qteProgressTextRegion: AnchorRegion = DEFAULT_QTE_PROGRESS_TEXT_REGION,
    // Experimental QTE glyph territory, shared by the live guide and CRT editor.
    // This starting box is for measurement, not a claim that all 18 types fit it.
    val qteTypeIconsRegion: AnchorRegion = AnchorRegion(
        x = 0.375f, y = 0.45f, width = 0.25f, height = 0.15f
    ),
    val qteGlyphRegions: Map<QteGlyphCrop, AnchorRegion> = emptyMap(),
    // Adjustable starting territory around the upper-left battle exit button.
    // Full captured-frame coordinates; no assumed status-bar subtraction.
    val exitIconRegion: AnchorRegion = AnchorRegion(
        x = 20f / 1080f, y = 380f / 2400f,
        width = 155f / 1080f, height = 155f / 2400f
    ),
    val trainerChargeMoveControlsRegion: AnchorRegion = AnchorRegion(
        x = 100f / 1080f,
        y = 1940f / 2400f,
        width = (980f - 100f) / 1080f,
        height = (2245f - 1940f) / 2400f
    ),
    val pointerCoordinatesRegion: AnchorRegion = AnchorRegion(
        x = 0f, y = 82f / 2400f, width = 3f / 7f, height = 44f / 2400f
    ),
    // Include the dial in both the supplied video and the Moondrop's edge-to-edge
    // battlefield. Its detector finds the vertical position inside this territory.
    val decisionTimerRegion: AnchorRegion = AnchorRegion(
        x = 440f / 1080f, y = 80f / 2400f, width = 200f / 1080f, height = 310f / 2400f
    ),
    val playerChargeMoveNameLeftRegion: AnchorRegion = AnchorRegion(
        x = 70f / 1080f, y = 2240f / 2400f, width = 460f / 1080f, height = 65f / 2400f
    ),
    val playerChargeMoveNameRightRegion: AnchorRegion = AnchorRegion(
        x = 550f / 1080f, y = 2240f / 2400f, width = 460f / 1080f, height = 65f / 2400f
    ),
    val playerChargeMoveEffectivenessLeftRegion: AnchorRegion = AnchorRegion(
        x = 70f / 1080f, y = 2295f / 2400f, width = 460f / 1080f, height = 85f / 2400f
    ),
    val playerChargeMoveEffectivenessRightRegion: AnchorRegion = AnchorRegion(
        x = 550f / 1080f, y = 2295f / 2400f, width = 460f / 1080f, height = 85f / 2400f
    ),
    val trainerInactivePokemonRegion: AnchorRegion = AnchorRegion(
        x = 890f / 1080f,
        y = 1370f / 2400f,
        width = (1050f - 890f) / 1080f,
        height = (1750f - 1370f) / 2400f
    ),
    val battlePartyTabsRegion: AnchorRegion = AnchorRegion(x = 0f, y = 100f / 2400f, width = 1f, height = 150f / 2400f),
    val outOfBattleMenuRegion: AnchorRegion = AnchorRegion(
        x = 645f / 1080f, y = 350f / 2400f,
        width = (1060f - 645f) / 1080f, height = (550f - 350f) / 2400f
    ),
    val matchOutcomeRegion: AnchorRegion = AnchorRegion(
        x = 0.2f,
        y = 0.4f,
        width = 0.6f,
        height = 0.2f
    ),
    // Summary title and Grunt Defeated row on the published 672 × 1493 Moondrop frame.
    val rocketVictorySummaryRegion: AnchorRegion = AnchorRegion(
        x = 0.055f, y = 0.265f, width = 0.89f, height = 0.18f
    ),
    // Display territory only. No reader consumes these pixels as game evidence.
    val battleHudRegion: AnchorRegion = DEFAULT_BATTLE_HUD_REGION,
    // Guessed starting box on the whole 1080 x 2400 Moondrop display. The user
    // will position it over the opponent's hand; this is no event detector.
    val opponentTrainerHandRegion: AnchorRegion = AnchorRegion(
        x = 1045f / 1080f, y = 600f / 2400f,
        width = 25f / 1080f, height = 80f / 2400f
    ),
    // Broad starter territory for the centered recipient's moving charged-impact
    // bar, including the higher Moondrop shielded pose. This is search territory,
    // not a fixed bar rectangle, and is independent from ordinary battlefield HP.
    val chargedImpactHpRegion: AnchorRegion = AnchorRegion(
        x = 0.25f, y = 0.24f, width = 0.50f, height = 0.38f
    ),
    // Starter prompt strip from the full-display Moondrop reference. Independent
    // from the upper announcement and numeric decision timer territories.
    val forcedReplacementMessageRegion: AnchorRegion = AnchorRegion(
        x = 0.12f, y = 0.725f, width = 0.76f, height = 0.065f
    ),
    // Raw visual sequence territories only. Their overlap includes charged-camera
    // motion; neither crop establishes a departure, shrink, recall or faint.
    val playerAppearanceRegion: AnchorRegion = AnchorRegion(0f, 373f/747f, 185f/336f, 337f/747f),
    val appearanceColorReferenceRegion: AnchorRegion = AnchorRegion(220f/336f, 300f/747f, 116f/336f, 260f/747f),
    val appearanceBackgroundRegion: AnchorRegion = AnchorRegion(0f, 210f/747f, 150f/336f, 105f/747f),
    val playerTerminalVisualRegion: AnchorRegion = AnchorRegion(
        x = 0f, y = 0.35f, width = 0.62f, height = 0.63f
    ),
    val opponentTerminalVisualRegion: AnchorRegion = AnchorRegion(
        x = 0.25f, y = 0.23f, width = 0.75f, height = 0.58f
    )
) {
    companion object {
        val DEFAULT_BATTLE_HUD_REGION = AnchorRegion(645f / 1080f, 351f / 2400f, 415f / 1080f, .18f)
        private val previousBattleHudDefault = DEFAULT_BATTLE_HUD_REGION.copy(y = .365f)

        internal fun updateBattleHudDefault(region: AnchorRegion): AnchorRegion =
            if (region == previousBattleHudDefault) DEFAULT_BATTLE_HUD_REGION else region
        /** Superseded factory strip that sampled sky or effectiveness below the toast. */
        val PREVIOUS_DEFAULT_ANNOUNCEMENT_REGION = AnchorRegion(
            x = 0f, y = 710f / 2400f, width = 1f, height = 160f / 2400f
        )

        /** Full entry/move toast, measured in whole-display coordinates at both source sizes. */
        val DEFAULT_ANNOUNCEMENT_REGION = AnchorRegion(x = 0f, y = .18f, width = 1f, height = .10f)

        /** A load-time upgrade is allowed only for a known unchanged older factory strip. */
        internal fun correctPreviousAnnouncementDefault(region: AnchorRegion): AnchorRegion =
            if (region == PREVIOUS_DEFAULT_ANNOUNCEMENT_REGION) DEFAULT_ANNOUNCEMENT_REGION else region

        /** Narrow grade box used before the recorded vertical animation was allowed for. */
        val PREVIOUS_DEFAULT_QTE_PROGRESS_TEXT_REGION = AnchorRegion(
            x = 0.12f, y = 0.26f, width = 0.76f, height = 0.075f
        )

        /**
         * Full grade lettering plus vertical motion allowance: the Pixel 4 examples
         * at 1080 x 2280 fit with 64 px above/below their glyph bounds, and the
         * retained 672 x 1493 examples fit with 48 px. Horizontal bounds are unchanged.
         */
        val DEFAULT_QTE_PROGRESS_TEXT_REGION = AnchorRegion(
            x = 0.12f, y = 0.23f, width = 0.76f, height = 0.13f
        )

        /** Only call while reading a version that predates the motion allowance. */
        internal fun widenPreviousQteProgressDefault(region: AnchorRegion): AnchorRegion =
            if (region == PREVIOUS_DEFAULT_QTE_PROGRESS_TEXT_REGION) DEFAULT_QTE_PROGRESS_TEXT_REGION else region

        /** Historical defaults retained for diagnostics and persistence regression coverage. */
        val PREVIOUS_DEFAULT_COUNTDOWN_REGION = AnchorRegion(
            x = 330f / 1080f, y = 110f / 2280f,
            width = (760f - 330f) / 1080f, height = (510f - 110f) / 2280f
        )

        /**
         * The former narrow default clipped the outside of both letters in GO.
         * A saved box at these coordinates remains authoritative on load.
         */
        val PREVIOUS_NARROW_COUNTDOWN_REGION = AnchorRegion(
            x = 0.33f,
            y = 0.35f,
            width = 0.34f,
            height = 0.30f
        )

        /**
         * 3 / 2 / 1 / GO occupies the central battlefield, below the team badges.
         * The horizontal margin deliberately includes the complete two-letter GO glyph.
         */
        val DEFAULT_COUNTDOWN_REGION = AnchorRegion(x = 0.20f, y = 0.35f, width = 0.60f, height = 0.30f)

        /** Previous broad VS surface; saved boxes are no longer migrated by their coordinates. */
        val PREVIOUS_DEFAULT_VS_SCREEN_REGION = AnchorRegion(x = 0.25f, y = 0.25f, width = 0.50f, height = 0.30f)

        /** The VS disc and its immediate visual surround, not the two trainer portraits. */
        val DEFAULT_VS_SCREEN_REGION = AnchorRegion(x = 0.38f, y = 0.42f, width = 0.24f, height = 0.16f)

        /** The pre-contract fallback that never contained the real countdown glyph. */
        val LEGACY_COUNTDOWN_REGION = PREVIOUS_DEFAULT_VS_SCREEN_REGION
    }

    fun isCalibrated(): Boolean {
        return enemyNameRegion.width > 0f
    }
}

fun BattleCalibration.qteGlyphRegion(crop: QteGlyphCrop): AnchorRegion =
    qteGlyphRegions[crop] ?: crop.defaultRegion

fun BattleCalibration.withQteGlyphRegion(crop: QteGlyphCrop, region: AnchorRegion): BattleCalibration =
    copy(qteGlyphRegions = if (region == crop.defaultRegion) qteGlyphRegions - crop else qteGlyphRegions + (crop to region))
