package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT
import com.example.overdex.battle.custody.ActivePokemonSide.PLAYER
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.ObservationRestartedByUser
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.ScreenIgnoredByUser
import com.example.overdex.battle.custody.SpeciesCheckMeasured
import com.example.overdex.battle.reality.RealityArticle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first

/** Sparse index of already appended articles. Only the wake-up can coalesce.
 * A slow reader catches up by position, without a second copy of any crop. */
internal class PublishedAnnouncementInputs {
    private val rows = mutableListOf<RealityArticle>()
    private val size = MutableStateFlow(0)

    fun published(row: RealityArticle) {
        when (val payload = row.payload) {
            is RawTestimony -> if (row.sourceId.id != "ANNOUNCEMENT_WITNESS") return
            is SpeciesCheckMeasured -> if (payload.status != "OPENED") return
            is ActivePokemonSpeciesWitnessed, is ActivePokemonFaintedWitnessed,
            ScreenIgnoredByUser, ObservationRestartedByUser -> Unit
            else -> return
        }
        size.value = synchronized(rows) { rows.add(row); rows.size }
    }

    val articles = flow {
        var next = 0
        size.collect { count ->
            while (next < count) emit(synchronized(rows) { rows[next++] })
        }
    }

    // A running "used" reader can add a typed receipt. The archive must let
    // it process the published prefix before it checks custody for new work.
    // The display-only consumer never participates in this barrier.
    private val usedThrough = MutableStateFlow<Int?>(null)
    val usedArticles = flow {
        var done = 0
        usedThrough.value = done
        try {
            articles.collect {
                emit(it)
                usedThrough.value = ++done
            }
        } finally {
            usedThrough.value = null
        }
    }

    suspend fun awaitUsedReceipts() {
        val target = size.value
        usedThrough.first { it == null || it >= target }
    }
}

/**
 * A presentation hint for literal names already on the active badge and move list.
 * This reader never assigns energy, authors a move or replaces ordered interpretation.
 * Uncertain spelling, handoffs and mirrors wait for the full evidence instead.
 */
internal class OpponentAnnouncementPreview(private val matchId: String) {
    private data class Identity(val name: String, val since: Long, val seen: Long, val badgeAt: Long?)
    private val active = mutableMapOf<ActivePokemonSide, Identity>()
    private val boundary = mutableMapOf<ActivePokemonSide, Long>()

    fun accept(row: RealityArticle, liveSince: Long, canShow: (String, Long) -> Boolean) {
        val at = row.monotonicTimeNanos ?: return
        if (at < liveSince) return
        when (val p = row.payload) {
            ScreenIgnoredByUser, ObservationRestartedByUser -> {
                active.clear()
                boundary.clear()
                DroidballOverlayPresentation.retireOpponentChargePreview(at, matchId, pairChanged = true)
            }
            is ActivePokemonFaintedWitnessed -> {
                val current = active[p.side]
                if (p.speciesName == null || current == null || current.name.equals(p.speciesName, true))
                    invalidate(p.side, at)
            }
            is SpeciesCheckMeasured -> if (p.reason in HANDOFF) invalidate(p.side, p.triggerMonotonicNanos)
            is ActivePokemonSpeciesWitnessed -> {
                if (at < (boundary[p.side] ?: liveSince)) return
                val prior = active[p.side]
                if (prior != null && at < prior.seen) {
                    if (!prior.name.equals(p.speciesName, true)) invalidate(p.side, at)
                    return
                }
                val same = prior?.takeIf { it.name.equals(p.speciesName, true) && it.since >= liveSince }
                val native = isSideLocatedSpeciesSource(row.sourceId.id)
                if (same == null && !native && !isAttackOwnerIdentity(row)) {
                    invalidate(p.side, at)
                    return
                }
                // A later confirmation of the same appearance must not move
                // the start of its native badge evidence past a delayed banner.
                active[p.side] = Identity(p.speciesName, same?.since ?: at, at,
                    same?.badgeAt ?: at.takeIf { native })
                if (same == null) DroidballOverlayPresentation.retireOpponentChargePreview(at, matchId, pairChanged = true)
            }
            is RawTestimony -> {
                if (row.sourceId.id != "ANNOUNCEMENT_WITNESS" || row.evidenceReferences.isNullOrEmpty()) return
                val text = p.data as? String ?: return
                val banner = EXACT.matchEntire(text.trim()) ?: return
                val opponent = active[OPPONENT] ?: return
                val player = active[PLAYER] ?: return
                if ((opponent.badgeAt ?: return) !in liveSince..at || player.since !in liveSince..at) return
                if (!opponent.name.equals(banner.groupValues[1], true) ||
                    TeamRosterSpeciesAttributor.speciesKey(player.name) == TeamRosterSpeciesAttributor.speciesKey(opponent.name) ||
                    !canShow(opponent.name, at)) return
                val move = DroidballOverlayPresentation.activeOpponentMovePossibilities.value?.chargedMoves
                    ?.singleOrNull { it.name.equals(banner.groupValues[2], true) } ?: return
                DroidballOverlayPresentation.previewOpponentChargedMove(opponent.name, move.name, at, matchId)
            }
            else -> Unit
        }
    }

    private fun invalidate(side: ActivePokemonSide, at: Long) {
        val prior = active[side]
        if (at < (prior?.since ?: boundary[side] ?: Long.MIN_VALUE)) return
        boundary[side] = at
        if (prior != null && prior.seen > at) {
            // A later badge still stands. It can no longer vouch for the gap.
            active[side] = prior.copy(since = prior.seen, badgeAt = prior.badgeAt?.takeIf { it > at })
            DroidballOverlayPresentation.retireOpponentChargePreview(prior.seen, matchId)
        } else {
            active.remove(side)
            DroidballOverlayPresentation.retireOpponentChargePreview(at, matchId, pairChanged = true)
        }
    }

    private companion object {
        val EXACT = Regex("""(.+?)\s+used\s+(.+?)!""", RegexOption.IGNORE_CASE)
        val HANDOFF = setOf("SWITCH", "FAINT", "EMPTY_HP", "BALL_DECREASE", "HP_CONTRADICTION")
    }
}
