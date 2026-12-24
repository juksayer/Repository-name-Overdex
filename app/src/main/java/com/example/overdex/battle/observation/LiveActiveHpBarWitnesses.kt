package com.example.overdex.battle.observation

import android.graphics.Bitmap
import com.example.overdex.battle.custody.ActiveHpBarBorderCadenceMeasured
import com.example.overdex.battle.custody.HpBarBorderPulse
import com.example.overdex.battle.custody.ActiveHpBarDamageTickMeasured
import com.example.overdex.battle.custody.ActiveHpBarMeasured
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed
import com.example.overdex.battle.custody.AttackIncoming
import com.example.overdex.battle.custody.GetReadyWitnessed
import com.example.overdex.battle.custody.ChargeMoveUsedAnnounced
import com.example.overdex.battle.custody.MatchEnded
import com.example.overdex.battle.custody.ObservationRestartedByUser
import com.example.overdex.battle.custody.ScreenIgnoredByUser
import com.example.overdex.battle.custody.ObservationSessionStoppedByUser
import com.example.overdex.model.AnchorRegion
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.PlayerActiveIdentityResolved
import com.example.overdex.battle.custody.PlayerChargeButtonTouchWitnessed
import com.example.overdex.battle.custody.FastMoveRecipientVisualArtifactMeasured
import com.example.overdex.battle.custody.FastMoveRecipientVisualCadenceMeasured
import com.example.overdex.battle.custody.SpeciesCheckMeasured
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource as ObserverSource
import com.example.overdex.model.observation.ObservationInput
import com.example.overdex.model.observation.CapturedVisualFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max

/** A transient, bitmap-free handoff from the live HP witness to derived witnesses. */
internal data class LiveActiveHpBarSample(
    val measurement: ActiveHpBarMeasurement,
    val appearance: ActiveHpBarBorderAppearance?,
    val recipientVisual: FastMoveRecipientVisualSample?,
    val capturedAtWallTimeMillis: Long,
    val capturedAtMonotonicTimeNanos: Long,
    val sourceWidth: Int? = null,
    val sourceHeight: Int? = null,
    // Charge-camera pixels remain truthful HP evidence, but are unavailable
    // for Fast Move detectors. The first normal return also resets baselines.
    val fastMoveEvidenceAllowed: Boolean = true,
    // Only the outline/interior verifier may certify EMPTY. A rounded scalar
    // fraction or a missing bar cannot waive ordinary damage settling.
    val fillColor: HpBarFillColor? = null,
    val baselineOnly: Boolean = false,
)

/** A small color grid sampled below the tracked HP bar; it owns no Bitmap. */
internal data class FastMoveRecipientVisualSample(val pixels: IntArray, val bounds: BattleCropBounds? = null)

/** Actual visual pixels have their own stream; a missing HP reading is not a missing image. */
internal data class LiveRecipientVisualSample(
    val visual: FastMoveRecipientVisualSample?,
    val capturedAtWallTimeMillis: Long,
    val capturedAtMonotonicTimeNanos: Long,
)

internal class LiveActiveHpBarFrameHub {
    private val latest = AtomicReference<LiveActiveHpBarSample?>(null)
    private val _samples = MutableSharedFlow<LiveActiveHpBarSample>(
        replay = 0,
        // Border pulses can be shorter than one rendered frame. Keep enough
        // bitmap-free measurements for the detector coroutines to survive a
        // brief scheduling stall without silently losing several move uses.
        // At 30 fps this preserves about one second of bitmap-free history for
        // every independent detector. It costs only small measurements and
        // sampled color grids, never source-frame Bitmaps.
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val samples = _samples.asSharedFlow()
    internal val sampleSubscriberCount: Int get() = _samples.subscriptionCount.value
    private val _visualSamples = MutableSharedFlow<LiveRecipientVisualSample>(
        extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val visualSamples = _visualSamples.asSharedFlow()
    private var lastVisualAt = Long.MIN_VALUE

    fun publish(sample: LiveActiveHpBarSample) {
        latest.set(sample)
        _samples.tryEmit(sample)
        publishVisual(LiveRecipientVisualSample(
            sample.recipientVisual.takeIf { sample.fastMoveEvidenceAllowed },
            sample.capturedAtWallTimeMillis, sample.capturedAtMonotonicTimeNanos))
    }

    @Synchronized fun publishVisual(sample: LiveRecipientVisualSample) {
        if (sample.capturedAtMonotonicTimeNanos <= lastVisualAt) return
        lastVisualAt = sample.capturedAtMonotonicTimeNanos
        _visualSamples.tryEmit(sample)
    }

    fun latestSample(): LiveActiveHpBarSample? = latest.get()
}

/**
 * Measures the active bar directly from the captured frame stream.
 *
 * The live measurement path is deliberately separate from [CropCaptureWitness].
 * It can inspect every usable frame without turning each frame into a PNG. The
 * crop witness still preserves a sparse forensic sample, so the Timeline keeps
 * a durable source when a later investigation needs one.
 */
internal class LiveActiveHpBarWitness(
    private val input: ObservationInput,
    private val tracker: LiveBattlefieldHpTracker,
    private val isEnabled: () -> Boolean,
    private val playerFrameHub: LiveActiveHpBarFrameHub,
    private val opponentFrameHub: LiveActiveHpBarFrameHub,
    private val onDepartureCheck: (ActivePokemonSide, Long) -> Unit = { _, _ -> },
    chargedImpactHpRegion: AnchorRegion = com.example.overdex.data.BattleCalibration().chargedImpactHpRegion,
    private val onBattlefieldReturn: (Long) -> Unit = {},
    private val onPlayerGradeVisualHint: (Long) -> Unit = {},
    private val onReceivingPromptVisualHint: (Long) -> Unit = {},
    private val onCompleteColorCaptured: (com.example.overdex.battle.custody.CompleteHpBarObserved, Long) -> Unit = { _, _ -> },
) : Observer {
    override val observerId = ObserverId("ACTIVE_HP_BARS_FRAME_WITNESS", ObserverSource.SCREEN_CAPTURE)
    override val name = "Active HP Bars Frame"
    override val managesAvailability = true

    private var scope: CoroutineScope? = null
    private var activeMatch: Match? = null

    private data class RecoveryFrame(val frame: CapturedVisualFrame, val request: LiveBattlefieldHpTracker.RecoveryRequest,
        val ownership: ReadingOwnership)

    private data class ReadingOwnership(
        val terminal: Map<ActivePokemonSide, Long>,
        val reference: Map<ActivePokemonSide, Long>,
        val complete: Map<ActivePokemonSide, Long>,
    )
    private var lastEnabled: Boolean? = null
    private val lastSpeciesNames = mutableMapOf<ActivePokemonSide, String>()
    // Keep the last accepted identity while a check is open. The currently
    // displayed name may be cleared during a switch check, but that must not
    // erase the comparison needed to stamp the next species at capture time.
    private val lastConfirmedSpeciesNames = mutableMapOf<ActivePokemonSide, String>()
    private val pendingSwitchAt = mutableMapOf<ActivePokemonSide, Long>()
    private val lastSpeciesAt = mutableMapOf<ActivePokemonSide, Long>()
    private val lastAppearanceAt = mutableMapOf<ActivePokemonSide, Long>()
    private val stateLock = Any()
    private val terminalWatch = TerminalHpWatchPolicy()
    private val completeTrack = CompleteHpBarTrack()
    private val chargedImpactWatch = ChargedImpactHpWatchPolicy()
    private val hpLookback = HpCropLookback(chargedImpactHpRegion, chargedImpactWatch::canCapture, isEnabled)
    private var lastTerminalAt = Long.MIN_VALUE
    private var reviewedImpactToken: Long? = null
    private var reviewedImpactThrough = Long.MIN_VALUE
    private var impactReviewAttempts = 0
    private val departureChecks = HpBarDepartureCheckPolicy()
    private val recipientWatch = PostChargeRecipientWatchPolicy()
    private var terminalDiagnostics = TerminalHpWatchDiagnostics()
    private val lastPublishedAt = mutableMapOf<ActivePokemonSide, Long>()
    private var terminalEnabled: Boolean? = null
    private var ended = false
    private var earlyPreparationEpoch = 0L
    private var detachEarlyPreparation: (() -> Unit)? = null
    private var firstChargeScanToken: Long? = null
    private var firstChargeMeasurementToken: Long? = null
    private val terminalDiagnosticSource = SourceId("ACTIVE_HP_TERMINAL_WATCH_DIAGNOSTICS")
    private val chargePreparationDiagnosticSource = SourceId("CHARGED_HP_CAPTURE_SCHEDULING")
    private val sources = mapOf(
        ActivePokemonSide.PLAYER to SourceId(BattleWitnessContracts.playerActiveHpBar.witnessId),
        ActivePokemonSide.OPPONENT to SourceId(BattleWitnessContracts.opponentActiveHpBar.witnessId),
    )

    fun canCaptureChargedImpact(at: Long): Boolean = synchronized(stateLock) {
        !ended && isEnabled() && chargedImpactWatch.canCapture(at)
    }

    private fun availability(match: Match, enabled: Boolean, at: Long) {
        sources.values.forEach { match.custody.submitAvailability(it, enabled, at) }
        lastEnabled = enabled
    }

    private fun terminalSummary(match: Match, reason: String) {
        val crops = hpLookback.counts()
        match.custody.submitTestimony(
            terminalDiagnosticSource, RawTestimony(terminalDiagnostics.summary(reason) +
                " cropLookbackCopied=${crops.copied} cropLookbackExpired=${crops.expired}" +
                " cropLookbackCapacityEvictions=${crops.capacityEvictions} cropLookbackRejected=${crops.rejected}"),
            System.currentTimeMillis(), 1f, emptyList(), System.nanoTime(),
        )
    }

    // Keep a disputed measurement auditable without putting it on either combatant's
    // HP stream, changing a geometry lock, or treating pending damage as a receipt.
    private fun withholdPanBar(
        match: Match, side: ActivePokemonSide, bar: ActiveHpBarMeasurement, sample: CompleteHpBarSample?,
        at: Long, wallTime: Long, width: Int, height: Int, cueIds: List<String>,
    ): Boolean {
        val pair = chargedImpactWatch.disputedPlayerBar(side, bar, at, sample) ?: return false
        val amount = if (sample == null || sample.hpSample != null) bar.filledFraction else null
        match.custody.submitTestimony(SourceId("CHARGE_PAN_UNASSIGNED_HP"),
            RawTestimony("frame=${width}x$height bounds=${bar.left},${bar.top},${bar.right},${bar.bottom} " +
                "fill=$amount color=${sample?.hpSample?.fillColor} interior=${sample?.interiorColumns} " +
                "live=${sample?.liveColumns} pending=${sample?.damageColumns} uncertain=${sample?.unmaskedUncertainColumns} " +
                "pairAt=${pair.at} player=${pair.player.filledFraction} opponent=${pair.opponent.filledFraction}"),
            wallTime, bar.confidence, cueIds, at)
        return true
    }

    /** This lock never surrounds a general geometry search. */
    private fun publishMeasurement(
        match: Match, frame: CapturedVisualFrame, side: ActivePokemonSide,
        measurement: ActiveHpBarMeasurement, generation: Long, terminal: Boolean,
        chargedImpactCueIds: List<String>? = null,
        fillColor: HpBarFillColor? = null,
        ordinaryPath: HpOrdinaryReadPath? = null,
    ) = synchronized(stateLock) {
        val at = frame.capturedAtMonotonicTimeNanos
        if (ended || !isEnabled() || !terminalWatch.isCurrentGeneration(side, generation) ||
            lastPublishedAt[side]?.let { at <= it } == true) {
            if (terminal) terminalDiagnostics.suppressed()
            return@synchronized
        }
        val phaseCueIds = chargedImpactCueIds ?: chargedImpactWatch.cameraCueIds(side, measurement, at)
        if (terminal && chargedImpactCueIds == null && phaseCueIds != null &&
            withholdPanBar(match, side, measurement, null, at, frame.capturedAtWallTimeMillis,
                frame.bitmap.width, frame.bitmap.height, phaseCueIds)) return@synchronized
        val disposition = chargedImpactWatch.fastMoveDisposition(side, measurement, at)
        val fastMoveEvidenceAllowed = disposition == ChargedImpactHpWatchPolicy.FastMoveDisposition.EVIDENCE
        val samplingCpuStarted = hpLocatorThreadCpuTimeNanos()
        val samplingStarted = System.nanoTime()
        val appearance = if (fastMoveEvidenceAllowed) ActiveHpBarBorderAppearanceMeasurer.measure(frame.bitmap, measurement) else null
        val recipientVisual = if (fastMoveEvidenceAllowed) FastMoveRecipientVisualSampler.sample(frame.bitmap, measurement) else null
        val samplingCpuFinished = hpLocatorThreadCpuTimeNanos()
        match.hpObservationDiagnostics.onPostLocatorSampling(
            side, System.nanoTime() - samplingStarted,
            if (samplingCpuStarted != null && samplingCpuFinished != null && samplingCpuFinished >= samplingCpuStarted)
                samplingCpuFinished - samplingCpuStarted else null,
        )
        lastPublishedAt[side] = at
        match.hpObservationDiagnostics.onSubmission(side, at, System.nanoTime(), ordinaryPath)
        val receipt = match.custody.submitTestimony(
            sourceId = if (phaseCueIds == null) sources.getValue(side) else SourceId(ChargedImpactHpSource.id(side)),
            payload = ActiveHpBarMeasured(
                side, measurement.left, measurement.top, measurement.right, measurement.bottom,
                measurement.filledFraction, frame.bitmap.width, frame.bitmap.height,
                fillColor = fillColor?.name,
            ),
            timestamp = frame.capturedAtWallTimeMillis,
            confidence = measurement.confidence,
            evidenceReferences = phaseCueIds.orEmpty(),
            monotonicTimeNanos = at,
        )
        if (phaseCueIds == null && fillColor != null && match.liveFaintEvidenceEnabled())
            match.previewLiveFaintEvidence(match.acceptedLiveEvidenceArticle(receipt))
        val hub = if (side == ActivePokemonSide.PLAYER) playerFrameHub else opponentFrameHub
        hub.publish(LiveActiveHpBarSample(measurement, appearance, recipientVisual,
            frame.capturedAtWallTimeMillis, at, frame.bitmap.width, frame.bitmap.height,
            fastMoveEvidenceAllowed, fillColor,
            baselineOnly = disposition == ChargedImpactHpWatchPolicy.FastMoveDisposition.BASELINE_ONLY))
        if (terminal) terminalDiagnostics.published(side)
    }

    private fun checkTerminalFrame(match: Match, frame: CapturedVisualFrame) {
        val enabled = isEnabled()
        val (appearances, previousAt) = synchronized(stateLock) {
            if (terminalEnabled != enabled) {
                // Ignore's last source frame is a boundary; the first newly
                // enabled frame is eligible for fresh ordinary acquisition.
                terminalWatch.resetAll(if (enabled) null else frame.capturedAtMonotonicTimeNanos)
                completeTrack.resetAll(if (enabled) null else frame.capturedAtMonotonicTimeNanos)
                chargedImpactWatch.resetAll(if (enabled) null else frame.capturedAtMonotonicTimeNanos)
                hpLookback.clear()
                recipientWatch.reset(frame.capturedAtMonotonicTimeNanos)
                terminalDiagnostics.resetContinuity()
                terminalEnabled = enabled
            }
            if (ended || !enabled) return
            val previousAt = lastTerminalAt
            lastTerminalAt = maxOf(lastTerminalAt, frame.capturedAtMonotonicTimeNanos)
            lastAppearanceAt.toMap() to previousAt
        }
        terminalDiagnostics.receive(frame.capturedAtMonotonicTimeNanos, frame.publication)
        val results = terminalWatch.checkFrame(frame.bitmap.width, frame.bitmap.height,
            frame.capturedAtMonotonicTimeNanos) { side, anchor ->
            val cpuStarted = hpLocatorThreadCpuTimeNanos()
            val started = System.nanoTime()
            // Mask the complete local search, not only the old outline: a
            // moved presentation or retained badge must never become game HP.
            val bounds = TrackedTerminalHpBarMeasurer.searchBounds(frame.bitmap.width, frame.bitmap.height, anchor)
            val observable = bounds != null && frame.canObserve(bounds)
            val sample = if (observable) TrackedTerminalHpBarMeasurer.measure(frame.bitmap, anchor) else null
            val cpuFinished = hpLocatorThreadCpuTimeNanos()
            terminalDiagnostics.checked(
                if (!observable) "OBSCURED" else sample?.fillColor?.name ?: "UNAVAILABLE",
                System.nanoTime() - started,
                if (cpuStarted != null && cpuFinished != null && cpuFinished >= cpuStarted) cpuFinished - cpuStarted else null,
            )
            match.finalHitRecording?.recordHp(frame, side, appearances[side],
                "TERMINAL", if (!observable) "OBSCURED" else sample?.fillColor?.name ?: "UNAVAILABLE", sample)
            sample
        }
        results.forEach { publishMeasurement(match, frame, it.side, it.sample.measurement, it.generation, true,
            fillColor = it.sample.fillColor) }
        checkCompleteFrame(match, frame, previousAt)
        val at = frame.capturedAtMonotonicTimeNanos
        val bitmap = frame.bitmap
        if (chargedImpactWatch.mayProbePlayerGrade(bitmap.width, bitmap.height, at) &&
            frame.canObserve(PlayerQteGradeAttention.bounds(bitmap.width, bitmap.height)) &&
            PlayerQteGradeAttention.matches(bitmap.width, bitmap.height, bitmap::getPixel) &&
            chargedImpactWatch.prepareFromVisualGrade(at)) onPlayerGradeVisualHint(at)
        checkReceivingPrompt(match, frame)
        checkChargedImpactFrame(match, frame)
        checkRecipientFrame(frame)
    }

    private fun checkReceivingPrompt(match: Match, frame: CapturedVisualFrame) {
        val bitmap = frame.bitmap
        val at = frame.capturedAtMonotonicTimeNanos
        if (!chargedImpactWatch.mayProbeReceivingPrompt(bitmap.width, bitmap.height, at)) return
        val bounds = ReceivingShieldPromptAttention.bounds(bitmap.width, bitmap.height)
        val region = AnchorRegion(bounds.left.toFloat() / bitmap.width, bounds.top.toFloat() / bitmap.height,
            (bounds.right - bounds.left).toFloat() / bitmap.width, (bounds.bottom - bounds.top).toFloat() / bitmap.height)
        if (!frame.canObserve(bounds) || !SpeciesCaptureVisibility.canRead(region, frame.overlayRegion) ||
            !ReceivingShieldPromptAttention.matches(bitmap.width, bitmap.height, bitmap::getPixel)) return
        synchronized(stateLock) {
            if (ended || !isEnabled() || activeMatch !== match ||
                !chargedImpactWatch.prepareFromReceivingPromptPixels(at)) return
            recipientWatch.prepare(at)
            departureChecks.prepare(at)
            match.custody.submitTestimony(chargePreparationDiagnosticSource,
                RawTestimony("stage=EARLY_VISUAL_PREPARATION kind=RECEIVING_SHIELD_PROMPT " +
                    chargedImpactWatch.preparationDescription()), frame.capturedAtWallTimeMillis, null, emptyList(), at)
        }
        onReceivingPromptVisualHint(at)
    }

    private fun recordComplete(match: Match, frame: CapturedVisualFrame, side: ActivePokemonSide,
        sample: CompleteHpBarSample, generation: Long, cueIds: List<String> = emptyList(), chargedCamera: Boolean = false) {
        val width = frame.bitmap.width
        val height = frame.bitmap.height
        val box = sample.bounds
        val visuallyClear = !chargedCamera || SpeciesCaptureVisibility.canRead(AnchorRegion(
            box.left.toFloat() / width, box.top.toFloat() / height,
            (box.right - box.left).toFloat() / width, (box.bottom - box.top).toFloat() / height), frame.overlayRegion)
        recordComplete(match, frame.capturedAtWallTimeMillis, frame.capturedAtMonotonicTimeNanos,
            width, height, frame.publication?.sequenceNumber, side, sample, generation, cueIds,
            chargedCamera = chargedCamera, visuallyClear = visuallyClear)
    }

    private fun recordComplete(match: Match, wallTime: Long, at: Long, width: Int, height: Int,
        sequence: Long?, side: ActivePokemonSide, sample: CompleteHpBarSample, generation: Long,
        cueIds: List<String>, buffered: Boolean = false, chargedCamera: Boolean = false,
        visuallyClear: Boolean = true) = synchronized(stateLock) {
        if (ended || !isEnabled() || completeTrack.generation(side) != generation) return@synchronized
        val change = completeTrack.accept(side, sample, at, generation, trackUnresolvedDamage = chargedCamera && visuallyClear)
        val path = if (chargedCamera) "CHARGED_IMPACT" else "COMPLETE"
        match.finalHitRecording?.recordHp(wallTime, at, sequence, side, lastAppearanceAt[side],
            if (buffered) "${path}_BUFFERED" else path,
            change?.status ?: sample.hpSample?.fillColor?.name ?: "GEOMETRY_ONLY", sample.hpSample, sample)
        if (side == ActivePokemonSide.OPPONENT && !chargedCamera) {
            completeTrack.settledSample(side, at)?.takeIf { it === sample }?.let { match.observeSettledOpponentHp(it, at) }
        }
        if (change == null) return@synchronized
        val b = sample.bounds
        val payload = com.example.overdex.battle.custody.CompleteHpBarObserved(side, b.left, b.top, b.right, b.bottom,
                width, height, sample.interiorColumns, sample.liveColumns,
                sample.damageColumns, change.status, change.candidateSince, lastAppearanceAt[side],
                sample.railBrightness, sample.backgroundBrightness,
                sample.backgroundMaskedColumns, sample.unmaskedUncertainColumns,
                sample.coherentDamage.takeIf { chargedCamera && visuallyClear && change.status == "UNRESOLVED_COLOR" })
        val receipt = match.custody.submitTestimony(SourceId("COMPLETE_${side.name}_HP_BAR_FRAME_WITNESS"), payload,
            wallTime, sample.confidence, cueIds, at)
        // Scheduling only; the accepted testimony still follows the normal
        // ledger path with its original source time and independent evidence.
        if (!buffered) {
            if (!chargedCamera && change.status == "LIVE_COLOR" && match.liveFaintEvidenceEnabled())
                match.previewLiveFaintEvidence(match.acceptedLiveEvidenceArticle(receipt))
            match.finalHitRecording?.considerHpExchange(match, payload, at, receipt.sequenceNumber)
            onCompleteColorCaptured(payload, at)
        }
    }

    private fun measureCompleteFrame(frame: CapturedVisualFrame, anchor: ActiveHpBarMeasurement): CompleteHpBarSample? {
        val started = System.nanoTime()
        val cpuStarted = hpLocatorThreadCpuTimeNanos()
        val sample = TrackedTerminalHpBarMeasurer.measureComplete(frame.bitmap, anchor)
        val cpuFinished = hpLocatorThreadCpuTimeNanos()
        terminalDiagnostics.checked(if (sample == null) "COMPLETE_UNAVAILABLE" else "COMPLETE_MEASURED",
            System.nanoTime() - started,
            if (cpuStarted != null && cpuFinished != null && cpuFinished >= cpuStarted) cpuFinished - cpuStarted else null)
        return sample
    }

    private fun lookbackSource(match: Match, frame: CapturedVisualFrame): HpCropLookback.Source? {
        val geometry = frame.geometry
        if (geometry != null) return geometry.source.takeIf { frame.belongsTo(match) }
        return frame.publication?.let {
            HpCropLookback.Source(it.streamId, match.observationAttemptStartedAtNanos, frame.bitmap.width, frame.bitmap.height)
        }
    }

    private fun checkCompleteFrame(match: Match, frame: CapturedVisualFrame, previousAt: Long) {
        completeTrack.frameSize(frame.bitmap.width, frame.bitmap.height)
        completeTrack.requests(frame.capturedAtMonotonicTimeNanos).forEach { request ->
            // Charge camera has its own recipient-owned acquisition and fixed window.
            if (chargedImpactWatch.cameraCueIds(request.side, request.anchor,
                    frame.capturedAtMonotonicTimeNanos) != null) return@forEach
            val bounds = TrackedTerminalHpBarMeasurer.searchBounds(frame.bitmap.width, frame.bitmap.height, request.anchor)
            val observable = bounds != null && frame.canObserve(bounds)
            val sample = if (observable) measureCompleteFrame(frame, request.anchor) else null
            if (sample == null) {
                reviewNormalLookback(match, frame, previousAt, request.side)
                synchronized(stateLock) {
                    if (!ended && isEnabled() && completeTrack.generation(request.side) == request.generation) {
                        completeTrack.unavailable(request.side, frame.capturedAtMonotonicTimeNanos, request.generation)
                        match.finalHitRecording?.recordHp(frame, request.side, lastAppearanceAt[request.side],
                            "COMPLETE", if (observable) "UNAVAILABLE" else "OBSCURED")
                    }
                }
                return@forEach
            }
            recordComplete(match, frame, request.side, sample, request.generation)
        }
    }

    private fun reviewNormalLookback(match: Match, frame: CapturedVisualFrame, previousAt: Long, side: ActivePokemonSide) {
        val source = lookbackSource(match, frame) ?: return
        val crop = hpLookback.normalBefore(side, source, previousAt, frame.capturedAtMonotonicTimeNanos) ?: return
        val request = completeTrack.requests(crop.at).firstOrNull { it.side == side } ?: return
        if (chargedImpactWatch.cameraCueIds(side, request.anchor, crop.at) != null) return
        val sample = TrackedTerminalHpBarMeasurer.measureComplete(source.width, source.height,
            request.anchor, crop.bounds, pixelAt = crop::pixelAt) ?: return
        // A recovered ordinary view can refresh a supported live value. A
        // historical empty or orange view cannot replace the terminal reader.
        if (sample.hpSample == null || sample.hpSample.fillColor == HpBarFillColor.EMPTY ||
            sample.liveColumns == 0 || sample.damageColumns != 0) return
        synchronized(stateLock) {
            if (hpLookback.current(crop)) recordComplete(match, crop.wallTime, crop.at, source.width, source.height,
                null, side, sample, request.generation, emptyList(), buffered = true)
        }
    }

    private fun checkRecipientFrame(frame: CapturedVisualFrame) {
        val at = frame.capturedAtMonotonicTimeNanos
        recipientWatch.requests(at).forEach { request ->
            val bounds = FastMoveRecipientVisualSampler.bounds(frame.bitmap.width, frame.bitmap.height, request.anchor)
            val visible = bounds != null && frame.canObserve(bounds) && SpeciesCaptureVisibility.canRead(
                AnchorRegion(bounds.left.toFloat() / frame.bitmap.width, bounds.top.toFloat() / frame.bitmap.height,
                    (bounds.right - bounds.left).toFloat() / frame.bitmap.width,
                    (bounds.bottom - bounds.top).toFloat() / frame.bitmap.height), frame.overlayRegion)
            val visual = if (visible) FastMoveRecipientVisualSampler.sample(frame.bitmap, request.anchor) else null
            synchronized(stateLock) {
                if (ended || !isEnabled() || !recipientWatch.current(request, at)) return@forEach
                val hub = if (request.side == ActivePokemonSide.PLAYER) playerFrameHub else opponentFrameHub
                hub.publishVisual(LiveRecipientVisualSample(visual, frame.capturedAtWallTimeMillis, at))
            }
        }
    }

    private fun checkChargedImpactFrame(match: Match, frame: CapturedVisualFrame) {
        val request = chargedImpactWatch.request(frame.bitmap.width, frame.bitmap.height,
            frame.capturedAtMonotonicTimeNanos) ?: return
        synchronized(stateLock) {
            if (ended || !isEnabled() || !chargedImpactWatch.current(request)) return
            if (firstChargeScanToken != request.token) {
                firstChargeScanToken = request.token
                match.custody.submitTestimony(chargePreparationDiagnosticSource,
                    RawTestimony("stage=FIRST_SCAN windowToken=${request.token} recipient=${request.side} " +
                        chargedImpactWatch.preparationDescription()), frame.capturedAtWallTimeMillis,
                    null, request.cueArticleIds, frame.capturedAtMonotonicTimeNanos)
            }
        }
        val cpuStarted = hpLocatorThreadCpuTimeNanos()
        val started = System.nanoTime()
        val geometry = frame.geometry
        val territory = if (geometry != null) geometry.bounds(BattleCropContracts.chargedImpactHp)
            else BattleCropResolver.resolveBounds(hpLookback.impactRegion, frame.bitmap.width, frame.bitmap.height)
        val sharedTerritory = ChargedImpactHpBarMeasurer.sharedTerritory(
            frame.bitmap.width, frame.bitmap.height, territory,
            tracker.hpTerritory(request.side, frame))
        val search = sharedTerritory?.let {
            ChargedImpactHpBarMeasurer.searchBounds(frame.bitmap.width, frame.bitmap.height, request.reference, it)
        }
        val bounds = if (request.anchor != null) {
            search?.let {
                TrackedTerminalHpBarMeasurer.searchBounds(frame.bitmap.width, frame.bitmap.height, request.anchor, it)
            }
        } else search
        val observable = bounds != null && frame.canObserve(bounds)
        val completeGeneration = completeTrack.generation(request.side)
        val complete = when {
            !observable -> null
            request.anchor != null -> TrackedTerminalHpBarMeasurer.measureComplete(frame.bitmap, request.anchor, search, chargedColorProfile = true)
            else -> ChargedImpactHpBarMeasurer.acquireComplete(frame.bitmap, request.reference, search)
        }
        val sample = complete?.hpSample
        val cpuFinished = hpLocatorThreadCpuTimeNanos()
        val kind = if (request.anchor == null) "CHARGE_ACQUIRE" else "CHARGE_TRACK"
        terminalDiagnostics.checked("${kind}_${if (!observable) "OBSCURED" else sample?.fillColor?.name ?: "UNAVAILABLE"}",
            System.nanoTime() - started,
            if (cpuStarted != null && cpuFinished != null && cpuFinished >= cpuStarted) cpuFinished - cpuStarted else null)
        if (complete == null) {
            reviewImpactLookback(match, frame, request, completeGeneration)
            synchronized(stateLock) {
                if (!ended && isEnabled() && chargedImpactWatch.current(request)) {
                    completeTrack.unavailable(request.side, frame.capturedAtMonotonicTimeNanos, completeGeneration)
                    match.finalHitRecording?.recordHp(frame, request.side, lastAppearanceAt[request.side],
                        "CHARGED_IMPACT", if (observable) "UNAVAILABLE" else "OBSCURED")
                }
            }
            return
        }
        synchronized(stateLock) {
            if (ended || !isEnabled() || !chargedImpactWatch.current(request) ||
                withholdPanBar(match, request.side, complete.anchor(), complete, frame.capturedAtMonotonicTimeNanos,
                    frame.capturedAtWallTimeMillis, frame.bitmap.width, frame.bitmap.height, request.cueArticleIds) ||
                !chargedImpactWatch.acceptGeometry(request, complete.anchor(), frame.capturedAtMonotonicTimeNanos, complete)) return
            recordComplete(match, frame, request.side, complete, completeGeneration, request.cueArticleIds, chargedCamera = true)
            if (sample == null) return
            // Camera acquisition has its own appearance/phase token. An
            // ordinary locator finishing a real relocation must not invalidate
            // this one-frame zero merely by changing the red watch's geometry.
            if (ended || !isEnabled() || !chargedImpactWatch.current(request) ||
                !chargedImpactWatch.accept(request, sample, frame.capturedAtMonotonicTimeNanos)) return
            if (firstChargeMeasurementToken != request.token) {
                firstChargeMeasurementToken = request.token
                match.custody.submitTestimony(chargePreparationDiagnosticSource,
                    RawTestimony("stage=FIRST_ACCEPTED_SAMPLE windowToken=${request.token} " +
                        "recipient=${request.side} fillColor=${sample.fillColor}"),
                    frame.capturedAtWallTimeMillis, null, request.cueArticleIds, frame.capturedAtMonotonicTimeNanos)
            }
            recipientWatch.cameraMeasured(frame.capturedAtMonotonicTimeNanos, request.side, complete.anchor())
            publishMeasurement(match, frame, request.side, sample.measurement,
                terminalWatch.snapshotGeneration(request.side), true, request.cueArticleIds, sample.fillColor)
        }
    }

    private fun reviewImpactLookback(match: Match, frame: CapturedVisualFrame,
        request: ChargedImpactHpWatchPolicy.Request, generation: Long) {
        val source = lookbackSource(match, frame) ?: return
        val frameAt = frame.capturedAtMonotonicTimeNanos
        val crops = synchronized(stateLock) {
            if (ended || !isEnabled() || !chargedImpactWatch.current(request)) return
            if (reviewedImpactToken != request.token) {
                reviewedImpactToken = request.token
                reviewedImpactThrough = Long.MIN_VALUE
                impactReviewAttempts = 0
            }
            if (impactReviewAttempts >= MAX_IMPACT_LOOKBACK_ATTEMPTS) return
            val after = maxOf(reviewedImpactThrough, frameAt - HpCropLookback.MAX_AGE_NANOS)
            val eligible = hpLookback.impactBefore(source, after, frameAt, limit = 2)
                .filter { chargedImpactWatch.canReviewBuffered(request, it.at) }
            if (eligible.isEmpty()) return
            reviewedImpactThrough = eligible.last().at
            impactReviewAttempts++
            eligible
        }
        for (crop in crops.asReversed()) {
            val sample = ChargedImpactHpBarMeasurer.acquireComplete(source.width, source.height, request.reference,
                crop.bounds, crop::pixelAt) ?: continue
            val settled = sample.verifiedSettledPercent() != null
            if (!settled && !(sample.orangeOnly && sample.possibleLiveColumns == 0)) continue
            synchronized(stateLock) {
                if (hpLookback.current(crop) && chargedImpactWatch.canReviewBuffered(request, crop.at) &&
                    !withholdPanBar(match, request.side, sample.anchor(), sample, crop.at, crop.wallTime,
                        source.width, source.height, request.cueArticleIds)) {
                    recordComplete(match, crop.wallTime, crop.at, source.width, source.height,
                        null, request.side, sample, generation, request.cueArticleIds, buffered = true, chargedCamera = true)
                    impactReviewAttempts = MAX_IMPACT_LOOKBACK_ATTEMPTS
                    return
                }
            }
        }
    }

    override fun start(match: Match) {
        if (scope != null) return
        activeMatch = match
        lastEnabled = null
        lastSpeciesNames.clear()
        lastConfirmedSpeciesNames.clear()
        pendingSwitchAt.clear()
        lastSpeciesAt.clear()
        lastAppearanceAt.clear()
        val preparationEpoch = synchronized(stateLock) {
            terminalWatch.resetAll()
            completeTrack.resetAll()
            chargedImpactWatch.resetAll()
            hpLookback.clear()
            lastTerminalAt = Long.MIN_VALUE
            reviewedImpactToken = null
            departureChecks.begin()
            recipientWatch.begin()
            terminalDiagnostics = TerminalHpWatchDiagnostics()
            lastPublishedAt.clear()
            terminalEnabled = isEnabled()
            ended = false
            firstChargeScanToken = null
            firstChargeMeasurementToken = null
            ++earlyPreparationEpoch
        }
        match.hpCropLookback = hpLookback
        detachEarlyPreparation = match.acceptedChargeCapturePreparation.attach { cue ->
            synchronized(stateLock) {
                if (ended || earlyPreparationEpoch != preparationEpoch || activeMatch !== match || !isEnabled())
                    return@synchronized
                val receivedAt = System.nanoTime()
                if (cue.kind != AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS)
                    recipientWatch.prepare(cue.capturedAtNanos)
                val result = when (cue.kind) {
                    AcceptedChargeCaptureCueKind.GET_READY -> chargedImpactWatch.prepare(
                        ActivePokemonSide.OPPONENT, cue.capturedAtNanos, cue.cropArticleId)
                    AcceptedChargeCaptureCueKind.ATTACK_INCOMING -> chargedImpactWatch.prepare(
                        ActivePokemonSide.PLAYER, cue.capturedAtNanos, cue.cropArticleId)
                    AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS -> chargedImpactWatch.prepareFromPlayerQte(
                        cue.capturedAtNanos, cue.cropArticleId)
                }
                // No inferred AttackIncoming/damage/faint is published here. The
                // ledger keeps this scheduling receipt distinct from testimony.
                match.custody.submitTestimony(chargePreparationDiagnosticSource,
                    RawTestimony("stage=EARLY_PREPARATION kind=${cue.kind} result=$result " +
                        "recognizedAt=${cue.recognizedAtNanos} receivedAt=$receivedAt " +
                        "recognitionDelayMs=${(cue.recognizedAtNanos - cue.capturedAtNanos) / 1_000_000} " +
                        chargedImpactWatch.preparationDescription()), cue.capturedAtWallTimeMillis,
                    null, listOf(cue.cropArticleId), cue.capturedAtNanos)
            }
        }
        match.beginHpObservationDiagnostics(input::latestVisualPublication)
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                while (true) {
                    delay(5_000)
                    match.publishHpObservationDiagnostics(HpDiagnosticSummaryReason.PERIODIC)
                    terminalSummary(match, "PERIODIC")
                }
            }
            witnessScope.launch {
                match.articles.collect { article ->
                    when (val payload = article.payload) {
                        is ActivePokemonSpeciesWitnessed -> {
                            val at = article.monotonicTimeNanos ?: return@collect
                            val changed = synchronized(stateLock) {
                                val explicitAppearance = payload.appearanceStartedAtNanos?.takeIf { it in 0L..at }
                                val confirmedSwitch = pendingSwitchAt[payload.side]?.let { it <= at } == true
                                val appearanceAt = HpAppearanceBoundary.startAt(
                                    previousSpecies = lastConfirmedSpeciesNames[payload.side],
                                    species = payload.speciesName,
                                    observedAt = at,
                                    explicitAppearanceAt = explicitAppearance,
                                    entryAnnouncement = article.sourceId.id == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS",
                                    confirmedSwitch = confirmedSwitch,
                                )
                                val newAppearance = appearanceAt != null &&
                                    appearanceAt > (lastAppearanceAt[payload.side] ?: Long.MIN_VALUE)
                                if (at < (lastSpeciesAt[payload.side] ?: Long.MIN_VALUE)) false else {
                                    lastSpeciesAt[payload.side] = at
                                    if (newAppearance) lastAppearanceAt[payload.side] = appearanceAt!!
                                    if (confirmedSwitch) pendingSwitchAt.remove(payload.side)
                                    val sameConfirmedSpecies = lastConfirmedSpeciesNames[payload.side]
                                        ?.equals(payload.speciesName, ignoreCase = true) == true
                                    lastConfirmedSpeciesNames[payload.side] = payload.speciesName
                                    if (!newAppearance && sameConfirmedSpecies) {
                                        lastSpeciesNames[payload.side] = payload.speciesName
                                        false
                                    } else {
                                        terminalWatch.reset(payload.side, appearanceAt ?: at)
                                        completeTrack.reset(payload.side, appearanceAt ?: at)
                                        hpLookback.clear()
                                        chargedImpactWatch.appearanceBoundary(payload.side, appearanceAt ?: at)
                                        departureChecks.reset(payload.side, at)
                                        recipientWatch.reset(at)
                                        lastSpeciesNames[payload.side] = payload.speciesName
                                        true
                                    }
                                }
                            }
                            if (changed) {
                                tracker.appearanceBoundary(payload.side, payload.appearanceStartedAtNanos?.takeIf { it in 0L..at } ?: at)
                                tracker.observeSpecies(payload.side, payload.speciesName, at)
                                match.hpObservationDiagnostics.resetContinuity(payload.side)
                            }
                        }
                        is PlayerActiveIdentityResolved -> {
                            val side = ActivePokemonSide.PLAYER
                            val changed = synchronized(stateLock) {
                                if (payload.appearanceStartedAtNanos <= (lastAppearanceAt[side] ?: Long.MIN_VALUE)) false else {
                                    lastAppearanceAt[side] = payload.appearanceStartedAtNanos
                                    lastConfirmedSpeciesNames[side] = payload.speciesName
                                    pendingSwitchAt.remove(side)
                                    terminalWatch.reset(side, payload.appearanceStartedAtNanos)
                                    completeTrack.reset(side, payload.appearanceStartedAtNanos)
                                    hpLookback.clear()
                                    chargedImpactWatch.appearanceBoundary(side, payload.appearanceStartedAtNanos)
                                    departureChecks.reset(side, payload.appearanceStartedAtNanos)
                                    recipientWatch.reset(payload.appearanceStartedAtNanos)
                                    true
                                }
                            }
                            if (changed) tracker.appearanceBoundary(side, payload.appearanceStartedAtNanos)
                        }
                        is SpeciesCheckMeasured -> if (payload.status == "OPENED" &&
                            payload.reason in setOf("EMPTY_HP", "SWITCH", "FAINT")) {
                            synchronized(stateLock) {
                                if (payload.reason == "SWITCH") {
                                    pendingSwitchAt[payload.side] = payload.triggerMonotonicNanos
                                }
                                terminalWatch.reset(payload.side, article.monotonicTimeNanos)
                                completeTrack.reset(payload.side, article.monotonicTimeNanos)
                                hpLookback.clear()
                                chargedImpactWatch.reset(payload.side, article.monotonicTimeNanos)
                                departureChecks.reset(payload.side, payload.triggerMonotonicNanos)
                                recipientWatch.reset(payload.triggerMonotonicNanos)
                                lastSpeciesNames.remove(payload.side)
                            }
                            tracker.appearanceBoundary(payload.side, payload.triggerMonotonicNanos)
                            match.hpObservationDiagnostics.resetContinuity(payload.side)
                        }
                        is ActivePokemonFaintedWitnessed -> {
                            val changed = synchronized(stateLock) {
                                val current = lastSpeciesNames[payload.side]
                                val oldSpecies = payload.speciesName != null && current != null &&
                                    !payload.speciesName.equals(current, ignoreCase = true)
                                val oldAppearance = article.monotonicTimeNanos?.let {
                                    it < (lastAppearanceAt[payload.side] ?: Long.MIN_VALUE)
                                } == true
                                if (oldSpecies || oldAppearance) false else {
                                    terminalWatch.reset(payload.side, article.monotonicTimeNanos)
                                    completeTrack.reset(payload.side, article.monotonicTimeNanos)
                                    hpLookback.clear()
                                    chargedImpactWatch.reset(payload.side, article.monotonicTimeNanos)
                                    article.monotonicTimeNanos?.let {
                                        departureChecks.reset(payload.side, it)
                                        recipientWatch.reset(it)
                                    }
                                    true
                                }
                            }
                            if (changed) tracker.appearanceBoundary(payload.side, article.monotonicTimeNanos ?: System.nanoTime())
                        }
                        is MatchEnded -> {
                            tracker.invalidateRecovery()
                            synchronized(stateLock) {
                                ended = true
                                match.hpCropLookback = null
                                hpLookback.clear()
                                terminalWatch.resetAll(article.monotonicTimeNanos)
                                completeTrack.resetAll(article.monotonicTimeNanos)
                                chargedImpactWatch.resetAll(article.monotonicTimeNanos)
                                departureChecks.stop(article.monotonicTimeNanos ?: System.nanoTime())
                                recipientWatch.reset(article.monotonicTimeNanos ?: System.nanoTime())
                            }
                            terminalSummary(match, "MATCH_END")
                        }
                        is PlayerChargeButtonTouchWitnessed -> {
                            val at = article.monotonicTimeNanos ?: return@collect
                            if (article.sourceId.id == "PLAYER_CHARGE_BUTTON_TOUCH_WITNESS" && payload.slot in 1..2) {
                                synchronized(stateLock) {
                                    if (!ended && isEnabled()) chargedImpactWatch.prepareFromPlayerContact(at, article.id.value)
                                }
                            }
                        }
                        GetReadyWitnessed, AttackIncoming -> {
                            val at = article.monotonicTimeNanos ?: return@collect
                            synchronized(stateLock) {
                                departureChecks.prepare(at)
                                if (!ended && isEnabled()) recipientWatch.prepare(at)
                                if (!ended && isEnabled()) chargedImpactWatch.prepare(
                                    if (payload == GetReadyWitnessed) ActivePokemonSide.OPPONENT else ActivePokemonSide.PLAYER,
                                    at, article.id.value)
                            }
                        }
                        ChargeMoveUsedAnnounced -> article.monotonicTimeNanos?.let { at ->
                            synchronized(stateLock) {
                                departureChecks.impact(at)
                                if (!ended && isEnabled()) recipientWatch.impact(at)
                                if (!ended && isEnabled()) chargedImpactWatch.impact(at, article.id.value)
                            }
                        }
                        is RawTestimony -> if (isAcceptedPlayerQteProgressCue(article)) {
                            article.monotonicTimeNanos?.let { at ->
                                synchronized(stateLock) {
                                    if (!ended && isEnabled()) chargedImpactWatch.prepareFromPlayerQte(at, article.id.value)
                                }
                            }
                        }
                        ObservationRestartedByUser -> article.monotonicTimeNanos?.let { at ->
                            tracker.invalidateRecovery()
                            synchronized(stateLock) {
                                departureChecks.begin(at); recipientWatch.reset(at); chargedImpactWatch.resetAll(at); completeTrack.resetAll(at)
                                hpLookback.clear()
                            }
                        }
                        ScreenIgnoredByUser, ObservationSessionStoppedByUser -> article.monotonicTimeNanos?.let { at ->
                            tracker.invalidateRecovery()
                            synchronized(stateLock) {
                                departureChecks.stop(at); recipientWatch.reset(at); chargedImpactWatch.resetAll(at); completeTrack.resetAll(at)
                                hpLookback.clear()
                            }
                        }
                    }
                }
            }
            if (input.supportsIndependentFrameCollectors) witnessScope.launch {
                // Independent SharedFlow subscriber, with its own bounded state.
                // It never enters the full locator's monitor or retains frames.
                input.supplyFrames { checkTerminalFrame(match, it) }
            }
            // A single in-flight wide scan and at most one pending source frame.
            // Keep the synchronous path for one-shot and finite recorded inputs.
            val recoveryFrames = if (input.supportsIndependentFrameCollectors) Channel<RecoveryFrame>(Channel.CONFLATED)
                else null
            if (recoveryFrames != null) witnessScope.launch {
                try {
                    for ((frame, request, ownership) in recoveryFrames) {
                        if (!synchronized(stateLock) { !ended && activeMatch === match && isEnabled() }) continue
                        val recovered = tracker.recoverLiveFrame(frame, request) ?: continue
                        recovered.timings?.let(match.hpObservationDiagnostics::onRecoveryCompleted)
                        publishOrdinary(match, frame, ownership, recovered.measurements, HpOrdinaryReadPath.RECOVERY)
                    }
                } finally {
                    recoveryFrames.cancel()
                }
            }
            witnessScope.launch {
                try {
                    // One acquisition collector owns the shared two-side locator.
                    // The separate terminal reader never mutates that locator.
                    input.supplyFrames { frame ->
                        val receivedAtNanos = System.nanoTime()
                        val enabled = isEnabled()
                        match.hpObservationDiagnostics.onFrameReceived(
                            frame.capturedAtMonotonicTimeNanos, receivedAtNanos, frame.publication, enabled,
                        )
                        if (lastEnabled != enabled) {
                            if (!enabled) tracker.invalidateRecovery()
                            availability(match, enabled, frame.capturedAtWallTimeMillis)
                        }
                        if (!enabled) {
                            synchronized(stateLock) { departureChecks.resetAll(frame.capturedAtMonotonicTimeNanos); recipientWatch.reset(frame.capturedAtMonotonicTimeNanos) }
                            if (!input.supportsIndependentFrameCollectors) checkTerminalFrame(match, frame)
                            match.observeForecastBattlefield(frame.capturedAtMonotonicTimeNanos, false)
                            return@supplyFrames
                        }
                        if (!input.supportsIndependentFrameCollectors) checkTerminalFrame(match, frame)
                        val ownership = synchronized(stateLock) {
                            if (ended) return@supplyFrames
                            ReadingOwnership(
                                ActivePokemonSide.entries.associateWith(terminalWatch::snapshotGeneration),
                                ActivePokemonSide.entries.associateWith(chargedImpactWatch::snapshotReferenceEpoch),
                                ActivePokemonSide.entries.associateWith(completeTrack::generation),
                            )
                        }
                        val locateStartedAtNanos = System.nanoTime()
                        // Publication metadata distinguishes a current capture feed
                        // from archived frames with historical source timestamps.
                        // Do not apply a live wall-clock budget to the latter.
                        val liveLocation = if (recoveryFrames != null && frame.publication != null)
                            tracker.locateLiveFrame(frame) else null
                        val located = liveLocation?.local ?: tracker.measureFrameWithDiagnostics(frame)
                        match.hpObservationDiagnostics.onLocationCompleted(
                            frame.capturedAtMonotonicTimeNanos, locateStartedAtNanos, System.nanoTime(),
                            located.outcomes.mapValues { it.value.name },
                            located.timings,
                        )
                        // Reuse this normal locator result; the hint performs no
                        // additional geometry, pixel extraction, OCR, or testimony.
                        synchronized(stateLock) {
                            if (!ended && isEnabled()) departureChecks.observe(frame.bitmap.width, frame.bitmap.height,
                                frame.capturedAtMonotonicTimeNanos, located) { bounds ->
                                frame.canObserve(bounds) && SpeciesCaptureVisibility.canRead(AnchorRegion(
                                    bounds.left.toFloat() / frame.bitmap.width, bounds.top.toFloat() / frame.bitmap.height,
                                    (bounds.right - bounds.left).toFloat() / frame.bitmap.width,
                                    (bounds.bottom - bounds.top).toFloat() / frame.bitmap.height), frame.overlayRegion)
                            }.forEach { side ->
                                match.speciesChecks.verifyAppearance(side, "DEPARTURE", null, frame.capturedAtMonotonicTimeNanos)
                                onDepartureCheck(side, frame.capturedAtMonotonicTimeNanos)
                            }
                        }
                        val returned = probeChargeCameraReturn(match, frame, ownership, located.measurements)
                        val measurements = located.measurements + returned.mapValues { it.value.anchor() }
                        if (recipientWatch.observe(frame.bitmap.width, frame.bitmap.height,
                            frame.capturedAtMonotonicTimeNanos, measurements)) {
                            onBattlefieldReturn(frame.capturedAtMonotonicTimeNanos)
                        }
                        match.observeForecastBattlefield(frame.capturedAtMonotonicTimeNanos,
                            measurements.keys.containsAll(ActivePokemonSide.entries))
                        val path = if (located.timings?.stages?.containsKey(HpBarLocatorStage.RECOVERY_SEARCH) == true)
                            HpOrdinaryReadPath.RECOVERY else HpOrdinaryReadPath.LOCAL
                        publishOrdinary(match, frame, ownership, measurements, path, returned)
                        liveLocation?.recovery?.let { request ->
                            if (returned.isEmpty()) recoveryFrames?.trySend(RecoveryFrame(frame, request, ownership))
                        }
                    }
                } finally {
                    recoveryFrames?.cancel()
                    if (lastEnabled == true) availability(match, false, System.currentTimeMillis())
                }
            }
        }
    }

    private fun probeChargeCameraReturn(
        match: Match, frame: CapturedVisualFrame, ownership: ReadingOwnership,
        normal: Map<ActivePokemonSide, ActiveHpBarMeasurement>,
    ): Map<ActivePokemonSide, CompleteHpBarSample> {
        val b = frame.bitmap
        val at = frame.capturedAtMonotonicTimeNanos
        val pairIsNormal = normal[ActivePokemonSide.PLAYER]?.centerX?.let { it < b.width * .4f } == true &&
            normal[ActivePokemonSide.OPPONENT]?.centerX?.let { it > b.width * .6f } == true
        val request = recipientWatch.returnProbe(b.width, b.height, at, pairIsNormal) ?: return emptyMap()
        // Search a bounded strip of the ordinary camera, not the full frame or a cached bitmap.
        val band = BattleCropBounds(0, b.height * 30 / 100, b.width, b.height * 53 / 100)
        if (band.bottom <= band.top) return emptyMap()
        val pixels = IntArray(b.width * (band.bottom - band.top))
        b.getPixels(pixels, 0, b.width, 0, band.top, b.width, band.bottom - band.top)
        val samples = ChargeCameraReturnHpReader.read(b.width, b.height, at, band, request.cameraAnchor,
            { bounds -> frame.canObserve(bounds) && SpeciesCaptureVisibility.canRead(AnchorRegion(
                bounds.left.toFloat() / b.width, bounds.top.toFloat() / b.height,
                (bounds.right - bounds.left).toFloat() / b.width,
                (bounds.bottom - bounds.top).toFloat() / b.height), frame.overlayRegion) },
            pixels) { x, y -> pixels[(y - band.top) * b.width + x] }
        return synchronized(stateLock) {
            if (ended || activeMatch !== match || !isEnabled() ||
                ActivePokemonSide.entries.any { side ->
                    completeTrack.generation(side) != ownership.complete.getValue(side) ||
                        !terminalWatch.isCurrentGeneration(side, ownership.terminal.getValue(side)) ||
                        lastAppearanceAt[side]?.let { it >= at } != false ||
                        lastPublishedAt[side]?.let { it > at } == true
                } || !recipientWatch.acceptReturnProbe(request, samples)) return@synchronized emptyMap()
            samples.forEach { (side, sample) -> tracker.acceptCameraReturn(side, sample.anchor(), at) }
            chargedImpactWatch.markNormalReturn()
            samples.filterValues { it.verifiedSettledPercent() != null }
        }
    }

    private fun publishOrdinary(
        match: Match, frame: CapturedVisualFrame, ownership: ReadingOwnership,
        measurements: Map<ActivePokemonSide, ActiveHpBarMeasurement>, path: HpOrdinaryReadPath,
        measuredReturn: Map<ActivePokemonSide, CompleteHpBarSample> = emptyMap(),
    ) {
        val learn = tracker.learnsAcquisition && measurements.size == 2 && measuredReturn.isEmpty()
        var playerSample: CompleteHpBarSample? = null
        var opponentSample: CompleteHpBarSample? = null
        measurements.forEach { (side, measurement) ->
            val completeBounds = TrackedTerminalHpBarMeasurer.searchBounds(frame.bitmap.width, frame.bitmap.height, measurement)
            val complete = measuredReturn[side] ?: if (completeBounds != null && frame.canObserve(completeBounds))
                measureCompleteFrame(frame, measurement) else null
            synchronized(stateLock) {
                if (ended || activeMatch !== match || !isEnabled()) return@forEach
                val cues = chargedImpactWatch.cameraCueIds(side, measurement, frame.capturedAtMonotonicTimeNanos)
                if (cues != null && withholdPanBar(match, side, measurement, complete,
                        frame.capturedAtMonotonicTimeNanos, frame.capturedAtWallTimeMillis,
                        frame.bitmap.width, frame.bitmap.height, cues)) return@forEach
                if (complete != null) recordComplete(match, frame, side, complete, ownership.complete.getValue(side), cues.orEmpty())
                // A source-older identity may arrive during the locator's
                // scan. Keep its newer measured geometry for charged HP,
                // while ordinary publication still obeys terminal ownership.
                chargedImpactWatch.seedIfCurrent(side, measurement, frame.bitmap.width, frame.bitmap.height,
                    frame.capturedAtMonotonicTimeNanos, ownership.reference.getValue(side))
                if (!terminalWatch.isCurrentGeneration(side, ownership.terminal.getValue(side))) return@forEach
                if (complete != null && complete.liveColumns > 0 &&
                    chargedImpactWatch.cameraCueIds(side, measurement, frame.capturedAtMonotonicTimeNanos) == null) {
                    if (learn && completeBounds != null && frame.clearForHpOutline(completeBounds) &&
                        completeTrack.generation(side) == ownership.complete.getValue(side)) {
                        if (side == ActivePokemonSide.PLAYER) playerSample = complete else opponentSample = complete
                    }
                    val width = frame.bitmap.width
                    val height = frame.bitmap.height
                    hpLookback.seed(side, width, height, frame.capturedAtMonotonicTimeNanos, complete.anchor(),
                        tracker.hpTerritory(side, frame), frame.geometry?.source)
                }
                terminalWatch.seed(side, measurement, frame.bitmap.width, frame.bitmap.height,
                    frame.capturedAtMonotonicTimeNanos)
                // Freshness limits the next terminal probe, not
                // preservation of these actually captured pixels.
                if (!terminalWatch.canPublishOrdinary(side, frame.capturedAtMonotonicTimeNanos)) return@forEach
                publishMeasurement(match, frame, side, measurement,
                    terminalWatch.snapshotGeneration(side), false, ordinaryPath = path)
            }
        }
        if (learn) tracker.observeOrdinaryPair(frame.capturedAtMonotonicTimeNanos,
            playerSample ?: return, opponentSample ?: return)
    }

    override fun stop() {
        if (lastEnabled == true) activeMatch?.let { availability(it, false, System.currentTimeMillis()) }
        synchronized(stateLock) {
            ended = true
            activeMatch?.hpCropLookback = null
            hpLookback.clear()
            earlyPreparationEpoch++
            terminalWatch.resetAll()
            completeTrack.resetAll()
            chargedImpactWatch.resetAll()
            departureChecks.stop(System.nanoTime())
            recipientWatch.reset(System.nanoTime())
        }
        detachEarlyPreparation?.invoke()
        detachEarlyPreparation = null
        activeMatch?.publishHpObservationDiagnostics(HpDiagnosticSummaryReason.SESSION_STOP)
        activeMatch?.let { terminalSummary(it, "SESSION_STOP") }
        activeMatch = null
        scope?.cancel("Live active HP bars witness stopped")
        scope = null
        synchronized(stateLock) {
            ActivePokemonSide.entries.forEach(tracker::reset)
            lastSpeciesNames.clear()
            lastConfirmedSpeciesNames.clear()
            pendingSwitchAt.clear()
            lastSpeciesAt.clear()
            lastAppearanceAt.clear()
        }
        lastEnabled = false
    }

    private companion object {
        const val MAX_IMPACT_LOOKBACK_ATTEMPTS = 3
    }
}

/** Resolve the HP appearance stamp from identity evidence captured on that frame. */
internal object HpAppearanceBoundary {
    fun startAt(
        previousSpecies: String?,
        species: String,
        observedAt: Long,
        explicitAppearanceAt: Long?,
        entryAnnouncement: Boolean,
        confirmedSwitch: Boolean,
    ): Long? {
        explicitAppearanceAt?.takeIf { it in 0L..observedAt }?.let { return it }
        val speciesChanged = previousSpecies == null || !previousSpecies.equals(species, ignoreCase = true)
        return observedAt.takeIf { entryAnnouncement || speciesChanged || confirmedSwitch }
    }
}

/** Measures border cadence from the live crop without retaining a PNG per frame. */
internal class LiveActiveHpBarBorderCadenceWitness(
    private val frameHub: LiveActiveHpBarFrameHub,
    private val damagedBarSide: ActivePokemonSide,
    override val observerId: ObserverId,
    override val name: String
) : Observer {
    private var scope: CoroutineScope? = null
    private var activeMatch: Match? = null
    private var lastEnabled: Boolean? = null
    private var lastSpeciesName: String? = null
    private val stateLock = Any()
    private val detector = ActiveHpBarBorderPulseDetector()

    override val managesAvailability: Boolean = true

    override fun start(match: Match) {
        if (scope != null) return
        activeMatch = match
        lastEnabled = null
        lastSpeciesName = null
        val sourceId = SourceId(observerId.id)
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                match.articles.collect { article ->
                    when (val payload = article.payload) {
                        is ActivePokemonSpeciesWitnessed -> if (payload.side == damagedBarSide) {
                            synchronized(stateLock) {
                                if (payload.speciesName != lastSpeciesName) {
                                    resetForNextCombatant()
                                    lastSpeciesName = payload.speciesName
                                }
                            }
                        }
                        is SpeciesCheckMeasured -> if (
                            payload.side == damagedBarSide && payload.status == "OPENED" && payload.reason == "EMPTY_HP"
                        ) {
                            synchronized(stateLock) {
                                resetForNextCombatant()
                                lastSpeciesName = null
                            }
                        }
                    }
                }
            }
            witnessScope.launch {
                try {
                    match.custody.submitAvailability(sourceId, true, System.currentTimeMillis())
                    lastEnabled = true
                    frameHub.samples.collect { sample ->
                        if (!sample.fastMoveEvidenceAllowed) {
                            synchronized(stateLock) { detector.reset() }
                            return@collect
                        }
                        val appearance = sample.appearance ?: return@collect
                        val cadence = synchronized(stateLock) {
                            detector.accept(
                                "${observerId.id}:${sample.capturedAtMonotonicTimeNanos}",
                                sample.capturedAtMonotonicTimeNanos,
                                appearance
                            )
                        } ?: return@collect
                        match.custody.submitTestimony(
                            sourceId = sourceId,
                            payload = ActiveHpBarBorderCadenceMeasured(
                                damagedBarSide = damagedBarSide,
                                intervalNanos = cadence.intervalNanos,
                                peakColorDistance = cadence.colorDistanceAtOnset,
                                sampleCount = cadence.baselineSampleCount,
                                peakOrangeFraction = cadence.orangeFractionAtOnset,
                                baselineWhiteFraction = cadence.whiteFractionBeforePulse
                            ),
                            timestamp = sample.capturedAtWallTimeMillis,
                            confidence = cadence.confidence,
                            evidenceReferences = emptyList(),
                            monotonicTimeNanos = sample.capturedAtMonotonicTimeNanos
                        )
                    }
                } finally {
                    if (lastEnabled == true) match.custody.submitAvailability(sourceId, false, System.currentTimeMillis())
                    lastEnabled = false
                }
            }
        }
    }

    override fun stop() {
        if (lastEnabled == true) activeMatch?.custody?.submitAvailability(SourceId(observerId.id), false, System.currentTimeMillis())
        activeMatch = null
        scope?.cancel("Live active HP border cadence witness stopped")
        scope = null
        synchronized(stateLock) { resetForNextCombatant(); lastSpeciesName = null }
        lastEnabled = false
    }

    private fun resetForNextCombatant() = detector.reset()

    companion object {
        fun player(frameHub: LiveActiveHpBarFrameHub) =
            LiveActiveHpBarBorderCadenceWitness(
                frameHub,
                ActivePokemonSide.PLAYER,
                ObserverId(BattleWitnessContracts.playerActiveHpBarBorderCadence.witnessId, ObserverSource.SCREEN_CAPTURE),
                "Player Active HP Bar Border Cadence"
            )

        fun opponent(frameHub: LiveActiveHpBarFrameHub) =
            LiveActiveHpBarBorderCadenceWitness(
                frameHub,
                ActivePokemonSide.OPPONENT,
                ObserverId(BattleWitnessContracts.opponentActiveHpBarBorderCadence.witnessId, ObserverSource.SCREEN_CAPTURE),
                "Opponent Active HP Bar Border Cadence"
            )
    }
}

/** Emits one border-pulse article for each live rising edge. */
internal class LiveActiveHpBarBorderPulseWitness(
    private val frameHub: LiveActiveHpBarFrameHub,
    private val damagedBarSide: ActivePokemonSide,
    override val observerId: ObserverId,
    override val name: String
) : Observer {
    private var scope: CoroutineScope? = null
    private var activeMatch: Match? = null
    private var lastEnabled: Boolean? = null
    private var lastSpeciesName: String? = null
    private val stateLock = Any()
    private val detector = ActiveHpBarBorderPulseDetector()

    override val managesAvailability: Boolean = true

    override fun start(match: Match) {
        if (scope != null) return
        activeMatch = match
        lastEnabled = null
        lastSpeciesName = null
        val sourceId = SourceId(observerId.id)
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                match.articles.collect { article ->
                    when (val payload = article.payload) {
                        is ActivePokemonSpeciesWitnessed -> if (payload.side == damagedBarSide) {
                            synchronized(stateLock) {
                                if (payload.speciesName != lastSpeciesName) {
                                    resetForNextCombatant()
                                    lastSpeciesName = payload.speciesName
                                }
                            }
                        }
                        is SpeciesCheckMeasured -> if (
                            payload.side == damagedBarSide && payload.status == "OPENED" && payload.reason == "EMPTY_HP"
                        ) {
                            synchronized(stateLock) {
                                resetForNextCombatant()
                                lastSpeciesName = null
                            }
                        }
                    }
                }
            }
            witnessScope.launch {
                try {
                    match.custody.submitAvailability(sourceId, true, System.currentTimeMillis())
                    lastEnabled = true
                    frameHub.samples.collect { sample ->
                        if (!sample.fastMoveEvidenceAllowed) {
                            synchronized(stateLock) { detector.reset() }
                            return@collect
                        }
                        val appearance = sample.appearance ?: return@collect
                        val transition = synchronized(stateLock) {
                            detector.acceptTransition(
                                "${observerId.id}:${sample.capturedAtMonotonicTimeNanos}",
                                sample.capturedAtMonotonicTimeNanos,
                                appearance
                            )
                        } ?: return@collect
                        val pulse = transition.pulse
                        match.custody.submitTestimony(
                            sourceId = sourceId,
                            payload = HpBarBorderPulse(
                                barSide = damagedBarSide,
                                status = transition.status,
                                peakColorDistance = pulse?.colorDistanceAtOnset,
                                sampleCount = pulse?.baselineSampleCount,
                                peakOrangeFraction = pulse?.orangeFractionAtOnset,
                                baselineWhiteFraction = pulse?.whiteFractionBeforePulse
                            ),
                            timestamp = sample.capturedAtWallTimeMillis,
                            confidence = pulse?.confidence ?: 1f,
                            evidenceReferences = emptyList(),
                            monotonicTimeNanos = sample.capturedAtMonotonicTimeNanos
                        )
                    }
                } finally {
                    if (lastEnabled == true) match.custody.submitAvailability(sourceId, false, System.currentTimeMillis())
                    lastEnabled = false
                }
            }
        }
    }

    override fun stop() {
        if (lastEnabled == true) activeMatch?.custody?.submitAvailability(SourceId(observerId.id), false, System.currentTimeMillis())
        activeMatch = null
        scope?.cancel("Live active HP border pulse witness stopped")
        scope = null
        synchronized(stateLock) { resetForNextCombatant(); lastSpeciesName = null }
        lastEnabled = false
    }

    private fun resetForNextCombatant() = detector.reset()

    companion object {
        fun player(frameHub: LiveActiveHpBarFrameHub) =
            LiveActiveHpBarBorderPulseWitness(
                frameHub,
                ActivePokemonSide.PLAYER,
                ObserverId(BattleWitnessContracts.playerActiveHpBarBorderPulse.witnessId, ObserverSource.SCREEN_CAPTURE),
                "Player Active HP Bar Border Pulse"
            )

        fun opponent(frameHub: LiveActiveHpBarFrameHub) =
            LiveActiveHpBarBorderPulseWitness(
                frameHub,
                ActivePokemonSide.OPPONENT,
                ObserverId(BattleWitnessContracts.opponentActiveHpBarBorderPulse.witnessId, ObserverSource.SCREEN_CAPTURE),
                "Opponent Active HP Bar Border Pulse"
            )
    }
}

internal data class ActiveHpBarDamageTickMeasurement(
    val beforeFraction: Float,
    val afterFraction: Float,
    val lostFraction: Float,
    val confidence: Float,
    val observedAtNanos: Long,
)

/** Measures one persistent HP-fill decrease without naming its cause. */
internal class ActiveHpBarDamageTickDetector {
    /** Baseline-only handoffs cannot emit damage, even when replacing an older bar. */
    @Synchronized
    fun accept(sample: LiveActiveHpBarSample): ActiveHpBarDamageTickMeasurement? {
        if (!sample.fastMoveEvidenceAllowed || sample.baselineOnly) {
            reset()
            if (sample.baselineOnly) accept(sample.measurement, sample.capturedAtMonotonicTimeNanos, sample.fillColor)
            return null
        }
        return accept(sample.measurement, sample.capturedAtMonotonicTimeNanos, sample.fillColor)
    }

    private var geometryAnchor: ActiveHpBarMeasurement? = null
    private var lastGeometryAt: Long? = null

    /** Reacquire a moved bar without calling the unseen change one attack. */
    @Synchronized
    fun accept(
        bar: ActiveHpBarMeasurement, at: Long, fillColor: HpBarFillColor? = null,
    ): ActiveHpBarDamageTickMeasurement? {
        if (!bar.filledFraction.isFinite() || bar.filledFraction !in 0f..1f) return null
        if (lastGeometryAt?.let { at <= it } == true) return null
        lastGeometryAt = at
        val anchor = geometryAnchor
        val relocated = anchor != null && (
            kotlin.math.abs(bar.centerX - anchor.centerX) > max(4f, anchor.width * .03f) ||
            kotlin.math.abs(bar.width - anchor.width) > max(4f, anchor.width * .10f) ||
            kotlin.math.abs(bar.top - anchor.top) > max((anchor.bottom - anchor.top) * 3f, anchor.width * .20f)
        )
        if (anchor == null) geometryAnchor = bar
        if (relocated) {
            geometryAnchor = bar
            // Reset only at the discontinuity. A later drop at the new position
            // still goes through normal HP settling; do not absorb it into a
            // quarter-second rolling baseline while the player is attacking.
            reacquire(bar.filledFraction, at, bar)
            return null
        }
        return acceptSample(bar.filledFraction, bar.confidence, at, bar.width, bar,
            verifiedEmpty = fillColor == HpBarFillColor.EMPTY)
    }

    private var baselineFraction: Float? = null
    private var baselineMeasurement: ActiveHpBarMeasurement? = null
    private var baselineSupportedAtNanos: Long? = null
    private var baselineSupportCount = 0
    private var pendingAfterFraction: Float? = null
    private var pendingChangedAtNanos: Long? = null
    private var pendingConfidence = 0f
    private var pendingMeasurement: ActiveHpBarMeasurement? = null
    private var pendingSmallLoss = false
    private var pendingSampleCount = 0
    private var lastSampleAtNanos: Long? = null

    @Synchronized
    fun reset() {
        geometryAnchor = null
        lastGeometryAt = null
        baselineFraction = null
        baselineMeasurement = null
        baselineSupportedAtNanos = null
        baselineSupportCount = 0
        clearPending()
        lastSampleAtNanos = null
    }

    @Synchronized
    fun accept(
        filledFraction: Float,
        measurementConfidence: Float,
        monotonicTimeNanos: Long,
        measuredBarWidth: Int? = null,
    ): ActiveHpBarDamageTickMeasurement? = acceptSample(
        filledFraction, measurementConfidence, monotonicTimeNanos, measuredBarWidth, null
    )

    private fun acceptSample(
        filledFraction: Float,
        measurementConfidence: Float,
        monotonicTimeNanos: Long,
        measuredBarWidth: Int?,
        measurement: ActiveHpBarMeasurement?,
        verifiedEmpty: Boolean = false,
    ): ActiveHpBarDamageTickMeasurement? {
        if (!filledFraction.isFinite() || filledFraction !in 0f..1f) return null
        val current = filledFraction
        val lastAt = lastSampleAtNanos
        if (lastAt != null && monotonicTimeNanos <= lastAt) return null
        lastSampleAtNanos = monotonicTimeNanos
        if (lastAt != null && monotonicTimeNanos - lastAt > MAX_SAMPLE_GAP_NANOS) {
            // A gap may contain many fast/charged attacks or a camera cut.
            // Reacquire HP without calling the whole unseen loss one new hit.
            reacquire(current, monotonicTimeNanos, measurement)
            return null
        }
        val baseline = baselineFraction
        if (baseline == null) {
            reacquire(current, monotonicTimeNanos, measurement)
            return null
        }
        // A terminal outline can vanish on the next frame. The separate pixel
        // verifier already required a complete outline and clear dark interior;
        // do not demand a second empty frame as well. Restrict this shortcut to
        // a fresh, settled red-range baseline with unchanged horizontal caps.
        // Camera samples are excluded by the live witness before reaching here.
        // Unverified scalar zeroes retain the ordinary settling requirement.
        val previousBar = baselineMeasurement
        if (verifiedEmpty && current == 0f && baseline > 0f && baseline <= .20f &&
            pendingAfterFraction == null && measurement != null && previousBar != null &&
            lastAt != null && monotonicTimeNanos - lastAt in 1..VERIFIED_EMPTY_MAX_GAP_NANOS &&
            baselineSupportCount >= 2 && baselineSupportedAtNanos?.let {
                monotonicTimeNanos - it in 1..VERIFIED_EMPTY_MAX_GAP_NANOS
            } == true &&
            previousBar.left == measurement.left && previousBar.right == measurement.right &&
            abs((previousBar.bottom - previousBar.top) - (measurement.bottom - measurement.top)) <= 2 &&
            measurement.confidence >= VERIFIED_EMPTY_MIN_CONFIDENCE &&
            previousBar.confidence >= VERIFIED_EMPTY_MIN_CONFIDENCE) {
            beginPending(0f, minOf(previousBar.confidence, measurement.confidence),
                monotonicTimeNanos, measurement)
            val tick = settled(baseline, 0f, monotonicTimeNanos)
            clearPending()
            return tick
        }
        // The same active combatant cannot heal. An orange hit frame or a
        // tracking jump must not reset its baseline and manufacture another hit
        // when the real fill becomes visible again. Entry/species cues reset it.
        // The locator searches three pixels around an end cap, and antialiasing
        // can shift the chosen edge within that range. Such a change
        // was counted as an attack on a full, undamaged Abomasnow in the paired
        // idle test. Express this uncertainty in source pixels, not a fixed HP
        // percentage. Border pulses remain independent evidence for tiny hits.
        val innerWidth = measuredBarWidth?.takeIf { it > 4 }?.let { width ->
            width - 2 * max(2, width / 80)
        }
        if (measurement != null && innerWidth != null &&
            kotlin.math.abs(baseline - current) * innerWidth < .5f) {
            // An unchanged fill can establish the current end caps after entry
            // geometry settles by a pixel. Keep the HP baseline itself: a real
            // rebound or a lower fill must never refresh it into another hit.
            baselineMeasurement = measurement
            baselineSupportedAtNanos = monotonicTimeNanos
            baselineSupportCount = (baselineSupportCount + 1).coerceAtMost(2)
        }
        val minimumLoss = innerWidth?.let {
            max(MIN_DAMAGE_FRACTION, EDGE_UNCERTAINTY_PIXELS / it)
        } ?: MIN_DAMAGE_FRACTION
        if (baseline - current < minimumLoss) {
            // The paired Fire Fang recording contains real, repeated three-pixel
            // plateaus. The scalar uncertainty floor alone swallowed five of
            // them. Only relax it when both end caps still occupy the baseline's
            // exact X positions, so a changed denominator cannot mimic HP loss.
            // Require a longer three-sample plateau; an isolated low edge is not
            // an attack. Y may move with ordinary Pokémon bobbing.
            val stableBounds = measurement != null && baselineMeasurement?.let {
                it.left == measurement.left && it.right == measurement.right
            } == true
            val smallLoss = stableBounds && innerWidth != null &&
                baseline - current >= MIN_DAMAGE_FRACTION &&
                (baseline - current) * innerWidth >= PERSISTENT_SMALL_LOSS_PIXELS
            if (!smallLoss) {
                clearPending()
                return null
            }
            val pending = pendingAfterFraction
            val changedAt = pendingChangedAtNanos
            if (!pendingSmallLoss || pending == null || changedAt == null ||
                kotlin.math.abs(current - pending) > UPDATE_EPSILON) {
                beginPending(current, measurementConfidence, monotonicTimeNanos, measurement, smallLoss = true)
                return null
            }
            pendingSampleCount++
            pendingConfidence = minOf(pendingConfidence, measurementConfidence)
            if (pendingSampleCount < SMALL_LOSS_SAMPLES ||
                monotonicTimeNanos - changedAt < SMALL_LOSS_SETTLE_NANOS) return null
            val tick = settled(baseline, minOf(pending, current), changedAt)
            clearPending()
            return tick
        }

        // A deeper loss must not retroactively certify a small plateau that
        // failed its independent persistence requirement.
        if (pendingSmallLoss) clearPending()
        val pending = pendingAfterFraction
        val changedAt = pendingChangedAtNanos
        if (pending != null && changedAt != null && current < pending - UPDATE_EPSILON &&
            monotonicTimeNanos - changedAt >= SEPARATE_LOSS_NANOS) {
            // A later, lower level confirms the earlier decrease even when
            // capture missed its identical plateau frames. Keep both steps,
            // instead of extending the pending loss until the Pokémon is dead.
            val tick = settled(baseline, pending, changedAt)
            beginPending(current, measurementConfidence, monotonicTimeNanos, measurement)
            return tick
        }
        if (pending == null || kotlin.math.abs(current - pending) > UPDATE_EPSILON) {
            beginPending(current, measurementConfidence, monotonicTimeNanos, measurement)
            return null
        }
        if (changedAt == null) return null
        if (monotonicTimeNanos - changedAt < SETTLE_NANOS) return null

        val tick = settled(baseline, minOf(pending, current), changedAt)
        clearPending()
        return tick
    }

    private fun clearPending() {
        pendingAfterFraction = null
        pendingChangedAtNanos = null
        pendingConfidence = 0f
        pendingMeasurement = null
        pendingSmallLoss = false
        pendingSampleCount = 0
    }

    private fun beginPending(
        after: Float,
        confidence: Float,
        at: Long,
        measurement: ActiveHpBarMeasurement?,
        smallLoss: Boolean = false,
    ) {
        pendingAfterFraction = after
        pendingChangedAtNanos = at
        pendingConfidence = confidence
        pendingMeasurement = measurement
        pendingSmallLoss = smallLoss
        pendingSampleCount = 1
    }

    private fun reacquire(fraction: Float, at: Long, measurement: ActiveHpBarMeasurement?) {
        baselineFraction = fraction
        baselineMeasurement = measurement
        baselineSupportedAtNanos = at.takeIf { measurement != null }
        baselineSupportCount = if (measurement != null) 1 else 0
        clearPending()
        lastSampleAtNanos = at
    }

    private fun settled(before: Float, after: Float, observedAt: Long): ActiveHpBarDamageTickMeasurement {
        val lost = (before - after).coerceIn(0f, 1f)
        baselineFraction = after
        baselineMeasurement = pendingMeasurement
        baselineSupportedAtNanos = observedAt.takeIf { pendingMeasurement != null }
        baselineSupportCount = if (pendingMeasurement != null) 1 else 0
        return ActiveHpBarDamageTickMeasurement(
            beforeFraction = before,
            afterFraction = after,
            lostFraction = lost,
            confidence = (pendingConfidence * (0.75f + lost.coerceAtMost(0.25f))).coerceIn(0f, 0.99f),
            observedAtNanos = observedAt,
        )
    }

    private companion object {
        const val MIN_DAMAGE_FRACTION = 0.006f
        const val EDGE_UNCERTAINTY_PIXELS = 3.5f
        // Half-pixel boundary tolerates fraction rounding for a three-pixel edge.
        const val PERSISTENT_SMALL_LOSS_PIXELS = 2.5f
        const val SMALL_LOSS_SAMPLES = 3
        const val SMALL_LOSS_SETTLE_NANOS = 350_000_000L
        // One fill pixel on the approximately 190 px captured bar is 0.0053.
        const val UPDATE_EPSILON = 0.006f
        const val SETTLE_NANOS = 90_000_000L
        const val SEPARATE_LOSS_NANOS = 350_000_000L
        const val MAX_SAMPLE_GAP_NANOS = 1_250_000_000L
        const val VERIFIED_EMPTY_MAX_GAP_NANOS = 500_000_000L
        const val VERIFIED_EMPTY_MIN_CONFIDENCE = .80f
    }
}

/** Emits one article per settled active-HP loss. */
internal class LiveActiveHpBarDamageTickWitness(
    private val frameHub: LiveActiveHpBarFrameHub,
    private val damagedSide: ActivePokemonSide,
    override val observerId: ObserverId,
    override val name: String
) : Observer {
    private var scope: CoroutineScope? = null
    private var activeMatch: Match? = null
    private var lastEnabled: Boolean? = null
    private var lastSpeciesName: String? = null
    private val stateLock = Any()
    private val detector = ActiveHpBarDamageTickDetector()

    override val managesAvailability: Boolean = true

    override fun start(match: Match) {
        if (scope != null) return
        activeMatch = match
        val sourceId = SourceId(observerId.id)
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                match.articles.collect { article ->
                    when (val payload = article.payload) {
                        is ActivePokemonSpeciesWitnessed -> if (payload.side == damagedSide) {
                            synchronized(stateLock) {
                                if (payload.speciesName != lastSpeciesName) {
                                    detector.reset()
                                    lastSpeciesName = payload.speciesName
                                }
                            }
                        }
                        is SpeciesCheckMeasured -> if (
                            payload.side == damagedSide && payload.status == "OPENED" &&
                            payload.reason == "EMPTY_HP"
                        ) {
                            synchronized(stateLock) {
                                detector.reset()
                                lastSpeciesName = null
                            }
                        }
                    }
                }
            }
            witnessScope.launch {
                try {
                    match.custody.submitAvailability(sourceId, true, System.currentTimeMillis())
                    lastEnabled = true
                    frameHub.samples.collect { sample ->
                        val tick = synchronized(stateLock) { detector.accept(sample) } ?: return@collect
                        match.custody.submitTestimony(
                            sourceId = sourceId,
                            payload = ActiveHpBarDamageTickMeasured(
                                damagedSide = damagedSide,
                                beforeFraction = tick.beforeFraction,
                                afterFraction = tick.afterFraction,
                                lostFraction = tick.lostFraction
                            ),
                            timestamp = sample.capturedAtWallTimeMillis -
                                (sample.capturedAtMonotonicTimeNanos - tick.observedAtNanos) / 1_000_000L,
                            confidence = tick.confidence,
                            evidenceReferences = emptyList(),
                            monotonicTimeNanos = tick.observedAtNanos
                        )
                    }
                } finally {
                    if (lastEnabled == true) match.custody.submitAvailability(sourceId, false, System.currentTimeMillis())
                    lastEnabled = false
                }
            }
        }
    }

    override fun stop() {
        if (lastEnabled == true) activeMatch?.custody?.submitAvailability(SourceId(observerId.id), false, System.currentTimeMillis())
        activeMatch = null
        scope?.cancel("Live active HP damage tick witness stopped")
        scope = null
        synchronized(stateLock) {
            detector.reset()
            lastSpeciesName = null
        }
        lastEnabled = false
    }

    companion object {
        fun player(frameHub: LiveActiveHpBarFrameHub) = LiveActiveHpBarDamageTickWitness(
            frameHub,
            ActivePokemonSide.PLAYER,
            ObserverId(BattleWitnessContracts.playerActiveHpBarDamageTick.witnessId, ObserverSource.SCREEN_CAPTURE),
            "Player Active HP Bar Damage Tick"
        )

        fun opponent(frameHub: LiveActiveHpBarFrameHub) = LiveActiveHpBarDamageTickWitness(
            frameHub,
            ActivePokemonSide.OPPONENT,
            ObserverId(BattleWitnessContracts.opponentActiveHpBarDamageTick.witnessId, ObserverSource.SCREEN_CAPTURE),
            "Opponent Active HP Bar Damage Tick"
        )
    }
}

/** Samples the visual territory surrounding the recipient without retaining a frame. */
internal object FastMoveRecipientVisualSampler {
    private const val GRID_SIZE = 24

    fun bounds(width: Int, height: Int, bar: ActiveHpBarMeasurement): BattleCropBounds? {
        val barWidth = bar.width.coerceAtLeast(1)
        val barHeight = (bar.bottom - bar.top).coerceAtLeast(1)
        val left = (bar.left - barWidth / 2).coerceAtLeast(0)
        val right = (bar.right + barWidth / 2).coerceAtMost(width)
        val top = (bar.top - barWidth / 4).coerceAtLeast(0)
        val bottom = (bar.bottom + max(barWidth * 3 / 2, barHeight * 12)).coerceAtMost(height)
        return if (right > left && bottom > top) BattleCropBounds(left, top, right, bottom) else null
    }

    fun sample(bitmap: Bitmap, bar: ActiveHpBarMeasurement): FastMoveRecipientVisualSample? {
        val region = bounds(bitmap.width, bitmap.height, bar) ?: return null
        val pixels = IntArray(GRID_SIZE * GRID_SIZE)
        for (gridY in 0 until GRID_SIZE) {
            val y = (region.top + ((gridY + .5f) * (region.bottom - region.top) / GRID_SIZE).toInt())
                .coerceIn(0, bitmap.height - 1)
            for (gridX in 0 until GRID_SIZE) {
                val x = (region.left + ((gridX + .5f) * (region.right - region.left) / GRID_SIZE).toInt())
                    .coerceIn(0, bitmap.width - 1)
                pixels[gridY * GRID_SIZE + gridX] = bitmap.getPixel(x, y)
            }
        }
        return FastMoveRecipientVisualSample(pixels, region)
    }
}

internal data class FastMoveRecipientVisualArtifactMeasurement(
    val changedPixelFraction: Float,
    val meanColorDistance: Float,
    val meanRed: Float,
    val meanGreen: Float,
    val meanBlue: Float,
    val centroidX: Float,
    val centroidY: Float,
    val changedSampleCount: Int,
    val confidence: Float,
    val observedAtMonotonicTimeNanos: Long
)

/**
 * Detects the rising edge of a transient color change in the recipient area.
 * It measures the artifact without claiming a move name or elemental type.
 */
internal class FastMoveRecipientVisualArtifactDetector {
    private data class Peak(
        val measurement: FastMoveRecipientVisualArtifactMeasurement,
        val score: Float
    )

    private var baseline: IntArray? = null
    private var transientStartedAtNanos: Long? = null
    private var peak: Peak? = null
    private var lastEmissionNanos: Long? = null
    private var lastSampleNanos: Long? = null
    private var lastBounds: BattleCropBounds? = null

    @Synchronized
    fun reset() {
        baseline = null
        transientStartedAtNanos = null
        peak = null
        lastEmissionNanos = null
        lastSampleNanos = null
        lastBounds = null
    }

    @Synchronized
    fun accept(sample: FastMoveRecipientVisualSample, monotonicTimeNanos: Long): FastMoveRecipientVisualArtifactMeasurement? {
        val previousAt = lastSampleNanos
        if (previousAt != null && monotonicTimeNanos <= previousAt) return null
        if (previousAt != null && monotonicTimeNanos - previousAt > MAX_SAMPLE_GAP_NANOS) reset()
        val beforeBounds = lastBounds
        val bounds = sample.bounds
        if (beforeBounds != null && bounds != null) {
            val tolerance = max(4, (beforeBounds.right - beforeBounds.left) / 12)
            if (abs(bounds.left - beforeBounds.left) > tolerance || abs(bounds.right - beforeBounds.right) > tolerance ||
                abs(bounds.top - beforeBounds.top) > tolerance || abs(bounds.bottom - beforeBounds.bottom) > tolerance) reset()
        }
        lastSampleNanos = monotonicTimeNanos
        lastBounds = bounds
        val earlier = baseline
        if (earlier == null || earlier.size != sample.pixels.size) {
            baseline = sample.pixels.copyOf()
            transientStartedAtNanos = null
            peak = null
            return null
        }

        if (transientStartedAtNanos?.let { monotonicTimeNanos - it >= MAX_TRANSIENT_NANOS } == true) {
            // Even a receding frame arriving at the limit must not promote a
            // long scene change into a completed hit.
            baseline = sample.pixels.copyOf()
            transientStartedAtNanos = null
            peak = null
            return null
        }

        var changed = 0
        var distanceTotal = 0f
        var redTotal = 0f
        var greenTotal = 0f
        var blueTotal = 0f
        var xTotal = 0f
        var yTotal = 0f
        val gridSize = kotlin.math.sqrt(sample.pixels.size.toFloat()).toInt().coerceAtLeast(1)
        sample.pixels.indices.forEach { index ->
            val before = earlier[index]
            val after = sample.pixels[index]
            val red = after ushr 16 and 0xff
            val green = after ushr 8 and 0xff
            val blue = after and 0xff
            val colorDistance = (
                abs(red - (before ushr 16 and 0xff)) +
                    abs(green - (before ushr 8 and 0xff)) +
                    abs(blue - (before and 0xff))
                ) / (255f * 3f)
            if (colorDistance < CHANGED_COLOR_DISTANCE) return@forEach
            changed++
            distanceTotal += colorDistance
            redTotal += red / 255f
            greenTotal += green / 255f
            blueTotal += blue / 255f
            xTotal += (index % gridSize + 0.5f) / gridSize
            yTotal += (index / gridSize + 0.5f) / gridSize
        }
        val fraction = changed.toFloat() / sample.pixels.size
        val meanDistance = if (changed == 0) 0f else distanceTotal / changed
        val score = fraction * meanDistance
        val currentPeak = peak

        val receded = currentPeak != null && (
            fraction <= REARM_FRACTION ||
                meanDistance < MIN_MEAN_COLOR_DISTANCE ||
                score <= currentPeak.score * PEAK_RELEASE_RATIO
            )
        if (receded) {
            baseline = sample.pixels.copyOf()
            transientStartedAtNanos = null
            peak = null
            val observed = currentPeak.measurement
            if (lastEmissionNanos?.let {
                    observed.observedAtMonotonicTimeNanos - it < MIN_EMISSION_INTERVAL_NANOS
                } == true
            ) return null
            lastEmissionNanos = observed.observedAtMonotonicTimeNanos
            return observed
        }

        if (fraction >= ONSET_FRACTION && meanDistance >= MIN_MEAN_COLOR_DISTANCE) {
            if (transientStartedAtNanos == null) transientStartedAtNanos = monotonicTimeNanos
            val measured = FastMoveRecipientVisualArtifactMeasurement(
                changedPixelFraction = fraction,
                meanColorDistance = meanDistance,
                meanRed = redTotal / changed,
                meanGreen = greenTotal / changed,
                meanBlue = blueTotal / changed,
                centroidX = xTotal / changed,
                centroidY = yTotal / changed,
                changedSampleCount = changed,
                confidence = ((fraction / 0.30f) * 0.55f + (meanDistance / 0.45f) * 0.45f).coerceIn(0.20f, 1f),
                observedAtMonotonicTimeNanos = monotonicTimeNanos
            )
            if (currentPeak == null || score > currentPeak.score) peak = Peak(measured, score)
        } else if (currentPeak == null) {
            // A quiet recipient frame is a better baseline for the next transient.
            baseline = sample.pixels.copyOf()
        }

        return null
    }

    private companion object {
        const val CHANGED_COLOR_DISTANCE = 0.12f
        const val ONSET_FRACTION = 0.08f
        const val REARM_FRACTION = 0.035f
        const val MIN_MEAN_COLOR_DISTANCE = 0.16f
        const val PEAK_RELEASE_RATIO = 0.55f
        const val MIN_EMISSION_INTERVAL_NANOS = 300_000_000L
        const val MAX_TRANSIENT_NANOS = 1_500_000_000L
        const val MAX_SAMPLE_GAP_NANOS = 500_000_000L
    }
}

/** Measures one signal: transient visual artifacts near the damaged Pokémon. */
internal class LiveFastMoveRecipientVisualArtifactWitness(
    private val frameHub: LiveActiveHpBarFrameHub,
    private val damagedSide: ActivePokemonSide,
    override val observerId: ObserverId,
    override val name: String
) : Observer {
    override val managesAvailability: Boolean = true
    private var scope: CoroutineScope? = null
    private var activeMatch: Match? = null
    private var lastSpeciesName: String? = null
    private val detector = FastMoveRecipientVisualArtifactDetector()

    override fun start(match: Match) {
        if (scope != null) return
        activeMatch = match
        lastSpeciesName = null
        val sourceId = SourceId(observerId.id)
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                match.articles.collect { article ->
                    val species = article.payload as? ActivePokemonSpeciesWitnessed ?: return@collect
                    if (species.side == damagedSide && species.speciesName != lastSpeciesName) {
                        detector.reset()
                        lastSpeciesName = species.speciesName
                    }
                }
            }
            witnessScope.launch {
                try {
                    match.custody.submitAvailability(sourceId, true, System.currentTimeMillis())
                    frameHub.visualSamples.collect { sample ->
                        if (sample.visual == null) {
                            detector.reset()
                            return@collect
                        }
                        val visual = sample.visual ?: return@collect
                        val measured = detector.accept(visual, sample.capturedAtMonotonicTimeNanos) ?: return@collect
                        val lagNanos = (sample.capturedAtMonotonicTimeNanos - measured.observedAtMonotonicTimeNanos)
                            .coerceAtLeast(0L)
                        match.custody.submitTestimony(
                            sourceId = sourceId,
                            payload = FastMoveRecipientVisualArtifactMeasured(
                                damagedSide = damagedSide,
                                changedPixelFraction = measured.changedPixelFraction,
                                meanColorDistance = measured.meanColorDistance,
                                meanRed = measured.meanRed,
                                meanGreen = measured.meanGreen,
                                meanBlue = measured.meanBlue,
                                centroidX = measured.centroidX,
                                centroidY = measured.centroidY,
                                changedSampleCount = measured.changedSampleCount
                            ),
                            timestamp = sample.capturedAtWallTimeMillis - lagNanos / 1_000_000L,
                            confidence = measured.confidence,
                            evidenceReferences = emptyList(),
                            monotonicTimeNanos = measured.observedAtMonotonicTimeNanos
                        )
                    }
                } finally {
                    match.custody.submitAvailability(sourceId, false, System.currentTimeMillis())
                }
            }
        }
    }

    override fun stop() {
        activeMatch?.custody?.submitAvailability(SourceId(observerId.id), false, System.currentTimeMillis())
        activeMatch = null
        scope?.cancel("Fast move recipient visual artifact witness stopped")
        scope = null
        lastSpeciesName = null
        detector.reset()
    }

    companion object {
        fun player(frameHub: LiveActiveHpBarFrameHub) = LiveFastMoveRecipientVisualArtifactWitness(
            frameHub,
            ActivePokemonSide.PLAYER,
            ObserverId(BattleWitnessContracts.playerFastMoveRecipientVisualArtifact.witnessId, ObserverSource.SCREEN_CAPTURE),
            "Player Fast Move Recipient Visual Artifact"
        )

        fun opponent(frameHub: LiveActiveHpBarFrameHub) = LiveFastMoveRecipientVisualArtifactWitness(
            frameHub,
            ActivePokemonSide.OPPONENT,
            ObserverId(BattleWitnessContracts.opponentFastMoveRecipientVisualArtifact.witnessId, ObserverSource.SCREEN_CAPTURE),
            "Opponent Fast Move Recipient Visual Artifact"
        )
    }
}

/** Measures one signal: elapsed monotonic time between recipient artifacts. */
internal class LiveFastMoveRecipientVisualCadenceWitness(
    private val damagedSide: ActivePokemonSide,
    override val observerId: ObserverId,
    override val name: String
) : Observer {
    override val managesAvailability: Boolean = true
    private var scope: CoroutineScope? = null
    private var activeMatch: Match? = null
    private var previousArticleId: String? = null
    private var previousMonotonicTimeNanos: Long? = null
    private var previousConfidence: Float? = null
    private var lastSpeciesName: String? = null

    override fun start(match: Match) {
        if (scope != null) return
        activeMatch = match
        resetCadence()
        val sourceId = SourceId(observerId.id)
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                try {
                    match.custody.submitAvailability(sourceId, true, System.currentTimeMillis())
                    match.articles.collect { article ->
                        when (val payload = article.payload) {
                            is ActivePokemonSpeciesWitnessed -> if (
                                payload.side == damagedSide && payload.speciesName != lastSpeciesName
                            ) {
                                resetCadence()
                                lastSpeciesName = payload.speciesName
                            }
                            is SpeciesCheckMeasured -> if (
                                payload.side == damagedSide &&
                                payload.status == "OPENED" &&
                                payload.reason == "EMPTY_HP"
                            ) {
                                resetCadence()
                                lastSpeciesName = null
                            }
                            is FastMoveRecipientVisualArtifactMeasured -> if (payload.damagedSide == damagedSide) {
                                val currentNanos = article.monotonicTimeNanos ?: return@collect
                                val priorNanos = previousMonotonicTimeNanos
                                val priorId = previousArticleId
                                val priorConfidence = previousConfidence
                                previousMonotonicTimeNanos = currentNanos
                                previousArticleId = article.id.value
                                previousConfidence = article.confidence
                                if (priorNanos == null || priorId == null || currentNanos <= priorNanos) return@collect
                                match.custody.submitTestimony(
                                    sourceId = sourceId,
                                    payload = FastMoveRecipientVisualCadenceMeasured(
                                        damagedSide = damagedSide,
                                        intervalNanos = currentNanos - priorNanos
                                    ),
                                    timestamp = article.perceivedAt,
                                    confidence = listOfNotNull(priorConfidence, article.confidence).minOrNull(),
                                    evidenceReferences = listOf(priorId, article.id.value),
                                    monotonicTimeNanos = currentNanos
                                )
                            }
                        }
                    }
                } finally {
                    match.custody.submitAvailability(sourceId, false, System.currentTimeMillis())
                }
            }
        }
    }

    override fun stop() {
        activeMatch?.custody?.submitAvailability(SourceId(observerId.id), false, System.currentTimeMillis())
        activeMatch = null
        scope?.cancel("Fast move recipient visual cadence witness stopped")
        scope = null
        resetCadence()
        lastSpeciesName = null
    }

    private fun resetCadence() {
        previousArticleId = null
        previousMonotonicTimeNanos = null
        previousConfidence = null
    }

    companion object {
        fun player() = LiveFastMoveRecipientVisualCadenceWitness(
            ActivePokemonSide.PLAYER,
            ObserverId(BattleWitnessContracts.playerFastMoveRecipientVisualCadence.witnessId, ObserverSource.SCREEN_CAPTURE),
            "Player Fast Move Recipient Visual Cadence"
        )

        fun opponent() = LiveFastMoveRecipientVisualCadenceWitness(
            ActivePokemonSide.OPPONENT,
            ObserverId(BattleWitnessContracts.opponentFastMoveRecipientVisualCadence.witnessId, ObserverSource.SCREEN_CAPTURE),
            "Opponent Fast Move Recipient Visual Cadence"
        )
    }
}
