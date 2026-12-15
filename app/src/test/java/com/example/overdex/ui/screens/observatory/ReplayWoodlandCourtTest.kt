package com.example.overdex.ui.screens.observatory

import com.example.overdex.battle.replay.ReplayChargeCameraWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

class ReplayWoodlandCourtTest {
    private val court = ReplayWoodlandCourt
    private val start = 1_000_000_000L
    private val release = 8_250_000_000L
    private val contact = 9_400_000_000L
    private val clear = 10_250_000_000L
    private val camera = ReplayChargeCameraWindow.estimated("PLAYER", start, release, contact, clear)

    @Test fun onePairOfMarksProducesTheWideReverseAndImpactShots() {
        val player = court.playerMark
        val opponent = court.opponentMark
        assertEquals(player.x, -opponent.x, 0f)
        assertEquals(player.z, -opponent.z, 0f)
        for ((w, h) in listOf(330f to 480f, 340f to 340f, 640f to 250f)) {
            fun at(time: Long) = WoodlandProjection(court.shotAt(time, camera).camera, w, h)
            val wide = at(0)
            val near = requireNotNull(wide.project(player))
            val far = requireNotNull(wide.project(opponent))
            assertTrue(near.x in 0f..<w / 2f && far.x in w / 2f..w)
            assertTrue(near.y > far.y && near.y < h)
            val reverse = at(start + 1_000_000_000L)
            assertEquals(-1f, cos(wide.camera.yaw - reverse.camera.yaw), .000001f)
            val charging = requireNotNull(reverse.project(player))
            assertEquals(w / 2f, charging.x, .001f)
            assertTrue(charging.y in h / 2f..h)
            assertTrue(charging.unit > near.unit)
            assertNull(reverse.project(opponent))
            val impact = at(contact)
            val receiving = requireNotNull(impact.project(opponent))
            assertEquals(w / 2f, receiving.x, .001f)
            assertTrue(receiving.unit > far.unit && receiving.y < h)
            assertNull(impact.project(player))
        }
    }

    @Test fun cameraUsesTheExistingChargeClockAndNeverBackfillsPreparationFromARelease() {
        assertEquals(WoodlandShotPhase.WIDE, court.shotAt(start - 1, camera).phase)
        assertEquals(WoodlandShotPhase.PREPARATION, court.shotAt(release - 1, camera).phase)
        assertEquals(WoodlandShotPhase.FLIGHT, court.shotAt(release, camera).phase)
        assertEquals(WoodlandShotPhase.IMPACT, court.shotAt(contact, camera).phase)
        assertEquals(WoodlandShotPhase.RETURN, court.shotAt(camera.returnAtNanos, camera).phase)
        assertEquals(court.wide, court.shotAt(clear, camera).camera)

        val released = ReplayChargeCameraWindow.estimated("PLAYER", release, release, contact, clear)
        assertEquals(WoodlandShotPhase.WIDE, court.shotAt(release - 1, released).phase)
        assertEquals(court.wide, court.shotAt(release, released).camera)
        val incoming = ReplayChargeCameraWindow.estimated("OPPONENT", start, release, contact, clear)
        assertEquals(WoodlandShotPhase.WIDE, court.shotAt(contact, incoming).phase)
    }

    @Test fun fullOrbitClipsTheNearPlaneAndClosesWithoutASeam() {
        val ring = court.ridge(0)
        val floor = listOf(
            WoodlandPoint(-12f, 0f, -12f), WoodlandPoint(12f, 0f, -12f),
            WoodlandPoint(12f, 0f, 12f), WoodlandPoint(-12f, 0f, 12f),
        )
        assertEquals(court.orbit(0f), court.orbit(360f))
        for (degrees in 0 until 360 step 15) {
            val projection = WoodlandProjection(court.orbit(degrees.toFloat()), 355f, 485f)
            assertNotNull(projection.project(court.playerMark))
            assertNotNull(projection.project(court.opponentMark))
            val visibleFloor = projection.polygon(floor)
            assertFalse(visibleFloor.isEmpty())
            assertTrue((visibleFloor + projection.polygon(ring)).all {
                it.x in -4.001f..359.001f && it.y in -4.001f..489.001f
            })
        }
    }
}
