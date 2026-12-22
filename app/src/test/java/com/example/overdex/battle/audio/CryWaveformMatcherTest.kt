package com.example.overdex.battle.audio

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class CryWaveformMatcherTest {
    private fun audio(samples: ShortArray) = Pcm16Audio(8_000, 1, samples)
    private fun signal(seed: Int, length: Int = 1600): ShortArray {
        val random = Random(seed)
        return ShortArray(length) { random.nextInt(-6000,6001).toShort() }
    }
    @Test fun `localizes a full cry through gain polarity offset and independent noise`() {
        val reference=signal(1)
        val query=signal(2,12000)
        for(i in reference.indices) query[i+3217]=(-reference[i]*2+query[i]/4+1000).toShort()
        val result=CryWaveformMatcher(listOf(CryWaveformReference(42,"ref",audio(reference)))).measure(audio(query)).single()
        assertEquals(3217L*1_000_000_000/8000,result.offsetNanos)
        assertEquals(200_000_000L,result.durationNanos)
        assertTrue(result.correlation>.98f)
    }
    @Test fun `equal amplitude envelopes do not make unrelated waveforms the same cry`() {
        val ref=signal(1);val other=signal(2)
        val fit=CryWaveformMatcher(listOf(CryWaveformReference(42,"ref",audio(ref)))).measure(audio(other)).single()
        assertTrue(fit.correlation<.15f)
    }
    @Test fun `silence short windows and empty candidate pools cannot match`() {
        val matcher=CryWaveformMatcher(listOf(CryWaveformReference(42,"ref",audio(signal(1)))))
        assertEquals(0f,matcher.measure(audio(ShortArray(3000))).single().correlation)
        assertTrue(matcher.measure(audio(ShortArray(100))).isEmpty())
        assertTrue(CryWaveformMatcher(emptyList()).measure(audio(signal(2))).isEmpty())
    }
    @Test fun `cached transforms remain correct when window size changes`() {
        val reference=signal(1)
        val matcher=CryWaveformMatcher(listOf(CryWaveformReference(42,"ref",audio(reference))))
        for(length in listOf(4000,9000,4000)) {
            val query=ShortArray(length); reference.copyInto(query,1000)
            val fit=matcher.measure(audio(query)).single()
            assertEquals(125_000_000L,fit.offsetNanos)
            assertEquals(1f,fit.correlation,.00001f)
        }
    }

    @Test fun `one query retains the same fits across independent reference pools`() {
        val first = signal(4)
        val second = signal(5, 2400)
        val samples = signal(6, 7800)
        first.copyInto(samples, 1735)
        second.copyInto(samples, 4991)
        val firstPool = CryWaveformMatcher(listOf(CryWaveformReference(42, "first", audio(first))))
        val secondPool = CryWaveformMatcher(listOf(CryWaveformReference(334, "second", audio(second))))
        val query = CryWaveformMatcher.Query(samples)

        assertEquals(firstPool.measureMono8k(samples), firstPool.measureMono8k(query))
        assertEquals(secondPool.measureMono8k(samples), secondPool.measureMono8k(query))
        assertEquals(1735 * 125_000L, firstPool.measureMono8k(query).single().offsetNanos)
        assertEquals(4991 * 125_000L, secondPool.measureMono8k(query).single().offsetNanos)
    }

    @Test fun `packed replay fits agree at even odd and edge offsets and preserve repeated peaks`() {
        val first = signal(10)
        val second = signal(11, 3071)
        val references = listOf(
            CryWaveformReference(42, "first", audio(first)),
            CryWaveformReference(334, "second", audio(second)),
            CryWaveformReference(475, "rival", audio(signal(12, 800))),
        )
        val full = CryWaveformMatcher(references)
        val packed = CryWaveformMatcher(references, packedRealCorrelation = true)
        for (length in listOf(1600, 4095, 4096, 4097, 9600, 32000, 4096)) {
            val last = length - first.size
            for (offset in listOf(0, minOf(7, last), last).distinct()) {
                val query = signal(length + offset, length)
                first.copyInto(query, offset)
                val expected = full.measureMono8k(query)
                assertEquals(expected, packed.measureMono8k(query))
                assertEquals(offset * 125_000L, expected.first().offsetNanos)
            }
        }
        val repeated = signal(13, 9600)
        first.copyInto(repeated, 401)
        first.copyInto(repeated, 6100)
        assertEquals(full.measureMono8k(repeated), packed.measureMono8k(repeated))
        assertEquals(full.measureMono8k(ShortArray(1600)), packed.measureMono8k(ShortArray(1600)))
    }

    @Test fun `screened query retains exact scores but recomputes unmeasured rivals`() {
        val ref = signal(50, 4800)
        val samples = signal(51, 9600)
        ref.copyInto(samples, 123)
        val winner = CryWaveformMatcher(listOf(CryWaveformReference(1, "same", audio(ref))), true)
        val rival = CryWaveformMatcher(listOf(CryWaveformReference(1, "same", audio(signal(52, 4800)))), true)
        val query = CryWaveformMatcher.Query(samples, screenHalfWindows = true)
        assertTrue(query.canScreen(4800))
        assertTrue(winner.reaches(query, .95f))
        assertEquals(1, query.rememberedFitCount)
        assertFalse(rival.reaches(query, .95f))
        assertEquals(winner.measureMono8k(samples), winner.measureMono8k(query))
        assertEquals(rival.measureMono8k(samples), rival.measureMono8k(query))
        assertNotEquals(winner.measureMono8k(query), rival.measureMono8k(query))
        assertEquals(0, CryWaveformMatcher.Query(samples).rememberedFitCount)
    }

    @Test(expected=IllegalArgumentException::class) fun `rejects an unbounded analysis window`() {
        CryWaveformMatcher(emptyList()).measureMono8k(ShortArray(32001))
    }

    @Test fun `full overlaps at either edge count but a cry split across the window boundary does not`() {
        val reference = signal(1, 1600)
        val matcher = CryWaveformMatcher(listOf(CryWaveformReference(42, "ref", audio(reference))))
        for (length in listOf(2048, 3099)) {
            for (offset in listOf(0, length - reference.size)) {
                val query = signal(2, length)
                reference.copyInto(query, offset)
                val fit = matcher.measureMono8k(query).single()
                assertEquals(offset * 125_000L, fit.offsetNanos)
                assertEquals(1f, fit.correlation, .00001f)
            }
            val split = signal(3, length)
            val half = reference.size / 2
            reference.copyInto(split, length - half, 0, half)
            reference.copyInto(split, 0, half)
            assertTrue(CryWaveformAcceptance.select(matcher.measureMono8k(split)).isEmpty())
        }
    }
}
