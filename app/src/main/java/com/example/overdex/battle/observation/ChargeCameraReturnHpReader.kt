package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide

/** Bounded ordinary-camera acquisition. Two independent complete outlines are required on one frame. */
internal object ChargeCameraReturnHpReader {
    fun read(width: Int, height: Int, at: Long, territory: BattleCropBounds,
        cameraAnchor: PostChargeRecipientWatchPolicy.CameraAnchor? = null,
        canObserve: (BattleCropBounds) -> Boolean,
        pixels: IntArray,
        pixelAt: (Int, Int) -> Int,
    ): Map<ActivePokemonSide, CompleteHpBarSample> =
        read(width, height, at, territory, cameraAnchor, canObserve, pixels, pixelAt, false)

    fun read(width: Int, height: Int, at: Long, territory: BattleCropBounds,
        cameraAnchor: PostChargeRecipientWatchPolicy.CameraAnchor? = null,
        canObserve: (BattleCropBounds) -> Boolean,
        pixels: IntArray,
        pixelAt: (Int, Int) -> Int,
        entryPairOnly: Boolean,
    ): Map<ActivePokemonSide, CompleteHpBarSample> {
        val regionWidth = territory.right - territory.left
        val candidates = ActiveHpBarMeasurer.measureAll(regionWidth, territory.bottom - territory.top,
            width * 2 / 7, pixels).map { bar ->
            bar.copy(left = bar.left + territory.left, right = bar.right + territory.left,
                top = bar.top + territory.top, bottom = bar.bottom + territory.top)
        }
        val checked = mutableMapOf<ActiveHpBarMeasurement, CompleteHpBarSample>()
        val verification = HpOutlineVerification(width, height, territory, canObserve) { bar ->
            TrackedTerminalHpBarMeasurer.measureComplete(width, height, bar, territory,
                pixelAt = pixelAt)?.also { checked[bar] = it }
        }
        val assigned = BattlefieldHpTracker().assign(width, at,
            ActivePokemonSide.entries.associateWith { territory }, candidates, commit = false,
            verification = verification)
        // The entry evidence lane may preserve a centered far bar, but only with
        // a separate, lower, unmistakably left-side player bar on this frame.
        // Never use this to seed the ordinary camera-return locator.
        if (entryPairOnly) {
            val player = assigned[ActivePokemonSide.PLAYER] ?: return emptyMap()
            val opponent = assigned[ActivePokemonSide.OPPONENT] ?: return emptyMap()
            if (player.centerX >= width * .4f || opponent.centerX < width * .48f ||
                opponent.centerX - player.centerX < width * .18f ||
                player.top - opponent.bottom < height * .025f ||
                !ActiveHpBarGeometry.matchesSize(opponent.width, opponent.bottom - opponent.top,
                    player.width, player.bottom - player.top)) return emptyMap()
        }
        fun sided(side: ActivePokemonSide, bar: ActiveHpBarMeasurement) =
            if (entryPairOnly && side == ActivePokemonSide.OPPONENT) bar.centerX >= width * .48f
            else ordinarySide(side, bar, width)
        val samples = mutableMapOf<ActivePokemonSide, CompleteHpBarSample>()
        for (side in ActivePokemonSide.entries) {
            val bar = assigned[side] ?: return emptyMap()
            if (!sided(side, bar)) return emptyMap()
            val prior = cameraAnchor?.takeIf { it.side == side }?.bar
            if (prior != null && !ActiveHpBarGeometry.matchesSize(bar.width, bar.bottom - bar.top,
                    prior.width, prior.bottom - prior.top)) return emptyMap()
            val bounds = TrackedTerminalHpBarMeasurer.searchBounds(width, height, bar, territory) ?: return emptyMap()
            if (!canObserve(bounds)) return emptyMap()
            val sample = checked[bar] ?: TrackedTerminalHpBarMeasurer.measureComplete(width, height, bar, territory,
                pixelAt = pixelAt) ?: return emptyMap()
            if (sample.confidence < .85f || sample.liveColumns <= 0 || sample.orangeOnly ||
                !sided(side, sample.anchor())) return emptyMap()
            samples[side] = sample
        }
        // The other outline can corroborate camera position without giving
        // us a reliable HP amount (e.g. a flash or an active damage trail).
        return samples.takeIf {
            if (entryPairOnly) it[ActivePokemonSide.OPPONENT]?.verifiedSettledPercent() != null
            else it.values.any { sample -> sample.verifiedSettledPercent() != null }
        }.orEmpty()
    }

    private fun ordinarySide(side: ActivePokemonSide, bar: ActiveHpBarMeasurement, width: Int): Boolean =
        if (side == ActivePokemonSide.PLAYER) bar.centerX < width * .4f else bar.centerX > width * .6f
}
