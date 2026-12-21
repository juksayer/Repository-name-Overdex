package com.example.overdex.battle.observation

import android.graphics.Bitmap
import android.util.Log
import com.example.overdex.battle.artifact.FileCropArtifactStore
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActiveHpBarDamageTickMeasured
import com.example.overdex.battle.custody.ApertureStatus
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.FastMoveRecipientVisualArtifactMeasured
import com.example.overdex.battle.custody.FastMoveUseObserved
import com.example.overdex.battle.custody.HpBarBorderPulse
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.timeline.observer.ObservationSource as ObserverSource
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.data.BattleCalibration
import com.example.overdex.data.observation.SharedLatinTextRecognizer
import com.example.overdex.model.observation.ObservationInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

private data class LiveHpEffectivenessCrop(
    val resolved: ResolvedBattleCrop,
    val cueArticleId: String?,
    val capturedAtWallTimeMillis: Long,
    val capturedAtMonotonicTimeNanos: Long,
)

/**
 * Reads the effectiveness phrase immediately above one tracked HP bar. The
 * text strip is sampled independently while combat is live; damage cues only
 * increase its sampling rate. Only a positively recognized source crop is
 * retained, so routine OCR does not turn every frame into another PNG.
 */
internal class LiveHpEffectivenessTextWitness(
    private val input: ObservationInput,
    private val calibration: BattleCalibration,
    private val artifactStore: FileCropArtifactStore,
    private val crop: BattleCropContract,
    private val damagedSide: ActivePokemonSide,
    private val isEnabled: () -> Boolean,
    private val frameHub: LiveActiveHpBarFrameHub,
    override val observerId: ObserverId,
    override val name: String,
) : Observer {
    override val managesAvailability: Boolean = true

    private var scope: CoroutineScope? = null
    private var activeMatch: Match? = null
    private var sampleChannel: Channel<LiveHpEffectivenessCrop>? = null
    private val sampling = HpEffectivenessTextSamplingState()
    private val lastEmittedAtByReading = ConcurrentHashMap<String, Long>()

    override fun start(match: Match) {
        if (scope != null) return
        activeMatch = match
        reset()
        val textSourceId = SourceId(
            if (damagedSide == ActivePokemonSide.PLAYER) {
                FastMoveEffectivenessSources.PLAYER_TEXT
            } else {
                FastMoveEffectivenessSources.OPPONENT_TEXT
            }
        )
        val captureSourceId = SourceId(
            if (damagedSide == ActivePokemonSide.PLAYER) {
                FastMoveEffectivenessSources.PLAYER_CAPTURE
            } else {
                FastMoveEffectivenessSources.OPPONENT_CAPTURE
            }
        )
        val samples = Channel<LiveHpEffectivenessCrop>(
            capacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
            onUndeliveredElement = { it.resolved.bitmap.recycle() },
        )
        sampleChannel = samples

        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                match.articles.collect { article ->
                    val cueMatchesSide = when (val payload = article.payload) {
                        is HpBarBorderPulse ->
                            payload.barSide == damagedSide && payload.status == ApertureStatus.PRESENT
                        is ActiveHpBarDamageTickMeasured -> payload.damagedSide == damagedSide
                        is FastMoveRecipientVisualArtifactMeasured -> payload.damagedSide == damagedSide
                        is FastMoveUseObserved -> payload.damagedSide == damagedSide
                        else -> false
                    }
                    if (!cueMatchesSide) return@collect
                    sampling.observeCue(article.id.value, article.monotonicTimeNanos ?: return@collect)
                }
            }
            witnessScope.launch(Dispatchers.Default) {
                match.custody.submitAvailability(textSourceId, true, System.currentTimeMillis())
                input.supplyFrames { frame ->
                    if (!isEnabled()) return@supplyFrames
                    val capturedAt = frame.capturedAtMonotonicTimeNanos
                    val barSample = frameHub.latestSample() ?: return@supplyFrames
                    val request = sampling.request(barSample, capturedAt) ?: return@supplyFrames
                    val hpRegionBounds = if (barSample.sourceWidth != null) {
                        if (barSample.sourceWidth != frame.bitmap.width || barSample.sourceHeight != frame.bitmap.height) return@supplyFrames
                        BattleCropBounds(0, 0, frame.bitmap.width, frame.bitmap.height)
                    } else {
                        crop.bounds(calibration, frame) ?: return@supplyFrames
                    }
                    val resolved = HpEffectivenessTextCropper.crop(
                        sourceFrame = frame.bitmap,
                        statusBarBottomPx = frame.statusBarBottomPx,
                        hpRegionBounds = hpRegionBounds,
                        measurement = barSample.measurement,
                        cropName = if (damagedSide == ActivePokemonSide.PLAYER) {
                            "PlayerHpEffectivenessTextCrop"
                        } else {
                            "OpponentHpEffectivenessTextCrop"
                        },
                    )?.withHudRegion(frame.overlayRegion) ?: return@supplyFrames
                    if (!frame.canObserve(resolved.provenance.bounds)) {
                        resolved.bitmap.recycle()
                        return@supplyFrames
                    }
                    sampling.queued(capturedAt)
                    val result = samples.trySend(
                        LiveHpEffectivenessCrop(
                            resolved = resolved,
                            cueArticleId = request.cueArticleId,
                            capturedAtWallTimeMillis = frame.capturedAtWallTimeMillis,
                            capturedAtMonotonicTimeNanos = capturedAt,
                        )
                    )
                    if (result.isFailure) resolved.bitmap.recycle()
                }
            }
            witnessScope.launch(Dispatchers.IO) {
                for (sample in samples) {
                    try {
                        val candidates = sample.resolved.withOcrPixels { pixels ->
                            val directText = SharedLatinTextRecognizer.readText(pixels)
                            val directReading = FastMoveEffectivenessTextResolver.resolve(directText)
                            if (directReading != null || sample.cueArticleId == null) {
                                listOf(directText).map(String::trim).filter(String::isNotBlank)
                            } else {
                                // The second OCR pass is valuable around a witnessed
                                // hit, but running it continuously on two HP bars
                                // starves the shared OCR lane and makes live evidence
                                // arrive seconds after a switch.
                                AnnouncementRecognizer.recognizeCandidates(
                                    pixels,
                                    directText = directText,
                                )
                            }
                        }
                        for (text in candidates) {
                            val reading = FastMoveEffectivenessTextResolver.resolve(text)
                            val readingKey = reading?.effectiveness?.name ?: "RAW:$text"
                            val lastReadingAt = lastEmittedAtByReading[readingKey]
                            if (lastReadingAt != null &&
                                sample.capturedAtMonotonicTimeNanos - lastReadingAt < REPEAT_SUPPRESSION_NANOS
                            ) continue

                            val cueReferences = listOfNotNull(sample.cueArticleId)
                            var rawReferences = cueReferences
                            if (reading != null) {
                                val artifact = artifactStore.preservePng(sample.resolved.bitmap)
                                if (artifact != null) {
                                    val cropAccepted = match.custody.submitTestimony(
                                        sourceId = captureSourceId,
                                        payload = CropCaptured(artifact, sample.resolved.provenance),
                                        timestamp = sample.capturedAtWallTimeMillis,
                                        confidence = null,
                                        evidenceReferences = cueReferences,
                                        monotonicTimeNanos = sample.capturedAtMonotonicTimeNanos,
                                    )
                                    // Compact archives follow article IDs. The receipt can cite
                                    // the same crop immediately, even before Timeline publication.
                                    rawReferences = cueReferences + match.acceptedLiveEvidenceArticle(cropAccepted).id.value
                                }
                            }
                            lastEmittedAtByReading[readingKey] = sample.capturedAtMonotonicTimeNanos
                            match.custody.submitTestimony(
                                sourceId = textSourceId,
                                payload = RawTestimony(text),
                                timestamp = sample.capturedAtWallTimeMillis,
                                confidence = reading?.confidence,
                                evidenceReferences = rawReferences,
                                monotonicTimeNanos = sample.capturedAtMonotonicTimeNanos,
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.w("HP_EFFECTIVENESS_TEXT", "Recognition failed for $damagedSide", error)
                    } finally {
                        sample.resolved.bitmap.recycle()
                    }
                }
            }
        }
    }

    override fun stop() {
        activeMatch?.custody?.submitAvailability(
            SourceId(observerId.id),
            false,
            System.currentTimeMillis(),
        )
        activeMatch = null
        scope?.cancel("Live HP effectiveness text witness stopped")
        scope = null
        sampleChannel?.cancel()
        sampleChannel = null
        reset()
    }

    private fun reset() {
        sampling.reset()
        lastEmittedAtByReading.clear()
    }

    companion object {
        private const val REPEAT_SUPPRESSION_NANOS = 650_000_000L

        fun player(
            input: ObservationInput,
            calibration: BattleCalibration,
            artifactStore: FileCropArtifactStore,
            isEnabled: () -> Boolean,
            frameHub: LiveActiveHpBarFrameHub,
        ) = LiveHpEffectivenessTextWitness(
            input,
            calibration,
            artifactStore,
            BattleCropContracts.playerHpEvidence,
            ActivePokemonSide.PLAYER,
            isEnabled,
            frameHub,
            ObserverId(FastMoveEffectivenessSources.PLAYER_TEXT, ObserverSource.SCREEN_CAPTURE),
            "Player HP Effectiveness Text",
        )

        fun opponent(
            input: ObservationInput,
            calibration: BattleCalibration,
            artifactStore: FileCropArtifactStore,
            isEnabled: () -> Boolean,
            frameHub: LiveActiveHpBarFrameHub,
        ) = LiveHpEffectivenessTextWitness(
            input,
            calibration,
            artifactStore,
            BattleCropContracts.opponentHpEvidence,
            ActivePokemonSide.OPPONENT,
            isEnabled,
            frameHub,
            ObserverId(FastMoveEffectivenessSources.OPPONENT_TEXT, ObserverSource.SCREEN_CAPTURE),
            "Opponent HP Effectiveness Text",
        )
    }
}

/** Controls OCR eligibility without holding a source frame or a cropped bitmap. */
internal class HpEffectivenessTextSamplingState {
    data class Request(val cueArticleId: String?)

    private var cueAtNanos = Long.MIN_VALUE
    private var currentCueId: String? = null
    private var lastQueuedNanos = Long.MIN_VALUE
    private var excludedThroughNanos = Long.MIN_VALUE

    @Synchronized
    fun observeCue(articleId: String, at: Long) {
        if (at <= excludedThroughNanos || at < cueAtNanos) return
        currentCueId = articleId
        cueAtNanos = at
    }

    @Synchronized
    fun request(barSample: LiveActiveHpBarSample, capturedAt: Long): Request? {
        // The HP and OCR collectors may receive different frames in either order.
        if (barSample.capturedAtMonotonicTimeNanos > capturedAt) return null
        if (!barSample.fastMoveEvidenceAllowed) {
            // Check before throttling: even an intervening charge-camera frame
            // must invalidate the old hit cue. Its SUPER EFFECTIVE text belongs
            // to the charged move and must never enter the Fast Move OCR lane.
            excludedThroughNanos = maxOf(excludedThroughNanos, capturedAt,
                barSample.capturedAtMonotonicTimeNanos)
            cueAtNanos = Long.MIN_VALUE
            currentCueId = null
            lastQueuedNanos = Long.MIN_VALUE
            return null
        }
        if (capturedAt <= excludedThroughNanos ||
            capturedAt - barSample.capturedAtMonotonicTimeNanos > MAX_BAR_LOCK_AGE_NANOS
        ) return null
        val inBurst = currentCueId != null && capturedAt - cueAtNanos in 0..BURST_WINDOW_NANOS
        val interval = if (inBurst) BURST_SAMPLE_INTERVAL_NANOS else CONTINUOUS_SAMPLE_INTERVAL_NANOS
        if (lastQueuedNanos != Long.MIN_VALUE && capturedAt - lastQueuedNanos < interval) return null
        return Request(currentCueId.takeIf { inBurst })
    }

    @Synchronized
    fun queued(at: Long) {
        lastQueuedNanos = at
    }

    @Synchronized
    fun reset() {
        cueAtNanos = Long.MIN_VALUE
        currentCueId = null
        lastQueuedNanos = Long.MIN_VALUE
        excludedThroughNanos = Long.MIN_VALUE
    }

    private companion object {
        const val BURST_WINDOW_NANOS = 600_000_000L
        const val BURST_SAMPLE_INTERVAL_NANOS = 100_000_000L
        const val CONTINUOUS_SAMPLE_INTERVAL_NANOS = 200_000_000L
        const val MAX_BAR_LOCK_AGE_NANOS = 500_000_000L
    }
}

/** Builds the moving OCR strip from the HP bar position already tracked live. */
internal object HpEffectivenessTextCropper {
    fun crop(
        sourceFrame: Bitmap,
        hpRegionBounds: BattleCropBounds,
        measurement: ActiveHpBarMeasurement,
        cropName: String,
        statusBarBottomPx: Int = 0,
    ): ResolvedBattleCrop? {
        val bounds = resolveBounds(
            sourceWidth = sourceFrame.width,
            sourceHeight = sourceFrame.height,
            hpRegionBounds = hpRegionBounds,
            measurement = measurement,
        ) ?: return null
        return try {
            ResolvedBattleCrop(
                provenance = BattleCropProvenance(
                    cropName = cropName,
                    sourceWidth = sourceFrame.width,
                    sourceHeight = sourceFrame.height,
                    bounds = bounds,
                    statusBarRows = (statusBarBottomPx - bounds.top).coerceIn(0, bounds.bottom - bounds.top),
                ),
                bitmap = Bitmap.createBitmap(
                    sourceFrame,
                    bounds.left,
                    bounds.top,
                    bounds.right - bounds.left,
                    bounds.bottom - bounds.top,
                ),
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    internal fun resolveBounds(
        sourceWidth: Int,
        sourceHeight: Int,
        hpRegionBounds: BattleCropBounds,
        measurement: ActiveHpBarMeasurement,
    ): BattleCropBounds? {
        if (sourceWidth <= 0 || sourceHeight <= 0 || measurement.width <= 0 ||
            hpRegionBounds.left < 0 || hpRegionBounds.top < 0 ||
            hpRegionBounds.right > sourceWidth || hpRegionBounds.bottom > sourceHeight ||
            hpRegionBounds.right <= hpRegionBounds.left || hpRegionBounds.bottom <= hpRegionBounds.top
        ) return null
        val barHeight = (measurement.bottom - measurement.top).coerceAtLeast(1)
        val horizontalPadding = max(12, (measurement.width * 0.35f).roundToInt())
        val textHeight = max(32, barHeight * 4)
        val globalBarLeft = hpRegionBounds.left + measurement.left
        val globalBarTop = hpRegionBounds.top + measurement.top
        val globalBarRight = hpRegionBounds.left + measurement.right
        val left = (globalBarLeft - horizontalPadding).coerceAtLeast(0)
        val right = (globalBarRight + horizontalPadding).coerceAtMost(sourceWidth)
        val bottom = (globalBarTop + max(2, barHeight / 4)).coerceIn(0, sourceHeight)
        val top = (bottom - textHeight).coerceAtLeast(0)
        return BattleCropBounds(left, top, right, bottom).takeIf {
            it.right - it.left >= 32 && it.bottom - it.top >= 16
        }
    }
}
