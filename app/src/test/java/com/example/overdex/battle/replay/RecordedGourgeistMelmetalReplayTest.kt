package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import kotlinx.serialization.json.Json
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedGourgeistMelmetalReplayTest {
    @Test fun videoReviewRestoresEntryAndBothBlockedChargesWithoutRewritingArchive() {
        val path = System.getenv("OVERDEX_GOURGEIST_MELMETAL_FIXTURE")?.let(::File)
        assumeTrue("Set OVERDEX_GOURGEIST_MELMETAL_FIXTURE to the private fixture directory", path?.isDirectory == true)
        val dir = requireNotNull(path)
        val archive = dir.listFiles()!!.single { it.name.endsWith(".odxmatch.zip") }.inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val original = MatchArchiveSerializer.serialize(archive)
        val review = Json.decodeFromString<ReplayVideoReview>(File(dir, "review.json").readText())
        val model = MatchReplayModel(archive, videoReview = review)
        val go = requireNotNull(model.matchStartNanos)
        fun at(millis: Long) = model.sceneAt(go + millis * 1_000_000L)
        assertEquals("Turtonator", at(19_400).player?.speciesName)
        assertEquals("Gourgeist", at(19_700).player?.speciesName)
        assertEquals("Gourgeist", at(21_449).player?.speciesName)
        assertTrue(requireNotNull(at(21_449).playerHp?.filledFraction) > .88f)
        assertEquals("Melmetal", at(103_000).opponent?.speciesName)
        assertTrue(requireNotNull(at(103_000).opponentHp?.filledFraction) > 0f)
        assertEquals("Melmetal", at(107_000).opponent?.speciesName)
        assertEquals("Camerupt", at(112_750).player?.speciesName)
        assertEquals("Camerupt", at(124_800).player?.speciesName)
        for ((move, interval) in mapOf("Dynamic Punch" to (112_700L..114_300L), "Double Iron Bash" to (124_500L..125_300L))) {
            val actions = interval.step(30).flatMap { at(it).chargedMoveActions }.filter { it.moveName == move }
            assertTrue("Missing animation for $move", actions.isNotEmpty())
            assertTrue("Missing review-confirmed block for $move", actions.any { it.side == "OPPONENT" && it.hitsProtectShield })
        }
        assertEquals("Melmetal", at(125_200).opponent?.speciesName)
        assertFalse(requireNotNull(at(125_200).opponent).isFainted)
        assertTrue(requireNotNull(at(125_510).opponent).isFainted)
        assertEquals("WIN", at(132_200).outcome)
        assertTrue("A reviewed departure is not a finishing-move claim", model.finishingAttributions.none {
            it.recipientSpeciesName == "Melmetal"
        })

        val withoutEntryAndFinal = MatchReplayModel(archive, videoReview = review.copy(entry = null, departure = null))
        assertNotEquals("Gourgeist", withoutEntryAndFinal.sceneAt(go + 20_300_000_000L).player?.speciesName)
        assertFalse(requireNotNull(withoutEntryAndFinal.sceneAt(go + 125_510_000_000L).opponent).isFainted)
        val noReliableCountLink = archive.copy(articles = archive.articles.filterNot {
            it.articleId == "8fb6f3ec-7154-4db5-b9ae-2ed9eca8d852"
        }.map { row ->
            if (row.articleId == "d92340a8-7d34-4390-9865-c7227cb9c680") row.copy(
                evidenceReferences = row.evidenceReferences.orEmpty().filterNot { it == "c4865945-781f-420c-a659-0f7a667e6dd1" }
            ) else row
        })
        assertNotEquals("Melmetal", MatchReplayModel(noReliableCountLink).sceneAt(go + 103_000_000_000L).opponent?.speciesName)
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
    }
}
