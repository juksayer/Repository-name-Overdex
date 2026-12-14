package com.example.overdex.ui

import com.example.overdex.battle.history.RecentMatchResult
import com.example.overdex.battle.history.recentMatchResults
import com.example.overdex.battle.preview.directoryCropRegion
import com.example.overdex.battle.preview.withDirectoryCropRegion
import com.example.overdex.battle.team.review
import com.example.overdex.battle.team.suggestSwap
import com.example.overdex.battle.team.ReviewCard
import com.example.overdex.model.BinderLeague
import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.overdex.battle.custody.PlayerTeamRosterSlotWitnessed
import androidx.room.withTransaction
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.example.overdex.CalibrationManager
import com.example.overdex.OverdexApplication
import com.example.overdex.data.DroidballDexEntry
import com.example.overdex.battle.custody.InMemoryTestimonyCustody
import com.example.overdex.battle.custody.MatchRecordStarted
import com.example.overdex.battle.custody.PlayerTeamSlotConfigured
import com.example.overdex.battle.custody.BattleOverlayOpened
import com.example.overdex.battle.custody.BattleOverlayOpenReason
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.TeamSelectScanStartedByUser
import com.example.overdex.battle.custody.ScreenIgnoredByUser
import com.example.overdex.battle.custody.ObservationRestartedByUser
import com.example.overdex.battle.custody.ObservationSessionStoppedByUser
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.debug.observatory.ObservationRecorder
import com.example.overdex.battle.observation.PersistedCountdownGlyphWitness
import com.example.overdex.battle.observation.PersistedVsScreenWitness
import com.example.overdex.battle.observation.PersistedOutOfBattleMenuWitness
import com.example.overdex.battle.observation.DroidballService
import com.example.overdex.battle.observation.DroidballRuntimeState
import com.example.overdex.battle.observation.DroidballSignal
import com.example.overdex.battle.observation.DroidballSession
import com.example.overdex.battle.observation.DeviceMotionPulseWitness
import com.example.overdex.battle.observation.DecisiveBattleCrySpeciesWitness
import com.example.overdex.battle.observation.DroidballMatchLedger
import com.example.overdex.battle.observation.NextMatchVsWatcher
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.MatchEnded
import com.example.overdex.battle.custody.VisualCaptureGapObserved
import com.example.overdex.battle.custody.PlayerTeamRosterConfirmation
import com.example.overdex.battle.observation.DroidballOverlayPresentation
import com.example.overdex.battle.observation.Match
import com.example.overdex.battle.observation.ObservationDispatcher

import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.InMemoryRealityTimeline
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.battle.observation.CropCaptureWitness
import com.example.overdex.battle.observation.BattleWitnessContracts
import com.example.overdex.battle.observation.BattleCropContracts
import com.example.overdex.battle.observation.FirstLiveCombatRouter
import com.example.overdex.battle.observation.CustomCropCaptureWitness
import com.example.overdex.battle.observation.PersistedOutcomeTextWitness
import com.example.overdex.battle.observation.RocketVictorySummaryWitness
import com.example.overdex.battle.observation.PersistedOutcomePhraseWitness
import com.example.overdex.battle.observation.PersistedFastMoveEffectivenessWitness
import com.example.overdex.battle.observation.PersistedAnnouncementWitness
import com.example.overdex.battle.observation.PersistedAnnouncementSpeciesWitness
import com.example.overdex.battle.observation.PersistedPlayerEntrySpeciesWitness
import com.example.overdex.battle.observation.PersistedAnnouncementPhraseWitness
import com.example.overdex.battle.observation.PersistedAttackIncomingWitness
import com.example.overdex.battle.observation.PersistedPlayerInactiveHpBarWitness
import com.example.overdex.battle.observation.PersistedActiveHpBarCadenceWitness
import com.example.overdex.battle.observation.FinalHitRecording
import com.example.overdex.battle.observation.LiveActiveHpBarWitness
import com.example.overdex.battle.observation.LiveActiveHpBarBorderCadenceWitness
import com.example.overdex.battle.observation.LiveActiveHpBarBorderPulseWitness
import com.example.overdex.battle.observation.LiveHpEffectivenessTextWitness
import com.example.overdex.battle.observation.LiveActiveHpBarDamageTickWitness
import com.example.overdex.battle.observation.LiveFastMoveRecipientVisualArtifactWitness
import com.example.overdex.battle.observation.LiveFastMoveRecipientVisualCadenceWitness
import com.example.overdex.battle.observation.LiveActiveHpBarFrameHub
import com.example.overdex.battle.observation.LivePlayerChargeMoveEnergyFillWitness
import com.example.overdex.battle.observation.PersistedPlayerChargeMoveEnergyFillCadenceWitness
import com.example.overdex.battle.observation.LiveOverlaySpeciesPipeline
import com.example.overdex.battle.observation.PersistedTrainerInactiveTimerOverlayClearanceWitness
import com.example.overdex.battle.observation.PersistedOpponentBattleResourceWitness
import com.example.overdex.battle.observation.PersistedPlayerPokeBallWitness
import com.example.overdex.battle.observation.TeamResourceSnapshotGate
import com.example.overdex.battle.observation.PokemonFaintWitness
import com.example.overdex.battle.observation.InactiveBenchSnapshotGate
import com.example.overdex.battle.observation.MatchOutcomeCaptureGate
import com.example.overdex.battle.observation.PokemonGoTypeIconMatcher
import com.example.overdex.battle.observation.PersistedActivePokemonTypeWitness
import com.example.overdex.battle.observation.TeamSelectCalibration
import com.example.overdex.battle.observation.TeamSelectCalibrationStore
import com.example.overdex.battle.observation.TeamSelectCropContracts
import com.example.overdex.battle.observation.TeamSelectSnapshotCaptureWitness
import com.example.overdex.battle.observation.PersistedTeamSelectPartyWitness
import com.example.overdex.battle.observation.PersistedTeamSelectLeagueWitness
import com.example.overdex.battle.observation.PersistedPlayerTeamRosterSlotWitness
import com.example.overdex.battle.observation.PersistedPlayerTeamRosterSpriteWitness
import com.example.overdex.battle.observation.TeamSelectSpriteMatcher
import com.example.overdex.data.observation.YouWinRecognizer
import com.example.overdex.data.observation.GoodEffortRecognizer
import com.example.overdex.battle.artifact.FileCropArtifactStore
import com.example.overdex.battle.artifact.FileAudioArtifactStore
import com.example.overdex.battle.audio.AudioCaptureWitness
import com.example.overdex.battle.audio.PersistedBattleCryCandidateWitness
import com.example.overdex.battle.audio.PersistedCountdownCryCueWitness
import com.example.overdex.battle.archive.ArchiveDirectoryManager
import com.example.overdex.battle.archive.MatchArchiveExportMode
import com.example.overdex.battle.archive.MatchArchiveSource
import com.example.overdex.battle.team.CurrentBattleTeam
import com.example.overdex.battle.team.CurrentBattleTeamStore
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource as ObserverSource
import com.example.overdex.data.LocalCryProvider
import com.example.overdex.data.FieldNoteRepository
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.data.PokemonBiographyCatalog
import com.example.overdex.data.PokemonJsonLoader
import com.example.overdex.data.PokemonRepository
import com.example.overdex.data.SpeciesJsonLoader
import com.example.overdex.data.SpriteProvider
import com.example.overdex.data.local.toDomain
import com.example.overdex.data.local.toEntity
import com.example.overdex.data.local.PokedexDatabase
import com.example.overdex.data.local.PokemonEntity
import com.example.overdex.data.observation.DroidballObservationInput
import com.example.overdex.model.*
import com.example.overdex.model.navigation.ActionNode
import com.example.overdex.model.navigation.DirectoryNode
import com.example.overdex.model.navigation.TreeNodeIcon
import com.example.overdex.model.navigation.InstrumentCommand
import com.example.overdex.model.navigation.InstrumentTree
import com.example.overdex.model.observation.InstrumentDeploymentState
import com.example.overdex.model.observation.ObservationSessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.util.Collections

class PokedexViewModel(application: Application) : AndroidViewModel(application) {
    private val overDexApplication = application as OverdexApplication
    val interruptedObservationNotice = overDexApplication.interruptedObservationNotice

    /**
     * Keep identity crops responsive, while placing all other PNG work on a
     * bounded lane.  An unbounded IO pool allowed dozens of full-size crop
     * encodes to coexist and made the process vulnerable to memory reclaim.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val auxiliaryCaptureDispatcher = Dispatchers.IO.limitedParallelism(2)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val combatCaptureDispatcher = Dispatchers.IO.limitedParallelism(2)

    private val db = PokedexDatabase.getDatabase(application)
    private val pokemonDao = db.pokemonDao()

    val spriteProvider: SpriteProvider = LocalSpriteProvider(application.assets)
    private val cryProvider = LocalCryProvider(application.assets)

    private val gameMasterLoader = GameMasterLoader(application)
    private val terminalSwipeVocabulary = com.example.overdex.data.TerminalSwipeVocabulary(gameMasterLoader)
    suspend fun loadTerminalSwipeWords(): List<String> = terminalSwipeVocabulary.load()
    private val pokemonRepository = PokemonRepository(
        pokemonDao = pokemonDao,
        spriteProvider = spriteProvider,
        gameMasterLoader = gameMasterLoader,
        cryProvider = cryProvider,
    )
    private val pokemonLoader = PokemonJsonLoader(application)
    @Volatile var isOverdexVisible: Boolean = true
    val guidedRegistration by lazy {
        com.example.overdex.data.registration.GuidedRegistrationController(
            application, viewModelScope, pokemonRepository, gameMasterLoader, { isOverdexVisible }
        )
    }
    private var registrationRequested = false

    private var teamImportRequested = false
    private var bulkImportRequested = false

    fun startGuidedRegistration(team: Boolean = false, bulk: Boolean = false) {
        if (DroidballService.isRunning() || _deploymentState.value != InstrumentDeploymentState.IDLE ||
            !guidedRegistration.readyToScan || (!team && guidedRegistration.state.value.draft?.saved == true)) return
        teamImportRequested = team
        bulkImportRequested = bulk
        registrationRequested = true
        _deploymentState.value = InstrumentDeploymentState.REQUESTING_PERMISSIONS
    }

    fun saveImportedTeam() = guidedRegistration.saveImportedTeam { session ->
        val stamp = java.text.SimpleDateFormat("MMM d HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date(session.startedAt))
        val teams = currentBattleTeamStore.savedTeams.value
        val base = "Imported $stamp"
        val name = teams.find { it.id == session.id }?.name ?: generateSequence(1) { it + 1 }
            .map { if (it == 1) base else "$base ($it)" }
            .first { candidate -> teams.none { it.name.equals(candidate, true) } }
        currentBattleTeamStore.saveNamed(name, session.lineup, session.id)
    }

    fun openTeamImport(bulk: Boolean = false) { _pendingCommand.tryEmit(InstrumentCommand.OpenTeamImport(bulk)) }
    fun openGuidedRegistration() { _pendingCommand.tryEmit(InstrumentCommand.OpenCapture) }
    fun stopGuidedRegistration() { if (registrationRequested) stopObservation() }
    private val fieldNoteRepository = FieldNoteRepository(application)
    private val pokemonBiographies by lazy {
        fun read(name: String) = application.assets.open(name).bufferedReader().use { it.readText() }
        runCatching { PokemonBiographyCatalog(read("pokemon_biography_index.json"), read("pokemon_biographies.json")) }
            .onFailure { Log.w("PokemonBiography", "Could not load the biography catalogue", it) }
            .getOrNull()
    }
    
    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()
    private val _searchRequest = MutableStateFlow(SearchRequest())
    val searchRequest = _searchRequest.asStateFlow()

    private val _observationSessionState = MutableStateFlow(value = ObservationSessionState.IDLE)
    val observationSessionState = _observationSessionState.asStateFlow()

    private val _deploymentState = MutableStateFlow(
        when (DroidballService.runtimeState.value) {
            DroidballRuntimeState.STOPPED -> InstrumentDeploymentState.IDLE
            DroidballRuntimeState.STARTING -> InstrumentDeploymentState.DEPLOYING
            DroidballRuntimeState.ACTIVE -> InstrumentDeploymentState.OBSERVING
        }
    )
    val deploymentState = _deploymentState.asStateFlow()

    private val _frameCount = MutableStateFlow(0L)
    val frameCount = _frameCount.asStateFlow()

    private var observationDispatcher = ObservationDispatcher()
    private var droidballSignalJob: kotlinx.coroutines.Job? = null
    private var teamConfigurationJob: Job? = null
    private var nextMatchVsWatcher: NextMatchVsWatcher? = null
    private val fieldMatchLedger = DroidballMatchLedger()
    private val archiveDirectoryManager = ArchiveDirectoryManager(application)
    /** One coordinator spans every match in a Droidball field session. */
    private val cropArtifactStore = FileCropArtifactStore(application.filesDir)
    private val currentBattleTeamStore = CurrentBattleTeamStore(application)
    val currentBattleTeam = currentBattleTeamStore.team
    val pendingScannedRoster = currentBattleTeamStore.pendingScannedRoster
    val savedBattleTeams = currentBattleTeamStore.savedTeams
    private val binderStore = com.example.overdex.data.OwnedBinderStore(application)
    val customBinders = binderStore.binders
    val ownedTeamChoices = db.ownedPokemonDao().getAllOwnedPokemonWithSpecies().map { rows ->
        com.example.overdex.battle.team.OwnedBattleTeamChoice.fromCards(rows.map { it.owned.toDomain() })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** Ready lineups from both named snapshots and the trainer's owned-card teams. */
    val selectableBattleTeams = combine(savedBattleTeams, ownedTeamChoices) { saved, owned ->
        val species = owned.flatMap { it.members }.map { it.speciesId }.distinct().mapNotNull { id ->
            pokemonRepository.getPokemonById(id)?.let { id to it }
        }.toMap()
        val forms = owned.flatMap { it.members }.mapNotNull { it.speciesName }.distinct().mapNotNull { name ->
            pokemonRepository.getPokemonByName(name)?.takeIf { it.name.equals(name, true) }?.let { name to it }
        }.toMap()
        saved + owned.mapNotNull { choice ->
            choice.resolve(species, forms)?.let { team ->
                com.example.overdex.battle.team.SavedBattleTeam("owned:${choice.name}", "CARDS: ${choice.name}", team)
            }
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** Export work survives an Activity/ViewModel recreation while the process remains alive. */
    private val archiveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val archiveMutex = Mutex()
    private var activeCheckpointJob: Job? = null
    private val retainedMatchCheckpoints = java.util.concurrent.ConcurrentHashMap<MatchId, Job>()
    /** A Match record is retained once, whether it ends by a result or capture stops early. */
    private val retainedMatchIds = Collections.synchronizedSet(mutableSetOf<String>())
    // Accessed on the UI collector; only waiting refresh jobs are cancelled, never a write.
    private val completedEvidenceArchiveRefreshes = mutableMapOf<String, Job>()

    private val _activeMatch = MutableStateFlow<Match?>(null)
    val activeMatch = _activeMatch.asStateFlow()
    private val _droidballSession = MutableStateFlow<DroidballSession?>(null)
    val droidballSession = _droidballSession.asStateFlow()
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val replayPreparation by lazy {
        com.example.overdex.battle.replay.ReplayPreparationCoordinator(
            application, archiveScope,
            _droidballSession.flatMapLatest { session ->
                session?.phase?.map { phase ->
                    phase == com.example.overdex.battle.observation.DroidballSessionPhase.ENDED ||
                        (session.hasCompletedMatch && phase in setOf(
                            com.example.overdex.battle.observation.DroidballSessionPhase.RESULT,
                            com.example.overdex.battle.observation.DroidballSessionPhase.NAVIGATION_IDLE,
                        ))
                } ?: flowOf(true)
            },
            pokemonRepository::getPokemonByName, pokemonRepository::getAllSpeciesNames,
        )
    }
    private val nicknameQuestions = MutableStateFlow(emptyList<com.example.overdex.battle.team.PartyNicknameQuestion>())
    internal val partyNicknameQuestions = nicknameQuestions.asStateFlow()

    internal fun answerPartyNickname(question: com.example.overdex.battle.team.PartyNicknameQuestion, cardId: String?) {
        if (question !in nicknameQuestions.value) return
        nicknameQuestions.update { it - question }
        val card = question.cards.singleOrNull { it.id == cardId } ?: return
        val session = _droidballSession.value ?: return
        fun current() = _droidballSession.value === session && session.match.matchId == question.matchId &&
            session.match.observationAttemptStartedAtNanos == question.attempt && session.canObserveTeamSelect &&
            !session.battleSurfaceEstablished.value && question.stillApplies(currentBattleTeam.value) &&
            currentBattleTeam.value.members.none { it.slot != question.slot && it.ownedPokemonId == card.id }
        if (!current()) return
        viewModelScope.launch {
            try {
                val dao = db.ownedPokemonDao()
                val confirmed = db.withTransaction {
                    val row = dao.getOwnedPokemonById(card.id).first() ?: return@withTransaction false
                    if (!current() || row.toDomain().copy(speciesName = row.speciesName ?: card.speciesName) != card)
                        return@withTransaction false
                    if (row.displayName.isNullOrBlank()) dao.updateOwnedPokemon(row.copy(
                        displayName = question.text, updatedAt = System.currentTimeMillis()))
                    true
                }
                if (!confirmed || !current()) return@launch
                val team = currentBattleTeam.value
                val member = team.members.singleOrNull { it.slot == question.slot }
                if (member != null) saveCurrentBattleTeam(team.copy(members = team.members.map {
                    if (it.slot == question.slot) it.copy(ownedPokemonId = card.id) else it
                }))
                val species = member?.speciesName ?: card.speciesName ?: pokemonRepository.getPokemonById(card.speciesId)?.name
                if (species != null && session.canObserveTeamSelect && !session.battleSurfaceEstablished.value &&
                    session.match.observationAttemptStartedAtNanos == question.attempt && _droidballSession.value === session) {
                    session.match.custody.submitTestimony(SourceId("TRAINER_CONFIRMED_PARTY_NICKNAME"),
                        PlayerTeamRosterSlotWitnessed(question.slot, species, card.speciesId),
                        System.currentTimeMillis(), 1f, listOf(question.cropId), System.nanoTime())
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                Log.e("CURRENT_TEAM", "Could not save confirmed party nickname", error)
                android.widget.Toast.makeText(getApplication(), "Could not save the nickname. Try again in Team Select.",
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    val fieldTeamEditor by lazy {
        com.example.overdex.battle.team.FieldTeamEditor(
            pokemonRepository, viewModelScope,
            canEdit = { _droidballSession.value?.canEditTeam == true },
            loadOwnedCards = { db.ownedPokemonDao().getAllOwnedPokemonWithSpecies().first().map { it.owned.toDomain() } },
            saveToCollection = ::saveFieldTeamCollection,
            save = ::saveCurrentBattleTeam,
        )
    }
    private val _latestMatchArchiveSource =
        MutableStateFlow<com.example.overdex.battle.archive.MatchArchiveSource?>(null)
    val latestMatchArchiveSource = _latestMatchArchiveSource.asStateFlow()
    private val directoryCropPreviewFeed = com.example.overdex.battle.preview.DirectoryCropPreviewFeed(application.filesDir, sources = {
        listOfNotNull(_activeMatch.value?.let { MatchArchiveSource(MatchId(it.matchId), it.realityTimeline) },
            _latestMatchArchiveSource.value)
    }, screenGeometry = directoryCalibrationScreenGeometry())
    val directoryCropPreviews = directoryCropPreviewFeed.states().stateIn(viewModelScope,
        SharingStarted.WhileSubscribed(stopTimeoutMillis = 0),
        com.example.overdex.battle.preview.DirectoryCropPreviewState())
    suspend fun loadDirectoryCalibrationFrame() = directoryCropPreviewFeed.loadCalibrationFrame()

    fun loadDirectoryCalibration(): com.example.overdex.ui.components.DirectoryCalibrationSnapshot {
        val screen = directoryCalibrationScreenGeometry()
        val profile = com.example.overdex.data.MatchCalibrationProfileStore(getApplication()).activeSummary()
        val model = listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL)
            .map(String::trim).filter(String::isNotBlank).joinToString(" ")
        return com.example.overdex.ui.components.DirectoryCalibrationSnapshot(
            CalibrationManager(getApplication()).load(),
            profile?.id,
            screen,
            profileMatchesDevice = profile == null || com.example.overdex.data.CalibrationProfileCompatibility.matchesDevice(
                profile, model, screen.width, screen.height),
        )
    }

    private fun directoryCalibrationScreenGeometry(): com.example.overdex.battle.preview.DirectoryCalibrationScreenGeometry {
        val manager = getApplication<Application>().getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager
        val bounds = manager.maximumWindowMetrics.bounds
        return com.example.overdex.battle.preview.DirectoryCalibrationScreenGeometry(bounds.width(), bounds.height())
    }

    suspend fun saveDirectoryCalibration(
        expected: com.example.overdex.ui.components.DirectoryCalibrationSnapshot,
        request: com.example.overdex.ui.components.DirectoryCropEditSave,
    ): Boolean = withContext(Dispatchers.IO) {
        val current = loadDirectoryCalibration()
        // Never replace a profile or crop that changed while this draft was open.
        if (!current.profileMatchesDevice || !expected.profileMatchesDevice ||
            current.profileId != expected.profileId || current.screenGeometry != expected.screenGeometry ||
            current.calibration.directoryCropRegion(request.slot) != expected.calibration.directoryCropRegion(request.slot)) {
            return@withContext false
        }
        val updated = current.calibration.withDirectoryCropRegion(request.slot, request.region)
        if (updated.directoryCropRegion(request.slot) != request.region) return@withContext false
        CalibrationManager(getApplication()).save(updated)
    }

    private val summaryHandoff = com.example.overdex.ui.navigation.MatchSummaryHandoff()
    private val summaryInbox = com.example.overdex.ui.navigation.MatchSummaryInboxStore(application)
    private val summaryInboxMutex = Mutex()
    private val summaryInboxReady = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val summarySources = java.util.concurrent.ConcurrentHashMap<String, MatchArchiveSource>()
    val pendingMatchSummary = summaryHandoff.pending
    val lastMatchSummaryBatch = summaryHandoff.delivered

    private val _recentFieldResults = MutableStateFlow<List<RecentMatchResult>>(emptyList())
    internal val recentFieldResults = _recentFieldResults.asStateFlow()

    init {
        archiveScope.launch {
            summaryInboxMutex.withLock {
                runCatching { summaryHandoff.restore(summaryInbox.readState()) }
                    .onFailure { Log.w("MATCH_SUMMARY", "Unable to restore pending summaries", it) }
            }
            summaryInboxReady.complete(Unit)
        }
        viewModelScope.launch {
            val cached = com.example.overdex.battle.history.BattleRecordStore(application).readRecentResults()
            _recentFieldResults.value = recentMatchResults(_recentFieldResults.value, cached)
        }
        // Recover a preparation interrupted by process death without scanning every old match.
        archiveScope.launch {
            archiveDirectoryManager.listArchives().firstOrNull()?.let { replayPreparation.warm(it.uri) }
        }
    }

    fun acknowledgeMatchSummary(matchIds: List<String>) {
        summaryHandoff.acknowledge(matchIds)
        persistSummaryInbox()
    }

    /** Resolve the selected ID only; a new live match must never replace an older row. */
    suspend fun loadMatchSummary(matchId: String): com.example.overdex.battle.archive.MatchArchive? =
        withContext(Dispatchers.IO) {
            summaryInboxReady.await()
            summarySources[matchId]?.snapshot() ?: summaryInbox.readArchive(matchId)
        }

    private fun persistSummaryInbox(source: MatchArchiveSource? = null) {
        archiveScope.launch {
            summaryInboxReady.await()
            summaryInboxMutex.withLock {
                runCatching { saveSummaryInbox(source) }
                    .onFailure { Log.w("MATCH_SUMMARY", "Unable to save comparison records", it) }
            }
        }
    }

    /** I/O only, under summaryInboxMutex. Publish membership after its available snapshots. */
    private fun saveSummaryInbox(source: MatchArchiveSource? = null) {
        val state = summaryHandoff.snapshotState()
        val sources = (state.pendingIds + state.deliveredIds).distinct().mapNotNull(summarySources::get) + listOfNotNull(source)
        sources.distinctBy { it.matchId }.forEach { summaryInbox.upsert(it.snapshot()) }
        summaryInbox.saveState(state)
    }

    fun getFieldNotes(pokemonId: Int) = flow {
        emit(fieldNoteRepository.getFieldNotesForPokemon(pokemonId))
    }.flowOn(Dispatchers.IO)

    suspend fun getBiography(pokemonId: Int) = withContext(Dispatchers.IO) {
        pokemonBiographies?.forSpecies(pokemonId)
    }

    // Instrument Workspace
    private val instrumentTree = InstrumentTree(
        listOf(
            ActionNode("Launch Droidball", InstrumentCommand.LaunchDroidball),
            ActionNode("OVERDEX", InstrumentCommand.OpenSearch),
            ActionNode("Getting Started", InstrumentCommand.OpenGettingStarted),
            ActionNode("Field Notes", InstrumentCommand.OpenFieldNotes, TreeNodeIcon.JOURNAL),
            DirectoryNode("BATTLE", listOf(
                ActionNode("Add Pokémon", InstrumentCommand.AddSpecimen),
                ActionNode("Current Team", InstrumentCommand.OpenCurrentTeam),
                DirectoryNode(
                    "BINDERS",
                    listOf(
                        ActionNode(
                            "All Owned",
                            InstrumentCommand.OpenOwnedBinder(com.example.overdex.model.OwnedPokemonBinder.ALL),
                            icon = TreeNodeIcon.BINDER,
                        ),
                        ActionNode(
                            "Favorites",
                            InstrumentCommand.OpenOwnedBinder(com.example.overdex.model.OwnedPokemonBinder.FAVORITES),
                            icon = TreeNodeIcon.BINDER,
                        ),
                        ActionNode(
                            "Shadow",
                            InstrumentCommand.OpenOwnedBinder(com.example.overdex.model.OwnedPokemonBinder.SHADOW),
                            icon = TreeNodeIcon.BINDER,
                        ),
                        ActionNode(
                            "Shiny",
                            InstrumentCommand.OpenOwnedBinder(com.example.overdex.model.OwnedPokemonBinder.SHINY),
                            icon = TreeNodeIcon.BINDER,
                        ),
                    ),
                    icon = TreeNodeIcon.BINDER,
                ),
                DirectoryNode("Match", listOf(
                    ActionNode("Replay Editor", InstrumentCommand.OpenReplayEditor)
                )),
                ActionNode("Records", InstrumentCommand.OpenBattleRecords),
                ActionNode("Match History", InstrumentCommand.OpenBattleHistory),
                ActionNode("Tournaments", InstrumentCommand.OpenTournament)
            )),
            ActionNode("INTUEOR", InstrumentCommand.OpenSignalObservatory),
            ActionNode("PROFILE", InstrumentCommand.OpenProfile),
            ActionNode("Calibration", InstrumentCommand.OpenDirectoryCalibration),
            ActionNode("Home Screen", InstrumentCommand.OpenHomeSettings)
        )
    )

    private val _treeState = MutableStateFlow(instrumentTree.getState())
    val treeState = _treeState.asStateFlow()

    init {
        viewModelScope.launch {
            customBinders.collect { custom ->
                instrumentTree.replaceChildren("/BATTLE/BINDERS",
                    listOf(ActionNode("Add or Edit Binders", InstrumentCommand.ManageBinders)) +
                        (com.example.overdex.model.OwnedPokemonBinder.entries + custom).map {
                            ActionNode(it.displayName, InstrumentCommand.OpenOwnedBinder(it), TreeNodeIcon.BINDER)
                        })
                _treeState.value = instrumentTree.getState()
            }
        }
    }

    // Command handling
    private val _pendingCommand = MutableSharedFlow<InstrumentCommand>(extraBufferCapacity = 1)
    val pendingCommand = _pendingCommand.asSharedFlow()

    /** Desktop shortcuts and the directory dispatch the same existing workflows. */
    fun launchInstrumentProgram(command: InstrumentCommand) {
        _pendingCommand.tryEmit(command)
    }

    fun handleUp() {
        instrumentTree.moveSelection(-1)
        _treeState.value = instrumentTree.getState()
    }

    fun handleDown() {
        instrumentTree.moveSelection(1)
        _treeState.value = instrumentTree.getState()
    }

    fun handleLeft() {
        instrumentTree.collapseOrParent()
        _treeState.value = instrumentTree.getState()
    }

    fun handleRight() {
        instrumentTree.openOrEnterSelected()
        _treeState.value = instrumentTree.getState()
    }

    fun handleA() {
        instrumentTree.executeSelected()?.let { command ->
            _pendingCommand.tryEmit(command)
        }
        _treeState.value = instrumentTree.getState()
    }

    fun handleTreeNode(path: String) {
        instrumentTree.executePath(path)?.let { command ->
            _pendingCommand.tryEmit(command)
        }
        _treeState.value = instrumentTree.getState()
    }

    fun handleB() {
        handleLeft()
    }

    fun finishDirectoryRegistration() {
        instrumentTree.collapse("/BATTLE/Add Pokémon")
        _treeState.value = instrumentTree.getState()
    }

    // App-session state for the boot sequence
    private val _hasBootedInSession = MutableStateFlow(value = false)
    val hasBootedInSession = _hasBootedInSession.asStateFlow()

    fun markBooted() {
        _hasBootedInSession.value = true
    }

    fun toggleObservation() {
        if (_deploymentState.value == InstrumentDeploymentState.RETURNING) return
        // The foreground service is the authority. A recreated screen must
        // always be able to stop an already-running capture, even if its
        // presentation state has not caught up yet.
        if (DroidballService.isRunning()) {
            stopObservation()
            return
        }
        val current = _deploymentState.value
        if (current == InstrumentDeploymentState.IDLE) {
            startObservation()
        } else if (current == InstrumentDeploymentState.OBSERVING || 
                   current == InstrumentDeploymentState.DEPLOYING ||
                   current == InstrumentDeploymentState.READY) {
            stopObservation()
        }
    }

    fun startObservation() {
        if (_deploymentState.value != InstrumentDeploymentState.IDLE) return
        overDexApplication.acknowledgeInterruptedObservation()
        _deploymentState.value = InstrumentDeploymentState.REQUESTING_PERMISSIONS
    }

    fun onPermissionsGranted() {
        _deploymentState.value = InstrumentDeploymentState.READY
    }

    /** Consent was explicit in the shade; this must not ask the shell to launch another dialog. */
    fun deployInstrumentFromShade(resultCode: Int, data: android.content.Intent): Boolean {
        if (_deploymentState.value != InstrumentDeploymentState.IDLE || DroidballService.isRunning()) return false
        overDexApplication.acknowledgeInterruptedObservation()
        return try {
            deployInstrument(resultCode, data)
            true
        } catch (error: RuntimeException) {
            stopObservation()
            throw error
        }
    }

    fun deployInstrument(resultCode: Int, data: android.content.Intent) {
        if (registrationRequested) {
            droidballSignalJob?.cancel()
            guidedRegistration.start(teamImportRequested, bulkImportRequested)
            _deploymentState.value = InstrumentDeploymentState.DEPLOYING
            DroidballService.start(getApplication(), resultCode, data, registration = true)
            return
        }
        startFreshMatch(resultCode, data, startCaptureService = true)
    }

    private fun startFreshMatch(resultCode: Int, data: android.content.Intent, startCaptureService: Boolean): Match {
        // Completed summaries remain pending while the player records another match.
        _deploymentState.value = InstrumentDeploymentState.DEPLOYING
        
        // Initialize Match
        val matchId = java.util.UUID.randomUUID().toString()
        val match = Match(
            matchId = matchId,
            custody = InMemoryTestimonyCustody(),
            realityTimeline = InMemoryRealityTimeline(),
            pokemonKnowledge = pokemonRepository,
            // Opt-in for a separately authorized device timing trial; no UI or testimony output.
            processingDiagnostics = if (com.example.overdex.BuildConfig.DEBUG && java.io.File(
                getApplication<Application>().filesDir, "diagnostics/enable-match-processing-profile").isFile)
                com.example.overdex.battle.observation.MatchProcessingDiagnostics() else null,
        )
        nicknameQuestions.value = emptyList()
        val session = DroidballSession(match)
        DroidballOverlayPresentation.clearOpponentSpecies()
        DroidballOverlayPresentation.showNavigationIdle()
        // A battle HUD is evidence before GO and remains evidence afterward. GO
        // changes the match boundary; it must not decide whether visible battle
        // information is preserved.
        val battleEvidenceLive: () -> Boolean = {
            !session.hasCompletedMatch && (session.phase.value == com.example.overdex.battle.observation.DroidballSessionPhase.COUNTDOWN ||
                session.phase.value == com.example.overdex.battle.observation.DroidballSessionPhase.BATTLE_ACTIVE ||
                session.battleSurfaceEstablished.value ||
                DroidballOverlayPresentation.mode.value == com.example.overdex.battle.observation.DroidballOverlayMode.BATTLE_HUD ||
                DroidballOverlayPresentation.mode.value == com.example.overdex.battle.observation.DroidballOverlayMode.BATTLE_LIVE)
        }
        // The announcement carries entry species names before 3/2/1. The heavier
        // HUD witnesses still wait for the countdown boundary.
        val announcementEvidenceLive: () -> Boolean = {
            session.phase.value in setOf(
                com.example.overdex.battle.observation.DroidballSessionPhase.SEEKING_TEAM_SELECT,
                com.example.overdex.battle.observation.DroidballSessionPhase.TEAM_SELECT_ACTIVE
            ) || battleEvidenceLive()
        }
        // HP evidence belongs to the live battle surface. Follow the same
        // surface signal that opens the overlay instead of waiting for the
        // later BATTLE_ACTIVE phase transition; that transition can arrive
        // after the first usable HP frames, or be missed by a session listener.
        val activeHpEvidenceLive: () -> Boolean = {
            battleEvidenceLive()
        }
        DroidballOverlayPresentation.showSessionPhase(session.phase.value)
        viewModelScope.launch {
            session.battleSurfaceEstablished.collect { entered ->
                if (entered && _droidballSession.value === session) nicknameQuestions.value = emptyList()
            }
        }
        viewModelScope.launch {
            session.phase.collect { phase ->
                if (_droidballSession.value === session && !session.canObserveTeamSelect) nicknameQuestions.value = emptyList()
                if (!com.example.overdex.battle.observation.presentDroidballSessionPhase(
                        session = session,
                        currentSession = _droidballSession.value,
                        phase = phase,
                        captureActive = DroidballService.runtimeState.value ==
                            com.example.overdex.battle.observation.DroidballRuntimeState.ACTIVE,
                        shellVisible = isOverdexVisible,
                    )) return@collect
                if (!session.canEditTeam) fieldTeamEditor.close()
            }
        }
        viewModelScope.launch {
            match.articles.collect { article ->
                if (article.payload is com.example.overdex.battle.custody.TeamSelectPartyWitnessed &&
                    _droidballSession.value === session && session.canEditTeam &&
                    !session.battleSurfaceEstablished.value) {
                    val journey = com.example.overdex.presentation.DroidballJourney.state.value
                    if (!isOverdexVisible && journey.phase == com.example.overdex.presentation.DroidballJourneyPhase.TRANSIT &&
                        (article.monotonicTimeNanos ?: Long.MIN_VALUE) >= journey.startedAtNanos) {
                        com.example.overdex.presentation.DroidballJourney.enterField()
                    }
                    DroidballOverlayPresentation.showAcceptedTeamSelect()
                }
                val outcome = article.payload as? MatchEnded
                if (outcome != null) {
                    _recentFieldResults.value = recentMatchResults(
                        _recentFieldResults.value,
                        listOf(RecentMatchResult(match.matchId, article.perceivedAt, outcome.result)),
                    )
                    retainAndArchiveMatch(match, "result witnessed",
                        awaitAcceptedEvidence = true, releaseAfterArchive = false, resultWitnessed = true)
                }
                // Result OCR can beat a retained finishing banner/QTE crop or
                // result music through recognition. Refresh this same ledger
                // after useful testimony settles; blank crops and diagnostics
                // must not keep postponing the save.
                if (retainedMatchIds.contains(match.matchId) &&
                    com.example.overdex.battle.archive.shouldRefreshCompletedMatchArchive(article, MatchId(match.matchId))) {
                    completedEvidenceArchiveRefreshes.remove(match.matchId)?.cancel()
                    completedEvidenceArchiveRefreshes[match.matchId] = viewModelScope.launch {
                        delay(300)
                        completedEvidenceArchiveRefreshes.remove(match.matchId)
                        archiveCompletedMatch(MatchArchiveSource(MatchId(match.matchId), match.realityTimeline),
                            "late completed-match evidence", match, releaseDrainingMatch = false)
                    }
                }
            }
        }
        _activeMatch.value = match
        _droidballSession.value = session
        startMatchCheckpointing(match)
        match.custody.submitTestimony(
            sourceId = SourceId("DROIDBALL_SESSION"),
            payload = MatchRecordStarted,
            timestamp = System.currentTimeMillis(),
            confidence = null,
            evidenceReferences = emptyList(),
            monotonicTimeNanos = System.nanoTime()
        )
        submitCurrentTeamConfiguration(match)
        _latestMatchArchiveSource.value =
            com.example.overdex.battle.archive.MatchArchiveSource(
                matchId = com.example.overdex.battle.observation.MatchId(match.matchId),
                realityTimeline = match.realityTimeline
            )
        _frameCount.value = 0
        Log.d("DEPLOY", "1 Match created")
        
        // Re-initialize dispatcher so each immutable Match owns its witnesses.
        observationDispatcher.stopAll()
        observationDispatcher = ObservationDispatcher()
        
        // Load calibration and register production observers
        val input = DroidballObservationInput()
        val calibrationManager = CalibrationManager(getApplication())
        val calibration = calibrationManager.load()
        val customCrops = com.example.overdex.data.CustomBattleCropManager.from(getApplication()).load()
        val audioArtifactStore = FileAudioArtifactStore(getApplication<Application>().filesDir)
        observationDispatcher.register(FinalHitRecording(input, calibration, cropArtifactStore, audioArtifactStore) {
            battleEvidenceLive() && session.phase.value ==
                com.example.overdex.battle.observation.DroidballSessionPhase.BATTLE_ACTIVE
        })
        // Brief battle phenomena need a dense sampling lane; stable panels use
        // the default five-fps cadence to leave capture capacity for them.
        val transientIntervalNanos = 33_333_333L // 30 fps
        // Full-width announcement and result strips remain transient evidence,
        // but they do not need a PNG on every display frame for the entire
        // match. Ten samples per second still catches brief text while keeping
        // PNG encoding and native bitmap churn bounded.
        val transientTextIntervalNanos = 100_000_000L // 10 fps
        val combatCadenceIntervalNanos = 50_000_000L // 20 fps
        // Live HP witnesses measure every usable frame. Keep only a sparse
        // forensic sample as PNG evidence for optional full exports.
        val hpArtifactIntervalNanos = 2_000_000_000L // one HP crop every 2 seconds
        val inactiveTimerIntervalNanos = 100_000_000L // 10 fps
        val playerHpFrameHub = LiveActiveHpBarFrameHub()
        val opponentHpFrameHub = LiveActiveHpBarFrameHub()
        val calibrationReferenceStore = com.example.overdex.data.BattleCalibrationReferenceStore(getApplication<Application>().filesDir)
        var calibrationReferenceSaved = false
        val inactiveBenchCrops = setOf(
            BattleWitnessContracts.playerInactiveSpritePairCapture.crop.cropName,
            BattleWitnessContracts.playerInactiveUpperHpBarCapture.crop.cropName,
            BattleWitnessContracts.playerInactiveLowerHpBarCapture.crop.cropName
        )
        val inactiveBenchSnapshotGate = InactiveBenchSnapshotGate(inactiveBenchCrops)
        val forcedReplacementAttention = com.example.overdex.battle.observation.ForcedReplacementCaptureGate()
        val terminalVisualGate = com.example.overdex.battle.observation.TerminalVisualCaptureGate()
        val terminalWorkPriority = com.example.overdex.battle.observation.TerminalWorkPriority()
        val teamResourceCrops = setOf(
            BattleWitnessContracts.playerPokeBallsCapture.crop.cropName,
            BattleWitnessContracts.opponentPokeBallsCapture.crop.cropName,
            BattleWitnessContracts.playerShieldsCapture.crop.cropName,
            BattleWitnessContracts.opponentShieldsCapture.crop.cropName
        )
        match.playerSwitchBadgeLookback = com.example.overdex.battle.observation.PlayerSwitchBadgeLookback(
            calibration.playerPokeBallsRegion, cropArtifactStore
        )
        match.enableOpponentBallLookback(calibration.opponentPokeBallsRegion, cropArtifactStore)
        val teamResourceSnapshotGate = TeamResourceSnapshotGate(
            cropNames = teamResourceCrops,
            pokeBallCropNames = setOf(
                BattleWitnessContracts.playerPokeBallsCapture.crop.cropName,
                BattleWitnessContracts.opponentPokeBallsCapture.crop.cropName
            )
        )
        match.refreshBenchPairForSwitchAdvice = inactiveBenchSnapshotGate::requestSpritePair
        match.refreshPlayerCountForSwitchAdvice = {
            teamResourceSnapshotGate.requestDepartureCheck(
                com.example.overdex.battle.custody.ActivePokemonSide.PLAYER, System.nanoTime()
            )
        }
        val matchOutcomeCaptureGate = MatchOutcomeCaptureGate()
        val speciesCaptureAllowed = {
            // Before battle, the pipeline probes for a native badge or an entry
            // cue without repeatedly sending menu scenery through species OCR.
            session.phase.value in setOf(
                com.example.overdex.battle.observation.DroidballSessionPhase.SEEKING_TEAM_SELECT,
                com.example.overdex.battle.observation.DroidballSessionPhase.TEAM_SELECT_ACTIVE,
                com.example.overdex.battle.observation.DroidballSessionPhase.COUNTDOWN,
                com.example.overdex.battle.observation.DroidballSessionPhase.BATTLE_ACTIVE,
                com.example.overdex.battle.observation.DroidballSessionPhase.CALIBRATING
            )
        }
        val speciesBattleContextEstablished = {
            // Opening the HUD manually is presentation intent, not evidence
            // that battle badges have appeared. Actual cues can wake OCR before GO.
            session.battleSurfaceEstablished.value || session.phase.value in setOf(
                com.example.overdex.battle.observation.DroidballSessionPhase.BATTLE_ACTIVE,
                com.example.overdex.battle.observation.DroidballSessionPhase.CALIBRATING,
            )
        }
        val fastPlayerSpeciesOverlay = LiveOverlaySpeciesPipeline.player(
            input,
            calibration,
            cropArtifactStore,
            battleContextEstablished = speciesBattleContextEstablished,
            captureAllowed = speciesCaptureAllowed,
        )
        val fastOpponentSpeciesOverlay = LiveOverlaySpeciesPipeline.opponent(
            input,
            calibration,
            cropArtifactStore,
            battleContextEstablished = speciesBattleContextEstablished,
            captureAllowed = speciesCaptureAllowed,
        )
        PokemonGoTypeIconMatcher.initialize(getApplication())

        observationDispatcher.register(fastPlayerSpeciesOverlay)
        observationDispatcher.register(fastOpponentSpeciesOverlay)

        // The live species pipelines own their priority strip capture and badge
        // OCR. Running a second recognizer
        // over every identical crop delayed the first sprite and could leave the
        // priority read suspended until the match ended. Raw OCR and the typed
        // identity are both preserved by LiveOverlaySpeciesPipeline.

        customCrops.filter { it.enabled }.forEach { crop ->
            observationDispatcher.register(
                CustomCropCaptureWitness(
                    input = input,
                    definition = crop,
                    artifactStore = cropArtifactStore,
                    isEnabled = battleEvidenceLive,
                    observerId = ObserverId("CUSTOM_CROP_${crop.id}", ObserverSource.SCREEN_CAPTURE),
                    name = "Custom Crop: ${crop.name}"
                )
            )
        }
        if (startCaptureService) {
            nextMatchVsWatcher?.stop()
            nextMatchVsWatcher = NextMatchVsWatcher(
                calibration = calibration,
                awaitingNextMatch = { _droidballSession.value?.awaitingNextMatch == true },
                onVs = { crop, frame ->
                    val nextMatch = startFreshMatch(resultCode, data, startCaptureService = false)
                    val artifact = cropArtifactStore.preserveFrameCrop(
                        frameMonotonicTimeNanos = frame.capturedAtMonotonicTimeNanos,
                        bitmap = crop.bitmap,
                        provenance = crop.provenance,
                        sourceFrame = frame.bitmap
                    )
                    crop.bitmap.recycle()
                    if (artifact != null) nextMatch.custody.submitTestimony(
                        SourceId(BattleWitnessContracts.countdownCropCapture.witnessId), CropCaptured(artifact, crop.provenance),
                        frame.capturedAtWallTimeMillis, null, emptyList(), frame.capturedAtMonotonicTimeNanos
                    )
                }
            ).also { it.start() }
        }
        
        Log.d("DEPLOY", "2 Registering observers")
        val teamSelectCalibration = TeamSelectCalibrationStore(getApplication()).load()
        observationDispatcher.register(TeamSelectSnapshotCaptureWitness(
            input = input,
            calibration = teamSelectCalibration,
            contracts = listOf(
                TeamSelectCropContracts.leagueBadge,
                // Publish the decisive label before optional/clipped text and
                // roster OCR can queue. All apertures still cite this one frame.
                TeamSelectCropContracts.useThisParty,
                TeamSelectCropContracts.playerRosterSlot1,
                TeamSelectCropContracts.playerRosterSlot2,
                TeamSelectCropContracts.playerRosterSlot3,
                TeamSelectCropContracts.playerRosterName1,
                TeamSelectCropContracts.playerRosterName2,
                TeamSelectCropContracts.playerRosterName3,
                TeamSelectCropContracts.leagueText,
                TeamSelectCropContracts.restrictions,
            ),
            artifactStore = cropArtifactStore,
            isEnabled = { session.canObserveTeamSelect },
            observerId = ObserverId("TEAM_SELECT_SNAPSHOT_CAPTURE", ObserverSource.SCREEN_CAPTURE),
            name = "Team Select Snapshot Capture",
        ))
        observationDispatcher.register(PersistedTeamSelectPartyWitness(cropArtifactStore,
            isEnabled = { session.canObserveTeamSelect }))
        observationDispatcher.register(PersistedTeamSelectLeagueWitness(cropArtifactStore,
            isEnabled = { session.canObserveTeamSelect }))
        listOf(
            1 to TeamSelectCropContracts.playerRosterName1.cropName,
            2 to TeamSelectCropContracts.playerRosterName2.cropName,
            3 to TeamSelectCropContracts.playerRosterName3.cropName
        ).forEach { (slot, cropName) ->
            var offered: Pair<Long, CurrentBattleTeam>? = null
            observationDispatcher.register(PersistedPlayerTeamRosterSlotWitness(cropArtifactStore, slot, cropName,
                considerNickname = consider@{ text, cropId ->
                    val attempt = match.observationAttemptStartedAtNanos
                    val team = currentBattleTeam.value
                    val scope = attempt to team
                    if (offered == scope || session.battleSurfaceEstablished.value) return@consider
                    val member = team.members.singleOrNull { it.slot == slot }
                    val reserved = team.members.filter { it.slot != slot }.mapNotNull { it.ownedPokemonId }.toSet()
                    val collection = db.ownedPokemonDao().getAllOwnedPokemonWithSpecies().first().map { entry ->
                        entry.owned.toDomain().copy(speciesName = entry.owned.speciesName ?: entry.speciesName)
                    }
                    val cards = com.example.overdex.battle.team.partyNicknameCards(text, member, collection)
                        .filterNot { it.id in reserved }
                    if (cards.isEmpty()) return@consider
                    offered = scope
                    if (cards.singleOrNull()?.let { it.id == member?.ownedPokemonId &&
                            com.example.overdex.battle.team.nicknameKey(it.displayName) ==
                                com.example.overdex.battle.team.nicknameKey(text) } == true) return@consider
                    withContext(Dispatchers.Main.immediate) {
                        if (session.canObserveTeamSelect && !session.battleSurfaceEstablished.value &&
                            _droidballSession.value === session && currentBattleTeam.value == team &&
                            match.observationAttemptStartedAtNanos == attempt) {
                            nicknameQuestions.update { it.filterNot { q -> q.slot == slot } +
                                com.example.overdex.battle.team.PartyNicknameQuestion(match.matchId, attempt, slot, text, cropId, team, cards) }
                        }
                    }
                },
                isEnabled = { session.canObserveTeamSelect }))
        }
        val teamSelectSpriteMatcher = TeamSelectSpriteMatcher(getApplication<Application>().assets)
        listOf(
            1 to TeamSelectCropContracts.playerRosterSlot1.cropName,
            2 to TeamSelectCropContracts.playerRosterSlot2.cropName,
            3 to TeamSelectCropContracts.playerRosterSlot3.cropName,
        ).forEach { (slot, cropName) ->
            observationDispatcher.register(
                PersistedPlayerTeamRosterSpriteWitness(cropArtifactStore, teamSelectSpriteMatcher, slot, cropName,
                    isEnabled = { session.canObserveTeamSelect })
            )
        }
        if (getApplication<Application>().checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            observationDispatcher.register(
                AudioCaptureWitness(
                    artifactStore = audioArtifactStore,
                    observerId = ObserverId(com.example.overdex.battle.audio.BattleCryListeningCue.audioCaptureSourceId, ObserverSource.AUDIO_CAPTURE)
                )
            )
            observationDispatcher.register(PersistedBattleCryCandidateWitness(getApplication(), getApplication<Application>().filesDir))
            observationDispatcher.register(DecisiveBattleCrySpeciesWitness())
            observationDispatcher.register(com.example.overdex.battle.audio.LiveLocalizedCryWitness(
                getApplication(), audioArtifactStore, teamResourceSnapshotGate::requestDepartureCheck))
            // Saved-audio review belongs to the Match through archival. Stopping
            // capture or starting the next match must not cancel its final read.
            com.example.overdex.battle.audio.LiveDepartureMoveSoundWitness(getApplication()).also { witness ->
                witness.start(match)
                match.custody.submitAvailability(SourceId(witness.observerId.id), true, System.currentTimeMillis())
            }
            observationDispatcher.register(com.example.overdex.battle.audio.LiveFastMoveSoundWitness(
                getApplication(), audioArtifactStore))
            observationDispatcher.register(com.example.overdex.battle.audio.StatChangeSoundWitness(
                getApplication(), audioArtifactStore, getApplication<Application>().filesDir,
                isEnabled = { battleEvidenceLive() && session.phase.value !in setOf(
                    com.example.overdex.battle.observation.DroidballSessionPhase.RESULT,
                    com.example.overdex.battle.observation.DroidballSessionPhase.ENDED,
                    com.example.overdex.battle.observation.DroidballSessionPhase.NAVIGATION_IDLE,
                ) },
            ))
            observationDispatcher.register(com.example.overdex.battle.observation.StatChangeAttributionWitness(getApplication()))
            observationDispatcher.register(com.example.overdex.battle.audio.ResultMusicWitness(
                getApplication(), audioArtifactStore, isEnabled = { battleEvidenceLive() },
            ))
        } else {
            // Coverage is itself evidence: no cry could have been heard without the microphone.
            match.custody.submitAvailability(
                SourceId("RESULT_MUSIC_WITNESS"), false, System.currentTimeMillis()
            )
            match.custody.submitAvailability(
                sourceId = SourceId("BATTLE_CRY_AUDIO_CAPTURE"),
                available = false,
                timestamp = System.currentTimeMillis()
            )
        }
        observationDispatcher.register(DeviceMotionPulseWitness(battleEvidenceLive))
        observationDispatcher.register(inactiveBenchSnapshotGate)
        observationDispatcher.register(matchOutcomeCaptureGate)
        observationDispatcher.register(com.example.overdex.battle.observation.ResultTransitionVisualWitness(
            input, phase = { session.phase.value }, onFieldReturn = matchOutcomeCaptureGate::observeFieldReturnAfterBlackout,
        ))
        // Cache the setting briefly, but notice changes made during a session.
        // Reading PointerLocation pixels is optional; never mistake its ink for
        // a Pokémon type glyph, including at the right-hand end of the strip.
        var pointerSettingCheckedAt = Long.MIN_VALUE
        var pointerStripEnabled = false
        val pointerSettingLock = Any()
        val pointerStripVisible = {
            synchronized(pointerSettingLock) {
                val now = System.nanoTime()
                if (pointerSettingCheckedAt == Long.MIN_VALUE || now - pointerSettingCheckedAt >= 500_000_000L) {
                    pointerStripEnabled = android.provider.Settings.System.getInt(
                        getApplication<android.app.Application>().contentResolver, "pointer_location", 0
                    ) == 1
                    pointerSettingCheckedAt = now
                }
                pointerStripEnabled
            }
        }
        val activeTypeSampling = com.example.overdex.battle.observation.ActiveTypeSamplingGate()
        observationDispatcher.register(activeTypeSampling)
        listOf(
            BattleWitnessContracts.playerActiveTypeIconsCapture to "Player Active Type Icons Capture",
            BattleWitnessContracts.opponentActiveTypeIconsCapture to "Opponent Active Type Icons Capture"
        ).forEach { (contract, name) ->
            val side = if (contract == BattleWitnessContracts.playerActiveTypeIconsCapture)
                com.example.overdex.battle.custody.ActivePokemonSide.PLAYER else com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT
            observationDispatcher.register(CropCaptureWitness(
                input, calibration, contract, cropArtifactStore, {
                    battleEvidenceLive() && !com.example.overdex.battle.observation.PointerStripOcclusion.covers(
                        contract.crop.region.regionIn(calibration), calibration.pointerCoordinatesRegion,
                        pointerStripVisible()
                    )
                },
                ObserverId(contract.witnessId, ObserverSource.SCREEN_CAPTURE), name,
                captureDispatcher = auxiliaryCaptureDispatcher,
                acceptsFrame = { activeTypeSampling.accepts(side, it) },
                onCaptured = { _, _, at -> activeTypeSampling.captured(side, at) }
            ))
        }
        listOf(
            BattleWitnessContracts.playerPokeBallsCapture to "Player Poké Balls Capture",
            BattleWitnessContracts.opponentPokeBallsCapture to "Opponent Poké Balls Capture",
            BattleWitnessContracts.playerShieldsCapture to "Player Shields Capture",
            BattleWitnessContracts.opponentShieldsCapture to "Opponent Shields Capture"
        ).forEach { (contract, name) ->
            observationDispatcher.register(CropCaptureWitness(
                input = input,
                calibration = calibration,
                contract = contract,
                artifactStore = cropArtifactStore,
                isEnabled = {
                    battleEvidenceLive() && teamResourceSnapshotGate.isEnabled(contract.crop.cropName)
                },
                captureIntervalNanos = 200_000_000L,
                captureDispatcher = auxiliaryCaptureDispatcher,
                observerId = ObserverId(contract.witnessId, ObserverSource.SCREEN_CAPTURE),
                name = name,
                opponentBallBaseline = if (contract == BattleWitnessContracts.opponentShieldsCapture)
                    { _, at -> teamResourceSnapshotGate.opponentBallBaseline(at) } else null,
                acceptsFrame = { teamResourceSnapshotGate.acceptsFrame(contract.crop.cropName, it) },
                onCaptured = { _, _, at ->
                    teamResourceSnapshotGate.captured(contract.crop.cropName, at)
                }
            ))
        }
        observationDispatcher.register(teamResourceSnapshotGate)
        fun resourceFeedback(name: String): (Long, Boolean, Long?) -> Unit = { at, candidate, confirmedAt ->
            teamResourceSnapshotGate.finishedRead(name, at, candidate, confirmedAt)
        }
        observationDispatcher.register(PersistedPlayerPokeBallWitness(cropArtifactStore,
            onRead = resourceFeedback(BattleCropContracts.playerPokeBalls.cropName)))
        observationDispatcher.register(PersistedOpponentBattleResourceWitness.pokeBalls(cropArtifactStore,
            resourceFeedback(BattleCropContracts.opponentPokeBalls.cropName)))
        observationDispatcher.register(PersistedOpponentBattleResourceWitness.shields(cropArtifactStore,
            resourceFeedback(BattleCropContracts.opponentShields.cropName)))
        observationDispatcher.register(PersistedOpponentBattleResourceWitness.playerShields(cropArtifactStore,
            resourceFeedback(BattleCropContracts.playerShields.cropName)))
        observationDispatcher.register(PersistedActivePokemonTypeWitness.player(cropArtifactStore) { at ->
            battleEvidenceLive() && activeTypeSampling.needsReading(com.example.overdex.battle.custody.ActivePokemonSide.PLAYER, at)
        })
        observationDispatcher.register(PersistedActivePokemonTypeWitness.opponent(cropArtifactStore) { at ->
            battleEvidenceLive() && activeTypeSampling.needsReading(com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT, at)
        })
        observationDispatcher.register(
            CropCaptureWitness(
                input = input,
                calibration = calibration,
                contract = BattleWitnessContracts.countdownCropCapture,
                artifactStore = cropArtifactStore,
                isEnabled = {
                    session.countdownWitnessingActive()
                },
                captureIntervalNanos = transientIntervalNanos,
                captureDispatcher = auxiliaryCaptureDispatcher,
                observerId = ObserverId(BattleWitnessContracts.countdownCropCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
                name = "Countdown Crop Capture"
            )
        )
        observationDispatcher.register(PersistedCountdownGlyphWitness(cropArtifactStore))
        // Cry capture must not wait for OCR to decide whether the visible glyph
        // is 3, 2, 1, or GO. This witness uses the preserved visual crop only to
        // request the short audio window; interpretation stays downstream.
        observationDispatcher.register(PersistedCountdownCryCueWitness(cropArtifactStore))
        observationDispatcher.register(
            CropCaptureWitness(
                input = input,
                calibration = calibration,
                contract = BattleWitnessContracts.vsScreenCapture,
                artifactStore = cropArtifactStore,
                isEnabled = {
                    session.vsScreenWitnessingActive()
                },
                // VS remains visible for many frames. Five samples per second
                // opens the HUD promptly without competing with the brief entry
                // announcement for every OCR turn.
                captureIntervalNanos = 200_000_000L,
                captureDispatcher = auxiliaryCaptureDispatcher,
                observerId = ObserverId(BattleWitnessContracts.vsScreenCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
                name = "VS Screen Crop Capture"
            )
        )
        observationDispatcher.register(PersistedVsScreenWitness(cropArtifactStore,
            isEnabled = session::vsScreenWitnessingActive))
        observationDispatcher.register(com.example.overdex.battle.observation.BattleModeWitness(
            input, cropArtifactStore, isEnabled = session::vsScreenWitnessingActive,
        ))
        observationDispatcher.register(
            CropCaptureWitness(
                input = input,
                calibration = calibration,
                contract = BattleWitnessContracts.trainerInactiveTimerOverlayClearanceCapture,
                artifactStore = cropArtifactStore,
                isEnabled = {
                    session.countdownWitnessingActive()
                },
                captureIntervalNanos = transientIntervalNanos,
                captureDispatcher = auxiliaryCaptureDispatcher,
                observerId = ObserverId(BattleWitnessContracts.trainerInactiveTimerOverlayClearanceCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
                name = "Trainer Inactive Timer Overlay Capture"
            )
        )
        observationDispatcher.register(PersistedTrainerInactiveTimerOverlayClearanceWitness(cropArtifactStore))
        observationDispatcher.register(
            CropCaptureWitness(
                input = input,
                calibration = calibration,
                contract = BattleWitnessContracts.opponentHpEvidenceCapture,
                artifactStore = cropArtifactStore,
                isEnabled = { activeHpEvidenceLive() && !terminalWorkPriority.isActive() },
                captureIntervalNanos = hpArtifactIntervalNanos,
                captureDispatcher = combatCaptureDispatcher,
                // One sparse whole-frame filmstrip supplies match context. All
                // faster witnesses retain only their truthful crop bytes.
                preserveCompleteFrame = true,
                observerId = ObserverId(BattleWitnessContracts.opponentHpEvidenceCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
                name = "Opponent HP Evidence Capture",
                onCaptured = { crop, _, at ->
                    // Keep one actual battlefield frame per match for Draggy Boxes.
                    // Both HP bars must have been visible close to this frame.
                    // A preserved battle surface also qualifies when GO was
                    // missed; otherwise a new device stays on bundled samples
                    // even after recording an entire real battle.
                    val bothBarsVisible = listOf(playerHpFrameHub, opponentHpFrameHub).all { hub ->
                        hub.latestSample()?.let { kotlin.math.abs(at - it.capturedAtMonotonicTimeNanos) <= 500_000_000L } == true
                    }
                    val battleSurfaceObserved = match.matchStarted.replayCache.isNotEmpty() ||
                        session.firstLiveCombatArticle.value != null
                    if (!calibrationReferenceSaved && bothBarsVisible && battleSurfaceObserved) {
                        calibrationReferenceSaved = calibrationReferenceStore.remember(crop.artifact)
                    }
                }
            )
        )
        observationDispatcher.register(FirstLiveCombatRouter(session))
        val battlefieldHpTracker = com.example.overdex.battle.observation.LiveBattlefieldHpTracker(calibration)
        val opponentHandSampling = com.example.overdex.battle.observation.QteTypeIconSampling(
            savedRegion = { calibrationManager.load().opponentTrainerHandRegion },
            followsQte = false, sampleLimit = 100, settleNanos = 150_000_000L,
            observerId = ObserverId("OPPONENT_HAND_SAMPLE_GATE", ObserverSource.SCREEN_CAPTURE),
            name = "Opponent Hand Sample Gate",
        )
        val chargeTextProtection = com.example.overdex.battle.observation.ChargeTextOverlayProtection()
        val announcementPreview = com.example.overdex.battle.observation.LiveAnnouncementPreview(chargeTextProtection::bannerVisible) {
            DroidballOverlayPresentation.battleBadgeSeen.value && DroidballOverlayPresentation.expanded.value &&
                DroidballOverlayPresentation.panelAllowed.value && battleEvidenceLive()
        }
        val activeHpBarWitness = LiveActiveHpBarWitness(
            input, battlefieldHpTracker, activeHpEvidenceLive, playerHpFrameHub, opponentHpFrameHub,
            onDepartureCheck = { side, at ->
                teamResourceSnapshotGate.requestVisualDepartureCheck(side, at)
                terminalWorkPriority.request(at)
                if (side == com.example.overdex.battle.custody.ActivePokemonSide.PLAYER) {
                    match.playerSwitchBadgeLookback?.buffer?.reserve(match.observationAttemptStartedAtNanos, at)
                    forcedReplacementAttention.request(at)
                }
                if (side == com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT)
                    opponentHandSampling.requestDepartureSample(at)
                terminalVisualGate.request(side, com.example.overdex.battle.observation.TerminalVisualTrigger.DEPARTURE, at)
            },
            chargedImpactHpRegion = calibration.chargedImpactHpRegion,
            onBattlefieldReturn = { at ->
                teamResourceSnapshotGate.onChargeBattlefieldReturn(at)
                chargeTextProtection.battlefieldReturned(at)
                com.example.overdex.battle.custody.ActivePokemonSide.entries.forEach { side ->
                    terminalVisualGate.requestChargedReturn(side, at)
                }
            },
            onPlayerGradeVisualHint = { at -> terminalVisualGate.preparePlayerGradeVisualHint(at) },
            onReceivingPromptVisualHint = { at ->
                teamResourceSnapshotGate.preparePlayerChargeBadgeReturn(at)
                terminalVisualGate.prepareReceivingPromptVisualHint(at)
            },
            onCompleteColorCaptured = { payload, at ->
                chargeTextProtection.observeBar(payload, at)
                if (com.example.overdex.battle.observation.isCompleteBarAttentionHint(payload)) {
                    terminalVisualGate.requestFrameColorHint(payload, at)
                    terminalWorkPriority.request(at)
                }
            },
        )
        observationDispatcher.register(forcedReplacementAttention)
        observationDispatcher.register(CropCaptureWitness(
            input = input, calibration = calibration,
            contract = BattleWitnessContracts.forcedReplacementMessageCapture,
            artifactStore = cropArtifactStore,
            isEnabled = { battleEvidenceLive() && forcedReplacementAttention.isEnabled() },
            acceptsFrame = forcedReplacementAttention::acceptsFrame,
            captureIntervalNanos = 500_000_000L,
            captureDispatcher = auxiliaryCaptureDispatcher,
            observerId = ObserverId(BattleWitnessContracts.forcedReplacementMessageCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
            name = "Forced Replacement Message Capture",
        ))
        observationDispatcher.register(com.example.overdex.battle.observation.PersistedForcedReplacementWitness(
            cropArtifactStore, needsReading = { at -> battleEvidenceLive() && forcedReplacementAttention.acceptsFrame(at) },
        ))
        observationDispatcher.register(com.example.overdex.battle.observation.TerminalVisualSequenceWitness(
            input, calibration, cropArtifactStore, terminalVisualGate,
            captureDispatcher = auxiliaryCaptureDispatcher,
        ))
        observationDispatcher.register(com.example.overdex.battle.observation.TerminalParticleWitness(
            input, calibration, terminalVisualGate,
            onDepartureBurst = teamResourceSnapshotGate::requestDepartureCheck,
        ))
        observationDispatcher.register(activeHpBarWitness)
        observationDispatcher.register(CropCaptureWitness(
            input = input,
            calibration = calibration,
            contract = BattleWitnessContracts.chargedImpactHpCapture,
            artifactStore = cropArtifactStore,
            isEnabled = activeHpEvidenceLive,
            acceptsFrame = activeHpBarWitness::canCaptureChargedImpact,
            captureIntervalNanos = 500_000_000L,
            captureDispatcher = combatCaptureDispatcher,
            observerId = ObserverId(BattleWitnessContracts.chargedImpactHpCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
            name = "Charged Impact HP Capture",
            companionCrop = BattleWitnessContracts.chargedImpactAnnouncementCapture,
            onAnnouncementPixels = announcementPreview::inspect,
        ))
        observationDispatcher.register(PokemonFaintWitness())
        observationDispatcher.register(PokemonFaintWitness(com.example.overdex.battle.custody.ActivePokemonSide.PLAYER))
        observationDispatcher.register(PersistedActiveHpBarCadenceWitness.player())
        observationDispatcher.register(PersistedActiveHpBarCadenceWitness.opponent())
        observationDispatcher.register(LiveActiveHpBarBorderCadenceWitness.player(playerHpFrameHub))
        observationDispatcher.register(LiveActiveHpBarBorderCadenceWitness.opponent(opponentHpFrameHub))
        observationDispatcher.register(LiveActiveHpBarBorderPulseWitness.player(playerHpFrameHub))
        observationDispatcher.register(LiveActiveHpBarBorderPulseWitness.opponent(opponentHpFrameHub))
        observationDispatcher.register(
            LiveHpEffectivenessTextWitness.player(
                input, calibration, cropArtifactStore, activeHpEvidenceLive, playerHpFrameHub
            )
        )
        observationDispatcher.register(
            LiveHpEffectivenessTextWitness.opponent(
                input, calibration, cropArtifactStore, activeHpEvidenceLive, opponentHpFrameHub
            )
        )
        observationDispatcher.register(LiveActiveHpBarDamageTickWitness.player(playerHpFrameHub))
        observationDispatcher.register(LiveActiveHpBarDamageTickWitness.opponent(opponentHpFrameHub))
        observationDispatcher.register(LiveFastMoveRecipientVisualArtifactWitness.player(playerHpFrameHub))
        observationDispatcher.register(LiveFastMoveRecipientVisualArtifactWitness.opponent(opponentHpFrameHub))
        observationDispatcher.register(LiveFastMoveRecipientVisualCadenceWitness.player())
        observationDispatcher.register(LiveFastMoveRecipientVisualCadenceWitness.opponent())
        val playerChargeControlLayout = com.example.overdex.battle.observation.PlayerChargeControlLayout()
        observationDispatcher.register(
            LivePlayerChargeMoveEnergyFillWitness(input, calibration, battleEvidenceLive,
                controlLayout = playerChargeControlLayout,
                hasBattleSurface = { session.battleSurfaceEstablished.value })
        )
        observationDispatcher.register(PersistedPlayerChargeMoveEnergyFillCadenceWitness())
        // Optional visual input evidence. Android continues receiving all gameplay
        // input normally; only the developer coordinate strip's pixels are read.
        (0..2).forEach { slot ->
            observationDispatcher.register(com.example.overdex.battle.observation.LivePlayerControlTextWitness(
                input, calibration, cropArtifactStore,
                isEnabled = {
                    if (slot == 0) session.phase.value == com.example.overdex.battle.observation.DroidballSessionPhase.BATTLE_ACTIVE && pointerStripVisible()
                    else battleEvidenceLive()
                },
                slot = slot,
                controlLayout = playerChargeControlLayout,
                captureAllowed = { slot == 0 || !terminalWorkPriority.isActive() },
            ))
        }
        (1..2).forEach { slot ->
            observationDispatcher.register(com.example.overdex.battle.observation.LivePlayerControlTextWitness(
                input, calibration, cropArtifactStore,
                isEnabled = battleEvidenceLive,
                slot = slot, effectiveness = true,
                controlLayout = playerChargeControlLayout,
                captureAllowed = { !terminalWorkPriority.isActive() },
            ))
        }
        val battlePhaseTextSampling = com.example.overdex.battle.observation.BattlePhaseTextSampling()
        observationDispatcher.register(chargeTextProtection)
        observationDispatcher.register(battlePhaseTextSampling)
        listOf(
            BattleWitnessContracts.playerHpEvidenceCapture to "Player HP Evidence Capture",
            BattleWitnessContracts.chargeMoveExecutionCapture to "Charge Move Execution Capture",
            BattleWitnessContracts.qteProgressTextCapture to "QTE Progress Text Capture",
            BattleWitnessContracts.playerChargeMoveControlsCapture to "Player Charge Move Controls Capture"
        ).forEach { (contract, name) ->
            observationDispatcher.register(CropCaptureWitness(input, calibration, contract, cropArtifactStore,
                isEnabled = when (contract) {
                    BattleWitnessContracts.playerHpEvidenceCapture -> { { activeHpEvidenceLive() && !terminalWorkPriority.isActive() } }
                    // Real combat can admit phase text even when GO was missed;
                    // its observation never fabricates the Match start clock.
                    BattleWitnessContracts.qteProgressTextCapture -> { { battlePhaseTextSampling.isEnabled() } }
                    else -> battleEvidenceLive
                },
                captureIntervalNanos = when (contract) {
                    BattleWitnessContracts.playerHpEvidenceCapture -> hpArtifactIntervalNanos
                    BattleWitnessContracts.chargeMoveExecutionCapture -> combatCadenceIntervalNanos
                    BattleWitnessContracts.qteProgressTextCapture -> 500_000_000L
                    BattleWitnessContracts.playerChargeMoveControlsCapture -> inactiveTimerIntervalNanos
                    else -> 200_000_000L
                },
                captureDispatcher = if (contract == BattleWitnessContracts.playerHpEvidenceCapture) {
                    combatCaptureDispatcher
                } else {
                    auxiliaryCaptureDispatcher
                },
                observerId = ObserverId(contract.witnessId, ObserverSource.SCREEN_CAPTURE), name = name))
        }
        observationDispatcher.register(
            CropCaptureWitness(input, calibration, BattleWitnessContracts.announcementCropCapture, cropArtifactStore,
                isEnabled = announcementEvidenceLive,
                captureIntervalNanos = transientTextIntervalNanos,
                captureDispatcher = auxiliaryCaptureDispatcher,
                observerId = ObserverId(BattleWitnessContracts.announcementCropCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
                name = "Announcement Crop Capture", opponentBallBaseline = { strip, at ->
                    if (announcementPreview.readingFor(at, strip.provenance)?.hasText == true)
                        teamResourceSnapshotGate.opponentBallBaseline(at) else null
                },
                onAnnouncementPixels = announcementPreview::inspect)
        )
        observationDispatcher.register(PersistedAnnouncementWitness(cropArtifactStore, announcementPreview))
        if (input.supportsIndependentFrameCollectors) observationDispatcher.register(
            com.example.overdex.battle.observation.LowerShieldChoiceWitness(input, cropArtifactStore, battleEvidenceLive)
        )
        // Read the independently calibrated higher QTE band without publishing
        // its grades or partial words into the species/used-move announcement lane.
        observationDispatcher.register(PersistedAnnouncementWitness(cropArtifactStore,
            observerId = ObserverId("QTE_PROGRESS_TEXT_WITNESS", ObserverSource.SCREEN_CAPTURE),
            name = "QTE Progress Text",
            cropContract = com.example.overdex.battle.observation.BattleCropContracts.qteProgressText))
        val qteSampling = com.example.overdex.battle.observation.QteTypeIconSampling(
            savedRegion = { calibrationManager.load().qteTypeIconsRegion },
            followsQte = false,
        )
        observationDispatcher.register(com.example.overdex.battle.observation.QteGlyphWitness(
            input, calibrationManager::load, cropArtifactStore,
        ))
        DroidballService.qteTypeIconSampling.value = qteSampling
        observationDispatcher.register(qteSampling)
        observationDispatcher.register(CropCaptureWitness(input, calibration,
            BattleWitnessContracts.qteTypeIconsCapture, cropArtifactStore,
            isEnabled = qteSampling::isEnabled,
            acceptsFrame = qteSampling::acceptsFrame,
            calibrationProvider = {
                calibration.copy(qteTypeIconsRegion = qteSampling.region ?: calibration.qteTypeIconsRegion)
            },
            captureIntervalNanos = com.example.overdex.battle.observation.QteTypeIconSampling.CAPTURE_INTERVAL_NANOS,
            captureDispatcher = auxiliaryCaptureDispatcher,
            observerId = ObserverId("QTE_TYPE_ICONS_CAPTURE", ObserverSource.SCREEN_CAPTURE),
            name = "QTE Type Icons Capture",
            onCaptured = { _, _, at -> qteSampling.captured(at) }
        ))
        // Manual calibration remains available. A frame-local opponent
        // departure hint can also request a short, neutral raw sample.
        DroidballService.opponentHandSampling.value = opponentHandSampling
        observationDispatcher.register(opponentHandSampling)
        observationDispatcher.register(CropCaptureWitness(input, calibration,
            BattleWitnessContracts.opponentTrainerHandCapture, cropArtifactStore,
            isEnabled = opponentHandSampling::isEnabled,
            acceptsFrame = opponentHandSampling::acceptsFrame,
            calibrationProvider = {
                calibration.copy(opponentTrainerHandRegion = opponentHandSampling.region ?: calibration.opponentTrainerHandRegion)
            },
            captureIntervalNanos = 100_000_000L,
            captureDispatcher = auxiliaryCaptureDispatcher,
            observerId = ObserverId("OPPONENT_TRAINER_HAND_CAPTURE", ObserverSource.SCREEN_CAPTURE),
            name = "Opponent Hand / Poké Ball Samples",
            onCaptured = { _, _, at -> opponentHandSampling.captured(at) },
        ))
        val decisionTimerAttention = com.example.overdex.battle.observation.DecisionTimerCaptureGate()
        observationDispatcher.register(decisionTimerAttention)
        observationDispatcher.register(CropCaptureWitness(input, calibration,
            BattleWitnessContracts.decisionTimerCapture, cropArtifactStore,
            isEnabled = { battleEvidenceLive() && decisionTimerAttention.isEnabled() },
            acceptsFrame = decisionTimerAttention::acceptsFrame,
            captureIntervalNanos = 250_000_000L, captureDispatcher = auxiliaryCaptureDispatcher,
            observerId = ObserverId("DECISION_TIMER_CAPTURE", ObserverSource.SCREEN_CAPTURE),
            name = "Decision Timer Capture"))
        observationDispatcher.register(com.example.overdex.battle.observation.PersistedDecisionTimerWitness(cropArtifactStore) { at ->
            battleEvidenceLive() && decisionTimerAttention.acceptsFrame(at)
        })
        observationDispatcher.register(PersistedPlayerEntrySpeciesWitness())
        observationDispatcher.register(PersistedAnnouncementSpeciesWitness())
        observationDispatcher.register(PersistedAttackIncomingWitness(cropArtifactStore))
        observationDispatcher.register(PersistedAnnouncementPhraseWitness.getReady(cropArtifactStore))
        observationDispatcher.register(PersistedAnnouncementPhraseWitness.chargeMoveUsed(cropArtifactStore))
        listOf(
            BattleWitnessContracts.playerInactiveSpritePairCapture to "Player Bench Sprite Pair Capture",
            BattleWitnessContracts.playerInactiveUpperHpBarCapture to "Player Inactive Upper HP Bar Capture",
            BattleWitnessContracts.playerInactiveLowerHpBarCapture to "Player Inactive Lower HP Bar Capture"
        ).forEach { (contract, name) ->
            observationDispatcher.register(
                CropCaptureWitness(
                    input = input,
                    calibration = calibration,
                    contract = contract,
                    artifactStore = cropArtifactStore,
                    isEnabled = { battleEvidenceLive() && inactiveBenchSnapshotGate.isEnabled(contract.crop.cropName) },
                    captureIntervalNanos = 200_000_000L,
                    captureDispatcher = auxiliaryCaptureDispatcher,
                    observerId = ObserverId(contract.witnessId, ObserverSource.SCREEN_CAPTURE),
                    name = name,
                    acceptsFrame = { inactiveBenchSnapshotGate.acceptsFrame(contract.crop.cropName, it) },
                    onCaptured = { _, _, _ -> inactiveBenchSnapshotGate.captured(contract.crop.cropName) }
                )
            )
        }
        val switchTimerAttention = com.example.overdex.battle.observation.SwitchTimerCaptureGate()
        observationDispatcher.register(switchTimerAttention)
        observationDispatcher.register(
            CropCaptureWitness(
                input = input,
                calibration = calibration,
                contract = BattleWitnessContracts.inactiveMatchStartTimerCapture,
                artifactStore = cropArtifactStore,
                isEnabled = {
                    session.phase.value == com.example.overdex.battle.observation.DroidballSessionPhase.COUNTDOWN &&
                        session.firstLiveCombatArticle.value == null
                },
                captureIntervalNanos = 200_000_000L,
                captureDispatcher = auxiliaryCaptureDispatcher,
                observerId = ObserverId(BattleWitnessContracts.inactiveMatchStartTimerCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
                name = "Inactive Match Start Timer Capture"
            )
        )
        observationDispatcher.register(
            CropCaptureWitness(
                input = input,
                calibration = calibration,
                contract = BattleWitnessContracts.switchLockoutTimerCapture,
                artifactStore = cropArtifactStore,
                isEnabled = { battleEvidenceLive() && switchTimerAttention.isEnabled() },
                acceptsFrame = switchTimerAttention::acceptsFrame,
                captureIntervalNanos = 1_000_000_000L,
                captureDispatcher = auxiliaryCaptureDispatcher,
                observerId = ObserverId(BattleWitnessContracts.switchLockoutTimerCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
                name = "Switch Lockout Timer Capture"
            )
        )
        observationDispatcher.register(PersistedPlayerInactiveHpBarWitness.upper(cropArtifactStore, inactiveBenchSnapshotGate::acceptsFrame))
        observationDispatcher.register(PersistedPlayerInactiveHpBarWitness.lower(cropArtifactStore, inactiveBenchSnapshotGate::acceptsFrame))
        observationDispatcher.register(com.example.overdex.battle.observation.PersistedPlayerBenchSpritePairWitness(
            cropArtifactStore, inactiveBenchSnapshotGate::acceptsFrame
        ))
        observationDispatcher.register(PersistedOutOfBattleMenuWitness(cropArtifactStore))
        observationDispatcher.register(CropCaptureWitness(input, calibration, BattleWitnessContracts.battlePartyTabsCapture, cropArtifactStore,
            isEnabled = { session.phase.value == com.example.overdex.battle.observation.DroidballSessionPhase.RESULT },
            observerId = ObserverId(BattleWitnessContracts.battlePartyTabsCapture.witnessId, ObserverSource.SCREEN_CAPTURE), name = "Battle Party Tabs Capture"))
        observationDispatcher.register(CropCaptureWitness(input, calibration, BattleWitnessContracts.outOfBattleMenuCapture, cropArtifactStore,
            isEnabled = { session.phase.value == com.example.overdex.battle.observation.DroidballSessionPhase.RESULT },
            observerId = ObserverId(BattleWitnessContracts.outOfBattleMenuCapture.witnessId, ObserverSource.SCREEN_CAPTURE), name = "Out Of Battle Menu Capture"))
        observationDispatcher.register(
            CropCaptureWitness(
                input = input,
                calibration = calibration,
                contract = BattleWitnessContracts.matchOutcomeCropCapture,
                artifactStore = cropArtifactStore,
                isEnabled = { battleEvidenceLive() && matchOutcomeCaptureGate.isEnabled() },
                captureIntervalNanos = 250_000_000L,
                captureDispatcher = auxiliaryCaptureDispatcher,
                observerId = ObserverId(BattleWitnessContracts.matchOutcomeCropCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
                name = "Match Outcome Crop Capture"
            )
        )
        observationDispatcher.register(
            CropCaptureWitness(
                input = input,
                calibration = calibration,
                contract = BattleWitnessContracts.matchOutcomeProbeCapture,
                artifactStore = cropArtifactStore,
                isEnabled = { battleEvidenceLive() && matchOutcomeCaptureGate.isProbeEnabled() },
                captureIntervalNanos = MatchOutcomeCaptureGate.LATE_PROBE_CAPTURE_INTERVAL_NANOS,
                acceptsFrame = matchOutcomeCaptureGate::acceptsProbeFrame,
                captureDispatcher = auxiliaryCaptureDispatcher,
                observerId = ObserverId(BattleWitnessContracts.matchOutcomeProbeCapture.witnessId, ObserverSource.SCREEN_CAPTURE),
                name = "Match Outcome Probe Capture"
            )
        )
        observationDispatcher.register(PersistedOutcomeTextWitness(cropArtifactStore))
        observationDispatcher.register(RocketVictorySummaryWitness(input, calibration, cropArtifactStore) { at ->
            battleEvidenceLive() && matchOutcomeCaptureGate.acceptsRocketSummaryFrame(at)
        })
        observationDispatcher.register(PersistedFastMoveEffectivenessWitness())
        observationDispatcher.register(
            PersistedOutcomePhraseWitness(
                accepts = { text ->
                    com.example.overdex.battle.observation.MatchOutcomeTextResolver.resolve(text) ==
                        com.example.overdex.battle.observation.MatchOutcomePhrase.WIN
                },
                observerId = ObserverId("YOU_WIN_WITNESS", ObserverSource.SCREEN_CAPTURE),
                name = "You Win",
                allowPartialOutcome = true,
            )
        )
        observationDispatcher.register(
            PersistedOutcomePhraseWitness(
                accepts = { text ->
                    com.example.overdex.battle.observation.MatchOutcomeTextResolver.resolve(text) ==
                        com.example.overdex.battle.observation.MatchOutcomePhrase.LOSS
                },
                observerId = ObserverId("GOOD_EFFORT_WITNESS", ObserverSource.SCREEN_CAPTURE),
                name = "Good Effort",
                allowPartialOutcome = true,
            )
        )

        // The first Match starts capture; later field-session Matches reuse it.
        if (startCaptureService) {
            DroidballService.start(getApplication(), resultCode, data)
            startDroidBallService()
        }

        var battleHudOpenRecorded = false
        fun openBattleHud(reason: BattleOverlayOpenReason) {
            if (!battleHudOpenRecorded) {
                battleHudOpenRecorded = true
            val now = System.currentTimeMillis()
            match.custody.submitTestimony(
                sourceId = SourceId("DROIDBALL_OVERLAY"),
                payload = BattleOverlayOpened(reason),
                timestamp = now,
                confidence = null,
                evidenceReferences = emptyList(),
                monotonicTimeNanos = System.nanoTime()
            )
            }
            // Delayed OCR is not proof that GO is still foreground. Automatic
            // return uses fresh native badges; an explicit user request may open now.
            if (!isOverdexVisible && reason == BattleOverlayOpenReason.USER_REQUEST)
                com.example.overdex.presentation.DroidballJourney.enterField()
            DroidballOverlayPresentation.showBattleHud(userRequested = reason == BattleOverlayOpenReason.USER_REQUEST)
        }

        fun restartObservationAttempt() {
            nicknameQuestions.value = emptyList()
            if (!session.restartObservation()) return
            fieldTeamEditor.discardScan()
            match.custody.submitTestimony(
                SourceId("DROIDBALL_USER_CONTROL"), ObservationRestartedByUser,
                System.currentTimeMillis(), 1f, emptyList(), System.nanoTime()
            )
            DroidballOverlayPresentation.clearInferredPlayerTeam()
            DroidballOverlayPresentation.clearOpponentSpecies()
            DroidballOverlayPresentation.showTeamSelectScan()
            observationDispatcher.restartWhere(match) { it.name.startsWith("Team Select") }
            // The attempt reset clears tentative roster conclusions. Restore
            // deliberate user configuration as fresh reference input.
            submitCurrentTeamConfiguration(match)
        }

        // Listen for signals
        droidballSignalJob?.cancel()
        droidballSignalJob = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            DroidballService.signals.collect { signal ->
                when (signal) {
                    is DroidballSignal.Started -> {
                        // Service is up, but no frames yet
                        val now = System.currentTimeMillis()
                        match.realityTimeline.append(
                            RealityArticle(
                                id = ArticleId(java.util.UUID.randomUUID().toString()),
                                perceivedAt = now,
                                recordedAt = now,
                                sourceId = SourceId("DroidballService"),
                                payload = RawTestimony("DroidballService started")
                            )
                        )
                    }
                    is DroidballSignal.FrameCaptured -> {
                        if (_deploymentState.value == InstrumentDeploymentState.DEPLOYING || _deploymentState.value == InstrumentDeploymentState.READY) {
                            _deploymentState.value = InstrumentDeploymentState.OBSERVING
                        }
                        match.incrementFrameCount()
                        _frameCount.value = match.frameCount
                    }
                    is DroidballSignal.Stopped -> {
                        // Unexpected projection/service termination must take the
                        // same observer flush and archive drain as an explicit Stop.
                        stopObservation(automaticReason = "capture stopped")
                    }
                    is DroidballSignal.Error -> {
                        Log.e("DROIDBALL_SERVICE", "Error: ${signal.message}")
                        stopObservation()
                    }
                    is DroidballSignal.VisualCaptureGap -> {
                        match.custody.submitTestimony(SourceId("VISUAL_CAPTURE_CLOCK"), VisualCaptureGapObserved(signal.durationNanos), System.currentTimeMillis(), null, emptyList(), System.nanoTime())
                    }
                    is DroidballSignal.CountdownWitnessed -> {
                        // Any accepted countdown glyph proves the VS transition has passed.
                        openBattleHud(BattleOverlayOpenReason.COUNTDOWN_GLYPH)
                        session.armCountdown()
                    }
                    is DroidballSignal.VsScreenWitnessed -> {
                        openBattleHud(BattleOverlayOpenReason.VS_SCREEN)
                        session.armCountdown()
                    }
                    is DroidballSignal.BattleHudWitnessed -> {
                        openBattleHud(BattleOverlayOpenReason.BATTLE_WITNESS)
                        session.armCountdown()
                    }
                    is DroidballSignal.OpenBattleHudRequested -> {
                        // Explicit user intent opens the presentation and enables the
                        // battle-facing crops without claiming that GO has occurred.
                        openBattleHud(BattleOverlayOpenReason.USER_REQUEST)
                        session.armCountdown()
                    }
                    is DroidballSignal.EditTeamRequested -> {
                        if (session.canEditTeam) {
                            val scanned = DroidballOverlayPresentation.inferredPlayerTeam.value
                            val configured = currentBattleTeam.value.members.sortedBy { it.slot }.map { it.speciesName }
                            val pending = pendingScannedRoster.value
                            val proposal = scanned.takeIf { it.any { name -> name != null } } ?: pending
                            if (pending != null) {
                                fieldTeamEditor.resumeScan(proposal ?: pending)
                            } else if (scanned.any { it != null } &&
                                (!DroidballOverlayPresentation.playerTeamConfirmed.value || scanned != configured)) {
                                fieldTeamEditor.resumeScan(scanned)
                            } else fieldTeamEditor.open(currentBattleTeam.value)
                        }
                    }
                    is DroidballSignal.ScanTeamSelectRequested -> {
                        if (!session.canEditTeam) return@collect
                        fieldTeamEditor.close()
                        restartObservationAttempt()
                        match.custody.submitTestimony(SourceId("DROIDBALL_USER_CONTROL"), TeamSelectScanStartedByUser, System.currentTimeMillis(), 1f, emptyList(), System.nanoTime())
                    }
                    is DroidballSignal.IgnoreCurrentScreenRequested -> {
                        if (session.ignoreCurrentScreen()) {
                            DroidballOverlayPresentation.clearInferredPlayerTeam()
                            DroidballOverlayPresentation.clearOpponentSpecies()
                            DroidballOverlayPresentation.showNavigationIdle()
                            observationDispatcher.restartWhere(match) { it.name.startsWith("Team Select") }
                            submitCurrentTeamConfiguration(match)
                            match.custody.submitTestimony(SourceId("DROIDBALL_USER_CONTROL"), ScreenIgnoredByUser, System.currentTimeMillis(), 1f, emptyList(), System.nanoTime())
                        }
                    }
                    is DroidballSignal.ConfirmInferredPlayerTeamRequested -> {
                        val team = DroidballOverlayPresentation.inferredPlayerTeam.value
                        if (session.canEditTeam && team.all { it != null }) {
                            // Persist the unfinished setup before acknowledging it. Later
                            // sessions must not silently restore the previous team's moves.
                            try {
                                currentBattleTeamStore.confirmScannedRoster(team.filterNotNull())
                            } catch (error: Exception) {
                                Log.e("CURRENT_TEAM", "Unable to preserve confirmed roster; confirmation remains pending", error)
                                android.widget.Toast.makeText(getApplication(),
                                    "Could not save the team confirmation. Please try again.", android.widget.Toast.LENGTH_LONG).show()
                                return@collect
                            }
                            teamConfigurationJob?.cancel()
                            teamConfigurationJob = null
                            match.custody.submitTestimony(SourceId("DROIDBALL_USER_CONTROL"), PlayerTeamRosterConfirmation(true, team), System.currentTimeMillis(), 1f, emptyList(), System.nanoTime())
                            DroidballOverlayPresentation.confirmInferredPlayerTeam()
                            fieldTeamEditor.openScan(team)
                        }
                    }
                    is DroidballSignal.RejectInferredPlayerTeamRequested -> {
                        val team = DroidballOverlayPresentation.inferredPlayerTeam.value
                        match.custody.submitTestimony(SourceId("DROIDBALL_USER_CONTROL"), PlayerTeamRosterConfirmation(false, team), System.currentTimeMillis(), 1f, emptyList(), System.nanoTime())
                        restartObservationAttempt()
                    }
                    is DroidballSignal.RestartObservationRequested -> {
                        restartObservationAttempt()
                    }
                    DroidballSignal.StopSessionRequested, DroidballSignal.StopAndReturnRequested -> {
                        if (signal == DroidballSignal.StopAndReturnRequested) {
                            if (!session.awaitingNextMatch || _activeMatch.value !== match) return@collect
                            // Request the Activity while the user-tapped overlay still exists.
                            // Teardown below runs on this same main-thread turn.
                            DroidballService.openOverdex()
                        }
                        match.custody.submitTestimony(
                            SourceId("DROIDBALL_USER_CONTROL"), ObservationSessionStoppedByUser,
                            System.currentTimeMillis(), 1f, emptyList(), System.nanoTime()
                        )
                        stopObservation()
                    }
                    is DroidballSignal.BeginNextMatch -> {
                        if (session.awaitingNextMatch) {
                            observationDispatcher.stopAll()
                            retainAndArchiveMatch(match, "next match", awaitAcceptedEvidence = true)
                            session.end()
                            startFreshMatch(resultCode, data, startCaptureService = false)
                        }
                    }
                    is DroidballSignal.BeginNextMatchRequested -> {
                        if (_activeMatch.value?.matchId != signal.matchId || match.matchId != signal.matchId ||
                            !DroidballService.isRunning()) return@collect
                        // A manual boundary saves an incomplete match honestly when result OCR
                        // was missed. Reuse the live projection, never its token for a new display.
                        observationDispatcher.stopAll()
                        retainAndArchiveMatch(match, "next match requested", awaitAcceptedEvidence = true)
                        fieldTeamEditor.close()
                        session.end()
                        startFreshMatch(resultCode, data, startCaptureService = false)
                    }
                }
            }
        }

        // The listener must be live before the first observer can emit a
        // battle-entry signal. Otherwise an early “Go, Pokémon!” can be
        // accepted without opening the HUD that enables the remaining crops.
        Log.d("DEPLOY", "3 Starting observers")
        observationDispatcher.startAll(match)
        return match
    }

    /**
     * Retains the exact timeline gathered so far. A normal result marks the Match complete;
     * a stopped projection yields an intentionally incomplete record rather than discarding
     * its observed portion. Droidball can then be started again without confusing the two.
     */
    private fun startMatchCheckpointing(match: Match) {
        activeCheckpointJob?.cancel()
        activeCheckpointJob = archiveScope.launch {
            while (isActive) {
                delay(15_000L)
                if (_activeMatch.value?.matchId != match.matchId || retainedMatchIds.contains(match.matchId)) break
                runCatching {
                    archiveMutex.withLock {
                        archiveDirectoryManager.exportMatchCheckpoint(
                            matchId = MatchId(match.matchId),
                            realityTimeline = match.realityTimeline
                        )
                    }
                }.onFailure { error ->
                    Log.w("MATCH_ARCHIVE", "Unable to checkpoint active match ${match.matchId}", error)
                }
            }
        }
    }

    private fun retainAndArchiveMatch(
        match: Match, reason: String, awaitAcceptedEvidence: Boolean = false,
        releaseAfterArchive: Boolean = awaitAcceptedEvidence,
        resultWitnessed: Boolean = false,
    ) {
        val source = MatchArchiveSource(MatchId(match.matchId), match.realityTimeline)
        if (!retainedMatchIds.add(match.matchId)) {
            // An accepted result can finish publishing after Stop took its
            // initial checkpoint. Give that result the same recovery path.
            if (resultWitnessed) checkpointRetainedMatch(source)
            if (awaitAcceptedEvidence) {
                // A result may have saved this Match while the surrounding
                // session stayed open. Refresh that same archive after draining
                // the final evidence/stop reason; do not add another ledger entry.
                archiveCompletedMatch(source, reason, match, releaseAfterArchive)
            }
            return
        }
        if (_activeMatch.value === match) {
            activeCheckpointJob?.cancel()
            activeCheckpointJob = null
        }
        match.speciesChecks.stop()
        checkpointRetainedMatch(source)
        fieldMatchLedger.complete(source)
        summarySources[source.matchId.value] = source
        summaryHandoff.offer(source.matchId.value)
        persistSummaryInbox(source)
        // A late result from a released match may still be archived, but must
        // not replace the current match or reopen its summary during the next one.
        if (_activeMatch.value === match) {
            _latestMatchArchiveSource.value = source
        }
        archiveCompletedMatch(source, reason, if (awaitAcceptedEvidence) match else null, releaseAfterArchive)
    }

    private fun checkpointRetainedMatch(source: MatchArchiveSource) {
        // Protect the evidence already on the Timeline while the full archive
        // waits for ending audio, pending testimony, and media review.
        val previous = retainedMatchCheckpoints[source.matchId]
        val checkpoint = archiveScope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            runCatching { archiveDirectoryManager.exportMatchCheckpoint(source.matchId, source.realityTimeline) }
                .onSuccess { appended ->
                    if (appended > 0) Log.i("MATCH_ARCHIVE", "Checkpointed retained match ${source.matchId.value}")
                }
                .onFailure { error ->
                    Log.w("MATCH_ARCHIVE", "Unable to checkpoint retained match ${source.matchId.value}", error)
                }
        }
        // Make the latest append visible before it can write to the journal.
        retainedMatchCheckpoints[source.matchId] = checkpoint
        checkpoint.start()
    }

    private fun archiveCompletedMatch(
        source: MatchArchiveSource, reason: String, drainingMatch: Match? = null,
        releaseDrainingMatch: Boolean = true,
    ) {
        val checkpoint = retainedMatchCheckpoints[source.matchId]
        archiveScope.launch {
            runCatching {
                // Before taking the archive snapshot, let already-accepted
                // testimony (including any final diagnostic or stop reason)
                // finish publishing on Match's separate serial dispatcher.
                drainingMatch?.awaitArchiveEvidencePublished()
                // Preserve refreshed metadata even if publishing the media archive fails.
                summaryInboxReady.await()
                summaryInboxMutex.withLock {
                    runCatching { saveSummaryInbox(source) }
                        .onFailure { Log.w("MATCH_SUMMARY", "Unable to refresh comparison record", it) }
                }
                // The archive cannot retire the checkpoint until its append
                // has completed and the package includes that Timeline prefix.
                checkpoint?.join()
                archiveMutex.withLock {
                    archiveDirectoryManager.exportMatch(
                        source.matchId,
                        source.realityTimeline,
                        MatchArchiveExportMode.COMPACT_CITED_EVIDENCE,
                        requestedFileName = com.example.overdex.battle.archive.completedMatchArchiveName(
                            source.matchId, source.realityTimeline.getArticles().firstOrNull()?.perceivedAt ?: 0L)
                    )
                }
            }.onSuccess { uri ->
                if (uri != null) {
                    // Summary/ledger readers retain the Timeline, not its worker.
                    // Accepted evidence is drained and durable; close the idle
                    // Match executor instead of keeping it alive after auto-stop.
                    if (releaseDrainingMatch) drainingMatch?.release()
                    retainedMatchCheckpoints.computeIfPresent(source.matchId) { _, latest ->
                        // An older save must leave a newer result checkpoint alone.
                        if (latest === checkpoint && archiveDirectoryManager.deleteMatchCheckpoint(source.matchId)) null
                        else latest
                    }
                    runCatching { replayPreparation.warm(uri) }
                        .onFailure { Log.w("REPLAY_PREPARE", "Match saved; Replay will be prepared on open", it) }
                    runCatching {
                        val entry = archiveDirectoryManager.listArchives().firstOrNull { it.uri == uri }
                        if (entry != null) {
                            val records = com.example.overdex.battle.history.BattleRecordStore(getApplication())
                            records.save(records.readArchive(uri), entry)
                        }
                    }.onFailure { error -> Log.w("BATTLE_RECORDS", "Match saved; records will be rebuilt when opened", error) }
                    Log.i("MATCH_ARCHIVE", "Auto-saved $reason match ${source.matchId.value}: $uri")
                    runCatching {
                        archiveMutex.withLock {
                            archiveDirectoryManager.trimCompletedArchives(setOf(source.matchId.value))
                        }
                    }.onFailure { error -> Log.w("MATCH_ARCHIVE", "Match saved; retention will retry later", error) }
                } else {
                    Log.w("MATCH_ARCHIVE", "$reason match ${source.matchId.value} remains in the field ledger; archive publication returned no location.")
                }
            }.onFailure { error ->
                Log.e("MATCH_ARCHIVE", "Unable to auto-save $reason match ${source.matchId.value}", error)
            }
            // Export processing progress independently of archive export success.
            // This archive worker is independent of Match's congested processing queue.
            if (drainingMatch != null) runCatching {
                com.example.overdex.battle.observation.MatchProcessingDiagnosticExport.writeBadgeReceipts(
                    java.io.File(getApplication<Application>().filesDir, "diagnostics/badge_concierge"), drainingMatch)
            }.onFailure { Log.w("BADGE_CONCIERGE", "Unable to save badge receipts", it) }
            if (drainingMatch?.processingDiagnostics != null) runCatching {
                com.example.overdex.battle.observation.MatchProcessingDiagnosticExport.write(
                    java.io.File(getApplication<Application>().filesDir, "diagnostics/match_processing"), drainingMatch)
            }.onFailure { Log.w("MATCH_PROCESSING", "Unable to write timing summary", it) }
        }
    }

    fun stopObservationFromNotification(expectedMatchId: String?) {
        if (_activeMatch.value?.matchId != expectedMatchId || !DroidballService.isRunning()) return
        _activeMatch.value?.custody?.submitTestimony(
            SourceId("DROIDBALL_USER_CONTROL"), ObservationSessionStoppedByUser,
            System.currentTimeMillis(), 1f, emptyList(), System.nanoTime()
        )
        stopObservation()
    }

    fun stopObservationAutomatically(reason: String) = stopObservation(automaticReason = reason)

    fun stopObservation() = stopObservation(automaticReason = null)

    private fun stopObservation(automaticReason: String?) {
        nicknameQuestions.value = emptyList()
        if (_deploymentState.value == InstrumentDeploymentState.RETURNING) return
        com.example.overdex.presentation.DroidballJourney.stopped(isOverdexVisible)
        _deploymentState.value = InstrumentDeploymentState.RETURNING
        // The per-match control collector must not handle queued frame/next-match
        // signals after Stop. Service runtime below remains the teardown authority;
        // archive work has its own scope and is deliberately left running.
        droidballSignalJob?.cancel()
        droidballSignalJob = null
        if (registrationRequested) {
            guidedRegistration.stop()
            registrationRequested = false
            DroidballService.stop(getApplication())
            _observationSessionState.value = ObservationSessionState.IDLE
            if (DroidballService.runtimeState.value == DroidballRuntimeState.STOPPED) {
                _deploymentState.value = InstrumentDeploymentState.IDLE
            }
            return
        }
        nextMatchVsWatcher?.stop()
        nextMatchVsWatcher = null
        observationDispatcher.stopAll()
        _activeMatch.value?.let { match ->
            match.speciesChecks.stop()
            if (automaticReason != null) match.custody.submitTestimony(
                SourceId("DROIDBALL_LIFECYCLE"),
                RawTestimony("Observation session stopped automatically: $automaticReason"),
                System.currentTimeMillis(), 1f, emptyList(), System.nanoTime()
            )
            retainAndArchiveMatch(match, automaticReason ?: "Droidball stopped",
                awaitAcceptedEvidence = true)
        }
        _droidballSession.value?.end()
        _droidballSession.value = null
        // The service's final Stopped signal must not start a second archive
        // before the automatic-stop publication barrier above has completed.
        _activeMatch.value = null
        DroidballService.stop(getApplication())
        stopDroidBallService()
        DroidballOverlayPresentation.reset()
        if (DroidballService.runtimeState.value == DroidballRuntimeState.STOPPED) {
            _deploymentState.value = InstrumentDeploymentState.IDLE
        }
    }

    override fun onCleared() {
        activeCheckpointJob?.cancel()
        droidballSignalJob?.cancel()
        nextMatchVsWatcher?.stop()
        observationDispatcher.stopAll()
        _activeMatch.value?.release()
        archiveScope.cancel()
        super.onCleared()
    }

    fun startDroidBallService() {
        setObservationSessionState(ObservationSessionState.SERVICE_ACTIVE)
    }

    fun stopDroidBallService() {
        if (_observationSessionState.value == ObservationSessionState.SERVICE_ACTIVE) {
            setObservationSessionState(ObservationSessionState.IDLE)
        }
    }

    fun setObservationSessionState(state: ObservationSessionState) {
        val oldState = _observationSessionState.value
        _observationSessionState.value = state
        if (state == ObservationSessionState.CALIBRATING) {
            _droidballSession.value?.beginCalibration()
        }
        
        // Lifecycle management for ObservationRecorder
        if (state == ObservationSessionState.SERVICE_ACTIVE && oldState != ObservationSessionState.SERVICE_ACTIVE) {
            // Droidball deployed - Start recording
            ObservationRecorder.startRecording(getApplication()) 
        } else if (state != ObservationSessionState.SERVICE_ACTIVE && oldState == ObservationSessionState.SERVICE_ACTIVE) {
            // Droidball docked - Stop recording
            val recording = ObservationRecorder.stopRecording()
            if (recording != null) {
                Log.d("OBSERVATION_RECORDER", "Match captured: ${recording.matchId} with ${recording.events.size} events")
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val pagedPokemon: Flow<PagingData<Pokemon>> = createSearchFlow(_searchQuery, _searchRequest.map { it.type })

    /**
     * Creates an independent, paged search flow.
     * 
     * @param queryFlow A flow of search strings.
     * @param typeFlow A flow of optional type filters.
     * @return A flow of PagingData that maintains its own loading state.
     */
    //Design Note: PokedexViewModel provides a reusable mechanism for constructing independent search sessions. Individual workflows, such as Register Specimen, own their transient search state while sharing the same repository and paging infrastructure.
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun submitCurrentTeamConfiguration(match: Match) {
        val configuredMembers = currentBattleTeam.value.members.sortedBy { it.slot }
        DroidballOverlayPresentation.setConfiguredPlayerTeam(configuredMembers.map { it.speciesName })
        val configuredAt = System.currentTimeMillis()
        val configuredAtNanos = System.nanoTime()
        val previous = teamConfigurationJob
        teamConfigurationJob = viewModelScope.launch(Dispatchers.IO) {
            // A slow owned-card lookup from an older selection cannot arrive last
            // and replace the team the user just confirmed.
            previous?.join()
            configuredMembers.forEach { member ->
                val card = try {
                    member.ownedPokemonId?.let { id ->
                        db.ownedPokemonDao().getOwnedPokemonById(id).first()?.toDomain()
                    }?.takeIf { it.speciesId == member.speciesId &&
                        (it.speciesName == null || it.speciesName.equals(member.speciesName, true)) }
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    // A missing card snapshot must not discard the configured
                    // species and moves, or the other members of this team.
                    Log.w("CURRENT_TEAM", "Unable to snapshot owned card for slot ${member.slot}", error)
                    null
                }
                match.custody.submitTestimony(
                    sourceId = SourceId("CURRENT_TEAM_CONFIGURATION"),
                    payload = PlayerTeamSlotConfigured(
                        slot = member.slot,
                        speciesName = member.speciesName,
                        speciesId = member.speciesId,
                        fastMoveName = member.fastMoveName,
                        chargedMoveNames = member.chargedMoveNames,
                        ownedPokemon = card?.let(com.example.overdex.battle.team.OwnedPokemonBattleSnapshot::from),
                    ),
                    timestamp = configuredAt,
                    confidence = null,
                    evidenceReferences = emptyList(),
                    monotonicTimeNanos = configuredAtNanos,
                )
            }
        }
    }

    internal suspend fun reviewBattleTeam(team: CurrentBattleTeam) = withContext(Dispatchers.Default) {
        team.review(gameMasterLoader)
    }

    internal suspend fun suggestTeamSwap(team: CurrentBattleTeam, league: BinderLeague) = withContext(Dispatchers.Default) {
        val rows = db.ownedPokemonDao().getAllOwnedPokemonWithSpecies().first()
        val names = rows.mapNotNull { it.owned.speciesName ?: it.speciesName }.distinct()
        val references = names.associateWith { pokemonRepository.getPokemonByName(it) }
        val cards = rows.map { ReviewCard(it.owned.toDomain(), references[it.owned.speciesName ?: it.speciesName]) }
        team.suggestSwap(gameMasterLoader, league, cards)
    }

    fun saveCurrentBattleTeam(team: CurrentBattleTeam) {
        val session = _droidballSession.value
        check(session == null || session.canEditTeam || session.hasCompletedMatch) {
            "This match has already started. Change the team before the next match."
        }
        currentBattleTeamStore.replace(team)
        if (session?.canEditTeam == true) submitCurrentTeamConfiguration(session.match)
    }

    /** Correct one member without re-registering it or losing its linked owned card. */
    suspend fun saveCurrentBattleTeamMemberMoves(
        expectedMember: com.example.overdex.battle.team.CurrentBattleTeamMember,
        fastMove: String,
        chargedMoves: List<String>,
    ) = withContext(Dispatchers.IO) {
        val reference = pokemonRepository.getPokemonByName(expectedMember.speciesName)
            ?: error("Could not read this Pokémon's moves. Try again.")
        val before = currentBattleTeam.value
        val edit = com.example.overdex.battle.team.CurrentBattleTeamMoveEdit.prepare(
            before, expectedMember, reference, fastMove, chargedMoves)
        val session = _droidballSession.value
        check(session == null || session.canEditTeam || session.hasCompletedMatch) {
            "This match has already started. Change the moves before the next match."
        }
        expectedMember.ownedPokemonId?.let { id ->
            db.withTransaction {
                val card = db.ownedPokemonDao().getOwnedPokemonById(id).first()?.toDomain()
                    ?: error("The linked owned card is missing. Choose its replacement before editing moves.")
                // Recheck after the database read so a changed team cannot receive this stale draft.
                check(currentBattleTeam.value == before) { "The current team changed. Select this Pokémon again." }
                val currentSession = _droidballSession.value
                check(currentSession == null || currentSession.canEditTeam || currentSession.hasCompletedMatch) {
                    "This match has already started. Change the moves before the next match."
                }
                db.ownedPokemonDao().updateOwnedPokemon(edit.updateOwnedCard(card, System.currentTimeMillis()).toEntity())
            }
        }
        try {
            check(currentBattleTeam.value == before) { "The current team changed. Select this Pokémon again." }
            saveCurrentBattleTeam(edit.team)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            if (expectedMember.ownedPokemonId != null) throw IllegalStateException(
                "The owned card was saved, but the current team could not be saved. Try again.", error)
            throw error
        }
    }

    /** Explicit pre-flight review links shared card IDs before the next match snapshot. */
    private suspend fun saveFieldTeamCollection(draft: com.example.overdex.battle.team.FieldTeamDraft): CurrentBattleTeam =
        withContext(Dispatchers.IO) {
            check(_droidballSession.value?.canEditTeam == true) { "Save this team before starting the battle." }
            val plan = db.withTransaction {
                val cards = db.ownedPokemonDao().getAllOwnedPokemonWithSpecies().first().map { it.owned.toDomain() }
                val proposed = com.example.overdex.battle.team.FieldTeamCollectionPlan.from(draft, cards, System.currentTimeMillis())
                val named = currentBattleTeamStore.savedTeams.value.firstOrNull { it.name.equals(proposed.name, true) }
                require(named == null || named.team.members.sortedBy { it.slot }.map { it.ownedPokemonId } ==
                    proposed.team.members.map { it.ownedPokemonId }) { "That team name is already in use. Choose another name." }
                proposed.newCards.forEach { db.ownedPokemonDao().addScannedPokemon(it.toEntity()) }
                proposed.updatedCards.forEach { db.ownedPokemonDao().updateOwnedPokemon(it.toEntity()) }
                proposed
            }
            val existing = currentBattleTeamStore.savedTeams.value.firstOrNull { it.name.equals(plan.name, true) }
            try {
                currentBattleTeamStore.saveNamed(plan.name, plan.team, existing?.id)
            } catch (error: Exception) {
                throw IllegalStateException("Cards are saved, but the team could not be saved. Try again.", error)
            }
            plan.team
        }

    fun clearCurrentBattleTeam() {
        currentBattleTeamStore.clear()
    }

    suspend fun saveNamedBattleTeam(name: String, id: String? = null) = withContext(Dispatchers.IO) {
        currentBattleTeamStore.saveNamed(name, currentBattleTeam.value, id)
    }

    suspend fun saveBinder(binder: com.example.overdex.model.OwnedPokemonBinder) = withContext(Dispatchers.IO) {
        binderStore.save(binder)
    }

    suspend fun removeBinder(id: String) = withContext(Dispatchers.IO) { binderStore.remove(id) }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun createSearchFlow(
        queryFlow: Flow<String>,
        typeFlow: Flow<PokemonType?> = flowOf(null),
        dexRangeFlow: Flow<IntRange?> = flowOf(null),
    ): Flow<PagingData<Pokemon>> {
        return combine(queryFlow, typeFlow, dexRangeFlow) { q, t, r -> Triple(q, t, r) }
            .flatMapLatest { (q, t, r) ->
                Pager(
                    config = PagingConfig(pageSize = 50, enablePlaceholders = false),
                ) {
                    pokemonRepository.search(query = q, type = t, dexRange = r)
                }.flow
            }

            .cachedIn(viewModelScope)
    }


    init {
        viewModelScope.launch {
            var previous = DroidballService.runtimeState.value
            DroidballService.runtimeState.collect { runtime ->
                when (runtime) {
                    DroidballRuntimeState.STARTING -> {
                        if (_deploymentState.value == InstrumentDeploymentState.IDLE) {
                            _deploymentState.value = InstrumentDeploymentState.DEPLOYING
                        }
                    }
                    DroidballRuntimeState.ACTIVE -> {
                        if (_deploymentState.value == InstrumentDeploymentState.RETURNING) {
                            // An already-queued runtime update cannot restart
                            // the recorder while the service is tearing down.
                            previous = runtime
                            return@collect
                        }
                        if (registrationRequested) {
                            _deploymentState.value = InstrumentDeploymentState.OBSERVING
                            _observationSessionState.value = ObservationSessionState.SERVICE_ACTIVE
                            previous = runtime
                            return@collect
                        }
                        if (_deploymentState.value == InstrumentDeploymentState.IDLE ||
                            _deploymentState.value == InstrumentDeploymentState.REQUESTING_PERMISSIONS
                        ) {
                            _deploymentState.value = InstrumentDeploymentState.OBSERVING
                        }
                        if (_observationSessionState.value == ObservationSessionState.IDLE) {
                            startDroidBallService()
                        }
                    }
                    DroidballRuntimeState.STOPPED -> {
                        if (registrationRequested && previous != DroidballRuntimeState.STOPPED) {
                            guidedRegistration.stop()
                            registrationRequested = false
                            _observationSessionState.value = ObservationSessionState.IDLE
                        }
                        if ((previous != DroidballRuntimeState.STOPPED ||
                                _deploymentState.value == InstrumentDeploymentState.RETURNING) &&
                            _deploymentState.value != InstrumentDeploymentState.REQUESTING_PERMISSIONS
                        ) {
                            _deploymentState.value = InstrumentDeploymentState.IDLE
                            stopDroidBallService()
                        }
                    }
                }
                previous = runtime
            }
        }
        viewModelScope.launch {
            Log.d("STARTUP", "1: ViewModel init [BUILD AUG27_B]")

            val currentCount = pokemonDao.getCount() -
                if (pokemonDao.getPokemonById(DroidballDexEntry.ID) != null) 1 else 0
            Log.d("STARTUP", "Current Pokemon count in DB: $currentCount")

            if (currentCount < 1025) {
                Log.d("STARTUP", "2: Database incomplete. Starting populateFullPokedex")
                populateFullPokedex()
            } else {
                Log.d("STARTUP", "2: Database already populated. Skipping import.")
            }

            DroidballDexEntry.install(pokemonDao)
            Log.d("STARTUP", "3: Initialization complete")
        }
    }

    suspend fun populateFullPokedex() = withContext(Dispatchers.IO) {
        try {
            val imported = pokemonLoader.loadPokemon()
            val importedMap = imported.pokemon.associateBy { it.id }
            val speciesLoader = SpeciesJsonLoader(getApplication())

            val speciesMap =
                speciesLoader.loadSpecies()
                    .associateBy { it.id }

            Log.d("SPECIES_TEST", "Species count = ${speciesMap.size}")
            Log.d("SPECIES_TEST", "Charizard = ${speciesMap[6]}")


            val pokemonEntities = mutableListOf<PokemonEntity>()
            
            // Populate up to 1025 pokemon
            for (id in 1..1025) {
                val importedPokemon = importedMap[id]

                if (id == 5) {
                    Log.d(
                        "EVO_TEST",
                        "name=${importedPokemon?.name} prev=${importedPokemon?.prev_evolution} next=${importedPokemon?.next_evolution}"
                    )
                }

                val speciesInfo = speciesMap[id]

                val gameMasterPokemon =
                    gameMasterLoader.getPokemonByDex(id)

                val name =
                    importedPokemon?.name
                        ?: gameMasterPokemon?.speciesName
                        ?: "Pokemon #$id"
                val rawTypes =
                    importedPokemon?.type
                        ?: gameMasterPokemon?.types
                            ?.asSequence()
                            ?.filter { it != "none" }
                            ?.map { it.replaceFirstChar(Char::uppercase) }
                            ?.toList()
                        ?: listOf("Normal")
                val spriteUrl = spriteProvider.getSpriteUrl(id = id)

                if ((id == 152) || (id == 249) || (id == 445) || (id == 1000)) {
                    Log.d(
                        "TYPE_DEBUG",
                        "#$id importedPokemon=${importedPokemon != null} rawTypes=$rawTypes"
                    )
                }
                if (id <= 3) {
                    Log.d("SPRITE_TEST", "ID=$id importedImg=${importedPokemon?.img}")
                    Log.d("SPRITE_TEST", "ID=$id spriteUrl=$spriteUrl")
                }
                val mappedTypes = rawTypes.mapNotNull { typeName ->
                    try {
                        PokemonType.valueOf(typeName.uppercase())
                    } catch (e: Exception) {
                        null
                    }
                }.ifEmpty { listOf(PokemonType.NORMAL) }

                val region = getRegionForId(id)



                if (id == 149) {
                    Log.d("OVERDEX", "Lookup result = ${gameMasterPokemon?.speciesName}")
                    Log.d("OVERDEX", "Fast = ${gameMasterPokemon?.fastMoves}")
                    Log.d("OVERDEX", "Charged = ${gameMasterPokemon?.chargedMoves}")

                    val bubble = gameMasterLoader.getMove("BUBBLE")

                    Log.d("OVERDEX", "Move Name = ${bubble?.name}")
                    Log.d("OVERDEX", "Move Type = ${bubble?.type}")
                    Log.d("OVERDEX", "Move Power = ${bubble?.power}")
                    Log.d("OVERDEX", "Move EnergyGain = ${bubble?.energyGain}")
                }

                val fastMoves = gameMasterPokemon?.fastMoves
                    ?.mapNotNull { moveId ->
                        gameMasterLoader.getMove(moveId)?.let { move ->
                            Move(
                                name = move.name,
                                type = try {
                                    PokemonType.valueOf(move.type.uppercase())
                                } catch (e: Exception) {
                                    PokemonType.NORMAL
                                },
                                damage = move.power,
                                energy = move.energyGain,
                                isFast = true,
                                turns = move.turns
                            )
                        }
                    }
                    ?: emptyList()

                val chargedMoves = gameMasterPokemon?.chargedMoves
                    ?.mapNotNull { moveId ->
                        gameMasterLoader.getMove(moveId)?.let { move ->
                            Move(
                                name = move.name,
                                type = try {
                                    PokemonType.valueOf(move.type.uppercase())
                                } catch (e: Exception) {
                                    PokemonType.NORMAL
                                },
                                damage = move.power,
                                energy = move.energy,
                                isFast = false
                            )
                        }
                    }
                    ?: emptyList()
                pokemonEntities.add(
                    PokemonEntity(
                        id = id,
                        name = name,
                        typesJson = Json.encodeToString(mappedTypes),
                        region = region,

                        genus = speciesInfo?.genus ?: "",

                        height = importedPokemon?.height ?: "",
                        weight = importedPokemon?.weight ?: "",

                        prevEvolutionsJson = Json.encodeToString(
                            importedPokemon?.prev_evolution ?: emptyList()
                        ),
                        nextEvolutionsJson = Json.encodeToString(
                            importedPokemon?.next_evolution ?: emptyList()
                        ),

                        baseAttack = gameMasterPokemon?.baseStats?.atk ?: 0,
                        baseDefense = gameMasterPokemon?.baseStats?.def ?: 0,
                        baseStamina = gameMasterPokemon?.baseStats?.hp ?: 0,

                        fastMovesJson = Json.encodeToString(fastMoves),
                        chargedMovesJson = Json.encodeToString(chargedMoves),

                        spriteUrl = spriteUrl,
                        cryUrl = cryProvider.getCryUrl(id),

                        description =
                            speciesInfo?.flavor_text
                                ?: "A ${mappedTypes.joinToString("/") { it.name.lowercase() }} type Pokémon from the $region region."
                    )
                )
                
                if (pokemonEntities.size >= 100) {
                    pokemonDao.insertAll(pokemonEntities)
                    pokemonEntities.clear()
                }
            }

            if (pokemonEntities.isNotEmpty()) {
                pokemonDao.insertAll(pokemonEntities)
            }
            Log.d("PokedexViewModel", "Successfully imported 1025 Pokemon into Room")
        } catch (e: Exception) {
            Log.e("PokedexViewModel", "Error populating pokedex", e)
        }
    }

    private fun getRegionForId(id: Int): String = when {
        id <= 151 -> "Kanto"
        id <= 251 -> "Johto"
        id <= 386 -> "Hoenn"
        id <= 493 -> "Sinnoh"
        id <= 649 -> "Unova"
        id <= 721 -> "Kalos"
        id <= 809 -> "Alola"
        id <= 898 -> "Galar"
        id <= 1025 -> "Paldea"
        else -> "Unknown"
    }

    /** Searches last for a module visit, not for the process-owned battle session. */
    fun resetSearchSession() {
        _searchQuery.value = ""
        _searchRequest.value = SearchRequest()
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        _searchRequest.value =
            _searchRequest.value.copy(
                text = query,
                type = if (query.isBlank()) null else _searchRequest.value.type
            )
    }

    fun removeFilter(filter: SearchRequest.ActiveFilter) {
        when (filter.label) {
            _searchRequest.value.type?.name -> {
                _searchQuery.value = ""

                _searchRequest.value =
                    _searchRequest.value.copy(
                        text = "",
                        type = null
                    )
            }
        }
    }
    fun updateTypeFilter(type: PokemonType?) {
        _searchRequest.value =
            _searchRequest.value.copy(
                type = type
            )
    }

    private val pokemonNameCache = mutableMapOf<Int, String>()

    suspend fun getPokemonName(id: Int): String {
        return pokemonNameCache[id] ?: run {
            val name = pokemonRepository.getPokemonById(id)?.name ?: "Unknown"
            pokemonNameCache[id] = name
            name
        }
    }

    suspend fun getPokemonById(id: Int): Pokemon? {
        return pokemonRepository.getPokemonById(id)
    }

    suspend fun getPokemonByName(name: String): Pokemon? {
        return pokemonRepository.getPokemonByName(name)
    }

    suspend fun getAllSpeciesNames(): Set<String> = pokemonRepository.getAllSpeciesNames()
    /**
     * Resolves the entire evolution family (names) that a given species belongs to.
     */
    suspend fun getEvolutionFamily(name: String): List<String> {
        val base = getPokemonByName(name) ?: return emptyList()
        val family = mutableSetOf<String>()
        family.add(base.name)
        base.prevEvolutions.forEach { family.add(it.name) }
        base.nextEvolutions.forEach { family.add(it.name) }
        return family.toList()
    }
}
