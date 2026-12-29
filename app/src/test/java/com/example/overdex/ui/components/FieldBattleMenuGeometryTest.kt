package com.example.overdex.ui.components

import com.example.overdex.battle.observation.DroidballOverlayMode
import org.junit.Assert.assertEquals
import org.junit.Test

class FieldBattleMenuGeometryTest {
    @Test fun pixelReferenceLeavesNativePartySpritesVisible() {
        assertEquals(75, FieldBattleMenuGeometry.leftPx(1080))
        assertEquals(930, FieldBattleMenuGeometry.widthPx(1080))
        assertEquals(1001, FieldBattleMenuGeometry.topPx(2280))
        assertEquals(1485, FieldBattleMenuGeometry.bottomPx(2280))
        assertEquals(484, FieldBattleMenuGeometry.heightPx(2280))
    }

    @Test fun actualWindowInsetDoesNotMoveTheMenuOnTheScreenshot() {
        for (inset in listOf(0, 84, 132, -24)) {
            val windowTop = FieldBattleMenuGeometry.windowTopPx(2280, inset)
            assertEquals(1001, windowTop + inset)
        }
    }

    @Test fun setupMenuStaysAbovePartyBadgeAndToRightOfBackAndLock() {
        val geometry = FieldBattleMenuGeometry
        val badge = com.example.overdex.battle.observation.TeamSelectCalibration.measured1080x2400.leagueBadge
        for ((width, height) in listOf(1080 to 2280, 1080 to 2400, 1440 to 3040, 2160 to 4560)) {
            for (mode in listOf(DroidballOverlayMode.PRE_BATTLE, DroidballOverlayMode.SEEKING_TEAM_SELECT,
                DroidballOverlayMode.TEAM_SELECT, DroidballOverlayMode.BATTLE_READY, DroidballOverlayMode.CALIBRATING)) {
                org.junit.Assert.assertTrue(geometry.leftPx(width, mode) >= width * .33f)
                org.junit.Assert.assertTrue(geometry.leftPx(width, mode) + geometry.widthPx(width, mode) <= width)
                org.junit.Assert.assertTrue(geometry.bottomPx(height, mode) < badge.y * height)
                for (inset in listOf(0, 84, 132, -24)) {
                    val top = geometry.windowTopPx(height, inset, mode) + inset
                    assertEquals(geometry.topPx(height, mode), top)
                    assertEquals(geometry.bottomPx(height, mode), top + geometry.heightPx(height, mode))
                }
            }
        }
    }

    @Test fun resultMenuLeavesOutcomeMedalProgressAndContinueVisible() {
        val geometry = FieldBattleMenuGeometry
        val mode = DroidballOverlayMode.RESULT
        for ((width, height) in listOf(1080 to 2280, 1080 to 2400, 1440 to 3040, 2160 to 4560)) {
            assertEquals(geometry.widthPx(width), geometry.widthPx(width, mode))
            org.junit.Assert.assertTrue(geometry.topPx(height, mode) >= .03f * height)
            // All saved PvP outcome and medal content begins below this band.
            org.junit.Assert.assertTrue(geometry.bottomPx(height, mode) < .30f * height)
            org.junit.Assert.assertTrue(kotlin.math.abs(geometry.heightPx(height, mode) - geometry.heightPx(height)) <= 1)
            for (inset in listOf(0, 84, 132, -24)) {
                assertEquals(geometry.topPx(height, mode), geometry.windowTopPx(height, inset, mode) + inset)
            }
        }
    }

    @Test fun physicalCoordinatesScaleWithoutSubtractingSystemBars() {
        assertEquals(150, FieldBattleMenuGeometry.leftPx(2160))
        assertEquals(1860, FieldBattleMenuGeometry.widthPx(2160))
        assertEquals(2002, FieldBattleMenuGeometry.topPx(4560))
        assertEquals(2970, FieldBattleMenuGeometry.bottomPx(4560))
        assertEquals(1054, FieldBattleMenuGeometry.topPx(2400))
        assertEquals(1563, FieldBattleMenuGeometry.bottomPx(2400))
    }
}
