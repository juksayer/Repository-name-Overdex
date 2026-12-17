package com.example.overdex.data

import com.example.overdex.model.Move
import com.example.overdex.model.MoveCategory
import com.example.overdex.model.MoveReferenceResolution
import com.example.overdex.model.Pokemon
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/** A complete pool can still contain several definitions with the same display name. */
data class FormMoveCandidates(
    val moves: List<Move>,
    /** Original per-ID outcomes, including ambiguous definitions and unresolved references. */
    val resolutions: Set<MoveReferenceResolution>,
    val complete: Boolean,
)

/** Reference alternatives for an observed badge name; none claims that a form was witnessed. */
data class PokemonFormCandidates(
    val names: List<String>,
    val pokemon: List<Pokemon?>,
) {
    /** Form coverage only. Each move category has its own completeness check. */
    val complete: Boolean = pokemon.isNotEmpty() && names.size == pokemon.size &&
        pokemon.all { it != null && (it.movePool == null || it.movePool.forms.isNotEmpty()) }

    val fastMoveCandidates = candidates(MoveCategory.FAST)
    val chargedMoveCandidates = candidates(MoveCategory.CHARGED)

    // Existing readers treat these lists as exhaustive. Keep partial knowledge above.
    val fastMoves: List<Move> = if (fastMoveCandidates.complete) fastMoveCandidates.moves else emptyList()
    val chargedMoves: List<Move> = if (chargedMoveCandidates.complete) chargedMoveCandidates.moves else emptyList()

    private fun candidates(category: MoveCategory): FormMoveCandidates {
        val fast = category == MoveCategory.FAST
        val byId = linkedMapOf<String, MutableSet<Move>>()
        val unidentified = linkedSetOf<Move>()
        val resolutions = linkedSetOf<MoveReferenceResolution>()
        var exhaustive = complete

        for (entry in pokemon.filterNotNull()) {
            val moves = if (fast) entry.fastMoves else entry.chargedMoves
            val pool = entry.movePool
            // Only an explicit catalogue list can establish a known empty category.
            if (pool == null && moves.isEmpty()) exhaustive = false
            val ids = mutableSetOf<String>()
            for (form in pool?.forms.orEmpty()) {
                val listed = if (fast) form.sourceFastMoves else form.sourceChargedMoves
                if (listed == null) exhaustive = false else ids.addAll(listed)
            }
            if (pool != null) ids.mapNotNullTo(resolutions) { pool.definitions[it] }

            val covered = mutableSetOf<String>()
            for (move in moves) {
                if (move.isFast != fast) continue
                val id = move.moveId
                if (pool != null) {
                    // Accept only the repository projection of this form's resolved definition.
                    if (id == null || id !in ids) continue
                    val outcome = pool.definitions[id] as? MoveReferenceResolution.Resolved ?: continue
                    if (move.reference != outcome.move) continue
                    covered.add(id)
                }
                if (fast && move.turns == null) exhaustive = false
                if (id.isNullOrBlank()) {
                    // Legacy entries have no common ID. Only identical values can coalesce.
                    unidentified.add(move)
                } else {
                    byId.getOrPut(id) { linkedSetOf() }.add(move)
                }
            }
            // Check each form separately so another form cannot mask a missing definition.
            if (covered.size != ids.size) exhaustive = false
        }

        // Conflicting definitions for one ID must never be settled by the order of forms.
        return FormMoveCandidates(
            moves = byId.values.flatten() + unidentified,
            resolutions = resolutions,
            complete = exhaustive && byId.values.all { it.size == 1 },
        )
    }
}

/**
 * One per-Match cache shared by the HUD, forecast and Fast Move interpretation.
 * Use exact configured/resolved player references directly; a bare opponent badge
 * may stand for any catalogue form with that visible species name.
 */
class PokemonFormKnowledge(private val knowledge: PokemonKnowledge) {
    private val mutex = Mutex()
    private var catalogueNames: Set<String>? = null
    private val cache = mutableMapOf<Pair<String, Int?>, PokemonFormCandidates>()

    suspend fun forObservedName(name: String, fallbackDex: Int? = null): PokemonFormCandidates = mutex.withLock {
        val key = name.uppercase(Locale.ROOT) to fallbackDex
        cache[key]?.let { return@withLock it }
        val names = PokemonFormReference.observedReferenceNames(name,
            catalogueNames ?: knowledge.getAllSpeciesNames().also { catalogueNames = it })
        PokemonFormCandidates(names, names.map { candidate ->
            knowledge.getPokemonByName(candidate) ?: fallbackDex?.takeIf { '(' !in candidate }
                ?.let { knowledge.getPokemonById(it) }
        }).also { cache[key] = it }
    }
}
