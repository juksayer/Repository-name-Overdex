package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.CompleteHpBarObserved

/** Chooses which source frames and readings get space in the bounded final-hit rings. */
internal data class FinalHitRetention(
    private val faintAt: Long = 0L,
    private val player: Candidate? = null,
    private val opponent: Candidate? = null,
) {
    internal data class Candidate(val at: Long, val appearanceAt: Long?, val liveSliver: Boolean)

    fun confirmed(at: Long) = if (at > faintAt) copy(faintAt = at) else this

    fun consider(hp: CompleteHpBarObserved, at: Long): FinalHitRetention {
        if (at <= 0) return this
        val existingHint = isCompleteBarAttentionHint(hp)
        val liveSliver = !existingHint && isLiveSliverRetentionHint(hp)
        if (!existingHint && !liveSliver) return this
        val prior = if (hp.side == ActivePokemonSide.PLAYER) player else opponent
        if (prior != null && (at <= prior.at ||
                (at - prior.at < 3_000_000_000L && prior.appearanceAt == hp.appearanceStartedAtNanos &&
                    !(prior.liveSliver && existingHint)))) return this
        val next = Candidate(at, hp.appearanceStartedAtNanos, liveSliver)
        return if (hp.side == ActivePokemonSide.PLAYER) copy(player = next) else copy(opponent = next)
    }

    fun usesExtendedAudio(side: ActivePokemonSide): Boolean =
        (if (side == ActivePokemonSide.PLAYER) player else opponent)?.liveSliver == true

    fun priority(side: ActivePokemonSide?, at: Long, latestAt: Long, sampled: Boolean = true,
        sparseSampled: Boolean = sampled): Int {
        if (faintAt > 0 && latestAt - faintAt <= MAX_AGE && at - faintAt in -2_000_000_000L..500_000_000L)
            return CONFIRMED
        val candidate = when (side) {
            ActivePokemonSide.PLAYER -> player
            ActivePokemonSide.OPPONENT -> opponent
            null -> null
        } ?: return ORDINARY
        val offset = at - candidate.at
        // The additional low-but-still-live route is deliberately sparse and lower priority.
        // It extends custody through a subsequent fast hit without asserting damage or faint.
        if (candidate.liveSliver) {
            return if (latestAt - candidate.at <= MAX_AGE &&
                offset in -750_000_000L..4_000_000_000L &&
                (sparseSampled || offset in -125_000_000L..125_000_000L)) LIVE_SLIVER else ORDINARY
        }
        // Keep all target-side crops at the color change, plus spaced crops of the preceding sliver
        // and following departure. This leaves room for the latest frames even on a small device.
        return if (latestAt - candidate.at <= MAX_AGE && offset in -750_000_000L..2_250_000_000L &&
            (sampled || offset in -250_000_000L..250_000_000L)) PROVISIONAL else ORDINARY
    }

    companion object {
        const val ORDINARY = 0
        private const val LIVE_SLIVER = 1
        private const val PROVISIONAL = 2
        private const val CONFIRMED = 3
        private const val MAX_AGE = 15_000_000_000L

        /** The latest ordinary tail rolls normally. Stronger evidence may displace a lower-priority candidate. */
        inline fun <T> evictionIndex(items: List<T>, incoming: Int, priority: (T) -> Int): Int {
            var lower = -1
            for (i in items.indices) {
                val p = priority(items[i])
                if (p == ORDINARY) return i
                if (lower < 0 && p < incoming) lower = i
            }
            return lower
        }
    }
}

/** A small, valid live bar warrants keeping evidence, even when no damage trail is seen.
 * This is intentionally not consulted by HP, faint, departure, or attribution decisions. */
internal fun isLiveSliverRetentionHint(hp: CompleteHpBarObserved): Boolean {
    val area = hp.interiorColumns
    return hp.status == "LIVE_COLOR" && hp.sourceWidth > 0 && hp.sourceHeight > 0 &&
        hp.barLeft >= 0 && hp.barTop >= 0 && hp.barRight <= hp.sourceWidth &&
        hp.barBottom <= hp.sourceHeight && hp.barRight > hp.barLeft && hp.barBottom > hp.barTop &&
        area in 1..(hp.barRight - hp.barLeft) && hp.liveColumns in 1..area &&
        hp.damageColumns in 0..area && hp.liveColumns.toLong() + hp.damageColumns <= area &&
        hp.liveColumns.toLong() * 10 <= area
}
