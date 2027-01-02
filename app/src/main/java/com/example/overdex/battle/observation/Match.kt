package com.example.overdex.battle.observation

import com.example.overdex.battle.archive.FinishingCreditContract
import com.example.overdex.battle.inference.confirmedFaintBallCount
import com.example.overdex.diagnostics.sourceJobLabel
import com.example.overdex.battle.audio.EndingCryReview
import com.example.overdex.battle.audio.LiveDepartureMoveSoundWitness
import com.example.overdex.battle.audio.TransitionCryCheck
import com.example.overdex.BattleMemory
import com.example.overdex.battle.custody.AttackIncoming
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed
import com.example.overdex.battle.custody.FastMoveIdentified
import com.example.overdex.battle.custody.ChargeMoveUsedAnnounced
import com.example.overdex.battle.custody.GetReadyWitnessed
import com.example.overdex.battle.custody.CountdownGlyphWitnessed
import com.example.overdex.battle.custody.CustodyRecord
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.MatchEnded
import com.example.overdex.battle.custody.MatchStarted
import com.example.overdex.battle.custody.PokemonIdentified
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.PlayerTeamRosterSlotWitnessed
import com.example.overdex.battle.custody.PlayerTeamSlotConfigured
import com.example.overdex.battle.custody.PlayerTeamRosterConfirmation
import com.example.overdex.battle.inference.PlayerTeamConfigurationScope
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.custody.SourceAvailabilityRecord
import com.example.overdex.battle.custody.TestimonyCustody
import com.example.overdex.battle.custody.isOutcomePublicationInput
import com.example.overdex.battle.custody.TestimonyRecord
import com.example.overdex.battle.custody.WitnessOperating
import com.example.overdex.battle.custody.VsScreenWitnessed
import android.util.Log
import com.example.overdex.battle.interpretation.BattleInterpreter
import com.example.overdex.battle.inference.BattleStartEvidence
import com.example.overdex.battle.inference.FastMoveCadenceDerivation
import com.example.overdex.battle.inference.FastMoveCadenceInference
import com.example.overdex.battle.inference.FastMoveCandidateSnapshot
import com.example.overdex.battle.inference.FastMoveEnergyInference
import com.example.overdex.battle.inference.FastMoveUseInference
import com.example.overdex.battle.inference.ChargedMoveAnnouncementInference
import com.example.overdex.battle.inference.ChargeMoveQteVibrationInference
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.battle.reality.RealityTimeline
import com.example.overdex.data.PokemonKnowledge
import com.example.overdex.model.BattleEventType
import com.example.overdex.model.BattleResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * Represents the record surrounding one possible Pokémon GO battle.
 * 
 * The record begins when Droidball deploys, so it can preserve VS, cries, and
 * countdown evidence. An accepted GO separately establishes live battle timing.
 * 
 * @property matchId A unique identifier for the battle.
 * @property state The current lifecycle phase of the match.
 * @property workspace The mutable storage area where incoming observations are collected.
 * @property custody The briefcase for preserving accepted testimony.
 * @property realityTimeline The foundational ledger for preserving the objective history.
 */
class Match(
    @Suppress("unused") val matchId: String,
    var state: MatchState = MatchState.CREATED,
    val workspace: BattleWorkspace = BattleWorkspace(),
    val custody: TestimonyCustody,
    val realityTimeline: RealityTimeline,
    val pokemonKnowledge: PokemonKnowledge,
    val battleMemory: BattleMemory = BattleMemory(),
    val processingDiagnostics: MatchProcessingDiagnostics? = null,
    // Replay harness hooks retain original lineage and publication-grace clocks.
    // Normal Matches keep UUID allocation and the live wall clock.
    private val recordArticleId: ((Long) -> ArticleId)? = null,
    private val publicationClockMillis: () -> Long = System::currentTimeMillis,
    val faintHistoryCache: com.example.overdex.battle.inference.FaintHistoryCache? = com.example.overdex.battle.inference.FaintHistoryCache()
) {
    val recordedGameMaster = realityTimeline.recordedGameMaster(MatchId(matchId))
    private val interpreter = BattleInterpreter(pokemonKnowledge)
    private fun rebuildCounter(owner: String): ((String, Int) -> Unit)? =
        processingDiagnostics?.let { diagnostic -> { name, size -> diagnostic.rebuild("$owner/$name", size) } }

    private val countdownMatchStartInference = com.example.overdex.battle.inference.CountdownMatchStartInference()
    private val opponentFormReferences = com.example.overdex.data.PokemonFormKnowledge(pokemonKnowledge)
    @Volatile private var opponentForms = newOpponentForms()
    private val fastMoveCadenceInference = FastMoveCadenceInference(pokemonKnowledge, opponentFormReferences, rebuildCounter("cadence"), faintHistoryCache)
    private var lastOpponentCandidatePresentation: FastMoveCandidateSnapshot? = null
    private val playerInformationInference = com.example.overdex.battle.inference.PlayerBattleInformationInference(pokemonKnowledge)
    private val playerIdentityInference = com.example.overdex.battle.inference.PlayerActiveIdentityInference()
    private val fastMoveEnergyInference = FastMoveEnergyInference(pokemonKnowledge, opponentFormReferences, rebuildCounter("energy"), faintHistoryCache)
    private val opponentEnergyForecast = com.example.overdex.battle.forecast.OpponentEnergyForecast(rebuildCounter("forecast"), faintHistoryCache)

    /** Measurements of this pipeline only; none of these counters infer battle events. */
    internal val hpObservationDiagnostics = HpObservationDiagnostics()
    internal var finalHitRecording: FinalHitRecording? = null
    @Volatile internal var endingCryReview: EndingCryReview? = null
    @Volatile internal var playerSwitchBadgeLookback: PlayerSwitchBadgeLookback? = null
    @Volatile internal var opponentBallLookback: OpponentBallLookback? = null
    private var liveOpponentBallPublication: LiveOpponentBallPublication? = null
    @Volatile internal var hpCropLookback: HpCropLookback? = null
    /** Scheduling only: accepted reader text can prepare capture before ledger publication finishes. */
    internal val acceptedChargeCapturePreparation = AcceptedChargeCapturePreparation(matchId)
    private val hpDiagnosticLock = Any()
    private var hpPublicationProgress: (() -> com.example.overdex.model.observation.VisualFramePublication?)? = null
    private var hpDiagnosticMatchEnded = false
    private var hpDiagnosticStopped = false

    internal fun beginHpObservationDiagnostics(
        publicationProgress: () -> com.example.overdex.model.observation.VisualFramePublication?,
    ) = synchronized(hpDiagnosticLock) {
        hpPublicationProgress = publicationProgress
        hpObservationDiagnostics.start(System.nanoTime(), publicationProgress())
    }

    internal fun publishHpObservationDiagnostics(reason: HpDiagnosticSummaryReason) = synchronized(hpDiagnosticLock) {
        val progress = hpPublicationProgress ?: return@synchronized
        if (hpDiagnosticStopped ||
            (reason == HpDiagnosticSummaryReason.PERIODIC && hpDiagnosticMatchEnded) ||
            (reason == HpDiagnosticSummaryReason.MATCH_END && hpDiagnosticMatchEnded)) return@synchronized
        val now = System.nanoTime()
        val summary = hpObservationDiagnostics.takeSummary(now, progress(), reason) ?: return@synchronized
        if (reason == HpDiagnosticSummaryReason.MATCH_END) hpDiagnosticMatchEnded = true
        if (reason == HpDiagnosticSummaryReason.SESSION_STOP) hpDiagnosticStopped = true
        custody.submitTestimony(
            SourceId("HP_OBSERVATION_PIPELINE"), summary, System.currentTimeMillis(),
            null, emptyList(), now,
        )
    }

    private val saferSwitchPresentation = LiveSaferSwitchPresentation(pokemonKnowledge)
    @Volatile internal var refreshBenchPairForSwitchAdvice: ((Long) -> Unit)? = null
    @Volatile internal var refreshPlayerCountForSwitchAdvice: (() -> Unit)? = null

    internal fun observeForecastBattlefield(at: Long, bothBarsVisible: Boolean) {
        opponentEnergyForecast.observeBattlefield(at, bothBarsVisible)
        saferSwitchPresentation.battlefield(at, bothBarsVisible)
    }
    // Fast Move sound analysis now follows the shared PCM stream independently.
    private val fastMoveUseInference = FastMoveUseInference(onRebuild = rebuildCounter("fast_move"), faintHistoryCache = faintHistoryCache)
    private val chargedMoveAnnouncementInference = ChargedMoveAnnouncementInference(
        pokemonKnowledge, rebuildCounter("charge"), faintHistoryCache, ::battleHasStartedAt, ::selectedCardForNickname,
        opponentReferenceAt = { name, at -> opponentForms.chargedMovesAt(name, at) },
        recordedGameMaster = recordedGameMaster)
    private val chargeMoveQteVibrationInference = ChargeMoveQteVibrationInference()

    /** Owned by this match and baselined by the session at the accepted start boundary. */
    val clock = MatchClock()

    private val _matchStarted = MutableSharedFlow<RealityArticle>(replay = 1, extraBufferCapacity = 1)
    /** The observed GO or combat-confirmed countdown boundary for the owning session. */
    val matchStarted = _matchStarted.asSharedFlow()

    // Crop capture can publish several independent witness articles per frame while
    // OCR is still reading an earlier one. Keep the whole practical recording burst
    // available to downstream witnesses; a dropped CropCaptured article is a dropped
    // opportunity to identify an otherwise preserved combatant.
    private val _articles = MutableSharedFlow<RealityArticle>(
        replay = 4_096,
        extraBufferCapacity = 4_096,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    // Only a wake-up is conflated. The audio worker reads all new source rows from the ledger.
    private val departureAudioWake = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    internal val departureAudioUpdates = departureAudioWake.asSharedFlow()
    private val departureAudioReviewedThrough = MutableStateFlow(0)
    @Volatile private var departureAudioWorker: Job? = null

    private val rawArticlePublication = RawArticlePublication(realityTimeline::articleForSequence)
    private val announcementInbox = Channel<RealityArticle>(16, BufferOverflow.DROP_OLDEST)
    internal val capturedAnnouncements = announcementInbox.receiveAsFlow()
    private val protectedAnnouncementInbox = Channel<Unit>(Channel.CONFLATED)
    internal val protectedAnnouncementWakeups = protectedAnnouncementInbox.receiveAsFlow()
    internal val protectedAnnouncements = ProtectedAnnouncementFrames()
    internal val movePublicationBarrier = MovePublicationBarrier {
        announcementInbox.close()
        protectedAnnouncementInbox.close()
    }
    internal fun hasRecordedResult(): Boolean = recordedEnd != null
    private val finalizationMutex = Mutex()
    private val liveFaintPresentationLock = Any()
    private var creditsFinalized = false

    // Custody already owns the saved crop. This input is only for OCR scheduling.
    // The ledger creates the canonical article with the same ID and its actual publication time.
    internal fun offerAnnouncementCrop(receipt: TestimonyRecord, rank: TransientTextProbe.Reading? = null) {
        if (receipt.sourceId.id != BattleWitnessContracts.announcementCropCapture.witnessId &&
            receipt.sourceId.id != BattleWitnessContracts.chargedImpactAnnouncementCapture.witnessId) return
        val crop = receipt.payload as? CropCaptured ?: return
        if (crop.cropProvenance.cropName != BattleCropContracts.announcement.cropName) return
        val article = receipt.asRawArticle(recordedAt = 0L)
        if (receipt.sourceId.id == BattleWitnessContracts.chargedImpactAnnouncementCapture.witnessId &&
            rank != null && protectedAnnouncements.offer(article, rank)) {
            protectedAnnouncementInbox.trySend(Unit)
        } else announcementInbox.trySend(article)
    }

    internal fun announcementEvidenceId(receipt: TestimonyRecord): ArticleId =
        recordArticleId?.invoke(receipt.sequenceNumber) ?: ArticleId(UUID.nameUUIDFromBytes(
            "overdex/announcement/$matchId/${receipt.sequenceNumber}".encodeToByteArray()).toString())

    /** Scheduling from a preserved crop must not wait for the serial Timeline publisher. */
    internal fun offerLowerShieldChoice(receipt: TestimonyRecord, text: String, recognizedAtNanos: Long): Boolean =
        acceptedChargeCapturePreparation.offerLowerShieldChoice(receipt.asRawArticle(recordedAt = 0L), text, recognizedAtNanos)

    // OCR needs the same evidence ID before the serial publisher reaches this crop.
    // Only the publisher appends the article and assigns its real recordedAt clock.
    internal val acceptedOutcomeCrops get() = custody.acceptedCrops(BattleCropContracts.matchOutcome.cropName)
        .map { it.asRawArticle(recordedAt = 0L) }

    internal fun enableOpponentBallLookback(region: com.example.overdex.model.AnchorRegion,
        store: com.example.overdex.battle.artifact.CropArtifactStore) {
        val publication = LiveOpponentBallPublication(this, store, matchScope)
        liveOpponentBallPublication = publication
        opponentBallLookback = OpponentBallLookback(region, publication::offer)
    }

    internal fun requestOpponentBallCheck(at: Long) {
        if (recordedEnd == null && battleHasStartedAt(at))
            opponentBallLookback?.request(observationAttemptStartedAtNanos, at)
    }

    internal fun previewLiveFaintEvidence(article: RealityArticle) = synchronized(liveFaintPresentationLock) {
        val at = article.monotonicTimeNanos ?: return@synchronized
        if (opponentBallLookback == null || recordedEnd != null || at < observationAttemptStartedAtNanos) return@synchronized
        val updated = faintSignals.preview(article)
        val announced = updated?.let { names ->
            val side = when (val payload = article.payload) {
                is ActivePokemonSpeciesWitnessed -> payload.side
                is com.example.overdex.battle.custody.ActiveHpBarMeasured -> payload.side
                is com.example.overdex.battle.custody.CompleteHpBarObserved -> payload.side
                is com.example.overdex.battle.custody.PlayerPokeBallCountMeasured -> ActivePokemonSide.PLAYER
                else -> ActivePokemonSide.OPPONENT
            }
            DroidballOverlayPresentation.presentMatchFaints(matchId, side, names)
        }
        article.confirmedFaintBallCount()?.let { (side, count) ->
            DroidballOverlayPresentation.showCountFaint(matchId, side, count, at, announced == true)
        }
    }

    internal fun liveFaintEvidenceEnabled(): Boolean = opponentBallLookback != null

    private fun newOpponentForms(since: Long = Long.MIN_VALUE) =
        LiveOpponentForms(opponentFormReferences, since) { update ->
            if (recordedEnd == null) update.publish(matchId)
        }

    private fun canPresentOpponentForm(update: LiveOpponentFormUpdate): Boolean =
        speciesChecks.allowsOpponentForm(update.speciesName, update.observedAtNanos) &&
            update.observedAtNanos >= (activeSpeciesAtBySide[ActivePokemonSide.OPPONENT] ?: Long.MIN_VALUE)

    // A restarted observer replays the crop index from zero. A delayed predecessor
    // must neither duplicate a reading nor spend CPU on an abandoned attempt.
    private val opponentIconCursor = java.util.concurrent.atomic.AtomicLong(-1L)
    private val gradeCropCursor = java.util.concurrent.atomic.AtomicLong(-1L)

    internal fun claimOpponentIcon(crop: RealityArticle) = claimCrop(opponentIconCursor, crop)

    internal fun claimGradeCrop(crop: RealityArticle) = !hasRecordedResult() && claimCrop(gradeCropCursor, crop)

    private fun claimCrop(cursor: java.util.concurrent.atomic.AtomicLong, crop: RealityArticle): Boolean {
        val seq = crop.sequenceNumber ?: return false
        if ((crop.monotonicTimeNanos ?: return false) < observationAttemptStartedAtNanos) return false
        while (true) {
            val previous = cursor.get()
            if (seq <= previous) return false
            if (cursor.compareAndSet(previous, seq)) return true
        }
    }

    internal fun previewOpponentTypes(crop: RealityArticle, reading: TestimonyRecord) {
        val forms = opponentForms
        if (recordedEnd != null || (crop.monotonicTimeNanos ?: return) < observationAttemptStartedAtNanos) return
        forms.preview(crop, acceptedLiveEvidenceArticle(reading)) { update ->
            forms === opponentForms && recordedEnd == null &&
                update.observedAtNanos >= observationAttemptStartedAtNanos && canPresentOpponentForm(update)
        }
    }

    internal fun acceptedLiveEvidenceArticle(receipt: TestimonyRecord): RealityArticle =
        receipt.asRawArticle(recordedAt = 0L)

    private fun TestimonyRecord.asRawArticle(recordedAt: Long): RealityArticle {
        val id = when {
            sourceId.id == BattleWitnessContracts.announcementCropCapture.witnessId ||
                sourceId.id == BattleWitnessContracts.chargedImpactAnnouncementCapture.witnessId ||
                sourceId.id == "ANNOUNCEMENT_WITNESS_OCR" ||
                sourceId.id == LowerShieldChoiceProbe.SOURCE -> announcementEvidenceId(this)
            (payload as? CropCaptured)?.cropProvenance?.cropName == BattleCropContracts.matchOutcome.cropName ->
                recordArticleId?.invoke(sequenceNumber) ?: ArticleId(UUID.nameUUIDFromBytes(
                    "overdex/outcome/$matchId/$sequenceNumber".encodeToByteArray()).toString())
            sourceId.id == LiveOpponentBallPublication.CROP_SOURCE ->
                LiveOpponentBallPublication.cropId(matchId, requireNotNull(monotonicTimeNanos))
            sourceId.id == LiveOpponentBallPublication.COUNT_SOURCE && evidenceReferences.isNotEmpty() ->
                recordArticleId?.invoke(sequenceNumber) ?: LiveOpponentBallPublication.countId(matchId, evidenceReferences)
            sourceId.id in setOf("PLAYER_ACTIVE_SPECIES_TEXT_CAPTURE", "OPPONENT_ACTIVE_SPECIES_TEXT_CAPTURE",
                "PLAYER_SPECIES_OVERLAY_PIPELINE", "OPPONENT_SPECIES_OVERLAY_PIPELINE",
                BattleWitnessContracts.opponentActiveTypeIconsCapture.witnessId,
                BattleWitnessContracts.opponentActiveTypeIcons.witnessId,
                BattleWitnessContracts.qteProgressTextCapture.witnessId,
                FastMoveEffectivenessSources.PLAYER_CAPTURE, FastMoveEffectivenessSources.OPPONENT_CAPTURE,
                "LOCALIZED_CRY_AUDIO_CAPTURE", com.example.overdex.battle.audio.CryDepartureEvidence.SOURCE) ||
                payload is com.example.overdex.battle.custody.ActiveHpBarMeasured ||
                payload is com.example.overdex.battle.custody.CompleteHpBarObserved ||
                payload is com.example.overdex.battle.custody.PlayerPokeBallCountMeasured ->
                recordArticleId?.invoke(sequenceNumber) ?: ArticleId(UUID.nameUUIDFromBytes(
                    "overdex/live-evidence/$matchId/$sequenceNumber".encodeToByteArray()).toString())
            else -> recordArticleId?.invoke(sequenceNumber) ?: ArticleId(UUID.randomUUID().toString())
        }
        return RealityArticle(id, timestamp, recordedAt, sourceId, payload, confidence = confidence,
            sequenceNumber = sequenceNumber, evidenceReferences = evidenceReferences, matchId = MatchId(matchId),
            monotonicTimeNanos = monotonicTimeNanos)
    }

    /** Stable Timeline identity is available. Ordered battle interpretation may still be running. */
    suspend fun awaitRawArticlePublished(sequence: Long): RealityArticle = rawArticlePublication.await(sequence)

    internal fun speciesCropPublicationTiming(sequence: Long): SpeciesCropPublicationTiming? =
        rawArticlePublication.speciesCropTiming(sequence)

    internal val badgeAlarmJournal = BadgeAlarmJournal()
    internal val articleListenerDiagnostics = processingDiagnostics?.let { ArticleListenerDiagnostics() }
    /** Context-sensitive observers see receipts after the corresponding roster and species cues.
     * The announcement reader needs only the original article, not this analysis cursor. */
    private val announcementInputs = PublishedAnnouncementInputs()
    internal val publishedUsedMoveInputs get() = announcementInputs.usedArticles

    val articles = articleListenerDiagnostics?.wrap(_articles.asSharedFlow()) ?: _articles.asSharedFlow()

    private val preBattleRoute = PreBattleArticleRoute()
    internal val preBattleListenerDiagnostics = processingDiagnostics?.let { ArticleListenerDiagnostics() }
    internal val preBattleArticles = preBattleListenerDiagnostics?.wrap(preBattleRoute.articles)
        ?: preBattleRoute.articles

    internal val faintSignals = MatchFaintSignals(custody,
        com.example.overdex.battle.inference.LiveTeamLossHistory(ActivePokemonSide.OPPONENT, rebuildCounter("hud_faints"), faintHistoryCache),
        { realityTimeline.getArticles().filter { (it.sequenceNumber ?: Long.MIN_VALUE) <= interpretingSequence } })
    internal val finishingReviewDiagnostics = processingDiagnostics?.let { com.example.overdex.battle.inference.FinishingReviewDiagnostics() }

    private fun broadcastArticle(article: RealityArticle, alreadyAnnounced: Boolean = false) {
        faintSignals.observe(article)
        if (article.payload is MatchEnded) presentReconciledFaints()
        publishToArticleStreams(article, alreadyAnnounced)
    }

    private fun presentReconciledFaints(article: RealityArticle? = null) = synchronized(liveFaintPresentationLock) {
        val announced = faintSignals.takeHudUpdates().mapValues { (side, names) ->
            DroidballOverlayPresentation.presentMatchFaints(matchId, side, names)
        }
        val at = article?.monotonicTimeNanos
        if (at != null && recordedEnd == null && at >= observationAttemptStartedAtNanos) {
            article.confirmedFaintBallCount()?.let { (side, count) ->
                DroidballOverlayPresentation.showCountFaint(matchId, side, count, at, announced[side] == true)
            }
        }
    }

    // Preview starts on the first confirmed faint. Do not block Timeline publication
    // or admit provisional decisions into the final evidence set.
    private val finishingWake = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    @Volatile private var reviewingFaints = false

    internal fun publishToArticleStreams(article: RealityArticle, alreadyAnnounced: Boolean = false) {
        if (article.payload is ActivePokemonFaintedWitnessed) {
            reviewingFaints = true
            article.monotonicTimeNanos?.let { finalHitRecording?.markFaint(it) }
        }
        if (reviewingFaints && recordedEnd == null) finishingWake.tryEmit(Unit)
        if (!alreadyAnnounced) _articles.tryEmit(article)
        if (LiveDepartureMoveSoundWitness.isInput(article)) departureAudioWake.tryEmit(Unit)
        preBattleRoute.publish(article)
    }

    /** Resolve from the complete published ledger, never from a live prefix. */
    private fun finalizeFinishingCredits(end: RealityArticle) {
        val endAt = end.monotonicTimeNanos ?: return
        val evidence = realityTimeline.getArticles().filter { article ->
            article.matchId == MatchId(matchId) && (article.monotonicTimeNanos ?: Long.MAX_VALUE) <= endAt
        }
        val completed = FinishingCreditContract.completedMatchWithFaints(evidence, finishingReviewDiagnostics,
            finalHitRecording?.terminalImages)
        for (inferred in completed.inferredFaints) {
            val decision = inferred.copy(recordedAt = publicationClockMillis())
            realityTimeline.append(decision)
            battleMemory.timeline.record(decision)
            _articles.tryEmit(decision)
        }
        for ((credit, references, source) in completed.credits) {
            val decision = RealityArticle(
                id = ArticleId(UUID.randomUUID().toString()),
                perceivedAt = source.perceivedAt,
                recordedAt = publicationClockMillis(),
                sourceId = SourceId("FINISHING_HIT_INTERPRETER"),
                payload = credit,
                predecessorIds = references.distinct().map(::ArticleId),
                evidenceReferences = references,
                matchId = MatchId(matchId),
                monotonicTimeNanos = source.monotonicTimeNanos,
            )
            realityTimeline.append(decision)
            battleMemory.timeline.record(decision)
            _articles.tryEmit(decision)
            val acceptedByHud = DroidballOverlayPresentation.recordFinishingCredit(matchId, credit)
            finishingReviewDiagnostics?.published(credit.faintArticleId, decision.id.value, credit.moveArticleId, credit.valid, acceptedByHud)
        }
    }


    // Species OCR has one job: inspect the two purpose-specific name strips.
    // Do not make it wait behind every HP, timer, and announcement crop in the
    // general article stream.  The Timeline is appended first; this is only a
    // small, post-publication delivery lane for the two species witnesses.
    private val _activeSpeciesCropArticles = MutableSharedFlow<RealityArticle>(
        replay = 256,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val activeSpeciesCropArticles = _activeSpeciesCropArticles.asSharedFlow()

    // Active HP bars have their own post-publication lane so their geometry and
    // fill measurements are never queued behind unrelated crop witnesses.
    private val _activeHpCropArticles = MutableSharedFlow<RealityArticle>(
        replay = 128,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val activeHpCropArticles = _activeHpCropArticles.asSharedFlow()

    // The recorder owns only the ordered raw append and its delivery notifications.
    // Neither a busy capture pool nor an expensive battle conclusion can hold it up.
    private val recorderDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "overdex-recorder-$matchId").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val recordedThrough = MutableStateFlow(Long.MIN_VALUE)

    // Mutable battle interpretation remains serial and has a separate save barrier.
    private val matchDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "overdex-match-$matchId").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val matchScope = CoroutineScope(matchDispatcher + SupervisorJob())
    private val publishedAvailabilitySequence = MutableStateFlow(Long.MIN_VALUE)
    @Volatile private var interpretingSequence = Long.MIN_VALUE
    private val interpretedThrough = MutableStateFlow(Long.MIN_VALUE)
    private val playerConfigurationScope = PlayerTeamConfigurationScope()
    private val chargeRosterHistory = mutableListOf<RealityArticle>()
    private val playerRosterBySlot = ConcurrentHashMap<Int, String>()
    private val playerRosterIdBySlot = ConcurrentHashMap<Int, Int>()
    private val playerRosterArticleBySlot = ConcurrentHashMap<Int, ArticleId>()
    private val configuredRosterArticleBySlot = ConcurrentHashMap<Int, ArticleId>()
    private val entrySideTracker = EntryAnnouncementSideTracker()
    @Volatile private var playerRosterContradicted = false
    @Volatile private var firstIndependentCombatNanos: Long? = null
    private val openingCrySideGate = OpeningCrySideGate()
    val speciesChecks = SpeciesCheckCoordinator { measurement, refs ->
        custody.submitTestimony(SourceId("SPECIES_CHECK_COORDINATOR"), measurement,
            System.currentTimeMillis(), null, refs, System.nanoTime())
    }

    private val countdownCuesSeen = mutableSetOf<String>()
    private var vsCueSeen = false
    private var lastEntryText: String? = null
    private var lastEntryAt = Long.MIN_VALUE
    private val activeSpeciesBySide = ConcurrentHashMap<ActivePokemonSide, String>()
    private val activeSpeciesAtBySide = ConcurrentHashMap<ActivePokemonSide, Long>()
    @Volatile var observationAttemptStartedAtNanos: Long = System.nanoTime()
        private set

    private val appearanceHp = ActivePokemonSide.entries.associateWith { AppearanceHpBudget() }
    private val lastBallCounts = mutableMapOf<ActivePokemonSide, Pair<Long, Int>>()

    /** Refresh live presentation without multiplying the ledger's color-change evidence. */
    internal fun observeSettledOpponentHp(sample: CompleteHpBarSample, at: Long): Unit = synchronized(speciesChecks) {
        if (recordedEnd != null || !battleHasStartedAt(at)) return@synchronized
        val percent = sample.verifiedSettledPercent() ?: return@synchronized
        publishSettledOpponentHp(percent, at, sample.interiorColumns, sample.liveColumns, sample.unmaskedUncertainColumns)
    }

    private fun publishSettledOpponentHp(percent: Int, at: Long, width: Int, live: Int, uncertain: Int) {
        val side = ActivePokemonSide.OPPONENT
        val species = activeSpeciesBySide[side] ?: return
        if (speciesChecks.needsNativeBadge(side) || at < (activeSpeciesAtBySide[side] ?: Long.MAX_VALUE) ||
            !appearanceHp.getValue(side).acceptHudReading(at, width, live, uncertain)) return
        DroidballOverlayPresentation.recordOpponentHp(species, percent, at)
    }

    private fun cueSpeciesChecks(article: RealityArticle) {
        val payload = article.payload
        val text = ((payload as? RawTestimony)?.data as? String)?.trim()
        val at = article.monotonicTimeNanos ?: System.nanoTime()
        if (at >= observationAttemptStartedAtNanos && at < (firstIndependentCombatNanos ?: Long.MAX_VALUE)) {
            val inCombat = BattleStartEvidence.accepts(payload, article.sourceId.id, !article.evidenceReferences.isNullOrEmpty())
            if (inCombat && article.monotonicTimeNanos != null) firstIndependentCombatNanos = at
        }
        val selectedLead = if (payload == MatchStarted && !playerRosterContradicted) {
            val selection = playerConfigurationScope.at(at).values.filter { it.sourceId.id == "CURRENT_TEAM_CONFIGURATION" }
            val selectedAt = selection.mapNotNull { it.monotonicTimeNanos }.maxOrNull()
            val team = selection.filter { selectedAt != null && it.monotonicTimeNanos == selectedAt }
                .map { it.payload as PlayerTeamSlotConfigured }
            team.singleOrNull { it.slot == 1 }?.takeIf { lead ->
                team.map { it.slot }.toSet() == setOf(1, 2, 3) && team.count { it.speciesId == lead.speciesId } == 1 &&
                    playerRosterBySlot[1].equals(lead.speciesName, true)
            }
        } else null
        speciesChecks.observePlayerBadgeCue(article, selectedLead)
        if (payload is CountdownGlyphWitnessed && !countdownCuesSeen.add(payload.glyph)) return
        if (payload is VsScreenWitnessed) {
            if (vsCueSeen) return
            vsCueSeen = true
        }
        if (article.sourceId.id == "ANNOUNCEMENT_WITNESS" && text?.startsWith("Go,", true) == true) {
            val repeated = lastEntryText.equals(text, true) && at - lastEntryAt < 2_000_000_000L
            lastEntryText = text
            lastEntryAt = at
            if (repeated) return
        }
        if (battleHasStartedAt(at)) {
            val balls = when (payload) {
                is com.example.overdex.battle.custody.PlayerPokeBallCountMeasured -> ActivePokemonSide.PLAYER to payload.visibleCount
                is com.example.overdex.battle.custody.OpponentBattleResourceCountMeasured ->
                    (ActivePokemonSide.OPPONENT to payload.visibleCount).takeIf { payload.resource == com.example.overdex.battle.custody.OpponentBattleResource.POKE_BALLS }
                else -> null
            }
            if (balls != null) {
                val (side, count) = balls
                val previous = lastBallCounts[side]
                if (at > (previous?.first ?: Long.MIN_VALUE)) {
                    lastBallCounts[side] = at to count
                    if (count < (previous?.second ?: 3)) speciesChecks.verifyAppearance(side, "BALL_DECREASE", article.id.value, at)
                }
            }
            if (payload is com.example.overdex.battle.custody.CompleteHpBarObserved &&
                article.evidenceReferences.isNullOrEmpty()) synchronized(speciesChecks) {
                if (!speciesChecks.needsNativeBadge(payload.side) &&
                    appearanceHp.getValue(payload.side).contradicts(at, payload.status, payload.interiorColumns,
                        payload.liveColumns, payload.damageColumns, payload.unmaskedUncertainColumns)) {
                    speciesChecks.verifyAppearance(payload.side, "HP_CONTRADICTION", article.id.value, at)
                }
                if (payload.side == ActivePokemonSide.OPPONENT && payload.status == "LIVE_COLOR") {
                    settledHpPercent(payload.liveColumns, payload.interiorColumns, payload.damageColumns,
                        payload.unmaskedUncertainColumns)?.let {
                        publishSettledOpponentHp(it, at, payload.interiorColumns, payload.liveColumns,
                            requireNotNull(payload.unmaskedUncertainColumns))
                    }
                }
            }
        }
        val switchedSide = (payload as? ActivePokemonSpeciesWitnessed)?.let { witnessed ->
            synchronized(speciesChecks) {
                if (speciesChecks.needsNativeBadge(witnessed.side)) return@let null
                if (at < (activeSpeciesAtBySide[witnessed.side] ?: Long.MIN_VALUE)) return@let null
                activeSpeciesAtBySide[witnessed.side] = at
                val prior = activeSpeciesBySide.put(witnessed.side, witnessed.speciesName)
                val rechecked = isSideLocatedSpeciesSource(article.sourceId.id) && speciesChecks.confirmedVerification(witnessed.side, at)
                val budget = appearanceHp.getValue(witnessed.side)
                if (!witnessed.speciesName.equals(prior, true)) budget.beginAppearance(witnessed.speciesName, at)
                else if (rechecked) budget.reset(at)
                witnessed.side.takeIf { prior != null && !prior.equals(witnessed.speciesName, ignoreCase = true) }
            }
        }
        // Audio has its own duty, independent of whether this testimony needs
        // another badge read. In particular, a delayed faint of the outgoing
        // fighter must not reset the replacement, but still gets a cry check.
        if (recordedEnd == null && battleHasStartedAt(article.monotonicTimeNanos)) {
            TransitionCryCheck.cue(payload, switchedSide)?.let { cue ->
                val available = DroidballService.audioCaptureAvailable.value == true
                custody.submitTestimony(SourceId(TransitionCryCheck.SOURCE),
                    RawTestimony(TransitionCryCheck.requestReceipt(cue, available)),
                    article.perceivedAt, null, listOf(article.id.value), at)
                if (available) DroidballService.requestCueCenteredAudio(article.id.value, cue.kind, article.monotonicTimeNanos)
            }
        }
        val reason = when {
            payload is VsScreenWitnessed -> "VS"
            payload is CountdownGlyphWitnessed -> "COUNTDOWN"
            payload is MatchStarted -> "MATCH_START"
            payload is GetReadyWitnessed || payload is AttackIncoming ||
                payload is ChargeMoveUsedAnnounced -> "CHARGE"
            article.sourceId.id == "ANNOUNCEMENT_WITNESS" && text?.startsWith("Go,", true) == true -> "ENTRY"
            payload is ActivePokemonFaintedWitnessed -> {
                // A delayed resource count can correctly faint the departed
                // combatant after its replacement has already been identified.
                // Do not erase the replacement's move identity in that case.
                val active = activeSpeciesBySide[payload.side]
                if (payload.speciesName != null && active != null &&
                    !active.equals(payload.speciesName, ignoreCase = true)
                ) return
                "FAINT"
            }
            // A side-located badge just completed this measurement. Reopening
            // OCR from its own result adds no independent evidence and queues
            // another full crop pair during the next opponent's entrance.
            switchedSide != null && !isSideLocatedSpeciesSource(article.sourceId.id) -> "SWITCH"
            payload is com.example.overdex.battle.custody.BattleCryCandidatesMeasured &&
                article.sourceId.id == com.example.overdex.battle.audio.BattleCryListeningCue.candidateWitnessId &&
                battleHasStartedAt(article.monotonicTimeNanos) &&
                !TransitionCryCheck.isTransitionKind(payload.cueKind) &&
                com.example.overdex.battle.audio.BattleCryListeningCue.accepts(payload.cueKind) -> "CRY"
            else -> return
        }
        val sides = when {
            payload is ActivePokemonFaintedWitnessed -> listOf(payload.side)
            switchedSide != null -> listOf(switchedSide)
            payload is com.example.overdex.battle.custody.BattleCryCandidatesMeasured ->
                openingCrySideGate.sidesFor(
                    payload.candidates.map { it.speciesId to it.similarity },
                    playerLeadSpeciesId()
                )
            else -> ActivePokemonSide.entries
        }
        when (reason) {
            "ENTRY" -> DroidballService.requestCueCenteredAudio(
                article.id.value,
                com.example.overdex.battle.audio.BattleCryCueKind.SPECIES_ENTRY,
                article.monotonicTimeNanos
            )
        }
        sides.forEach { side -> speciesChecks.request(side, reason, article.id.value,
            article.monotonicTimeNanos ?: System.nanoTime()) }
    }


    /**
     * A saved team supplies positive membership, not proof of the team actually
     * brought to this battle. Exclusion requires all three witnessed Team Select
     * slots, and independent badge evidence always has priority.
     */
    fun sideForRosterKnownSpecies(speciesName: String): ActivePokemonSide? =
        entrySpeciesAttribution(speciesName)?.side

    fun entrySpeciesAttribution(speciesName: String, entryAtNanos: Long? = null): EntrySpeciesAttribution? {
        val attribution = entrySideTracker.attribute(
            speciesName, playerRosterSpecies(),
            allowRosterExclusion = !playerRosterContradicted && playerRosterArticleBySlot.size == 3,
            entryAtNanos = entryAtNanos,
        ) ?: return null
        return if (attribution.basis in setOf("PLAYER_ROSTER", "ABSENT_FROM_WITNESSED_PLAYER_ROSTER")) {
            attribution.copy(evidenceArticleIds =
                (configuredRosterArticleBySlot.values + playerRosterArticleBySlot.values).map { it.value }.distinct())
        } else attribution
    }

    /** An unsided move announcement cannot select a trainer in an established mirror. */
    fun sideForNamedMovePerformer(speciesName: String): ActivePokemonSide? {
        val key = TeamRosterSpeciesAttributor.speciesKey(speciesName)
        val activeSides = activeSpeciesBySide.filterValues {
            TeamRosterSpeciesAttributor.speciesKey(it) == key
        }.keys
        return when (activeSides.size) {
            0 -> sideForRosterKnownSpecies(speciesName)
            1 -> activeSides.single()
            else -> null
        }
    }

    internal fun battleHasStartedAt(capturedAtNanos: Long?): Boolean {
        val start = matchStarted.replayCache.firstOrNull()?.monotonicTimeNanos ?: firstIndependentCombatNanos ?: return false
        return capturedAtNanos != null && capturedAtNanos >= observationAttemptStartedAtNanos && capturedAtNanos >= start
    }

    private fun selectedCardForNickname(text: String, at: Long): RealityArticle? {
        val team = playerConfigurationScope.at(at).values.filter {
            it.sourceId.id == "CURRENT_TEAM_CONFIGURATION" &&
                (it.monotonicTimeNanos ?: Long.MIN_VALUE) >= observationAttemptStartedAtNanos
        }
        return com.example.overdex.battle.team.selectedNicknameOwner(text, team)
    }

    internal fun playerNicknameReading(text: String, at: Long, slot: Int? = null): FastOverlaySpeciesResolution? {
        val source = selectedCardForNickname(text, at) ?: return null
        val member = source.payload as PlayerTeamSlotConfigured
        if (slot != null && member.slot != slot) return null
        return FastOverlaySpeciesResolution(member.speciesName, 1f, "CONFIRMED_CARD_NICKNAME", source.id.value)
    }

    internal fun partySlotSupportsReading(slot: Int, species: String, basis: String): Boolean {
        if (basis.startsWith("EXACT_CATALOGUE_TEXT")) return true
        val independent = playerRosterBySlot[slot] ?: return false
        return !playerRosterContradicted &&
            TeamRosterSpeciesAttributor.speciesKey(independent) == TeamRosterSpeciesAttributor.speciesKey(species)
    }

    /** A repaired name can agree with a complete configured/selected team, but cannot displace a member. */
    internal fun rosterAllowsBadgeReading(side: ActivePokemonSide, species: String, basis: String?): Boolean {
        if (side != ActivePokemonSide.PLAYER || basis == null || basis.startsWith("EXACT_CATALOGUE_TEXT")) return true
        val roster = playerRosterSpecies()
        val key = TeamRosterSpeciesAttributor.speciesKey(species)
        return roster.size < 3 || roster.any { TeamRosterSpeciesAttributor.speciesKey(it) == key }
    }

    fun playerRosterSpecies(): Collection<String> =
        if (playerRosterContradicted) emptyList() else playerRosterBySlot.values.toList()

    fun playerLeadSpeciesId(): Int? = playerRosterIdBySlot[1]
        .takeIf { !playerRosterContradicted && playerRosterArticleBySlot.containsKey(1) }

    /** Clears only mutable conclusions from an abandoned pre-battle attempt. */
    fun restartPreBattleObservationAttempt() {
        observationAttemptStartedAtNanos = System.nanoTime()
        firstIndependentCombatNanos = null
        speciesChecks.restartObservationAttempt()
        opponentForms = newOpponentForms(observationAttemptStartedAtNanos)
        playerRosterBySlot.clear()
        playerRosterIdBySlot.clear()
        playerRosterArticleBySlot.clear()
        configuredRosterArticleBySlot.clear()
        playerRosterContradicted = false
        entrySideTracker.reset()
        openingCrySideGate.reset()
        countdownCuesSeen.clear()
        vsCueSeen = false
        lastEntryText = null
        lastEntryAt = Long.MIN_VALUE
        synchronized(speciesChecks) {
            activeSpeciesBySide.clear()
            activeSpeciesAtBySide.clear()
            appearanceHp.values.forEach { it.clear(System.nanoTime()) }
        }
        lastBallCounts.clear()
    }

    /** The total number of frames processed during this Match. */
    var frameCount: Long = 0
        private set

    // Only the outcome publisher writes these. Stateful battle interpretation still drains
    // in custody order, including the terminal hooks at the winning receipt's position.
    @Volatile private var recordedEnd: RealityArticle? = null
    private val publishedOutcomeSequence = MutableStateFlow(-1L)

    // Phrase validation sees every accepted attempt boundary and OCR result in order.
    // Other observers continue to receive the raw articles in the ordinary processing order.
    internal val outcomePhraseInputs get() = custody.outcomePublicationFlow.map { receipt ->
        publishedOutcomeSequence.first { it >= receipt.sequenceNumber }
        checkNotNull(realityTimeline.articleForSequence(receipt.sequenceNumber))
    }.takeWhile { recordedEnd == null }

    private suspend fun publishOutcomeReceipt(receipt: TestimonyRecord) {
        val article = receipt.asRawArticle(publicationClockMillis())
        realityTimeline.append(article)
        if (recordedEnd == null && (article.sourceId.id == "YOU_WIN_WITNESS" ||
                article.sourceId.id == "GOOD_EFFORT_WITNESS" || article.sourceId.id == ROCKET_SUMMARY_WITNESS)) {
            val result = interpreter.interpret(article)?.result
            if (result != null) {
                val end = RealityArticle(
                    id = ArticleId(UUID.randomUUID().toString()), perceivedAt = article.perceivedAt,
                    recordedAt = publicationClockMillis(), sourceId = SourceId("BATTLE_INTERPRETER"),
                    payload = MatchEnded(result), predecessorIds = listOf(article.id),
                    matchId = MatchId(matchId), monotonicTimeNanos = article.monotonicTimeNanos,
                )
                realityTimeline.append(end)
                endingCryReview?.arm(end, observationAttemptStartedAtNanos)
                recordedEnd = end
                DroidballOverlayPresentation.retireOpponentChargePreview(Long.MAX_VALUE, matchId)
                movePublicationBarrier.seal()
                appendMoveGate(end, "PENDING")
                acceptedChargeCapturePreparation.close()
                _articles.emit(end)
            }
        }
        publishedOutcomeSequence.value = receipt.sequenceNumber
    }

    /** Outcome testimony is already recorded by the independent result publisher. */
    private suspend fun recordTestimony(testimony: TestimonyRecord) {
        val speciesCropCollectedAtNanos = if (testimony.payload is CropCaptured &&
            (testimony.sourceId.id == BattleWitnessContracts.playerActiveSpeciesTextCapture.witnessId ||
                testimony.sourceId.id == BattleWitnessContracts.opponentActiveSpeciesTextCapture.witnessId)
        ) System.nanoTime() else null
        val outcomePublished = testimony.isOutcomePublicationInput()
        val article = if (outcomePublished) {
            publishedOutcomeSequence.first { it >= testimony.sequenceNumber }
            checkNotNull(realityTimeline.articleForSequence(testimony.sequenceNumber))
        } else testimony.asRawArticle(publicationClockMillis())
        val processingSpan = processingDiagnostics?.recording(testimony.payload.javaClass.simpleName)
        processingSpan?.next("raw_publication.timeline_append")
        val speciesCropAppendStartedAtNanos = speciesCropCollectedAtNanos?.let { System.nanoTime() }
        if (!outcomePublished) realityTimeline.append(article)
        val speciesCropAppendFinishedAtNanos = speciesCropCollectedAtNanos?.let { System.nanoTime() }
        processingSpan?.next("raw_publication.hp_timing")
        // Record the actual append boundary, independently of the HP
        // reader's delivery/processing/submission clocks. The Timeline
        // remains an uninterpreted ledger.
        (article.payload as? com.example.overdex.battle.custody.ActiveHpBarMeasured)?.let { hp ->
            if (article.sourceId.id == BattleWitnessContracts.playerActiveHpBar.witnessId ||
                article.sourceId.id == BattleWitnessContracts.opponentActiveHpBar.witnessId ||
                article.sourceId.id == "CHARGED_IMPACT_PLAYER_HP_BAR_FRAME_WITNESS" ||
                article.sourceId.id == "CHARGED_IMPACT_OPPONENT_HP_BAR_FRAME_WITNESS") {
                article.monotonicTimeNanos?.let { sourceAt ->
                    hpObservationDiagnostics.onTimelineRecorded(hp.side, sourceAt, System.nanoTime())
                }
            }
        }
        announcementInputs.published(article)
        processingSpan?.next("raw_publication.receipt_notification")
        rawArticlePublication.published(article, speciesCropCollectedAtNanos?.let {
            SpeciesCropPublicationTiming(it, requireNotNull(speciesCropAppendStartedAtNanos),
                requireNotNull(speciesCropAppendFinishedAtNanos), System.nanoTime())
        })
        processingSpan?.next("recorded")
        recordedThrough.value = testimony.sequenceNumber
    }

    init {
        DroidballOverlayPresentation.beginEnergyForecast(matchId)
        matchScope.launch(Dispatchers.Default) {
            val review = FinishingCreditContract.Live(MatchId(matchId))
            finishingWake.collect {
                if (recordedEnd != null) return@collect
                val updates = review.advance(realityTimeline)
                if (updates.isNotEmpty()) withContext(matchDispatcher) {
                    if (recordedEnd == null) updates.forEach { credit ->
                        DroidballOverlayPresentation.recordFinishingCredit(matchId, credit)
                    }
                }
            }
        }
        // Presentation consumes the same published evidence, including derived
        // uses/spends, but its elapsed-time hypothesis never returns to custody.
        matchScope.launch {
            val loadedSpecies = mutableSetOf<String>()
            articles.collect { article ->
                val name = when (val p = article.payload) {
                    is ActivePokemonSpeciesWitnessed -> p.speciesName.takeIf { p.side == ActivePokemonSide.OPPONENT }
                    is FastMoveIdentified -> p.speciesName.takeIf { p.side == ActivePokemonSide.OPPONENT }
                    is com.example.overdex.battle.custody.FastMoveUseObserved -> p.attackerSpeciesName
                        .takeIf { p.attackingSide == ActivePokemonSide.OPPONENT }
                    else -> null
                }
                if (name != null && name !in loadedSpecies) {
                    val references = opponentFormReferences.forObservedName(name)
                    opponentEnergyForecast.registerInitialMoves(name, references.fastMoves, references.chargedMoves)
                    loadedSpecies += name
                }
                when (val move = article.payload) {
                    is FastMoveIdentified -> DroidballOverlayPresentation.recordOpponentFastMove(move)
                    else -> Unit
                }
                opponentEnergyForecast.observe(article)
                saferSwitchPresentation.observe(article)
            }
        }
        matchScope.launch {
            while (!speciesChecks.isStopped()) {
                DroidballOverlayPresentation.setOpponentEnergyHud(matchId, opponentEnergyForecast.hudSnapshot(System.nanoTime()))
                val hint = if (recordedEnd == null && !DroidballOverlayPresentation.chargeTextProtected.value &&
                    ActivePokemonSide.entries.none { speciesChecks.needsNativeBadge(it) })
                    saferSwitchPresentation.hint(
                        System.nanoTime(), DroidballOverlayPresentation.activeOpponentMovePossibilities.value,
                        refreshBenchPair = { at -> refreshBenchPairForSwitchAdvice?.invoke(at) },
                    ) {
                        refreshPlayerCountForSwitchAdvice?.invoke()
                    }
                else null
                DroidballOverlayPresentation.setSaferSwitchHint(matchId, hint)
                kotlinx.coroutines.delay(250)
            }
        }
        matchScope.launch {
            while (!speciesChecks.isStopped()) { speciesChecks.tick(); kotlinx.coroutines.delay(50) }
        }
        matchScope.launch {
            custody.custodyRecordFlow.collect { record ->
                val availability = record as? SourceAvailabilityRecord ?: return@collect
                val article = RealityArticle(
                    id = recordArticleId?.invoke(availability.sequenceNumber) ?: ArticleId(UUID.randomUUID().toString()),
                    perceivedAt = availability.timestamp,
                    recordedAt = publicationClockMillis(),
                    sourceId = availability.sourceId,
                    payload = WitnessOperating(availability.available),
                    sequenceNumber = availability.sequenceNumber,
                    matchId = MatchId(matchId),
                    monotonicTimeNanos = availability.monotonicTimeNanos
                )
                realityTimeline.append(article)
                broadcastArticle(article)
                battleMemory.timeline.record(article)
                publishedAvailabilitySequence.value = availability.sequenceNumber
            }
        }
        matchScope.launch(Dispatchers.Default) {
            custody.outcomePublicationFlow.collect(::publishOutcomeReceipt)
        }
        matchScope.launch(recorderDispatcher) {
            custody.testimonyFlow.collect(::recordTestimony)
        }
        matchScope.launch(Dispatchers.Default) {
            val preview = OpponentAnnouncementPreview(matchId)
            announcementInputs.articles.collect { article ->
                if (recordedEnd == null) preview.accept(article, observationAttemptStartedAtNanos) { name, at ->
                    recordedEnd == null && battleHasStartedAt(at) && speciesChecks.allowsOpponentForm(name, at)
                }
            }
        }
        matchScope.launch {
            var matchStartRecorded = false
            custody.testimonyFlow.collect { testimony ->
                // Custody retains every receipt. The watermark is a wake-up only, and
                // this cursor always uses the very same article as the recorder.
                if (recordedThrough.value < testimony.sequenceNumber)
                    recordedThrough.first { it >= testimony.sequenceNumber }
                val article = checkNotNull(realityTimeline.articleForSequence(testimony.sequenceNumber))
                interpretingSequence = testimony.sequenceNumber
                val processingSpan = processingDiagnostics?.begin(testimony.sequenceNumber, testimony.payload.javaClass.simpleName)
                if (testimony.payload is AttackIncoming) {
                    Log.d("ATTACK_SLICE", "Match received TestimonyRecord: type=${testimony.payload::class.simpleName}, job=${sourceJobLabel(testimony.sourceId.id)}, confidence=${testimony.confidence}, sequence=${testimony.sequenceNumber}, refs=${testimony.evidenceReferences}")
                }
                if (testimony.payload is PokemonIdentified) {
                    val p = testimony.payload as PokemonIdentified
                    Log.d("SPECIES_SLICE", "Match received TestimonyRecord: type=${p::class.simpleName}, species=${p.species}, job=${sourceJobLabel(testimony.sourceId.id)}, confidence=${testimony.confidence}, sequence=${testimony.sequenceNumber}, refs=${testimony.evidenceReferences}")
                }

                processingSpan?.next("identity_preparation")
                if (article.payload is ChargeMoveUsedAnnounced) {
                    article.monotonicTimeNanos?.let(acceptedChargeCapturePreparation::observeChargeCompletion)
                }
                if (article.payload is PlayerTeamSlotConfigured || article.payload is PlayerTeamRosterSlotWitnessed ||
                    (article.payload as? PlayerTeamRosterConfirmation)?.confirmed == true) {
                    chargeRosterHistory.add(article)
                }
                if (playerConfigurationScope.accept(article)) {
                    val priorIds = playerRosterBySlot.entries.mapNotNull { (slot, name) ->
                        playerRosterIdBySlot[slot]?.let { name to it }
                    }.toMap()
                    playerRosterBySlot.clear()
                    playerRosterIdBySlot.clear()
                    playerRosterArticleBySlot.clear()
                    configuredRosterArticleBySlot.clear()
                    (article.payload as PlayerTeamRosterConfirmation).speciesBySlot.forEachIndexed { index, name ->
                        if (!name.isNullOrBlank()) {
                            val slot = index + 1
                            playerRosterBySlot[slot] = name
                            priorIds[name]?.let { playerRosterIdBySlot[slot] = it }
                            playerRosterArticleBySlot[slot] = article.id
                        }
                    }
                    playerRosterContradicted = false
                    entrySideTracker.discardRosterAssumptions()
                    activeSpeciesBySide.remove(ActivePokemonSide.PLAYER)
                    activeSpeciesAtBySide.remove(ActivePokemonSide.PLAYER)
                }
                (article.payload as? PlayerTeamRosterSlotWitnessed)?.let { rosterEntry ->
                    if (playerConfigurationScope.latestConfirmationNanos?.let {
                            (article.monotonicTimeNanos ?: Long.MIN_VALUE) <= it } == true) return@let
                    val name = com.example.overdex.data.PokemonFormReference.mergeRosterName(
                        playerRosterBySlot[rosterEntry.slot].takeIf { playerRosterArticleBySlot.containsKey(rosterEntry.slot) },
                        rosterEntry.speciesName,
                        explicitSprite = rosterEntry.spriteVariant != null)
                    playerRosterBySlot[rosterEntry.slot] = name
                    rosterEntry.speciesId?.let { playerRosterIdBySlot[rosterEntry.slot] = it }
                    DroidballOverlayPresentation.recordInferredPlayerRosterSlot(rosterEntry.slot, name)
                    // Retain the article that supplied the regional form.
                    if (name == rosterEntry.speciesName || !playerRosterArticleBySlot.containsKey(rosterEntry.slot)) {
                        playerRosterArticleBySlot[rosterEntry.slot] = article.id
                    }
                }
                (article.payload as? PlayerTeamSlotConfigured)?.takeIf { playerConfigurationScope.isCurrent(article) }
                    ?.let { configured ->
                        if (playerRosterBySlot[configured.slot]?.let(TeamRosterSpeciesAttributor::speciesKey) !=
                            TeamRosterSpeciesAttributor.speciesKey(configured.speciesName)) {
                            playerRosterArticleBySlot.remove(configured.slot)
                            entrySideTracker.discardRosterAssumptions()
                        }
                        playerRosterBySlot[configured.slot] = configured.speciesName
                        playerRosterIdBySlot[configured.slot] = configured.speciesId
                        configuredRosterArticleBySlot[configured.slot] = article.id
                    }
                (article.payload as? ActivePokemonFaintedWitnessed)?.let { faint ->
                    article.monotonicTimeNanos?.let { at ->
                    entrySideTracker.observeFaint(faint.side, faint.speciesName, at, article.id.value, faint.basis)
                    }
                }
                (article.payload as? ActivePokemonSpeciesWitnessed)
                    ?.takeIf { isSideLocatedSpeciesSource(article.sourceId.id) }
                    ?.let { badge ->
                        if (badge.side == ActivePokemonSide.OPPONENT) DroidballOverlayPresentation.recordBattleBadgePresent()
                        article.monotonicTimeNanos?.let { at ->
                            entrySideTracker.observeBadge(badge.side, badge.speciesName, article.id.value, at)
                        }
                        if (badge.side == ActivePokemonSide.PLAYER && playerRosterBySlot.size == 3 &&
                            rosterAllowsBadgeReading(badge.side, badge.speciesName, badge.ocrMatchBasis) &&
                            playerRosterBySlot.values.none {
                                TeamRosterSpeciesAttributor.speciesKey(it) == TeamRosterSpeciesAttributor.speciesKey(badge.speciesName)
                            }) {
                            playerRosterContradicted = true
                            entrySideTracker.discardRosterAssumptions()
                        }
                    }

                if (testimony.payload is AttackIncoming) {
                    Log.d("ATTACK_SLICE", "Match created RealityArticle: articleId=${article.id.value}, matchId=${article.matchId?.value}, type=${article.payload::class.simpleName}, job=${sourceJobLabel(article.sourceId.id)}, confidence=${article.confidence}, sequence=${article.sequenceNumber}, refs=${article.evidenceReferences}")
                }
                if (testimony.payload is PokemonIdentified) {
                    val p = article.payload as PokemonIdentified
                    Log.d("SPECIES_SLICE", "Match created RealityArticle: articleId=${article.id.value}, matchId=${article.matchId?.value}, type=${p::class.simpleName}, species=${p.species}, job=${sourceJobLabel(article.sourceId.id)}, confidence=${article.confidence}, sequence=${article.sequenceNumber}, refs=${article.evidenceReferences}")
                }

                if (article.payload == com.example.overdex.battle.custody.MatchRecordStarted && recordedEnd == null)
                    appendMoveGate(article, "WAITING_FOR_RESULT")
                processingSpan?.next("raw_publication.species_cues")
                cueSpeciesChecks(article)
                processingSpan?.next("raw_publication.article_broadcast")
                publishToArticleStreams(article)
                processingSpan?.next("identity_projection")
                appendPlayerIdentityDerivations(article)
                // These readers depend on earlier badge windows and HP tracker resets.
                // Their crops are already recorded, but must not overtake those cues.
                processingSpan?.next("crop_delivery")
                val capturedCropName = (article.payload as? com.example.overdex.battle.custody.CropCaptured)
                    ?.cropProvenance?.cropName
                if (capturedCropName == BattleCropContracts.playerActiveSpeciesText.cropName ||
                    capturedCropName == BattleCropContracts.opponentActiveSpeciesText.cropName
                ) {
                    _activeSpeciesCropArticles.tryEmit(article)
                }
                if (capturedCropName == BattleCropContracts.playerHpEvidence.cropName ||
                    capturedCropName == BattleCropContracts.opponentHpEvidence.cropName
                ) {
                    _activeHpCropArticles.tryEmit(article)
                }
                if (recordedEnd == null && (article.payload is ActivePokemonSpeciesWitnessed ||
                    article.payload is AttackIncoming ||
                    article.payload is GetReadyWitnessed ||
                    article.payload is ChargeMoveUsedAnnounced
                )) {
                    // Presentation is allowed to react immediately to accepted
                    // evidence. The ViewModel receives the matching signal to
                    // preserve the separate BattleOverlayOpened article.
                    // Buffered text may describe the finishing QTE after its
                    // result was already published. Preserve that testimony
                    // below without reopening the completed battle's live HUD.
                    DroidballOverlayPresentation.showBattleHud()
                    DroidballService.emitSignal(DroidballSignal.BattleHudWitnessed)
                }
                processingSpan?.next("hud_references")
                val forms = opponentForms
                forms.accept(article) { forms === opponentForms && canPresentOpponentForm(it) }?.let { opponentUpdate ->
                    opponentEnergyForecast.registerMoves(opponentUpdate.speciesName,
                        opponentUpdate.references.fastMoves, opponentUpdate.references.chargedMoves)
                }
                (article.payload as? ActivePokemonSpeciesWitnessed)?.let { witnessed ->
                    if (witnessed.side != ActivePokemonSide.PLAYER || speciesChecks.needsNativeBadge(witnessed.side)) return@let
                    if ((article.monotonicTimeNanos ?: Long.MAX_VALUE) <
                        (activeSpeciesAtBySide[witnessed.side] ?: Long.MIN_VALUE)) return@let
                    val referenceName = playerIdentityInference.at(article.monotonicTimeNanos ?: Long.MIN_VALUE)
                        ?.payload?.speciesName ?: witnessed.speciesName
                    val species = pokemonKnowledge.getPokemonByName(referenceName)
                    DroidballOverlayPresentation.setActivePlayerTypes(species?.types.orEmpty())
                }
                processingSpan?.next("faint_reconciliation")
                faintSignals.observe(article)
                // A count conclusion may have been made before delayed identities
                // arrived. Render the current source-evidence resolution, never
                // accumulate names from potentially superseded faint conclusions.
                presentReconciledFaints(article)
                processingSpan?.next("hud_resources")
                (article.payload as? com.example.overdex.battle.custody.OpponentBattleResourceCountMeasured)?.let { measured ->
                    val at = article.monotonicTimeNanos ?: return@let
                    if (measured.resource == com.example.overdex.battle.custody.OpponentBattleResource.POKE_BALLS &&
                        measured.maximumCount == 3) {
                        opponentBallLookback?.observeBaseline(observationAttemptStartedAtNanos, at, measured.visibleCount)
                    }
                    if (opponentBallLookback == null || at >= observationAttemptStartedAtNanos)
                        DroidballOverlayPresentation.recordMatchOpponentResources(matchId, measured, at)
                }
                (article.payload as? PlayerTeamSlotConfigured)
                    ?.takeIf { it.slot == 1 && playerConfigurationScope.isCurrent(article) &&
                        activeSpeciesBySide[ActivePokemonSide.PLAYER] == null }
                    ?.let { configuredLead ->
                        val species = pokemonKnowledge.getPokemonByName(configuredLead.speciesName)
                        DroidballOverlayPresentation.setActivePlayerTypes(species?.types.orEmpty())
                    }

                (article.payload as? ActivePokemonSpeciesWitnessed)?.let {
                    speciesChecks.delivered(it.side, it.speciesName, article.id.value)
                }

                if (testimony.payload is AttackIncoming) {
                    Log.d("ATTACK_SLICE", "RealityTimeline append confirmed: articleId=${article.id.value}")
                }
                if (testimony.payload is PokemonIdentified) {
                    Log.d("SPECIES_SLICE", "RealityTimeline append confirmed: articleId=${article.id.value}")
                }

                battleMemory.timeline.record(article)

                processingSpan?.next("match_start")
                // The first witnessed countdown or battle event opens the match on its source clock.
                val alreadyStarted = matchStartRecorded
                if (!alreadyStarted && (article.monotonicTimeNanos ?: Long.MIN_VALUE) >= observationAttemptStartedAtNanos &&
                    (recordedEnd?.monotonicTimeNanos?.let { article.monotonicTimeNanos!! <= it } != false)) {
                    val started = interpreter.interpretMatchStart(article) ?: countdownMatchStartInference.accept(article)
                    started?.let { derivedArticle ->
                        realityTimeline.append(derivedArticle)
                        cueSpeciesChecks(derivedArticle)
                        broadcastArticle(derivedArticle)
                        battleMemory.timeline.record(derivedArticle)
                        matchStartRecorded = true
                        fastMoveUseInference.accept(derivedArticle)
                        appendFastMoveEnergyDerivations(derivedArticle)
                        appendFastMoveCadenceDerivations(derivedArticle)
                        // An opening glyph can establish the selected lead. A mid-battle
                        // observation starts tracking but cannot place that lead on screen.
                        if (article.payload is CountdownGlyphWitnessed) appendTeamSelectLeadAtBattleEvidence(derivedArticle)
                        _matchStarted.tryEmit(derivedArticle)
                        appendChargedMoveAnnouncement(derivedArticle)
                        Log.d("MATCH_START", "Derived MatchStarted article appended: articleId=${derivedArticle.id.value}, predecessor=${article.id.value}")
                    }
                }

                processingSpan?.next("player_information")
                // The selected lead remains known even if GO was missed or its
                // battle badge contains a nickname. Establish identity from real
                // combat before assigning this hit to an otherwise unknown actor.
                appendTeamSelectLeadAtBattleEvidence(article)
                appendPlayerInformationChecks(article)
                processingSpan?.next("charge_qte")
                appendChargeMoveQteDerivation(article)
                processingSpan?.next("energy")
                appendFastMoveEnergyDerivations(article)

                processingSpan?.next("fast_move")
                appendFastMoveUseDerivations(article)

                processingSpan?.next("cadence")
                appendFastMoveCadenceDerivations(article)

                processingSpan?.next("charge_announcement")
                appendChargedMoveAnnouncement(article)
                if (article.sourceId.id == "ANNOUNCEMENT_WITNESS") {
                    article.monotonicTimeNanos?.let { DroidballOverlayPresentation.retireOpponentChargePreview(it, matchId) }
                }

                processingSpan?.next("attack_and_cues")
                interpreter.interpretAttackIncoming(article)?.let { derivedArticle ->
                    realityTimeline.append(derivedArticle)
                    broadcastArticle(derivedArticle)
                    battleMemory.timeline.record(derivedArticle)
                    appendChargeMoveQteDerivation(derivedArticle)
                    appendFastMoveUseDerivations(derivedArticle)
                    Log.d("ATTACK_SLICE", "Derived AttackIncoming article appended: articleId=${derivedArticle.id.value}, predecessor=${derivedArticle.predecessorIds.firstOrNull()?.value}")
                }

                (article.payload as? CountdownGlyphWitnessed)?.let { glyph ->
                    if (recordedEnd == null) {
                        DroidballOverlayPresentation.showBattleHud()
                        DroidballService.emitSignal(DroidballSignal.CountdownWitnessed(glyph.glyph))
                    }
                    // A countdown-shaped battlefield animation may fool this
                    // crop later in combat. It may still remain raw visual
                    // testimony, but it must not open a new battle-cry window.
                    if (!alreadyStarted && glyph.glyph in setOf("3", "2", "1", "GO")) {
                        DroidballService.requestCueCenteredAudio(article.id.value,
                            com.example.overdex.battle.audio.BattleCryCueKind.valueOf("COUNTDOWN_${glyph.glyph}"),
                            article.monotonicTimeNanos)
                    }
                    Log.d("COUNTDOWN_SLICE", "Countdown glyph article received: articleId=${article.id.value}, value=${glyph.glyph}")
                }
                if (recordedEnd == null && article.payload is VsScreenWitnessed) {
                    DroidballOverlayPresentation.showBattleHud()
                    DroidballService.emitSignal(DroidballSignal.VsScreenWitnessed)
                }
                val announcement = (article.payload as? RawTestimony)?.data as? String
                if (recordedEnd == null && article.sourceId.id == "ANNOUNCEMENT_WITNESS" &&
                    announcement?.trim()?.uppercase()?.startsWith("GO,") == true
                ) {
                    DroidballOverlayPresentation.showBattleHud()
                    DroidballService.emitSignal(DroidballSignal.BattleHudWitnessed)
                }

                processingSpan?.next("legacy_interpretation")
                interpreter.interpret(article)?.let { event ->
                    battleMemory.recordEvent(event)
                    val derivedArticle = recordedEnd
                    if (event.type == BattleEventType.BATTLE_ENDED && derivedArticle != null &&
                        derivedArticle.predecessorIds.singleOrNull() == article.id) {
                        speciesChecks.stop()
                        appendFastMoveUseDerivations(derivedArticle)
                        appendFastMoveCadenceDerivations(derivedArticle)
                        publishHpObservationDiagnostics(HpDiagnosticSummaryReason.MATCH_END)
                        broadcastArticle(derivedArticle, alreadyAnnounced = true)
                        battleMemory.timeline.record(derivedArticle)
                    }
                }
                // Saving waits for this point even if every raw article is already available.
                processingSpan?.complete(testimony.sequenceNumber)
                interpretedThrough.value = testimony.sequenceNumber
            }
        }
    }

    // The entry tracker can know about badges from after this move. Only a
    // roster established by capture time may fill in for a missing active badge.
    private fun chargeRosterAt(name: String, at: Long): Pair<ActivePokemonSide, List<ArticleId>>? {
        if (playerRosterContradicted || chargeRosterHistory.isEmpty()) return null
        data class Slot(val name: String, val source: ArticleId, val witnessed: Boolean)
        val slots = mutableMapOf<Int, Slot>()
        for (row in chargeRosterHistory.filter { (it.monotonicTimeNanos ?: Long.MIN_VALUE) in observationAttemptStartedAtNanos..at }
            .sortedBy { it.monotonicTimeNanos }) {
            when (val p = row.payload) {
                is PlayerTeamRosterConfirmation -> {
                    slots.clear()
                    p.speciesBySlot.forEachIndexed { i, member ->
                        if (!member.isNullOrBlank()) slots[i + 1] = Slot(member, row.id, true)
                    }
                }
                is PlayerTeamRosterSlotWitnessed -> slots[p.slot] = Slot(p.speciesName, row.id, true)
                is PlayerTeamSlotConfigured -> {
                    val prior = slots[p.slot]
                    if (prior == null || TeamRosterSpeciesAttributor.speciesKey(prior.name) !=
                        TeamRosterSpeciesAttributor.speciesKey(p.speciesName)) slots[p.slot] = Slot(p.speciesName, row.id, false)
                }
                else -> Unit
            }
        }
        val side = TeamRosterSpeciesAttributor.sideFor(name, slots.values.map { it.name }) ?: return null
        if (side == ActivePokemonSide.OPPONENT && slots.values.any { !it.witnessed }) return null
        return side to slots.values.map { it.source }.distinct()
    }

    private suspend fun appendChargedMoveAnnouncement(article: RealityArticle) {
        if (isRawPlayerSpecies(article)) {
            chargedMoveAnnouncementInference.observeNativePlayerIdentity(article)
            return
        }
        chargedMoveAnnouncementInference
            .acceptAll(playerIdentityInference.projectFaint(article), ::chargeRosterAt)
            .forEach { derivation ->
                val derivedArticle = RealityArticle(
                    id = ArticleId(UUID.randomUUID().toString()),
                    perceivedAt = derivation.observedArticle.perceivedAt,
                    recordedAt = publicationClockMillis(),
                    sourceId = SourceId("CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER"),
                    payload = derivation.payload,
                    predecessorIds = derivation.predecessorIds,
                    matchId = MatchId(matchId),
                    monotonicTimeNanos = derivation.observedArticle.monotonicTimeNanos
                )
                realityTimeline.append(derivedArticle)
                broadcastArticle(derivedArticle)
                battleMemory.timeline.record(derivedArticle)
                appendChargeMoveQteDerivation(derivedArticle)
                if (recordedEnd == null && derivation.payload.side == ActivePokemonSide.OPPONENT) {
                    DroidballOverlayPresentation.recordOpponentChargedMove(
                        derivation.payload.speciesName,
                        derivation.payload.moveName,
                        derivedArticle.monotonicTimeNanos, matchId,
                    )
                }
            }
    }

    private fun isRawPlayerSpecies(article: RealityArticle): Boolean =
        (article.payload as? ActivePokemonSpeciesWitnessed)?.side == ActivePokemonSide.PLAYER &&
            article.sourceId.id != "PLAYER_ACTIVE_IDENTITY_INFERENCE"

    private suspend fun appendPlayerIdentityDerivations(article: RealityArticle) {
        playerIdentityInference.accept(article).forEach { resolution ->
            val derived = RealityArticle(
                ArticleId(UUID.randomUUID().toString()), resolution.source.perceivedAt, publicationClockMillis(),
                SourceId("PLAYER_ACTIVE_IDENTITY_INFERENCE"), resolution.payload,
                predecessorIds = resolution.evidence, matchId = MatchId(matchId),
                monotonicTimeNanos = resolution.payload.appearanceStartedAtNanos,
            )
            realityTimeline.append(derived)
            broadcastArticle(derived)
            battleMemory.timeline.record(derived)
            val projected = resolution.speciesProjection(derived)
            // Now that the identity is on the Timeline, refresh the hazards
            // without waiting for unrelated information and move derivations.
            // Historical label OCR cannot restore the departed Pokemon's types.
            val isCurrentAppearance = playerIdentityInference.resolutions().lastOrNull()?.payload?.appearanceStartedAtNanos ==
                resolution.payload.appearanceStartedAtNanos
            if (isCurrentAppearance) {
                val species = pokemonKnowledge.getPokemonByName(resolution.payload.speciesName)
                DroidballOverlayPresentation.setActivePlayerTypes(species?.types.orEmpty())
                val sourceAgeMs = resolution.source.monotonicTimeNanos?.let { (System.nanoTime() - it) / 1_000_000L }
                Log.d("HUD_SWITCH_HAZARDS", "appearanceAt=${resolution.payload.appearanceStartedAtNanos} sourceAgeMs=$sourceAgeMs")
            }
            appendChargedMoveAnnouncement(projected)
            appendPlayerInformationChecks(projected)
            if (isCurrentAppearance) {
                appendFastMoveUseDerivations(projected)
                appendFastMoveEnergyDerivations(projected)
                appendFastMoveCadenceDerivations(projected)
            }
        }
    }

    private suspend fun appendPlayerInformationChecks(article: RealityArticle) {
        if (isRawPlayerSpecies(article)) return
        playerInformationInference.accept(playerIdentityInference.projectFaint(article)).forEach { check ->
            val derived = RealityArticle(
                id = ArticleId(UUID.randomUUID().toString()),
                perceivedAt = check.observedArticle.perceivedAt,
                recordedAt = publicationClockMillis(),
                sourceId = SourceId("PLAYER_INFORMATION_COMPARISON"),
                payload = check.payload, predecessorIds = check.predecessorIds,
                matchId = MatchId(matchId), monotonicTimeNanos = check.observedArticle.monotonicTimeNanos,
            )
            realityTimeline.append(derived)
            broadcastArticle(derived)
            battleMemory.timeline.record(derived)
        }
    }

    private suspend fun appendFastMoveUseDerivations(article: RealityArticle) {
        if (isRawPlayerSpecies(article)) return
        fastMoveUseInference.accept(playerIdentityInference.projectFaint(article)).forEach { derivation ->
            val derivedArticle = RealityArticle(
                id = ArticleId(UUID.randomUUID().toString()),
                perceivedAt = derivation.observedArticle.perceivedAt,
                recordedAt = publicationClockMillis(),
                sourceId = SourceId("FAST_MOVE_USE_INTERPRETER"),
                payload = derivation.payload,
                predecessorIds = derivation.predecessorIds,
                confidence = derivation.confidence,
                matchId = MatchId(matchId),
                monotonicTimeNanos = derivation.observedArticle.monotonicTimeNanos
            )
            realityTimeline.append(derivedArticle)
            broadcastArticle(derivedArticle)
            battleMemory.timeline.record(derivedArticle)
            appendFastMoveEnergyDerivations(derivedArticle)
            appendFastMoveCadenceDerivations(derivedArticle)
        }
    }

    private fun appendChargeMoveQteDerivation(article: RealityArticle) {
        chargeMoveQteVibrationInference.accept(article)?.let { derivation ->
            val derivedArticle = RealityArticle(
                id = ArticleId(UUID.randomUUID().toString()),
                perceivedAt = derivation.observedArticle.perceivedAt,
                recordedAt = publicationClockMillis(),
                sourceId = SourceId("CHARGE_MOVE_QTE_VIBRATION_INTERPRETER"),
                payload = derivation.payload,
                predecessorIds = derivation.predecessorIds,
                confidence = derivation.confidence,
                matchId = MatchId(matchId),
                monotonicTimeNanos = derivation.observedArticle.monotonicTimeNanos
            )
            realityTimeline.append(derivedArticle)
            broadcastArticle(derivedArticle)
            battleMemory.timeline.record(derivedArticle)
        }
    }

    private suspend fun appendFastMoveEnergyDerivations(
        article: RealityArticle,
        cadence: FastMoveCadenceDerivation? = null,
    ) {
        if (isRawPlayerSpecies(article)) return
        fastMoveEnergyInference.accept(playerIdentityInference.projectFaint(article), cadence).forEach { derivation ->
            val derivedArticle = RealityArticle(
                id = ArticleId(UUID.randomUUID().toString()),
                perceivedAt = derivation.observedArticle.perceivedAt,
                recordedAt = publicationClockMillis(),
                sourceId = SourceId("FAST_MOVE_ENERGY_INTERPRETER"),
                payload = derivation.payload,
                predecessorIds = derivation.predecessorIds,
                confidence = derivation.confidence,
                matchId = MatchId(matchId),
                monotonicTimeNanos = derivation.observedArticle.monotonicTimeNanos
            )
            realityTimeline.append(derivedArticle)
            broadcastArticle(derivedArticle)
            battleMemory.timeline.record(derivedArticle)
        }
    }

    /**
     * Carries the observed Team Select lead into battle. GO is preferred; when
     * it was missed, a valid loss plus an opponent identity establishes combat
     * without manufacturing the unknown start time or re-reading a nickname.
     */
    private suspend fun appendTeamSelectLeadAtBattleEvidence(boundary: RealityArticle) {
        val isMatchStart = boundary.payload is MatchStarted
        val damage = boundary.payload as? com.example.overdex.battle.custody.ActiveHpBarDamageTickMeasured
        if (!isMatchStart && damage?.isConsistentLoss() != true) return
        // A saved team is not proof of the selected party, and a known later
        // combatant must never be replaced by a late opening cue.
        if (playerRosterContradicted || activeSpeciesBySide[ActivePokemonSide.PLAYER] != null) return
        val at = boundary.monotonicTimeNanos ?: return
        if (at < observationAttemptStartedAtNanos) return
        val rosterId = playerRosterArticleBySlot[1] ?: return
        val rosterName = playerRosterBySlot[1] ?: return
        // The recorder may be many observations ahead. Do not consult a future
        // receipt when resolving the lead from this point in the ordered pass.
        val through = boundary.sequenceNumber ?: interpretingSequence
        val history = realityTimeline.getArticles().filter { (it.sequenceNumber ?: Long.MIN_VALUE) <= through }
        val roster = history.firstOrNull { it.id == rosterId } ?: return
        val rosterAt = roster.monotonicTimeNanos ?: return
        if (rosterAt !in observationAttemptStartedAtNanos..at) return
        // The mutable roster follows delivery order. Do not use an older slot
        // reading after a newer source-time observation changed the opener.
        if (history.any { article ->
                val newer = article.payload as? PlayerTeamRosterSlotWitnessed ?: return@any false
                val time = article.monotonicTimeNanos ?: return@any false
                if (newer.slot != 1 || time <= rosterAt || time > at) return@any false
                val newerName = com.example.overdex.data.PokemonFormReference.mergeRosterName(
                    rosterName, newer.speciesName, explicitSprite = newer.spriteVariant != null)
                !newerName.equals(rosterName, ignoreCase = true)
            }) return
        val party = history.filter { it.payload is com.example.overdex.battle.custody.TeamSelectPartyWitnessed &&
            it.monotonicTimeNanos?.let { time -> time in observationAttemptStartedAtNanos..at } == true }
            .maxByOrNull { it.monotonicTimeNanos!! }
        if (!isMatchStart && (party == null || rosterAt < party.monotonicTimeNanos!!)) return
        val selectedAt = party?.monotonicTimeNanos ?: rosterAt
        // Source-time guards also cover a faint/replacement whose name could
        // not be read. A lingering hit or late GO cannot resurrect slot one.
        val invalidated = history.any { article ->
            val time = article.monotonicTimeNanos ?: return@any false
            // Historical combat may arrive after the session has closed. It
            // remains raw evidence, but must not reopen current presentation.
            if (time >= selectedAt && when (article.payload) {
                    com.example.overdex.battle.custody.TeamSelectScanStartedByUser,
                    com.example.overdex.battle.custody.ObservationRestartedByUser,
                    com.example.overdex.battle.custody.ScreenIgnoredByUser,
                    com.example.overdex.battle.custody.ObservationSessionStoppedByUser,
                    is MatchEnded -> true
                    else -> false
                }) return@any true
            if (time !in selectedAt..at || article.id == boundary.id) return@any false
            when (val payload = article.payload) {
                is ActivePokemonFaintedWitnessed -> payload.side == ActivePokemonSide.PLAYER
                is com.example.overdex.battle.custody.PlayerPokeBallCountMeasured -> payload.visibleCount < payload.maximumCount
                is PlayerTeamRosterConfirmation -> !payload.confirmed
                is com.example.overdex.battle.custody.SpeciesCheckMeasured ->
                    payload.side == ActivePokemonSide.PLAYER && payload.status == "OPENED" &&
                        payload.reason in setOf("SWITCH", "FAINT", "EMPTY_HP")
                else -> false
            }
        }
        if (invalidated) return
        val opponent = if (!isMatchStart) history.filter { article ->
            val payload = article.payload as? ActivePokemonSpeciesWitnessed
            payload?.side == ActivePokemonSide.OPPONENT && article.monotonicTimeNanos?.let {
                it in selectedAt..at } == true
        }.maxByOrNull { it.monotonicTimeNanos!! } ?: return else null
        // A bare badge label keeps regional form changes distinct from a switch;
        // the cited slot retains the exact form used by identity/knowledge lookup.
        val speciesName = rosterName.substringBefore(" (")
        val species = pokemonKnowledge.getPokemonByName(rosterName)
        val leadArticle = RealityArticle(
            id = ArticleId(UUID.randomUUID().toString()),
            perceivedAt = boundary.perceivedAt,
            recordedAt = publicationClockMillis(),
            sourceId = SourceId("TEAM_SELECT_LEAD_INFERENCE"),
            payload = ActivePokemonSpeciesWitnessed(
                side = ActivePokemonSide.PLAYER,
                speciesName = speciesName,
                speciesId = playerRosterIdBySlot[1] ?: species?.id,
                playerTeamSlot = 1,
                appearanceStartedAtNanos = at,
            ),
            predecessorIds = (listOfNotNull(party?.id, rosterId, opponent?.id) + boundary.id).distinct(),
            confidence = 0.99f,
            matchId = MatchId(matchId),
            monotonicTimeNanos = at,
        )
        realityTimeline.append(leadArticle)
        cueSpeciesChecks(leadArticle)
        broadcastArticle(leadArticle)
        battleMemory.timeline.record(leadArticle)
        appendPlayerIdentityDerivations(leadArticle)
        speciesChecks.delivered(ActivePokemonSide.PLAYER, speciesName, leadArticle.id.value)
        DroidballOverlayPresentation.setActivePlayerTypes(species?.types.orEmpty())
        DroidballOverlayPresentation.showBattleHud()
        DroidballService.emitSignal(DroidballSignal.BattleHudWitnessed)
    }

    private suspend fun appendFastMoveCadenceDerivations(article: RealityArticle) {
        // The raw badge cannot replace a resolved form, but its fresh source time
        // must still clear entry/cry checks that are waiting to attribute audio.
        val input = if (isRawPlayerSpecies(article))
            playerIdentityInference.projectSpeciesReconfirmation(article) ?: return
        else playerIdentityInference.projectFaint(article)
        val derivations = fastMoveCadenceInference.accept(input)
        val candidates = fastMoveCadenceInference.candidateSnapshot(ActivePokemonSide.OPPONENT)
        if (candidates !== lastOpponentCandidatePresentation) {
            // Keep the first presentation of each appearance and all evidence
            // changes prompt. Unrelated measurements reuse the cached snapshot.
            lastOpponentCandidatePresentation = candidates
            candidates?.let {
                opponentEnergyForecast.restrictCandidates(candidates.speciesName, candidates.remainingMoveNames,
                    candidates.audioPreference?.moveName)
                DroidballOverlayPresentation.recordOpponentFastMoveCandidates(
                    speciesName = candidates.speciesName,
                    moveNames = candidates.remainingMoveNames,
                    audioFavoredMoveName = candidates.audioPreference?.moveName,
                )
            }
        }
        derivations.forEach { derivation ->
            (derivation.payload as? FastMoveIdentified)?.let { identified ->
                fastMoveUseInference.observeIdentity(identified)
                if (identified.side == ActivePokemonSide.OPPONENT) {
                    DroidballOverlayPresentation.recordOpponentFastMove(identified)
                }
            }
            val derivedArticle = RealityArticle(
                id = ArticleId(UUID.randomUUID().toString()),
                perceivedAt = derivation.observedArticle.perceivedAt,
                recordedAt = publicationClockMillis(),
                sourceId = SourceId("FAST_MOVE_CADENCE_INTERPRETER"),
                payload = derivation.payload,
                predecessorIds = derivation.predecessorIds,
                confidence = derivation.confidence,
                matchId = MatchId(matchId),
                monotonicTimeNanos = derivation.observedArticle.monotonicTimeNanos
            )
            realityTimeline.append(derivedArticle)
            broadcastArticle(derivedArticle)
            battleMemory.timeline.record(derivedArticle)
            appendPlayerInformationChecks(derivedArticle)
            // Keep the resolved definition in memory alongside its label-only article.
            appendFastMoveEnergyDerivations(derivedArticle, derivation)
        }
    }


    /**
     * Submits a transient observation to the match workspace.
     */
    fun submit(observation: Observation) {
        workspace.add(observation)
    }

    /**
     * Increments the frame count.
     */
    fun incrementFrameCount() {
        frameCount++
    }

    /**
     * Waits for the testimony and source-availability records already accepted by
     * Custody to finish publication, including their inline derivations. The two
     * collectors acknowledge their own sequence numbers because either lane may
     * be ahead of the other. Records accepted after this snapshot are not a part
     * of this barrier; callers ending capture must stop producers first.
     *
     * This does not release the Match or manufacture a battle outcome. Call it
     * before archiving/releasing, and let the caller own cancellation or timeout.
     */
    suspend fun awaitAcceptedEvidencePublished() {
        awaitPublicationOf(custody.getRecords())
    }

    /** An archive also includes receipts submitted while the previous batch was draining. */
    suspend fun awaitEvidenceQueueDrained() {
        var accepted = custody.getRecords()
        while (true) {
            awaitPublicationOf(accepted)
            announcementInputs.awaitUsedReceipts()
            val next = custody.getRecords()
            if (next.lastOrNull()?.sequenceNumber == accepted.lastOrNull()?.sequenceNumber) return
            accepted = next
        }
    }

    internal fun launchDepartureAudioReview(review: suspend CoroutineScope.() -> Unit): Job =
        matchScope.launch(Dispatchers.Default, block = review).also { departureAudioWorker = it }

    internal fun markDepartureAudioReviewed(articleCount: Int) {
        departureAudioReviewedThrough.value = articleCount
    }

    /** Include receipts produced by the bounded saved-audio review in the archive snapshot. */
    suspend fun awaitArchiveEvidencePublished() = finalizationMutex.withLock {
        liveOpponentBallPublication?.sealAndDrain()
        awaitEvidenceQueueDrained()
        val end = recordedEnd
        val movesDrained = if (end == null || creditsFinalized) false else {
            movePublicationBarrier.seal()
            withTimeoutOrNull(12_000L) { movePublicationBarrier.await() } == true
        }
        playerSwitchBadgeLookback?.publishForArchive(this)
        finalHitRecording?.publishForArchive(this)
        if (end != null) {
            endingCryReview?.publishForArchive(this, end)
            endingCryReview = null
        }
        awaitEvidenceQueueDrained()
        val audioWorker = departureAudioWorker
        val audioDrained = if (audioWorker != null) {
            val target = realityTimeline.getArticles().indexOfLast(LiveDepartureMoveSoundWitness::isInput) + 1
            if (audioWorker.isActive && departureAudioReviewedThrough.value < target) {
                departureAudioWake.tryEmit(Unit)
                withTimeoutOrNull(5_000L) { departureAudioReviewedThrough.first { it >= target } }
            }
            departureAudioReviewedThrough.value >= target
        } else true
        awaitEvidenceQueueDrained()
        if (end != null && !creditsFinalized) withContext(matchDispatcher) {
            val ready = movesDrained && audioDrained
            if (ready) finalizeFinishingCredits(end)
            // Archive and Replay must distinguish a completed result with pending
            // recognition from a ledger whose move-producing readers drained.
            appendMoveGate(end, if (ready) "DRAINED" else "UNRESOLVED")
            creditsFinalized = true
        }
    }

    private fun appendMoveGate(end: RealityArticle, state: String) {
        realityTimeline.append(end.copy(id = ArticleId(UUID.randomUUID().toString()),
            sourceId = SourceId(com.example.overdex.battle.archive.MatchEndAttackCredit.GATE_SOURCE),
            payload = RawTestimony(state), recordedAt = publicationClockMillis(), predecessorIds = listOf(end.id)))
    }

    private suspend fun awaitPublicationOf(accepted: List<CustodyRecord>) {
        val testimonySequence = accepted.filterIsInstance<TestimonyRecord>()
            .maxOfOrNull { it.sequenceNumber }
        val availabilitySequence = accepted.filterIsInstance<SourceAvailabilityRecord>()
            .maxOfOrNull { it.sequenceNumber }
        if (testimonySequence != null) {
            interpretedThrough.first { it >= testimonySequence }
        }
        if (availabilitySequence != null) {
            publishedAvailabilitySequence.first { it >= availabilitySequence }
        }
    }

    /**
     * Releases resources and cancels active subscriptions.
     */
    fun release() {
        liveOpponentBallPublication?.close()
        announcementInbox.cancel()
        protectedAnnouncementInbox.cancel()
        protectedAnnouncements.clear()
        rawArticlePublication.close()
        acceptedChargeCapturePreparation.close()
        speciesChecks.stop()
        matchScope.cancel("Match released")
        recorderDispatcher.close()
        matchDispatcher.close()
        faintHistoryCache?.clear()
    }
}

private fun com.example.overdex.battle.custody.ActiveHpBarDamageTickMeasured.isConsistentLoss() =
    beforeFraction in 0f..1f && afterFraction in 0f..1f && afterFraction < beforeFraction &&
        lostFraction > 0f && kotlin.math.abs(beforeFraction - afterFraction - lostFraction) < .001f
