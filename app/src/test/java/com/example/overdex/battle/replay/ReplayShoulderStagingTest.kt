package com.example.overdex.battle.replay

import org.junit.Assert.*
import org.junit.Test

class ReplayShoulderStagingTest {
    @Test fun `strong shot anchors each half without swallowing short pixel art`() {
        val frame = ReplayShoulderStaging(300f, 430f, 1f)
        assertEquals(-75f, frame.playerX(-83f), .001f)
        assertEquals(75f, frame.opponentX(81f), .001f)
        assertEquals(0f, frame.opponentY(-24f), .001f)
        val size = frame.playerSize(130f)
        assertEquals(162.5f, size, .001f)
        val near = frame.playerCenterY(25f, size, .12f, .78f)
        assertTrue("Artwork node center should fall below the CRT", near > 215f)
        assertTrue("A substantial piece of the visible upper edge must remain", near + (.12f - .5f) * size < 190f)
        val padded = frame.playerCenterY(25f, size, .58f, .82f)
        assertTrue(padded + (.58f - .5f) * size < 215f)
        assertTrue(frame.playerActionY(24f) < 215f)
    }

    @Test fun `both attackers get one cursor driven shot with a wide recovery`() {
        for (side in listOf("PLAYER", "OPPONENT")) {
            val camera = ReplayChargeCameraWindow.estimated(side, 2_000_000_000L, 3_000_000_000L,
                4_000_000_000L, 4_750_000_000L)
            assertEquals(0f, camera.shoulderAmountAt(camera.startedAtNanos - 1), 0f)
            assertEquals(1f, camera.shoulderAmountAt(4_000_000_000L), 0f)
            assertTrue(camera.shoulderAmountAt(4_625_000_000L) in .01f..0.99f)
            assertEquals(0f, camera.shoulderAmountAt(camera.clearAtNanos), 0f)
            assertEquals(1f, camera.shoulderAmountAt(4_000_000_000L), 0f)
        }
        val wide = ReplayShoulderStaging(300f, 430f, 0f)
        assertEquals(24f, wide.playerCenterY(24f, 100f, .2f, .8f), 0f)
        assertEquals(80f, wide.opponentX(80f), 0f)
        assertEquals(100f, wide.playerSize(100f), 0f)
    }
}
