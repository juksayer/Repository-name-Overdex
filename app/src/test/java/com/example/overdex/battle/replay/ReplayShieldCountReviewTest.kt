package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.ArchivedPlayerShieldCountMeasured
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedTestimonyPayload
import com.example.overdex.battle.archive.MatchArchive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayShieldCountReviewTest {
    @Test fun onlyTheLowerSidedCountCanBeRejectedFromTheExactBracket() {
        val archive = bracket()
        val candidate = ReplayShieldCountReview.candidates(archive).single()
        assertEquals(listOf("lower-first", "lower-second", "later-first", "later-second"),
            candidate.crops.map { it.articleId })
        assertEquals(setOf("lower"), ReplayShieldCountReview.validatedRejectedIds(archive, listOf(candidate.review)))
        assertTrue(ReplayShieldCountReview.validatedRejectedIds(archive, listOf(candidate.review.copy(
            rejectedArticleId = "later",
        ))).isEmpty())
        assertTrue(ReplayShieldCountReview.validatedRejectedIds(archive, listOf(candidate.review.copy(
            confirmingCropIds = candidate.review.rejectedCropIds,
        ))).isEmpty())
        assertTrue(ReplayShieldCountReview.recheck(listOf(candidate)) { null }.isEmpty())
        assertTrue(ReplayShieldCountReview.recheck(listOf(candidate)) { ByteArray(30) }.isEmpty())
    }

    @Test fun retainsCountWithNoBracketMissingCropsOrReusedContent() {
        val archive = bracket()
        for (id in listOf("earlier", "later", "lower-second", "later-second")) {
            assertTrue(ReplayShieldCountReview.candidates(archive.copy(articles = archive.articles.filterNot {
                it.articleId == id
            })).isEmpty())
        }
        val repeated = archive.articles.first { it.articleId == "lower-first" }.payload
        assertTrue(ReplayShieldCountReview.candidates(archive.copy(articles = archive.articles.map {
            if (it.articleId == "lower-second") it.copy(payload = repeated) else it
        })).isEmpty())
        val laterCount = archive.articles.filterNot { it.articleId == "later" } + article(
            "later", 9, "OPPONENT_SHIELDS_WITNESS", ArchivedOpponentBattleResourceCountMeasured("SHIELDS", 2, 2),
            listOf("later-first", "later-second"),
        )
        assertTrue(ReplayShieldCountReview.candidates(archive.copy(articles = laterCount)).isEmpty())
        val interrupted = archive.articles + article(
            "restart", 7, "DROIDBALL_SESSION", ArchivedObservationRestartedByUser,
        )
        assertTrue(ReplayShieldCountReview.candidates(archive.copy(articles = interrupted)).isEmpty())
    }

    @Test fun rejectsColoredSkyButKeepsAGenuineShieldCountAndAnUnreadableStripDistinct() {
        val sky = 0xffe3bad4.toInt()
        val background = 0xffe9e4e7.toInt()
        val remaining = 0xffeb96ef.toInt()
        val spent = 0xff58355c.toInt()
        fun badge(secondShield: Int, x: Int, y: Int) = when {
            y in 11..24 && x in 11..25 -> remaining
            y in 11..24 && x in 47..61 -> secondShield
            else -> background
        }
        assertEquals(ReplayShieldCountReview.Strip.NoBadge, ReplayShieldCountReview.classify(76, 48, null) { _, _ -> sky })
        assertEquals(ReplayShieldCountReview.Strip.Counted(1), ReplayShieldCountReview.classify(76, 48, null) { x, y -> badge(spent, x, y) })
        assertEquals(ReplayShieldCountReview.Strip.Counted(2), ReplayShieldCountReview.classify(76, 48, null) { x, y -> badge(remaining, x, y) })
        assertNull(ReplayShieldCountReview.classify(76, 48, null) { _, _ -> 0xff000000.toInt() })
        assertNull(ReplayShieldCountReview.classify(76, 48, true) { _, _ -> sky })
        assertNull(ReplayShieldCountReview.classify(76, 48, null) { x, _ -> if (x < 38) sky else background })
    }

    private fun bracket() = MatchArchive(matchId = "match", articles = listOf(
        article("earlier", 1, "PLAYER_SHIELDS_WITNESS", ArchivedPlayerShieldCountMeasured(2, 2)),
        article("lower", 5, "PLAYER_SHIELDS_WITNESS", ArchivedPlayerShieldCountMeasured(1, 2), listOf("lower-first", "lower-second")),
        article("later", 9, "PLAYER_SHIELDS_WITNESS", ArchivedPlayerShieldCountMeasured(2, 2), listOf("later-first", "later-second")),
        crop("lower-first", 5, 'a'), crop("lower-second", 6, 'b'), crop("later-first", 9, 'c'), crop("later-second", 10, 'd'),
    ))

    private fun crop(id: String, at: Long, hashDigit: Char): ArchivedRealityArticle {
        val sha = hashDigit.toString().repeat(64)
        return article(id, at, "PLAYER_SHIELDS_CAPTURE", ArchivedCropCaptured(
            "artifacts/crops/sha256/$sha.png", sha, 30, "image/png", "PlayerShieldsCrop", 672, 1493,
            136, 120, 213, 167,
        ))
    }

    private fun article(id: String, at: Long, source: String, payload: ArchivedTestimonyPayload,
        evidence: List<String> = emptyList(),
    ) = ArchivedRealityArticle(id, "match", 0, 0, source, payload, emptyList(), null, null, evidence, at * 1_000_000_000L)
}
