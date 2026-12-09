package com.example.overdex.battle.observation

import android.graphics.Bitmap
import com.example.overdex.battle.artifact.FileCropArtifactStore
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.inference.PlayerTeamConfigurationScope
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.data.observation.SharedLatinTextRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.example.overdex.battle.timeline.observer.ObservationSource as ObserverSource

/** Measures a native bench card and verifies its owner from the source-frame CP. */
class PersistedPlayerInactiveHpBarWitness(
    private val artifactStore: FileCropArtifactStore,
    private val slot: Int,
    private val crop: BattleCropContract,
    override val observerId: ObserverId,
    override val name: String,
    private val acceptsFrame: (String, Long) -> Boolean,
) : Observer {
    private var scope: CoroutineScope? = null
    private data class CardReading(val cp: Int, val at: Long, val cropId: String, val ownerId: String)

    init { require(slot in 0..1) { "Player inactive HP slot must be 0 or 1." } }

    override fun start(match: Match) {
        if (scope != null) return
        val sourceId = SourceId(observerId.id)
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { witnessScope ->
            witnessScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val team = PlayerTeamConfigurationScope()
                var previous: CardReading? = null
                match.articles.collect { article ->
                    team.accept(article)
                    if (article.payload == ObservationRestartedByUser) {
                        team.clearConfigurations()
                        previous = null
                    }
                    val captured = article.payload as? CropCaptured ?: return@collect
                    if (captured.cropProvenance.cropName != crop.cropName) return@collect
                    val at = article.monotonicTimeNanos ?: return@collect
                    if (!acceptsFrame(crop.cropName, at)) return@collect
                    val bitmap = artifactStore.loadVerifiedPng(captured.artifact, captured.cropProvenance) ?: return@collect
                    try {
                        val reading = PlayerBenchCardHpMeasurer.measure(bitmap.width, bitmap.height, bitmap::getPixel)
                            ?: return@collect
                        val cp = readNativeCp(bitmap, reading.headerBottom) ?: return@collect
                        if (!acceptsFrame(crop.cropName, at)) return@collect
                        val owner = PlayerBenchHpOwner.resolve(cp, team.at(at).values)
                        val member = owner?.payload as? PlayerTeamSlotConfigured
                        val card = member?.ownedPokemon
                        val evidence = mutableListOf(article.id.value)
                        val payload = if (owner != null && member != null && card != null) {
                            val first = previous
                            previous = CardReading(cp, at, article.id.value, owner.id.value)
                            if (first == null || first.cp != cp || first.ownerId != owner.id.value ||
                                at - first.at !in 1..1_000_000_000L || !acceptsFrame(crop.cropName, first.at)) return@collect
                            evidence.addAll(listOf(first.cropId, owner.id.value))
                            PlayerBenchHpMeasured(slot, member.slot, member.speciesName, member.speciesId,
                                card.ownedPokemonId, cp, reading.filledFraction,
                                PlayerInactiveSpriteFingerprinter.measure(bitmap)?.fingerprint)
                        } else {
                            // A real card was seen, but its roster owner is unresolved.
                            previous = null
                            PlayerInactiveHpBarMeasured(slot, reading.filledFraction)
                        }
                        match.custody.submitTestimony(
                            sourceId = sourceId,
                            payload = payload,
                            timestamp = article.perceivedAt,
                            confidence = null,
                            evidenceReferences = evidence,
                            monotonicTimeNanos = at,
                        )
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    override fun stop() { scope?.cancel("Witness stopped"); scope = null }

    private suspend fun readNativeCp(bitmap: Bitmap, bottom: Int): Int? {
        val header = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bottom)
        val enlarged = Bitmap.createScaledBitmap(header, header.width * 2, header.height * 2, true)
        return try {
            // Bench snapshots can retry within their existing window. Never
            // enqueue a bench label ahead of an announcement or result reader.
            SharedLatinTextRecognizer.readTextIfIdle(enlarged)?.let(PlayerBenchHpOwner::cpFromHeader)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            enlarged.recycle()
            if (header !== bitmap) header.recycle()
        }
    }

    companion object {
        fun upper(artifactStore: FileCropArtifactStore, acceptsFrame: (String, Long) -> Boolean) =
            create(artifactStore, 0, BattleWitnessContracts.playerInactiveUpperHpBar, "Player Inactive Upper HP Bar", acceptsFrame)

        fun lower(artifactStore: FileCropArtifactStore, acceptsFrame: (String, Long) -> Boolean) =
            create(artifactStore, 1, BattleWitnessContracts.playerInactiveLowerHpBar, "Player Inactive Lower HP Bar", acceptsFrame)

        private fun create(
            artifactStore: FileCropArtifactStore,
            slot: Int,
            contract: BattleWitnessContract<PlayerBenchHpMeasured>,
            name: String,
            acceptsFrame: (String, Long) -> Boolean,
        ) = PersistedPlayerInactiveHpBarWitness(
            artifactStore, slot, contract.crop,
            ObserverId(contract.witnessId, ObserverSource.SCREEN_CAPTURE), name, acceptsFrame,
        )
    }
}
