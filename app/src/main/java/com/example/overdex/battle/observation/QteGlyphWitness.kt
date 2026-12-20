package com.example.overdex.battle.observation

import android.graphics.Bitmap
import android.util.Log
import com.example.overdex.battle.artifact.CropArtifactStore
import com.example.overdex.battle.custody.AttackIncoming
import com.example.overdex.battle.custody.ChargeMoveUsedAnnounced
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.GetReadyWitnessed
import com.example.overdex.battle.custody.MatchEnded
import com.example.overdex.battle.custody.ObservationRestartedByUser
import com.example.overdex.battle.custody.ObservationSessionStoppedByUser
import com.example.overdex.battle.custody.QteMoveTypeWitnessed
import com.example.overdex.battle.custody.ScreenIgnoredByUser
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.data.BattleCalibration
import com.example.overdex.data.QteGlyphCrop
import com.example.overdex.data.qteGlyphRegion
import com.example.overdex.model.PokemonType
import com.example.overdex.model.observation.ObservationInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Measures a player QTE glyph only. Charge ownership, name, impact and grade are separate evidence. */
internal class QteGlyphWitness(
    private val input: ObservationInput,
    private val calibration: () -> BattleCalibration,
    private val artifacts: CropArtifactStore,
) : Observer {
    override val name = "QTE Move Type"
    override val observerId = ObserverId("QTE_GLYPH_WITNESS", ObservationSource.SCREEN_CAPTURE)
    private val source = SourceId(observerId.id)
    private var scope: CoroutineScope? = null
    private var detach: (() -> Unit)? = null
    private var episode: QteGlyphEpisode? = null

    override fun start(match: Match) {
        if (scope != null) return
        val reader = PokemonGoTypeIconMatcher.qteReader ?: return
        val gate = QteGlyphEpisode(match.processingDiagnostics?.qteGlyph).also { it.begin() }
        episode = gate
        detach = match.acceptedChargeCapturePreparation.attach(AcceptedChargeCaptureConsumer.QTE_GLYPH) { cue ->
            when (cue.kind) {
                AcceptedChargeCaptureCueKind.GET_READY -> gate.ready(cue.capturedAtNanos, cue.cropArticleId)
                AcceptedChargeCaptureCueKind.ATTACK_INCOMING -> gate.close(cue.capturedAtNanos)
                AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS -> gate.grade(cue.capturedAtNanos, cue.cropArticleId, cue.grade)
            }
        }
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { observerScope ->
            observerScope.launch {
                match.articles.collect { article ->
                    val at = article.monotonicTimeNanos ?: return@collect
                    when (article.payload) {
                        GetReadyWitnessed -> gate.ready(at, article.id.value)
                        ChargeMoveUsedAnnounced, AttackIncoming -> gate.close(at)
                        is MatchEnded, ScreenIgnoredByUser, ObservationSessionStoppedByUser -> gate.stop()
                        ObservationRestartedByUser -> gate.begin(at)
                    }
                }
            }
            observerScope.launch {
                var previousWindow: QteGlyphEpisode.Window? = null
                var regions = QteGlyphCrop.entries.associateWith { it.defaultRegion }
                input.supplyFrames { frame ->
                    val at = frame.capturedAtMonotonicTimeNanos
                    val window = gate.permit(at, frame.publication?.streamId, frame.publication?.sequenceNumber) ?: return@supplyFrames
                    try {
                        val layout = frame.geometry?.layout
                        if (layout != null) {
                            regions = layout.glyphs
                        } else if (window !== previousWindow) {
                            val current = calibration()
                            regions = QteGlyphCrop.entries.associateWith(current::qteGlyphRegion)
                            previousWindow = window
                        }
                        val bitmap = frame.bitmap
                        val width = minOf(bitmap.width, QteGlyphReader.FRAME_WIDTH)
                        val height = (bitmap.height.toDouble() * width / bitmap.width).roundToInt().coerceAtLeast(1)
                        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
                        val pixels = IntArray(width * height)
                        try { scaled.getPixels(pixels, 0, width, 0, 0, width, height) }
                        finally { if (scaled !== bitmap) scaled.recycle() }
                        val found = reader.read(TypeIconPixels(width, height, pixels), regions,
                            listOfNotNull(frame.overlayRegion, frame.retainedBadgeRegion)) ?: return@supplyFrames
                        val confirmed = gate.record(window, at, found.glyph) ?: return@supplyFrames
                        val retained = BattleCropResolver.resolve("QteGlyph:${found.crop.label}", found.bubbleRegion, bitmap)
                            ?: return@supplyFrames
                        val artifact = try { withContext(Dispatchers.IO) { artifacts.preservePng(retained.bitmap) } }
                            finally { if (retained.bitmap !== bitmap) retained.bitmap.recycle() }
                        if (artifact == null) return@supplyFrames
                        val wall = frame.capturedAtWallTimeMillis
                        val cropReceipt = match.custody.submitTestimony(source, CropCaptured(artifact, retained.provenance),
                            wall, null, emptyList(), at)
                        val cropId = match.awaitRawArticlePublished(cropReceipt.sequenceNumber).id.value
                        match.custody.submitTestimony(source,
                            QteMoveTypeWitnessed(PokemonType.entries[found.glyph.key], confirmed.firstAt),
                            wall, confirmed.score, listOf(window.cueId, cropId), at)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        Log.w("QteGlyphWitness", "QTE glyph frame unavailable", failure)
                    }
                }
            }
        }
    }

    override fun stop() {
        detach?.invoke()
        detach = null
        episode?.stop()
        episode = null
        scope?.cancel()
        scope = null
    }
}
