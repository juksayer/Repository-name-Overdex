package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.TeamLossCandidate
import com.example.overdex.battle.inference.TeamLossResolution
import com.example.overdex.battle.inference.qualifiedHandoffCry

/** A completed-save fallback when the last opponent returns but its native name was not reread. */
internal object ReplayLastBallReturn {
    const val SOURCE = "REPLAY_LAST_BALL_RETURN"
    private const val SECOND = 1_000_000_000L
    private data class Types(val row: ArchivedRealityArticle, val crop: ArchivedRealityArticle, val names: Set<String>) {
        val at get() = requireNotNull(row.monotonicTimeNanos)
        val ids get() = listOf(row.articleId, crop.articleId)
    }

    data class Handoff(val identity: ReplayIdentityObservation, val resolution: TeamLossResolution)

    fun recover(archive: MatchArchive, losses: List<TeamLossResolution>): Handoff? {
        val last = losses.lastOrNull()?.takeIf { it.beforeCount == 2 && it.afterCount == 1 && it.resolved == null }
            ?: return null
        val prior = losses.dropLast(1).singleOrNull()?.takeIf { it.beforeCount == 3 && it.afterCount == 2 }
            ?: return null
        val eliminated = prior.resolvedCandidates.singleOrNull()?.speciesId ?: return null
        val scope = archive.articles.filter { it.matchId == archive.matchId }
        val rows = scope.filter { it.monotonicTimeNanos != null }.sortedBy { it.monotonicTimeNanos }
        val grouped = rows.groupBy { it.articleId }
        if (grouped.values.any { it.distinct().size > 1 }) return null
        val byId = grouped.mapValues { (_, same) -> same.first() }
        fun at(row: ArchivedRealityArticle) = requireNotNull(row.monotonicTimeNanos)
        fun refs(row: ArchivedRealityArticle) = (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct()
        val count = byId[last.lossId] ?: return null
        val lossAt = at(count)
        val countBefore = last.evidenceReferences.mapNotNull(byId::get).singleOrNull { row ->
            val p = row.payload as? ArchivedOpponentBattleResourceCountMeasured
            row.sourceId == "OPPONENT_POKE_BALLS_WITNESS" && p?.resource == "POKE_BALLS" &&
                p.maximumCount == 3 && p.visibleCount == 2
        } ?: return null
        val measured = count.payload as? ArchivedOpponentBattleResourceCountMeasured ?: return null
        if (count.sourceId != "OPPONENT_POKE_BALLS_WITNESS" || measured.resource != "POKE_BALLS" ||
            measured.maximumCount != 3 || measured.visibleCount != 1 || refs(count).mapNotNull(byId::get).none { crop ->
                crop.sourceId == "OPPONENT_POKE_BALLS_CAPTURE" && at(crop) == lossAt &&
                    (crop.payload as? ArchivedCropCaptured)?.cropName == "OpponentPokeBallsCrop"
            }) return null

        val savedLoss = rows.singleOrNull { row ->
            val p = row.payload as? ArchivedActivePokemonFaintedWitnessed
            row.sourceId == "OPPONENT_POKEMON_FAINT_WITNESS" && p?.side == "OPPONENT" &&
                p.basis == "OPPONENT_POKE_BALL_COUNT_DECREASE" && p.speciesId != null &&
                row.confidence?.let { it in .90f..1f } == true &&
                at(row) == lossAt && count.articleId in refs(row)
        } ?: return null
        val outgoing = (savedLoss.payload as ArchivedActivePokemonFaintedWitnessed).speciesId ?: return null
        val named = rows.filter { row ->
            val p = row.payload as? ArchivedActivePokemonSpeciesWitnessed
            p?.side == "OPPONENT" && p.speciesId != null &&
                row.sourceId in setOf("OPPONENT_SPECIES_OVERLAY_PIPELINE", "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS",
                    "ANNOUNCEMENT_SPECIES_ROSTER_ATTRIBUTION_WITNESS")
        }
        fun species(row: ArchivedRealityArticle) =
            (row.payload as ArchivedActivePokemonSpeciesWitnessed).speciesId
        val roster = named.filter { at(it) < lossAt }.mapNotNull(::species).toSet()
        val returning = (roster - eliminated - outgoing).singleOrNull()?.takeIf { roster.size == 3 &&
            eliminated in roster && outgoing in roster } ?: return null
        val crySpecies = setOf(returning, outgoing)
        if (scope.any { row ->
                val p = row.payload
                p is ArchivedPlayerTeamSlotConfigured && p.speciesId in crySpecies ||
                    p is ArchivedActivePokemonSpeciesWitnessed && p.side == "PLAYER" && p.speciesId in crySpecies
            }) return null

        val types = rows.mapNotNull { row ->
            val p = row.payload as? ArchivedActivePokemonTypesWitnessed ?: return@mapNotNull null
            if (byId[row.articleId] != row || row.sourceId != "OPPONENT_ACTIVE_TYPE_ICONS_WITNESS" || p.side != "OPPONENT" ||
                p.basis != "POKEMON_GO_TYPE_ICON_REFERENCE_MATCH" || p.similarity !in .70f..1f ||
                p.types.size != 2 || p.types.distinct().size != 2) return@mapNotNull null
            val crop = refs(row).mapNotNull(byId::get).singleOrNull { captured ->
                val c = captured.payload as? ArchivedCropCaptured
                captured.sourceId == "OPPONENT_ACTIVE_TYPE_ICONS_CAPTURE" && at(captured) == at(row) &&
                    c?.cropName == "OpponentActiveTypeIconsCrop" && c.overlayBounds == null
            } ?: return@mapNotNull null
            Types(row, crop, p.types.toSet())
        }
        val changed = types.singleOrNull { lossAt - it.at in 1..SECOND } ?: return null
        val old = types.lastOrNull { changed.at - it.at in 1..3 * SECOND } ?: return null
        if (changed.names == old.names || at(countBefore) >= changed.at) return null
        val former = named.filter { at(it) < changed.at }.takeLastWhile { species(it) == outgoing }
        val oldIdentity = former.firstOrNull()?.takeIf { it.articleId in refs(savedLoss) } ?: return null

        // Learn the pair from two earlier native crops taken while the same
        // named actor was present. The new pair itself is not a name lookup.
        val historical = types.filter { it.at < at(oldIdentity) && it.names == changed.names }
            .mapNotNull { cue ->
                val name = named.lastOrNull { at(it) <= cue.at } ?: return@mapNotNull null
                (cue to name).takeIf { species(name) == returning && cue.at - at(name) <= 12 * SECOND }
            }
        val earlier = historical.distinctBy { it.first.crop.articleId }.takeLast(2)
        if (earlier.size != 2 || earlier[0].first.at == earlier[1].first.at) return null
        if (types.any { cue ->
                cue.at < changed.at && cue.names == changed.names &&
                    named.lastOrNull { at(it) <= cue.at }?.let { n ->
                        species(n) != returning && cue.at - at(n) <= 2 * SECOND
                    } == true
            }) return null

        fun cry(id: Int, times: LongRange, minimum: Float): Pair<ArchivedRealityArticle, ArchivedRealityArticle>? =
            rows.mapNotNull { row ->
                val p = row.payload as? ArchivedBattleCryLocalized ?: return@mapNotNull null
                if (p.speciesId != id || at(row) !in times || p.correlation < minimum ||
                    !qualifiedHandoffCry(row.sourceId, p.speciesId, p.referenceSha256, p.durationNanos, p.correlation))
                    return@mapNotNull null
                val clip = refs(row).mapNotNull(byId::get).singleOrNull {
                    val audio = it.payload as? ArchivedAudioCaptured
                    audio?.captureSource == "PLAYBACK_POKEMON_GO" &&
                        at(row) - at(it) in 0..(audio.durationNanos - p.durationNanos)
                } ?: return@mapNotNull null
                row to clip
            }.singleOrNull()
        val left = cry(outgoing, (old.at - SECOND)..changed.at, .60f) ?: return null
        val later = cry(returning, lossAt..(lossAt + 14 * SECOND), .70f) ?: return null
        val cryAt = at(later.first)
        val result = rows.singleOrNull { it.payload is ArchivedMatchEnded } ?: return null
        if (at(result) - cryAt !in 1..8 * SECOND ||
            (result.payload as ArchivedMatchEnded).result != "WIN" ||
            named.any { at(it) in changed.at..at(result) && species(it) != returning } ||
            types.any { it.at in changed.at..cryAt && it.names != changed.names } ||
            rows.any { at(it) in old.at..at(result) &&
                (it.payload is ArchivedObservationRestartedByUser ||
                    it.payload is ArchivedObservationSessionStoppedByUser || isReplayConnectionInterruption(it)) }) return null

        val known = earlier.last().second.payload as ArchivedActivePokemonSpeciesWitnessed
        val evidence = (listOf(countBefore.articleId, count.articleId, savedLoss.articleId, oldIdentity.articleId,
            prior.lossId, left.first.articleId, left.second.articleId, later.first.articleId, later.second.articleId, result.articleId) +
            changed.ids + old.ids + earlier.flatMap { it.first.ids + it.second.articleId }).distinct()
        val oldName = oldIdentity.payload as ArchivedActivePokemonSpeciesWitnessed
        val departed = TeamLossCandidate(oldIdentity.articleId, at(oldIdentity), oldName.speciesName, outgoing)
        return Handoff(
            ReplayIdentityObservation("OPPONENT", known.speciesName, returning, changed.at,
                "RECOVERED LAST OPPONENT FROM NATIVE TYPES AND CRIES", SOURCE,
                articleId = changed.row.articleId, evidenceArticleIds = evidence),
            last.copy(candidates = listOf(departed), resolved = departed,
                evidenceReferences = evidence,
                resolvedCandidates = listOf(departed)),
        )
    }
}
