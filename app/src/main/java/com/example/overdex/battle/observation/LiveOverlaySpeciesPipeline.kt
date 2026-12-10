package com.example.overdex.battle.observation

import android.util.Log
import com.example.overdex.battle.artifact.FileCropArtifactStore
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.custody.SpeciesCheckMeasured
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.data.BattleCalibration
import com.example.overdex.data.observation.SpeciesNameRecognizer
import com.example.overdex.data.observation.OcrField
import com.example.overdex.data.observation.OcrHeightProfile
import com.example.overdex.data.observation.OcrSourceContext
import com.example.overdex.model.observation.ObservationInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** A durable species crop with its stable Timeline article ID. */
internal data class PreservedSpeciesCrop(
    val crop: CropCaptured,
    val bitmap: android.graphics.Bitmap,
    val cropEvidenceId: String,
    val speciesCheckWindowId: Long,
    val capturedAtWallTimeMillis: Long,
    val capturedAtMonotonicTimeNanos: Long,
    val cropWorkerStartedAtNanos: Long,
    val pngPreservedAtNanos: Long,
    val readyForOcrAtNanos: Long,
    val fromAcceptedCustody: Boolean,
    val custodySubmitStartedAtNanos: Long,
    val custodySubmitReturnedAtNanos: Long,
    val publicationTiming: SpeciesCropPublicationTiming?,
)

/** A private bitmap copy made immediately while the published live frame is current. */
private data class LiveSpeciesCrop(
    val resolved: ResolvedBattleCrop,
    val overlayBounds: com.example.overdex.model.observation.OcrBox?,
    val speciesCheckWindowId: Long,
    val nativeBadgePresent: Boolean?,
    val capturedAtWallTimeMillis: Long,
    val capturedAtMonotonicTimeNanos: Long
)

/**
 * Low-latency evidence lane modeled on StartOvermon's successful badge OCR.
 *
 * This lane owns active-badge OCR. It runs padded, thresholded and raw ML Kit
 * treatments over the already-preserved crop, then submits the first
 * catalogue-supported result to Custody immediately. Live presentation and
 * replay therefore consume the same immutable species testimony; later
 * testimony can confirm or refute it.
 */
internal class LiveOverlaySpeciesPipeline(
    private val input: ObservationInput,
    private val calibration: BattleCalibration,
    private val artifactStore: FileCropArtifactStore,
    private val side: ActivePokemonSide,
    private val captureAllowed: () -> Boolean,
    override val observerId: ObserverId,
    override val name: String,
    private val battleContextEstablished: () -> Boolean = { true },
) : Observer {
    override val managesAvailability: Boolean = true

    // A verification needs the first readable badge. Reserve one crop across PNG
    // preservation and OCR so subsequent frames cannot evict it while OCR waits.
    private val reservedAt = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE)
    private fun releaseReservation(at: Long) { reservedAt.compareAndSet(at, Long.MIN_VALUE) }

    private val crops = Channel<PreservedSpeciesCrop>(
        capacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
        onUndeliveredElement = { sample -> releaseReservation(sample.capturedAtMonotonicTimeNanos); sample.bitmap.recycle() },
    )
    private val liveCrops = Channel<LiveSpeciesCrop>(
        capacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
        onUndeliveredElement = { sample -> releaseReservation(sample.capturedAtMonotonicTimeNanos); sample.resolved.bitmap.recycle() }
    )
    private var scope: CoroutineScope? = null
    private var activeMatch: Match? = null
    @Volatile private var lastSubmittedSpecies: String? = null
    private var lastRawReadings: List<String> = emptyList()
    private var lastSampledAtNanos = 0L
    private var captureOperating: Boolean? = null

    override fun start(match: Match) {
        if (scope != null) return
        activeMatch = match
        lastSubmittedSpecies = null
        lastRawReadings = emptyList()
        lastSampledAtNanos = 0L
        reservedAt.set(Long.MIN_VALUE)
        captureOperating = null
        val sourceId = SourceId(observerId.id)
        val rawSourceId = SourceId("${observerId.id}_OCR")
        val cropContract = when (side) {
            ActivePokemonSide.PLAYER -> BattleWitnessContracts.playerActiveSpeciesTextCapture
            ActivePokemonSide.OPPONENT -> BattleWitnessContracts.opponentActiveSpeciesTextCapture
        }
        val cropSourceId = SourceId(cropContract.witnessId)
        val heightProfile = OcrHeightProfile(OcrField.SPECIES)
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { pipelineScope ->
            pipelineScope.launch {
                match.articles.collect { article ->
                    val check = article.payload as? SpeciesCheckMeasured ?: return@collect
                    if (check.side == side && check.status == "OPENED") {
                        // Permit the same species to produce a new identity article
                        // after it leaves and later returns to this side.
                        if (check.reason in setOf("ENTRY", "SWITCH", "FAINT", "CRY", "MATCH_START")) {
                            lastSubmittedSpecies = null
                        }
                    }
                }
            }
            // Copy the measured strip before PNG or OCR work. Identity must not
            // wait behind larger forensic captures. The one-item queue keeps the
            // freshest strip while the prior sample is being preserved.
            pipelineScope.launch(Dispatchers.Default) {
                input.supplyFrames { frame ->
                    val calibratedRegion = cropContract.crop.region.regionIn(calibration)
                    val allowed = captureAllowed()
                    val verification = match.speciesChecks.needsNativeBadge(side)
                    if (reservedAt.get() != Long.MIN_VALUE) return@supplyFrames
                    if (!verification && allowed && lastSampledAtNanos > 0L &&
                        frame.capturedAtMonotonicTimeNanos - lastSampledAtNanos <
                        SpeciesCheckCoordinator.SAMPLE_INTERVAL_NANOS
                    ) return@supplyFrames
                    if (allowed) lastSampledAtNanos = frame.capturedAtMonotonicTimeNanos
                    // Menu scenery should not occupy the urgent OCR lane. Keep
                    // a cheap native-badge probe so the first pre-GO name can
                    // still wake its own reader when VS/entry OCR was missed.
                    // This only admits pixels; it establishes no battle event.
                    val battleAttention = allowed && (battleContextEstablished() ||
                        match.speciesChecks.hasBattleCue(side) || run {
                            val badgeId = if (side == ActivePokemonSide.PLAYER)
                                BattleRegionId.PLAYER_TEAM_INFO else BattleRegionId.OPPONENT_TEAM_INFO
                            val badge = TeamBadgeCropLocator.locate(badgeId, calibration, frame)
                            TeamBadgeCropLocator.nativeBadgePresent(frame, badge)
                        })
                    // Unresolved identities retain recovery. Once resolved, a
                    // fresh battle cue must reopen a bounded reading assignment.
                    val scheduled = battleAttention && match.speciesChecks.captureEnabled(side)
                    // A system-inset change can leave the saved strip inside our
                    // HUD while the native name is clear just above it. Recover
                    // the actual row first, excluding every presentation window.
                    val searchRegion = if (scheduled) SpeciesBadgeTextLocator.locate(
                        frame.bitmap, calibratedRegion,
                        listOfNotNull(frame.overlayRegion, frame.retainedBadgeRegion),
                        statusBarBottomPx = frame.statusBarBottomPx,
                    ) else calibratedRegion
                    val enabled = scheduled && SpeciesCaptureVisibility.canRead(searchRegion, frame.overlayRegion) &&
                        frame.canObserve(searchRegion)
                    if (captureOperating != enabled) {
                        match.custody.submitAvailability(
                            cropSourceId,
                            enabled,
                            frame.capturedAtWallTimeMillis
                        )
                        captureOperating = enabled
                    }
                    if (!enabled) return@supplyFrames
                    val window = match.speciesChecks.windowFor(
                        side,
                        frame.capturedAtMonotonicTimeNanos
                    ) ?: return@supplyFrames
                    // Locate the name's ink before spending an OCR pass on an
                    // empty row. This temporary geometry never rewrites calibration.
                    // Do not add a blind row offset after locating it: a failed
                    // pre-battle read otherwise walks a correct strip into the
                    // status bar and keeps displacing subsequent valid names.
                    val nativeBadge = if (match.battleHasStartedAt(frame.capturedAtMonotonicTimeNanos))
                        TeamBadgeCropLocator.nativeBadgeAtName(frame, side, calibration, searchRegion) else null
                    if (verification && nativeBadge != true) return@supplyFrames
                    val resolved = BattleCropResolver.resolve(
                        cropName = cropContract.crop.cropName,
                        region = searchRegion,
                        frame = frame,
                        minimumSize = cropContract.crop.minimumSize,
                        area = cropContract.crop.areaInRegion,
                    )
                        ?: return@supplyFrames
                    if (verification) {
                        reservedAt.set(frame.capturedAtMonotonicTimeNanos)
                        if (side == ActivePokemonSide.PLAYER && nativeBadge == true) {
                            // A visible badge under verification is acquisition attention only.
                            // Hold its neighbor pixels now, before the name enters OCR.
                            match.playerSwitchBadgeLookback?.buffer?.reserve(
                                match.observationAttemptStartedAtNanos, frame.capturedAtMonotonicTimeNanos
                            )
                        }
                    }
                    val queued = liveCrops.trySend(
                        LiveSpeciesCrop(
                            resolved,
                            resolved.provenance.overlayBounds(frame.overlayRegion),
                            window.id,
                            nativeBadge,
                            frame.capturedAtWallTimeMillis,
                            frame.capturedAtMonotonicTimeNanos
                        )
                    )
                    if (queued.isFailure) {
                        releaseReservation(frame.capturedAtMonotonicTimeNanos)
                        resolved.bitmap.recycle()
                    }
                }
            }
            pipelineScope.launch {
                for (sample in liveCrops) {
                    val cropWorkerStartedAtNanos = System.nanoTime()
                    var handedToOcr = false
                    try {
                        val artifact = artifactStore.preservePng(sample.resolved.bitmap)
                            ?: continue
                        val pngPreservedAtNanos = System.nanoTime()
                        val crop = CropCaptured(artifact, sample.resolved.provenance, sample.overlayBounds, sample.nativeBadgePresent)
                        val custodySubmitStartedAtNanos = System.nanoTime()
                        val accepted = match.custody.submitTestimony(
                            sourceId = cropSourceId,
                            payload = crop,
                            timestamp = sample.capturedAtWallTimeMillis,
                            confidence = null,
                            evidenceReferences = emptyList(),
                            monotonicTimeNanos = sample.capturedAtMonotonicTimeNanos
                        )
                        val custodySubmitReturnedAtNanos = System.nanoTime()
                        // The accepted native name crop already has its immutable ID.
                        // Its read can protect the handoff while the serial ledger catches up.
                        val fromAcceptedCustody = sample.nativeBadgePresent == true && match.liveFaintEvidenceEnabled()
                        val cropArticle = if (fromAcceptedCustody)
                            match.acceptedLiveEvidenceArticle(accepted) else match.awaitRawArticlePublished(accepted.sequenceNumber)
                        val readyForOcrAtNanos = System.nanoTime()
                        handedToOcr = crops.trySend(
                            PreservedSpeciesCrop(
                                crop = crop,
                                bitmap = sample.resolved.bitmap,
                                cropEvidenceId = cropArticle.id.value,
                                speciesCheckWindowId = sample.speciesCheckWindowId,
                                capturedAtWallTimeMillis = sample.capturedAtWallTimeMillis,
                                capturedAtMonotonicTimeNanos = sample.capturedAtMonotonicTimeNanos,
                                cropWorkerStartedAtNanos = cropWorkerStartedAtNanos,
                                pngPreservedAtNanos = pngPreservedAtNanos,
                                readyForOcrAtNanos = readyForOcrAtNanos,
                                fromAcceptedCustody = fromAcceptedCustody,
                                custodySubmitStartedAtNanos = custodySubmitStartedAtNanos,
                                custodySubmitReturnedAtNanos = custodySubmitReturnedAtNanos,
                                publicationTiming = if (fromAcceptedCustody) null else match.speciesCropPublicationTiming(accepted.sequenceNumber),
                            )
                        ).isSuccess
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.e(
                            "FAST_OVERLAY_SPECIES",
                            "Priority crop preservation failed side=$side",
                            error
                        )
                    } finally {
                        if (!handedToOcr) {
                            releaseReservation(sample.capturedAtMonotonicTimeNanos)
                            sample.resolved.bitmap.recycle()
                        }
                    }
                }
            }
            pipelineScope.launch {
                match.custody.submitAvailability(sourceId, true, System.currentTimeMillis())
                // Deploying Droidball normally precedes the first battle badge.
                // Initialize the reader during that time instead of on the first name.
                try { SpeciesNameRecognizer.warmUp() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { Log.w("FAST_OVERLAY_SPECIES", "OCR warm-up failed; will retry on a crop", error) }
                val knownNames = match.pokemonKnowledge.getAllSpeciesNames()
                val canonicalNames = knownNames.mapTo(hashSetOf()) { it.lowercase() }
                for (firstWaitingCrop in crops) {
                    var sample = firstWaitingCrop
                    // Acceptance and publication resolve the same candidate. Keep
                    // that work within this crop rather than scanning the full
                    // catalogue again after publishing its raw OCR testimony.
                    val readingResolver = FastOverlaySpeciesReadingResolver { text ->
                        val nickname = if (side == ActivePokemonSide.PLAYER && sample.crop.nativeTeamBadgePresent == true &&
                            text.trim().lowercase() !in canonicalNames) match.playerNicknameReading(text, sample.capturedAtMonotonicTimeNanos) else null
                        nickname ?: FastOverlaySpeciesResolver.resolveDetailed(text, knownNames)?.takeIf {
                            (it.basis.startsWith("EXACT_CATALOGUE_TEXT") || sample.crop.nativeTeamBadgePresent == true) &&
                                match.rosterAllowsBadgeReading(side, it.speciesName, it.basis)
                        }
                    }
                    val queuedAt = System.nanoTime()
                    var admittedAt = queuedAt
                    var nativeReadNanos = 0L
                    var passes = 0
                    var replacedCrops = 0
                    val readings = try {
                        SpeciesNameRecognizer.withReadingTurn {
                            admittedAt = System.nanoTime()
                            // Choose pixels after admission, not before waiting
                            // behind another reader. Preserve all raw crop articles;
                            // only the obsolete pending OCR work is superseded.
                            while (true) {
                                val newer = crops.tryReceive().getOrNull() ?: break
                                sample.bitmap.recycle()
                                sample = newer
                                replacedCrops++
                            }
                            if (!captureAllowed() ||
                                sample.capturedAtMonotonicTimeNanos < match.observationAttemptStartedAtNanos ||
                                !match.speciesChecks.needsReading(side, sample.speciesCheckWindowId,
                                    sample.capturedAtMonotonicTimeNanos)) return@withReadingTurn null
                            val context = OcrSourceContext(sample.crop.cropProvenance.sourceWidth, sample.crop.overlayBounds)
                            sample.bitmap.withOcrPixels(sample.crop.cropProvenance.statusBarRows, sample.crop.overlayBounds) { pixels ->
                                recognizeCandidates(pixels, context, heightProfile) { rawText ->
                                    readingResolver.resolve(rawText) != null
                                }
                            }.also {
                                nativeReadNanos = this.nativeReadNanos
                                passes = readCount
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.w("FAST_OVERLAY_SPECIES", "OCR failed side=$side", error)
                        continue
                    } finally {
                        releaseReservation(sample.capturedAtMonotonicTimeNanos)
                        sample.bitmap.recycle()
                    }
                    readings ?: continue
                    val completedAt = System.nanoTime()
                    val sourceContext = OcrSourceContext(sample.crop.cropProvenance.sourceWidth, sample.crop.overlayBounds)
                    // Record where time was spent. These are diagnostics, not
                    // additional species votes or a replacement source timestamp.
                    // Upstream timings follow the selected crop, including after replacement.
                    // queueMs belongs to the OCR request, not necessarily that crop.
                    val publicationFields = sample.publicationTiming?.fields(
                        sample.custodySubmitReturnedAtNanos, sample.readyForOcrAtNanos,
                    ) ?: if (sample.fromAcceptedCustody) "speciesCropReadyAt=accepted_custody" else "speciesCropPublicationTiming=missing"
                    val readyMillis = (sample.readyForOcrAtNanos - sample.pngPreservedAtNanos) / 1_000_000
                    val readyField = if (sample.fromAcceptedCustody) "pngToAcceptedCropMs=$readyMillis" else "pngToRawPublicationAckMs=$readyMillis"
                    match.custody.submitTestimony(
                        sourceId = SourceId("${observerId.id}_LATENCY"),
                        payload = RawTestimony("side=$side queueMs=${(admittedAt - queuedAt) / 1_000_000} " +
                            "captureToAdmissionMs=${(admittedAt - sample.capturedAtMonotonicTimeNanos) / 1_000_000} " +
                            "nativeReadMs=${nativeReadNanos / 1_000_000} processingMs=${(completedAt - admittedAt) / 1_000_000} " +
                            "totalMs=${(completedAt - sample.capturedAtMonotonicTimeNanos) / 1_000_000} " +
                            "passes=$passes replacedCrops=$replacedCrops " +
                            "captureToCropWorkerMs=${(sample.cropWorkerStartedAtNanos - sample.capturedAtMonotonicTimeNanos) / 1_000_000} " +
                            "pngPreservationMs=${(sample.pngPreservedAtNanos - sample.cropWorkerStartedAtNanos) / 1_000_000} " +
                            "$readyField " +
                            "custodySubmitMs=${(sample.custodySubmitReturnedAtNanos - sample.custodySubmitStartedAtNanos) / 1_000_000} " +
                            publicationFields),
                        timestamp = sample.capturedAtWallTimeMillis,
                        confidence = null,
                        evidenceReferences = listOf(sample.cropEvidenceId),
                        monotonicTimeNanos = sample.capturedAtMonotonicTimeNanos,
                    )

                    // Keep one empty-read diagnostic per measured position. Compact
                    // archives otherwise discard every failed strip, making a bad
                    // calibration indistinguishable from a capture lane that never ran.
                    val readingSignature = listOf("crop=${sample.crop.cropProvenance}", "nativeBadge=${sample.crop.nativeTeamBadgePresent}") +
                        readings.map { "${it.treatment}:${it.evidence?.rawText}:${it.text}" }
                    if (readingSignature != lastRawReadings) {
                        lastRawReadings = readingSignature
                        val reportedReadings = readings.ifEmpty {
                            listOf(SpeciesNameRecognizer.Candidate("", "EMPTY"))
                        }
                        reportedReadings.forEach { reading ->
                            match.custody.submitTestimony(
                                sourceId = SourceId("${rawSourceId.id}_${reading.treatment}"),
                                payload = RawTestimony(reading.evidence?.rawText ?: reading.text, reading.evidence),
                                timestamp = sample.capturedAtWallTimeMillis,
                                confidence = null,
                                evidenceReferences = listOf(sample.cropEvidenceId),
                                monotonicTimeNanos = sample.capturedAtMonotonicTimeNanos
                            )
                        }
                        Log.d(
                            "FAST_OVERLAY_SPECIES",
                            "read side=$side values=${readingSignature.joinToString()}"
                        )
                    }

                    // A pre-GO crop can finish OCR during battle. Its pixels and raw
                    // reading remain archived at capture time, but cannot identify a combatant.
                    if (!match.battleHasStartedAt(sample.capturedAtMonotonicTimeNanos)) continue
                    val resolvedReading = readings.firstNotNullOfOrNull { reading ->
                        readingResolver.resolve(reading.text)
                            ?.let { resolution -> reading to resolution }
                    }
                    if (resolvedReading == null) continue
                    val (reading, resolution) = resolvedReading
                    val trustedPlayerName = resolution.basis.startsWith("EXACT_CATALOGUE_TEXT") ||
                        resolution.basis == "CONFIRMED_CARD_NICKNAME"
                    reading.evidence?.let { evidence ->
                        heightProfile.learn(evidence, sourceContext,
                            knownNames.any { it.equals(reading.text.trim(), ignoreCase = true) })
                    }
                    if (!match.speciesChecks.needsNativeBadge(side) && resolution.speciesName.equals(lastSubmittedSpecies, ignoreCase = true)) {
                        // A recovery read that confirms the current combatant still
                        // completes its window. Leaving it open made OCR chase the
                        // unchanged badge until expiry and delayed later switches.
                        match.speciesChecks.acceptImmediate(
                            side = side,
                            windowId = sample.speciesCheckWindowId,
                            species = resolution.speciesName,
                            cropId = sample.cropEvidenceId,
                            capturedAtMonotonicTimeNanos = sample.capturedAtMonotonicTimeNanos,
                            nativeBadge = sample.crop.nativeTeamBadgePresent == true,
                            trustedPlayerName = trustedPlayerName,
                        )
                        continue
                    }
                    val species = match.pokemonKnowledge.getPokemonByName(resolution.speciesName) ?: continue
                    val evidenceReferences = match.speciesChecks.acceptImmediate(
                        side = side,
                        windowId = sample.speciesCheckWindowId,
                        species = species.name,
                        cropId = sample.cropEvidenceId,
                        capturedAtMonotonicTimeNanos = sample.capturedAtMonotonicTimeNanos,
                        nativeBadge = sample.crop.nativeTeamBadgePresent == true,
                        trustedPlayerName = trustedPlayerName,
                    ) ?: continue
                    lastSubmittedSpecies = species.name
                    val speciesReceipt = match.custody.submitTestimony(
                        sourceId = sourceId,
                        payload = ActivePokemonSpeciesWitnessed(side, species.name, species.id,
                            ocrText = reading.text, ocrMatchBasis = resolution.basis),
                        timestamp = sample.capturedAtWallTimeMillis,
                        confidence = resolution.confidence,
                        evidenceReferences = evidenceReferences + listOfNotNull(resolution.configurationArticleId),
                        monotonicTimeNanos = sample.capturedAtMonotonicTimeNanos
                    )
                    if (sample.crop.nativeTeamBadgePresent == true && match.liveFaintEvidenceEnabled())
                        match.previewLiveFaintEvidence(match.acceptedLiveEvidenceArticle(speciesReceipt))
                    Log.i(
                        "FAST_OVERLAY_SPECIES",
                        "submitted side=$side species=${species.name} basis=${resolution.basis} " +
                        "confidence=${resolution.confidence} treatment=${reading.treatment} " +
                            "raw=${reading.text.replace("\n", "|")}"
                    )
                }
            }
        }
    }

    override fun stop() {
        scope?.let {
            // The availability record is accepted synchronously before cancellation.
            activeMatch?.custody?.submitAvailability(SourceId(observerId.id), false, System.currentTimeMillis())
            val cropWitnessId = when (side) {
                ActivePokemonSide.PLAYER -> BattleWitnessContracts.playerActiveSpeciesTextCapture.witnessId
                ActivePokemonSide.OPPONENT -> BattleWitnessContracts.opponentActiveSpeciesTextCapture.witnessId
            }
            if (captureOperating == true) {
                activeMatch?.custody?.submitAvailability(
                    SourceId(cropWitnessId),
                    false,
                    System.currentTimeMillis()
                )
            }
        }
        activeMatch = null
        captureOperating = false
        scope?.cancel("Live overlay species pipeline stopped")
        scope = null
    }

    companion object {
        fun player(
            input: ObservationInput,
            calibration: BattleCalibration,
            artifactStore: FileCropArtifactStore,
            battleContextEstablished: () -> Boolean = { true },
            captureAllowed: () -> Boolean
        ) = LiveOverlaySpeciesPipeline(
            input,
            calibration,
            artifactStore,
            ActivePokemonSide.PLAYER,
            captureAllowed,
            ObserverId("PLAYER_SPECIES_OVERLAY_PIPELINE", ObservationSource.SCREEN_CAPTURE),
            "Player Species Overlay Pipeline",
            battleContextEstablished,
        )

        fun opponent(
            input: ObservationInput,
            calibration: BattleCalibration,
            artifactStore: FileCropArtifactStore,
            battleContextEstablished: () -> Boolean = { true },
            captureAllowed: () -> Boolean
        ) = LiveOverlaySpeciesPipeline(
            input,
            calibration,
            artifactStore,
            ActivePokemonSide.OPPONENT,
            captureAllowed,
            ObserverId("OPPONENT_SPECIES_OVERLAY_PIPELINE", ObservationSource.SCREEN_CAPTURE),
            "Opponent Species Overlay Pipeline",
            battleContextEstablished,
        )
    }
}

internal data class FastOverlaySpeciesResolution(
    val speciesName: String,
    val confidence: Float,
    val basis: String,
    val configurationArticleId: String? = null,
)

/** One crop's OCR treatments share results, including rejected candidate text. */
internal class FastOverlaySpeciesReadingResolver(
    private val resolveUncached: (String) -> FastOverlaySpeciesResolution?,
) {
    private val resolutions = mutableMapOf<String, FastOverlaySpeciesResolution?>()

    fun resolve(rawText: String): FastOverlaySpeciesResolution? {
        // getOrPut would repeat the expensive lookup for a cached null. The
        // exact text is the key because casing also contributes to confidence.
        if (resolutions.containsKey(rawText)) return resolutions[rawText]
        return resolveUncached(rawText).also { resolutions[rawText] = it }
    }
}

/** Lenient single-frame matching equivalent to Overmon's exact/prefix path. */
internal object FastOverlaySpeciesResolver {
    fun resolve(rawText: String, knownSpeciesNames: Set<String>): String? =
        resolveDetailed(rawText, knownSpeciesNames)?.speciesName

    fun resolveDetailed(rawText: String, knownSpeciesNames: Set<String>): FastOverlaySpeciesResolution? {
        val match = SpeciesTextResolver.match(rawText, knownSpeciesNames)
        match.resolution?.let {
            return FastOverlaySpeciesResolution(it.speciesName, it.confidence, it.basis)
        }
        if (match.ambiguous) return null

        val tokens = rawText
            .replace(Regex("[^A-Za-z0-9]"), " ")
            .split(Regex("\\s+"))
            .map { normalize(it) }
            .filter { it.length >= 5 }

        for (token in tokens) {
            // A clipped base name cannot establish Shadow or another form. A
            // longer parenthesized suffix must not also buy extra OCR edits.
            val matches = knownSpeciesNames.map { it.substringBefore(" (") }.distinct().filter { species ->
                val normalizedSpecies = normalize(species)
                normalizedSpecies.length >= token.length &&
                    SpeciesOcrTypography.weightedDistance(token, normalizedSpecies.take(token.length)) <=
                        SpeciesOcrTypography.allowedCost(normalizedSpecies.length)
            }
            if (matches.size == 1) {
                return FastOverlaySpeciesResolution(matches.single(), 0.68f, "UNIQUE_OVERMON_PREFIX_MATCH")
            }
        }
        return null
    }

    private fun normalize(value: String): String = value.uppercase().filter(Char::isLetterOrDigit)

}
