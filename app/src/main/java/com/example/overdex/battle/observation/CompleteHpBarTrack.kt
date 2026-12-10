package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide

/** Two small, source-timed tracks. Missing pixels and optional fading never imply a faint. */
internal class CompleteHpBarTrack {
    data class Request(val side: ActivePokemonSide, val anchor: ActiveHpBarMeasurement, val generation: Long)
    data class Change(val sample: CompleteHpBarSample, val status: String, val candidateSince: Long?)
    private data class Track(var sample: CompleteHpBarSample, var at: Long,
        var firstOrange: Long? = null, var orangeCount: Int = 0, var status: String? = null,
        var damageVisible: Boolean? = null, var unavailableAt: Long? = null)
    private val tracks = mutableMapOf<ActivePokemonSide, Track>()
    private val boundaries = mutableMapOf<ActivePokemonSide, Long>()
    private val generations = mutableMapOf<ActivePokemonSide, Long>()
    private var dimensions: Pair<Int, Int>? = null

    @Synchronized fun generation(side: ActivePokemonSide) = generations[side] ?: 0L
    @Synchronized fun reset(side: ActivePokemonSide, at: Long? = null) {
        tracks.remove(side)
        generations[side] = generation(side) + 1L
        if (at != null) boundaries[side] = maxOf(boundaries[side] ?: Long.MIN_VALUE, at)
    }
    @Synchronized fun resetAll(at: Long? = null) { ActivePokemonSide.entries.forEach { reset(it, at) } }
    @Synchronized fun frameSize(width: Int, height: Int) {
        if (dimensions != null && dimensions != (width to height)) resetAll()
        dimensions = width to height
    }
    @Synchronized fun requests(at: Long): List<Request> = tracks.mapNotNull { (side, track) ->
        if (at - track.at !in 1..MAX_GAP) null else Request(side, track.sample.anchor(), generation(side))
    }

    /** Only the accepted sample for this source frame can refresh presentation. */
    @Synchronized fun settledSample(side: ActivePokemonSide, at: Long): CompleteHpBarSample? =
        tracks[side]?.takeIf {
            it.at == at && it.status == "LIVE_COLOR" && at >= (it.unavailableAt ?: Long.MIN_VALUE)
        }?.sample?.takeIf { it.damageColumns == 0 }

    /** An unreadable source frame breaks color persistence, but not the last valid geometry. */
    @Synchronized fun unavailable(side: ActivePokemonSide, at: Long, generation: Long) {
        if (generation != generation(side) || at <= (boundaries[side] ?: Long.MIN_VALUE)) return
        val track = tracks[side] ?: return
        if (at <= track.at) return
        track.unavailableAt = maxOf(track.unavailableAt ?: Long.MIN_VALUE, at)
        if (track.firstOrange != null) track.status = null
        track.firstOrange = null
        track.orangeCount = 0
    }
    @Synchronized fun accept(
        side: ActivePokemonSide, sample: CompleteHpBarSample, at: Long, generation: Long,
        trackUnresolvedDamage: Boolean = false,
    ): Change? {
        if (generation != generation(side) || at <= (boundaries[side] ?: Long.MIN_VALUE)) return null
        val old = tracks[side]
        if (old != null && at <= old.at) return null
        val continuous = old != null && at - old.at <= MAX_GAP &&
            kotlin.math.abs(sample.bounds.left - old.sample.bounds.left) <= 6 &&
            kotlin.math.abs(sample.bounds.top - old.sample.bounds.top) <= 20 &&
            kotlin.math.abs(sample.interiorColumns - old.sample.interiorColumns) <= 6
        val track = if (continuous) old!! else Track(sample, at).also { tracks[side] = it }
        // A later, unavailable frame may have arrived before a delayed valid
        // result. Do not bridge that source-time gap on the next sample.
        if (track.unavailableAt?.let { gap ->
                gap < at && track.firstOrange?.let { it <= gap } == true
            } == true) {
            track.status = null
            track.firstOrange = null
            track.orangeCount = 0
        }
        if (sample.orangeOnly) {
            if (track.firstOrange == null || at - track.at > MAX_COLOR_GAP) {
                track.firstOrange = at; track.orangeCount = 0
            }
            track.orangeCount++
        } else { track.firstOrange = null; track.orangeCount = 0 }
        val status = when {
            sample.orangeOnly && track.orangeCount >= 3 && at - requireNotNull(track.firstOrange) >= 100_000_000L -> "SUSTAINED_DAMAGE_COLOR"
            sample.orangeOnly -> "DAMAGE_COLOR"
            sample.liveColumns > 0 -> "LIVE_COLOR"
            sample.hpSample?.fillColor == HpBarFillColor.EMPTY -> "VISIBLE_EMPTY"
            else -> "UNRESOLVED_COLOR"
        }
        // Publish the appearance/disappearance of a damage trail even when
        // live fill remains. It is color evidence, not a damage amount or KO.
        val damageVisible = when (status) {
            "LIVE_COLOR" -> sample.damageColumns > 0
            "UNRESOLVED_COLOR" -> sample.coherentDamage.takeIf { trackUnresolvedDamage }
            else -> null
        }
        val changed = track.status != status || track.damageVisible != damageVisible
        track.sample = sample; track.at = at; track.status = status
        track.damageVisible = damageVisible
        return if (changed) Change(sample, status, track.firstOrange) else null
    }
    companion object {
        const val MAX_GAP = 500_000_000L
        const val MAX_COLOR_GAP = 150_000_000L
    }
}

internal fun settledHpPercent(live: Int, interior: Int, damage: Int, uncertain: Int?): Int? {
    if (live !in 1..interior || damage != 0 || uncertain == null || uncertain !in 0..interior / 20) return null
    return ((100 * live + interior / 2) / interior).coerceIn(1, 100)
}

internal fun CompleteHpBarSample.verifiedSettledPercent(): Int? {
    val verified = hpSample ?: return null
    if (orangeOnly || verified.fillColor == HpBarFillColor.EMPTY || verified.measurement.filledFraction <= 0f) return null
    return settledHpPercent(liveColumns, interiorColumns, damageColumns, unmaskedUncertainColumns)
}
