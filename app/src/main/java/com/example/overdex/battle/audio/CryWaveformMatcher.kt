package com.example.overdex.battle.audio

import kotlin.math.*

internal data class CryWaveformReference(val speciesId: Int, val sha256: String, val audio: Pcm16Audio)
internal data class CryWaveformFit(
    val speciesId: Int, val referenceSha256: String, val correlation: Float,
    val offsetNanos: Long, val durationNanos: Long,
)

/**
 * Localizes a complete reference waveform in bounded PCM. The caller supplies a small relevant
 * reference pool; no full-library fallback. Correlation is a measurement, not faint/side evidence.
 * Single-worker use only. One transform size per reference is cached, bounded by MAX_REFERENCES.
 */
internal class CryWaveformMatcher(
    references: List<CryWaveformReference>,
    private val packedRealCorrelation: Boolean,
) {
    constructor(references: List<CryWaveformReference>) : this(references, false)
    private data class Spectrum(val real: DoubleArray, val imaginary: DoubleArray)
    private class Prepared(val reference: CryWaveformReference, val samples: DoubleArray, val energy: Double) {
        var spectrum: Spectrum? = null
    }

    /** One original PCM window, reusable across reference pools on the same worker. */
    class Query(samples: ShortArray) {
        val length = samples.size
        val spectrumSize: Int
        val real: DoubleArray
        val imaginary: DoubleArray
        val sums: DoubleArray
        val squares: DoubleArray
        val productR: DoubleArray
        val productI: DoubleArray
        val packed by lazy(LazyThreadSafetyMode.NONE) { PackedProduct(spectrumSize) }

        init {
            require(length <= MAX_QUERY_SAMPLES)
            // A circular convolution of this size wraps only into the partial
            // overlaps before index referenceLength - 1, which we never read.
            var size = 1
            while (size < length) size *= 2
            spectrumSize = size
            real = DoubleArray(size) { if (it < length) samples[it].toDouble() else 0.0 }
            imaginary = DoubleArray(size)
            transform(real, imaginary, inverse = false)
            sums = DoubleArray(length + 1)
            squares = DoubleArray(length + 1)
            for (i in samples.indices) {
                sums[i + 1] = sums[i] + samples[i]
                squares[i + 1] = squares[i] + samples[i].toDouble() * samples[i]
            }
            productR = DoubleArray(size)
            productI = DoubleArray(size)
        }
    }
    private class PackedRotation(size: Int) {
        val cosine = DoubleArray(size / 2) { cos(2 * PI * it / size) }
        val sine = DoubleArray(size / 2) { sin(2 * PI * it / size) }
    }

    class PackedProduct(size: Int) {
        private val half = size / 2
        private val rotation = packedRotations[Integer.numberOfTrailingZeros(size)].value
        private val even = DoubleArray(half)
        private val odd = DoubleArray(half)

        fun invert(queryR: DoubleArray, queryI: DoubleArray, refR: DoubleArray, refI: DoubleArray) {
            // Both signals are real. Pack the even and odd correlation samples into the real
            // and imaginary channels of one half-size inverse instead of computing an unused
            // imaginary output for every sample. Preserve the original circular indexing.
            val sine = rotation.sine
            val cosine = rotation.cosine
            for (k in 0 until half) {
                val j = k + half
                val lowR = queryR[k] * refR[k] - queryI[k] * refI[k]
                val lowI = queryR[k] * refI[k] + queryI[k] * refR[k]
                val highR = queryR[j] * refR[j] - queryI[j] * refI[j]
                val highI = queryR[j] * refI[j] + queryI[j] * refR[j]
                val diffR = lowR - highR
                val diffI = lowI - highI
                even[k] = (lowR + highR - (diffR * sine[k] + diffI * cosine[k])) * .5
                odd[k] = (lowI + highI + (diffR * cosine[k] - diffI * sine[k])) * .5
            }
            transform(even, odd, inverse = true)
        }

        operator fun get(i: Int): Double = if (i and 1 == 0) even[i shr 1] else odd[i shr 1]
    }

    init { require(references.size <= MAX_REFERENCES) }
    private val prepared = references.distinctBy { it.speciesId to it.sha256 }.mapNotNull { ref ->
        val mono = StatChangeSoundMatcher.mono8k(ref.audio)
        if (mono.size !in MIN_REFERENCE_SAMPLES..MAX_QUERY_SAMPLES || ref.speciesId <= 0 || ref.sha256.isBlank()) null
        else {
            val mean = mono.map { it.toDouble() }.average()
            val samples = DoubleArray(mono.size) { mono[it] - mean }
            val energy = samples.sumOf { it * it }
            if (energy <= 0.0) null else Prepared(ref, samples, energy)
        }
    }

    fun measure(audio: Pcm16Audio): List<CryWaveformFit> = measureMono8k(StatChangeSoundMatcher.mono8k(audio))

    fun measureMono8k(query: ShortArray): List<CryWaveformFit> {
        require(query.size <= MAX_QUERY_SAMPLES)
        if (prepared.none { it.samples.size <= query.size }) return emptyList()
        return measureMono8k(Query(query))
    }

    fun measureMono8k(query: Query): List<CryWaveformFit> {
        val eligible = prepared.filter { it.samples.size <= query.length }
        val size = query.spectrumSize
        val real = query.real
        val imaginary = query.imaginary
        val sums = query.sums
        val squares = query.squares
        val productR = query.productR
        val productI = query.productI
        return eligible.map { ref ->
            val n = ref.samples.size
            val spectrum = ref.spectrum?.takeIf { it.real.size == size } ?: run {
                val r = DoubleArray(size) { if (it < n) ref.samples[n - 1 - it] else 0.0 }
                val im = DoubleArray(size)
                transform(r, im, inverse = false)
                Spectrum(r, im).also { ref.spectrum = it }
            }
            fun invertFull() {
                for (i in 0 until size) {
                    productR[i] = real[i] * spectrum.real[i] - imaginary[i] * spectrum.imaginary[i]
                    productI[i] = real[i] * spectrum.imaginary[i] + imaginary[i] * spectrum.real[i]
                }
                transform(productR, productI, inverse = true)
            }
            val packed = if (packedRealCorrelation) query.packed else null
            if (packed == null) invertFull() else packed.invert(real, imaginary, spectrum.real, spectrum.imaginary)
            var best = 0.0
            var second = 0.0
            var offset = 0
            fun scan(usePacked: Boolean) {
                for (i in 0..query.length - n) {
                    val sum = sums[i + n] - sums[i]
                    val variance = (squares[i + n] - squares[i] - sum * sum / n).coerceAtLeast(0.0)
                    if (variance <= 0.0) continue
                    val index = i + n - 1
                    val value = if (usePacked && packed != null) packed[index] else productR[index]
                    val correlation = (abs(value) / sqrt(variance * ref.energy)).coerceIn(0.0, 1.0)
                    if (correlation > best) {
                        if (usePacked) second = best
                        best = correlation
                        offset = i
                    } else if (usePacked && correlation > second) second = correlation
                }
            }
            scan(packed != null)
            if (packed != null && best > 0.0 && best - second <= NEAR_TIED_OFFSET) {
                // Different FFT arithmetic can move the last few bits. Let the existing
                // full inverse decide coincident peaks using the original tie behavior.
                invertFull()
                best = 0.0
                second = 0.0
                offset = 0
                scan(false)
            }
            CryWaveformFit(ref.reference.speciesId, ref.reference.sha256, best.toFloat(),
                offset.toLong() * 1_000_000_000L / RATE, n.toLong() * 1_000_000_000L / RATE)
        }.sortedWith(compareByDescending<CryWaveformFit> { it.correlation }.thenBy { it.speciesId }.thenBy { it.referenceSha256 })
    }

    companion object {
        const val RATE = 8_000
        const val MAX_QUERY_SAMPLES = RATE * 4
        const val MAX_REFERENCES = 32
        private const val NEAR_TIED_OFFSET = 1e-9
        // At most one immutable rotation table per bounded, power-of-two query size.
        private val packedRotations = Array(33 - Integer.numberOfLeadingZeros(MAX_QUERY_SAMPLES - 1)) { i ->
            lazy { PackedRotation(1 shl i) }
        }
        private const val MIN_REFERENCE_SAMPLES = RATE / 10

        /** In-place radix-two FFT; inverse includes normalization. */
        private fun transform(real: DoubleArray, imaginary: DoubleArray, inverse: Boolean) {
            val n = real.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) {
                    val r = real[i]; real[i] = real[j]; real[j] = r
                    val im = imaginary[i]; imaginary[i] = imaginary[j]; imaginary[j] = im
                }
            }
            var length = 2
            while (length <= n) {
                val angle = (if (inverse) 2 else -2) * PI / length
                val stepR = cos(angle); val stepI = sin(angle)
                var start = 0
                while (start < n) {
                    var wR = 1.0; var wI = 0.0
                    for (k in 0 until length / 2) {
                        val a = start + k; val b = a + length / 2
                        val r = real[b] * wR - imaginary[b] * wI
                        val im = real[b] * wI + imaginary[b] * wR
                        real[b] = real[a] - r; imaginary[b] = imaginary[a] - im
                        real[a] += r; imaginary[a] += im
                        val nextR = wR * stepR - wI * stepI
                        wI = wR * stepI + wI * stepR; wR = nextR
                    }
                    start += length
                }
                length *= 2
            }
            if (inverse) for (i in 0 until n) { real[i] /= n; imaginary[i] /= n }
        }
    }
}
