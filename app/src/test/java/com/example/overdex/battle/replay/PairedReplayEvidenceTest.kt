package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PairedReplayEvidenceTest {
    private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "kind" }

    @Test fun recordedPairPreservesSourceAndReversesFaintSide() {
        val fixture = File("/mnt/overdex-backup/archives/overdex-device-backups/2026-11-16-paired-hp-bounds/cross-view/paired-fixture.json")
        assumeTrue("Local paired match fixture unavailable", fixture.isFile)
        val root = json.parseToJsonElement(fixture.readText()).jsonObject
        fun archive(name: String): MatchArchive {
            val articles = root.getValue(name).jsonObject.getValue("articles").jsonArray.map {
                json.decodeFromString<ArchivedRealityArticle>(it.toString())
            }
            return MatchArchive(matchId = articles.first().matchId, articles = articles)
        }
        val moon = archive("moondrop")
        val pixel = archive("pixel")
        val beforeMoon = moon.articles.toList()
        val beforePixel = pixel.articles.toList()
        val paired = PairedReplayEvidenceBuilder.build(pixel, moon, listOf(
            PairedReplayAnchor("04db39d4-3ad1-4485-8ac1-6dd9bd723a97", "07c9c049-e716-4b01-963b-f343685f8bbe"),
            PairedReplayAnchor("0c345327-c707-40fc-aac6-681c75ff08bc", "5b757671-96ba-48a1-868c-92254df246c3"),
            PairedReplayAnchor("b203cd42-2a7c-4894-b779-6b5d04a6d85c", "c73343b2-22bf-435b-9963-28ec8bf41152"),
        ))
        val faint = paired.events.single { e -> e.observations.any { it.article.articleId == "1865ac8b-b0fe-42ba-a8ca-7f44420c8cd8" } }
        assertEquals("PLAYER", faint.observations.single().side)
        assertEquals("Mewtwo", faint.observations.single().species)
        assertEquals(beforeMoon, moon.articles)
        assertEquals(beforePixel, pixel.articles)
        assertEquals(paired.events.flatMap { it.observations }.size,
            paired.events.flatMap { it.observations }.map { it.archiveId to it.article.articleId }.distinct().size)

        // Repeated Discharge text exists at different turns; only matching
        // source-time neighborhoods may be offered as alignment anchors.
        val proposed = PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon)
        assertTrue(proposed.size >= 2)
        val autoPair = PairedReplayEvidenceBuilder.build(pixel, moon, proposed)
        assertTrue(autoPair.anchorResidualNanos < 750_000_000L)

        val model = MatchReplayModel(pixel)
        val start = requireNotNull(model.matchStartNanos)
        val cursor = start + 111_100_000_000L
        val combined = PairedReplayProjection(pixel.matchId, start, paired).apply(model.sceneAt(cursor), cursor)
        assertEquals("Mewtwo", combined.player?.speciesName)
        assertTrue(combined.player?.isFainted == true)
        if (combined.player?.knockoutBasis == "PAIRED_RECORD") {
            assertNull(combined.player?.finishingFastMoveAssociation)
            assertNull(combined.player?.finishingChargeAssociation)
        }
        val moonPair = PairedReplayEvidenceBuilder.build(moon, pixel,
            PairedReplayEvidenceBuilder.proposedAnchors(moon, pixel))
        val breaking = moonPair.events.flatMap { it.observations }.first {
            it.archiveId == pixel.matchId && it.kind == PairedReplayObservation.Kind.CHARGED_MOVE &&
                it.moveName == "Breaking Swipe"
        }
        val moonModel = MatchReplayModel(moon)
        val moonStart = requireNotNull(moonModel.matchStartNanos)
        val during = moonStart + breaking.offsetNanos - 200_000_000L
        val moonScene = PairedReplayProjection(moon.matchId, moonStart, moonPair).apply(moonModel.sceneAt(during), during)
        assertEquals("Garchomp", moonScene.opponent?.speciesName)
        assertEquals(1, moonScene.chargedMoveActions.count { it.side == "OPPONENT" && it.moveName == "Breaking Swipe" })
        assertNull(moonScene.chargedMoveActions.first { it.moveName == "Breaking Swipe" }.finishingAssociation)
    }

    private fun article(id: String, match: String, at: Long, p: ArchivedTestimonyPayload) =
        ArchivedRealityArticle(id, match, 0, 0, "test", p, emptyList(), null, null, emptyList(), at)
    private fun fast(side: String) = ArchivedFastMoveUseObserved("use", side,
        if (side == "PLAYER") "OPPONENT" else "PLAYER", attackerSpeciesName = "Garchomp", evidenceKinds = listOf("test"), basis = "test")
    private fun archive(id: String, attacks: List<Pair<String, Long>>, side: String): MatchArchive {
        val events = mutableListOf(article("go-$id", id, 1_000_000_000L, ArchivedMatchStarted),
            article("anchor-a-$id", id, 2_000_000_000L, ArchivedChargeMoveUsedAnnounced),
            article("anchor-b-$id", id, 5_000_000_000L, ArchivedChargeMoveUsedAnnounced))
        attacks.forEach { (name, t) -> events += article(name, id, t, fast(side)) }
        return MatchArchive(matchId = id, articles = events)
    }
    private val anchors = listOf(PairedReplayAnchor("anchor-a-a", "anchor-a-b"), PairedReplayAnchor("anchor-b-a", "anchor-b-b"))

    @Test fun pairedArchiveWithoutCountdownKeepsItsOriginalClockAndAttacks() {
        val first = archive("a", listOf("p" to 8_000_000_000L), "PLAYER")
        val second = archive("b", listOf("s" to 8_100_000_000L), "OPPONENT")
        val noStart = first.copy(articles = first.articles.filterNot { it.payload == ArchivedMatchStarted })
        val pair = PairedReplayEvidenceBuilder.build(noStart, second, anchors)
        val attacks = pair.events.single().observations
        assertEquals(setOf("p", "s"), attacks.map { it.article.articleId }.toSet())
        assertEquals(8_000_000_000L, attacks.single { it.article.articleId == "p" }.article.monotonicTimeNanos)
        assertFalse(noStart.articles.any { it.payload == ArchivedMatchStarted })
    }

    @Test fun duplicateIsPresentedOnceWithBothOriginalObservations() {
        val p = archive("a", listOf("p" to 8_000_000_000L), "PLAYER")
        val s = archive("b", listOf("s" to 8_100_000_000L), "OPPONENT")
        val events = PairedReplayEvidenceBuilder.build(p, s, anchors).events
        assertEquals(1, events.size)
        assertEquals(setOf("p", "s"), events.single().observations.map { it.article.articleId }.toSet())
        assertTrue(events.single().ambiguous)
    }

    @Test fun nearbyAlternativesAreNotSilentlyDiscarded() {
        val p = archive("a", listOf("p1" to 8_000_000_000L, "p2" to 8_300_000_000L), "PLAYER")
        val s = archive("b", listOf("s" to 8_100_000_000L), "OPPONENT")
        val events = PairedReplayEvidenceBuilder.build(p, s, anchors).events
        assertEquals(3, events.size)
        assertTrue(events.all { it.ambiguous && it.observations.size == 1 })
    }

    @Test fun nearbyFaintRemainsSeparateFromMove() {
        val p = archive("a", listOf("attack" to 8_000_000_000L), "PLAYER")
        val original = archive("b", emptyList(), "OPPONENT")
        val s = original.copy(articles = original.articles + article("faint", "b", 8_100_000_000L,
            ArchivedActivePokemonFaintedWitnessed("PLAYER", "Mewtwo", basis = "count")))
        val events = PairedReplayEvidenceBuilder.build(p, s, anchors).events
        assertEquals(2, events.size)
        assertEquals(setOf(PairedReplayObservation.Kind.FAST_MOVE, PairedReplayObservation.Kind.FAINT),
            events.map { it.observations.single().kind }.toSet())
    }
}
