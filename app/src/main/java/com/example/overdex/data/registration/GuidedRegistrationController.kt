package com.example.overdex.data.registration

import android.content.Context
import android.graphics.Bitmap
import android.util.AtomicFile
import com.example.overdex.battle.observation.DroidballService
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.PokemonRepository
import com.example.overdex.data.local.PokedexDatabase
import com.example.overdex.data.local.toEntity
import com.example.overdex.data.observation.SharedLatinTextRecognizer
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class GuidedRegistrationState(
    val draft: RegistrationDraft? = null,
    val resolution: RegistrationResolution? = null,
    val scanning: Boolean = false,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val error: String? = null,
) {
    val message: String get() = when {
        loading -> "Loading local reference data…"
        error != null -> error
        saving -> "Saving card…"
        draft?.saved == true -> "Card saved in All Owned."
        resolution?.conflict != null -> resolution.conflict
        resolution?.species == null && !resolution?.candyFamilies.isNullOrEmpty() -> "Nickname found. Review the species choices."
        resolution?.ready == true -> "Ready to save. Add any remaining details, then save the card."
        resolution != null -> "Still needed: ${resolution.missing.joinToString(", ")}."
        else -> "Scroll a field into its box, then tap the box to read it."
    }
}

data class RegistrationFieldReview(
    val region: com.example.overdex.model.CaptureRegion,
    val cardId: String, val requestId: Long,
    val busy: Boolean = false, val read: DetailPageRead? = null,
    val rawText: String = "", val message: String = "",
    val capturedAt: Long = 0, val width: Int = 0, val height: Int = 0,
)

/** One bounded OCR lane and one durable draft per specimen; no battle witnesses or PNG log. */
class GuidedRegistrationController(
    context: Context,
    private val scope: CoroutineScope,
    private val knowledge: PokemonRepository,
    private val gameMaster: GameMasterLoader,
    private val isOverdexVisible: () -> Boolean,
) {
    val teamImport = TeamImportStore(context, gameMaster, PokedexDatabase.getDatabase(context).ownedPokemonDao())
    val bulkImport = TeamImportStore(context, gameMaster, PokedexDatabase.getDatabase(context).ownedPokemonDao(), bulk = true)
    @Volatile var bulkMode = false
        private set
    private val scanImport get() = importStore(bulkMode)
    internal fun importStore(bulk: Boolean) = if (bulk) bulkImport else teamImport

    @Volatile var teamMode = false
        private set
    @Volatile private var teamReadAfter = Long.MAX_VALUE
    val alignment = RegistrationLiveAlignment(context)
    private val _fieldReview = MutableStateFlow<RegistrationFieldReview?>(null)
    val fieldReview = _fieldReview.asStateFlow()
    private val fieldRequest = java.util.concurrent.atomic.AtomicLong()
    private var fieldTimeout: Job? = null
    @Volatile private var readAfterNanos = Long.MAX_VALUE
    private val appContext = context.applicationContext
    private val _cry = MutableStateFlow(RegistrationCryState())
    val cry = _cry.asStateFlow()
    private var cryJob: Job? = null
    private val cryRequest = java.util.concurrent.atomic.AtomicLong()
    private var cryReferences: List<com.example.overdex.battle.audio.CryAcousticMatcher.PreparedReference>? = null
    private val directory = File(context.filesDir, "registration")
    private val draftFile = AtomicFile(File(directory, "current.json"))
    private val database = PokedexDatabase.getDatabase(context)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    @Volatile private var catalogue: RegistrationCatalogue? = null
    private var job: Job? = null
    private val _state = MutableStateFlow(GuidedRegistrationState())
    val state = _state.asStateFlow()
    val readyToScan: Boolean get() = catalogue != null && !state.value.loading
    val wantsFrames: Boolean get() {
        if (!state.value.scanning || isOverdexVisible()) return false
        if (fieldReview.value != null) return fieldReview.value?.busy == true && System.nanoTime() >= readAfterNanos
        if (teamMode) return scanImport.session.value?.let { !it.complete && it.savedAt == null && !it.draft.boundaryConflict } == true &&
            System.nanoTime() >= teamReadAfter && !scanImport.readyToKeep
        return false
    }

    fun prepareTeam(startedAt: Long, bulk: Boolean = false) = mutate {
        val store = importStore(bulk)
        val previous = store.session.value
        if (previous == null || previous.savedAt != null) {
            store.write(TeamImport(startedAt = startedAt, bulkSavedCount = if (bulk) 0 else null,
                deferred = previous?.deferred.orEmpty()), requireNotNull(catalogue))
        }
    }

    private fun changeSlot(id: String, bulk: Boolean = bulkMode, change: (TeamImport) -> TeamImport) = mutate {
        val store = importStore(bulk)
        val old = store.session.value?.takeIf { it.draft.cardId == id && !it.complete } ?: return@mutate
        store.write(change(old), requireNotNull(catalogue))
        teamReadAfter = System.nanoTime()
        store.repeatHeader.value = false
    }

    fun setImportCp(id: String, value: Int?, team: Boolean, bulk: Boolean = bulkMode) {
        val cp = TrainerCp(value)
        if (team) changeSlot(id, bulk) { it.copy(draft = it.draft.withTrainerCp(cp)) }
        else mutate {
            val draft = state.value.draft?.takeIf { it.cardId == id && !it.saved } ?: return@mutate
            acceptDraft(draft.withTrainerCp(cp))
        }
    }

    private fun activeScanDraft() = if (teamMode) scanImport.session.value?.takeUnless { it.complete }?.draft else state.value.draft

    fun keepTeamCard(id: String, bulk: Boolean = bulkMode) {
        if (!bulk) {
            changeSlot(id, bulk = false) { it.keep(requireNotNull(teamImport.currentCard())) }
            return
        }
        mutate {
            require(!bulkImport.needsFormChoice(id)) { "Choose a form on the card first." }
            bulkImport.saveBulkCard(id, requireNotNull(catalogue))
            teamReadAfter = System.nanoTime()
            bulkImport.repeatHeader.value = false
            _state.value = state.value.copy(error = null)
        }
    }

    fun finishBulkImport() = mutate {
        val session = bulkImport.session.value ?: return@mutate
        // Keep a partially scanned card available when the trainer comes back.
        if (!session.draft.hasContent) {
            bulkImport.write(session.copy(savedAt = System.currentTimeMillis()), requireNotNull(catalogue))
        }
    }
    fun reviewDeferredBulkCard(id: String) = mutate {
        val session = bulkImport.session.value ?: return@mutate
        val next = session.reopenDeferred(id)
        if (next != session) {
            bulkImport.write(next, requireNotNull(catalogue))
            teamReadAfter = System.nanoTime()
            bulkImport.repeatHeader.value = false
            _state.value = state.value.copy(error = null)
        }
    }

    internal fun deferredBulkCardName(item: DeferredPokemonImport): String {
        val draft = item.draft
        val species = draft.confirmedSpeciesId?.let { id -> catalogue?.species?.firstOrNull { it.id == id }?.name }
        return species ?: resolveClippedTitle(draft.observed("TITLE")).first ?: "Unknown Pokémon"
    }

    fun useBinderCard(id: String, card: com.example.overdex.model.OwnedPokemon) = changeSlot(id, bulk = false) { it.keep(card, fromBinder = true) }
    fun undoTeamPick(id: String) = mutate {
        val s = teamImport.session.value?.takeIf { it.draft.cardId == id && it.cards.isNotEmpty() && it.savedAt == null } ?: return@mutate
        val last = s.cards.last()
        teamImport.write(s.copy(cards = s.cards.dropLast(1), binderIds = s.binderIds - last.id,
            draft = RegistrationDraft(), selectedForm = null, sameHeaderAllowed = false, reviewAt = null), requireNotNull(catalogue))
        teamReadAfter = System.nanoTime()
        teamImport.repeatHeader.value = false
    }
    fun allowMatchingHeader(id: String) = changeSlot(id) { it.copy(sameHeaderAllowed = true) }
    fun rescanTeamSlot(id: String, bulk: Boolean = bulkMode) = changeSlot(id, bulk) { it.copy(draft = RegistrationDraft(), selectedForm = null) }
    fun chooseTeamSpecies(id: String, species: Int, bulk: Boolean = bulkMode) = changeSlot(id, bulk) {
        it.copy(draft = it.draft.withTrainerSpecies(species, requireNotNull(catalogue).byName.keys), selectedForm = null)
    }
    fun teamSpeciesChoices(query: String) = catalogue?.species.orEmpty().asSequence()
        .filter { query.isNotBlank() && it.name.contains(query.trim(), ignoreCase = true) }
        .take(12).toList()
    fun chooseTeamForm(id: String, name: String, bulk: Boolean = bulkMode) = changeSlot(id, bulk) { it.copy(selectedForm = name) }
    fun markTeamReviewed(at: Long) = mutate {
        val s = teamImport.session.value ?: return@mutate
        if (s.complete && s.reviewAt == null) teamImport.write(s.copy(reviewAt = at), requireNotNull(catalogue))
    }
    fun saveImportedTeam(save: (TeamImport) -> Unit) = mutate {
        teamImport.save(save, requireNotNull(catalogue))
    }
    /** Called only after the service has removed every secure guide and hidden its control panel. */
    fun onGuidesHidden() { if (fieldReview.value?.busy == true) readAfterNanos = System.nanoTime() + 350_000_000L }

    fun readField(id: String) {
        val fieldCorrection = teamMode
        val draft = activeScanDraft()?.takeUnless { it.saved || (it.boundaryConflict && !fieldCorrection) } ?: return
        if (!state.value.scanning || fieldReview.value?.busy == true || cry.value.busy || alignment.state.value.editing) return
        val regions = if (teamMode) RegistrationFields.regions else alignment.state.value.template?.regions.orEmpty()
        val region = regions.find { it.id == id } ?: return
        val token = fieldRequest.incrementAndGet()
        val image = region.type == com.example.overdex.model.ObservationType.IMAGE_MATCH
        readAfterNanos = Long.MAX_VALUE
        _fieldReview.value = RegistrationFieldReview(region, draft.cardId, token, busy = !image,
            message = if (image) "Confirm the visible icon yourself." else "Reading ${RegistrationFields.label(id)}…")
        if (image) return
        alignment.hideForRead(true)
        fieldTimeout?.cancel()
        fieldTimeout = scope.launch {
            delay(10_000)
            if (fieldReview.value?.requestId == token && fieldReview.value?.busy == true) {
                fieldRequest.incrementAndGet()
                _fieldReview.value = fieldReview.value?.copy(busy = false, message = "No readable frame arrived. Keep Pokémon GO visible and retry.")
                alignment.hideForRead(false)
            }
        }
    }

    fun dismissField() {
        fieldRequest.incrementAndGet()
        fieldTimeout?.cancel()
        _fieldReview.value = null
        readAfterNanos = Long.MAX_VALUE
        alignment.hideForRead(false)
    }

    fun confirmField(choice: Pair<String, String>? = null, updateExisting: Boolean = false, startNewCard: Boolean = false) {
        val reviewed = fieldReview.value?.takeUnless { it.busy } ?: return
        val choices = RegistrationFields.choices(reviewed.region.id).map { it.second }
        if (choice != null && choice !in choices) return
        val read = if (choice == null) reviewed.read else {
            val r = reviewed.region
            DetailPageRead(true, listOf(DetailFieldRead(choice.first, choice.second,
                DetailTextLine("User confirmed: ${choice.second}", r.x, r.y, r.x + r.width, r.y + r.height))))
        }
        if (read == null || !read.isDetailPage || read.fields.isEmpty()) return
        mutate {
            if (fieldReview.value?.requestId != reviewed.requestId || activeScanDraft()?.cardId != reviewed.cardId) return@mutate
            val current = activeScanDraft() ?: return@mutate
            if (!startNewCard && !updateExisting && current.identityChanges(read).isNotEmpty()) return@mutate
            val draft = if (startNewCard) prepareNextDraft() else current
            val corrected = draft.acceptField(reviewed.region.id, read,
                reviewed.capturedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
                reviewed.width.takeIf { it > 0 } ?: alignment.state.value.sourceWidth,
                reviewed.height.takeIf { it > 0 } ?: alignment.state.value.sourceHeight,
                "field:${reviewed.requestId}:${reviewed.capturedAt}",
                allowHeaderCorrection = teamMode)
            if (teamMode) {
                val session = scanImport.session.value ?: return@mutate
                scanImport.write(session.copy(draft = corrected), requireNotNull(catalogue))
                teamReadAfter = System.nanoTime()
            } else acceptDraft(corrected)
            dismissField()
        }
    }


    init {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val entries = knowledge.getRegistrationCatalogue()
                    check(entries.isNotEmpty()) { "The Pokédex is still loading. Reopen registration shortly." }
                    catalogue = buildRegistrationCatalogue(entries, gameMaster.allPokemon(), gameMaster::getMove)
                    val draft = if (draftFile.baseFile.exists()) json.decodeFromString<RegistrationDraft>(draftFile.readFully().toString(Charsets.UTF_8)).restoreConfirmedFields() else null
                    teamImport.restore(requireNotNull(catalogue))
                    bulkImport.restore(requireNotNull(catalogue))
                    _state.value = GuidedRegistrationState(draft = draft, resolution = draft?.resolve(requireNotNull(catalogue)), loading = false)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    _state.value = GuidedRegistrationState(loading = false, error = error.message ?: "Unable to load registration.")
                }
            }
        }
    }

    fun newCard() = mutate {
        dismissField()
        val draft = prepareNextDraft()
        persist(draft)
        _state.value = GuidedRegistrationState(draft, draft.resolve(requireNotNull(catalogue)), scanning = _state.value.scanning, loading = false)
    }

    private fun prepareNextDraft(): RegistrationDraft {
        // Preserve unfinished work locally without inserting an incomplete owned card.
        state.value.draft?.takeIf { !it.saved && (it.evidence.isNotEmpty() || it.cries.isNotEmpty() || it.confirmedSpeciesId != null) }
            ?.let { writeAtomic(AtomicFile(File(directory, "${it.cardId}.json")), json.encodeToString(it)) }
        cryRequest.incrementAndGet()
        cryJob?.cancel()
        _cry.value = RegistrationCryState()
        return RegistrationDraft()
    }

    fun confirmSpecies(id: Int) = mutate {
        if (_state.value.draft?.saved == true) return@mutate
        val draft = (_state.value.draft ?: RegistrationDraft()).copy(confirmedSpeciesId = id)
        acceptDraft(draft)
    }

    fun saveCard() = mutate {
        val draft = state.value.draft ?: return@mutate
        val resolution = draft.resolve(requireNotNull(catalogue))
        if (resolution.ready) persistCard(draft)
        else _state.value = state.value.copy(error = resolution.conflict ?: "To save, complete: ${resolution.missing.joinToString()}.")
    }
    fun retrySave() = saveCard()

    fun listenForCry() {
        if (cryJob?.isActive == true || state.value.draft?.saved == true || state.value.draft?.boundaryConflict == true || alignment.state.value.editing || fieldReview.value?.busy == true) return
        val cardId = state.value.draft?.cardId ?: return
        val request = cryRequest.incrementAndGet()
        fun publish(value: RegistrationCryState) {
            if (cryRequest.get() == request) _cry.value = value
        }
        publish(RegistrationCryState(true, "Preparing local cries…"))
        cryJob = scope.launch(Dispatchers.IO) {
            try {
                val references = cryReferences ?: com.example.overdex.battle.audio.CryReferenceCatalog.load(appContext).let { catalog ->
                    catalog.references.distinctBy { it.sha256 }.mapNotNull { reference ->
                        ensureActive()
                        catalog.openVerified(appContext, reference)?.let(com.example.overdex.battle.audio.WavPcm16::decode)
                            ?.let { com.example.overdex.battle.audio.CryAcousticMatcher.prepare(reference, it) }
                    }.also { cryReferences = it }
                }
                ensureActive()
                publish(RegistrationCryState(true, "Tap the Pokémon now. Listening for 5 seconds…"))
                val at = System.currentTimeMillis()
                val audio = DroidballService.captureRegistrationCry()
                ensureActive()
                publish(RegistrationCryState(true, "Comparing the cry…"))
                val candidates = com.example.overdex.battle.audio.CryAcousticMatcher.rankPrepared(audio, references, 20)
                    .filter { it.similarity >= 0.8f }.distinctBy { it.speciesId }.take(3).mapNotNull { match ->
                        catalogue?.species?.find { it.id == match.speciesId }?.let { species ->
                            RegistrationCryCandidate(species.id, species.name, match.similarity, match.referenceSha256)
                        }
                    }
                val evidence = RegistrationCryEvidence(at, RegistrationCryCapture.fingerprint(audio),
                    audio.samples.size * 1000L / audio.sampleRateHz, candidates)
                mutex.withLock {
                    if (cryRequest.get() != request) return@withLock
                    val draft = state.value.draft?.takeIf { it.cardId == cardId && !it.saved && !it.boundaryConflict } ?: return@withLock
                    val next = draft.copy(cries = (draft.cries + evidence).takeLast(8))
                    persist(next)
                    _state.value = state.value.copy(draft = next)
                    publish(RegistrationCryState(false, if (candidates.isEmpty()) "No useful cry match. Retry or choose species." else "Cry candidates — choose only if correct.", evidence))
                }
            } catch (e: Exception) {
                if (e is CancellationException) { publish(RegistrationCryState()); throw e }
                publish(RegistrationCryState(false, e.message ?: "Unable to read game audio. Retry or choose species."))
            } finally {
                if (_cry.value.busy) publish(RegistrationCryState())
            }
        }
    }

    fun confirmCrySpecies(id: Int) = mutate {
        val draft = state.value.draft?.takeUnless { it.saved || it.boundaryConflict } ?: return@mutate
        val evidence = cry.value.evidence?.takeIf { read -> read.candidates.any { it.speciesId == id } } ?: return@mutate
        if (draft.cries.none { it == evidence }) return@mutate
        acceptDraft(draft.copy(confirmedSpeciesId = id, cries = draft.cries.map { if (it == evidence) it.copy(confirmedSpeciesId = id) else it }))
        _cry.value = RegistrationCryState(false, "Species confirmed by you.")
    }

    suspend fun previewScreenshot(bitmap: Bitmap, template: com.example.overdex.model.CaptureTemplate): DetailPageRead =
        withContext(Dispatchers.IO) {
            val reference = catalogue ?: error("Reference data is still loading.")
            DetailPageReader(reference).read(RegistrationScreenshotReader.read(bitmap, template))
        }

    suspend fun previewField(bitmap: Bitmap, region: com.example.overdex.model.CaptureRegion): DetailPageRead =
        withContext(Dispatchers.IO) {
            RegistrationFieldReader(catalogue ?: error("Reference data is still loading.")).read(
                region.id, RegistrationScreenshotReader.readField(bitmap, region))
        }

    fun acceptReviewedField(read: DetailPageRead, regionId: String, sourceId: String, width: Int, height: Int) = mutate {
        val draft = state.value.draft ?: RegistrationDraft()
        check(!draft.saved && !draft.boundaryConflict) { "Start a new scan for another Pokémon." }
        acceptDraft(draft.acceptField(regionId, read, System.currentTimeMillis(), width, height, sourceId))
    }

    /** Only called after the user sees and confirms the screenshot's parsed fields. */
    fun acceptReviewedScreenshot(read: DetailPageRead, sourceId: String, width: Int, height: Int) = mutate {
        require(read.isDetailPage) { "This screenshot was not recognized as a Pokémon detail page." }
        val draft = _state.value.draft ?: RegistrationDraft()
        check(!draft.saved && !draft.boundaryConflict) { "Start a new scan before adding another Pokémon." }
        acceptDraft(draft.accept(read, System.currentTimeMillis(), width, height, sourceId, confirmedByUser = true))
    }

    fun start(team: Boolean = false, bulk: Boolean = false) {
        if (job?.isActive == true) return
        bulkMode = bulk
        teamMode = team
        val store = importStore(bulk)
        teamReadAfter = System.nanoTime()
        job = scope.launch(Dispatchers.IO) {
            try {
                mutex.withLock {
                    if (catalogue == null) return@launch
                    _state.value = _state.value.copy(scanning = true, error = null)
                    if (team && store.session.value == null) {
                        store.write(TeamImport(bulkSavedCount = if (bulk) 0 else null), requireNotNull(catalogue))
                    }
                    if (!team && _state.value.draft == null) {
                        val draft = RegistrationDraft()
                        persist(draft)
                        _state.value = _state.value.copy(draft = draft, resolution = draft.resolve(requireNotNull(catalogue)))
                    }

                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(error = "Unable to start scan: ${error.message}")
                return@launch
            }
            var previousViewport: Long? = null
            var previousSlot: String? = null
            var lastOcrNanos = 0L
            var moveRequest = 0L
            var moveAttempts = 0
            DroidballService.frames.collect { frame ->
                if (team && fieldReview.value == null) {
                    val slot = store.session.value?.draft?.cardId ?: return@collect
                    val nanos = frame.capturedAtMonotonicTimeNanos
                    if (!wantsFrames || nanos < teamReadAfter) return@collect
                    try {
                        val bitmap = frame.bitmap
                        val signature = RegistrationScreenshotReader.viewportSignature(bitmap)
                        if (slot == previousSlot && signature == previousViewport && nanos - lastOcrNanos < 1_500_000_000L) return@collect
                        previousSlot = slot
                        previousViewport = signature
                        lastOcrNanos = nanos
                        val ref = requireNotNull(catalogue)
                        val read = DetailPageReader(ref).read(RegistrationScreenshotReader.readViewport(bitmap))
                        mutex.withLock {
                            val old = store.session.value ?: return@withLock
                            if (old.draft.cardId != slot || old.complete || nanos < teamReadAfter || !teamMode || fieldReview.value != null) return@withLock
                            store.repeatHeader.value = old.repeatsHeader(read)
                            val next = old.observe(read, frame.capturedAtWallTimeMillis, "live:$nanos", bitmap.width, bitmap.height, ref.byName.keys)
                            if (next != old) store.write(next, ref)
                            teamReadAfter = nanos
                            _state.value = state.value.copy(error = null)
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        _state.value = state.value.copy(error = e.message ?: "Could not read this page.")
                        teamReadAfter = System.nanoTime() + 1_000_000_000L
                    }
                    return@collect
                }
                val request = fieldReview.value?.takeIf { it.busy } ?: return@collect
                if (!wantsFrames || frame.capturedAtMonotonicTimeNanos < readAfterNanos) return@collect
                val moveRead = team && request.region.id in setOf("FastMoveRow", "ChargedMoveRowA", "ChargedMoveRowB")
                try {
                    val bitmap = frame.bitmap
                    val lines = if (team) RegistrationScreenshotReader.readViewport(bitmap)
                        else RegistrationScreenshotReader.readField(bitmap, request.region)
                    val read = if (team) {
                        val region = request.region.id
                        val reference = requireNotNull(catalogue)
                        val page = DetailPageReader(reference).read(lines, requirePageAnchor = !moveRead)
                        val otherSlot = when (region) {
                            "ChargedMoveRowA" -> scanImport.resolution.value?.chargedMoves?.getOrNull(1)
                            "ChargedMoveRowB" -> scanImport.resolution.value?.chargedMoves?.getOrNull(0)
                            else -> null
                        }
                        val moves = page.fields.filter { it.field == "CHARGED" }
                        val fields = when (request.region.id) {
                            "CombatPower" -> page.fields.filter { it.field == "CP" }
                            "SpeciesName" -> page.fields.filter { it.field == "TITLE" }
                            "HpRow" -> page.fields.filter { it.field == "HP" }
                            "ShadowStatus" -> page.fields.filter { it.field == "STATUS" }.ifEmpty {
                                page.fields.firstOrNull { it.field == "SHADOW" }
                                    ?.let { listOf(it.copy(field = "STATUS", value = "shadow")) }.orEmpty()
                            }
                            "FastMoveRow" -> page.fields.filter { it.field == "FAST" }
                            "ChargedMoveRowA", "ChargedMoveRowB" -> when (moves.size) {
                                2 -> listOf(moves[if (region == "ChargedMoveRowA") 0 else 1])
                                1 -> moves.takeUnless { it.first().value.equals(otherSlot, ignoreCase = true) }.orEmpty()
                                else -> emptyList()
                            }
                            else -> emptyList()
                        }
                        page.copy(fields = fields)
                    } else RegistrationFieldReader(requireNotNull(catalogue)).read(request.region.id, lines)
                    mutex.withLock {
                        if (fieldRequest.get() != request.requestId || activeScanDraft()?.cardId != request.cardId) return@withLock
                        if (moveRead && read.fields.isEmpty()) {
                            if (moveRequest != request.requestId) {
                                moveRequest = request.requestId
                                moveAttempts = 0
                            }
                            if (++moveAttempts < 3) {
                                readAfterNanos = frame.capturedAtMonotonicTimeNanos + 120_000_000L
                                return@withLock
                            }
                        }
                        fieldTimeout?.cancel()
                        _fieldReview.value = request.copy(busy = false, read = read, rawText = lines.joinToString("\n") { it.text },
                            message = if (read.fields.isEmpty()) "No clear ${RegistrationFields.label(request.region.id)}. Align and retry." else "Use this reading for ${RegistrationFields.label(request.region.id)}?",
                            capturedAt = frame.capturedAtWallTimeMillis, width = bitmap.width, height = bitmap.height)
                        readAfterNanos = Long.MAX_VALUE
                        alignment.hideForRead(false)
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (fieldRequest.get() == request.requestId) {
                        fieldTimeout?.cancel()
                        _fieldReview.value = request.copy(busy = false, message = "Unable to read: ${error.message}")
                        alignment.hideForRead(false)
                    }
                }
            }
        }
    }

    fun stop() {
        teamMode = false
        bulkMode = false
        teamReadAfter = Long.MAX_VALUE
        dismissField()
        cryRequest.incrementAndGet()
        cryJob?.cancel()
        cryJob = null
        _cry.value = RegistrationCryState()
        alignment.close()
        job?.cancel()
        job = null
        _state.value = _state.value.copy(scanning = false)
    }

    private suspend fun acceptDraft(draft: RegistrationDraft) {
        val resolution = draft.resolve(requireNotNull(catalogue))
        persist(draft)
        _state.value = _state.value.copy(draft = draft, resolution = resolution, error = null)
    }

    private suspend fun persistCard(draft: RegistrationDraft) {
        val resolution = draft.resolve(requireNotNull(catalogue))
        val card = draft.card(resolution) ?: return
        if (draft.saved) return
        _state.value = _state.value.copy(saving = true)
        try {
            // Stable cardId survives process loss between the insert and the saved flag.
            database.ownedPokemonDao().addScannedPokemon(card.toEntity())
            val saved = draft.copy(saved = true)
            persist(saved)
            writeAtomic(AtomicFile(File(directory, "${draft.cardId}.json")), json.encodeToString(saved))
            dismissField()
            _state.value = _state.value.copy(draft = saved)
        } finally { _state.value = _state.value.copy(saving = false) }
    }

    private fun mutate(action: suspend () -> Unit) {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    if (catalogue == null) return@withLock
                    action()
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    _state.value = _state.value.copy(error = "Unable to save: ${error.message}")
                }
            }
        }
    }

    private fun persist(draft: RegistrationDraft) = writeAtomic(draftFile, json.encodeToString(draft))

    private fun writeAtomic(file: AtomicFile, value: String) {
        directory.mkdirs()
        val stream = file.startWrite()
        try { stream.write(value.toByteArray(Charsets.UTF_8)); file.finishWrite(stream) }
        catch (error: Exception) { file.failWrite(stream); throw error }
    }
}
