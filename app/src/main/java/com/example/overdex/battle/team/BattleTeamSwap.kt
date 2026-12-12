package com.example.overdex.battle.team

import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.matchup.TypeEffectivenessEngine
import com.example.overdex.model.BinderLeague
import com.example.overdex.model.BinderRules
import com.example.overdex.model.Effectiveness
import com.example.overdex.model.OwnedPokemon
import com.example.overdex.model.Pokemon
import com.example.overdex.model.PokemonType

internal data class ReviewCard(val owned: OwnedPokemon, val species: Pokemon?)
internal data class WeaknessCover(val risk: SharedWeakness, val resists: Boolean, val moves: List<String>)

internal sealed interface SwapReview {
    data class Unavailable(val reason: String) : SwapReview
    data class Suggestion(
        val outgoing: CurrentBattleTeamMember,
        val incoming: CurrentBattleTeamMember,
        val card: OwnedPokemon,
        val kept: List<CurrentBattleTeamMember>,
        val covered: List<WeaknessCover>,
        val lostTargets: Set<PokemonType>,
        val worsenedWeaknesses: List<SharedWeakness>,
        val missingCp: List<String>,
        val incompleteCoverage: Boolean,
    ) : SwapReview
}

internal fun CurrentBattleTeam.suggestSwap(
    catalogue: GameMasterLoader,
    league: BinderLeague,
    cards: List<ReviewCard>,
): SwapReview {
    val slots = members.sortedBy { it.slot }
    if (slots.size != 3) return SwapReview.Unavailable("Save three team members to compare a swap.")
    val before = review(catalogue)
    if (before.members.any { it.types.isEmpty() }) return SwapReview.Unavailable("Confirm each team member’s form to compare its weaknesses.")
    if (before.shared.isEmpty()) return SwapReview.Unavailable("These three Pokémon have no shared weakness to cover.")

    val excluded = setOf(132, 292) // Ditto and Shedinja cannot enter Trainer Battles.
    val rules = BinderRules(league = league, excludedSpecies = excluded)
    val linkedCards = cards.associateBy { it.owned.id }
    val currentIds = slots.mapNotNull { it.ownedPokemonId }.toSet()
    val previousWeakCount = before.shared.associate { it.type to it.weak.size }
    fun targets(members: List<ReviewedMember>) = members.flatMap { member -> member.moves.flatMap { it.targets } }.toSet()
    val currentTargets = targets(before.members)
    val choices = mutableListOf<SwapReview.Suggestion>()
    for ((card, species) in cards) {
        if (card.id in currentIds || !rules.accepts(card, species)) continue
        if (card.speciesName != null && !card.speciesName.equals(species?.name, true)) continue
        val incoming = card.toTeamMember(1, species) ?: continue
        val member = incoming.reviewMember(catalogue, incoming.speciesName)
        if (member.types.isEmpty()) continue
        for ((index, outgoing) in slots.withIndex()) {
            val kept = slots.filter { it.slot != outgoing.slot }
            if ((kept.map { it.speciesId } + incoming.speciesId).distinct().size != 3) continue
            if (kept.any { it.speciesId in excluded || !league.allowsForm(it.speciesName) }) continue
            val cap = league.maxCp
            fun cpOf(slot: CurrentBattleTeamMember) = linkedCards[slot.ownedPokemonId]?.owned?.cp
            if (cap != null && kept.any { cpOf(it)?.let { cp -> cp !in 10..cap } == true }) continue
            val covered = before.shared.mapNotNull { risk ->
                if (before.members[index].name !in risk.weak) return@mapNotNull null
                val moves = member.moves.filter { risk.type in it.targets }.map { it.name }
                when (TypeEffectivenessEngine.getEffectiveness(risk.type, member.types)) {
                    Effectiveness.NOT_VERY_EFFECTIVE, Effectiveness.IMMUNE -> WeaknessCover(risk, true, moves)
                    Effectiveness.NEUTRAL -> if (moves.isEmpty()) null else WeaknessCover(risk, false, moves)
                    Effectiveness.SUPER_EFFECTIVE, Effectiveness.UNKNOWN -> null
                }
            }
            if (covered.isEmpty()) continue
            val after = before.members.toMutableList().apply { set(index, member) }
            choices += SwapReview.Suggestion(outgoing, incoming.copy(slot = outgoing.slot), card, kept, covered,
                currentTargets - targets(after), after.sharedWeaknesses().filter { it.weak.size > (previousWeakCount[it.type] ?: 0) },
                kept.filter { cap != null && cpOf(it) == null }.map { it.speciesName },
                (before.members + member).any { pokemon -> pokemon.moves.any { it.type == null } })
        }
    }
    return choices.minWithOrNull(compareByDescending<SwapReview.Suggestion> { it.covered.count { cover -> cover.resists } }
        .thenByDescending { it.covered.size }
        .thenBy { it.worsenedWeaknesses.size }.thenBy { it.lostTargets.size }
        .thenByDescending { it.card.cp ?: 0 }.thenByDescending { it.outgoing.slot }.thenBy { it.card.id })
        ?: SwapReview.Unavailable("No eligible owned card with a saved moveset reduces a shared weakness and provides cover in ${league.label}.")
}
