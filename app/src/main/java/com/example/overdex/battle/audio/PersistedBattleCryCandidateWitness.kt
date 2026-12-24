package com.example.overdex.battle.audio

import android.content.Context
import com.example.overdex.battle.custody.AudioCaptured
import com.example.overdex.battle.custody.BattleCryCandidateMeasurement
import com.example.overdex.battle.custody.BattleCryCandidatesMeasured
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.observation.Match
import com.example.overdex.battle.observation.Observer
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import java.io.File
import java.security.MessageDigest

class PersistedBattleCryCandidateWitness(private val context: Context, private val root: File) : Observer {
    override val observerId = ObserverId(BattleCryListeningCue.candidateWitnessId, ObservationSource.AUDIO_CAPTURE)
    override val name = "Battle Cry Candidate"
    private var scope: CoroutineScope? = null
    override fun start(match: Match) {
        if (scope != null) return
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scope -> scope.launch {
            val participants = BattleCryParticipants()
            match.articles.collect { article ->
                participants.observe(article)
                val audio = article.payload as? AudioCaptured ?: return@collect
                if (article.sourceId.id != BattleCryListeningCue.audioCaptureSourceId) return@collect
                if (!BattleCryListeningCue.accepts(audio.cueKind)) return@collect
                val references = PreparedCryReferenceIndex.get(context, participants.species)
                if (references.isEmpty()) return@collect
                val bytes = File(root, audio.artifact.relativePath).takeIf { it.isFile }?.readBytes() ?: return@collect
                if (sha(bytes) != audio.artifact.sha256) return@collect
                val query = WavPcm16.decode(bytes) ?: return@collect
                // Keep every measured reference for the bounded battle roster.
                // Several references for one species can otherwise crowd a
                // living mirror or a replacement out of the stored top five.
                val candidates = CryAcousticMatcher.rankPrepared(query, references, references.size)
                    .map { BattleCryCandidateMeasurement(it.speciesId, it.referenceSha256, it.similarity) }
                match.custody.submitTestimony(
                    SourceId(observerId.id),
                    BattleCryCandidatesMeasured(audio.cueKind, candidates),
                    article.perceivedAt,
                    null,
                    listOf(article.id.value),
                    article.monotonicTimeNanos ?: System.nanoTime()
                )
            }
        }}
    }
    override fun stop() { scope?.cancel(); scope = null }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

}
