package com.example.overdex.battle.team

import com.example.overdex.battle.custody.PlayerTeamSlotConfigured
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.model.OwnedPokemon

/** Keep punctuation and symbols: two nicknames can differ by a single stroke. */
internal fun nicknameKey(text: String?) = text.orEmpty().filterNot(Char::isWhitespace).lowercase()

internal fun selectedNicknameOwner(text: String, configurations: Collection<RealityArticle>): RealityArticle? {
    val key = nicknameKey(text)
    if (key.isEmpty() || configurations.size != 3 ||
        configurations.map { it.monotonicTimeNanos }.distinct().size != 1) return null
    val members = configurations.map { it.payload as? PlayerTeamSlotConfigured ?: return null }
    if (members.map { it.slot }.toSet() != setOf(1, 2, 3) || members.any { nicknameKey(it.speciesName) == key }) return null
    return configurations.singleOrNull {
        val member = it.payload as PlayerTeamSlotConfigured
        val card = member.ownedPokemon
        card != null && card.speciesId == member.speciesId &&
            (card.speciesName == null || card.speciesName.equals(member.speciesName, true)) &&
            nicknameKey(card.nickname) == key
    }
}

internal data class PartyNicknameQuestion(
    val matchId: String, val attempt: Long, val slot: Int, val text: String,
    val cropId: String, val team: CurrentBattleTeam, val cards: List<OwnedPokemon>,
) {
    fun stillApplies(current: CurrentBattleTeam) = current.members.size == team.members.size && team.members.all { old ->
        val now = current.members.singleOrNull { it.slot == old.slot }
        if (old.slot == slot) old == now else old.copy(ownedPokemonId = now?.ownedPokemonId) == now
    }
}

internal fun partyNicknameCards(text: String, member: CurrentBattleTeamMember?, cards: List<OwnedPokemon>): List<OwnedPokemon> {
    val key = nicknameKey(text)
    if (key.isEmpty() || text.length > 32 || text.any(Char::isISOControl) ||
        Regex("""(?i)^(?:CP\s*)?\d+$""").matches(text.trim())) return emptyList()
    val compatible = cards.filter { card ->
        member == null || (card.speciesId == member.speciesId &&
            (card.speciesName.isNullOrBlank() || card.speciesName.equals(member.speciesName, true)) &&
            (member.ownedPokemonId == null || member.ownedPokemonId == card.id))
    }
    val named = compatible.filter { nicknameKey(it.displayName) == key }
    if (named.isNotEmpty()) return named
    if (member == null || cards.any { nicknameKey(it.displayName) == key }) return emptyList()
    return compatible.filter { it.displayName.isNullOrBlank() }
}
