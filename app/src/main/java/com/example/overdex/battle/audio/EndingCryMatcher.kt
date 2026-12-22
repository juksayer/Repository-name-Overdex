package com.example.overdex.battle.audio

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlin.math.sqrt

/** The ordinary full-waveform rule remains authoritative for an isolated call. A second,
 * quieter call must also have a complete reference fit and survive removal of the louder
 * signal at the same sample. Keep its original correlation, never a boosted confidence. */
internal object EndingCryMatcher {
    data class Measurement(val fit: CryWaveformFit, val mixed: Boolean)
    private const val SAMPLE_NANOS = 125_000L
    private const val QUARTER = CryWaveformMatcher.RATE / 4

    suspend fun measure(pcm: ShortArray, refs: List<CryWaveformReference>): List<Measurement> {
        if (pcm.isEmpty() || refs.isEmpty()) return emptyList()
        val matcher = CryWaveformMatcher(refs, packedRealCorrelation = true)
        val width = minOf(pcm.size, CryWaveformMatcher.MAX_QUERY_SAMPLES)
        val results = mutableListOf<Measurement>()
        var start = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val fits = matcher.measureMono8k(pcm.copyOfRange(start, start + width))
            for (leader in CryWaveformAcceptance.select(fits)) {
                fun add(fit: CryWaveformFit, mixed: Boolean) {
                    val local = fit.copy(offsetNanos = fit.offsetNanos + start * SAMPLE_NANOS)
                    if (results.none { it.fit.speciesId == local.speciesId &&
                            abs(it.fit.offsetNanos - local.offsetNanos) < local.durationNanos })
                        results += Measurement(local, mixed)
                }
                add(leader, false)
                val other = fits.firstOrNull { it.speciesId != leader.speciesId &&
                    it.offsetNanos == leader.offsetNanos && it.correlation >= .30f } ?: continue
                if (fits.any { it.speciesId != leader.speciesId && it.speciesId != other.speciesId &&
                        abs(it.offsetNanos - leader.offsetNanos) <= 100_000_000L &&
                        it.correlation >= other.correlation - .10f }) continue
                fun samples(fit: CryWaveformFit) = StatChangeSoundMatcher.mono8k(refs.first {
                    it.speciesId == fit.speciesId && it.sha256 == fit.referenceSha256
                }.audio)
                if (independentOnsets(pcm, start + (leader.offsetNanos / SAMPLE_NANOS).toInt(),
                        samples(leader), samples(other))) add(other, true)
            }
            if (start + width == pcm.size) break
            start = minOf(start + CryWaveformMatcher.RATE, pcm.size - width)
        }
        return results.sortedBy { it.fit.offsetNanos }
    }

    /** Two independent 250 ms spans rule out a short shared transient. The full 500 ms
     * must carry both calls after projection of the competing waveform out of the recording. */
    internal fun independentOnsets(pcm: ShortArray, start: Int, a: ShortArray, b: ShortArray): Boolean {
        if (start < 0 || minOf(pcm.size - start, a.size, b.size) < 2 * QUARTER) return false
        fun supports(from: Int, until: Int, minimum: Double): Boolean {
            fun centered(data: ShortArray, at: Int): DoubleArray {
                val n = until - from
                var sum = 0.0
                for (i in from until until) sum += data[at + i]
                return DoubleArray(n) { data[at + from + it] - sum / n }
            }
            fun dot(x: DoubleArray, y: DoubleArray) = x.indices.sumOf { x[it] * y[it] }
            fun corr(x: DoubleArray, y: DoubleArray) = dot(x, y) / sqrt(dot(x, x) * dot(y, y))
            val signal = centered(pcm, start)
            val x = centered(a, 0)
            val y = centered(b, 0)
            val xy = corr(x, y)
            val sx = corr(signal, x)
            val sy = corr(signal, y)
            fun residual(target: Double, competing: Double) =
                abs(target - competing * xy) / sqrt(1.0 - competing * competing)
            return abs(xy) <= .20 && residual(sx, sy) in minimum..1.0 && residual(sy, sx) in minimum..1.0
        }
        return supports(0, QUARTER, .25) && supports(QUARTER, 2 * QUARTER, .25) &&
            supports(0, 2 * QUARTER, .40)
    }
}
