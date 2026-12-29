package com.example.overdex.battle.audio

import com.example.overdex.battle.archive.ArchivedAudioCaptured
import com.example.overdex.battle.archive.ArchivedDepartureFastMoveSoundMeasured
import com.example.overdex.battle.archive.ArchivedDepartureSoundFragment
import com.example.overdex.battle.archive.ArchivedFastMoveIdentified
import com.example.overdex.battle.archive.ArchivedFastMoveSoundMeasured
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchEndFastSound
import com.example.overdex.battle.archive.retainedFastMoveClips
import com.example.overdex.battle.replay.ReplayAudioReference
import com.example.overdex.battle.replay.ReplayMissingTickFinish
import com.example.overdex.battle.replay.ReplayMixedAudioRecovery
import java.io.InputStream
import kotlin.math.abs

/** Only after two independently established final departures. These measurements describe
 * earlier move sounds, never the cause of a departure, a damage time or the match result. */
internal object SimultaneousMoveAudio {
    private const val SAMPLE = 125_000L // Mono 8 kHz.
    private const val TURN = 500_000_000L
    private const val ONSET_SAMPLES = ReplayMixedAudioRecovery.ONSET_SAMPLES
    private const val WINDOW_SAMPLES = 8_000

    fun measure(
        rows: List<ArchivedRealityArticle>, player: String, opponent: String, fromNanos: Long, cryAtNanos: Long,
        load: (String, String) -> ReplayAudioReference?,
        openArchive: (() -> InputStream?)? = null,
        read: (ArchivedAudioCaptured) -> ByteArray?,
    ): Map<String, MatchEndFastSound> {
        val from = maxOf(fromNanos, cryAtNanos - ENDING_CRY_LOOKBACK)
        if (from >= cryAtNanos || player.isBlank() || opponent.isBlank() || player.equals(opponent, true)) return emptyMap()
        val pair = mapOf("PLAYER" to player, "OPPONENT" to opponent)
        // A previous encounter between these same combatants can supply the legal audio
        // lineup and reference hashes. It cannot supply a use from the current encounter.
        val scope = rows.asSequence().filter { row ->
            val sound = row.payload as? ArchivedFastMoveSoundMeasured ?: return@filter false
            val at = row.monotonicTimeNanos ?: return@filter false
            at < cryAtNanos && sound.referenceSearchScopes.size == pair.size && pair.all { (side, name) ->
                sound.referenceSearchScopes.singleOrNull { it.side == side }?.let {
                    it.speciesName.equals(name, true) && it.moveNames.isNotEmpty()
                } == true
            }
        }.maxWithOrNull(compareBy({ it.monotonicTimeNanos }, { it.articleId })) ?: return emptyMap()
        val sound = scope.payload as ArchivedFastMoveSoundMeasured
        val pools = sound.referenceSearchScopes.associate { it.side to it.moveNames }
        val names = pools.values.flatten().distinctBy { it.lowercase() }
        if (names.size !in 2..12) return emptyMap()
        val refs = names.map { name ->
            val candidate = sound.referenceCandidates.singleOrNull { it.moveName.equals(name, true) }
                ?: return emptyMap()
            val ref = load(name, candidate.referenceSha256) ?: return emptyMap()
            if (ref.sha256 != candidate.referenceSha256 || !ref.name.equals(name, true) ||
                ref.charged || ref.speciesId != null) return emptyMap()
            val pcm = StatChangeSoundMatcher.mono8k(ref.audio)
            if (pcm.size < ONSET_SAMPLES) return emptyMap()
            ref.copy(audio = Pcm16Audio(8_000, 1, pcm.copyOf(ONSET_SAMPLES)))
        }
        if (refs.distinctBy { it.sha256 }.size != refs.size) return emptyMap()
        val clips = rows.filter { row ->
            val at = row.monotonicTimeNanos ?: return@filter false
            val clip = row.payload as? ArchivedAudioCaptured ?: return@filter false
            clip.captureSource == "PLAYBACK_POKEMON_GO" && clip.mediaType == "audio/wav" &&
                clip.durationNanos in 1..(ENDING_CRY_LOOKBACK + ENDING_CRY_TAIL) &&
                clip.byteCount in 44..2_880_044 && at < cryAtNanos && at + clip.durationNanos > from
        }.sortedWith(compareBy({ it.monotonicTimeNanos }, { it.articleId }))
            .distinctBy { (it.payload as ArchivedAudioCaptured).sha256 }.takeLast(8)
        if (clips.isEmpty()) return emptyMap()
        val search = ReplayMixedAudioRecovery.StrongOnsetSearch(refs)
        val fits = mutableMapOf<ArchivedAudioCaptured, List<MatchEndFastSound>>()
        val missing = mutableMapOf<ArchivedAudioCaptured, ArchivedRealityArticle>()
        for (clip in clips) {
            val audio = clip.payload as ArchivedAudioCaptured
            val bytes = read(audio)
            if (bytes == null) missing[audio] = clip
            else fits[audio] = onsets(clip, from, cryAtNanos, search, bytes)
        }
        if (openArchive != null && missing.isNotEmpty()) {
            fits.putAll(retainedFastMoveClips(missing.keys, openArchive) { audio, bytes ->
                onsets(missing.getValue(audio), from, cryAtNanos, search, bytes)
            })
        }
        // Ties between overlapping measurements must follow source order, independent of ZIP order.
        val found = clips.flatMap { fits[it.payload as ArchivedAudioCaptured].orEmpty() }
        return pair.mapNotNull { (side, species) ->
            val eligible = found.filter { fit ->
                pools.getValue(side).any { it.equals(fit.measured.moveName, true) }
            }
            val name = eligible.map { it.measured.moveName }.distinct().singleOrNull() ?: return@mapNotNull null
            if (pools.values.count { moves -> moves.any { it.equals(name, true) } } != 1) return@mapNotNull null
            val identity = rows.filter { row ->
                val id = row.payload as? ArchivedFastMoveIdentified ?: return@filter false
                id.side == side && id.speciesName.equals(species, true) &&
                    row.monotonicTimeNanos?.let { it < cryAtNanos } == true && id.moveName.equals(name, true)
            }.maxByOrNull { it.monotonicTimeNanos!! }
            val recorded = (identity?.payload as? ArchivedFastMoveIdentified)?.moveDurationNanos
            val latest = eligible.maxOf { it.measured.excerptAtNanos }
            // Overlapping captures of the same use can differ by a fraction of one sample.
            // Keep the strongest localization and require a separate earlier performance.
            val last = eligible.filter { latest - it.measured.excerptAtNanos <= 5_000_000L }
                .maxBy { it.measured.fragments.minOf { part -> part.correlation } }
            val at = last.measured.excerptAtNanos
            val prior = eligible.filter { at - it.measured.excerptAtNanos >= ONSET_SAMPLES * SAMPLE }
                .maxByOrNull { it.measured.excerptAtNanos } ?: return@mapNotNull null
            val spacing = at - prior.measured.excerptAtNanos
            // Without a saved duration, use the observed turn spacing only to bound this
            // lookback. Never publish the spacing as the mechanical definition of a move.
            val duration = recorded ?: ((spacing + TURN / 2) / TURN) * TURN
            if (duration !in TURN..5 * TURN || abs(spacing - duration) > 150_000_000L ||
                !ReplayMissingTickFinish.strictlyEligible(at, cryAtNanos, duration)) return@mapNotNull null
            val sources = last.sources + prior.sources + listOfNotNull(scope.articleId, identity?.articleId)
            side to last.copy(sources = sources.distinct())
        }.toMap()
    }

    private fun onsets(
        row: ArchivedRealityArticle, from: Long, cryAt: Long,
        search: ReplayMixedAudioRecovery.StrongOnsetSearch,
        bytes: ByteArray,
    ): List<MatchEndFastSound> {
        val audio = row.payload as ArchivedAudioCaptured
        val start = row.monotonicTimeNanos!!
        if (bytes.size.toLong() != audio.byteCount || statSoundSha256(bytes) != audio.sha256) return emptyList()
        val pcm = WavPcm16.decode(bytes) ?: return emptyList()
        if (pcm.sampleRateHz != audio.sampleRateHz || pcm.channelCount != audio.channelCount ||
            pcm.sampleRateHz !in 8000..96000 || pcm.channelCount !in 1..2) return emptyList()
        val samples = StatChangeSoundMatcher.mono8k(pcm)
        if (abs(samples.size * SAMPLE - audio.durationNanos) >= SAMPLE) return emptyList()
        val first = ((maxOf(0L, from - start) + SAMPLE - 1) / SAMPLE).toInt()
        val end = minOf(samples.size, ((cryAt - start) / SAMPLE).toInt())
        // An earlier, louder performance must not hide the last one. Overlap by the
        // complete reference onset so sounds split across search windows still fit.
        return buildList {
            var offset = first
            while (offset + ONSET_SAMPLES <= end) {
                val until = minOf(end, offset + WINDOW_SAMPLES)
                val fits = search.measure(samples.copyOfRange(offset, until), row.articleId,
                    start + offset * SAMPLE, audio.sha256)
                for (fit in fits) {
                    val parts = fit.fragments.sortedBy { it.referenceOffsetNanos }.map { part ->
                        ArchivedDepartureSoundFragment(offset * SAMPLE + part.queryOffsetNanos,
                            part.referenceOffsetNanos, part.durationNanos, part.correlation)
                    }
                    add(MatchEndFastSound(ArchivedDepartureFastMoveSoundMeasured(fit.moveName,
                        fit.fragments.first().referenceSha256, fit.estimatedOnsetNanos, parts), listOf(row.articleId)))
                }
                if (until == end) break
                offset = until - ONSET_SAMPLES
            }
        }
    }
}
