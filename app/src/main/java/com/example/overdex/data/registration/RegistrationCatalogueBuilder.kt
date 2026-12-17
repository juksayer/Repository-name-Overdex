package com.example.overdex.data.registration

import com.example.overdex.data.GameMasterLoader
import com.example.overdex.model.Evolution
import com.example.overdex.model.GameMasterMove
import com.example.overdex.model.GameMasterPokemon
import com.example.overdex.model.Pokemon
import com.example.overdex.model.PokemonType

internal data class RegistrationLabels(val fast: List<String>, val charged: List<String>)

/** A scan begins with species candidates. Keep their separate pools until the form is known. */
fun buildRegistrationCatalogue(imported: List<Pokemon>, loader: GameMasterLoader): RegistrationCatalogue {
    val catalogue = loader.pokemonMoves
    val current = withFamilies(imported, loader.allPokemon()) { pokemon, _ ->
        val candidates = catalogue.named(pokemon.name, pokemon.id, includeVariants = true)
        catalogue.withMoves(pokemon, candidates)
    }
    // The old import can contribute spellings to OCR, never a move definition or membership.
    return RegistrationCatalogue(current, imported.associate { pokemon ->
        pokemon.id to RegistrationLabels(pokemon.fastMoves.map { it.name }, pokemon.chargedMoves.map { it.name })
    }, catalogue)
}

/** Compatibility for callers with detached rows and a single-result callback. Such a
 * callback cannot establish catalogue identity or uniqueness. Use it only for text labels. */
internal fun buildRegistrationCatalogue(
    imported: List<Pokemon>,
    reference: List<GameMasterPokemon>,
    getMove: (String) -> GameMasterMove?,
): RegistrationCatalogue {
    val labels = mutableMapOf<Int, RegistrationLabels>()
    fun names(ids: List<String>) = ids.distinct().mapNotNull { id -> getMove(id)?.takeIf { it.moveId == id }?.name }
    val species = withFamilies(imported, reference) { pokemon, forms ->
        labels[pokemon.id] = RegistrationLabels(
            names(forms.flatMap { it.fastMoves }), names(forms.flatMap { it.chargedMoves }),
        )
        pokemon.copy(fastMoves = emptyList(), chargedMoves = emptyList(), movePool = null)
    }
    return RegistrationCatalogue(species, labels)
}

private fun withFamilies(
    imported: List<Pokemon>,
    reference: List<GameMasterPokemon>,
    project: (Pokemon, List<GameMasterPokemon>) -> Pokemon,
): List<Pokemon> {
    val byId = reference.groupBy { it.speciesId }
    val byDex = reference.groupBy { it.dex }
    fun relatives(ids: List<String>): List<Evolution> = ids.mapNotNull { id ->
        byId[id]?.singleOrNull()?.let { Evolution(it.dex.toString(), it.speciesName.substringBefore(" (")) }
    }.distinctBy { it.num }
    return imported.map { pokemon ->
        val forms = byDex[pokemon.id].orEmpty()
        val base = forms.singleOrNull { textKey(it.speciesName) == textKey(pokemon.name) }
        project(pokemon.copy(
            types = base?.types?.mapNotNull { raw -> PokemonType.entries.find { it.name.equals(raw, true) } }
                ?.takeIf { it.isNotEmpty() } ?: pokemon.types,
            prevEvolutions = (pokemon.prevEvolutions + relatives(forms.mapNotNull { it.family?.parent })).distinctBy { it.num },
            nextEvolutions = (pokemon.nextEvolutions + relatives(forms.flatMap { it.family?.evolutions.orEmpty() })).distinctBy { it.num },
        ), forms)
    }
}
