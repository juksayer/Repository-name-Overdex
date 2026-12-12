package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReplaySendInPoseTest {
    private val review = requireNotNull(javaClass.getResourceAsStream("/replay/nov22-pixel-camerupt-send-in.json"))
        .bufferedReader().use { Json.decodeFromString<ReplayVideoReview>(it.readText()) }

    @Test fun phasesAreSeparateAndSeekingRecreatesThem() {
        val interval = requireNotNull(review.sendInInterval(review.sendIns.single(), start = 935_942_839_910L))
        fun pose(at: Long) = ReplaySendInPose.at(interval, at)
        assertNull(pose(interval.departureAtNanos - 1))
        assertEquals(0f, pose(interval.departureAtNanos)!!.departureProgress!!, 0f)
        assertEquals(ReplaySendInPose(), pose(interval.clearAtNanos))
        assertEquals(ReplaySendInPose(), pose(interval.ballAtNanos - 1))
        assertEquals(0f, pose(interval.ballAtNanos)!!.ballProgress!!, 0f)
        assertTrue(pose(interval.ballClearAtNanos - 1)!!.ballProgress!! >= .99f)
        assertEquals(ReplaySendInPose(), pose(interval.ballClearAtNanos))
        assertEquals(ReplaySendInPose(), pose(interval.spriteAtNanos - 1))
        val firstSprite = pose(interval.spriteAtNanos)!!
        assertNull(firstSprite.ballProgress)
        assertTrue(firstSprite.spriteScale in 0.01f..0.99f)
        assertTrue(firstSprite.spriteOpacity in 0.01f..0.99f)
        val midSprite = pose((interval.spriteAtNanos + interval.settledAtNanos) / 2)!!
        assertTrue(midSprite.spriteScale > firstSprite.spriteScale)
        assertTrue(midSprite.spriteOpacity > firstSprite.spriteOpacity)
        assertNull(pose(interval.settledAtNanos))
        assertEquals(firstSprite, pose(interval.spriteAtNanos))
        assertEquals(ReplaySendInPose(), pose(interval.ballClearAtNanos))
    }

    @Test fun recordedReviewRequiresBothRosterRowsAndAnInSequenceSameMatchCrop() {
        val archive = originalPixelArchive()
        val serialized = MatchArchiveSerializer.serialize(archive)
        val sendIn = review.sendIns.single()
        val accepted = requireNotNull(review.checked(archive))
        assertEquals(listOf(sendIn), accepted.sendIns)
        val interval = requireNotNull(accepted.sendInInterval(sendIn, 935_942_839_910L))
        assertEquals(39_468_188_889L, interval.clearAtNanos - 935_942_839_910L)
        assertEquals(41_935_666_666L, interval.spriteAtNanos - 935_942_839_910L)
        assertEquals(sendIn.emptyTerritoryCropArticleId, interval.evidenceArticleIds.last())

        fun assertIgnored(vararg candidates: ReplayVideoReview.SendIn, source: MatchArchive = archive) {
            assertTrue(requireNotNull(review.copy(sendIns = candidates.toList()).checked(source)).sendIns.isEmpty())
        }
        assertIgnored(sendIn.copy(previousRosterArticleId = sendIn.rosterArticleId))
        assertIgnored(sendIn.copy(speciesId = 42))
        assertIgnored(sendIn.copy(ballClearVideoNanos = sendIn.spriteVideoNanos + 1))
        assertIgnored(sendIn.copy(emptyTerritoryCropArticleId = sendIn.rosterArticleId))
        assertIgnored(sendIn, sendIn.copy(spriteVideoNanos = sendIn.spriteVideoNanos + 1))
        assertIgnored(sendIn, source = archive.copy(articles = archive.articles.filterNot {
            it.articleId == sendIn.emptyTerritoryCropArticleId
        }))
        assertIgnored(sendIn, source = archive.copy(articles = archive.articles.map {
            if (it.articleId == sendIn.emptyTerritoryCropArticleId) it.copy(matchId = "unrelated-match") else it
        }))
        assertEquals(serialized, MatchArchiveSerializer.serialize(archive))
    }

    private fun originalPixelArchive(): MatchArchive {
        val directory = File(System.getenv("OVERDEX_PAIRED_1426") ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426")
        val file = directory.listFiles().orEmpty().singleOrNull { review.matchId in it.name && it.name.endsWith(".odxmatch.zip") }
        assumeTrue("The original Pixel archive is required", file != null)
        return requireNotNull(file).inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
    }
}
