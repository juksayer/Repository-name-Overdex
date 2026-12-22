package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.data.OpponentIconSample
import com.example.overdex.data.confirmedOpponentPair
import com.example.overdex.data.confirmedRegionalReference
import com.example.overdex.model.GameMasterPokemon
import com.example.overdex.model.PokemonType

internal data class ReplayOpponentTypes(val row: ArchivedRealityArticle, val crop: ArchivedRealityArticle, val names: Set<String>) {
    val at get() = requireNotNull(row.monotonicTimeNanos)
    val ids get() = listOf(row.articleId, crop.articleId)
}

/** Check the native icon source and its capture clock before using a reading for either decision. */
internal fun verifiedOpponentTypes(
    rows: List<ArchivedRealityArticle>,
    byId: Map<String, ArchivedRealityArticle>,
): List<ReplayOpponentTypes> {
    fun at(row: ArchivedRealityArticle) = requireNotNull(row.monotonicTimeNanos)
    fun refs(row: ArchivedRealityArticle) = (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct()
    return rows.mapNotNull { row ->
        val p = row.payload as? ArchivedActivePokemonTypesWitnessed ?: return@mapNotNull null
        if (byId[row.articleId] != row || row.sourceId != "OPPONENT_ACTIVE_TYPE_ICONS_WITNESS" || p.side != "OPPONENT" ||
            p.basis != "POKEMON_GO_TYPE_ICON_REFERENCE_MATCH" || p.similarity !in .70f..1f ||
            p.types.size !in 1..2 || p.types.distinct().size != p.types.size) return@mapNotNull null
        val crop = refs(row).mapNotNull(byId::get).singleOrNull { captured ->
            val c = captured.payload as? ArchivedCropCaptured
            captured.sourceId == "OPPONENT_ACTIVE_TYPE_ICONS_CAPTURE" && at(captured) == at(row) &&
                c?.cropName == "OpponentActiveTypeIconsCrop" && c.overlayBounds == null
        } ?: return@mapNotNull null
        ReplayOpponentTypes(row, crop, p.types.toSet())
    }
}

data class ReplayRegionalForm(
    val referenceName: String,
    val types: List<PokemonType>,
    val evidenceArticleIds: List<String>,
)

/** Reusable evidence, bound to the resolved opponent track only after any entry corrections. */
class ReplayRegionalForms private constructor(
    private val readings: List<ReplayOpponentTypes>,
    private val candidates: Map<Pair<Int, Set<String>>, String>,
) {
    internal fun referencesFor(name: String): List<String> = candidates.values.filter {
        it.substringBefore(" (").equals(name, ignoreCase = true)
    }.distinct()

    internal fun byAppearance(
        ownerAt: (Long) -> ReplayIdentityObservation?,
        appearanceStartAt: (Long) -> Long,
    ): Map<Long, ReplayRegionalForm> {
        val owned = readings.mapNotNull { reading ->
            val owner = ownerAt(reading.at) ?: return@mapNotNull null
            reading to owner
        }
        return owned.groupBy { (reading, _) -> appearanceStartAt(reading.at) }.mapNotNull { (start, group) ->
            val samples = group.map { it.first }
            val pairs = samples.filter { it.names.size == 2 }
            val types = confirmedOpponentPair(samples.map { OpponentIconSample(it.at, it.crop.articleId, it.names) })
                ?: return@mapNotNull null
            val dex = group.map { it.second.speciesId }.distinct().singleOrNull() ?: return@mapNotNull null
            val name = candidates[dex to types] ?: return@mapNotNull null
            if (group.any { !it.second.speciesName.equals(name.substringBefore(" ("), true) }) return@mapNotNull null
            start to ReplayRegionalForm(name, types.map(PokemonType::valueOf), pairs.flatMap { it.ids }.distinct())
        }.toMap()
    }

    companion object {
        internal fun read(archive: MatchArchive, catalogue: () -> List<GameMasterPokemon>): ReplayRegionalForms? {
            val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
            if (rows.none { it.payload is ArchivedActivePokemonTypesWitnessed }) return null
            val byId = rows.groupBy { it.articleId }.mapNotNull { (id, records) ->
                records.distinct().singleOrNull()?.let { id to it }
            }.toMap()
            val readings = verifiedOpponentTypes(rows, byId).sortedBy { it.at }
            val pairs = readings.filter { it.names.size == 2 }.groupBy { it.names }
                .filterValues { samples -> samples.distinctBy { it.at }.size >= 2 }.keys
            if (pairs.isEmpty()) return null
            // Icons can distinguish a region, never Shadow status. An indistinguishable
            // base form or a second regional form must leave the choice open.
            val candidates = catalogue().groupBy { entry ->
                entry.dex to entry.types.map { it.uppercase() }.toSet()
            }.mapNotNull { (key, variants) ->
                if (key.second !in pairs) return@mapNotNull null
                val name = confirmedRegionalReference(key.second, variants) ?: return@mapNotNull null
                key to name
            }.toMap()
            return if (candidates.isEmpty()) null else ReplayRegionalForms(readings, candidates)
        }
    }
}
