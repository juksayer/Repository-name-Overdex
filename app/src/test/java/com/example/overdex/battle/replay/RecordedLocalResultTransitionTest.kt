package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.MatchArchivePackageReader
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedLocalResultTransitionTest {
    @Test fun `verified video times the closing scene without retiming the saved loss`() {
        val trial = File("/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs")
        val archiveFile = File(System.getenv("OVERDEX_DEC05_TURTONATOR_ARCHIVE")
            ?: File(trial, "final-copy/2026-12-05_16-33-25_e38f4bb1-3f33-47f0-97c5-cff3820c06a4.odxmatch.zip").path)
        val root = File(System.getenv("OVERDEX_DEC05_CAMERA_INPUTS")
            ?: "/mnt/overdex-backup/archives/replay-dec05-stalled-camera-20261211/with-recording")
        assumeTrue("The original December 5 archive and verified video review are required", archiveFile.isFile && root.isDirectory)
        val archive = archiveFile.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val reviewed = requireNotNull(ReplayVideoReview.read(root, archive))
        val proof = requireNotNull(reviewed.localResultTransition)
        val model = MatchReplayModel(archive, videoReview = reviewed)
        val at = reviewed.visualTime(requireNotNull(model.matchStartNanos), reviewed.calibratedClock(archive))
        fun scene(video: Long) = model.sceneAt(requireNotNull(at(video)))
        val fade = requireNotNull(scene(187_209_366_667L).resultTransition)
        assertEquals(ReplayResultVisualPhase.FADING, fade.phase)
        assertEquals(.412979f, fade.fadeAlpha, .00001f)
        assertNull(scene(186_972_766_666L).resultTransition)
        assertEquals(ReplayResultVisualPhase.BLACKOUT, scene(187_601_755_556L).resultTransition?.phase)
        assertEquals(ReplayResultVisualPhase.BLACKOUT, scene(189_118_522_221L).resultTransition?.phase)
        val field = requireNotNull(scene(189_118_522_222L).resultTransition)
        assertEquals(ReplayResultVisualPhase.RESULT_FIELD, field.phase)
        assertNull(field.caption)
        val entry = requireNotNull(scene(190_286_566_667L).resultTransition)
        assertEquals("GOOD EFFORT", entry.caption)
        assertEquals(listOf("GOOD", "EFFORT!"), entry.reviewedCaptionLines)
        assertEquals(.443f, entry.captionAlpha, .00001f)
        assertEquals(1f, requireNotNull(scene(190_384_500_000L).resultTransition).captionAlpha, 0f)
        assertNull(scene(190_384_500_000L).outcome)
        assertEquals(field, scene(189_118_522_222L).resultTransition)
        assertEquals(9_511_332_218_797L, model.matchEndNanos)
        assertEquals(9_520_631_372_644L, model.endNanos)
        assertEquals("LOSS", model.sceneAt(requireNotNull(model.matchEndNanos)).outcome)
        assertTrue(model.finishingAttributions.any { it.moveName == "Aerial Ace" && it.recipientSpeciesName == "Camerupt" })

        val sidecar = File(root, "replay_video_reviews/${archive.matchId}.json")
        val raw = Json.decodeFromString<ReplayVideoReview>(sidecar.readText())
        assertNull(raw.checked(archive)?.localResultTransition)
        val conflicts = listOf(
            proof.copy(matchedCropSha256 = "0".repeat(64)),
            proof.copy(matchedCropVideoNanos = proof.matchedCropVideoNanos + 1_000_000_000L),
            proof.copy(resultLabelArticleId = proof.visual.textArticleId),
            proof.copy(visual = proof.visual.copy(blackoutVideoNanos = proof.visual.blackoutVideoNanos - 80_000_000L)),
            proof.copy(captionFullVideoNanos = proof.visual.captionVideoNanos),
        )
        for (invalid in conflicts) {
            assertNull(reviewed.copy(localResultTransition = invalid).checked(archive)?.localResultTransition)
        }
        val result = archive.articles.first { it.payload is ArchivedMatchEnded }
        val contradiction = result.copy(articleId = "conflicting-result", payload = ArchivedMatchEnded("WIN"))
        assertNull(reviewed.checked(archive.copy(articles = archive.articles + contradiction))?.localResultTransition)
    }
}
