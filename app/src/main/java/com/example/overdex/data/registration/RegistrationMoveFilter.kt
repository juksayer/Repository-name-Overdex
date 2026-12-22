package com.example.overdex.data.registration

import com.example.overdex.model.GameMasterPokemon
import com.example.overdex.model.MoveReferenceResolution
import com.example.overdex.model.Pokemon

/** One scan may identify several possible forms, but its moves must coexist on one form. */
internal class RegistrationMoveFilter(
    private val catalogue: RegistrationCatalogue,
    private val fast: List<String>,
    private val charged: List<String>,
    private val types: Set<String>,
    private val shadow: Boolean?,
    private val partialTypes: Boolean,
) {
    enum class Status { POSSIBLE, INELIGIBLE, UNKNOWN }
    data class Match(val status: Status, val forms: List<GameMasterPokemon> = emptyList())

    // Resolve each OCR label once per scan. Keep all same-name IDs until pool membership
    // rules them out. The scan itself has no source catalogue.
    private fun candidates(name: String): Set<String> = when (
        val result = catalogue.current?.resolver?.resolve(displayName = name)
    ) {
        is MoveReferenceResolution.Resolved -> setOf(result.move.moveId)
        is MoveReferenceResolution.Ambiguous -> result.candidates.mapTo(mutableSetOf()) { it.moveId }
        else -> emptySet()
    }
    private val fastIds = fast.map(::candidates)
    private val chargedIds = charged.map(::candidates)

    fun check(pokemon: Pokemon): Match {
        val pool = pokemon.movePool
        if (catalogue.current == null) {
            // A detached text reader may recognize labels. It supplies no current definitions.
            if (catalogue.labelsOnly || pool != null) return Match(Status.UNKNOWN)
            val match = (partialTypes || types.isEmpty() || pokemon.types.map { it.name }.toSet() == types) &&
                fast.all { name -> pokemon.fastMoves.any { textKey(it.name) == textKey(name) } } &&
                charged.all { name -> pokemon.chargedMoves.any { textKey(it.name) == textKey(name) } }
            return Match(if (match) Status.POSSIBLE else Status.INELIGIBLE)
        }
        if (pool == null || pool.forms.isEmpty()) return Match(Status.UNKNOWN)

        fun accepts(ids: List<String>?, requests: List<Set<String>>): Status {
            if (requests.isEmpty()) return Status.POSSIBLE
            if (ids == null) return Status.UNKNOWN
            var unknown = false
            for (options in requests) {
                if (ids.any { it in options }) continue
                if (options.isEmpty() || ids.any { pool.definitions[it] is MoveReferenceResolution.Unresolved }) {
                    unknown = true
                } else return Status.INELIGIBLE
            }
            return if (unknown) Status.UNKNOWN else Status.POSSIBLE
        }

        val variants = pool.forms.filter { shadow == null || it.speciesName.endsWith(" (Shadow)") == shadow }
        if (variants.isEmpty()) return Match(Status.UNKNOWN)
        var incomplete = false
        val remaining = variants.filter { form ->
            val formTypes = form.types.map { it.uppercase() }.filterNot { it == "NONE" }.toSet()
            if (types.isNotEmpty() && formTypes.isNotEmpty() &&
                (if (partialTypes) !formTypes.containsAll(types) else formTypes != types)) return@filter false
            val fast = accepts(form.sourceFastMoves, fastIds)
            val charged = accepts(form.sourceChargedMoves, chargedIds)
            if (fast == Status.INELIGIBLE || charged == Status.INELIGIBLE) return@filter false
            if (fast == Status.UNKNOWN || charged == Status.UNKNOWN) incomplete = true
            true
        }
        return when {
            // Retain the known scope so an individual failed lookup can report
            // NO_MATCH_WITHIN_CONSTRAINTS instead of UNKNOWN_SPECIES_OR_FORM.
            remaining.isEmpty() -> Match(Status.INELIGIBLE, variants)
            incomplete -> Match(Status.UNKNOWN, remaining)
            else -> Match(Status.POSSIBLE, remaining)
        }
    }
}
