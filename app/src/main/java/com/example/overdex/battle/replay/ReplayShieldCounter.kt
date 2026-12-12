package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.audio.DepartureMoveSoundMatcher
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** The offset is a reference excerpt inside the clip. It is not the attack start or a measured HP tick. */
@Serializable
data class ReplayCryOverlapEffect(val cryArticleId: String, val repeatArticleId: String, val effect: ReplayMixedAudioCandidate)

internal object ReplayShieldCounter {
    const val BASIS = "FAST_EFFECT_OVERLAPPING_CONFIRMED_DEPARTURE_AFTER_BLOCK"
    private const val S = 1_000_000_000L

    data class Search(val cry: ArchivedRealityArticle, val repeat: ArchivedRealityArticle, val moves: Set<String>)

    fun searches(rows: List<ArchivedRealityArticle>, blocks: Set<Long>): Map<String, Search> {
        if (blocks.isEmpty()) return emptyMap()
        val byId = rows.associateBy { it.articleId }
        val requests = rows.mapNotNull { row ->
            val repeat = row.payload as? ArchivedRepeatCryDepartureCandidate ?: return@mapNotNull null
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            if (repeat.side != "OPPONENT" || blocks.none { at-it in 1..4*S }) return@mapNotNull null
            val cry = repeat.cryOccurrenceIds.mapNotNull(byId::get).singleOrNull { original ->
                val p = original.payload as? ArchivedBattleCryLocalized
                original.monotonicTimeNanos == at && p?.speciesId == repeat.speciesId && p.correlation in .80f..1f
            } ?: return@mapNotNull null
            val clip = cry.evidenceReferences.orEmpty().mapNotNull(byId::get).singleOrNull {
                it.sourceId == "LOCALIZED_CRY_AUDIO_CAPTURE" && (it.payload as? ArchivedAudioCaptured)?.cueKind == "LOCALIZED_CRY"
            } ?: return@mapNotNull null
            val identified = rows.filter { it.payload is ArchivedFastMoveIdentified && it.monotonicTimeNanos?.let { t -> t <= at } == true }
                .groupBy { (it.payload as ArchivedFastMoveIdentified).side }
            val names = listOf("PLAYER", "OPPONENT").map { side ->
                val last = identified[side]?.maxByOrNull { it.monotonicTimeNanos!! } ?: return@mapNotNull null
                (last.payload as ArchivedFastMoveIdentified).moveName
            }.toSet()
            if (names.size != 2) null else clip.articleId to Search(cry, row, names)
        }
        return requests.groupBy({ it.first }, { it.second }).mapNotNull { (clip, matches) ->
            matches.distinct().singleOrNull()?.let { clip to it }
        }.toMap()
    }

    fun measure(search: Search, clip: ArchivedRealityArticle, samples: ShortArray, refs: List<ReplayAudioReference>): ReplayCryOverlapEffect? {
        val cry = search.cry.payload as ArchivedBattleCryLocalized
        val effect = DepartureMoveSoundMatcher.measure(
            samples, cry.speciesId, cry.referenceSha256, search.cry.monotonicTimeNanos!!,
            clip.articleId, (clip.payload as ArchivedAudioCaptured).sha256,
            clip.monotonicTimeNanos!!, search.moves, refs,
        ) ?: return null
        return ReplayCryOverlapEffect(search.cry.articleId, search.repeat.articleId, effect)
    }

    fun associate(effects: List<ReplayCryOverlapEffect>, rows: List<ArchivedRealityArticle>, blocks: Collection<ArchivedRealityArticle>,
                  knockouts: List<ReplayKnockout>, actor: (String, Long) -> ReplayCombatant?,
                  appearance: (String, Long) -> Long, knownMove: (String, Long) -> String?,
                  enemyMoves: (String, Long) -> List<com.example.overdex.model.Move>,
                  singleHit: (ArchivedRealityArticle) -> Boolean, sameExchange: (Long,Long) -> Boolean): List<ReplayFinishingFastAssociation> {
        if (effects.isEmpty()) return emptyList()
        val byId = rows.associateBy { it.articleId }
        val requests = searches(rows, blocks.mapNotNull { it.monotonicTimeNanos }.toSet())
        return effects.mapNotNull { recovered ->
            val sound = recovered.effect
            val clipId = sound.fragments.map { it.articleId }.distinct().singleOrNull() ?: return@mapNotNull null
            val request = requests[clipId] ?: return@mapNotNull null
            val at = request.cry.monotonicTimeNanos!!
            if (request.cry.articleId != recovered.cryArticleId || request.repeat.articleId != recovered.repeatArticleId ||
                sound.fragments.size < 2 || sound.fragments.any { it.correlation !in .80f..1f } ||
                abs(sound.estimatedOnsetNanos-at) > 100_000_000L) return@mapNotNull null
            val block = blocks.distinctBy { it.articleId }.singleOrNull { at-it.monotonicTimeNanos!! in 1..4*S } ?: return@mapNotNull null
            val blockAt = block.monotonicTimeNanos!!
            val owner = actor("PLAYER",at) ?: return@mapNotNull null
            val target = actor("OPPONENT",at) ?: return@mapNotNull null
            val moves = enemyMoves("OPPONENT", at)
            if (owner.speciesId == null || owner.speciesId == target.speciesId || target.speciesId != (request.cry.payload as ArchivedBattleCryLocalized).speciesId ||
                !knownMove("PLAYER",at).equals(sound.moveName,true) || moves.isEmpty() || moves.any { it.name.equals(sound.moveName,true) }) return@mapNotNull null
            if (listOf("PLAYER","OPPONENT").any { appearance(it,blockAt) != appearance(it,at) }) return@mapNotNull null
            val resumed = rows.lastOrNull { row ->
                val tick = row.payload as? ArchivedActiveHpBarDamageTickMeasured
                tick?.damagedSide == "PLAYER" && tick.afterFraction > 0 && row.monotonicTimeNanos!! in (blockAt+1)..at && singleHit(row)
            } ?: return@mapNotNull null
            if (!sameExchange(resumed.monotonicTimeNanos!!,at)) return@mapNotNull null
            val loss = knockouts.singleOrNull { it.side == "OPPONENT" && it.speciesName.equals(target.speciesName,true) &&
                it.appearanceAtNanos == appearance("OPPONENT",at) && it.verifiedPokeBallsAfter in 1..2 &&
                it.sourceArticleIds.isNotEmpty() && it.recordedAtNanos >= at && (it.replacementAtNanos == null || at < it.replacementAtNanos) } ?: return@mapNotNull null
            val capture = byId[clipId]?.monotonicTimeNanos ?: return@mapNotNull null
            if (capture !in (blockAt+1)..at) return@mapNotNull null
            ReplayFinishingFastAssociation("PLAYER",owner.speciesName,"OPPONENT",target.speciesName,loss.appearanceAtNanos,
                sound.moveName, at, capture, loss.recordedAtNanos, listOf(clipId), listOf(clipId,block.articleId,resumed.articleId),
                (loss.sourceArticleIds + listOf(recovered.cryArticleId,recovered.repeatArticleId)).distinct(), appearance("PLAYER",at),
                basis = BASIS, departedBy = ReplayTimeBound(at, recovered.cryArticleId))
        }
    }
}
