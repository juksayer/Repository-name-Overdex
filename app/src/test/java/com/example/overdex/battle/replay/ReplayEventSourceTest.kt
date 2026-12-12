package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ReplayEventSourceTest {
    private fun row(id: String, at: Long, parents: List<String> = emptyList()) =
        ArchivedRealityArticle(id, "m", at, at, "TEST", ArchivedRawText(id), parents, null, null, null, at)

    @Test fun citationsDistinguishRecordedEntriesFromReconstructionAndMissingReferences() {
        val source = row("observed", 10)
        val support = row("prior rhythm", 4)
        val replay = row("reconstructed", 12, listOf("observed", "prior rhythm", "reconstructed"))
        val index = ReplayEventSourceIndex(listOf(source, support), listOf(replay)) { (it.payload as ArchivedRawText).value }
        val marker = ReplayEventMarker("event", ReplayEventMarkerKind.CHARGED_MOVE, 12, "PLAYER", "Charge",
            sourceArticleIds = listOf("observed", "reconstructed", "lost"), supportingArticleIds = listOf("prior rhythm"))
        val found = index.read(marker)
        assertEquals(mapOf("observed" to ReplayEventSourceKind.TIMELINE,
            "reconstructed" to ReplayEventSourceKind.DERIVED, "lost" to ReplayEventSourceKind.NOT_RETAINED,
            "prior rhythm" to ReplayEventSourceKind.TIMELINE_SUPPORT), found.associate { it.id to it.kind })
        assertEquals(10L, found.single { it.id == "observed" }.atNanos)
        assertEquals(4, found.size)
    }

    @Test fun projectedRhythmAndTrainerCorrectionAreNotDirectWitnesses() {
        val support = row("cadence anchor", 4)
        val index = ReplayEventSourceIndex(listOf(support), emptyList()) { "Rock Tomb" }
        val mark = ReplayEventMarker("event", ReplayEventMarkerKind.FAST_MOVE, 12, "PLAYER", "Inferred",
            supportingArticleIds = listOf(support.articleId))
        assertEquals(ReplayEventSourceKind.TIMELINE_SUPPORT, index.read(mark).single().kind)
        assertTrue(index.read(mark.copy(supportingArticleIds = emptyList())).isEmpty())
        val trainer = ReplayTrainerCorrection(UUID.randomUUID().toString(), "m", 1,
            ReplayCorrectionKind.CHARGED_MOVE, ReplayCorrectionSide.PLAYER, "Camerupt", "Rock Tomb",
            authorName = "Trainer", createdAtMillis = 1)
        assertEquals(ReplayEventSourceKind.TRAINER, index.read(mark.copy(trainerCause = trainer)).first().kind)
        assertEquals(ReplayEventSourceKind.TRAINER, index.read(mark.copy(id = "trainer:" + trainer.id)).first().kind)
    }

    @Test fun linksSeekToExactWitnessTimeAndNeverToAnInferredOrClampedTime() {
        val witnessed = 4_123_456_789L
        val recorded = row("frame", witnessed).copy(recordedAt = witnessed + 2_000_000_000L)
        val index = ReplayEventSourceIndex(listOf(recorded), listOf(row("inferred", witnessed))) { "Frame" }
        val marker = ReplayEventMarker("event", ReplayEventMarkerKind.FAINT, witnessed + 500_000_000L,
            "OPPONENT", "Faint", sourceArticleIds = listOf("frame", "inferred", "not retained"))
        val playback = 4_000_000_000L..7_000_000_000L
        val sources = index.read(marker).associateBy { it.id }
        val source = sources.getValue("frame")
        assertEquals(witnessed, source.witnessTimeIn(playback))
        assertEquals(witnessed, index.recorded("frame")?.witnessTimeIn(playback))
        assertNull(index.recorded("inferred"))
        assertNull(sources.getValue("inferred").witnessTimeIn(playback))
        assertNull(sources.getValue("not retained").witnessTimeIn(playback))
        assertNull(source.witnessTimeIn(5_000_000_000L..7_000_000_000L))
        assertNull(source.witnessTimeIn(0L..4_000_000_000L))
    }

    @Test fun sameIdWithConflictingRecordedRowsCannotBecomeASource() {
        val a = row("duplicate", 5)
        val b = row("duplicate", 7)
        val index = ReplayEventSourceIndex(listOf(a, b), listOf(a)) { "Do not use" }
        val marker = ReplayEventMarker("event", ReplayEventMarkerKind.SHIELD, 7, "PLAYER", "Shield used",
            sourceArticleIds = listOf(a.articleId))
        val only = index.read(marker).single()
        assertEquals(ReplayEventSourceKind.NOT_RETAINED, only.kind)
        assertNull(only.atNanos)
    }
}
