package com.example.overdex.battle.observation

import android.graphics.Bitmap
import com.example.overdex.battle.custody.RESULT_TRANSITION_VISUAL_SOURCE
import com.example.overdex.battle.custody.ResultTransitionFadeSample
import com.example.overdex.battle.custody.ResultTransitionVisualObserved
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.model.AnchorRegion
import com.example.overdex.model.observation.ObservationInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Measures the middle of frames already published by Droidball. Keeps no bitmaps. */
internal class ResultTransitionVisualWitness(
    private val input: ObservationInput,
    private val phase: () -> DroidballSessionPhase,
    private val onFieldReturn: (Long) -> Unit,
) : Observer {
    override val observerId = ObserverId(RESULT_TRANSITION_VISUAL_SOURCE, ObservationSource.SCREEN_CAPTURE)
    override val name = "Result Transition Visual"
    override val managesAvailability = true
    private var scope: CoroutineScope? = null

    override fun start(match: Match) {
        if (scope != null) return
        val source = SourceId(observerId.id)
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                val detector = ResultTransitionDetector()
                var available: Boolean? = null
                var lastSampleAt: Long? = null
                input.supplyFrames { frame ->
                    val currentPhase = phase()
                    val inBattle = currentPhase == DroidballSessionPhase.BATTLE_ACTIVE
                    // The existing result reader can publish during the return's confirmation.
                    val finishingSample = currentPhase == DroidballSessionPhase.RESULT && detector.hasPendingBlackout
                    val area = ResultTransitionViewport.area
                    val bitmap = frame.bitmap
                    val canSample = (inBattle || finishingSample) &&
                        frame.canObserve(area) && frame.overlayRegion?.let { viewportOverlap(area, it) } != true &&
                        !bitmap.isRecycled && bitmap.config != Bitmap.Config.HARDWARE &&
                        bitmap.width >= ResultTransitionViewport.GRID && bitmap.height >= ResultTransitionViewport.GRID
                    if (available != canSample) {
                        available = canSample
                        match.custody.submitAvailability(source, available, frame.capturedAtWallTimeMillis)
                    }
                    if (!canSample) {
                        detector.reset()
                        lastSampleAt = null
                        return@supplyFrames
                    }
                    val at = frame.capturedAtMonotonicTimeNanos
                    if (lastSampleAt?.let { at - it < SAMPLE_INTERVAL_NANOS } == true) return@supplyFrames
                    lastSampleAt = at
                    val light = ResultTransitionViewport.measure(bitmap)
                    val transition = detector.observe(ResultViewportSample(at, frame.capturedAtWallTimeMillis,
                        light.mean, light.nearBlack), allowNewBlackout = inBattle) ?: return@supplyFrames
                    match.custody.submitTestimony(source, transition.evidence, transition.firstLitWallTimeMillis,
                        confidence = null, evidenceReferences = emptyList(),
                        monotonicTimeNanos = transition.evidence.fieldReturnAtNanos)
                    if (inBattle) onFieldReturn(transition.evidence.fieldReturnAtNanos)
                }
            }
        }
    }

    override fun stop() {
        scope?.cancel()
        scope = null
    }

    private fun viewportOverlap(a: AnchorRegion, b: AnchorRegion): Boolean =
        a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height

    private companion object {
        const val SAMPLE_INTERVAL_NANOS = 28_000_000L
    }
}

internal object ResultTransitionViewport {
    const val GRID = 24
    val area = AnchorRegion(.15f, .37f, .68f, .39f)

    data class Light(val mean: Float, val nearBlack: Boolean)

    fun measure(bitmap: Bitmap): Light {
        var dark = 0
        var brightness = 0
        for (row in 0 until GRID) {
            val y = ((area.y + area.height * (row + .5f) / GRID) * bitmap.height).toInt()
            for (column in 0 until GRID) {
                val x = ((area.x + area.width * (column + .5f) / GRID) * bitmap.width).toInt()
                val pixel = bitmap.getPixel(x, y)
                val r = pixel ushr 16 and 255
                val g = pixel ushr 8 and 255
                val b = pixel and 255
                brightness += (77 * r + 150 * g + 29 * b) shr 8
                if (maxOf(r, g, b) <= 12) dark++
            }
        }
        return Light(brightness.toFloat() / (GRID * GRID), dark * 100 >= 99 * GRID * GRID)
    }
}

internal data class ResultViewportSample(val atNanos: Long, val wallTimeMillis: Long, val mean: Float, val nearBlack: Boolean)

internal data class DetectedResultTransition(
    val evidence: ResultTransitionVisualObserved,
    val firstLitWallTimeMillis: Long,
)

/** Orders a lit field, contiguous near-black samples, and a corroborated return to light. */
internal class ResultTransitionDetector {
    private data class Fade(val start: Long, val samples: List<ResultTransitionFadeSample>)
    private data class Blackout(
        val lastNonBlackAt: Long,
        val startedAt: Long,
        val fade: Fade?,
        var lastBlackAt: Long = startedAt,
        var firstReturn: ResultViewportSample? = null,
    )

    private val field = ArrayDeque<ResultViewportSample>(24)
    private var last: ResultViewportSample? = null
    private var blackout: Blackout? = null
    val hasPendingBlackout: Boolean get() = blackout != null

    fun observe(sample: ResultViewportSample, allowNewBlackout: Boolean = true): DetectedResultTransition? {
        val previous = last
        if (previous != null && sample.atNanos <= previous.atNanos) return null
        if (previous != null && sample.atNanos - previous.atNanos > MAX_SAMPLE_GAP_NANOS) reset()
        last = sample
        if (sample.nearBlack) {
            observeBlack(sample.atNanos, allowNewBlackout)
            return null
        }
        val result = observeLight(sample)
        if (field.size == 24) field.removeFirst()
        field.addLast(sample)
        return result
    }

    fun reset() {
        field.clear()
        last = null
        blackout = null
    }

    private fun observeBlack(at: Long, allowNew: Boolean) {
        val current = blackout
        if (current != null && current.firstReturn == null) {
            if (at - current.startedAt <= MAX_BLACK_NANOS) current.lastBlackAt = at else blackout = null
            return
        }
        // A lit interlude interrupts this dark interval even if it is too short to confirm a return.
        blackout = null
        val lastNonBlack = field.lastOrNull()?.atNanos
        if (allowNew && lastNonBlack != null && at - lastNonBlack <= MAX_SAMPLE_GAP_NANOS &&
            field.any { it.mean >= LIT_MEAN && at - it.atNanos <= LIT_LOOKBACK_NANOS }) {
            blackout = Blackout(lastNonBlack, at, findFade(at))
        }
        field.clear()
    }

    private fun observeLight(sample: ResultViewportSample): DetectedResultTransition? {
        val current = blackout ?: return null
        if (current.lastBlackAt - current.startedAt < MIN_BLACK_NANOS ||
            sample.atNanos - current.lastBlackAt > MAX_RETURN_NANOS) {
            blackout = null
            return null
        }
        if (sample.mean < LIT_MEAN) {
            current.firstReturn = null
            return null
        }
        val first = current.firstReturn
        if (first == null) {
            current.firstReturn = sample
            return null
        }
        blackout = null
        return DetectedResultTransition(
            ResultTransitionVisualObserved(
                lastLitAtNanos = current.lastNonBlackAt,
                blackoutAtNanos = current.startedAt,
                lastBlackAtNanos = current.lastBlackAt,
                fieldReturnAtNanos = first.atNanos,
                fadeStartNanos = current.fade?.start,
                fadeSamples = current.fade?.samples.orEmpty(),
            ),
            first.wallTimeMillis,
        )
    }

    private fun findFade(blackoutAt: Long): Fade? {
        val recent = field.filter { blackoutAt - it.atNanos <= LIT_LOOKBACK_NANOS }
        val peak = recent.maxOfOrNull { it.mean } ?: return null
        // Begin at the last bright plateau and require a sustained decline. A hard cut needs no fade.
        val plateau = recent.indexOfLast { it.mean >= peak * .97f }
        val dimmed = recent.drop(plateau + 1).dropWhile { it.mean > peak * .94f }
        if (dimmed.size < 2 || dimmed.last().atNanos - dimmed.first().atNanos < MIN_FADE_NANOS ||
            dimmed.last().mean > peak * .55f ||
            dimmed.zipWithNext().any { (first, next) -> next.mean > first.mean + 3f }) return null

        val sampleCount = minOf(8, dimmed.lastIndex)
        var alpha = 0f
        val curve = (1..sampleCount).map { index ->
            val point = dimmed[index * dimmed.lastIndex / sampleCount]
            alpha = maxOf(alpha, (1f - point.mean / peak).coerceIn(.001f, .995f))
            ResultTransitionFadeSample(point.atNanos, alpha)
        }
        return Fade(dimmed.first().atNanos, curve)
    }

    private companion object {
        const val LIT_MEAN = 32f
        const val MAX_SAMPLE_GAP_NANOS = 200_000_000L
        const val LIT_LOOKBACK_NANOS = 650_000_000L
        const val MIN_FADE_NANOS = 55_000_000L
        const val MIN_BLACK_NANOS = 120_000_000L
        const val MAX_BLACK_NANOS = 4_000_000_000L
        const val MAX_RETURN_NANOS = 350_000_000L
    }
}
