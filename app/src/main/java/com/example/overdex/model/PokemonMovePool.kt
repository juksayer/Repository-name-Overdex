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
    private val extraDefinitions: Map<String, MoveReferenceResolution>,
) {
    /**
     * Reference only. A listed extra does not establish a button, an activation or damage.
     * Retain form ownership even when the ordinary lists combine several possible forms.
     * Null means no source list or no unique form. An explicit empty list stays empty.
     */
    fun extraChargedFor(speciesId: String): List<MoveReferenceResolution>? =
        forms.singleOrNull { it.speciesId == speciesId }?.extraChargedMoves?.map { extraDefinitions.getValue(it) }
}
