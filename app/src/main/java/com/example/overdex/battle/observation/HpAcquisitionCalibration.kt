package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide

/**
 * Match-local opponent acquisition only. Learn from measurements the ordinary reader
 * already made. Never retain a frame, modify the profile, or supply HP or identity.
 * All calls are serialized by LiveBattlefieldHpTracker.
 */
internal class HpAcquisitionCalibration(private val trace: (String) -> Unit = {}) {
    private data class Position(val at: Long, val center: Int)
    private val recent = ArrayDeque<Position>(3)
    private var source: HpCropLookback.Source? = null
    private var profile: String? = null
    private var bands: Map<ActivePokemonSide, BattleCropBounds> = emptyMap()
    private var current = Long.MIN_VALUE
    private var used = false
    private var center: Int? = null
    private var learnedAt = Long.MAX_VALUE

    fun begin(image: HpCropLookback.Source?, profileId: String?,
        regions: Map<ActivePokemonSide, BattleCropBounds>, at: Long) {
        if (source != image || profile != profileId || bands != regions) {
            source = image
            profile = profileId
            bands = regions.toMap()
            center = null
            learnedAt = Long.MAX_VALUE
            boundary()
        }
        current = at
    }

    // Keep a verified layout through a switch. Never join unfinished samples across visits.
    fun boundary() {
        recent.clear()
        current = Long.MIN_VALUE
        used = false
    }

    fun observe(at: Long, player: CompleteHpBarSample, opponent: CompleteHpBarSample) {
        val image = source ?: return
        if (image.matchId == null || at < image.attempt || at != current || center != null ||
            at <= (recent.lastOrNull()?.at ?: Long.MIN_VALUE)) return
        val own = player.bounds
        val other = opponent.bounds
        // We are learning a location. An orange trail, uncertain tail or missing
        // numeric sample does not change the position of a complete outline.
        // Exclude empty/departing bars, but keep even one visible live column.
        if (player.liveColumns <= 0 || player.orangeOnly || opponent.liveColumns <= 0 || opponent.orangeOnly ||
            player.confidence < .85f || opponent.confidence < .85f ||
            own.left + own.right >= image.width * .80f || other.left + other.right <= image.width * 1.20f ||
            own.right > other.left || !inBand(own, ActivePokemonSide.PLAYER) ||
            !inBand(other, ActivePokemonSide.OPPONENT)) return
        while (recent.isNotEmpty() && (recent.size >= 3 || at - recent.first().at > PAIR_WINDOW_NANOS))
            recent.removeFirst()
        recent.addLast(Position(at, (other.top + other.bottom) / 2))
        if (recent.size < 3) return
        val heights = recent.map { it.center }.sorted()
        if (heights.last() - heights.first() > maxOf(2, image.width / 100)) return
        learnedAt = at
        center = heights[1]
        trace("learned opponent Y=$center from source ns=${recent.map { it.at }}")
        recent.clear()
    }

    private fun inBand(bar: BattleCropBounds, side: ActivePokemonSide): Boolean {
        val region = bands[side] ?: return false
        return bar.top >= region.top && bar.bottom < region.bottom
    }

    fun aim(original: BattleCropBounds): BattleCropBounds {
        val y = center ?: return original
        val region = bands[ActivePokemonSide.OPPONENT] ?: return original
        if (current <= learnedAt) return original
        val height = original.bottom - original.top
        // One appearance can only move a quarter of the search. Larger steps
        // changed wide-recovery timing for the other side during a handoff.
        val shift = height / 4
        val top = (y - height / 2).coerceIn(maxOf(region.top, original.top - shift),
            minOf(region.bottom - height, original.top + shift))
        if (top == original.top) return original
        if (!used) trace("opponent acquisition at source ns=$current Y=${original.top}->$top height=$height")
        used = true
        return original.copy(top = top, bottom = top + height)
    }

    private companion object {
        // Three independent source frames can now span two slow wide searches.
        const val PAIR_WINDOW_NANOS = 4_000_000_000L
    }
}
