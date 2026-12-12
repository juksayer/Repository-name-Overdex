package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchiveSerializer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.zip.ZipFile

class RecordedMoondropDrainPunchHandoffTest {
    @Test fun `the saved two-to-one loss names Sealeo without inventing impact credit`() {
        val path = System.getenv("OVERDEX_DRAIN_REVIEW")
        assumeTrue("Set OVERDEX_DRAIN_REVIEW to the original e7d493f5 archive", path != null)
        val archive = ZipFile(requireNotNull(path)).use {
            MatchArchiveSerializer.deserialize(it.getInputStream(it.getEntry("timeline.json")).bufferedReader().readText())
        }
        assertEquals("e7d493f5-fa6a-47a6-8f77-404ee1a21496", archive.matchId)
        val count = "0c465b2b-c5be-4668-b968-404cbdda5813"
        fun markers(input: MatchArchive) = MatchReplayModel(input).eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT }
        val markers = markers(archive)
        val sealeo = markers.single { it.label.contains("Sealeo") }
        assertEquals("OPPONENT", sealeo.side)
        assertNull(sealeo.finishingAttribution)
        assertTrue(count in sealeo.sourceArticleIds)
        val proofPrefixes = listOf("c848c08c-", "e2ca9488-", "4f99283a-", "d4d31ee3-", "5a1fa794-", "d7f79325-")
        for (prefix in proofPrefixes) {
            assertTrue("missing evidence: $prefix", sealeo.sourceArticleIds.any { it.startsWith(prefix) })
        }
        assertEquals("Sludge Bomb", markers.single { it.label.contains("Vaporeon") }.finishingAttribution?.moveName)
        assertTrue(markers.none { it.label.contains("Unknown") })
        assertTrue(archive.articles.any {
            it.articleId.startsWith("4fd5e91c-") &&
                (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.speciesName == "Sealeo"
        })
        // Remove either cry or the old low bar. Full Replay must not rubber-stamp the archived label.
        for (prefix in proofPrefixes.take(3)) {
            val control = archive.copy(articles = archive.articles.filterNot { it.articleId.startsWith(prefix) })
            assertTrue("Sealeo survived evidence removal: $prefix",
                markers(control).any { it.label.contains("Unknown") && count in it.sourceArticleIds })
        }
    }
}
