package com.example.overdex.battle.replay

import com.example.overdex.battle.audio.CryWaveformMatcher
import com.example.overdex.battle.audio.CryWaveformReference
import com.example.overdex.battle.audio.Pcm16Audio
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ReplayEndingAudioReuseTest {
    private fun signal(seed: Int, size: Int = 3200): ShortArray {
        val random = Random(seed)
        return ShortArray(size) { random.nextInt(-5000, 5001).toShort() }
    }

    private fun mono(samples: ShortArray) = Pcm16Audio(8000, 1, samples)

    @Test fun preparedPairsRetainEveryQualifyingScoreOffsetAndSource() {
        val a = signal(1)
        val b = signal(2)
        val refs = listOf(
            ReplayAudioReference("First", false, null, "a", mono(a)),
            ReplayAudioReference("Second", false, null, "b", mono(b)),
            ReplayAudioReference("Second", false, null, "other", mono(signal(3))),
        )
        val search = ReplayMixedAudioRecovery.StrongOnsetSearch(refs)
        val blend = signal(4, 8000)
        for (i in a.indices) blend[i + 400] = (a[i] + b[i] + blend[i + 400] / 3).toShort()
        val windows = listOf(
            blend, a, ShortArray(8000), signal(6, 8000),
            a.copyOfRange(0, 1600) + ShortArray(1600),
            ShortArray(1600) + b.copyOfRange(1600, 3200),
            ShortArray(4800) + b,
            a.copyOfRange(0, 1600) + ShortArray(40) + a.copyOfRange(1600, 3200),
            a.copyOfRange(0, 1600) + ShortArray(41) + a.copyOfRange(1600, 3200),
            blend,
        )
        val results = windows.mapIndexed { i, samples ->
            val t = i * 791_321_123L
            // The general path independently evaluates all three overlapping offsets.
            val exhaustive = ReplayMixedAudioRecovery.measure(mono(samples), "source$i", t, "clip$i",
                refs, shortFragments = true).filter { fit -> fit.fragments.all { it.correlation >= .30f } }
            val prepared = search.measure(samples, "source$i", t, "clip$i")
            assertEquals("window $i", exhaustive, prepared)
            prepared
        }
        assertEquals(listOf("First", "Second"), results.first().map { it.moveName })
        assertTrue((2..5).all { results[it].isEmpty() })
        assertEquals(600_000_000L, results[6].single().estimatedOnsetNanos - 6 * 791_321_123L)
        assertEquals(1, results[7].size) // 5 ms exactly.
        assertTrue(results[8].isEmpty())
        assertEquals("source9", results.last().first().fragments.first().articleId)
    }

    @Test fun sharedVarianceTracksBothWindowAndReferenceLength() {
        val samples = signal(9, 9600)
        val query = CryWaveformMatcher.Query(samples)
        val lengths = listOf(1600, 1600, 4800, 2400, 1600, 9600, 4800)
        for ((i, length) in lengths.withIndex()) {
            val offset = (samples.size - length) / 2
            val part = samples.copyOfRange(offset, offset + length)
            part[0] = 0
            val matcher = CryWaveformMatcher(listOf(CryWaveformReference(i + 1, "ref$i", mono(part))),
                packedRealCorrelation = i % 2 == 0)
            val expected = matcher.measureMono8k(samples)
            val actual = matcher.measureMono8k(query)
            assertEquals(expected, actual)
            assertEquals(offset * 125_000L, actual.single().offsetNanos)
            assertTrue(actual.single().correlation > .99f)
        }
    }

    @Test fun screeningPreservesThresholdsOffsetsAndFullCompetition() {
        val ref = signal(10, 4800)
        val partner = signal(11, 4800)
        val matcher = CryWaveformMatcher(listOf(
            CryWaveformReference(1, "target", mono(ref)),
            CryWaveformReference(2, "rival", mono(partner))
        ), packedRealCorrelation = true)
        fun compare(samples: ShortArray) {
            val expected = matcher.measureMono8k(samples)
            val query = CryWaveformMatcher.Query(samples, screenHalfWindows = true)
            for (minimum in listOf(.80f, .90f, .95f, .98f, expected.first().correlation)) {
                assertEquals(expected.any { it.correlation >= minimum }, matcher.reaches(query, minimum))
            }
            assertEquals(expected, matcher.measureMono8k(query))
        }
        for (offset in listOf(0, 1199, 1200, 2401, 3599, 4800)) {
            val samples = signal(14, 9600)
            ref.copyInto(samples, offset)
            compare(samples)
        }
        compare(ref + partner)
        compare(ShortArray(9600))
        compare(ShortArray(9600) { if (it == 7100) 31999 else 32000 })
        compare(signal(15, 9600))
        compare(signal(16, 8192))
        // Different frequency bands make the upper bound conclusive even before correlation.
        val low = ShortArray(9600) { if ((it / 60) % 2 == 0) 5000 else -5000 }
        val high = ShortArray(4800) { if (it % 2 == 0) 5000 else -5000 }
        val query = CryWaveformMatcher.Query(low, screenHalfWindows = true)
        assertTrue(query.canScreen(high.size))
        val highMatcher = CryWaveformMatcher(listOf(CryWaveformReference(1, "high", mono(high))), true)
        assertFalse(highMatcher.reaches(query, .80f))
        assertEquals(highMatcher.measureMono8k(low), highMatcher.measureMono8k(query))
    }
}
