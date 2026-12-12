package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReviewedQteConcessionTest {
    private val ms = 1_000_000L
    private fun row(id: String, t: Long, source: String, p: ArchivedTestimonyPayload) =
        ArchivedRealityArticle(id, "test", t, t, source, p, emptyList(), .99f, null, emptyList(), t * ms)
    private val qte = ReplayVideoReview.InterruptedQte("Forretress", "one", "hp", "great",
        10_300*ms, 10_500*ms, 10_950*ms, 12_300*ms)
    private val review = ReplayVideoReview("test", "go", "a".repeat(64), 1_000*ms, interruptedQte = qte)
    private fun archive() = MatchArchive(matchId = "test", articles = listOf(
        row("go", 1_000, "WITNESSED_BATTLE_START", ArchivedMatchStarted),
        row("opponent", 7_300, "OPPONENT_SPECIES_OVERLAY_PIPELINE",
            ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Forretress", 205)),
        row("hp", 8_100, "OPPONENT_ACTIVE_HP_BAR_WITNESS",
            ArchivedActiveHpBarMeasured("OPPONENT", 612, 770, 828, 787, .77f)),
        row("one", 8_500, "OPPONENT_POKE_BALLS_WITNESS",
            ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3)),
        row("great", 10_350, "QTE_PROGRESS_TEXT_WITNESS", ArchivedRawText("GREAT!")),
        row("win", 15_000, "BATTLE_INTERPRETER", ArchivedMatchEnded("WIN")),
    ))

    @Test fun orderedReviewedCutPreservesWinAndDoesNotCreditAFinish() {
        val archive = archive()
        val decision = requireNotNull(ReviewedQteConcession.resolve(archive, review))
        assertEquals(12_300*ms, decision.atNanos)
        assertTrue(decision.sourceArticleIds.containsAll(listOf("hp", "great", "win")))
        val replay = MatchReplayModel(archive, videoReview = review)
        assertNull(replay.sceneAt(12_300*ms).reviewedConcession)
        val scene = replay.sceneAt(15_000*ms)
        assertEquals("WIN", scene.outcome)
        assertEquals(ReplayCorrectionSide.OPPONENT, scene.reviewedConcession)
        assertNull(scene.likelyConcession)
        assertTrue(replay.finishingAttributions.isEmpty())
        assertTrue(replay.eventMarkers.any { it.kind == ReplayEventMarkerKind.CONCESSION && it.label == "Win by concession · Forretress on field" })
        assertEquals(6, archive.articles.size)
    }

    @Test fun damagedOrFinishedControlsAndWrongOrderDoNotBecomeConcessions() {
        val a = archive()
        fun rejects(p: ArchivedRealityArticle) = assertNull(ReviewedQteConcession.resolve(a.copy(articles = a.articles + p), review))
        rejects(row("release", 10_600, "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS", ArchivedChargeMoveUsedAnnounced))
        rejects(row("faint", 11_000, "OPPONENT_POKEMON_FAINT_WITNESS",
            ArchivedActivePokemonFaintedWitnessed("OPPONENT", "Forretress", 205, "VISIBLE_EMPTY")))
        rejects(row("weak", 11_000, "ANNOUNCEMENT_WITNESS", ArchivedRawText("Reconnecting")))
        rejects(row("zero", 11_000, "OPPONENT_POKE_BALLS_WITNESS",
            ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 0, 3)))
        assertNull(ReviewedQteConcession.resolve(a, review.copy(interruptedQte = qte.copy(playerReturnedVideoNanos = 13_000*ms))))
        assertNull(ReviewedQteConcession.resolve(a, review.copy(interruptedQte = qte.copy(opponentDuringVideoNanos = 9_000*ms))))
        assertNull(ReviewedQteConcession.resolve(a, review.copy(interruptedQte = qte.copy(qteArticleId = "missing"))))
        assertNull(ReviewedQteConcession.resolve(a, review.copy(recordingSha256 = "")))
        assertNull(ReviewedQteConcession.resolve(a.copy(articles = a.articles.filterNot { it.articleId == "win" }), review))
    }

    @Test fun forretressRecordingOnlyChangesWithItsReviewedCameraSequence() {
        val dir = System.getenv("OVERDEX_REVIEWED_QTE_SOURCE")?.let(::File)
        assumeTrue(dir?.isDirectory == true)
        val files = requireNotNull(dir!!.listFiles())
        val saved = files.single { it.name.endsWith(".odxmatch.zip") }
        val archive = saved.inputStream().use { MatchArchivePackageReader.read(it) }
        val review = Json.decodeFromString<ReplayVideoReview>(File(dir,"reviewed-qte.json").readText())
        val applied = MatchReplayModel(archive, videoReview = review)
        val end = requireNotNull(applied.matchEndNanos)
        assertEquals("WIN", applied.sceneAt(end).outcome)
        assertEquals(ReplayCorrectionSide.OPPONENT, applied.sceneAt(end).reviewedConcession)
        assertFalse(applied.finishingAttributions.any { it.faintSourceAtNanos >= requireNotNull(applied.combatEndNanos) - 12_000*ms })
        assertNull(MatchReplayModel(archive).sceneAt(end).reviewedConcession)
        // Negative footage excerpt: ordinary earlier charge moves through release, not back into active bubbles.
        assertNull(ReviewedQteConcession.resolve(archive, review.copy(interruptedQte =
            review.interruptedQte!!.copy(opponentDuringVideoNanos = 169_000*ms, playerReturnedVideoNanos = 170_200*ms))))
    }

    @Test fun reviewedBlackoutWithRemainingTargetsIsDistinctFromAReleasedMoveEvenWithoutACry() {
        val ready = row("ready", 9_000, "GET_READY_WITNESS", ArchivedGetReadyWitnessed)
        val a = archive().copy(articles = archive().articles + ready)
        val fade = ReplayVideoReview.QteBlackout("Forretress", "one", "hp", "great", "ready",
            10_700*ms, 11_100*ms, 11_500*ms, 16_000*ms)
        val v = review.copy(interruptedQte = null, qteBlackout = fade)
        assertNotNull(ReviewedQteConcession.resolve(a, v))
        assertNull(ReviewedQteConcession.resolve(a, v.copy(qteBlackout = fade.copy(
            targetsOverBlackVideoNanos = 11_000*ms))))
        assertNull(ReviewedQteConcession.resolve(a, v.copy(qteBlackout = fade.copy(
            winVideoNanos = 19_000*ms))))
        assertNull(ReviewedQteConcession.resolve(a, v.copy(qteBlackout = fade.copy(
            getReadyArticleId = "missing"))))
        assertNull(ReviewedQteConcession.resolve(a.copy(articles = a.articles +
            row("timeout", 12_000, "MATCH_OUTCOME_TEXT_WITNESS", ArchivedRawText("Time’s Up!"))), v))
        // Release + faint is a finish even if the cry lane heard nothing.
        val natural = a.copy(articles = a.articles + listOf(
            row("release", 10_650, "ANNOUNCEMENT_WITNESS", ArchivedRawText("Camerupt used Rock Tomb!")),
            row("impact", 10_900, "OPPONENT_ACTIVE_HP_BAR_WITNESS",
                ArchivedActiveHpBarMeasured("OPPONENT", 612, 770, 828, 787, 0f)),
            row("faint", 11_100, "OPPONENT_POKEMON_FAINT_WITNESS",
                ArchivedActivePokemonFaintedWitnessed("OPPONENT", "Forretress", 205, "VISIBLE_EMPTY"))))
        assertNull(ReviewedQteConcession.resolve(natural, v))
        assertNull(ReviewedQteConcession.resolve(a.copy(articles = a.articles + natural.articles.takeLast(3).first()), v))
    }

    @Test fun ninetalesRecordingUsesReviewedFadeWithoutInventingAFinishingHit() {
        val dir = System.getenv("OVERDEX_REVIEWED_FADE_SOURCE")?.let(::File)
        assumeTrue(dir?.isDirectory == true)
        val archive = File(dir, "source.odxmatch.zip").inputStream().use { MatchArchivePackageReader.read(it) }
        val v = Json.decodeFromString<ReplayVideoReview>(File(dir, "reviewed-fade.json").readText())
        val recordingHash = File(dir, "source.mp4").inputStream().use {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65536)
            while (true) {
                val read = it.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
            digest.digest().joinToString("") { b -> "%02x".format(b) }
        }
        assertEquals(v.recordingSha256, recordingHash)
        val replay = MatchReplayModel(archive, videoReview = v)
        val end = requireNotNull(replay.matchEndNanos)
        assertEquals("WIN", replay.sceneAt(end).outcome)
        assertEquals(ReplayCorrectionSide.OPPONENT, replay.sceneAt(end).reviewedConcession)
        assertNull(MatchReplayModel(archive).sceneAt(end).reviewedConcession)
        val blackout = requireNotNull(ReviewedQteConcession.resolve(archive, v)).atNanos
        assertFalse(replay.finishingAttributions.any { it.faintSourceAtNanos >= blackout })
        assertTrue(replay.eventMarkers.any { it.kind == ReplayEventMarkerKind.CONCESSION &&
            it.inferenceExplanation?.contains("blackout") == true })
    }
}
