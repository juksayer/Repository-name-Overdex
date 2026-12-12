package com.example.overdex.battle.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplaySendInMaterializationTest {
    @Test fun `Jumpluff light keeps source times and separate centers before visible sprite`() {
        val light = requireNotNull(review.resolve(BALL_CLEAR, SPRITE, SETTLED, ::archiveTime))
        assertNull(light.at(archiveTime(ORB_START) - 1))
        val orb = requireNotNull(light.at(archiveTime(ORB_START)))
        assertEquals(ReplaySendInMaterializationPhase.UPPER_ORB, orb.phase)
        assertEquals(1f, orb.progress, 0f)
        assertEquals(UPPER_CENTER, orb.reviewedCenter)
        assertEquals(orb, light.at(archiveTime(HALO_START) - 1))

        val halo = requireNotNull(light.at(archiveTime(HALO_START)))
        assertEquals(ReplaySendInMaterializationPhase.BODY_HALO, halo.phase)
        assertEquals(LOWER_CENTER, halo.reviewedCenter)
        assertEquals(0f, halo.progress, 0f)

        val early = requireNotNull(light.at(archiveTime(BLOOM_START)))
        assertEquals(ReplaySendInMaterializationPhase.FEET_BLOOM, early.phase)
        assertEquals(LOWER_CENTER, early.reviewedCenter)
        val sendIn = ReplaySendInVisualInterval(845, "Jumpluff", 189, archiveTime(155_500_811_111L),
            archiveTime(155_789_722_222L), archiveTime(160_442_511_111L), archiveTime(BALL_CLEAR),
            archiveTime(SPRITE), archiveTime(SETTLED), "source-recording", emptyList(), light)
        val earlyPose = requireNotNull(ReplaySendInPose.at(sendIn, archiveTime(BLOOM_START)))
        assertEquals(0f, earlyPose.spriteOpacity, 0f)
        assertEquals(0f, earlyPose.spriteScale, 0f)
        assertNull(earlyPose.ballProgress)
        val peak = requireNotNull(light.at(archiveTime(SPRITE)))
        assertEquals(1f, peak.bloomGrowth, 0f)
        assertTrue(requireNotNull(ReplaySendInPose.at(sendIn, archiveTime(SPRITE))).spriteOpacity > 0f)
        val contracted = requireNotNull(light.at(archiveTime(SMALL)))
        assertTrue(contracted.progress > peak.progress)
        assertNull(light.at(archiveTime(LIGHT_CLEAR)))
        assertEquals(early, light.at(archiveTime(BLOOM_START)))
    }

    @Test fun `invalid phase geometry or order cannot create a light`() {
        val orb = requireNotNull(review.orb)
        val halo = requireNotNull(review.halo)
        val bloom = requireNotNull(review.bloom)
        val invalid = listOf(
            review.copy(orb = orb.copy(solidVideoNanos = ORB_START - 1)),
            review.copy(halo = halo.copy(clearVideoNanos = BLOOM_START + 1)),
            review.copy(bloom = bloom.copy(startVideoNanos = BALL_CLEAR - 1)),
            review.copy(bloom = bloom.copy(reviewedCenter = ReplayReplacementScreenPoint(.5f, Float.NaN))),
        )
        for (candidate in invalid) assertNull(candidate.resolve(BALL_CLEAR, SPRITE, SETTLED, ::archiveTime))
        assertNull(review.resolve(BALL_CLEAR, SPRITE, SETTLED) { pts ->
            if (pts == LIGHT_CLEAR) archiveTime(SMALL) else archiveTime(pts)
        })
    }

    @Test fun `legacy orb retains growth and no explicit center`() {
        val old = ReplaySendInMaterializationReview(orb = ReplaySendInMaterializationReview.Orb(100L, 110L, 120L))
        val light = requireNotNull(old.resolve(ballClear = 90L, sprite = 130L, settled = 140L,
            toReplayTime = ::archiveTime))
        val halfway = requireNotNull(light.at(archiveTime(105L)))
        assertEquals(.5f, halfway.progress, 0f)
        assertNull(halfway.reviewedCenter)
        assertEquals(1f, requireNotNull(light.at(archiveTime(110L))).progress, 0f)
        assertNull(light.at(archiveTime(120L)))
    }

    @Test fun `measured core diameter tracks the visible contraction without changing the phase`() {
        val bloom = requireNotNull(review.bloom)
        val diameters = listOf(
            ReplaySendInMaterializationReview.CoreDiameter(BLOOM_START, .226f),
            ReplaySendInMaterializationReview.CoreDiameter(SPRITE, .233f),
            ReplaySendInMaterializationReview.CoreDiameter(SMALL, .062f),
        )
        val plateau = (1..4).map { segment ->
            ReplaySendInMaterializationReview.CoreDiameter(SPRITE + (SMALL - SPRITE) * segment / 5,
                .233f + (.062f - .233f) * segment / 5)
        }
        val measured = review.copy(bloom = bloom.copy(coreDiameters = diameters.take(2) + plateau + diameters.last()))
        val resolved = requireNotNull(measured.resolve(BALL_CLEAR, SPRITE, SETTLED, ::archiveTime))
        assertEquals(.226f, requireNotNull(resolved.at(archiveTime(BLOOM_START))?.reviewedCoreDiameter), 0f)
        assertEquals(.233f, requireNotNull(resolved.at(archiveTime(SPRITE))?.reviewedCoreDiameter), 0f)
        assertEquals(.062f, requireNotNull(resolved.at(archiveTime(SMALL))?.reviewedCoreDiameter), 0f)
        assertNull(resolved.at(archiveTime(LIGHT_CLEAR)))
        val invalid = measured.copy(bloom = measured.bloom?.copy(coreDiameters = diameters))
        val unchanged = requireNotNull(invalid.resolve(BALL_CLEAR, SPRITE, SETTLED, ::archiveTime))
        assertNull(unchanged.at(archiveTime(BLOOM_START))?.reviewedCoreDiameter)
        assertEquals(ReplaySendInMaterializationPhase.FEET_BLOOM, unchanged.at(archiveTime(BLOOM_START))?.phase)
    }

    private fun archiveTime(videoTime: Long) = videoTime + 9_319_358_901_789L

    private val review = ReplaySendInMaterializationReview(
        ReplaySendInMaterializationReview.Orb(ORB_START, ORB_START, HALO_START, UPPER_CENTER),
        ReplaySendInMaterializationReview.Halo(HALO_START, BLOOM_START, LOWER_CENTER),
        ReplaySendInMaterializationReview.Bloom(BLOOM_START, SMALL, LIGHT_CLEAR, SPRITE, LOWER_CENTER),
    )

    private companion object {
        const val BALL_CLEAR = 160_726_055_556L
        const val ORB_START = 161_058_300_000L
        const val HALO_START = 161_153_666_667L
        const val BLOOM_START = 161_331_211_111L
        const val SPRITE = 161_396_744_444L
        const val SMALL = 162_286_377_778L
        const val LIGHT_CLEAR = 162_439_166_667L
        const val SETTLED = 162_698_144_444L
        val UPPER_CENTER = ReplayReplacementScreenPoint(.4983f, .5055f)
        val LOWER_CENTER = ReplayReplacementScreenPoint(.4977f, .6111f)
    }
}
