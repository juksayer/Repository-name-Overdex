package com.example.overdex.battle.observation

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.example.overdex.battle.artifact.CropArtifactStore
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.MatchOutcomeLabelWitnessed
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.data.BattleCalibration
import com.example.overdex.data.observation.OcrWordGeometry
import com.example.overdex.model.BattleResult
import com.example.overdex.model.observation.CapturedVisualFrame
import com.example.overdex.model.observation.ObservationInput
import com.example.overdex.model.observation.OcrTextEvidence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal const val ROCKET_SUMMARY_WITNESS = "ROCKET_VICTORY_SUMMARY_WITNESS"
internal const val GRUNT_DEFEATED_SUMMARY = "GRUNT_DEFEATED_SUMMARY"

/** Reads the rewards summary after the battlefield clears. The crop itself identifies the encounter. */
internal class RocketVictorySummaryWitness(
    private val input: ObservationInput,
    private val calibration: BattleCalibration,
    private val artifactStore: CropArtifactStore,
    private val canReadFrame: (Long) -> Boolean,
) : Observer {
    override val observerId = ObserverId(ROCKET_SUMMARY_WITNESS, ObservationSource.SCREEN_CAPTURE)
    override val name = "Rocket Victory Summary"
    private var scope: CoroutineScope? = null

    override fun start(match: Match) {
        if (scope != null) return
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                var lastProbeAt: Long? = null
                var lastReadAt: Long? = null
                input.supplyFrames { frame ->
                    val at = frame.capturedAtMonotonicTimeNanos
                    if (!canReadFrame(at) ||
                        lastProbeAt?.let { at - it < PANEL_CHECK_INTERVAL_NANOS } == true ||
                        lastReadAt?.let { at - it < OCR_INTERVAL_NANOS } == true
                    ) return@supplyFrames
                    lastProbeAt = at
                    try {
                        val crop = RocketVictorySummary.candidateCrop(calibration, frame) ?: return@supplyFrames
                        try {
                            lastReadAt = at
                            val reading = crop.withOcrPixels { RocketVictorySummary.read(it) }
                            currentCoroutineContext().ensureActive()
                            if (!RocketVictorySummary.matches(reading.rawText) || !canReadFrame(at)) return@supplyFrames
                            val artifact = artifactStore.preservePng(crop.bitmap) ?: return@supplyFrames
                            val wallTime = frame.capturedAtWallTimeMillis
                            val cropReceipt = match.custody.submitTestimony(
                                SourceId("ROCKET_VICTORY_SUMMARY_CAPTURE"),
                                CropCaptured(artifact, crop.provenance), wallTime, null, emptyList(), at,
                            )
                            val cropId = match.awaitRawArticlePublished(cropReceipt.sequenceNumber).id.value
                            val rawReceipt = match.custody.submitTestimony(
                                SourceId("${ROCKET_SUMMARY_WITNESS}_OCR"),
                                RawTestimony(reading.rawText, reading), wallTime, null, listOf(cropId), at,
                            )
                            val rawId = match.awaitRawArticlePublished(rawReceipt.sequenceNumber).id.value
                            if (!canReadFrame(at)) return@supplyFrames
                            match.custody.submitTestimony(
                                SourceId(ROCKET_SUMMARY_WITNESS),
                                MatchOutcomeLabelWitnessed(BattleResult.WIN, reading.rawText,
                                    GRUNT_DEFEATED_SUMMARY, reading, supportingFrameCount = 1),
                                wallTime, null, listOf(cropId, rawId), at,
                            )
                            witnessScope.cancel("Rocket victory summary witnessed")
                        } finally {
                            crop.bitmap.recycle()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.w("RocketVictorySummary", "Could not read the Rocket summary", error)
                    }
                }
            }
        }
    }

    override fun stop() {
        scope?.cancel("Rocket victory summary witness stopped")
        scope = null
    }

    private companion object {
        const val PANEL_CHECK_INTERVAL_NANOS = 350_000_000L
        const val OCR_INTERVAL_NANOS = 1_000_000_000L
    }
}

internal object RocketVictorySummary {
    fun candidateCrop(calibration: BattleCalibration, frame: CapturedVisualFrame): ResolvedBattleCrop? {
        val contract = BattleCropContracts.rocketVictorySummary
        val bitmap = frame.bitmap
        val rect = contract.resolveRect(calibration, bitmap.width, bitmap.height) ?: return null
        if (!frame.canObserve(BattleCropBounds(rect.left, rect.top, rect.right, rect.bottom))) return null
        // Sample the light card before allocating a crop or scheduling OCR.
        var light = 0
        for (row in 1..3) for (column in 1..5) {
            val pixel = bitmap.getPixel(rect.left + rect.width() * column / 6, rect.top + rect.height() * row / 4)
            val red = Color.red(pixel)
            val green = Color.green(pixel)
            val blue = Color.blue(pixel)
            if (minOf(red, green, blue) >= 225 && maxOf(red, green, blue) - minOf(red, green, blue) <= 30) light++
        }
        return if (light >= 10) contract.resolve(calibration, frame) else null
    }

    suspend fun read(bitmap: Bitmap): OcrTextEvidence =
        OcrWordGeometry.read(bitmap, bitmap, 0, "RAW", null, null, urgent = true)

    fun matches(text: String): Boolean {
        val labels = text.lineSequence().map { line -> line.uppercase().filter(Char::isLetter) }.toSet()
        return "SUMMARY" in labels && "GRUNTDEFEATED" in labels
    }
}
