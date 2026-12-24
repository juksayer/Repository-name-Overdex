package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.BattleCryCandidateMeasurement
import com.example.overdex.battle.custody.BattleCryCandidatesMeasured
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.audio.BattleCryListeningCue
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.battle.timeline.observer.ObserverId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal data class DecisiveBattleCryMatch(
    val speciesId: Int,
    val similarity: Float,
    val distinctSpeciesMargin: Float,
)

/**
 * A clean acoustic result may testify to species identity. The complete ranked
 * measurement remains the primary evidence, and later visual testimony may
 * confirm or correct this provisional conclusion.
 */
internal object DecisiveBattleCryRule {
    private const val MINIMUM_SIMILARITY = 0.88f
    private const val MINIMUM_DISTINCT_SPECIES_MARGIN = 0.035f

    fun match(
        payload: BattleCryCandidatesMeasured,
        cueAtNanos: Long? = null,
        matchStartedAtNanos: Long? = null,
        excludedSpeciesIds: Set<Int> = emptySet(),
    ): DecisiveBattleCryMatch? {
        if (!BattleCryListeningCue.accepts(payload.cueKind) || payload.candidates.isEmpty()) return null
        // A departure or VS recording can remain useful audio evidence, but it
        // cannot introduce a new active combatant on this side.
        val countdown = payload.cueKind.startsWith("COUNTDOWN_")
        if (payload.cueKind != "SPECIES_ENTRY" && !countdown) return null
        // Countdown-shaped false positives can occur throughout combat as a
        // moving Pokemon crosses that crop. A real opening cry may finish its
        // short post-roll just after GO; it cannot begin tens of seconds later.
        if (countdown && (cueAtNanos == null || matchStartedAtNanos == null ||
                cueAtNanos - matchStartedAtNanos !in 0L..OPENING_AUDIO_TAIL_NANOS)) return null
        val ranked = payload.candidates.filterNot { it.speciesId in excludedSpeciesIds }
            .sortedByDescending(BattleCryCandidateMeasurement::similarity)
        if (ranked.isEmpty()) return null
        val best = ranked.first()
        val runnerUp = ranked.firstOrNull { it.speciesId != best.speciesId } ?: return null
        val margin = best.similarity - runnerUp.similarity
        if (best.similarity < MINIMUM_SIMILARITY || margin < MINIMUM_DISTINCT_SPECIES_MARGIN) return null
        return DecisiveBattleCryMatch(best.speciesId, best.similarity, margin)
    }

    private const val OPENING_AUDIO_TAIL_NANOS = 3_000_000_000L
}

class DecisiveBattleCrySpeciesWitness(
    override val observerId: ObserverId = ObserverId(
        "DECISIVE_BATTLE_CRY_SPECIES_WITNESS",
        ObservationSource.AUDIO_CAPTURE,
    ),
    override val name: String = "Decisive Battle Cry Species",
) : Observer {
    private var scope: CoroutineScope? = null

    override fun start(match: Match) {
        if (scope != null) return
        val sourceId = SourceId(observerId.id)
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                val history = BattleCryEntryHistory(match.faintHistoryCache)
                val speciesNames = mutableMapOf<Int, String>()
                match.articles.collect { article ->
                    history.observe(article)
                    val candidates = article.payload as? BattleCryCandidatesMeasured ?: return@collect
                    if (article.sourceId.id != BattleCryListeningCue.candidateWitnessId) return@collect
                    val cueAt = article.monotonicTimeNanos ?: return@collect
                    if (!match.battleHasStartedAt(cueAt)) return@collect
                    val matchStartedAtNanos = match.matchStarted.replayCache.firstOrNull()?.monotonicTimeNanos
                    val possibleSides = candidates.candidates.map { it.speciesId }.distinct().associateWith { id ->
                        val name = speciesNames[id] ?: match.pokemonKnowledge.getPokemonById(id)?.name
                            ?.also { speciesNames[id] = it }
                        name?.let { history.possibleSides(it, cueAt) } ?: ActivePokemonSide.entries.toSet()
                    }
                    val decisive = DecisiveBattleCryRule.match(
                        candidates,
                        cueAtNanos = cueAt,
                        matchStartedAtNanos = matchStartedAtNanos,
                        excludedSpeciesIds = possibleSides.filterValues { it.isEmpty() }.keys,
                    ) ?: return@collect
                    val species = match.pokemonKnowledge.getPokemonById(decisive.speciesId) ?: return@collect
                    val eligibleSides = possibleSides.getValue(decisive.speciesId)
                    // A shared cry cannot identify its trainer while both
                    // copies remain possible, including at the opening.
                    val side = eligibleSides.singleOrNull() ?: return@collect

                    match.custody.submitTestimony(
                        sourceId = sourceId,
                        payload = ActivePokemonSpeciesWitnessed(side, species.name, species.id),
                        timestamp = article.perceivedAt,
                        confidence = decisive.similarity,
                        evidenceReferences = (listOf(article.id.value) + history.evidenceAt(cueAt)).distinct(),
                        monotonicTimeNanos = article.monotonicTimeNanos ?: System.nanoTime(),
                    )
                }
            }
        }
    }

    override fun stop() {
        scope?.cancel("Decisive battle cry species witness stopped")
        scope = null
    }
}
