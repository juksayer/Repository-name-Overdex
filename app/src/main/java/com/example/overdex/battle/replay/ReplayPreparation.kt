package com.example.overdex.battle.replay

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import com.example.overdex.battle.archive.ReplayArchiveAccess
import com.example.overdex.battle.archive.ReplayArchiveIndexCache
import com.example.overdex.battle.archive.openEntries
import com.example.overdex.battle.archive.ArchivedAudioCaptured
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedFastMoveIdentified
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchEndAttackCredit
import com.example.overdex.battle.archive.MatchEndOpponentEntry
import com.example.overdex.battle.archive.MatchEndConcession
import com.example.overdex.data.HistoricalCatalogue
import com.example.overdex.data.observation.SharedLatinTextRecognizer
import com.google.mlkit.common.MlKitException
import com.example.overdex.model.Move
import com.example.overdex.model.Pokemon
import com.example.overdex.model.PokemonType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.math.abs

internal data class ReplayReferenceLookup(
    val speciesId: suspend (String) -> Int?,
    val speciesNames: suspend () -> Set<String>,
    val fastMoves: suspend (String) -> List<Move>,
    val chargedMoves: suspend (String) -> List<Move>,
    val fastType: suspend (String, String) -> PokemonType?,
    val chargedType: suspend (String, String) -> PokemonType?,
) {
    companion object {
        fun fromRepository(findPokemon: suspend (String) -> Pokemon?, speciesNames: suspend () -> Set<String>): ReplayReferenceLookup {
            val species = mutableMapOf<String, Pokemon?>()
            suspend fun find(name: String): Pokemon? {
                if (name !in species) species[name] = findPokemon(name)
                return species[name]
            }
            return ReplayReferenceLookup(
                { find(it)?.id }, speciesNames,
                { find(it)?.fastMoves.orEmpty() }, { find(it)?.chargedMoves.orEmpty() },
                { speciesName, move -> find(speciesName)?.fastMoves?.firstOrNull { moveKey(it.name) == moveKey(move) }?.type },
                { speciesName, move -> find(speciesName)?.chargedMoves?.firstOrNull { moveKey(it.name) == moveKey(move) }?.type },
            )
        }
    }
}

private fun moveKey(value: String) = value.uppercase().filter(Char::isLetterOrDigit)

@Serializable
internal data class ReplayReviewVisualGaps(
    val announcementCropIds: List<String> = emptyList(),
    val speciesCropIds: List<String> = emptyList(),
) {
    val count get() = announcementCropIds.size + speciesCropIds.size
}

/** Disk-only metadata; shared Replay v1 keeps its existing shape. */
@Serializable
internal data class CachedReplayReview(
    val evidence: ReplayReviewEvidence,
    val visualGaps: ReplayReviewVisualGaps,
    val textDeferred: Boolean = false,
    val catalogueSha256: String? = null,
) {
    val needsTextRetry get() = textDeferred || evidence.endingReview.chargeRereadDeferred
    fun canReuse(textStillUnavailable: Boolean) = !needsTextRetry || textStillUnavailable
}

@Serializable
internal data class ReplayReviewEvidence(
    val identities: List<ReplayIdentityObservation> = emptyList(),
    val audio: ReplayAudioRecovery = ReplayAudioRecovery(),
    val impact: ReplayImpactEvidence? = null,
    val fastFinish: ReplayLastOpponentFastEvidence? = null,
    val retainedSliverEvidence: ReplayRetainedSliverEvidence = ReplayRetainedSliverEvidence(),
    val endingReview: ReplayEndingReview = ReplayEndingReview(),
)

internal data class PreparedReplay(
    val archive: MatchArchive,
    val model: MatchReplayModel,
    val identities: List<ReplayIdentityObservation>,
    val fastMoves: Map<String, List<Move>>,
    val chargedMoves: Map<String, List<Move>>,
    val reviewEvidence: ReplayReviewEvidence = ReplayReviewEvidence(),
    val catalogue: HistoricalCatalogue? = null,
) {
    val playback = model.preparePlayback()
    val finishingCredits = playback.credits
}

internal data class ReplayPreparationState(
    val replay: PreparedReplay? = null,
    val complete: Boolean = false,
    val progress: ReplayCropProgress = ReplayCropProgress("READING ARCHIVE"),
    val error: String? = null,
    val superseded: Boolean = false,
    // Only the owned-file coordinator sets this for process-local ready reuse.
    val readyInputs: List<String>? = null,
) {
    // A worker can finish unsuccessfully. Neither a draft model nor an error unlocks transport.
    val playableReplay: PreparedReplay?
        get() = replay.takeIf { complete && error == null && !superseded }
}

internal typealias ReplayAudioLoader = suspend (MatchArchive, List<Move>, Set<Int>) -> ReplayAudioRecovery
internal typealias ReplayCropLoader = suspend (MatchArchive, (ReplayCropProgress) -> Unit) -> List<ReplayIdentityObservation>

/** Older packages can be reviewed without changing their original timeline or media. */
private suspend fun reviewArchivedOpponentEntry(
    catalogue: HistoricalCatalogue,
    archive: MatchArchive,
    openArchive: () -> InputStream?,
    cache: ReplayReviewCache?,
): MatchArchive {
    val rows = MatchEndOpponentEntry.candidates(archive)
    if (rows.isEmpty()) return archive
    val key = cache?.key(listOf("saved-opponent-send-in-v1"))
    val cached = key?.let { cache?.read<ArchivedRealityArticle>(it) }
    if (cached != null && cached.matchId == archive.matchId) return archive.copy(articles = archive.articles + cached)

    val targets = rows.map { it.payload as ArchivedCropCaptured }.associateBy { it.artifactPath }
    val media = withContext(Dispatchers.IO) {
        val seen = hashSetOf<String>()
        val contents = mutableMapOf<String, ByteArray>()
        try {
            openArchive.openEntries(targets.keys)?.let(::ZipInputStream)?.use { zip ->
                val data = DataInputStream(zip)
                while (true) {
                    ensureActive()
                    val entry = zip.nextEntry ?: break
                    val crop = targets[entry.name] ?: continue
                    if (!seen.add(entry.name)) {
                        contents.remove(entry.name)
                        continue
                    }
                    val bytes = ByteArray(crop.byteCount.toInt())
                    try {
                        data.readFully(bytes)
                    } catch (_: EOFException) {
                        continue
                    }
                    if (data.read() == -1) contents[entry.name] = bytes
                }
            }
            contents
        } catch (_: IOException) {
            emptyMap()
        }
    }
    if (media.isEmpty()) return archive
    val reviewed = MatchEndOpponentEntry.reviewWith(catalogue, archive) { media[it.artifactPath] }
    if (key != null) reviewed.articles.drop(archive.articles.size).singleOrNull()?.let { cache?.write(key, it) }
    return reviewed
}

/** Only a pinned saved revision can be shared across review stages. */
private suspend fun withReplayArchive(
    context: Context,
    archive: MatchArchive,
    uri: Uri?,
    pinned: (() -> InputStream)?,
    prepare: suspend CoroutineScope.(() -> InputStream?) -> ReplayPreparationState,
): ReplayPreparationState = withContext(Dispatchers.Default) {
    val access = if (archive.mediaIncluded && pinned != null) {
        val cache = ReplayArchiveIndexCache(File(context.cacheDir, "replay-index"),
            "${Build.FINGERPRINT}/${context.applicationInfo.targetSdkVersion}")
        ReplayArchiveAccess(pinned, cache) { ensureActive() }
    } else null
    access.use {
        prepare(access ?: pinned ?: { uri?.let(context.contentResolver::openInputStream) })
    }
}

/** Builds both the quick scene and the reviewed scene used by the worker and the player. */
internal suspend fun prepareReplay(
    context: Context,
    archive: MatchArchive,
    uri: Uri?,
    lookup: ReplayReferenceLookup,
    onUpdate: (ReplayPreparationState) -> Unit,
    loadAudio: ReplayAudioLoader? = null,
    loadCrops: ReplayCropLoader? = null,
    openSavedRevision: (() -> InputStream)? = null,
    sharedReadings: ReplayReviewEvidence? = null,
    beforeReplacementReview: (suspend () -> Unit)? = null,
): ReplayPreparationState = withReplayArchive(context, archive, uri, openSavedRevision) { openArchive ->
    val start = android.os.SystemClock.elapsedRealtime()
    val historical = withContext(Dispatchers.IO) { HistoricalCatalogue.resolve(context, archive) }
        ?: return@withReplayArchive ReplayPreparationState(complete = true, error = HistoricalCatalogue.unavailable(archive))
    val master = historical.master
    val references = ReplayReferenceLookup.fromRepository({ historical.pokemon(it) }, { master.allPokemonNames() })
    val savedArchive = archive
    fun elapsed() = android.os.SystemClock.elapsedRealtime() - start
    // Replay-only exports intentionally have no pixels. A shared reviewed
    // projection carries its sender's findings rather than promising a re-read
    // of assets that the share did not include.
    val switchArchive = if (savedArchive.mediaIncluded && (uri != null || openSavedRevision != null)) {
        onUpdate(ReplayPreparationState(progress = ReplayCropProgress("REVIEWING SWITCH BADGES")))
        val switchReview = reviewSavedPlayerSwitchBalls(savedArchive, openArchive)
        if (switchReview.blocked) {
            return@withReplayArchive ReplayPreparationState(complete = true,
                error = "The saved switch badge check could not finish. Required images may be unavailable.")
        }
        switchReview.archive
    } else savedArchive
    val savedWithCredit = MatchEndAttackCredit.reviewWith(context, switchArchive, historical, openArchive)
    val resultReviewMs = elapsed()
    val cache = if (uri != null && savedWithCredit.mediaIncluded && loadAudio == null && loadCrops == null) {
        val installedAt = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        ReplayReviewCache.open(File(context.cacheDir, "replay-review"), installedAt, savedWithCredit, openArchive)
    } else null
    val withSavedEntry = if (uri != null && savedWithCredit.mediaIncluded && sharedReadings == null) {
        val withEntry = reviewArchivedOpponentEntry(historical, savedWithCredit, openArchive, cache)
        if (withEntry === savedWithCredit) savedWithCredit else MatchEndAttackCredit.reviewWith(context, withEntry, historical, openArchive)
    } else savedWithCredit
    val archive = if (withSavedEntry.mediaIncluded && (uri != null || openSavedRevision != null) &&
        ReplaySavedReplacementReader.hasCandidates(withSavedEntry)) {
        onUpdate(ReplayPreparationState(progress = ReplayCropProgress("CHECKING REPLACEMENT PROMPT")))
        val reviewed = try {
            withTimeoutOrNull(12_000L) {
                beforeReplacementReview?.invoke()
                ReplaySavedReplacementReader.review(withSavedEntry, openArchive)
            }
        } catch (e: MlKitException) {
            if (e.errorCode != MlKitException.UNAVAILABLE) throw e
            null
        }
        reviewed ?: if (ReplayForcedReplacementFaint.countCoversCandidateEpisodes(withSavedEntry)) {
            // The count route already settles these losses; other readers must still finish.
            withSavedEntry
        } else return@withReplayArchive ReplayPreparationState(complete = true,
            error = "The saved replacement prompt check could not finish. Try opening Replay again.")
    } else withSavedEntry
    val videoReview = withContext(Dispatchers.IO) { ReplayVideoReview.read(context.filesDir, savedArchive) }
    val frames = File(context.filesDir, "artifacts/frames/sha256")
    val reviewKey = if (openSavedRevision != null && cache != null) {
        val retainedFrames = withContext(Dispatchers.IO) { retainedEndingFramesKey(archive, frames) }
        val entryIds = archive.articles.drop(savedWithCredit.articles.size).map { it.articleId }
        cache.key(listOf("prepared-review-v32") + entryIds + retainedFrames)
    } else null
    val previous = if (sharedReadings == null) reviewKey?.let { cache?.read<CachedReplayReview>(it) } else null
    val diskReview = previous?.takeIf {
        it.catalogueSha256 == historical.digest && it.canReuse(it.needsTextRetry && replayTextStillUnavailable())
    }
    val cached = sharedReadings ?: diskReview?.evidence
    if (cached?.hasAudioReaderFailure() == true) {
        return@withReplayArchive ReplayPreparationState(complete = true, error = "A saved audio check could not finish.")
    }
    diskReview?.let { review ->
        val blocker = replayReaderBlocker(review.textDeferred, false, review.visualGaps.count)
        if (blocker != null) {
            return@withReplayArchive ReplayPreparationState(complete = true, error = blocker)
        }
    }
    if (sharedReadings == null && archive.mediaIncluded && uri == null &&
        archive.articles.any {
            (it.payload is ArchivedAudioCaptured && loadAudio == null) ||
                (it.payload is ArchivedCropCaptured && loadCrops == null)
        }) {
        return@withReplayArchive ReplayPreparationState(complete = true, error = "Saved recording media is unavailable.")
    }
    val cacheLookupMs = elapsed() - resultReviewMs
    val names = MatchReplayModel.referencedSpeciesNames(archive).toSet()
    val regionalForms = ReplayRegionalForms.read(archive) { master.allPokemon() }
    val ids = mutableMapOf<String, Int>()
    val fast = mutableMapOf<String, List<Move>>()
    val charged = mutableMapOf<String, List<Move>>()
    suspend fun resolveNames(newNames: Iterable<String>) {
        for (name in newNames) {
            ensureActive()
            references.speciesId(name)?.let { ids[name] = it }
            for (reference in listOf(name) + regionalForms?.referencesFor(name).orEmpty()) {
                fast[reference] = references.fastMoves(reference)
                charged[reference] = references.chargedMoves(reference)
            }
        }
    }
    resolveNames(names + cached?.identities.orEmpty().map { it.speciesName })
    val fastTypes = archive.articles.mapNotNull { it.payload as? ArchivedFastMoveIdentified }
        .distinctBy { it.speciesName to it.moveName }.mapNotNull { move ->
            references.fastType(move.speciesName, move.moveName)?.let { moveKey(move.moveName) to it }
        }.toMap()
    val chargedTypes = archive.articles.mapNotNull { it.payload as? ArchivedChargedMoveEnergySpent }
        .distinctBy { it.speciesName to it.moveName }.mapNotNull { move ->
            references.chargedType(move.speciesName, move.moveName)?.let { moveKey(move.moveName) to it }
        }.toMap()
    fun build(evidence: ReplayReviewEvidence): PreparedReplay {
        ensureActive()
        val reviewed = MatchEndConcession.resolve(archive, evidence.endingReview.darkCropIds)
        val contradicted = MatchEndConcession.saved(reviewed)?.let { decision ->
            val ending = decision.firstLivingHpAtNanos..decision.resultAtNanos
            val departureCrops = evidence.retainedSliverEvidence.visualDepartures.mapTo(hashSetOf()) { it.cropArticleId }
            (evidence.audio.cries + evidence.audio.terminalWholeCries).any { it.estimatedOnsetNanos in ending } ||
                reviewed.articles.any { it.monotonicTimeNanos in ending && it.articleId in departureCrops }
        } ?: false
        val fastMoves = fast.toMap()
        val chargedMoves = charged.toMap()
        val preparationModel = MatchReplayModel(reviewed, ids.toMap(), evidence.identities, fastTypes,
            fastMoves, chargedTypes, chargedMoves, evidence.audio, evidence.impact, evidence.fastFinish,
            evidence.retainedSliverEvidence, evidence.endingReview.announcements, evidence.endingReview.darkCropIds,
            shieldPanelReadings = evidence.endingReview.shieldPanels, shieldImpactReadings = evidence.endingReview.shieldImpacts,
            videoReview = videoReview, likelyConcessionContradicted = contradicted,
            recoveredChargeBanners = evidence.endingReview.recoveredChargeBanners,
            shieldCountReviews = evidence.endingReview.shieldCountReviews,
            earlyShieldedCharges = evidence.endingReview.earlyShieldedCharges, regionalForms = regionalForms)
        val model = MatchReplayModel(preparationModel.preparePlayback())
        model.eventMarkers
        model.attackSoundEvents
        model.matchEndNanos?.let(model::sceneAt)
        return PreparedReplay(reviewed, model, evidence.identities, fastMoves, chargedMoves, evidence, historical)
    }
    Log.i("REPLAY_PREPARE", "${archive.matchId}: startup resultReview=${resultReviewMs}ms cacheLookup=${cacheLookupMs}ms " +
        "indexReused=${(openArchive as? ReplayArchiveAccess)?.reusedIndex == true} " +
        "referenceLookup=${elapsed() - resultReviewMs - cacheLookupMs}ms reviewCache=${if (cached != null) "hit" else if (reviewKey == null) "unavailable" else "miss"}")
    if (cached != null) {
        val state = ReplayPreparationState(build(cached), complete = true)
        val source = if (sharedReadings != null) "Shared review" else "Disk cache"
        Log.i("REPLAY_PREPARE", "$source ready for ${archive.matchId} in ${elapsed()} ms; unavailable saved visual crops=${diskReview?.visualGaps?.count ?: 0}")
        return@withReplayArchive state
    }
    if ((uri == null || !archive.mediaIncluded) && loadAudio == null && loadCrops == null) {
        return@withReplayArchive ReplayPreparationState(build(ReplayReviewEvidence()), complete = true)
    }

    var retryRequired = false
    var textDeferred = false
    val unavailableAnnouncements = linkedSetOf<String>()
    val unavailableSpecies = linkedSetOf<String>()
    var cropError: String? = null
    var lastStage: String? = null
    val progress = { value: ReplayCropProgress ->
        if (lastStage != value.stage) {
            lastStage = value.stage
            Log.i("REPLAY_PREPARE", "${archive.matchId}: ${value.stage} at ${android.os.SystemClock.elapsedRealtime() - start} ms")
        }
        onUpdate(ReplayPreparationState(progress = value))
    }
    progress(ReplayCropProgress("CHECKING SAVED ANNOUNCEMENTS"))
    val endingReview = try {
        if (uri != null && archive.mediaIncluded)
            ReplayEndingAnnouncements.read(archive, openArchive, onIncomplete = { retryRequired = true },
                onTextUnavailable = { error ->
                    if (error.errorCode == MlKitException.UNAVAILABLE) textDeferred = true
                    else retryRequired = true
                }, onUnavailableCrop = { unavailableAnnouncements += it },
                recoveredChargeCandidates = ReplayRecoveredChargeBannerReader.candidates(archive) { name, move ->
                    charged.any { (species, pool) -> moveKey(species) == moveKey(name) &&
                        pool.any { moveKey(it.name) == moveKey(move) } }
                })
        else ReplayEndingReview()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        retryRequired = true
        Log.w("REPLAY_PHASE_TEXT", "Retained announcement check unavailable", error)
        ReplayEndingReview()
    }
    // Keep the previous entrance-audio inputs, but never publish these internal models.
    val originalView = MatchReplayModel(archive, ids.toMap(), fastMoveTypesByName = fastTypes,
        fastMovesBySpeciesName = fast.toMap(), chargedMoveTypesByName = chargedTypes, chargedMovesBySpeciesName = charged.toMap(),
        regionalForms = regionalForms)
    val entranceView = if (
        (endingReview.announcements.isNotEmpty() || endingReview.darkCropIds.isNotEmpty() ||
            endingReview.shieldImpacts.isNotEmpty() || endingReview.recoveredChargeBanners.isNotEmpty() ||
            endingReview.shieldCountReviews.isNotEmpty() || endingReview.earlyShieldedCharges.isNotEmpty()) &&
        !originalView.hasPlayableSavedFinish(savedArchive)
    ) {
        MatchReplayModel(archive, ids.toMap(), fastMoveTypesByName = fastTypes, fastMovesBySpeciesName = fast.toMap(),
            chargedMoveTypesByName = chargedTypes, chargedMovesBySpeciesName = charged.toMap(),
            recoveredEndingAnnouncements = endingReview.announcements, endingDarkCropIds = endingReview.darkCropIds,
            shieldPanelReadings = endingReview.shieldPanels, shieldImpactReadings = endingReview.shieldImpacts,
            recoveredChargeBanners = endingReview.recoveredChargeBanners, shieldCountReviews = endingReview.shieldCountReviews,
            earlyShieldedCharges = endingReview.earlyShieldedCharges, regionalForms = regionalForms)
    } else originalView
    progress(ReplayCropProgress("CHECKING SAVED SPECIES CROPS"))
    val crops = try {
        loadCrops?.invoke(archive, progress) ?: if (uri != null) ArchivedSpeciesCropRecognizer.recognize(
            archive, openArchive, references.speciesNames(), references.speciesId, progress, cache,
            onIncomplete = { retryRequired = true },
            onUnavailableCrop = { unavailableSpecies += it },
            onOcrUnavailable = { textDeferred = true },
        ) else emptyList()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        retryRequired = true
        cropError = "Crop verification failed: ${error.message}"
        emptyList()
    }
    progress(ReplayCropProgress("CHECKING SAVED HP"))
    resolveNames(crops.map { it.speciesName }.distinct() - names)
    val retainedHp = try {
        if (uri != null) ReplayRetainedSliverReader.read(archive, openArchive,
            onReadFailure = { retryRequired = true }) else ReplayRetainedSliverEvidence()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: java.io.IOException) {
        retryRequired = true
        Log.w("REPLAY_HP", "Retained HP crop unavailable", error)
        ReplayRetainedSliverEvidence()
    }
    val slivers = if (retainedHp.profiles.isEmpty() && retainedHp.departures.isEmpty()) emptyList() else
        ReplaySliverExchange.changesOnBothSides(
        archive.articles.filter { it.matchId == archive.matchId }, retained = retainedHp,
    ).filter { change -> change.departure != null || retainedHp.profiles.any { it.cropArticleId == change.damage.articleId } }
    val audioView = if (crops.isEmpty() || (slivers.isEmpty() && regionalForms == null)) entranceView else
        MatchReplayModel(archive, ids, crops, recoveredEndingAnnouncements = endingReview.announcements, shieldPanelReadings = endingReview.shieldPanels,
            endingDarkCropIds = endingReview.darkCropIds, shieldImpactReadings = endingReview.shieldImpacts,
            recoveredChargeBanners = endingReview.recoveredChargeBanners, shieldCountReviews = endingReview.shieldCountReviews,
            earlyShieldedCharges = endingReview.earlyShieldedCharges, regionalForms = regionalForms)
    fun opponentFormAt(at: Long, dex: Int): String? = audioView.combatantFor("OPPONENT", at)
        ?.takeIf { it.speciesId == dex }?.regionalForm?.referenceName
    val fastSearches = slivers.mapNotNull { change ->
        val scene = audioView.sceneAt(change.at)
        val player = fast[scene.player?.referenceName].orEmpty()
        val opponent = fast[scene.opponent?.referenceName].orEmpty()
        if (player.isEmpty() || opponent.isEmpty()) null
        else change.at to (player + opponent).mapTo(mutableSetOf()) { it.name }
    }.groupBy({ it.first }, { it.second }).mapValues { (_, pools) -> pools.flatten().toSet() }
    val readAsset: (String) -> ByteArray = { path -> context.assets.open(path).use { it.readBytes() } }
    progress(ReplayCropProgress("CHECKING ENDING AUDIO"))
    val audio = try {
        val participants = MatchReplayModel.audioParticipantNames(archive, crops)
        val (players, opponents) = audioView.combatantAppearancesForSprites()
        val references = (players + opponents).groupBy({ it.speciesName }, { it.referenceName })
        val moves = participants.flatMap { references[it] ?: listOf(it) }.distinct()
            .flatMap { fast[it].orEmpty() + charged[it].orEmpty() }.distinct()
        val speciesIds = participants.mapNotNull(ids::get).toSet()
        val blockIds = endingReview.announcements.mapNotNull { it.blockedCropId }.toSet()
        val blocks = archive.articles.filter { it.articleId in blockIds }.mapNotNull { it.monotonicTimeNanos }.toSet()
        loadAudio?.invoke(archive, moves, speciesIds) ?: if (uri != null) ArchivedEndingAudioRecognizer.recognize(
            archive, moves, speciesIds, openArchive, null, null, readAsset, cache, fastSearches, blocks, entranceView.entranceWindows,
        ) else ReplayAudioRecovery()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        retryRequired = true
        ReplayAudioRecovery(unavailableArtifacts = listOf("Audio recovery failed: ${error.message}"))
    }
    progress(ReplayCropProgress("CHECKING FINISHING HIT"))
    val impact = try {
        uri?.let {
            ReplayImpactFinish.read(archive, frames,
                (fast.keys + charged.keys).associateWith { fast[it].orEmpty() + charged[it].orEmpty() },
                audio, openArchive, readAsset, cache, ::opponentFormAt)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        retryRequired = true
        Log.w("REPLAY_IMPACT", "Retained impact frame unavailable", error)
        null
    }
    progress(ReplayCropProgress("CHECKING FAST MOVE FINISH"))
    val fastFinish = try {
        uri?.let { ReplayLastOpponentFastFinish.read(archive, master, openArchive, readAsset, cache, ::opponentFormAt) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        retryRequired = true
        Log.w("REPLAY_FAST", "Ending evidence unavailable", error)
        null
    }
    val gaps = ReplayReviewVisualGaps(unavailableAnnouncements.toList(), unavailableSpecies.toList())
    val evidence = ReplayReviewEvidence(crops, audio, impact, fastFinish, retainedHp, endingReview)
    val audioFailed = evidence.hasAudioReaderFailure()
    val blocker = cropError ?: replayReaderBlocker(textDeferred, retryRequired || audioFailed, gaps.count)
    if (reviewKey != null) cache?.writePreparedReview(reviewKey, CachedReplayReview(evidence, gaps, textDeferred, historical.digest),
        retryRequired || audioFailed)
    if (blocker != null) {
        Log.i("REPLAY_PREPARE", "Review blocked for ${archive.matchId}: $blocker")
        return@withReplayArchive ReplayPreparationState(complete = true, error = blocker)
    }
    progress(ReplayCropProgress("BUILDING REVIEWED REPLAY"))
    val finalReplay = build(evidence)
    Log.i("REPLAY_PREPARE", "Review ready for ${archive.matchId} in ${elapsed()} ms")
    ReplayPreparationState(finalReplay, complete = true)
}

private fun ReplayReviewEvidence.hasAudioReaderFailure(): Boolean =
    listOfNotNull(audio, impact?.sounds, fastFinish?.audio).any { it.hasReaderFailure }

/** Exhausting available evidence without a finding is OK. An unfinished check is not. */
internal fun replayReaderBlocker(textDeferred: Boolean, readerFailed: Boolean, missingCrops: Int): String? = when {
    readerFailed -> "A saved evidence check could not finish."
    textDeferred -> "Saved text reader unavailable. Try again when it’s ready."
    missingCrops > 0 -> "Required saved images are unavailable."
    else -> null
}

/** Only reuse deferred text while a fresh backend probe returns the same unavailable status. */
private suspend fun replayTextStillUnavailable(): Boolean = withTimeoutOrNull(1_500L) {
    try {
        SharedLatinTextRecognizer.warmUp()
        false
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: MlKitException) {
        error.errorCode == MlKitException.UNAVAILABLE
    } catch (_: Exception) {
        false
    }
} ?: false

/** Some older recordings use local retained full frames in addition to the ZIP. */
private fun retainedEndingFramesKey(archive: MatchArchive, directory: File): List<String> {
    val end = archive.articles.filter { it.matchId == archive.matchId && it.payload is ArchivedMatchEnded }
        .minByOrNull { it.monotonicTimeNanos ?: Long.MAX_VALUE } ?: return emptyList()
    if ((end.payload as ArchivedMatchEnded).result != "WIN") return emptyList()
    val endNanos = end.monotonicTimeNanos ?: return emptyList()
    val times = archive.articles.filter { article ->
        val at = article.monotonicTimeNanos ?: return@filter false
        article.matchId == archive.matchId && at in (endNanos - 26_000_000_000L)..endNanos &&
            (article.payload is ArchivedCompleteHpBarObserved ||
                (article.payload as? ArchivedCropCaptured)?.cropName == "AnnouncementCrop")
    }.map { it.perceivedAt }.distinct()
    if (times.isEmpty()) return emptyList()
    return directory.listFiles { file ->
        file.extension == "png" && file.nameWithoutExtension.length == 64 &&
            times.any { abs(file.lastModified() - it) <= 8_000 }
    }.orEmpty().map { "${it.name}|${it.lastModified()}|${it.length()}" }.sorted()
}
