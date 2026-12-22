package com.example.overdex.model

/**
 * The forms still possible for this lookup and the outcome for every ID they list.
 * Empty forms mean unknown species/form. A missing category on a form is unknown too.
 * The flat Move lists on Pokemon are candidates, never proof of a particular form.
 */
data class PokemonMovePool(
    val catalogue: GameMasterIdentity,
    val forms: List<GameMasterPokemon>,
    val definitions: Map<String, MoveReferenceResolution>,
)
