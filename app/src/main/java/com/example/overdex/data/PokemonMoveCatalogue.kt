package com.example.overdex.data

import com.example.overdex.model.GameMasterPokemon
import com.example.overdex.model.Move
import com.example.overdex.model.MoveCategory
import com.example.overdex.model.MoveReferenceProvenance
import com.example.overdex.model.MoveReferenceResolution
import com.example.overdex.model.Pokemon
import com.example.overdex.model.PokemonMovePool
import com.example.overdex.model.PokemonType
import com.example.overdex.model.toDomainMove
import kotlin.math.abs

/** One view over a loader. Only IDs actually listed on the requested forms enter a pool. */
internal class PokemonMoveCatalogue(private val loader: GameMasterLoader) {
    val resolver = MoveReferenceResolver(loader)
    private val byDex by lazy { loader.allPokemon().groupBy { it.dex } }

    fun forms(dex: Int): List<GameMasterPokemon> = byDex[dex].orEmpty()

    fun speciesLabel(dex: Int, stored: String): String =
        if ('(' in stored && forms(dex).any { it.speciesName.equals(stored, true) })
            stored.substringBefore(" (") else stored

    // A Pokédex row can have inherited the first alternate form's name during import.
    // An unqualified catalogue entry is the ordinary form. Without one, keep all options.
    fun ordinary(dex: Int): List<GameMasterPokemon> {
        val forms = forms(dex)
        return forms.filter { '(' !in it.speciesName }.ifEmpty { forms }.filter { it.ordinaryCandidate() }
    }

    // Unspecified availability in older imports stays unknown. Do not treat a release
    // flag as a veto on explicit battle-form testimony or on a historical lookup.
    private fun GameMasterPokemon.ordinaryCandidate() = released != false && "mega" !in tags.orEmpty()

    fun registrationForms(name: String, dex: Int): List<GameMasterPokemon> =
        named(name, dex, includeVariants = true).filter { it.ordinaryCandidate() }

    fun battleForms(name: String, dex: Int? = null): List<GameMasterPokemon> {
        return named(name, dex).filter {
            (it.released != false || it.formChange != null) &&
                ("mega" !in it.tags.orEmpty() || speciesKey(it.speciesName) == speciesKey(name))
        }
    }

    fun named(name: String, dex: Int? = null, includeVariants: Boolean = false): List<GameMasterPokemon> {
        val key = speciesKey(name)
        if (key.isEmpty()) return emptyList()
        val candidates = dex?.let(::forms) ?: loader.allPokemon()
        val exact = candidates.filter { speciesKey(it.speciesName) == key }
        if (!includeVariants && exact.isNotEmpty()) return exact
        return candidates.filter { speciesKey(it.speciesName.substringBefore(" (")) == key }.ifEmpty { exact }
    }

    /** A selection is evidence from outside the catalogue, even when its ID matches. */
    fun resolveSelection(
        pokemon: Pokemon,
        category: MoveCategory,
        moveId: String? = null,
        displayName: String? = null,
    ): MoveReferenceResolution {
        val forms = pokemon.movePool?.forms.orEmpty()
        if (forms.isEmpty() || forms.any { it.dex != pokemon.id }) return MoveReferenceResolution.Unresolved(
            MoveReferenceResolution.Reason.UNKNOWN_SPECIES_OR_FORM,
            MoveReferenceProvenance(loader.identity, null, moveId),
        )
        return resolver.resolve(
            moveId = moveId, displayName = displayName, category = category,
            speciesIds = forms.mapTo(mutableSetOf()) { it.speciesId },
        )
    }

    // Room's original Kanto import spells these with both a symbol and a qualifier.
    private fun speciesKey(name: String) = name.uppercase()
        .replace("♀ (FEMALE)", "FEMALE").replace("♂ (MALE)", "MALE")
        .replace("♀", "FEMALE").replace("♂", "MALE")
        .filter { it.isLetterOrDigit() || it == '(' || it == ')' }

    fun withMoves(pokemon: Pokemon, forms: List<GameMasterPokemon>): Pokemon {
        val fastIds = forms.flatMapTo(linkedSetOf()) { it.fastMoves }
        val chargedIds = forms.flatMapTo(linkedSetOf()) { it.chargedMoves }
        // Membership and category come directly from the source arrays. Resolve each distinct
        // ID once, including missing and duplicate definitions, without searching by text.
        fun resolve(ids: Set<String>) = ids.associateWith { id ->
            resolver.resolve(moveId = id, sourceCatalogue = loader.identity)
        }
        val definitions = resolve(fastIds + chargedIds)
        val extras = resolve(forms.flatMapTo(linkedSetOf()) { it.extraChargedMoves.orEmpty() })
        fun moves(ids: Set<String>, fast: Boolean): List<Move> = ids.mapNotNull { id ->
            val move = (definitions[id] as? MoveReferenceResolution.Resolved)?.move ?: return@mapNotNull null
            val type = PokemonType.entries.singleOrNull { it.name.equals(move.type, true) } ?: return@mapNotNull null
            move.toDomainMove(type, fast, chargedCost = abs(move.energy))
        }
        return pokemon.copy(
            fastMoves = moves(fastIds, fast = true),
            chargedMoves = moves(chargedIds, fast = false),
            movePool = PokemonMovePool(loader.identity, forms, definitions, extras),
        )
    }
}
