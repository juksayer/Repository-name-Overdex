package com.example.overdex.battle.inference

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.audio.FastMoveReferenceMatcher
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.FastMoveSoundCandidate
import com.example.overdex.battle.custody.FastMoveSoundSearchScope
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.model.Move

/** A completed appearance can have a suggested name without a single name-confirmed attack.
 * Only raw comparisons and separately measured damage may support an audio preference.
 * Never feeds attack detection, mechanical identity, earned energy or KO attribution. */
internal object FastMovePreferenceReview {
    data class Appearance(val side: String, val species: String, val since: Long)
    private data class Sample(val at: Long, val name: String, val soundId: String, val hitId: String, val hitAt: Long)
    private const val CLIP = 1_200_000_000L
    private const val HIT_MARGIN = 450_000_000L

    fun prepare(
        articles: List<ArchivedRealityArticle>,
        pools: Map<Appearance, List<Move>>,
        actor: (String, Long) -> Appearance?,
        ordinary: (Long, Long) -> Boolean,
        validDamage: (ArchivedRealityArticle) -> Boolean,
    ): Map<Appearance, FastMovePreference> {
        val tied = pools.filterValues(FastMovePreference::sameTypeAndDuration)
        if (tied.isEmpty()) return emptyMap()
        val hits = articles.filter { row ->
            val tick = row.payload as? ArchivedActiveHpBarDamageTickMeasured ?: return@filter false
            row.monotonicTimeNanos != null && tick.beforeFraction > tick.afterFraction &&
                tick.lostFraction > 0 && validDamage(row)
        }.groupBy { (it.payload as ArchivedActiveHpBarDamageTickMeasured).damagedSide }
        val comparisons = mutableMapOf<Appearance, MutableList<Sample>>()
        for (row in articles) {
            val sound = row.payload as? ArchivedFastMoveSoundMeasured ?: continue
            val at = row.monotonicTimeNanos ?: continue
            if (!sound.audible || sound.analysisVersion != FastMoveReferenceMatcher.VERSION ||
                sound.referenceSearchScopes.size != 2 || !ordinary(at, at + CLIP - 1)) continue
            val combatants = ActivePokemonSide.entries.mapNotNull { side ->
                val active = actor(side.name, at) ?: return@mapNotNull null
                if (active != actor(side.name, at + CLIP - 1)) return@mapNotNull null
                val pool = pools[active] ?: return@mapNotNull null
                AudioPreferenceCombatant(side, active.species, active.since, pool.map { it.name })
            }
            if (combatants.size != 2) continue
            val scopes = sound.referenceSearchScopes.mapNotNull { scope ->
                val side = ActivePokemonSide.entries.singleOrNull { it.name == scope.side } ?: return@mapNotNull null
                FastMoveSoundSearchScope(side, scope.speciesName, scope.moveNames, scope.contextArticleIds)
            }
            if (scopes.size != 2) continue
            val measured = sound.referenceCandidates.map {
                FastMoveSoundCandidate(it.moveName, it.referenceSha256, it.similarity, it.changingSimilarity,
                    it.matchingOffsetNanos, it.referenceOffsetNanos, it.matchedDurationNanos)
            }
            // A missing rival cannot make another candidate win.
            if (combatants.any { c -> c.legalMoveNames.any { name -> measured.none { it.moveName == name } } }) continue
            for (choice in contextualAudioChoices(measured, combatants, sound.referenceMatchAccepted, scopes)) {
                val attacker = actor(choice.side.name, at) ?: continue
                if (attacker !in tied || choice.requiresImpactSupport) continue
                val candidate = choice.candidate
                val from = at + candidate.matchingOffsetNanos
                val through = from + candidate.matchedDurationNanos
                val onset = from - candidate.referenceOffsetNanos
                if (through > at + CLIP || onset < attacker.since || !ordinary(onset, through)) continue
                val recipient = if (choice.side == ActivePokemonSide.PLAYER) "OPPONENT" else "PLAYER"
                val hit = hits[recipient].orEmpty().singleOrNull { tick ->
                    val t = requireNotNull(tick.monotonicTimeNanos)
                    t in (from - HIT_MARGIN)..(through + HIT_MARGIN) && actor(attacker.side, t) == attacker &&
                        actor(recipient, t) == actor(recipient, at) && ordinary(minOf(t, from), maxOf(t, through))
                } ?: continue
                comparisons.getOrPut(attacker) { mutableListOf() }.add(Sample(at, candidate.moveName,
                    row.articleId, hit.articleId, requireNotNull(hit.monotonicTimeNanos)))
            }
        }
        return buildMap {
            for ((actorKey, pool) in tied) {
                val samples = comparisons[actorKey].orEmpty().sortedBy { it.at }
                // An isolated or disputed audio lead is a reason to withhold an energy guess.
                val audio = if (samples.isEmpty()) null else {
                    val name = samples.map { it.name }.distinct().singleOrNull() ?: continue
                    val first = samples.first()
                    val second = samples.firstOrNull { it.at - first.at >= CLIP && it.hitAt > first.hitAt &&
                        it.soundId != first.soundId && it.hitId != first.hitId } ?: continue
                    FastMoveAudioPreference(name,
                        listOf(first.soundId, first.hitId, second.soundId, second.hitId).map(::ArticleId))
                }
                FastMovePreference.choose(pool, audio)?.let { put(actorKey, it) }
            }
        }
    }
}
