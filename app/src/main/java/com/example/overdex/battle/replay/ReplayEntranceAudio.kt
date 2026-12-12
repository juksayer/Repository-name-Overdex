package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.audio.*
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** A short, previously unresolved opponent handoff followed by a sided visual identification. */
internal data class ReplayEntranceWindow(
    val at: Long, val previous: ReplayIdentityObservation, val confirmation: ReplayIdentityObservation,
    val moveNames: Set<String>,
) {
    val search get() = at - 5_000_000_000L..minOf(at + 7_000_000_000L, confirmation.atNanos)
}

@Serializable
data class ReplayEntranceSound(val speciesId: Int?, val name: String, val fragment: ReplayAudioFragment)

internal data class ReplayEntrance(val identity: ReplayIdentityObservation, val move: String?)

internal object ReplayEntranceAudio {
    private const val FRAGMENT_SAMPLES = 2880 // 360 ms at the reference rate of 8 kHz.
    private const val MIN_CRY_CORRELATION = .89f
    private const val MIN_MOVE_CORRELATION = .74f

    fun clips(archive: MatchArchive, windows: List<ReplayEntranceWindow>): List<ArchivedRealityArticle> {
        if (windows.isEmpty()) return emptyList()
        return archive.articles.filter { row ->
            val p = row.payload as? ArchivedAudioCaptured
            row.matchId == archive.matchId && row.sourceId == "FAST_MOVE_STREAM_AUDIO_CAPTURE" &&
                p?.captureSource == "PLAYBACK_POKEMON_GO" && p.durationNanos in 360_000_000L..2_000_000_000L &&
                p.byteCount in 44..400_044 && windows.any { row.monotonicTimeNanos in it.search }
        }.sortedBy { it.monotonicTimeNanos }.take(48)
    }

    /** Compare parts independently, so Incinerate in the same clip cannot hide an earlier cry. */
    fun measure(rows: List<ArchivedRealityArticle>, windows: List<ReplayEntranceWindow>,
                references: List<ReplayAudioReference>, checkCancelled: () -> Unit,
                read: (ArchivedAudioCaptured) -> ByteArray?): List<ReplayEntranceSound> {
        val results = mutableListOf<ReplayEntranceSound>()
        // Each verified recording is decoded once, even when several references compete.
        val queries = rows.mapNotNull { row ->
            checkCancelled()
            val clip = row.payload as ArchivedAudioCaptured
            val bytes = read(clip) ?: return@mapNotNull null
            if (bytes.size.toLong() != clip.byteCount || ReplayRetainedAudioRecovery.sha(bytes) != clip.sha256) return@mapNotNull null
            val audio = WavPcm16.decode(bytes) ?: return@mapNotNull null
            if (audio.sampleRateHz != clip.sampleRateHz || audio.channelCount != clip.channelCount) return@mapNotNull null
            val duration = audio.samples.size.toLong() * 1_000_000_000L / audio.sampleRateHz / audio.channelCount
            if (abs(duration - clip.durationNanos) > 1_000_000L) return@mapNotNull null
            row to StatChangeSoundMatcher.mono8k(audio)
        }
        for (ref in references.distinctBy { Triple(it.speciesId, it.name, it.sha256) }) {
            val relevant = windows.filter { w -> ref.speciesId != null && ref.speciesId == w.previous.speciesId ||
                ref.speciesId != null && ref.speciesId == w.confirmation.speciesId ||
                !ref.charged && ref.name in w.moveNames }
            if (relevant.isEmpty()) continue
            val pcm = StatChangeSoundMatcher.mono8k(ref.audio)
            if (pcm.size !in FRAGMENT_SAMPLES..64_000) continue
            val offsets = (0..(pcm.size - FRAGMENT_SAMPLES) step 960).toList()
            val matchers = offsets.chunked(CryWaveformMatcher.MAX_REFERENCES).map { batch ->
                CryWaveformMatcher(batch.map { offset -> CryWaveformReference(offset + 1, ref.sha256,
                    Pcm16Audio(8000, 1, pcm.copyOfRange(offset, offset + FRAGMENT_SAMPLES))) })
            }
            for ((row, query) in queries) {
                checkCancelled()
                val at = row.monotonicTimeNanos ?: continue
                if (relevant.none { at in it.search }) continue
                val p = row.payload as ArchivedAudioCaptured
                val fit = matchers.flatMap { it.measureMono8k(query) }.maxByOrNull { it.correlation } ?: continue
                if (fit.correlation < (if (ref.speciesId == null) MIN_MOVE_CORRELATION else MIN_CRY_CORRELATION)) continue
                results += ReplayEntranceSound(ref.speciesId, ref.name, ReplayAudioFragment(row.articleId, at, p.sha256,
                    ref.sha256, fit.offsetNanos, (fit.speciesId - 1) * 125_000L, fit.durationNanos, fit.correlation))
            }
        }
        return results
    }

    fun resolve(window: ReplayEntranceWindow, sounds: List<ReplayEntranceSound>,
                byId: Map<String, ArchivedRealityArticle>): ReplayEntrance? {
        val visual = window.confirmation
        val fits = sounds.filter {
            val f = it.fragment
            val row = byId[f.articleId]
            f.durationNanos == 360_000_000L && f.queryOffsetNanos >= 0 && f.referenceOffsetNanos >= 0 &&
                f.correlation >= (if (it.speciesId == null) MIN_MOVE_CORRELATION else MIN_CRY_CORRELATION) &&
                f.captureAtNanos in window.search && row?.monotonicTimeNanos == f.captureAtNanos &&
                (row.payload as? ArchivedAudioCaptured)?.sha256 == f.audioSha256
        }
        fun distinctOccurrences(candidates: List<ReplayEntranceSound>): List<ReplayEntranceSound> =
            candidates.sortedByDescending { it.fragment.correlation }.fold(mutableListOf()) { kept, fit ->
                if (kept.none { abs(it.fragment.estimatedOnsetNanos - fit.fragment.estimatedOnsetNanos) < 100_000_000L }) kept.add(fit)
                kept
            }
        val arriving = distinctOccurrences(fits.filter { it.speciesId == visual.speciesId }).singleOrNull() ?: return null
        val onset = arriving.fragment.estimatedOnsetNanos
        if (onset <= window.previous.atNanos || abs(onset - window.at) > 3_000_000_000L) return null
        val departing = distinctOccurrences(fits.filter { it.speciesId == window.previous.speciesId &&
            onset - it.fragment.estimatedOnsetNanos in 200_000_000L..5_000_000_000L }).singleOrNull() ?: return null
        val at = arriving.fragment.captureAtNanos + arriving.fragment.queryOffsetNanos
        if (at >= visual.atNanos) return null
        val moves = fits.filter { it.speciesId == null && it.name in window.moveNames &&
            it.fragment.estimatedOnsetNanos in at..visual.atNanos }.groupBy { it.name }
        val move = moves.filterValues { group -> distinctOccurrences(group).size >= 2 }.keys.singleOrNull()
        val evidence = (visual.evidenceArticleIds + listOfNotNull(visual.articleId) +
            listOf(departing.fragment.articleId, arriving.fragment.articleId) + moves[move].orEmpty().map { it.fragment.articleId }).distinct()
        return ReplayEntrance(visual.copy(atNanos = at, basis = "CRY AND LATER OPPONENT IDENTITY",
            sourceId = "REPLAY_ENTRANCE_AUDIO", articleId = arriving.fragment.articleId, evidenceArticleIds = evidence), move)
    }
}
