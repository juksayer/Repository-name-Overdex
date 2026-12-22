package com.example.overdex.battle.audio

import android.util.Log
import com.example.overdex.battle.artifact.AudioArtifactStore
import com.example.overdex.battle.custody.AudioCaptured
import com.example.overdex.battle.custody.BattleCryLocalized
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.observation.Match
import com.example.overdex.battle.reality.RealityArticle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

// Reuse the original cue so a verified cry remains eligible for all existing sound readers.
// The MatchEnded reference distinguishes this reservation from the ordinary live windows.
internal const val LOCALIZED_CRY_CUE = "LOCALIZED_CRY"
internal const val ENDING_OVERLAPPING_CRIES = "ending-overlapping-cries-v1"
internal const val ENDING_CRY_LOOKBACK = 8_000_000_000L
internal const val ENDING_CRY_TAIL = 1_500_000_000L

/**
 * Reserve PCM on the result's source clock, before the publication queue drains. This review
 * belongs to the match, so stopping the live recognizer cannot discard the reserved samples.
 * Neither the result nor any acoustic fit assigns a side, a faint or a finishing move here.
 */
internal class EndingCryReview(
    private val store: AudioArtifactStore,
    private val loadReferences: suspend (Set<Int>) -> List<CryWaveformReference>?,
    private val request: (Long, Long) -> FinalExchangeAudio?,
    private val claim: (Int, Long, Long) -> Boolean,
) {
    private var pending: FinalExchangeAudio? = null

    fun arm(end: RealityArticle, attemptStart: Long) {
        val at = end.monotonicTimeNanos ?: return
        if (at >= attemptStart && pending == null) pending = request(at, attemptStart)
    }

    suspend fun publishForArchive(match: Match, end: RealityArticle) {
        val handle = pending ?: return
        if (handle.source != "PLAYBACK_POKEMON_GO") return
        val at = end.monotonicTimeNanos ?: return
        try {
            // Wait only for post-roll still outstanding. Never move the match boundary or
            // keep the recording service alive when the trainer stops it.
            val through = at + ENDING_CRY_TAIL
            val remaining = (through - System.nanoTime()).coerceIn(0L, ENDING_CRY_TAIL)
            delay((remaining + 999_999L) / 1_000_000L)
            val clip = handle.finish(through) as? FinalExchangePcm.Clip ?: return
            val format = handle.format
            val duration = clip.bytes.size * 1_000_000_000L / format.bytesPerSecond
            if (clip.startNanos < match.observationAttemptStartedAtNanos || clip.startNanos > at ||
                duration !in 1..(ENDING_CRY_LOOKBACK + ENDING_CRY_TAIL) || clip.startNanos + duration > through) return
            val artifact = withContext(Dispatchers.IO) {
                store.preserveWav(Pcm16WavEncoder.encode(clip.bytes, format.sampleRateHz, format.channelCount))
            } ?: return
            val capture = match.custody.submitTestimony(SourceId("LOCALIZED_CRY_AUDIO_CAPTURE"),
                AudioCaptured(artifact, format.sampleRateHz, format.channelCount, duration, LOCALIZED_CRY_CUE,
                    handle.source, PcmSignalLevel.peak(clip.bytes)), clip.wallMillis, null, listOf(end.id.value), clip.startNanos)
            val captureId = match.acceptedLiveEvidenceArticle(capture).id.value
            val rows = match.realityTimeline.getArticles()
            val participants = BattleCryParticipants()
            for (row in rows) if (row.monotonicTimeNanos?.let { it <= at } == true) participants.observe(row)
            val ids = participants.species
            if (ids.isEmpty()) return
            val refs = withContext(Dispatchers.IO) { loadReferences(ids) } ?: return
            if (refs.size !in 1..CryWaveformMatcher.MAX_REFERENCES || refs.map { it.speciesId }.toSet() != ids) return
            val measured = withContext(Dispatchers.Default) {
                EndingCryMatcher.measure(StatChangeSoundMatcher.mono8k(format.decode(clip.bytes)), refs)
            }
            for ((fit, mixed) in measured) {
                val onset = clip.startNanos + fit.offsetNanos
                if (rows.any { row ->
                    val prior = row.payload as? BattleCryLocalized
                    prior?.speciesId == fit.speciesId && row.sourceId.id == CryDepartureEvidence.SOURCE &&
                        row.monotonicTimeNanos?.let { abs(it - onset) < fit.durationNanos } == true
                } || !claim(fit.speciesId, onset, fit.durationNanos)) continue
                match.custody.submitTestimony(SourceId(CryDepartureEvidence.SOURCE),
                    BattleCryLocalized(fit.speciesId, fit.referenceSha256, fit.correlation, fit.durationNanos,
                        if (mixed) ENDING_OVERLAPPING_CRIES else "ending-full-waveform-v1"),
                    clip.wallMillis + fit.offsetNanos / 1_000_000L, null, listOf(captureId), onset)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w("EndingCryReview", "Ending audio review unavailable", failure)
        }
    }
}
