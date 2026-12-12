package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedLateCarbinkCountTest {
    @Test fun carbinkStaysVisibleThroughTheCountThatBelongsToForretress() {
        val file = System.getenv("OVERDEX_DEC04_LATE_CARBINK_COUNT")?.let(::File)
        assumeTrue("Set OVERDEX_DEC04_LATE_CARBINK_COUNT to the original Rock Tomb archive", file?.isFile == true)
        val archive = requireNotNull(file).inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val model = MatchReplayModel(archive)
        val start = requireNotNull(model.matchStartNanos)
        for (millis in 28_600L..29_950L step 50) {
            val opponent = model.sceneAt(start + millis * 1_000_000).opponent
            assertEquals("Opponent at GO+${millis}ms", "Carbink", opponent?.speciesName)
            assertFalse(requireNotNull(opponent).isFainted)
        }
        assertTrue(model.eventMarkers.any { it.kind == ReplayEventMarkerKind.FAINT && "Forretress" in it.label })

        // A later matching name without a link to this count is insufficient.
        val unlinked: MatchArchive = archive.copy(articles = archive.articles.map { row ->
            val species = row.payload as? ArchivedActivePokemonSpeciesWitnessed
            if (row.sourceId == "OPPONENT_SPECIES_OVERLAY_PIPELINE" && species?.speciesId == 703) {
                row.copy(evidenceReferences = row.evidenceReferences.orEmpty().filterNot { it.startsWith("d4d7f02b") })
            } else row
        })
        assertNull(MatchReplayModel(unlinked).sceneAt(start + 29_000_000_000).opponent)
    }
}
