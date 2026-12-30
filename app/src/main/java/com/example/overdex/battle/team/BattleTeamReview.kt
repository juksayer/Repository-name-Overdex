package com.example.overdex.battle.team

import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.PokemonFormReference
import com.example.overdex.data.matchup.TypeEffectivenessEngine
import com.example.overdex.model.Effectiveness
import com.example.overdex.model.PokemonType

internal data class ReviewedMove(val name: String, val type: PokemonType?, val targets: List<PokemonType>)
internal data class ReviewedMember(val name: String, val types: List<PokemonType>, val moves: List<ReviewedMove>)
internal data class SharedWeakness(val type: PokemonType, val weak: List<String>, val resists: List<String>)
internal data class BattleTeamReview(val members: List<ReviewedMember>, val shared: List<SharedWeakness>)

internal fun CurrentBattleTeam.review(catalogue: GameMasterLoader): BattleTeamReview {
    val members = members.sortedBy { it.slot }.map { slot ->
        val label = if (this.members.count { it.speciesName == slot.speciesName } > 1)
            "${slot.speciesName} (slot ${slot.slot})" else slot.speciesName
        slot.reviewMember(catalogue, label)
    }
    return BattleTeamReview(members, members.sharedWeaknesses())
}

internal fun List<ReviewedMember>.sharedWeaknesses(): List<SharedWeakness> = PokemonType.entries.mapNotNull { attack ->
    val byEffect = filter { it.types.isNotEmpty() }.groupBy {
        TypeEffectivenessEngine.getEffectiveness(attack, it.types)
    }
    val weak = byEffect[Effectiveness.SUPER_EFFECTIVE].orEmpty()
    if (weak.size < 2) return@mapNotNull null
    val resists = byEffect[Effectiveness.NOT_VERY_EFFECTIVE].orEmpty() + byEffect[Effectiveness.IMMUNE].orEmpty()
    SharedWeakness(attack, weak.map { it.name }, resists.map { it.name })
}

internal fun CurrentBattleTeamMember.reviewMember(catalogue: GameMasterLoader, label: String): ReviewedMember {
    val candidates = catalogue.allPokemon().filter { it.dex == speciesId }
    val reference = PokemonFormReference.byName(speciesName, candidates)
    // Bare names such as Gourgeist can have several catalogue entries. Use
    // their common typing only when all matching forms agree.
    val namedTypes = when {
        reference == null -> emptyList()
        reference.speciesName.equals(speciesName, true) -> reference.types
        else -> candidates.filter { it.speciesName.substringBefore(" (").equals(speciesName, true) }
            .map { it.types }.distinct().singleOrNull().orEmpty()
    }
    val types = namedTypes.mapNotNull { value ->
        PokemonType.entries.find { it.name.equals(value, ignoreCase = true) }
    }
    fun move(name: String, fast: Boolean): ReviewedMove {
        val pool = if (fast) reference?.fastMoves else reference?.chargedMoves
        val matches = catalogue.ordinaryMoveDefinitions.filter {
            it.name.equals(name, ignoreCase = true) && (it.energy == 0) == fast
        }
        // Prefer the form's version of the move (some names have multiple entries).
        val applicable = matches.filter { pool?.contains(it.moveId) == true }.ifEmpty { matches }
        val typeName = applicable.map { it.type }.distinct().singleOrNull()
        val type = PokemonType.entries.find { it.name.equals(typeName, ignoreCase = true) }
            ?.takeUnless { name.equals("Hidden Power", ignoreCase = true) }
        val targets = PokemonType.entries.filter { defender ->
            type != null && applicable.all { it.power > 0 } && type in defender.getWeaknesses()
        }
        return ReviewedMove(name, type, targets)
    }
    return ReviewedMember(label, types, listOf(move(fastMoveName, true)) + chargedMoveNames.map { move(it, false) })
}
