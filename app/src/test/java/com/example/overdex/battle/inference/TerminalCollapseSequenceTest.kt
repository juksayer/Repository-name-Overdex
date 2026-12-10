package com.example.overdex.battle.inference

import com.example.overdex.battle.custody.TerminalParticleSample
import com.example.overdex.battle.custody.TerminalWhiteCore
import com.example.overdex.battle.custody.TerminalWhiteCoreReading
import org.junit.Assert.*
import org.junit.Test

class TerminalCollapseSequenceTest {
    @Test fun `sustained white core needs readable local clearance and not an isolated flash`() {
        fun frame(i: Int, core: TerminalWhiteCore?, readable: Boolean = true): TerminalEffectFrame {
            val step = 60_000_000L
            return TerminalEffectFrame("frame-$i", TerminalParticleSample(i * step, 0,
                (i - 1) * step, "SAMPLED", 544, 1136, listOf(0, 397, 337, 1114),
                1, i.toLong(), 0, emptyList(), whiteCore = if (readable) TerminalWhiteCoreReading(core) else null))
        }
        val bright = TerminalWhiteCore(110.0, 908.0, 1.0)
        val far = TerminalWhiteCore(210.0, 948.0, .99)
        val frames = listOf(frame(1, bright), frame(2, bright), frame(3, bright),
            frame(4, far), frame(5, null), frame(6, null))
        assertEquals(360_000_000L, TerminalWhiteCoreSequences.find(frames.reversed()).single().clearedAt)
        assertTrue(TerminalWhiteCoreSequences.find(frames.dropLast(1)).isEmpty())
        assertTrue(TerminalWhiteCoreSequences.find(frames.take(1) + frames.takeLast(2)).isEmpty())
        assertTrue(TerminalWhiteCoreSequences.find(frames.dropLast(1) + frame(6, null, false)).isEmpty())
    }

    @Test fun `factory crop full recordings preserve finishes and expose QTE lookalikes at twenty Hz`() {
        // Wider territory includes five visually reviewed QTE lookalikes, plus the two
        // final charged collapses. These are effect sequences, never standalone faints.
        val expected = mapOf(
            "211335" to listOf(181.400622222),
            "112107" to listOf(93.540211111, 95.022866666, 111.0607, 111.9284, 118.178833333),
            "124455" to listOf(133.554955555),
            "161531" to emptyList(), "190345" to emptyList())
        for ((stamp, ends) in expected) {
            val actual = TerminalCollapseSequences.find(TerminalSequenceFixtures.factoryFrames(stamp))
            assertEquals(stamp, ends.size, actual.size)
            ends.zip(actual).forEach { (time, seq) -> assertEquals(stamp, time, seq.clearedAt / 1e9, 0.000001) }
        }
    }
    @Test fun `full five-recording numeric corpus preserves two finishes and the competing QTE sequence`() {
        val expected = mapOf("211335" to listOf(181.400622222), "112107" to listOf(111.901422222,118.137611111),
            "124455" to emptyList(), "161531" to emptyList(), "190345" to emptyList())
        for ((stamp, ends) in expected) {
            val actual = TerminalCollapseSequences.find(TerminalSequenceFixtures.frames(stamp))
            assertEquals(stamp, ends.size, actual.size)
            ends.zip(actual).forEach { (time, seq) -> assertEquals(time, seq.clearedAt / 1e9, 0.000001) }
        }
    }

    @Test fun `source reordering and duplicate batch deliveries cannot change the sequence`() {
        val frames = TerminalSequenceFixtures.frames("211335").filter { it.sample.sourceAtNanos in 180_500_000_000L..182_000_000_000L }
        val expected = TerminalCollapseSequences.find(frames)
        assertEquals(1, expected.size)
        assertEquals(expected, TerminalCollapseSequences.find(frames.reversed() + frames))
    }

    @Test fun `live ordered readings complete the same recorded collapse without an article id`() {
        val frames = TerminalSequenceFixtures.frames("211335").filter {
            it.sample.sourceAtNanos in 180_500_000_000L..182_000_000_000L
        }
        val expected = TerminalCollapseSequences.find(frames).single().copy(evidenceReferences = emptyList())
        val live = TerminalCollapseSequences.OrderedTracker()
        val received = frames.mapNotNull { live.accept(it.sample) }
        assertEquals(listOf(expected), received)

        // Missing one of the two readable clearance frames interrupts the live sequence.
        val interrupted = TerminalCollapseSequences.OrderedTracker()
        assertTrue(frames.mapNotNull {
            if (it.sample.sourceAtNanos == expected.clearedAt) {
                interrupted.interrupt()
                null
            } else interrupted.accept(it.sample)
        }.isEmpty())
    }

    @Test fun `missing obscured conflicting or moved frames cannot provide the two clear observations`() {
        val frames = TerminalSequenceFixtures.frames("211335").filter { it.sample.sourceAtNanos in 180_500_000_000L..181_450_000_000L }
        val clear = TerminalCollapseSequences.find(frames).single().clearedAt
        for (status in listOf("OBSCURED", "SOURCE_GAP", "SOURCE_STALE", "CLUTTER", "BASELINE")) {
            assertTrue(status, TerminalCollapseSequences.find(frames.map {
                if (it.sample.sourceAtNanos == clear) it.copy(sample = it.sample.copy(status = status)) else it
            }).isEmpty())
        }
        val last = frames.single { it.sample.sourceAtNanos == clear }
        assertTrue(TerminalCollapseSequences.find(frames + last.copy(sample=last.sample.copy(flashes=frames.first().sample.flashes,
            status="OBSCURED"))).isEmpty())
        assertTrue(TerminalCollapseSequences.find(frames.map { if (it == last)
            it.copy(sample=it.sample.copy(publicationStream=99)) else it }).isEmpty())
        assertTrue(TerminalCollapseSequences.find(frames.map { if (it == last)
            it.copy(sample=it.sample.copy(sourceWidth=1080)) else it }).isEmpty())
    }
}
