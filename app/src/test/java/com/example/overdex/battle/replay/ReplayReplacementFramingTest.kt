package com.example.overdex.battle.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayReplacementFramingTest {
    @Test fun `Camerupt crop and Jumpluff body centers follow separate visible intervals`() {
        val track = requireNotNull(review.resolve(sendIn, at(END), ::at))
        assertNull(track.frameAt(at(LIGHT - 1)))
        val duringLight = requireNotNull(track.frameAt(at(LIGHT)))
        assertEquals(.20f, requireNotNull(duringLight.playerRightEdgeLimitX), 0f)
        assertNull(duringLight.playerRightEdgeX)
        assertNull(duringLight.opponentBody)
        assertFalse(duringLight.hideOpponentBody)
        val duringOcclusion = requireNotNull(track.frameAt(at(SPRITE)))
        assertTrue(duringOcclusion.hideOpponentBody)
        assertNull(duringOcclusion.opponentBody)
        val first = requireNotNull(track.frameAt(at(FIRST)))
        assertFalse(first.hideOpponentBody)
        assertEquals(ReplayReplacementBodyPlacement(.483f, .557f, 1.53f), first.opponentBody)
        assertEquals(.173f, requireNotNull(first.playerRightEdgeX), 0f)
        assertNull(first.playerRightEdgeLimitX)
        val moving = requireNotNull(track.frameAt(at((FIRST + SECOND) / 2)))
        assertEquals(.5315f, requireNotNull(moving.opponentBody).centerX, .00001f)
        assertEquals(.2575f, requireNotNull(moving.playerRightEdgeX), .00001f)
        assertEquals(0f, moving.neutralAlignment, 0f)
        val natural = requireNotNull(track.frameAt(at(SETTLED)))
        assertEquals(0f, natural.neutralAlignment, 0f)
        val final = requireNotNull(track.frameAt(at(LAST)))
        assertEquals(1f, final.neutralAlignment, 0f)
        assertEquals(final.opponentBody, final.opponentNeutralBody)
        assertEquals(final.playerRightEdgeX, final.playerNeutralRightEdgeX)
        assertNull(track.frameAt(at(LAST + 1)))
        assertEquals(first, track.frameAt(at(FIRST)))
    }

    @Test fun `missing or out-of-order geometry cannot stretch the arrival`() {
        val first = review.opponentBody.first()
        val invalid = listOf(
            review.copy(opponentBody = listOf(first) + review.opponentBody.drop(2)),
            review.copy(opponentBody = listOf(first.copy(videoNanos = SPRITE - 1)) + review.opponentBody.drop(1)),
            review.copy(opponentOcclusion = ReplayReplacementArrivalReview.VideoInterval(SPRITE, FIRST + 1)),
            review.copy(playerPartialView = ReplayReplacementFramingReview.PlayerPartialView(LIGHT, FIRST, .9f)),
            review.copy(playerRightEdge = review.playerRightEdge.reversed()),
        )
        for (candidate in invalid) assertNull(candidate.resolve(sendIn, at(END), ::at))
        assertNull(review.resolve(sendIn, at(LAST), ::at))
        assertEquals(at(SETTLED), sendIn.settledAtNanos)
        assertEquals(at(SPRITE), sendIn.spriteAtNanos)
    }

    private fun at(native: Long) = 9_319_358_901_789L + native

    private val sendIn = ReplaySendInVisualInterval(845, "Jumpluff", 189, at(155_500_811_111L),
        at(155_789_722_222L), at(160_442_511_111L), at(160_726_055_556L), at(SPRITE), at(SETTLED),
        "source-recording", emptyList())

    private val review = ReplayReplacementFramingReview(
        opponentBody = listOf(
            ReplayReplacementFramingReview.BodySample(FIRST, .483f, .557f, 1.53f),
            ReplayReplacementFramingReview.BodySample(SECOND, .580f, .532f, 1.32f),
            ReplayReplacementFramingReview.BodySample(SETTLED, .731f, .496f, 1.02f),
            ReplayReplacementFramingReview.BodySample(162_796_811_111L, .723f, .496f, 1f),
            ReplayReplacementFramingReview.BodySample(LAST, .718f, .495f, 1f),
        ),
        playerRightEdge = listOf(
            ReplayReplacementArrivalReview.EdgeSample(FIRST, .173f),
            ReplayReplacementArrivalReview.EdgeSample(SECOND, .342f),
            ReplayReplacementArrivalReview.EdgeSample(SETTLED, .620f),
            ReplayReplacementArrivalReview.EdgeSample(162_796_811_111L, .624f),
            ReplayReplacementArrivalReview.EdgeSample(LAST, .643f),
        ),
        opponentOcclusion = ReplayReplacementArrivalReview.VideoInterval(SPRITE, FIRST),
        playerPartialView = ReplayReplacementFramingReview.PlayerPartialView(LIGHT, FIRST, .20f),
    )

    private companion object {
        const val LIGHT = 161_331_211_111L
        const val SPRITE = 161_396_744_444L
        const val FIRST = 162_439_166_667L
        const val SECOND = 162_522_344_444L
        const val SETTLED = 162_698_144_444L
        const val LAST = 162_946_077_778L
        const val END = 163_940_000_000L
    }
}
