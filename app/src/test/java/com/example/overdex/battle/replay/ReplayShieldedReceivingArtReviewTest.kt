package com.example.overdex.battle.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayShieldedReceivingArtReviewTest {
    @Test fun `the shield has separately framed filled and outlined views with gaps`() {
        val art = requireNotNull(review.resolve(at(0L), at(600L), ::at))
        assertNull(art.shieldAt(at(9L)))
        val growing = requireNotNull(art.shieldAt(at(15L)))
        assertEquals("PLAYER", growing.defendingSide)
        assertEquals(ReplayReviewedShieldPlane.WIDE, growing.reviewedPlane)
        assertEquals(.5f, requireNotNull(growing.reviewedBounds).width, .000001f)
        assertFalse(growing.reviewedWireframe)
        assertTrue(requireNotNull(art.shieldAt(at(100L))).reviewedWireframe)
        assertNull(art.shieldAt(at(140L)))

        val close = requireNotNull(art.shieldAt(at(200L)))
        assertEquals(ReplayReviewedShieldPlane.CLOSE, close.reviewedPlane)
        assertFalse(close.reviewedWireframe)
        // The same visible shape survives waiting, a second banner and a later damaging hit.
        assertEquals(close, art.shieldAt(at(420L)))
        assertTrue(close.nanosSinceImpact < 0)
        assertFalse(close.reviewedSpentColor)
        assertNull(art.shieldAt(at(450L)))
        val residual = requireNotNull(art.shieldAt(at(460L)))
        assertEquals(ReplayReviewedShieldPlane.WIDE, residual.reviewedPlane)
        assertTrue(residual.reviewedWireframe)
        assertNull(art.shieldAt(at(580L)))
        assertEquals(growing, art.shieldAt(at(15L)))
    }

    @Test fun `overlaps bad geometry and unmapped frames cannot extend a shield`() {
        val first = review.phases.first()
        val overlap = first.copy(clearVideoNanos = 101L)
        val badShape = first.copy(placements = listOf(sample(10L, 2f)))
        val earlySample = first.copy(placements = listOf(sample(9L, .5f)))
        val repeats = first.copy(placements = listOf(sample(10L, .4f), sample(10L, .6f)))
        for (bad in listOf(overlap, badShape, earlySample, repeats)) {
            assertNull(review.copy(phases = listOf(bad) + review.phases.drop(1)).resolve(at(0L), at(600L), ::at))
        }
        assertNull(review.resolve(at(0L), at(579L), ::at))
        assertNull(review.resolve(at(11L), at(600L), ::at))
        assertNull(review.resolve(at(0L), at(600L)) { source -> source.takeUnless { it == 20L }?.let(::at) })
    }

    private fun sample(pts: Long, width: Float) =
        ReplayShieldPlacementReview(pts, ReplayReviewedShieldBounds(.5f, .5f, width, .4f))

    private fun at(pts: Long) = 700_000L + pts

    private val review = ReplayShieldedReceivingArtReview(listOf(
        ReplayShieldedReceivingArtReview.Phase(10L, 100L, ReplayReviewedShieldPlane.WIDE,
            placements = listOf(sample(10L, .4f), sample(20L, .6f))),
        ReplayShieldedReceivingArtReview.Phase(100L, 140L, ReplayReviewedShieldPlane.WIDE,
            wireframe = true, placements = listOf(sample(100L, .5f))),
        ReplayShieldedReceivingArtReview.Phase(200L, 450L, ReplayReviewedShieldPlane.CLOSE,
            placements = listOf(sample(200L, .8f))),
        ReplayShieldedReceivingArtReview.Phase(460L, 580L, ReplayReviewedShieldPlane.WIDE,
            wireframe = true, placements = listOf(sample(460L, .5f))),
    ))
}
