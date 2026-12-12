package com.example.overdex.data.registration

import android.content.Context
import android.util.AtomicFile
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.local.OwnedPokemonDao
import com.example.overdex.data.local.toDomain
import com.example.overdex.data.local.toEntity
import com.example.overdex.model.OwnedPokemon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

// Always persist identity and creation times, even if the clock still equals a constructor default.
internal val teamImportJson = Json { encodeDefaults = true }

/** All writes are serialized by the registration controller. */
class TeamImportStore(context: Context, private val game: GameMasterLoader, private val dao: OwnedPokemonDao, bulk: Boolean = false) {
    private val file = AtomicFile(File(context.filesDir, if (bulk) "registration/bulk.json" else "registration/team.json"))
    private val _session = MutableStateFlow<TeamImport?>(null)
    val session = _session.asStateFlow()
    private val _resolution = MutableStateFlow<RegistrationResolution?>(null)
    val resolution = _resolution.asStateFlow()
    private val _forms = MutableStateFlow<List<String>>(emptyList())
    val forms = _forms.asStateFlow()
    internal val repeatHeader = MutableStateFlow(false)
    val binder = dao.getAllOwnedPokemonWithSpecies()
    private val references by lazy { game.allPokemon().groupBy { it.dex } }
    private val moveNames by lazy { game.allMoves().associate { it.moveId to it.name } }

    internal fun restore(catalogue: RegistrationCatalogue) {
        val value = try { file.openRead().use { teamImportJson.decodeFromString<TeamImport>(it.readBytes().decodeToString()) } }
            catch (_: java.io.FileNotFoundException) { return }
        publish(value.copy(draft = value.draft.restoreConfirmedFields()), catalogue)
    }

    internal fun write(value: TeamImport, catalogue: RegistrationCatalogue) {
        file.baseFile.parentFile?.mkdirs()
        val bytes = teamImportJson.encodeToString(value).encodeToByteArray()
        val stream = file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) } catch (e: Exception) { file.failWrite(stream); throw e }
        publish(value, catalogue)
    }

    private fun publish(value: TeamImport, catalogue: RegistrationCatalogue) {
        val r = value.draft.resolve(catalogue, forTeamReview = true)
        _resolution.value = r
        // Use the actual equipped moves and typing to narrow regional forms.
        // Shadow is stored on the owned card independently of the form name.
        val types = value.draft.evidence.filter { it.read.field == "TYPE" }.map { it.read.value.lowercase() }.toSet()
        _forms.value = if (!r.ready) emptyList() else references[r.species?.id].orEmpty()
            .filter { form ->
                (types.isEmpty() || form.types.filterNot { it == "none" }.containsAll(types)) &&
                    form.fastMoves.any { moveNames[it] == r.fastMove } &&
                    r.chargedMoves.all { move -> form.chargedMoves.any { moveNames[it] == move } }
            }.map { it.speciesName.removeSuffix(" (Shadow)") }.distinct()
        _session.value = value
    }

    internal val readyToKeep: Boolean get() {
        val choices = forms.value
        return resolution.value?.ready == true && (choices.size == 1 || session.value?.selectedForm in choices)
    }

    internal fun needsFormChoice(id: String): Boolean = session.value?.let {
        it.draft.cardId == id && resolution.value?.ready == true &&
            forms.value.size > 1 && it.selectedForm !in forms.value
    } == true

    internal fun currentCard(): OwnedPokemon? {
        val s = session.value ?: return null
        val r = resolution.value ?: return null
        val card = s.draft.card(r) ?: return null
        val form = s.selectedForm?.takeIf { it in forms.value } ?: forms.value.singleOrNull() ?: return null
        val status = s.draft.observed("STATUS").singleOrNull()
        return card.copy(
            speciesName = form,
            isShadow = status?.let { it == "shadow" } ?: (card.isShadow || s.draft.observed("SHADOW").isNotEmpty()),
            isPurified = status == "purified",
        )
    }

    internal suspend fun saveBulkCard(id: String, catalogue: RegistrationCatalogue) {
        val session = session.value?.takeIf { it.bulkSavedCount != null && it.draft.cardId == id } ?: return
        val card = currentCard()
        if (card == null) {
            if (needsFormChoice(id)) return
            if (session.draft.hasContent) write(session.deferCurrent(), catalogue)
            return
        }
        // Retrying after an interrupted draft write uses the same owned-card ID.
        dao.addScannedPokemon(card.toEntity())
        write(session.afterBulkSave(card), catalogue)
    }

    internal suspend fun save(saveTeam: (TeamImport) -> Unit, catalogue: RegistrationCatalogue) {
        val s = session.value?.takeIf { it.complete && it.savedAt == null } ?: return
        // A binder member must still exist. Never resurrect a removed card on retry.
        for (card in s.cards.filter { it.id in s.binderIds }) {
            val existing = dao.getOwnedPokemonById(card.id).first()?.toDomain()
            require(existing != null && existing.speciesId == card.speciesId &&
                existing.fastMove == card.fastMove && existing.chargedMove1 == card.chargedMove1 &&
                existing.chargedMove2 == card.chargedMove2) { "A selected Binder card changed. Review your team again." }
        }
        dao.addScannedTeam(s.cards.filterNot { it.id in s.binderIds }.map { it.toEntity() })
        saveTeam(s)
        write(s.copy(savedAt = System.currentTimeMillis()), catalogue)
    }
}
