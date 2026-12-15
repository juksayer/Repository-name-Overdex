package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.inference.TeamLossCandidate
import com.example.overdex.battle.inference.TerminalChargedFaintResolution
import com.example.overdex.battle.observation.ForcedReplacementPhrasePolicy

/** The native player-only prompt proves a forced exit, not an attack or an exact damage time. */
internal object ReplayForcedReplacementFaint {
    const val BASIS = "PLAYER_FORCED_REPLACEMENT_AFTER_LOCALIZED_CRY"
    const val SAVED_READER = "REPLAY_SAVED_REPLACEMENT_MESSAGE_READER"
    private const val S = 1_000_000_000L
    private val hash = Regex("[0-9a-f]{64}")

    internal fun crop(row: ArchivedRealityArticle): ArchivedCropCaptured? =
        (row.payload as? ArchivedCropCaptured)?.takeIf {
            row.sourceId == "FORCED_REPLACEMENT_MESSAGE_CAPTURE" && it.cropName == "ForcedReplacementMessageCrop" &&
                it.mediaType == "image/png" && it.overlayBounds == null && it.byteCount in 1..256_000 &&
                hash.matches(it.sha256) && it.artifactPath == "artifacts/crops/sha256/${it.sha256}.png" &&
                it.cropLeft >= 0 && it.cropRight in (it.cropLeft + 1)..it.sourceWidth &&
                it.cropTop >= 0 && it.cropBottom in (it.cropTop + 1)..it.sourceHeight
        }

    internal fun exact(text: String, at: Long): Boolean =
        ForcedReplacementPhrasePolicy().observe(text, at, emptyList())?.basis == "EXACT_REPLACEMENT_PROMPT"

    private data class Transition(
        val owner: ArchivedRealityArticle, val cry: ArchivedRealityArticle,
        val entry: ArchivedRealityArticle, val latestPrompt: LongRange,
    )

    private fun battle(archive: MatchArchive): List<ArchivedRealityArticle> {
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
            .groupBy { it.articleId }.values.mapNotNull { it.distinct().singleOrNull() }
            .sortedWith(compareBy({ it.monotonicTimeNanos }, { it.articleId }))
        val end = rows.lastOrNull { it.payload is ArchivedMatchEnded }?.monotonicTimeNanos ?: return emptyList()
        val start = rows.lastOrNull { it.monotonicTimeNanos!! < end && it.payload is ArchivedMatchStarted }
            ?.monotonicTimeNanos ?: return emptyList()
        return rows.filter { it.monotonicTimeNanos!! in start..end }
    }

    private fun transitions(rows: List<ArchivedRealityArticle>): List<Transition> {
        fun species(row: ArchivedRealityArticle, side: String) =
            (row.payload as? ArchivedActivePokemonSpeciesWitnessed)?.takeIf {
                it.side == side && it.speciesId != null && row.confidence?.let { score -> score in .90f..1f } == true
            }
        val player = rows.filter {
            species(it, "PLAYER") != null && it.sourceId in setOf("PLAYER_SPECIES_OVERLAY_PIPELINE", "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS")
        }
        return player.filter { it.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" }.mapNotNull { entry ->
            val entryAt = entry.monotonicTimeNanos!!
            val incoming = species(entry, "PLAYER")!!
            val cry = rows.filter { row ->
                val p = row.payload as? ArchivedBattleCryLocalized
                row.monotonicTimeNanos!! in (entryAt - 6 * S) until entryAt &&
                    row.sourceId == "LOCALIZED_BATTLE_CRY_WITNESS" && p != null &&
                    p.speciesId != incoming.speciesId && p.correlation in .95f..1f &&
                    p.referenceSha256.isNotBlank() && p.durationNanos > 0
            }.singleOrNull() ?: return@mapNotNull null
            val cryAt = cry.monotonicTimeNanos!!
            val id = (cry.payload as ArchivedBattleCryLocalized).speciesId
            val owner = player.lastOrNull { it.monotonicTimeNanos!! < cryAt } ?: return@mapNotNull null
            if (species(owner, "PLAYER")?.speciesId != id) return@mapNotNull null
            val opponent = rows.lastOrNull { it.monotonicTimeNanos!! <= cryAt && species(it, "OPPONENT") != null }
                ?: return@mapNotNull null
            if (species(opponent, "OPPONENT")?.speciesId == id ||
                player.any { it.monotonicTimeNanos!! in cryAt until entryAt &&
                    (it.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" || species(it, "PLAYER")?.speciesId != id) } ||
                rows.any { it.monotonicTimeNanos!! in owner.monotonicTimeNanos!!..entryAt &&
                    (it.payload is ArchivedObservationRestartedByUser || it.payload is ArchivedObservationSessionStoppedByUser ||
                        it.payload is ArchivedScreenIgnoredByUser || isReplayConnectionInterruption(it)) })
                return@mapNotNull null
            // A confirmed living reading on the outgoing side after the cry defeats this inference.
            if (rows.any { r ->
                    r.monotonicTimeNanos!! in (cryAt + 1) until entryAt &&
                        r.confidence?.let { it in .80f..1f } == true && when (val p = r.payload) {
                            is ArchivedActiveHpBarMeasured -> p.side == "PLAYER" && p.filledFraction > 0f &&
                                p.fillColor in setOf("GREEN", "YELLOW", "RED")
                            is ArchivedCompleteHpBarObserved -> p.side == "PLAYER" && p.liveColumns > 0 && p.status == "LIVE_COLOR"
                            else -> false
                        }
                }) return@mapNotNull null
            val window = maxOf(cryAt + 1, entryAt - 4 * S)..minOf(cryAt + 3 * S, entryAt - 1)
            Transition(owner, cry, entry, window)
        }
    }

    private fun promptCrops(rows: List<ArchivedRealityArticle>, t: Transition) =
        rows.filter { it.monotonicTimeNanos!! in t.latestPrompt && crop(it) != null }

    private fun candidateEpisodes(rows: List<ArchivedRealityArticle>): List<Pair<Transition, List<ArchivedRealityArticle>>> {
        val witnessed = validPrompts(rows)
        return transitions(rows).filterNot { t -> witnessed.any { it.monotonicTimeNanos!! in t.latestPrompt } }
            .distinctBy { it.cry.articleId }.take(3)
            .mapNotNull { t -> promptCrops(rows, t).take(8).takeIf { it.isNotEmpty() }?.let { t to it } }
    }

    internal fun candidates(archive: MatchArchive): List<List<ArchivedRealityArticle>> =
        candidateEpisodes(battle(archive)).map { it.second }

    /** An unavailable prompt is optional only when every affected appearance already has a named count-backed loss. */
    internal fun countCoversCandidateEpisodes(archive: MatchArchive): Boolean {
        val rows = battle(archive)
        val episodes = candidateEpisodes(rows)
        if (episodes.isEmpty()) return false
        val nativeCounts = rows.filter { row -> row.sourceId == "PLAYER_POKE_BALLS_WITNESS" &&
            (row.payload as? ArchivedPlayerPokeBallCountMeasured)?.maximumCount == 3 }
            .associateBy { it.articleId }
        val losses = ReplayTeamLossProjection(archive).playerCountResolutions
        val claimedLosses = hashSetOf<String>()
        return episodes.all { (transition, _) ->
            val cryAt = transition.cry.monotonicTimeNanos!!
            val entryAt = transition.entry.monotonicTimeNanos!!
            val ownerAt = transition.owner.monotonicTimeNanos!!
            val owner = transition.owner.payload as ArchivedActivePokemonSpeciesWitnessed
            val loss = losses.singleOrNull { loss ->
                val resolved = loss.resolved ?: return@singleOrNull false
                val count = nativeCounts[loss.lossId] ?: return@singleOrNull false
                loss.beforeCount - loss.afterCount == 1 &&
                    loss.sourceAtNanos in cryAt until entryAt &&
                    resolved.speciesId == owner.speciesId && resolved.appearanceAtNanos <= ownerAt &&
                    loss.evidenceReferences.any { id ->
                        val before = nativeCounts[id] ?: return@any false
                        before.monotonicTimeNanos?.let { it < count.monotonicTimeNanos!! } == true &&
                            (before.payload as ArchivedPlayerPokeBallCountMeasured).visibleCount == loss.beforeCount
                    } && rows.none { row ->
                        val witness = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@none false
                        row.monotonicTimeNanos!! in resolved.appearanceAtNanos..ownerAt &&
                            witness.side == "PLAYER" && witness.speciesId != null && witness.speciesId != owner.speciesId
                    }
            }
            loss != null && claimedLosses.add(loss.lossId)
        }
    }

    private fun validPrompts(rows: List<ArchivedRealityArticle>): List<ArchivedRealityArticle> {
        val sources = rows.filter { crop(it) != null }.associateBy { it.articleId }
        return rows.filter { r ->
            val p = r.payload as? ArchivedForcedReplacementPromptWitnessed ?: return@filter false
            val t = r.monotonicTimeNanos!!
            r.sourceId in setOf(SAVED_READER, "FORCED_REPLACEMENT_MESSAGE_WITNESS") &&
                p.rawText == p.ocr.rawText && exact(p.ocr.acceptedText, t) &&
                r.evidenceReferences.orEmpty().any { sources[it]?.monotonicTimeNanos == t }
        }
    }

    fun resolve(archive: MatchArchive): List<TerminalChargedFaintResolution> {
        val rows = battle(archive)
        val prompts = validPrompts(rows)
        if (prompts.isEmpty()) return emptyList()
        return transitions(rows).mapNotNull { t ->
            val p = prompts.firstOrNull { it.monotonicTimeNanos!! in t.latestPrompt } ?: return@mapNotNull null
            val owner = t.owner.payload as ArchivedActivePokemonSpeciesWitnessed
            // A reliable unchanged count sampled after the replacement contradicts a loss.
            val counts = rows.filter { it.sourceId == "PLAYER_POKE_BALLS_WITNESS" &&
                (it.payload as? ArchivedPlayerPokeBallCountMeasured)?.let { v ->
                    v.maximumCount == 3 && v.visibleCount in 1..3
                } == true }
            val before = counts.lastOrNull { it.monotonicTimeNanos!! < t.cry.monotonicTimeNanos!! }
                ?.payload as? ArchivedPlayerPokeBallCountMeasured
            val after = counts.firstOrNull { it.monotonicTimeNanos!! in t.entry.monotonicTimeNanos!!..(t.entry.monotonicTimeNanos + 1 * S) }
                ?.payload as? ArchivedPlayerPokeBallCountMeasured
            if (before != null && after != null && after.visibleCount >= before.visibleCount) return@mapNotNull null
            TerminalChargedFaintResolution(ActivePokemonSide.PLAYER,
                TeamLossCandidate(t.owner.articleId, t.owner.monotonicTimeNanos!!, owner.speciesName, owner.speciesId),
                p.monotonicTimeNanos!!, p.articleId,
                (listOf(t.owner.articleId, t.cry.articleId, p.articleId, t.entry.articleId) + p.evidenceReferences.orEmpty()).distinct(),
                BASIS)
        }.distinctBy { it.sourceArticleId }
    }
}
