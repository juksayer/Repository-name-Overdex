package com.example.overdex.battle.observation

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.example.overdex.battle.artifact.CropArtifactStore
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.data.observation.OcrPriority
import com.example.overdex.data.observation.SharedLatinTextRecognizer
import com.example.overdex.model.AnchorRegion
import com.example.overdex.model.observation.ObservationInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Only schedules OCR. Similar colors are not evidence of a shield choice. */
internal object LowerShieldChoiceProbe {
    const val SOURCE = "LOWER_SHIELD_CHOICE_WITNESS"
    const val CROP = "LowerShieldChoiceCrop"
    const val MAX_AGE_NANOS = 2_500_000_000L
    val textRegion = AnchorRegion(.105f, .700f, .790f, .066f)
    val iconRegion = AnchorRegion(.466f, .800f, .068f, .074f)
    private val xs = floatArrayOf(.47f, .49f, .51f, .53f)
    private val high = floatArrayOf(.805f, .825f)
    private val low = floatArrayOf(.850f, .870f)
    private val exact = Regex("""Attack\s+incoming!?\s+Use\s+a\s+Protect\s+Shield\??""", RegexOption.IGNORE_CASE)

    fun isExactPrompt(text: String) = exact.matches(text.trim())

    fun buttonCandidate(width: Int, height: Int, argb: (Int, Int) -> Int): Boolean {
        if (width < 320 || height < 480) return false
        fun matches(ys: FloatArray, brighter: Boolean): Int {
            var count = 0
            for (y in ys) for (x in xs) {
                val p = argb((x * width).roundToInt(), (y * height).roundToInt())
                val r = (p shr 16) and 255
                val g = (p shr 8) and 255
                val b = p and 255
                if (if (brighter) r >= 190 && b >= 205 && r-g >= 35 && b-g >= 45
                    else b >= 190 && b-r >= 25 && b-g >= 25) count++
            }
            return count
        }
        return matches(high, true) >= 6 && matches(low, false) >= 6
    }
}

/** At most two attempts in one visible choice episode, none for ordinary frames. */
internal class LowerShieldChoiceCadence {
    private var lastProbe = Long.MIN_VALUE
    private var firstAbsent: Long? = null
    private var lastAttempt: Long? = null
    private var attempts = 0
    private var accepted = false

    fun sample(at: Long): Boolean {
        if (at < 0L || lastProbe != Long.MIN_VALUE && at - lastProbe < 160_000_000L) return false
        lastProbe = at
        return true
    }

    fun allowRead(at: Long, candidate: Boolean): Boolean {
        if (!candidate) {
            if (firstAbsent == null) firstAbsent = at
            if (at - firstAbsent!! >= 400_000_000L) {
                attempts = 0
                accepted = false
                lastAttempt = null
            }
            return false
        }
        firstAbsent = null
        if (accepted || attempts >= 2 || lastAttempt?.let { at - it < 300_000_000L } == true) return false
        attempts++
        lastAttempt = at
        return true
    }

    val firstAttempt: Boolean get() = attempts == 1
    fun accept() { accepted = true }
}

/** Observes the positive lower shield-choice dialogue, not shield expenditure. */
internal class LowerShieldChoiceWitness(
    private val input: ObservationInput,
    private val store: CropArtifactStore,
    private val live: () -> Boolean,
) : Observer {
    override val observerId = ObserverId(LowerShieldChoiceProbe.SOURCE, ObservationSource.SCREEN_CAPTURE)
    override val name = "Lower Shield Choice"
    override val managesAvailability = true
    private val source = SourceId(observerId.id)
    private var scope: CoroutineScope? = null

    override fun start(match: Match) {
        if (scope != null) return
        val cadence = LowerShieldChoiceCadence()
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { workers ->
            workers.launch {
                input.supplyFrames { frame ->
                    if (!live() || match.hasRecordedResult()) return@supplyFrames
                    val at = frame.capturedAtMonotonicTimeNanos
                    if (!cadence.sample(at)) return@supplyFrames
                    val bitmap = frame.bitmap
                    val overlay = frame.overlayRegion
                    val region = LowerShieldChoiceProbe.iconRegion
                    val unobscuredIcon = overlay == null ||
                        overlay.x >= region.x + region.width || overlay.x + overlay.width <= region.x ||
                        overlay.y >= region.y + region.height || overlay.y + overlay.height <= region.y
                    val candidate = unobscuredIcon && frame.canObserve(region) &&
                        LowerShieldChoiceProbe.buttonCandidate(bitmap.width, bitmap.height, bitmap::getPixel)
                    if (!cadence.allowRead(at, candidate) || !frame.canObserve(LowerShieldChoiceProbe.textRegion)) return@supplyFrames
                    val crop = BattleCropResolver.resolve(LowerShieldChoiceProbe.CROP, LowerShieldChoiceProbe.textRegion, bitmap)
                        ?: return@supplyFrames
                    try {
                        // Conservative: our own overlay must not contribute any text to this cue.
                        if (crop.provenance.overlayBounds(frame.overlayRegion) != null) return@supplyFrames
                        val reading = SharedLatinTextRecognizer.withReadingTurn(OcrPriority.TRANSIENT) { read ->
                            if (!live() || System.nanoTime() - at !in 0..1_200_000_000L) return@withReadingTurn null
                            // Start with the bright-on-dark transform used in the saved-pixel test.
                            // A second frame may try native pixels if the first read did not agree.
                            if (!cadence.firstAttempt) read(crop.bitmap) else {
                                val prepared = thresholdShieldPrompt(crop.bitmap)
                                try { read(prepared) } finally { prepared.recycle() }
                            }
                        } ?: return@supplyFrames
                        val recognized = System.nanoTime()
                        if (!LowerShieldChoiceProbe.isExactPrompt(reading.text) ||
                            recognized - at !in 0..LowerShieldChoiceProbe.MAX_AGE_NANOS ||
                            !live() || match.hasRecordedResult()) return@supplyFrames
                        val words = reading.textBlocks.flatMap { it.lines }.flatMap { it.elements }
                        if (words.isEmpty() || words.any {
                            val b = it.boundingBox
                            b == null || b.left < 0 || b.top < 0 ||
                                b.right > crop.bitmap.width || b.bottom > crop.bitmap.height ||
                                b.width() <= 0 || b.height() <= 0
                        }) return@supplyFrames
                        val artifact = withContext(Dispatchers.IO) { store.preservePng(crop.bitmap) } ?: return@supplyFrames
                        if (!live() || match.hasRecordedResult() ||
                            System.nanoTime() - at !in 0..LowerShieldChoiceProbe.MAX_AGE_NANOS) return@supplyFrames
                        val wall = frame.capturedAtWallTimeMillis
                        val receipt = match.custody.submitTestimony(source, CropCaptured(artifact, crop.provenance),
                            wall, null, emptyList(), at)
                        val dispatched = match.offerLowerShieldChoice(receipt, reading.text, recognized)
                        cadence.accept()
                        match.custody.submitTestimony(source, RawTestimony(reading.text.trim()),
                            wall, null, listOf(match.announcementEvidenceId(receipt).value), at)
                        Log.i("SHIELD_CHOICE_TRACE", "frame=$at recognized=$recognized dispatch=${System.nanoTime()} " +
                            "elapsedMs=${(recognized-at)/1_000_000} scheduled=$dispatched")
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        Log.w("SHIELD_CHOICE_TRACE", "Lower choice frame unreadable", failure)
                    } finally {
                        if (crop.bitmap !== bitmap) crop.bitmap.recycle()
                    }
                }
            }
        }
    }

    override fun stop() {
        scope?.cancel()
        scope = null
    }
}

/** Derived pixels are for the reader only. The archived crop remains unmodified. */
private fun thresholdShieldPrompt(source: Bitmap): Bitmap {
    val w = source.width
    val h = source.height
    val pixels = IntArray(w * h)
    source.getPixels(pixels, 0, w, 0, 0, w, h)
    for (i in pixels.indices) {
        val p = pixels[i]
        val luminance = (299 * ((p shr 16) and 255) + 587 * ((p shr 8) and 255) +
            114 * (p and 255) + 500) / 1000
        pixels[i] = if (luminance >= 181) Color.BLACK else Color.WHITE
    }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}
