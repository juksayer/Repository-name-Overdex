package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.MatchArchiveSerializer
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordedFaintMotionReviewTest {
    @Test fun `Turtonator shrinks and clears before the archived count while keeping the same faint evidence`() {
        val original = MatchReplayModel(archive)
        val model = MatchReplayModel(archive, videoReview = review)
        val start = requireNotNull(model.matchStartNanos)
        val motion = review.faintMotion.single()
        assertEquals(listOf(motion), review.checked(archive)?.faintMotion)
        val full = review.at(motion.lastFullSizeVideoNanos, start)
        val contracted = review.at(motion.firstContractedVideoNanos, start)
        val last = review.at(motion.lastVisibleVideoNanos, start)
        val clear = review.at(motion.firstClearVideoNanos, start)
        val count = requireNotNull(archive.articles.single { it.articleId == motion.faintArticleId }.monotonicTimeNanos)
        assertEquals(60_654_610_556L, clear - start)
        assertTrue(count - clear > 1_800_000_000L)

        fun pose(cursor: Long): ReplayCombatantEndPose? {
            val scene = model.sceneAt(cursor)
            return ReplayCombatantEndPose.at(scene.player, cursor, player = true, faintVisualInterval = scene.playerFaintVisualInterval)
        }
        assertNull(pose(full - 1))
        assertEquals(1f, requireNotNull(pose(full)).scale, 0f)
        val contractedPose = requireNotNull(pose(contracted))
        assertTrue(contractedPose.scale in .5f.. .95f)
        assertTrue(requireNotNull(pose(last)).scale < .25f)
        assertEquals(0f, requireNotNull(pose(clear)).opacity, 0f)
        assertEquals(0f, requireNotNull(pose(count - 1)).opacity, 0f)
        assertEquals(contractedPose, pose(contracted))
        assertEquals(original.eventMarkers, model.eventMarkers)
        assertEquals(original.finishingAttributions, model.finishingAttributions)
        assertEquals(original.timedArticles, model.timedArticles)
        for (cursor in listOf(full, last, clear, contracted, count)) {
            val before = original.sceneAt(cursor)
            assertEquals(before, model.sceneAt(cursor).copy(playerFaintVisualInterval = before.playerFaintVisualInterval))
        }
    }

    @Test fun `a living bar or interrupted source cannot attach the reviewed faint art`() {
        val motion = review.faintMotion.single()
        val start = requireNotNull(MatchReplayModel(archive).matchStartNanos)
        val at = review.at(motion.firstContractedVideoNanos, start)
        val bar = archive.articles.single { it.articleId == motion.emptyBarArticleId }
        val liveBar = bar.copy(payload = (bar.payload as ArchivedCompleteHpBarObserved).copy(status = "LIVE_COLOR", liveColumns = 1))
        val contradicted = archive.copy(articles = archive.articles.map { if (it == bar) liveBar else it })
        assertTrue(requireNotNull(review.checked(contradicted)).faintMotion.isEmpty())
        val stopped = archive.copy(articles = (archive.articles + bar.copy(
            articleId = "source-loss-in-faint", monotonicTimeNanos = at, payload = ArchivedObservationSessionStoppedByUser,
        )).sortedBy { it.monotonicTimeNanos })
        val result = MatchReplayModel(stopped, videoReview = review).sceneAt(at)
        assertTrue(result.playerFaintVisualInterval?.contraction != true)
    }

    private companion object {
        val archive by lazy {
            val input = requireNotNull(RecordedFaintMotionReviewTest::class.java
                .getResourceAsStream("/replay/dec05-pending-incinerate-timeline.json.gz"))
            GZIPInputStream(input).bufferedReader().use { MatchArchiveSerializer.deserialize(it.readText()) }
        }
        val review by lazy {
            Json.decodeFromString<ReplayVideoReview>(requireNotNull(RecordedFaintMotionReviewTest::class.java
                .getResource("/replay/dec05-turtonator-faint-motion.json")).readText())
        }
    }
}
