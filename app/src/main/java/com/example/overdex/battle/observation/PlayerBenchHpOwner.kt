package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.PlayerTeamSlotConfigured
import com.example.overdex.battle.reality.RealityArticle

/** A card's source-frame CP can identify a member of a fully linked team. */
internal object PlayerBenchHpOwner {
    private val cpHeader = Regex("CP\\s*([1-9][0-9]{0,4})", RegexOption.IGNORE_CASE)

    fun cpFromHeader(text: String): Int? = cpHeader.matchEntire(text.trim())
        ?.groupValues?.get(1)?.toIntOrNull()

    fun resolve(cp: Int, configured: Collection<RealityArticle>): RealityArticle? {
        val cards = configured.mapNotNull { row ->
            if (row.sourceId.id != "CURRENT_TEAM_CONFIGURATION") return@mapNotNull null
            val slot = row.payload as? PlayerTeamSlotConfigured ?: return@mapNotNull null
            val card = slot.ownedPokemon ?: return@mapNotNull null
            if (card.speciesId != slot.speciesId || card.speciesName?.equals(slot.speciesName, true) == false ||
                card.ownedPokemonId.isBlank() ||
                card.cp?.let { it > 0 } != true) return@mapNotNull null
            Triple(row, slot, card)
        }
        if (cards.size != 3 || cards.map { it.second.slot }.toSet() != setOf(1, 2, 3) ||
            cards.map { it.third.ownedPokemonId }.distinct().size != 3) return null
        // All three entries come from one team selection. Do not mix an older
        // card with slots from a replacement team still being published.
        if (cards.map { it.first.monotonicTimeNanos }.distinct().singleOrNull() == null) return null
        return cards.singleOrNull { it.third.cp == cp }?.first
    }
}
