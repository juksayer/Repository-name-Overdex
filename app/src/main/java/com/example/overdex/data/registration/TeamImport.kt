package com.example.overdex.data.registration

import com.example.overdex.battle.team.CurrentBattleTeam
import com.example.overdex.battle.team.CurrentBattleTeamMember
import com.example.overdex.model.OwnedPokemon
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class DeferredPokemonImport(val draft: RegistrationDraft, val selectedForm: String?)

/** A Keep action owns the specimen boundary. No owned rows exist for pending scans. */
@Serializable
data class TeamImport(
    val startedAt: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString(),
    val cards: List<OwnedPokemon> = emptyList(),
    val binderIds: Set<String> = emptySet(),
    val draft: RegistrationDraft = RegistrationDraft(),
    val sameHeaderAllowed: Boolean = false,
    val selectedForm: String? = null,
    val reviewAt: Long? = null,
    val savedAt: Long? = null,
    val bulkSavedCount: Int? = null,
    val deferred: List<DeferredPokemonImport> = emptyList(),
    val lastDeferredId: String? = null,
) {
    val complete get() = bulkSavedCount == null && cards.size == 3
    val lineup get() = CurrentBattleTeam(cards.mapIndexed { index, card ->
        CurrentBattleTeamMember(index + 1, card.speciesId, requireNotNull(card.speciesName),
            requireNotNull(card.fastMove), listOfNotNull(card.chargedMove1, card.chargedMove2), card.id)
    })

    fun repeatsHeader(read: DetailPageRead): Boolean {
        if (sameHeaderAllowed || draft.hasContent) return false
        val priorDraft = deferred.firstOrNull { it.draft.cardId == lastDeferredId }?.draft
        val previous = cards.lastOrNull()
        if (priorDraft == null && previous == null) return false
        val cp = read.fields.firstOrNull { it.field == "CP" }?.value?.toIntOrNull()
        val title = read.fields.firstOrNull { it.field == "TITLE" }?.value
        val titles = priorDraft?.observed("TITLE") ?: listOfNotNull(previous?.displayName ?: previous?.speciesName)
        val powers = priorDraft?.let { prior ->
            prior.trainerCp?.value?.let(::listOf) ?: prior.observed("CP").mapNotNull(String::toIntOrNull)
        } ?: listOfNotNull(previous?.cp)
        val sameTitle = title != null && titles.any { !resolveClippedTitle(listOf(it, title)).second }
        return if (cp != null && powers.isNotEmpty()) cp in powers && (title == null || titles.isEmpty() || sameTitle)
        else sameTitle || (cp != null && title == null) || (priorDraft != null && titles.isEmpty() && powers.isEmpty())
    }

    fun observe(read: DetailPageRead, at: Long, source: String, width: Int, height: Int,
                speciesKeys: Set<String> = emptySet()): TeamImport {
        if (complete || repeatsHeader(read) || !read.isDetailPage) return this
        // After Keep the previous moves can still be on screen. Require a new header first.
        // The page reader only emits CP above the native HP line on a detail page.
        // A symbol nickname need not produce readable letters.
        fun isHeader(field: String) = field == "CP" || field == "TITLE"
        if (draft.evidence.none { !it.superseded && isHeader(it.read.field) } && read.fields.none { isHeader(it.field) }) return this
        val moves = read.fields.filter { it.field == "CHARGED" }
        // Learn the equipped slots together, in screen order. An isolated lower row
        // must never become the first move or imply that the other slot is locked.
        val wholeList = moves.size == 2 || (moves.size == 1 &&
            read.fields.any { it.field == "FAST" } && read.fields.any { it.field == "MOVES_END" })
        val eligible = if (wholeList) read else read.copy(fields = read.fields.filterNot {
            it.field == "CHARGED" || it.field == "MOVES_END"
        })
        val keys = read.fields.filter { it.field == "CP" || it.field == "TITLE" }
        val changed = keys.any {
            val before = draft.observed(it.field)
            before.isNotEmpty() && when (it.field) {
                "CP" -> it.value !in before
                else -> resolveClippedTitle(before + it.value, speciesKeys).second
            }
        }
        val unresolvedHeader = (draft.trainerCp == null && draft.observed("CP").size > 1) ||
            resolveClippedTitle(draft.observed("TITLE"), speciesKeys).second
        val safe = if (changed || unresolvedHeader) eligible.copy(fields = keys) else eligible
        val next = draft.accept(safe, at, width, height, source, orderedTeamMoves = true)
        return if (next == draft) this else copy(draft = next)
    }

    internal fun afterBulkSave(card: OwnedPokemon): TeamImport = copy(
        cards = listOf(card),
        draft = RegistrationDraft(),
        sameHeaderAllowed = false,
        selectedForm = null,
        bulkSavedCount = requireNotNull(bulkSavedCount) + 1,
        lastDeferredId = null,
    )

    internal fun deferCurrent(): TeamImport = copy(
        deferred = deferred + DeferredPokemonImport(draft, selectedForm),
        lastDeferredId = draft.cardId,
        draft = RegistrationDraft(),
        selectedForm = null,
        sameHeaderAllowed = false,
    )

    internal fun reopenDeferred(id: String): TeamImport {
        val next = deferred.firstOrNull { it.draft.cardId == id } ?: return this
        val remaining = deferred.filterNot { it.draft.cardId == id }
        return copy(
            deferred = if (draft.hasContent) remaining + DeferredPokemonImport(draft, selectedForm) else remaining,
            draft = next.draft,
            selectedForm = next.selectedForm,
            sameHeaderAllowed = false,
            lastDeferredId = lastDeferredId?.takeUnless { it == id },
        )
    }

    fun keep(card: OwnedPokemon, fromBinder: Boolean = false): TeamImport {
        require(!complete && cards.none { it.id == card.id }) { "This card already has a team slot." }
        require(!card.speciesName.isNullOrBlank() && !card.fastMove.isNullOrBlank() && !card.chargedMove1.isNullOrBlank())
        return copy(cards = cards + card, binderIds = if (fromBinder) binderIds + card.id else binderIds,
            draft = RegistrationDraft(), sameHeaderAllowed = false, selectedForm = null)
    }
}
