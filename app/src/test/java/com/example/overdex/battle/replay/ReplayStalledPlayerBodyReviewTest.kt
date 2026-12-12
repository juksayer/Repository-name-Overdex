package com.example.overdex.battle.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayStalledPlayerBodyReviewTest {
    private fun archiveTime(videoMillis: Long) = 4_000_000_000L + videoMillis * 1_000_000L

    private val window = ReplayStalledPlayerBodyReview.Window(
        firstRelease = archiveTime(1000), firstClose = archiveTime(1100), firstSpend = archiveTime(1200),
        secondRelease = archiveTime(6000), secondImpact = archiveTime(6200), wide = archiveTime(6400),
        faintStart = archiveTime(6600), faintClear = archiveTime(6800),
    )
    private val hold = sample(1200, centerX = .52f)
    private val samples = listOf(
        sample(1000, centerX = 0f), sample(1100, centerX = .50f), hold,
        hold.copy(videoNanos = 6_000_000_000L), sample(6200, centerX = .48f, width = 1.22f),
        sample(6400, centerX = .10f), sample(6600, centerX = .11f),
        sample(6750, centerX = .22f, width = .32f, rotation = -12f),
    )

    @Test fun `body track interpolates within the pan and is stable during the verified hold and after seeking`() {
        val track = requireNotNull(resolve(samples))
        assertNull(track.at(archiveTime(1000) - 1))
        assertEquals(.25f, requireNotNull(track.at(archiveTime(1050))).centerX, .0001f)
        assertEquals(.52f, requireNotNull(track.at(archiveTime(3100))).centerX, .0001f)
        assertTrue(requireNotNull(track.at(archiveTime(6200))).width > 1f)
        assertEquals(-6f, requireNotNull(track.at(archiveTime(6675))).rotationDegrees, .0001f)
        assertEquals(track.at(archiveTime(6750)), track.at(archiveTime(6800) - 1))
        assertNull(track.at(archiveTime(6800)))
        assertEquals(.52f, requireNotNull(track.at(archiveTime(3100))).centerX, .0001f)
    }

    @Test fun `partial reviews cannot bridge missing motion or attach body placement to another phase`() {
        assertNull(resolve(samples.drop(1)))
        assertNull(resolve(samples.dropLast(1) + sample(6800, centerX = .25f)))
        assertNull(resolve(samples.dropLast(1) + sample(6675, centerX = .25f)))
        assertNull(resolve(samples.map { if (it.videoNanos == 6_000_000_000L) it.copy(centerX = .55f) else it }))
        assertNull(resolve(samples + samples.last()))
        assertNull(resolve(samples.reversed()))
        assertNull(ReplayStalledPlayerBodyReview(samples).resolve(window) { null })
        assertNull(ReplayStalledPlayerBodyReview(samples).resolve(window.copy(secondImpact = archiveTime(6220)), ::map))
        assertNotNull(resolve(samples))
    }

    @Test fun `malformed geometry and early faint rotation have no effect on the verified exchange`() {
        val first = samples.first()
        val invalid = listOf(
            first.copy(centerX = Float.NaN), first.copy(centerY = Float.POSITIVE_INFINITY),
            first.copy(centerX = -.2f, width = .10f), first.copy(centerY = 1.1f, height = .08f),
            first.copy(width = 1.41f), first.copy(height = 0f), first.copy(rotationDegrees = 3f),
        )
        invalid.forEach { assertNull(resolve(listOf(it) + samples.drop(1))) }
        assertNull(resolve(samples.dropLast(1) + samples.last().copy(rotationDegrees = 46f)))
    }

    private fun sample(videoMillis: Long, centerX: Float, width: Float = .9f, rotation: Float = 0f) =
        ReplayStalledPlayerBodyReview.Sample(videoMillis * 1_000_000L, centerX, .75f, width, .54f, rotation)

    private fun map(videoNanos: Long) = videoNanos + 4_000_000_000L
    private fun resolve(samples: List<ReplayStalledPlayerBodyReview.Sample>) =
        ReplayStalledPlayerBodyReview(samples).resolve(window, ::map)
}
