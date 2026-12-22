package com.example.overdex.data

import com.example.overdex.model.GameMasterPokemon
import com.example.overdex.model.PokemonType

/** Live and saved evidence must meet the same bar before narrowing a bare badge. */
internal data class OpponentIconSample(
    val at: Long,
    val cropId: String,
    val types: Set<String>,
)

internal fun confirmedOpponentPair(samples: List<OpponentIconSample>): Set<String>? {
    val pairs = samples.filter { it.types.size == 2 }
    if (pairs.distinctBy { it.at }.size < 2 || pairs.distinctBy { it.cropId }.size < 2) return null
    val types = pairs.map { it.types }.distinct().singleOrNull() ?: return null
    return types.takeIf { samples.all { sample -> types.containsAll(sample.types) } }
}

/** Matching icons do not reveal Shadow status. Never narrow past a competing form or pool. */
internal fun confirmedRegionalReference(types: Set<String>, variants: List<GameMasterPokemon>): String? {
    if (types.size != 2 || types.any { type -> PokemonType.entries.none { it.name == type } }) return null
    val matching = variants.filter { entry -> entry.types.map { it.uppercase() }.toSet() == types }
    val name = matching.map { it.speciesName.removeSuffix(" (Shadow)") }.distinct().singleOrNull() ?: return null
    if (!name.endsWith(" (Alolan)") || matching.none { it.speciesName == name }) return null
    if (matching.map { it.sourceFastMoves?.toSet() to it.sourceChargedMoves?.toSet() }.distinct().size != 1) return null
    return name
}
