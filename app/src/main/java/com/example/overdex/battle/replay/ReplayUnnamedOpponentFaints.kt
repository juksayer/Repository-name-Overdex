package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.VerifiedHpFaintObservation
import com.example.overdex.battle.inference.VerifiedHpFaintResolver
import com.example.overdex.battle.observation.TerminalHpWatchPolicy

/**
 * A verified loss can have no known species. These markers describe the opponent
 * side only; they do not assign a combatant, a faint pose, or finishing credit.
 */
internal object ReplayUnnamedOpponentFaints {
    private const val SIDE = "OPPONENT"
    private const val COUNT_SOURCE = "OPPONENT_POKE_BALLS_WITNESS"
    private const val HP_SOURCE = "OPPONENT_ACTIVE_HP_BAR_WITNESS"
    private const val LABEL = "Faint · Unknown Pokémon"

    private data class Count(val bound: ReplayTimeBound, val remaining: Int)

    data class Anchor(val side: String, val sourceAtNanos: Long, val sourceArticleIds: List<String>)

    fun markers(archive: MatchArchive, named: List<ReplayEventMarker>, side: String = SIDE) =
        remaining(archive, named.filter { it.kind == ReplayEventMarkerKind.FAINT && it.side == side }
            .map { Anchor(side, it.sourceAtNanos, it.sourceArticleIds) }, side)

    fun remaining(archive: MatchArchive, named: List<Anchor>, side: String): List<ReplayEventMarker> {
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
        val go = rows.filter { it.payload is ArchivedMatchStarted }.mapNotNull { it.monotonicTimeNanos }
            .distinct().singleOrNull() ?: return emptyList()
        val results = rows.filter { it.payload is ArchivedMatchEnded && it.monotonicTimeNanos!! >= go }
        val end = results.minOfOrNull { it.monotonicTimeNanos!! }
        val finalHpAllowed = results.none { (it.payload as ArchivedMatchEnded).result == "LOSS" }
        val stop = end ?: Long.MAX_VALUE
        if (rows.any { it.monotonicTimeNanos!! in go..stop &&
                (it.payload is ArchivedScreenIgnoredByUser || it.payload is ArchivedObservationRestartedByUser) }) return emptyList()
        val namedFaints = named.filter { it.side == side }
        val duplicateConflicts = rows.groupBy { it.articleId }.filterValues { it.distinct().size > 1 }
        val switchTimes = rows.mapNotNull {
            val p = it.payload as? ArchivedSpeciesCheckMeasured
            p?.triggerMonotonicNanos?.takeIf { p.side == SIDE && p.status == "OPENED" && p.reason == "SWITCH" }
        }.toSortedSet()
        val byTime = rows.filter { it.monotonicTimeNanos!! in go..stop }.distinct()
            .groupBy { it.monotonicTimeNanos!! }.toSortedMap()
        val markers = mutableListOf<ReplayEventMarker>()
        var count: Count? = null
        var lowestCount = 3
        var verifiedOne = false
        var red: VerifiedHpFaintObservation.Hp? = null
        var empty: ReplayEventMarker? = null
        for ((at, frame) in byTime) {
            val countRows = frame.mapNotNull { row ->
                val count = when (val p = row.payload) {
                    is ArchivedOpponentBattleResourceCountMeasured -> p.visibleCount.takeIf {
                        side == SIDE && row.sourceId == COUNT_SOURCE && p.resource == "POKE_BALLS" && p.maximumCount == 3
                    }
                    is ArchivedPlayerPokeBallCountMeasured -> p.visibleCount.takeIf {
                        side == "PLAYER" && row.sourceId == "PLAYER_POKE_BALLS_WITNESS" && p.maximumCount == 3 &&
                            row.evidenceReferences.orEmpty().distinct().size >= 2
                    }
                    else -> null
                }
                count?.let { row.articleId to it }
            }
            if (countRows.isNotEmpty()) {
                val remaining = countRows.map { it.second }.distinct().singleOrNull()
                    ?.takeIf { it in 1..lowestCount && countRows.none { row -> row.first in duplicateConflicts } }
                if (remaining == null) {
                    count = null; red = null
                } else {
                    val next = Count(ReplayTimeBound(at, countRows.minOf { it.first }), remaining)
                    val previous = count
                    if (previous != null && previous.remaining == remaining + 1 &&
                        namedFaints.none { next.bound.articleId in it.sourceArticleIds ||
                            it.sourceAtNanos in (previous.bound.atNanos + 1)..at }) {
                        markers += ReplayEventMarker("unnamed-${side.lowercase(java.util.Locale.ROOT)}-count:${next.bound.articleId}",
                            ReplayEventMarkerKind.FAINT, at, side, LABEL,
                            sourceArticleIds = listOf(previous.bound.articleId, next.bound.articleId),
                            faintTiming = ReplayFaintTiming.Window(previous.bound, next.bound),
                            lifecycleAnnouncement = if (side == SIDE) "An opposing Pokémon fainted!" else "Your Pokémon fainted!")
                    }
                    if (previous?.remaining != remaining) red = null
                    count = next
                    lowestCount = remaining
                }
                // Losing the last-slot proof is also a veto on an earlier, provisional HP interpretation.
                verifiedOne = remaining == 1
                if (!verifiedOne) empty = null
            }

            if (side != SIDE) continue // The older last-ball HP corroboration below is opponent-only.
            if (frame.any { row ->
                    row.articleId in duplicateConflicts || when (val p = row.payload) {
                        is ArchivedSpeciesCheckMeasured -> p.side == SIDE && p.status == "OPENED" && p.reason == "SWITCH"
                        is ArchivedActivePokemonSpeciesWitnessed -> p.side == SIDE && row.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS"
                        ArchivedGetReadyWitnessed, ArchivedAttackIncoming, ArchivedChargeMoveUsedAnnounced -> true
                        else -> false
                    }
                }) red = null

            val hpRows = frame.filter { it.sourceId == HP_SOURCE && (it.payload as? ArchivedActiveHpBarMeasured)?.side == SIDE }
            if (hpRows.isEmpty()) continue
            val row = hpRows.singleOrNull()
            val hp = row?.let {
                val p = it.payload as ArchivedActiveHpBarMeasured
                VerifiedHpFaintObservation.Hp(it.articleId, at, p.barLeft, p.barTop, p.barRight, p.barBottom,
                    p.filledFraction, p.fillColor, p.sourceWidth, p.sourceHeight, it.confidence, true)
            }?.takeIf { it.id !in duplicateConflicts && VerifiedHpFaintResolver.valid(it) }
            if (hp == null || !verifiedOne || !finalHpAllowed) {
                red = null
                continue
            }
            if (hp.fraction > 0f) {
                // With one opposing member, a later ordinary live bar is not a replacement's.
                empty = null
                red = hp.takeIf { it.color == "RED" && it.fraction <= TerminalHpWatchPolicy.MAX_RED_FRACTION }
            } else {
                val prior = red
                if (hp.color == "EMPTY" && prior != null && at - prior.at in 1..MAX_FRAME_GAP &&
                    VerifiedHpFaintResolver.near(prior, hp) && empty == null &&
                    switchTimes.none { it in prior.at..at } &&
                    namedFaints.none { it.sourceAtNanos >= prior.at || hp.id in it.sourceArticleIds }) {
                    val one = requireNotNull(count).bound
                    empty = ReplayEventMarker("unnamed-opponent-hp:${hp.id}",
                        ReplayEventMarkerKind.FAINT, at, SIDE, LABEL,
                        sourceArticleIds = listOf(one.articleId, prior.id, hp.id),
                        faintTiming = ReplayFaintTiming.ZeroHp(ReplayTimeBound(at, hp.id)),
                        lifecycleAnnouncement = "An opposing Pokémon fainted!")
                }
                red = null
            }
        }
        return markers + listOfNotNull(empty)
    }

    private const val MAX_FRAME_GAP = 600_000_000L
}
