package com.example.overdex.battle.observation

import com.example.overdex.battle.inference.DepartureCryFaint
import com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActiveHpBarMeasured
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.BattleCryCandidatesMeasured
import com.example.overdex.battle.custody.CompleteHpBarObserved
import com.example.overdex.battle.custody.OpponentBattleResource
import com.example.overdex.battle.custody.OpponentBattleResourceCountMeasured
import com.example.overdex.battle.custody.PlayerPokeBallCountMeasured
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.inference.TeamLossResolver
import com.example.overdex.battle.inference.VerifiedHpFaintResolver
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.battle.inference.LiveTeamLossHistory
import com.example.overdex.battle.custody.TestimonyCustody

/**
 * Publishes named losses resolved from source-time team or verified HP history. Count
 * measurements already preserve unresolved losses; an entry alone is not a KO.
 * Presentation re-evaluates that same history as later evidence arrives.
 */
class PokemonFaintWitness(
    private val side: ActivePokemonSide = ActivePokemonSide.OPPONENT,
    override val observerId: ObserverId = ObserverId(
        "${side.name}_POKEMON_FAINT_WITNESS",
        ObservationSource.SCREEN_CAPTURE
    ),
    override val name: String = "${side.name} Pokémon Faint"
) : Observer {
    private var attached: MatchFaintSignals? = null

    override fun start(match: Match) {
        if (attached === match.faintSignals) return
        stop()
        match.faintSignals.attach(side, this, SourceId(observerId.id))
        attached = match.faintSignals
    }

    override fun stop() {
        attached?.detach(side, this)
        attached = null
    }
}

/** Each side has one producer and a single fixed destination, the match's evidence ledger.
 * HUD and Replay can read the recorded facts without consuming or repeating a signal. */
internal class MatchFaintSignals(
    private val custody: TestimonyCustody,
    opponentHistory: LiveTeamLossHistory = LiveTeamLossHistory(ActivePokemonSide.OPPONENT),
    private val history: () -> List<RealityArticle>,
) {
    private data class Producer(val owner: PokemonFaintWitness, val source: SourceId)
    private val producers = mutableMapOf<ActivePokemonSide, Producer>()
    private val trackers = mapOf(
        ActivePokemonSide.OPPONENT to TeamFaintTracker(ActivePokemonSide.OPPONENT, opponentHistory),
        ActivePokemonSide.PLAYER to TeamFaintTracker(ActivePokemonSide.PLAYER),
    )
    private val attachedBefore = mutableSetOf<ActivePokemonSide>()
    private val presented = mutableMapOf<ActivePokemonSide, Set<String>>()
    private val changed = mutableSetOf<ActivePokemonSide>()

    @Synchronized fun takeOpponentHudUpdate(): Set<String>? {
        return takeHudUpdate(ActivePokemonSide.OPPONENT)
    }

    @Synchronized fun takeHudUpdates(): Map<ActivePokemonSide, Set<String>> =
        changed.toList().mapNotNull { side -> takeHudUpdate(side)?.let { side to it } }.toMap()

    /** An accepted source read can be shown before its artifact/article queues finish. */
    @Synchronized fun preview(article: RealityArticle): Set<String>? {
        val side = when (val payload = article.payload) {
            is ActivePokemonSpeciesWitnessed -> payload.side
            is ActiveHpBarMeasured -> payload.side
            is CompleteHpBarObserved -> payload.side
            is PlayerPokeBallCountMeasured -> ActivePokemonSide.PLAYER
            is OpponentBattleResourceCountMeasured -> ActivePokemonSide.OPPONENT.takeIf {
                payload.resource == OpponentBattleResource.POKE_BALLS
            }
            else -> null
        } ?: return null
        val tracker = trackers.getValue(side)
        val changedReservation = tracker.preview(article)
        val immediate = tracker.previewCountOwner(article)
        if (!changedReservation && immediate == null) return null
        changed += side
        return takeHudUpdate(side, immediate)
    }

    private fun takeHudUpdate(side: ActivePokemonSide, countOwner: String? = null): Set<String>? {
        if (!changed.remove(side)) return null
        val names = trackers.getValue(side).currentFaintNames() + listOfNotNull(countOwner)
        if (names == presented[side].orEmpty()) return null
        presented[side] = names
        return names
    }

    @Synchronized fun attach(side: ActivePokemonSide, owner: PokemonFaintWitness, source: SourceId) {
        check(side !in producers) { "A faint witness is already active for ${side.name}" }
        val producer = Producer(owner, source)
        val tracker = trackers.getValue(side)
        // Restore all facts first. An old prefix must not announce a faint already
        // contradicted later in the ledger. The tracker retains its budget across reattachment.
        if (attachedBefore.add(side)) {
            history().forEach(tracker::observe)
            changed += side
        }
        producers[side] = producer
        publish(side, producer, tracker)
    }

    @Synchronized fun detach(side: ActivePokemonSide, owner: PokemonFaintWitness) {
        if (producers[side]?.owner === owner) producers.remove(side)
    }

    @Synchronized fun observe(article: RealityArticle) {
        for ((side, tracker) in trackers) {
            if (!tracker.observe(article)) continue
            changed += side
            producers[side]?.let { publish(side, it, tracker) }
        }
    }

    private fun publish(side: ActivePokemonSide, producer: Producer, tracker: TeamFaintTracker) {
        for (notice in tracker.takeReservationNotices()) {
            custody.submitTestimony(SourceId("${side.name}_LIVE_HANDOFF_RESERVATION"),
                RawTestimony("${notice.status} | ${notice.owner}"), notice.source.perceivedAt, null,
                notice.evidenceIds, requireNotNull(notice.source.monotonicTimeNanos))
        }
        for (faint in tracker.decisions()) {
            custody.submitTestimony(producer.source,
                ActivePokemonFaintedWitnessed(side, faint.speciesName, faint.speciesId, faint.basis),
                faint.sourceArticle.perceivedAt, if (faint.cryCorroborated) 0.99f else 0.96f,
                faint.evidenceReferences, requireNotNull(faint.sourceArticle.monotonicTimeNanos))
        }
    }
}

internal data class TeamFaintDecision(
    val speciesName: String,
    val speciesId: Int?,
    val evidenceReferences: List<String>,
    val cryCorroborated: Boolean,
    val basis: String,
    /** The source count/empty frame's capture clock survives delayed recognition. */
    val sourceArticle: RealityArticle,
)

/** Live adapter for the same source-time resolver used by completed Replay. */
internal class TeamFaintTracker(
    private val side: ActivePokemonSide = ActivePokemonSide.OPPONENT,
    private val history: LiveTeamLossHistory = LiveTeamLossHistory(side),
) {
    private val reservations = LiveOutgoingFaintReservations(side)
    fun preview(article: RealityArticle) = reservations.observe(article, inTimeline = false)
    fun previewCountOwner(article: RealityArticle): String? =
        history.previewSingleCount(article)?.resolved?.speciesName?.takeUnless {
            reservations.blocksIncoming(article.id.value, it)
        }
    fun takeReservationNotices() = reservations.takeNotices()

    fun currentFaintNames(): Set<String> {
        val inferred = reservations.resolutions
        val shadowedKeys = history.resolutions.flatMap { loss ->
            loss.resolvedCandidates.filter { candidate -> inferred.any { it.count.id.value == loss.lossId } ||
                reservations.blocksIncoming(loss.lossId, candidate.speciesName) }
                .map { TeamLossResolver.speciesKey(it.speciesName) }
        }.toSet()
        val independentlyFainted = (history.hpReconciliation.faints.map { it.owner } + history.terminalFaints.map { it.owner })
            .map { TeamLossResolver.speciesKey(it.speciesName) }.toSet()
        return (history.currentFaints.map { it.first.speciesName }
            .filter { TeamLossResolver.speciesKey(it) !in shadowedKeys - independentlyFainted } + inferred.map { it.owner.speciesName }).toSet()
    }

    private val deliveredOwners = mutableMapOf<String, Long>()
    private val countSlots = mutableMapOf<Int, String>()
    private val deliveredCountSources = mutableMapOf<Int, String>()
    private val cries = linkedMapOf<String, RealityArticle>()

    val resolutions get() = history.resolutions

    fun accept(article: RealityArticle): TeamFaintDecision? = acceptAll(article).firstOrNull()

    fun acceptAll(article: RealityArticle): List<TeamFaintDecision> =
        if (observe(article)) decisions() else emptyList()

    fun observe(article: RealityArticle): Boolean {
        (article.payload as? BattleCryCandidatesMeasured)?.takeIf {
            it.candidates.isNotEmpty() && it.cueKind != "FAST_MOVE_IMPACT"
        }?.let { cries[article.id.value] = article }
        val reserved = reservations.observe(article)
        return history.accept(article) || reserved
    }

    fun decisions(): List<TeamFaintDecision> {
        // A corrected provisional count must not permanently occupy its
        // future KO slot. Leave the original Article in the ledger; a later
        // independently supported loss can now receive its own source clock.
        val invalidated = deliveredCountSources.filterValues { it in history.contradictedCountIds }
        for ((slot, id) in invalidated) {
            val key = countSlots.remove(slot)
            deliveredCountSources.remove(slot)
            val at = history.source(id)?.monotonicTimeNanos
            if (key != null && at != null && deliveredOwners[key] == at) deliveredOwners.remove(key)
        }
        val reservedDecisions = reservations.resolutions.mapNotNull { faint ->
            if (!faint.committed) return@mapNotNull null
            val key = TeamLossResolver.speciesKey(faint.owner.speciesName)
            val slot = 2 - faint.afterCount
            if (slot in countSlots) return@mapNotNull null
            val at = requireNotNull(faint.count.monotonicTimeNanos)
            if (key in deliveredOwners) {
                if (deliveredOwners.getValue(key) <= at) countSlots[slot] = key
                return@mapNotNull null
            }
            if (!reserve(key, at)) return@mapNotNull null
            countSlots[slot] = key
            TeamFaintDecision(faint.owner.speciesName, faint.owner.speciesId, faint.evidenceIds, false,
                "${side.name}_LIVE_HANDOFF_COUNT_CORROBORATED", faint.count)
        }
        val countDecisions = history.resolutions.flatMap { loss ->
            if (reservations.resolutions.any { it.count.id.value == loss.lossId }) return@flatMap emptyList()
            val source = history.source(loss.lossId) ?: return@flatMap emptyList()
            val aggregate = loss.beforeCount - loss.afterCount > 1
            loss.resolvedCandidates.mapNotNull { candidate ->
                if (reservations.blocksIncoming(loss.lossId, candidate.speciesName)) return@mapNotNull null
                val key = TeamLossResolver.speciesKey(candidate.speciesName)
                val slots = (3 - loss.beforeCount) until (3 - loss.afterCount)
                if (slots.any { countSlots[it] == key }) return@mapNotNull null
                val slot = slots.firstOrNull { it !in countSlots } ?: return@mapNotNull null
                if (key in deliveredOwners) {
                    countSlots[slot] = key
                    return@mapNotNull null
                }
                if (!reserve(key, loss.sourceAtNanos)) return@mapNotNull null
                countSlots[slot] = key
                deliveredCountSources[slot] = loss.lossId
                // An aggregate confirms losses over an interval. A cry near its
                // final count cannot date or corroborate every earlier departure.
                val cry = if (aggregate) null else cries.values.filter { evidence ->
                    val at = evidence.monotonicTimeNanos ?: return@filter false
                    loss.sourceAtNanos - at in 0..CRY_CORROBORATION_WINDOW_NANOS &&
                        (evidence.payload as BattleCryCandidatesMeasured).candidates.any {
                            it.speciesId == candidate.speciesId
                        }
                }.maxByOrNull { it.monotonicTimeNanos!! }
                TeamFaintDecision(
                    speciesName = candidate.speciesName,
                    speciesId = candidate.speciesId,
                    evidenceReferences = (loss.evidenceReferences + listOfNotNull(cry?.id?.value)).distinct(),
                    cryCorroborated = cry != null,
                    basis = "${side.name}_POKE_BALL_COUNT_DECREASE" + when {
                        aggregate -> "_AGGREGATE"
                        cry != null -> "_WITH_BATTLE_CRY"
                        else -> ""
                    },
                    sourceArticle = source,
                )
            }
        }
        val hpDecisions = history.hpReconciliation.faints.mapNotNull { loss ->
            val key = TeamLossResolver.speciesKey(loss.owner.speciesName)
            if (history.resolutions.any { count -> !reservations.blocksIncoming(count.lossId, loss.owner.speciesName) && count.resolvedCandidates.any {
                    TeamLossResolver.speciesKey(it.speciesName) == key } }) return@mapNotNull null
            val source = history.source(loss.emptyArticleId) ?: return@mapNotNull null
            if (!reserve(key, loss.atNanos)) return@mapNotNull null
            TeamFaintDecision(loss.owner.speciesName, loss.owner.speciesId,
                loss.evidenceReferences, false, VerifiedHpFaintResolver.BASIS, source)
        }
        val terminalDecisions = history.terminalFaints.mapNotNull { loss ->
            val key = TeamLossResolver.speciesKey(loss.owner.speciesName)
            if (history.resolutions.any { count -> !reservations.blocksIncoming(count.lossId, loss.owner.speciesName) && count.resolvedCandidates.any {
                    TeamLossResolver.speciesKey(it.speciesName) == key } } ||
                history.hpReconciliation.faints.any { TeamLossResolver.speciesKey(it.owner.speciesName) == key }) return@mapNotNull null
            val source = history.source(loss.sourceArticleId) ?: return@mapNotNull null
            val sample = (source.payload as? com.example.overdex.battle.custody.TerminalParticleObservations)
                ?.samples?.singleOrNull { it.sourceAtNanos == loss.atNanos }
            val onset = source.payload is com.example.overdex.battle.custody.BattleCryLocalized
            if (!onset && sample == null) return@mapNotNull null
            if (!reserve(key, loss.atNanos, loss.basis == DepartureCryFaint.LAST)) return@mapNotNull null
            TeamFaintDecision(loss.owner.speciesName, loss.owner.speciesId, loss.evidenceReferences, onset, loss.basis,
                sample?.let { source.copy(perceivedAt = it.wallTimeMillis, monotonicTimeNanos = it.sourceAtNanos) } ?: source)
        }
        return reservedDecisions + countDecisions + hpDecisions + terminalDecisions
    }

    private fun reserve(owner: String, at: Long, lastActiveDeparture: Boolean = false): Boolean {
        if (owner in deliveredOwners) return false
        if (!history.faintLimits().permits(deliveredOwners.values, at, publishing = !lastActiveDeparture)) return false
        deliveredOwners[owner] = at
        return true
    }

    private companion object {
        const val CRY_CORROBORATION_WINDOW_NANOS = 5_000_000_000L
    }
}
