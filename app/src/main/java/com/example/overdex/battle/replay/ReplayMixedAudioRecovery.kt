package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable
import com.example.overdex.battle.audio.CryWaveformMatcher
import com.example.overdex.battle.audio.CryWaveformReference
import com.example.overdex.battle.audio.Pcm16Audio
import com.example.overdex.battle.audio.StatChangeSoundMatcher
import kotlin.math.abs

/** Exploratory acoustic evidence only. It does not establish a move use, side, hit or faint. */
@Serializable
data class ReplayMixedAudioCandidate(
    val moveName: String,
    val estimatedOnsetNanos: Long,
    val fragments: List<ReplayAudioFragment>,
)

/** Finds coherent nonoverlapping parts of each reference independently, allowing mixed sounds. */
internal object ReplayMixedAudioRecovery {
    private const val RATE = 8_000
    private const val FRAGMENT = 3_200
    const val ONSET_SAMPLES = 2 * (RATE / 5)
    private const val MIN_SCORE = .20f
    private const val STRONG_SCORE = .30f
    private const val ONSET_TOLERANCE = 5_000_000L

    /**
     * The simultaneous-finish search always compares exactly 400 ms of each move.
     * Only the first and last 200 ms can form a nonoverlapping pair. Both have to
     * meet STRONG_SCORE, so a weak first half rules out this move in this window.
     * Keep transforms only for this one search, across its overlapping windows.
     */
    class StrongOnsetSearch(references: List<ReplayAudioReference>) {
        private class Halves(val reference: ReplayAudioReference) {
            private val half = ONSET_SAMPLES / 2
            private fun matcher(offset: Int) = CryWaveformMatcher(listOf(
                CryWaveformReference(1, reference.sha256, Pcm16Audio(RATE, 1,
                    reference.audio.samples.copyOfRange(offset, offset + half)))
            ))
            val first = matcher(0)
            val last = matcher(half)
        }

        init {
            require(references.size <= 12 && references.all {
                !it.charged && it.speciesId == null && it.audio.sampleRateHz == RATE &&
                    it.audio.channelCount == 1 && it.audio.samples.size == ONSET_SAMPLES
            })
        }

        private val prepared = references.distinctBy { it.name to it.sha256 }.map(::Halves)

        fun measure(samples: ShortArray, articleId: String, capturedAtNanos: Long,
                    audioSha256: String): List<ReplayMixedAudioCandidate> {
            if (samples.size !in ONSET_SAMPLES..RATE || articleId.isBlank() || audioSha256.isBlank()) return emptyList()
            val query = CryWaveformMatcher.Query(samples)
            return prepared.mapNotNull { parts ->
                fun strong(matcher: CryWaveformMatcher, offset: Int): ReplayAudioFragment? {
                    val fit = matcher.measureMono8k(query).singleOrNull() ?: return null
                    if (fit.correlation < STRONG_SCORE) return null
                    return ReplayAudioFragment(articleId, capturedAtNanos, audioSha256, fit.referenceSha256,
                        fit.offsetNanos, offset * 1_000_000_000L / RATE, fit.durationNanos, fit.correlation)
                }
                val first = strong(parts.first, 0) ?: return@mapNotNull null
                val last = strong(parts.last, ONSET_SAMPLES / 2) ?: return@mapNotNull null
                // Preserve the ordinary matcher's correlation order, including tied scores.
                val pair = if (last.correlation > first.correlation) listOf(last, first) else listOf(first, last)
                candidates(parts.reference.name, pair, shortFragments = true).singleOrNull()
            }
        }
    }

    fun measure(audio: Pcm16Audio, articleId: String, capturedAtNanos: Long, audioSha256: String,
                references: List<ReplayAudioReference>, shortFragments: Boolean = false): List<ReplayMixedAudioCandidate> =
        measure(audio, articleId, capturedAtNanos, audioSha256, references, shortFragments, ReplayAudioFragmentPreparation())

    fun measure(audio: Pcm16Audio, articleId: String, capturedAtNanos: Long, audioSha256: String,
                references: List<ReplayAudioReference>, shortFragments: Boolean = false,
                preparation: ReplayAudioFragmentPreparation): List<ReplayMixedAudioCandidate> {
        val length = if (shortFragments) RATE / 5 else FRAGMENT
        val query = StatChangeSoundMatcher.mono8k(audio)
        if (query.size !in length..(RATE * 4) || articleId.isBlank() || audioSha256.isBlank()) return emptyList()
        val window by lazy(LazyThreadSafetyMode.NONE) { CryWaveformMatcher.Query(query) }
        return references.asSequence().filter { !it.charged && it.speciesId == null }
            .distinctBy { it.name to it.sha256 }.flatMap { reference ->
                val samples = preparation.samples(reference)
                if (samples.size !in (length * 2)..(RATE * 8)) return@flatMap emptyList()
                val offsets = (0..samples.size - length step (length / 2)).toList()
                if (offsets.size > CryWaveformMatcher.MAX_REFERENCES) return@flatMap emptyList()
                val matcher = preparation.matcher(reference, length, offsets)
                val fragments = matcher.measureMono8k(window).map { fit ->
                    ReplayAudioFragment(articleId, capturedAtNanos, audioSha256, reference.sha256,
                        fit.offsetNanos, offsets[fit.speciesId - 1].toLong() * 1_000_000_000L / RATE,
                        fit.durationNanos, fit.correlation)
                }.filter { it.correlation >= MIN_SCORE }
                candidates(reference.name, fragments, shortFragments)
            }.toList()
    }

    private fun candidates(moveName: String, fragments: List<ReplayAudioFragment>,
                           shortFragments: Boolean): List<ReplayMixedAudioCandidate> {
        val pairs = fragments.flatMapIndexed { i, first -> fragments.drop(i + 1).mapNotNull { second ->
            if (abs(first.referenceOffsetNanos - second.referenceOffsetNanos) < first.durationNanos ||
                abs(first.estimatedOnsetNanos - second.estimatedOnsetNanos) > ONSET_TOLERANCE ||
                maxOf(first.correlation, second.correlation) < STRONG_SCORE) null else listOf(first, second)
        } }
        // One clip can contain the tail of one use and the beginning of the next.
        // Multiple fragment pairs at the same onset still describe one occurrence.
        val matches = mutableListOf<ReplayMixedAudioCandidate>()
        for (pair in pairs.sortedByDescending { it.minOf(ReplayAudioFragment::correlation) }) {
            val onset = pair[0].estimatedOnsetNanos +
                (pair[1].estimatedOnsetNanos - pair[0].estimatedOnsetNanos) / 2
            if (matches.none { abs(it.estimatedOnsetNanos - onset) <= ONSET_TOLERANCE }) {
                matches += ReplayMixedAudioCandidate(moveName, onset, pair)
                if (!shortFragments) break
            }
        }
        return matches
    }
}
