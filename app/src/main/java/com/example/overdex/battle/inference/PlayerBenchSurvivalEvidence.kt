package com.example.overdex.battle.inference

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedPlayerBenchHpMeasured
import com.example.overdex.battle.archive.ArchivedPlayerTeamConfiguration
import com.example.overdex.battle.archive.ArchivedPlayerTeamSlotConfigured
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.observation.BattleWitnessContracts

/** Require the same native crop and owned roster member that the live reader used. */
internal object PlayerBenchSurvivalEvidence {
    fun cropSource(sourceId: String): Boolean = sourceId == BattleWitnessContracts.playerInactiveUpperHpBarCapture.witnessId ||
        sourceId == BattleWitnessContracts.playerInactiveLowerHpBarCapture.witnessId

    fun observations(rows: List<ArchivedRealityArticle>): List<TeamLossObservation.BenchAlive> {
        if (rows.none { it.payload is ArchivedPlayerBenchHpMeasured }) return emptyList()
        val unique = rows.groupBy { it.articleId }.mapNotNull { (id, copies) ->
            copies.distinct().singleOrNull()?.let { id to it }
        }.toMap()
        val ordered = unique.values.filter { it.monotonicTimeNanos != null }.sortedBy { it.monotonicTimeNanos }
        val start = ordered.firstOrNull { it.payload is ArchivedMatchStarted }?.monotonicTimeNanos ?: return emptyList()
        val end = ordered.firstOrNull { row ->
            row.monotonicTimeNanos!! >= start && when (row.payload) {
                is ArchivedMatchEnded, ArchivedObservationRestartedByUser,
                ArchivedObservationSessionStoppedByUser, ArchivedScreenIgnoredByUser -> true
                else -> false
            }
        }?.monotonicTimeNanos ?: Long.MAX_VALUE
        val setup = ArchivedPlayerTeamConfiguration(ordered)
        val selection = setup.recordsAt(start)
        if (selection.map { (it.payload as ArchivedPlayerTeamSlotConfigured).slot }.toSet() != setOf(1, 2, 3) ||
            selection.any { it.sourceId != "CURRENT_TEAM_CONFIGURATION" } ||
            selection.map { it.monotonicTimeNanos }.distinct().size != 1) return emptyList()
        val selected = selection.map { it.payload as ArchivedPlayerTeamSlotConfigured }
        val owned = selected.mapNotNull { it.ownedPokemon }
        if (owned.size != 3 || owned.any { it.ownedPokemonId.isBlank() || it.cp == null || it.cp <= 0 } ||
            owned.map { it.ownedPokemonId }.distinct().size != 3) return emptyList()

        return ordered.mapNotNull { row ->
            val bench = row.payload as? ArchivedPlayerBenchHpMeasured ?: return@mapNotNull null
            val at = requireNotNull(row.monotonicTimeNanos)
            val (capture, reader) = when (bench.screenSlot) {
                0 -> BattleWitnessContracts.playerInactiveUpperHpBarCapture to BattleWitnessContracts.playerInactiveUpperHpBar
                1 -> BattleWitnessContracts.playerInactiveLowerHpBarCapture to BattleWitnessContracts.playerInactiveLowerHpBar
                else -> return@mapNotNull null
            }
            if (row.sourceId != reader.witnessId || at !in start until end ||
                !bench.filledFraction.isFinite() || bench.filledFraction <= 0f || bench.filledFraction > 1f ||
                bench.speciesId <= 0 || bench.speciesName.isBlank() || setup.recordsAt(at) != selection) return@mapNotNull null
            val owner = selection.singleOrNull { (it.payload as ArchivedPlayerTeamSlotConfigured).slot == bench.teamSlot }
                ?: return@mapNotNull null
            val member = owner.payload as ArchivedPlayerTeamSlotConfigured
            val card = member.ownedPokemon ?: return@mapNotNull null
            if (member.speciesId != bench.speciesId || card.speciesId != bench.speciesId ||
                !member.speciesName.equals(bench.speciesName, true) || card.cp != bench.cp ||
                card.ownedPokemonId != bench.ownedPokemonId || owned.count { it.cp == bench.cp } != 1 ||
                selected.count { it.speciesId == bench.speciesId ||
                    TeamLossResolver.speciesKey(it.speciesName) == TeamLossResolver.speciesKey(bench.speciesName) } != 1
            ) return@mapNotNull null
            val refs = (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct()
            if (owner.articleId !in refs) return@mapNotNull null
            val images = refs.mapNotNull(unique::get).filter { it.payload is ArchivedCropCaptured }
            val current = images.singleOrNull { it.monotonicTimeNanos == at } ?: return@mapNotNull null
            val earlier = images.singleOrNull { it.monotonicTimeNanos?.let { time ->
                time >= start && at - time in 1..1_000_000_000L
            } == true } ?: return@mapNotNull null
            if (images.size != 2 || owner.matchId != row.matchId || current.perceivedAt != row.perceivedAt ||
                images.any { image ->
                    val crop = image.payload as ArchivedCropCaptured
                    image.matchId != row.matchId || image.sourceId != capture.witnessId ||
                        crop.cropName != capture.crop.cropName || crop.mediaType != "image/png" ||
                        crop.byteCount <= 0 || !SHA256.matches(crop.sha256) || crop.statusBarRows != 0 ||
                        crop.overlayBounds != null || crop.cropLeft !in 0 until crop.cropRight ||
                        crop.cropRight > crop.sourceWidth || crop.cropTop !in 0 until crop.cropBottom ||
                        crop.cropBottom > crop.sourceHeight
                }) return@mapNotNull null

            TeamLossObservation.BenchAlive(row.articleId, at, member.speciesName, member.speciesId,
                listOf(owner.articleId, earlier.articleId, current.articleId))
        }
    }

    private val SHA256 = Regex("[a-f0-9]{64}")
}
