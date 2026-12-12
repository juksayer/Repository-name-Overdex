package com.example.overdex.battle.audio

import com.example.overdex.battle.custody.*
import com.example.overdex.battle.observation.isSideLocatedSpeciesSource
import com.example.overdex.battle.reality.RealityArticle

/** Reference selection for one battle. A guess from the microphone cannot admit its own reference. */
internal class BattleCryParticipants {
    private val selected = mutableMapOf<Int, Pair<Long, Int>>()
    private val seen = ActivePokemonSide.entries.associateWith { mutableMapOf<Int, Long>() }
    @Volatile var species: Set<Int> = emptySet()
        private set

    fun observe(article: RealityArticle) {
        val at = article.monotonicTimeNanos ?: return
        when (val p = article.payload) {
            ObservationRestartedByUser -> {
                selected.clear()
                seen.values.forEach { it.clear() }
            }
            is PlayerTeamSlotConfigured -> {
                if (article.sourceId.id != "CURRENT_TEAM_CONFIGURATION" || p.slot !in 1..3 || p.speciesId <= 0 ||
                    selected[p.slot]?.first?.let { it > at } == true) return
                selected[p.slot] = at to p.speciesId
            }
            is ActivePokemonSpeciesWitnessed -> {
                val id = p.speciesId ?: return
                if (id <= 0 || article.sourceId.id != "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" &&
                    !isSideLocatedSpeciesSource(article.sourceId.id)) return
                if (p.ocrMatchBasis != null && !p.ocrMatchBasis.startsWith("EXACT") ||
                    article.confidence?.let { it !in .80f..1f } == true) return
                val side = seen.getValue(p.side)
                side[id] = maxOf(at, side[id] ?: Long.MIN_VALUE)
                if (side.size > 3) side.remove(side.minWith(compareBy({ it.value }, { it.key })).key)
            }
            else -> return
        }
        val player = selected.values.map { it.second } + seen.getValue(ActivePokemonSide.PLAYER).keys
        species = player.distinct().take(3).toSet() + seen.getValue(ActivePokemonSide.OPPONENT).keys
    }
}
