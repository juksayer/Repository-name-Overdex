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
        assertEquals(184.6f, size, .001f)
        val near = frame.playerCenterY(25f, size, .12f, .78f)
        assertTrue("Feet and the attached ground patch leave the CRT", frame.playerGroundY(near, size, .78f) > 215f)
        assertTrue("A substantial piece of the visible upper edge must remain", near + (.12f - .5f) * size < 190f)
        val padded = frame.playerCenterY(25f, size, .58f, .82f)
        assertTrue(padded + (.58f - .5f) * size < 215f)
        assertTrue(frame.playerActionY(24f) < 215f)
    }

    @Test fun `both attackers get one cursor driven shot with a wide recovery`() {
        for (side in listOf("PLAYER", "OPPONENT")) {
            val camera = ReplayChargeCameraWindow.estimated(side, 2_000_000_000L, 3_000_000_000L,
                4_000_000_000L, 4_750_000_000L)
            assertEquals(2_000_000_000L, camera.startedAtNanos)
            assertEquals(0f, camera.shoulderAmountAt(camera.startedAtNanos - 1), 0f)
            assertEquals(0f, camera.shoulderAmountAt(camera.startedAtNanos), 0f)
            assertEquals(.5f, camera.shoulderAmountAt(2_190_000_000L), .0001f)
            assertEquals(1f, camera.shoulderAmountAt(3_000_000_000L - 1), 0f)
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

    @Test fun `short prep fits before release and an open cue has no release requirement`() {
        val short = ReplayChargeCameraWindow.estimated("OPPONENT", 2_000_000_000L, 2_040_000_000L,
            2_400_000_000L, 2_800_000_000L)
        assertEquals(1f, short.shoulderAmountAt(2_039_999_999L), 0f)
        val open = ReplayChargeCameraWindow.open("PLAYER", 2_000_000_000L, 3_000_000_000L)
        assertEquals(.5f, open.shoulderAmountAt(2_190_000_000L), .0001f)
        assertEquals(1f, open.shoulderAmountAt(2_500_000_000L), 0f)
        assertEquals(0f, open.shoulderAmountAt(3_000_000_000L), 0f)
    }

    @Test fun `projection carries both original ground marks without moving the distant sky`() {
        val view = ReplayCourtProjection(.22f, .75f, .75f, .52f, .25f, 1.06f, .76f, .53f, 1f)
        assertEquals(.25f, view.projectX(.22f, .75f), .0001f)
        assertEquals(1.06f, view.projectY(.75f), .0001f)
        assertEquals(.76f, view.projectX(.75f, .52f), .0001f)
        assertEquals(.53f, view.projectY(.52f), .0001f)
        assertEquals(.42f, view.projectX(.42f, .12f), .0001f)
        assertEquals(.12f, view.projectY(.12f), .0001f)
        assertTrue(view.projectX(.5f, .68f) != .5f)
        assertTrue(view.projectX(0f, .68f) <= 0f)
        assertTrue(view.projectX(1f, .68f) >= 1f)
    }

}
