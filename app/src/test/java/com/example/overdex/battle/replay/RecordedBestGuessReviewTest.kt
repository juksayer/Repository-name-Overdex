package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedBestGuessReviewTest {
    private fun load(id: String): MatchArchive {
        val directory = System.getenv("OVERDEX_POST_CREDIT")
        assumeTrue("Set OVERDEX_POST_CREDIT to the paired Dec. 1 recordings", directory != null)
        val path = File(requireNotNull(directory)).listFiles()!!.single { id in it.name && it.name.endsWith(".odxmatch.zip") }
        return ZipFile(path).use {
            MatchArchiveSerializer.deserialize(it.getInputStream(it.getEntry("timeline.json")).bufferedReader().readText())
        }
    }

    private fun MatchReplayModel.faint(name: String) = eventMarkers.single {
        it.kind == ReplayEventMarkerKind.FAINT && name in it.label
    }

    private fun MatchArchive.withoutOpponentShields() = copy(articles = articles.filterNot {
        (it.payload as? ArchivedOpponentBattleResourceCountMeasured)?.resource == "SHIELDS"
    })

    @Test fun clefableGetsAReviewGuessOnlyWhenShieldEvidenceIsMissing() {
        val archive = load("eb4c06a4")
        val original = MatchReplayModel(archive).faint("Clefable")
        assertEquals("Rock Tomb", original.finishingAttribution?.moveName)
        assertNull(original.bestGuess)

        val masked = archive.withoutOpponentShields()
        val replay = MatchReplayModel(masked)
        val faint = replay.faint("Clefable")
        val guess = requireNotNull(faint.bestGuess)
        assertEquals("Rock Tomb", guess.moveName)
        assertEquals("Camerupt", guess.attackerSpeciesName)
        assertEquals("PLAYER", guess.attackingSide)
        assertNull(faint.finishingAttribution)
        assertFalse(replay.finishingAttributions.any { it.recipientSpeciesName == "Clefable" })
        val decision = requireNotNull(replay.faintDecision(faint))
        assertEquals(guess, decision.bestGuess)
        assertTrue(decision.entries.any { "Shield readings missing" in it.description })
        assertTrue(decision.entries.any { "66/189" in it.description || "Verified empty HP bar" in it.description })
        assertTrue(decision.entries.any { "3 → 2" in it.description })
        assertTrue(guess.evidence.flatMap { it.sourceArticleIds }.all { id -> masked.articles.any { it.articleId == id } })
        assertEquals(guess, MatchReplayModel(masked.copy(articles = masked.articles.reversed())).faint("Clefable").bestGuess)

        val shield = archive.articles.single { it.articleId.startsWith("8860cd8c-") }
        val contradicted = shield.copy(payload = (shield.payload as ArchivedOpponentBattleResourceCountMeasured).copy(visibleCount = 1))
        val blocked = MatchReplayModel(archive.copy(articles = archive.articles - shield + contradicted)).faint("Clefable")
        assertNull(blocked.finishingAttribution)
        assertNull(blocked.bestGuess)

        val source = archive.articles.single { it.articleId.startsWith("cf1b43c4-") }
        val cry = archive.articles.single { it.articleId.startsWith("df51653c-") }
        val blocker = source.copy(articleId = "test-intervening-block",
            sourceId = "ANNOUNCEMENT_WITNESS", payload = ArchivedRawText("Blocked!"),
            monotonicTimeNanos = cry.monotonicTimeNanos!! - 100_000_000L)
        assertNull(MatchReplayModel(masked.copy(articles = masked.articles + blocker)).faint("Clefable").bestGuess)
        val unfinished = masked.copy(articles = masked.articles.filterNot { it.payload is ArchivedMatchEnded })
        assertTrue(MatchReplayModel(unfinished).eventMarkers.none { it.bestGuess != null })
    }

    @Test fun trainerCauseReopensOnTheSameFaintWithoutCreatingAnotherMoveOrCredit() {
        val archive = load("eb4c06a4").withoutOpponentShields()
        val replay = MatchReplayModel(archive)
        val faint = replay.faint("Clefable")
        val start = requireNotNull(replay.matchStartNanos)
        val report = ReplayTrainerCorrection(UUID.randomUUID().toString(), archive.matchId, faint.atNanos - start,
            ReplayCorrectionKind.CHARGED_MOVE, ReplayCorrectionSide.PLAYER, "Camerupt", "Earth Power",
            authorName = "Test Trainer", createdAtMillis = 1L, reviewedFaintMarkerId = faint.id)
        val root = Files.createTempDirectory("overdex-faint-cause").toFile()
        try {
            ReplayTrainerCorrectionStore(root).add(report)
            val reopenedReport = ReplayTrainerCorrectionStore(root).list(archive.matchId).single()
            assertEquals(report, reopenedReport)
            val projection = ReplayTrainerProjection(archive.matchId, start, listOf(reopenedReport))
            val reopenedReplay = MatchReplayModel(archive)
            val reopenedFaint = reopenedReplay.faint("Clefable")
            val rendered = projection.applyFaintCause(reopenedFaint)
            assertEquals(report, rendered.trainerCause)
            assertEquals(reopenedFaint, rendered.copy(trainerCause = null))
            assertEquals(faint.bestGuess, reopenedReplay.faintDecision(rendered)?.bestGuess)
            assertTrue(rendered.description.contains("Trainer-corrected: Earth Power"))
            assertTrue(projection.markers().isEmpty())
            assertEquals(reopenedReplay.attackSoundEvents, projection.soundEvents(reopenedReplay.attackSoundEvents, reopenedReplay::sceneAt))
            assertNull(rendered.finishingAttribution)
            assertNull(projection.applyFaintCause(faint.copy(atNanos = faint.atNanos + 1)).trainerCause)
            assertNull(projection.applyFaintCause(faint.copy(id = "unrelated")).trainerCause)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun seviperDoesNotGetAGuessFromItsOwnAttack() {
        val replay = MatchReplayModel(load("79e0b5a3"))
        val faint = replay.faint("Seviper")
        assertNull(faint.finishingAttribution)
        assertNull(faint.bestGuess)
    }
}
