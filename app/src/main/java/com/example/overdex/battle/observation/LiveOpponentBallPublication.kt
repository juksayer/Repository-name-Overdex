package com.example.overdex.battle.observation

import android.graphics.Bitmap
import android.util.Log
import com.example.overdex.battle.artifact.CropArtifactStore
import com.example.overdex.battle.artifact.CropArtifactReference
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.OpponentBattleResource
import com.example.overdex.battle.custody.OpponentBattleResourceCountMeasured
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Keeps live confirmation independent of PNG encoding and the serial Timeline. */
internal class LiveOpponentBallPublication(
    private val match: Match,
    private val scope: CoroutineScope,
    private val preserve: (OpponentBallLookback.Reading) -> CropArtifactReference?,
) {
    constructor(match: Match, store: CropArtifactStore, scope: CoroutineScope) : this(match, scope, { reading ->
        val bounds = reading.provenance.bounds
        val bitmap = Bitmap.createBitmap(reading.argb, bounds.right - bounds.left, bounds.bottom - bounds.top,
            Bitmap.Config.ARGB_8888)
        try { store.preservePng(bitmap) } finally { bitmap.recycle() }
    })

    private data class Pending(val confirmation: OpponentBallLookback.Confirmed, val article: RealityArticle)

    // At most three accepted values per attempt: one baseline and two reductions.
    private val saves = Channel<Pending>(capacity = 6)
    private val saver = scope.launch(Dispatchers.IO) {
        for ((confirmation, article) in saves) {
            try {
                val crops = listOf(confirmation.first, confirmation.second).map { reading ->
                    preserve(reading)?.let { CropCaptured(it, reading.provenance) }
                }
                if (crops.any { it == null }) {
                    Log.w(TAG, "Could not preserve confirmed native badge pair match=${match.matchId} sourceAt=${article.monotonicTimeNanos}")
                    continue
                }
                for ((index, reading) in listOf(confirmation.first, confirmation.second).withIndex()) {
                    match.custody.submitTestimony(SourceId(CROP_SOURCE), requireNotNull(crops[index]),
                        reading.wallTime, null, emptyList(), reading.at)
                }
                match.custody.submitTestimony(article.sourceId, article.payload, article.perceivedAt,
                    article.confidence, article.evidenceReferences.orEmpty(), confirmation.first.at)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "Could not publish native badge pair match=${match.matchId}", failure)
            }
        }
    }

    fun offer(confirmation: OpponentBallLookback.Confirmed) {
        val first = confirmation.first
        if (confirmation.source.attempt != match.observationAttemptStartedAtNanos || match.hasRecordedResult()) return
        val references = listOf(first, confirmation.second).map { cropId(match.matchId, it.at).value }
        val payload = OpponentBattleResourceCountMeasured(OpponentBattleResource.POKE_BALLS, confirmation.count, 3)
        val article = RealityArticle(countId(match.matchId, references), first.wallTime, 0L,
            SourceId(COUNT_SOURCE), payload, evidenceReferences = references, matchId = MatchId(match.matchId),
            monotonicTimeNanos = first.at)
        if (!saves.trySend(Pending(confirmation, article)).isSuccess) return
        DroidballOverlayPresentation.recordMatchOpponentResources(match.matchId, payload, first.at)
        Log.i(TAG, "match=${match.matchId} count=${confirmation.count} sourceAt=${first.at} " +
            "stream=${confirmation.source.stream} firstFrame=${first.acquiredFrameSequence} " +
            "confirmationSourceAt=${confirmation.second.at} confirmingFrame=${confirmation.second.acquiredFrameSequence} " +
            "hudStateAt=${System.nanoTime()}")
        scope.launch(Dispatchers.Default) { match.previewLiveFaintEvidence(article) }
    }

    suspend fun sealAndDrain() {
        saves.close()
        saver.join()
    }

    fun close() = saves.cancel()

    companion object {
        const val CROP_SOURCE = "OPPONENT_POKE_BALLS_NATIVE_CAPTURE"
        const val COUNT_SOURCE = "OPPONENT_POKE_BALLS_WITNESS"
        private const val TAG = "LIVE_BALL_COUNT"

        fun cropId(matchId: String, sourceAt: Long): ArticleId = stableId("native-balls/$matchId/$sourceAt")
        fun countId(matchId: String, references: List<String>): ArticleId =
            stableId("ball-count/$matchId/${references.joinToString("/")}")

        private fun stableId(key: String): ArticleId = ArticleId(UUID.nameUUIDFromBytes("overdex/$key".encodeToByteArray()).toString())
    }
}
