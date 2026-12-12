package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.MatchArchivePackageReader
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedTurtonatorIncinerateMotionTest {
    @Test fun `reviewed motion and fire can start after the supported attack cycle begins`() {
        val file = File(System.getenv("OVERDEX_DEC05_TURTONATOR_ARCHIVE")
            ?: "/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs/final-copy/" +
                "2026-12-05_16-33-25_e38f4bb1-3f33-47f0-97c5-cff3820c06a4.odxmatch.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        val archive = file.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = Json.decodeFromString<ReplayVideoReview>(requireNotNull(
            javaClass.getResource("/replay/dec05-turtonator-incinerate-motion.json")).readText())
        val model = MatchReplayModel(archive, videoReview = review)
        val baseline = MatchReplayModel(archive)
        val start = requireNotNull(model.matchStartNanos)
        val motion = review.fastMoveMotion.single()
        val onset = review.at(motion.onsetVideoNanos, start)
        val peak = review.at(motion.peakVideoNanos, start)
        val fire = review.at(motion.effectVideoNanos, start)
        val settled = review.at(motion.settledVideoNanos, start)
        val impact = start + 48_927_148_233L
        val damageId = "e8883ba7-b219-48d8-b452-f0ef607f2138"

        val early = model.sceneAt(onset - 1)
        val logical = early.fastMoveActions.single { it.side == "PLAYER" }
        assertEquals(46_427_148_233L, logical.startedAtNanos - start)
        assertEquals(2_500_000_000L, logical.durationNanos)
        assertEquals(impact, logical.impactAtNanos)
        assertTrue(logical.sourceArticleIds.containsAll(listOf(motion.useArticleId, damageId)))
        assertEquals(setOf(impact), logical.damageObservationTimesNanos)
        assertEquals(0f, requireNotNull(early.reviewedFastMoveBodyProgress["PLAYER"]), 0f)
        assertEquals(1f, requireNotNull(model.sceneAt(peak).reviewedFastMoveBodyProgress["PLAYER"]), 0f)
        assertEquals(0f, model.sceneAt(settled).reviewedFastMoveBodyProgress["PLAYER"] ?: 0f, 0f)
        for (at in listOf(onset - 1, onset, peak, fire - 1)) {
            assertTrue(model.sceneAt(at).fastMoveArtworkActions.none { it.side == "PLAYER" })
        }

        val debut = model.sceneAt(fire).fastMoveArtworkActions.single { it.side == "PLAYER" }
        assertEquals(0f, debut.progress, 0f)
        assertEquals(logical.sourceArticleIds, debut.sourceArticleIds)
        val landing = model.sceneAt(impact).fastMoveArtworkActions.single { it.side == "PLAYER" }
        assertEquals(impact, landing.impactAtNanos)
        assertEquals(1f, landing.progress, 0f)
        assertEquals(landing, model.sceneAt(impact).fastMoveActions.single { it.side == "PLAYER" })
        val forward = listOf(onset - 1, onset, peak, fire - 1, fire, settled, impact)
        val expected = forward.map(model::sceneAt)
        for ((at, scene) in forward.zip(expected).asReversed()) {
            val original = baseline.sceneAt(at)
            assertEquals(scene, model.sceneAt(at))
            assertEquals(original.fastMoveActions, scene.fastMoveActions)
            assertEquals(original.opponentHp, scene.opponentHp)
        }
        assertEquals(baseline.eventMarkers, model.eventMarkers)
        assertEquals(baseline.attackSoundEvents, model.attackSoundEvents)
        assertEquals(baseline.timedArticles, model.timedArticles)
    }
}
