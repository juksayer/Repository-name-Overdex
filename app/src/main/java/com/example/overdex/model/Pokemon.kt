package com.example.overdex.model

/**
 * The canonical Reference Knowledge model for a Pokémon species.
 * 
 * This class contains static data about a species, including its types, move pool,
 * and base stats. It serves as the primary reference for the intelligence layer.
 */
data class Pokemon(
    val id: Int,
    val name: String,
    val types: List<PokemonType>,
    val region: String,
    val genus: String = "",

    val height: String = "",
    val weight: String = "",

    val prevEvolutions: List<Evolution> = emptyList(),
    val nextEvolutions: List<Evolution> = emptyList(),

    val fastMoves: List<Move>,
    val chargedMoves: List<Move>,
    val spriteUrl: String = "",
    val cryUrl: String = "",
    val description: String = "",
    val baseAttack: Int = 0,
    val baseDefense: Int = 0,
    val baseStamina: Int = 0,
    /** Current reference lookup only. Stored cards and their selected move labels are separate. */
    val movePool: PokemonMovePool? = null,
) {
    /** The Pokédex ID formatted with a leading hash and padding (e.g., #006). */
    val formattedId: String get() = "#${id.toString().padStart(3, '0')}"

    /**
     * Calculates the type effectiveness multipliers for this Pokémon.
     * 
     * @return A map of [PokemonType] to their damage multiplier relative to 1.0.
     */
    fun getWeaknesses(): Map<PokemonType, Double> = PokemonType.entries
        .associateWith { it.damageMultiplierAgainst(types) }
        .filterValues { it != 1.0 }
}
