package com.example.overdex.battle.observation

import android.os.Process
import android.util.Log
import com.example.overdex.battle.artifact.FileCropArtifactStore
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonTypesWitnessed
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

// The icon fit is CPU-heavy. Lower priority only on this reader's own thread, never
// on a pooled coroutine worker used for HP, audio or OCR. The indexed flow is the
// backlog: one consumer, one verified bitmap at a time, no job per captured frame.
internal fun opponentIconDispatcher() = Executors.newSingleThreadExecutor { task ->
    Thread({
        Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
        task.run()
    }, "OpponentTypeIcons")
}.asCoroutineDispatcher()

// The Pixel overlap trial put the other readers' p95 below 90 ms. Give work from
// the same frame that head start before opening the PNG. No thread or bitmap is
// held during the pause. The icon burst is already bounded at three captures.
internal suspend fun deferOpponentIconFit() = delay(90L)

// The PNG is durable at acceptance. Consume its indexed receipt exactly once, even
// when the serial publisher is behind. The player's existing schedule is unaffected.
internal fun Match.opponentTypeCrops() =
    custody.acceptedCrops(BattleCropContracts.opponentActiveTypeIcons.cropName)
        .filter { it.sourceId.id == BattleWitnessContracts.opponentActiveTypeIconsCapture.witnessId }
        .map(::acceptedLiveEvidenceArticle)

/** Reads one side's active Pokémon GO type badges only from verified crop artifacts. */
class PersistedActivePokemonTypeWitness(
    private val artifactStore: FileCropArtifactStore,
    private val side: ActivePokemonSide,
    private val crop: BattleCropContract,
    override val observerId: ObserverId,
    override val name: String,
    private val needsReading: (Long) -> Boolean = { true },
) : Observer {
    private var scope: CoroutineScope? = null

    override fun start(match: Match) {
        if (scope != null) return
        val sourceId = SourceId(observerId.id)
        val worker = if (side == ActivePokemonSide.OPPONENT) opponentIconDispatcher() else null
        scope = CoroutineScope((worker ?: Dispatchers.Default) + SupervisorJob()).also { witnessScope ->
            witnessScope.launch {
                val inputs = if (side == ActivePokemonSide.OPPONENT) match.opponentTypeCrops() else match.articles
                inputs.collect { article ->
                    val captured = article.payload as? CropCaptured ?: return@collect
                    if (captured.cropProvenance.cropName != crop.cropName) return@collect
                    val capturedAt = article.monotonicTimeNanos ?: return@collect
                    if (!needsReading(capturedAt)) return@collect
                    if (side == ActivePokemonSide.OPPONENT) {
                        deferOpponentIconFit()
                        if (!match.claimOpponentIcon(article) || !needsReading(capturedAt)) return@collect
                    }
                    val bitmap = artifactStore.loadVerifiedPng(captured.artifact, captured.cropProvenance) ?: return@collect
                    try {
                        if (!needsReading(capturedAt)) return@collect
                        match.processingDiagnostics?.recordReaderWork("type.${side.name}.pixelRead")
                        val matches = runCatching { PokemonGoTypeIconMatcher.matchCrop(bitmap) }
                            .getOrElse { error ->
                                // One malformed or undersized artifact means this
                                // witness had no usable reading. It must not cancel
                                // the observer scope or crash the field session.
                                Log.w(
                                    "TYPE_ICON",
                                    "Unable to inspect ${captured.cropProvenance.cropName} " +
                                        "(${bitmap.width}x${bitmap.height})",
                                    error
                                )
                                emptyList()
                            }
                        val reading = ActiveTypeIconReading.from(matches) ?: return@collect
                        val accepted = match.custody.submitTestimony(
                            sourceId, ActivePokemonTypesWitnessed(side, reading.types, reading.similarity),
                            article.perceivedAt, reading.similarity, listOf(article.id.value),
                            capturedAt
                        )
                        if (side == ActivePokemonSide.OPPONENT) match.previewOpponentTypes(article, accepted)
                    } finally { bitmap.recycle() }
                }
            }.invokeOnCompletion { worker?.close() }
        }
    }

    override fun stop() { scope?.cancel("Witness stopped"); scope = null }

    companion object {
        fun player(store: FileCropArtifactStore, needsReading: (Long) -> Boolean = { true }) = PersistedActivePokemonTypeWitness(store, ActivePokemonSide.PLAYER, BattleCropContracts.playerActiveTypeIcons, ObserverId(BattleWitnessContracts.playerActiveTypeIcons.witnessId, ObservationSource.SCREEN_CAPTURE), "Player Active Type Icons", needsReading)
        fun opponent(store: FileCropArtifactStore, needsReading: (Long) -> Boolean = { true }) = PersistedActivePokemonTypeWitness(store, ActivePokemonSide.OPPONENT, BattleCropContracts.opponentActiveTypeIcons, ObserverId(BattleWitnessContracts.opponentActiveTypeIcons.witnessId, ObservationSource.SCREEN_CAPTURE), "Opponent Active Type Icons", needsReading)
    }
}
