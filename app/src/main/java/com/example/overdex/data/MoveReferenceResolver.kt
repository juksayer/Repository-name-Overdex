package com.example.overdex.data

import com.example.overdex.model.GameMasterIdentity
import com.example.overdex.model.GameMasterMove
import com.example.overdex.model.GameMasterPokemon
import com.example.overdex.model.MoveCategory
import com.example.overdex.model.MoveReferenceProvenance
import com.example.overdex.model.MoveReferenceResolution
import com.example.overdex.model.MoveReferenceResolution.Reason
import com.example.overdex.model.PokemonType

/** Resolves against the supplied loader's snapshot without consulting stored Pokémon or battle state. */
class MoveReferenceResolver(private val loader: GameMasterLoader) {
    // Group references, never overwrite a definition because a key occurs twice.
    private val byId by lazy { loader.allMoves().groupBy { it.moveId } }
    private val byName by lazy { loader.allMoves().groupBy { nameKey(it.name) } }

    /**
     * A supplied ID is exact and takes precedence over display text. Explicit constraints
     * still have to agree. No constraint or failed ID lookup can start a new name search.
     *
     * [speciesIds] contains exact Game Master species/form IDs. Multiple possible forms
     * contribute a union of pools. Null means unrestricted, an empty set permits no moves.
     * [sourceCatalogue] describes the input record only when independently known.
     */
    fun resolve(
        moveId: String? = null,
        displayName: String? = null,
        speciesIds: Set<String>? = null,
        category: MoveCategory? = null,
        type: PokemonType? = null,
        sourceCatalogue: GameMasterIdentity? = null,
    ): MoveReferenceResolution {
        val provenance = MoveReferenceProvenance(loader.identity, sourceCatalogue, moveId)
        fun unresolved(reason: Reason) = MoveReferenceResolution.Unresolved(reason, provenance)

        val matches = when {
            moveId != null -> {
                if (moveId.isBlank()) return unresolved(Reason.UNKNOWN_MOVE_ID)
                byId[moveId] ?: return unresolved(Reason.UNKNOWN_MOVE_ID)
            }
            displayName.isNullOrBlank() -> return unresolved(Reason.MISSING_IDENTIFIER)
            else -> byName[nameKey(displayName)] ?: return unresolved(Reason.UNKNOWN_DISPLAY_NAME)
        }

        val forms = speciesIds?.let { ids ->
            if (ids.isEmpty()) return unresolved(Reason.NO_MATCH_WITHIN_CONSTRAINTS)
            val known = loader.allPokemon().filter { it.speciesId in ids }
            // Discarding an unknown alternative could make a different form look decisive.
            if (ids.any { id -> known.none { it.speciesId == id } }) {
                return unresolved(Reason.UNKNOWN_SPECIES_OR_FORM)
            }
            known
        }

        val typed = if (type == null) matches else matches.filter { it.type.equals(type.name, ignoreCase = true) }
        val candidates = typed.filter { inPool(it.moveId, forms, category) }
        // A missing list cannot rule out another definition. A listed ID remains positive
        // evidence even if an unrelated category or an alternative form lacks its list.
        if (candidates.size < typed.size && forms != null && forms.any { it.missingPool(category) }) {
            return unresolved(Reason.UNKNOWN_MOVE_POOL)
        }
        return when (candidates.size) {
            0 -> unresolved(Reason.NO_MATCH_WITHIN_CONSTRAINTS)
            1 -> MoveReferenceResolution.Resolved(candidates.single(), provenance)
            else -> MoveReferenceResolution.Ambiguous(candidates.sortedBy { it.moveId }, provenance)
        }
    }

    private fun nameKey(name: String) = name.trim().lowercase()

    private fun GameMasterPokemon.missingPool(category: MoveCategory?) =
        (category != MoveCategory.CHARGED && sourceFastMoves == null) ||
            (category != MoveCategory.FAST && sourceChargedMoves == null)

    // Pool membership is explicit. A move can occur in both categories or in neither.
    private fun inPool(id: String, forms: List<GameMasterPokemon>?, category: MoveCategory?): Boolean {
        if (forms == null && category == null) return true
        return (forms ?: loader.allPokemon()).any { form ->
            when (category) {
                MoveCategory.FAST -> id in form.fastMoves
                MoveCategory.CHARGED -> id in form.chargedMoves
                null -> id in form.fastMoves || id in form.chargedMoves
            }
        }
    }
}
