package com.example.overdex.battle.archive

import com.example.overdex.battle.audio.CryDepartureEvidence
import com.example.overdex.battle.audio.CryWaveformAcceptance
import com.example.overdex.battle.audio.ENDING_CRY_LOOKBACK
import com.example.overdex.battle.audio.ENDING_OVERLAPPING_CRIES
import com.example.overdex.battle.audio.LOCALIZED_CRY_CUE
import com.example.overdex.battle.observation.isSideLocatedSpeciesSource
import kotlin.math.abs

internal typealias SimultaneousSoundLookup =
    (List<ArchivedRealityArticle>, String, String, Long, Long) -> Map<String, MatchEndFastSound>

/** A last-ball cry on each side can supersede the provisional GOOD EFFORT interpretation.
 * Resolve departures on the source clock first. A missing move fit cannot veto a faint. */
internal object MatchEndSimultaneousFaint {
    const val BASIS = "SIMULTANEOUS_FINAL_DEPARTURE_CRIES"
    const val PRIOR_EMPTY_BAR = "EMPTY_BAR_BEFORE_LAST_SURVIVOR"
    private const val ENTRY = "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS"
    private const val SECOND = 1_000_000_000L
    // The overlapping-call matcher requires sample agreement on its own clip.
    // Independent captures of that same onset have slightly different origins.
    private const val SAME_ONSET = 5_000_000L
    private val ArchivedRealityArticle.at get() = requireNotNull(monotonicTimeNanos)
    private data class Departure(
        val identity: ArchivedRealityArticle, val count: ArchivedRealityArticle,
        val cry: ArchivedRealityArticle, val live: ArchivedRealityArticle, val since: Long,
    ) {
        val species = identity.payload as ArchivedActivePokemonSpeciesWitnessed
        val side get() = species.side
        val refs get() = listOf(identity.articleId, count.articleId, cry.articleId, live.articleId)
    }

    /** Input is the drained ledger in source order, including observations published after the result. */
    fun resolve(archive: MatchArchive, rows: List<ArchivedRealityArticle>, end: ArchivedRealityArticle,
        listen: SimultaneousSoundLookup?): MatchArchive? {
        if (end.sourceId != "BATTLE_INTERPRETER" || !MatchEndAttackCredit.ready(archive, requireMarker = true) ||
            rows.count { it.payload is ArchivedMatchEnded } != 1 ||
            rows.any { it.sourceId == MatchEndConcession.SOURCE } ||
            rows.none { it.articleId in end.predecessorIds && it.sourceId == "GOOD_EFFORT_WITNESS" &&
                (it.payload as? ArchivedRawText)?.value?.filter(Char::isLetter).equals("GOODEFFORT", true) }
        ) return null
        val start = rows.lastOrNull { it.at <= end.at && (it.payload == ArchivedMatchStarted ||
            it.payload == ArchivedObservationRestartedByUser || it.payload == ArchivedScreenIgnoredByUser) }?.at ?: 0L
        val battle = rows.filter { it.at in start..end.at }
        val cries = battle.filter { row ->
            val call = row.payload as? ArchivedBattleCryLocalized
            row.sourceId == CryDepartureEvidence.SOURCE && call != null &&
                call.correlation in CryWaveformAcceptance.MIN_CORRELATION..1f &&
                call.durationNanos in 1..(4 * SECOND) && call.referenceSha256.isNotBlank()
        }
        val last = cries.lastOrNull()?.at ?: return null
        if (end.at - last !in 0..ENDING_CRY_LOOKBACK) return null
        val pair = cries.takeLastWhile { last - it.at <= SAME_ONSET }
        if (pair.map { (it.payload as ArchivedBattleCryLocalized).speciesId }.distinct().size != 2 ||
            pair.none { (it.payload as ArchivedBattleCryLocalized).analysisVersion == ENDING_OVERLAPPING_CRIES } ||
            battle.any { it.at > last && continued(it) } ||
            ReplayEndingAnnouncementCrops.recentPlayerSurrender(battle, end)?.at?.let { it >= pair.first().at } == true
        ) return null
        val byId = battle.associateBy { it.articleId }
        if (byId.size != battle.size) return null
        val player = departure("PLAYER", battle, pair, byId) ?: return null
        val opponent = departure("OPPONENT", battle, pair, byId) ?: return null
        if (player.species.speciesId == opponent.species.speciesId) return null
        val at = minOf(player.cry.at, opponent.cry.at)
        val from = maxOf(player.since, opponent.since)
        val sounds = listen?.invoke(battle, player.species.speciesName, opponent.species.speciesName,
            from, at).orEmpty()
        val through = rows.maxOf { it.recordedAt }
        val revised = mutableMapOf<String, ArchivedRealityArticle>()
        val added = mutableListOf<ArchivedRealityArticle>()
        // Keep one result with its original clock and GOOD EFFORT predecessor. The gate and
        // reserved audio both reference this ID, so the end cannot depend on its own tail.
        revised[end.articleId] = end.copy(payload = ArchivedMatchEnded("DRAW"), recordedAt = through)
        val evidence = (listOf(end.articleId) + player.refs + opponent.refs).distinct()
        for ((victim, owner) in listOf(player to opponent, opponent to player)) {
            fun derive(suffix: String, source: String, payload: ArchivedTestimonyPayload, refs: List<String>) =
                victim.cry.copy(articleId = "${end.articleId}:double-${victim.side}-$suffix", sourceId = source,
                    payload = payload, sequenceNumber = null, recordedAt = through, confidence = null,
                    predecessorIds = refs.distinct(), evidenceReferences = refs.distinct())

            val losses = battle.filter { (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.side == victim.side }
            val existing = losses.filter { abs(it.at - victim.cry.at) <= SAME_ONSET }
            if (existing.size > 1 || losses.size - existing.size >= 3) return null
            val prior = existing.singleOrNull()
            if (prior != null && (prior.payload as ArchivedActivePokemonFaintedWitnessed).speciesId != victim.species.speciesId)
                return null
            // A previous count loss can have named the incoming survivor. Keep that team loss
            // at its original time. Only an independent empty bar can name its former owner.
            for (loss in losses - existing.toSet()) {
                val p = loss.payload as ArchivedActivePokemonFaintedWitnessed
                if (p.speciesId != victim.species.speciesId && !p.speciesName.equals(victim.species.speciesName, true)) continue
                if (loss.at >= victim.since || p.basis != "${victim.side}_POKE_BALL_COUNT_DECREASE") return null
                revised[loss.articleId] = earlierLoss(battle, loss, victim).copy(recordedAt = through)
            }
            val faint = derive("faint", "MATCH_END_INTERPRETER",
                ArchivedActivePokemonFaintedWitnessed(victim.side, victim.species.speciesName, victim.species.speciesId, BASIS),
                evidence).let { next ->
                    if (prior == null) next.also(added::add)
                    else next.copy(articleId = prior.articleId).also { revised[it.articleId] = it }
                }
            val old = battle.filter { (it.payload as? ArchivedFinishingHitCredited)?.faintArticleId == faint.articleId }
            val sound = sounds[owner.side]?.takeIf { fit ->
                fit.measured.excerptAtNanos in from until at &&
                    !MatchEndAttackCredit.hasLaterChargeCue(battle, fit.measured.excerptAtNanos, end.at, "FAST")
            }
            val current = old.maxByOrNull { it.recordedAt }
            val hit = current?.payload as? ArchivedFinishingHitCredited
            val matching = hit?.valid == true && hit.attackingSide == owner.side &&
                hit.attackerSpeciesName.equals(owner.species.speciesName, true) &&
                hit.damagedSide == victim.side && hit.recipientSpeciesName.equals(victim.species.speciesName, true) &&
                hit.moveSourceAtNanos in from until at
            if (matching && (sound == null || (hit.moveKind != "UNKNOWN" && hit.basis != MatchEndAttackCredit.BASIS))) continue
            if (hit?.valid == true) {
                // Honor the same revision contract as a later survival check.
                added += current.copy(articleId = "${current.articleId}:superseded", payload = hit.copy(valid = false),
                    recordedAt = through, sequenceNumber = null, predecessorIds = listOf(current.articleId),
                    evidenceReferences = (current.evidenceReferences.orEmpty() + evidence).distinct())
            }
            if (sound == null) continue
            val measured = derive("audio", "MATCH_END_AUDIO_REVIEW", sound.measured, sound.sources + faint.articleId)
            added += measured
            added += derive("credit", "FINISHING_HIT_INTERPRETER",
                ArchivedFinishingHitCredited(faint.articleId, owner.side, owner.species.speciesName,
                    victim.side, victim.species.speciesName, sound.measured.moveName, "FAST", measured.articleId,
                    BASIS, sound.measured.excerptAtNanos, at, victim.cry.articleId),
                evidence + faint.articleId + measured.articleId)
        }
        // Only time the two new credits together. Keep the decision rows and both
        // faint clocks at the departures, even when the impact can be placed earlier.
        val hits = added.mapNotNull { it.payload as? ArchivedFinishingHitCredited }.filter { it.valid }
        SimultaneousFastImpact.estimate(battle, hits, at)?.let { fit ->
            for ((i, row) in added.withIndex()) {
                val hit = row.payload as? ArchivedFinishingHitCredited ?: continue
                if (hit.valid) added[i] = row.copy(payload = hit.copy(landingAtNanos = fit.landing),
                    predecessorIds = (row.predecessorIds + fit.sources).distinct(),
                    evidenceReferences = (row.evidenceReferences.orEmpty() + fit.sources).distinct())
            }
        }
        if (added.any { it.articleId in byId }) return null
        return archive.copy(articles = archive.articles.map { row ->
            if (row.matchId == archive.matchId) revised[row.articleId] ?: row else row
        } + added, supersededDecisions = archive.supersededDecisions + revised.keys.map(byId::getValue))
    }

    private fun identity(row: ArchivedRealityArticle, side: String): ArchivedActivePokemonSpeciesWitnessed? {
        val p = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
        return p.takeIf { it.side == side && it.speciesId != null && it.speciesName.isNotBlank() &&
            row.confidence?.let { score -> score in .80f..1f } == true &&
            (isSideLocatedSpeciesSource(row.sourceId) || row.sourceId == ENTRY) }
    }

    private fun departure(side: String, rows: List<ArchivedRealityArticle>, pair: List<ArchivedRealityArticle>,
        byId: Map<String, ArchivedRealityArticle>): Departure? {
        val before = rows.takeWhile { it.at < pair.first().at }
        val count = before.lastOrNull { it.sourceId == "${side}_POKE_BALLS_WITNESS" &&
            MatchEndAttackCredit.nativeBallCount(it, side) != null } ?: return null
        if (MatchEndAttackCredit.nativeBallCount(count, side) != 1 ||
            rows.any { it.at >= count.at && (MatchEndAttackCredit.nativeBallCount(it, side) ?: 1) > 1 }) return null
        val names = before.filter { identity(it, side) != null }
        val name = names.lastOrNull() ?: return null
        val species = requireNotNull(identity(name, side))
        val since = names.drop((names.indexOfLast {
            identity(it, side)?.speciesId != species.speciesId
        } + 1).coerceAtLeast(names.indexOfLast { it.sourceId == ENTRY })).first().at
        val cry = pair.firstOrNull { (it.payload as ArchivedBattleCryLocalized).speciesId == species.speciesId } ?: return null
        val call = cry.payload as ArchivedBattleCryLocalized
        if (cry.at - since < call.durationNanos || names.any { it.at == name.at &&
                identity(it, side)?.speciesId != species.speciesId }) return null
        if (cry.evidenceReferences.orEmpty().none { id ->
            val source = byId[id] ?: return@none false
            val clip = source.payload as? ArchivedAudioCaptured ?: return@none false
            source.sourceId == "LOCALIZED_CRY_AUDIO_CAPTURE" && clip.captureSource == "PLAYBACK_POKEMON_GO" &&
                clip.cueKind == LOCALIZED_CRY_CUE && clip.mediaType == "audio/wav" &&
                cry.at - source.at in 0..(clip.durationNanos - call.durationNanos)
        }) return null
        val live = before.lastOrNull { it.at >= since && it.at >= pair.first().at - ENDING_CRY_LOOKBACK &&
            it.sourceId == "${side}_ACTIVE_HP_BAR_WITNESS" && living(it, side) } ?: return null
        return Departure(name, count, cry, live, since)
    }

    private fun living(row: ArchivedRealityArticle, side: String): Boolean {
        if (row.confidence?.let { it in .8f..1f } != true) return false
        return when (val hp = row.payload) {
            is ArchivedActiveHpBarMeasured -> hp.side == side && hp.filledFraction in 0f..1f &&
                hp.filledFraction > 0f && hp.fillColor in setOf("RED", "YELLOW", "GREEN")
            is ArchivedCompleteHpBarObserved -> hp.side == side && hp.status == "LIVE_COLOR" &&
                hp.liveColumns in 1..hp.interiorColumns
            else -> false
        }
    }

    private fun continued(row: ArchivedRealityArticle) = when (row.payload) {
        is ArchivedFastMoveUseObserved, is ArchivedChargedMoveEnergySpent, ArchivedChargeMoveUsedAnnounced,
        is ArchivedActivePokemonSpeciesWitnessed, is ArchivedForcedReplacementPromptWitnessed,
        ArchivedAttackIncoming, ArchivedGetReadyWitnessed -> true
        else -> living(row, "PLAYER") || living(row, "OPPONENT")
    }

    private fun earlierLoss(rows: List<ArchivedRealityArticle>, loss: ArchivedRealityArticle,
        survivor: Departure): ArchivedRealityArticle {
        val side = survivor.side
        val empty = rows.lastOrNull {
            val hp = it.payload as? ArchivedCompleteHpBarObserved
            it.at < loss.at && loss.at - it.at <= 4 * SECOND && hp?.side == side &&
                it.sourceId == "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" && it.confidence?.let { c -> c in .8f..1f } == true &&
                hp.status == "VISIBLE_EMPTY" && hp.liveColumns == 0 && hp.damageColumns == 0 &&
                hp.interiorColumns > 0 && hp.barLeft in 0 until hp.barRight && hp.barRight <= hp.sourceWidth &&
                hp.barTop in 0 until hp.barBottom && hp.barBottom <= hp.sourceHeight
        }
        val previous = empty?.let {
            val started = (it.payload as ArchivedCompleteHpBarObserved).appearanceStartedAtNanos ?: return@let null
            rows.lastOrNull { r -> r.at in started..it.at && identity(r, side) != null }
        }?.takeIf { badge ->
            val outgoing = badge.payload as ArchivedActivePokemonSpeciesWitnessed
            outgoing.speciesId != survivor.species.speciesId &&
                rows.none { row -> row.at > loss.at && identity(row, side)?.speciesId == outgoing.speciesId } &&
                rows.none { row -> row.at > empty.at && row.at < loss.at && (living(row, side) ||
                    identity(row, side)?.speciesId?.let { it != survivor.species.speciesId } == true) }
        }
        val outgoing = previous?.payload as? ArchivedActivePokemonSpeciesWitnessed
        val refs = listOfNotNull(survivor.identity.articleId, survivor.live.articleId, empty?.articleId, previous?.articleId)
        val prior = loss.payload as ArchivedActivePokemonFaintedWitnessed
        return loss.copy(sourceId = "MATCH_END_INTERPRETER", payload = prior.copy(
            speciesName = outgoing?.speciesName, speciesId = outgoing?.speciesId,
            basis = if (outgoing != null) PRIOR_EMPTY_BAR else prior.basis),
            evidenceReferences = (loss.evidenceReferences.orEmpty() + refs).distinct())
    }
}
