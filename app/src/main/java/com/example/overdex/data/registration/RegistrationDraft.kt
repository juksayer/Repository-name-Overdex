package com.example.overdex.data.registration

import com.example.overdex.data.PokemonMoveCatalogue
import com.example.overdex.model.GameMasterPokemon
import com.example.overdex.model.MoveCategory
import com.example.overdex.model.MoveReferenceResolution
import com.example.overdex.model.OwnedPokemon
import com.example.overdex.model.Pokemon
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
data class RegistrationReadEvidence(
    val read: DetailFieldRead,
    val capturedAt: Long,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val sourceId: String? = null,
    val confirmedByUser: Boolean = false,
    val regionId: String? = null,
    val superseded: Boolean = false,
    val chargedSlot: Int? = null,
)

/** A trainer may explicitly leave CP unknown when the sprite covers the digits. */
@Serializable
data class TrainerCp(val value: Int?) {
    init { require(value == null || value in 1..99999) }
}

@Serializable
data class RegistrationDraft(
    val cardId: String = UUID.randomUUID().toString(),
    val createdAt: Long = System.currentTimeMillis(),
    val evidence: List<RegistrationReadEvidence> = emptyList(),
    val confirmedSpeciesId: Int? = null,
    val saved: Boolean = false,
    val boundaryConflict: Boolean = false,
    val cries: List<RegistrationCryEvidence> = emptyList(),
    val trainerCp: TrainerCp? = null,
) {
    /** Two independent frames, or an explicit review of screenshot readings, confirm a field. */
    fun values(field: String): List<String> = evidence.filter { it.read.field == field && !it.superseded }
        .groupBy { it.read.value }.filterValues { rows -> rows.any { it.confirmedByUser } ||
            rows.map { it.sourceId ?: it.capturedAt.toString() }.distinct().size >= 2 }.keys.toList()

    /** A changed header may be a correction or another specimen; ask before replacing it. */
    fun identityChanges(read: DetailPageRead): List<DetailFieldRead> = read.fields.filter { next ->
        next.field in setOf("CP", "TITLE", "CANDY") && values(next.field).let { previous ->
            previous.isNotEmpty() && previous.none { textKey(it) == textKey(next.value) }
        }
    }

    fun accept(read: DetailPageRead, at: Long, width: Int, height: Int, sourceId: String? = null, confirmedByUser: Boolean = false, orderedTeamMoves: Boolean = false): RegistrationDraft {
        if (saved || boundaryConflict || !read.isDetailPage) return this
        // Stable CP/title changes indicate another specimen. Never combine its moves
        // with the previous card. The user explicitly begins the next scan.
        val changedHeader = read.fields.filter { it.field in setOf("CP", "TITLE") }
            .filter { values(it.field).isNotEmpty() && it.value !in values(it.field) }
        val accepted = if (changedHeader.isNotEmpty()) changedHeader else read.fields
        var slot = 0
        val additions = accepted.mapNotNull { field ->
            val chargedSlot = if (orderedTeamMoves && field.field == "CHARGED") ++slot else null
            val confirmed = when (chargedSlot) {
                1 -> confirmedReading("CHARGED", "ChargedMoveRowA")
                2 -> confirmedReading("CHARGED", "ChargedMoveRowB")
                else -> if (field.field == "CHARGED") null else confirmedReading(field.field)
            }
            if (!confirmedByUser && (confirmed != null || field.field == "CP" && trainerCp != null ||
                    field.field == "SHADOW" && confirmedReading("STATUS") != null)) return@mapNotNull null
            val sightings = evidence.filter { !it.superseded && it.read.field == field.field &&
                it.read.value == field.value && it.chargedSlot == chargedSlot }
            if (sightings.any { (if (sourceId == null) it.capturedAt == at else it.sourceId == sourceId) &&
                    (!confirmedByUser || it.confirmedByUser) } ||
                sightings.size >= 2 && !confirmedByUser) return@mapNotNull null
            RegistrationReadEvidence(field, at, width, height, sourceId, confirmedByUser, chargedSlot = chargedSlot)
        }
        val all = evidence + additions
        val locked = all.filter { it.confirmedByUser && !it.superseded }
        val next = copy(evidence = all.filterNot { it in locked }.takeLast((120 - locked.size).coerceAtLeast(0)) + locked)
        return next.copy(boundaryConflict = next.headerConflict())
    }

    internal val hasContent get() = evidence.isNotEmpty() || confirmedSpeciesId != null || trainerCp != null

    private fun confirmedReading(field: String, region: String? = null): RegistrationReadEvidence? =
        evidence.lastOrNull { it.confirmedByUser && it.regionId != null && !it.superseded &&
            it.read.field == field && (region == null || region == it.regionId) }

    internal fun observed(field: String): List<String> =
        evidence.filter { it.read.field == field && !it.superseded }.map { it.read.value }.distinct()

    /** Old drafts can contain automatic readings appended after an explicit field confirmation. */
    internal fun restoreConfirmedFields(): RegistrationDraft {
        val locked = evidence.filter { it.confirmedByUser && it.regionId != null && !it.superseded }
            .map { it.read.field }.toSet() - setOf("CHARGED", "TYPE")
        val updated = copy(evidence = evidence.map {
            if (it.regionId == null && it.read.field in locked && !it.confirmedByUser && !it.superseded)
                it.copy(superseded = true) else it
        })
        return updated.copy(boundaryConflict = updated.headerConflict())
    }

    private fun headerConflict(): Boolean =
        (trainerCp == null && values("CP").size > 1) || resolveClippedTitle(values("TITLE")).second

    /** An explicit field correction replaces that box's value while retaining its reading history. */
    fun acceptField(regionId: String, read: DetailPageRead, at: Long, width: Int, height: Int, sourceId: String, allowHeaderCorrection: Boolean = false): RegistrationDraft {
        if (saved || !read.isDetailPage || (boundaryConflict && !allowHeaderCorrection)) return this
        val fieldNames = read.fields.map { it.field }.toSet()
        val previous = evidence.map { old ->
            if (old.regionId == regionId || (old.regionId == null && old.read.field in fieldNames && old.read.field != "CHARGED"))
                old.copy(superseded = true) else old
        }
        val additions = read.fields.map { RegistrationReadEvidence(it, at, width, height, sourceId, true, regionId) }
        val all = previous + additions
        val current = all.filterNot { it.superseded }
        // Repeated corrections must never evict another field's still-current value.
        val history = all.filter { it.superseded }.takeLast((120 - current.size).coerceAtLeast(0))
        val next = copy(evidence = history + current, trainerCp = if ("CP" in fieldNames) null else trainerCp)
        return next.copy(boundaryConflict = next.headerConflict())
    }

    fun resolve(catalogue: RegistrationCatalogue, forTeamReview: Boolean = false): RegistrationResolution {
        // A team draft is shown to the trainer before Keep. A single unambiguous
        // reading can populate that preview without manufacturing a second sighting.
        fun readings(field: String): List<String> {
            if (!forTeamReview) return values(field)
            return observed(field)
        }
        val (title, titleConflict) = if (forTeamReview) resolveClippedTitle(readings("TITLE"), catalogue.byName.keys)
            else readings("TITLE").singleOrNull()?.let(::registrationTitle) to (readings("TITLE").size > 1)
        val candies = readings("CANDY")
        val types = readings("TYPE").toSet()
        val fast = readings("FAST")
        val (charged, chargedConflict) = if (forTeamReview) teamChargedMoves()
            else readings("CHARGED").let { it to (it.size > 2) }
        val shadow = readings("STATUS").singleOrNull()?.let { it == "shadow" }
            ?: true.takeIf { readings("SHADOW").isNotEmpty() }
        val moves = RegistrationMoveFilter(catalogue, fast, charged, types, shadow, partialTypes = forTeamReview)
        val family = candies.map(catalogue::family).reduceOrNull { a, b -> a.intersect(b) }
        var candidates = catalogue.species.filter { family == null || textKey(it.name) in family }
        if (readings("CAN_EVOLVE").isNotEmpty()) candidates = candidates.filter { it.nextEvolutions.isNotEmpty() }
        val targets = readings("EVOLUTION").map(::textKey)
        if (targets.isNotEmpty()) candidates = candidates.filter { p -> targets.all { t -> p.nextEvolutions.any { textKey(it.name) == t } } }
        val named = title?.let { catalogue.byName[textKey(it)] }
        // Without candy only a named or manually selected species can be identified.
        if (family == null) candidates = candidates.filter { it === named }
        candidates = candidates.filter { moves.check(it).status != RegistrationMoveFilter.Status.INELIGIBLE }
        val manual = confirmedSpeciesId?.let { id -> catalogue.species.singleOrNull { it.id == id } }
        val identified = when {
            confirmedSpeciesId != null -> manual
            family == null || (named != null && named in candidates) -> named
            else -> candidates.singleOrNull()
        }
        val match = identified?.let(moves::check)
        val conflicts = when {
            forTeamReview && ((trainerCp == null && readings("CP").size > 1) || titleConflict) -> "Name or CP disagrees. Tap the field to recheck it."
            !forTeamReview && boundaryConflict -> "The name or CP changed. Start a new scan for another Pokémon."
            manual == null && named != null && family != null && textKey(named.name) !in family ->
                "The name and candy belong to different Pokémon families. Re-read the name, start the next Pokémon, or choose the species if this is a nickname."
            fast.size > 1 || chargedConflict -> "Conflicting move readings. Restart this scan."
            match?.status == RegistrationMoveFilter.Status.INELIGIBLE -> "These moves do not match the selected species."
            family != null && candidates.isEmpty() && manual == null -> "The candy, type or moves disagree. Choose the species."
            else -> null
        }
        val missing = buildList {
            if (identified == null) add("species")
            if (match?.status == RegistrationMoveFilter.Status.UNKNOWN) add("current move reference")
            if (shadow == null && match != null && match.forms.isNotEmpty() && match.forms.all { it.speciesName.endsWith(" (Shadow)") })
                add("Shadow status")
            if (trainerCp == null && readings("CP").singleOrNull() == null) add("CP at the top")
            if (candies.isEmpty() && manual == null && !(forTeamReview && identified != null && named == identified)) add("candy family")
            if (fast.isEmpty()) add("fast move")
            if (charged.isEmpty()) add("charged move")
            if (charged.size < 2 && readings("MOVES_END").isEmpty()) add("bottom of the move list")
        }
        val result = RegistrationResolution(identified, candidates.takeIf { family != null }.orEmpty(), title,
            if (trainerCp != null) trainerCp.value else readings("CP").singleOrNull()?.toIntOrNull(), fast.singleOrNull(), charged, candies, missing, conflicts)
        if (catalogue.current == null || match == null) return result
        return result.forForms(catalogue.current, match.forms)
    }

    private fun teamChargedMoves(): Pair<List<String>, Boolean> {
        val automatic = evidence.filter { it.read.field == "CHARGED" && it.regionId == null && !it.superseded }
        val legacy = automatic.filter { it.chargedSlot == null }.map { it.read.value }.distinct()
        val first = confirmedReading("CHARGED", "ChargedMoveRowA")?.read?.value
        val second = confirmedReading("CHARGED", "ChargedMoveRowB")?.read?.value
        fun choices(slot: Int, confirmed: String?): List<String> = confirmed?.let(::listOf)
            ?: (listOfNotNull(legacy.getOrNull(slot - 1)) +
                automatic.filter { it.chargedSlot == slot }.map { it.read.value }).distinct()
        val slotA = choices(1, first)
        val slotB = choices(2, second)
        val conflict = slotA.size > 1 || slotB.size > 1 || (legacy.size > 2 && (first == null || second == null))
        val slots = slotA.singleOrNull()?.let { listOfNotNull(it, slotB.singleOrNull()) }.orEmpty()
        return slots to conflict
    }

    internal fun withTrainerSpecies(id: Int, speciesKeys: Set<String>): RegistrationDraft {
        val titlesConflict = resolveClippedTitle(observed("TITLE"), speciesKeys).second
        val next = copy(confirmedSpeciesId = id, evidence = if (titlesConflict) evidence.map {
            if (it.read.field == "TITLE" && !it.confirmedByUser) it.copy(superseded = true) else it
        } else evidence)
        return next.copy(boundaryConflict = next.headerConflict())
    }

    internal fun withTrainerCp(cp: TrainerCp): RegistrationDraft {
        val next = copy(trainerCp = cp)
        return next.copy(boundaryConflict = next.headerConflict())
    }

    fun card(resolution: RegistrationResolution): OwnedPokemon? {
        if (!resolution.ready) return null
        val species = requireNotNull(resolution.species)
        val form = species.movePool?.forms?.map { it.speciesName.removeSuffix(" (Shadow)") }?.distinct()?.singleOrNull()
        return OwnedPokemon(
            id = cardId, speciesId = species.id,
            speciesName = form ?: species.name,
            displayName = resolution.title?.takeUnless { textKey(it) == textKey(species.name) },
            cp = resolution.cp, fastMove = resolution.fastMove,
            chargedMove1 = resolution.chargedMoves.getOrNull(0), chargedMove2 = resolution.chargedMoves.getOrNull(1),
            isShadow = values("STATUS").singleOrNull()?.let { it == "shadow" } ?: values("SHADOW").isNotEmpty(),
            isPurified = values("STATUS").singleOrNull() == "purified",
            isShiny = values("SHINY").singleOrNull() == "true",
            isFavorite = values("FAVORITE").singleOrNull() == "true", createdAt = createdAt, updatedAt = System.currentTimeMillis(),
            size = values("SIZE").singleOrNull()?.let { value -> com.example.overdex.model.PokemonSize.entries.find { it.name == value } }
                ?: com.example.overdex.model.PokemonSize.UNKNOWN,
        )
    }
}

/** Accept clipping only when one observed string explains every fragment. */
internal fun resolveClippedTitle(titles: List<String>, speciesKeys: Set<String> = emptySet()): Pair<String?, Boolean> {
    val unique = titles.map(::registrationTitle).filter(String::isNotBlank).distinctBy(::textKey)
    val longest = unique.maxByOrNull { textKey(it).length } ?: return null to false
    val full = textKey(longest)
    val compatible = unique.all { title ->
        val part = textKey(title)
        part == full || (part.length >= 3 && part.length * 3 >= full.length * 2 &&
            part !in speciesKeys && (full.startsWith(part) || full.endsWith(part)))
    }
    return if (compatible) longest to false else null to true
}

data class RegistrationResolution(
    val species: Pokemon?, val candidates: List<Pokemon>, val title: String?, val cp: Int?,
    val fastMove: String?, val chargedMoves: List<String>, val candyFamilies: List<String>,
    val missing: List<String>, val conflict: String?,
    /** The original labels above remain intact even when their current definitions are ambiguous. */
    val fastMoveReference: MoveReferenceResolution? = null,
    val chargedMoveReferences: List<MoveReferenceResolution> = emptyList(),
) {
    val ready: Boolean get() = missing.isEmpty() && conflict == null

    internal fun forForms(catalogue: PokemonMoveCatalogue, forms: List<GameMasterPokemon>): RegistrationResolution {
        val pokemon = species ?: return this
        val candidate = if (pokemon.movePool?.forms == forms) pokemon else catalogue.withMoves(pokemon, forms)
        return copy(
            species = candidate,
            fastMoveReference = fastMove?.let { catalogue.resolveSelection(candidate, MoveCategory.FAST, displayName = it) },
            chargedMoveReferences = chargedMoves.map { catalogue.resolveSelection(candidate, MoveCategory.CHARGED, displayName = it) },
        )
    }
}
