package com.example.overdex.ui.components

import com.example.overdex.data.BattleCalibration
import com.example.overdex.model.AnchorRegion
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.roundToInt

class BattleHudOverlayGeometryTest {
    @Test fun `default window joins the opponent badge and keeps its clear lower edge`() {
        val calibration = BattleCalibration()
        val badge = calibration.opponentTeamInfoRegion
        assertEquals(645f, badge.x * 1080, .01f)
        assertEquals(1060f, (badge.x + badge.width) * 1080, .01f)
        assertEquals(225f, badge.y * 2400, .01f)
        assertEquals(350f, (badge.y + badge.height) * 2400, .01f)
        assertEquals(BattleHudOverlayGeometry.PanelBox(645, 321, 415, 110, 29),
            BattleHudOverlayGeometry.defaultPanelBox(1080, 2400, 432, calibration, 3f))
        assertEquals(BattleHudOverlayGeometry.PanelBox(1290, 643, 830, 220, 57),
            BattleHudOverlayGeometry.defaultPanelBox(2160, 4800, 864, calibration, 6f))
    }

    @Test fun `field window shifts one physical pixel without changing its saved anchor or size`() {
        val geometry = BattleHudOverlayGeometry
        for (scale in listOf(1, 2)) {
            val anchor = geometry.defaultPanelBox(
                1080 * scale, 2400 * scale, 432 * scale, BattleCalibration(), 3f * scale,
            )
            val actual = geometry.fieldWindowBox(anchor, 26 * scale)
            assertEquals(anchor.copy(left = anchor.left - 1, top = anchor.top - 1), actual)
            assertEquals(actual, geometry.fieldWindowBox(anchor, 26 * scale))
        }
        val atInset = BattleHudOverlayGeometry.PanelBox(0, 26, 300, 200)
        assertEquals(atInset, geometry.fieldWindowBox(atInset, 26))
    }

    @Test fun `full list leaves a cramped stock dock for a protected clear band`() {
        val calibration = BattleCalibration()
        val box = BattleHudOverlayGeometry.defaultFullListBox(1080, 2400, 432, calibration, 3f)
        assertEquals(645, box.left)
        assertEquals(415, box.width)
        assertEquals(432, box.height)
        for (region in listOf(calibration.announcementRegion, calibration.qteProgressTextRegion)) {
            assertTrue(box.top > (region.y + region.height) * 2400 || box.top + box.height < region.y * 2400)
        }
    }

    @Test fun `readable right rail reserves room without covering text or battle controls`() {
        val calibration = BattleCalibration()
        val geometry = BattleHudOverlayGeometry
        for ((width, height, density) in listOf(Triple(1080, 2280, 2.75f),
            Triple(1080, 2400, 3f), Triple(1200, 1920, 1.5f))) {
            val dock = geometry.defaultPanelBox(width, height, height / 6, calibration, density)
            val measured = geometry.readableRightPanelBox(width, height, dock, calibration, density)
            val box = geometry.fieldWindowBox(measured, 0)
            assertTrue("panel must stay on the right: $box", box.left >= width / 2)
            assertTrue("room for cards and a full-size list: $box", box.height >= 200 * density)
            for (region in listOf(calibration.announcementRegion, calibration.qteProgressTextRegion,
                calibration.trainerInactivePokemonRegion, calibration.trainerChargeMoveControlsRegion,
                calibration.forcedReplacementMessageRegion)) {
                assertTrue("panel $box intersects protected crop $region",
                    box.left >= (region.x + region.width) * width || box.left + box.width <= region.x * width ||
                    box.top >= (region.y + region.height) * height || box.top + box.height <= region.y * height)
            }
        }
    }

    @Test fun `saved Moondrop dock keeps badge joint and clears protected text`() {
        val calibration = BattleCalibration(
            playerTeamInfoRegion = AnchorRegion(.017857144f, .05760215f, .38934523f, .055234425f),
            opponentTeamInfoRegion = AnchorRegion(.59375f, .05760215f, .38339287f, .055234425f),
            opponentShieldsRegion = AnchorRegion(.6979167f, .08573342f, .08928572f, .02f),
            opponentPokeBallsRegion = AnchorRegion(.8125f, .08573342f, .15625f, .021433357f),
            announcementRegion = AnchorRegion(.07440476f, .21841592f, .85119045f, .032508373f),
            qteProgressTextRegion = AnchorRegion(.12f, .285f, .76f, .055f),
        )
        val geometry = BattleHudOverlayGeometry
        val savedTop = geometry.windowTopForSavedSeam(259, 1080)
        val dock = geometry.panelBox(1080, 2400, 643, savedTop, 415, 432, calibration, 3f)
        val readable = geometry.savedFullListBox(1080, 2400, 643, savedTop, 415, 432, calibration, 3f)
        assertTrue("fixture did not use the tight dock: $dock", dock.height < 336)
        assertEquals(641, readable.left)
        assertEquals(414, readable.width)
        assertTrue(readable.badgeJointPx > 0)
        assertTrue(readable.height - readable.badgeJointPx >= 78 * 3)
        val actual = geometry.fieldWindowBox(readable, 0)
        assertTrue(actual.top + actual.height < calibration.announcementRegion.y * 2400)
        assertEquals(readable, geometry.savedFullListBox(1080, 2400, readable.left, readable.top,
            readable.width, 432, calibration, 3f))
    }

    @Test
    fun `badge seam is a default anchor rather than the editor ceiling`() {
        assertEquals(0, BattleHudOverlayGeometry.minimumEditableWindowTopPx(100))
        assertEquals(100, BattleHudOverlayGeometry.minimumEditableWindowTopPx(-100))
    }

    @Test fun `complementary corners preserve saved seam through repeated editing and reloads`() {
        assertEquals(27, BattleHudOverlayGeometry.jointDepthPx(1080))
        assertEquals(54, BattleHudOverlayGeometry.jointDepthPx(2160))
        for (width in listOf(720, 1080, 1440, 2160)) {
            var saved = 259 // An already adjusted phone profile; not the default anchor.
            repeat(10) {
                val windowY = BattleHudOverlayGeometry.windowTopForSavedSeam(saved, width)
                saved = BattleHudOverlayGeometry.savedSeamForWindowTop(windowY, width)
                assertEquals(259, saved)
            }
        }
    }

    @Test fun `reserved box clears both text strips for every list size`() {
        val announcement = com.example.overdex.model.AnchorRegion(0f, .18f, 1f, .10f)
        val grade = com.example.overdex.model.AnchorRegion(.12f, .23f, .76f, .13f)
        val calibration = BattleCalibration(announcementRegion = announcement, qteProgressTextRegion = grade)
        for (height in listOf(2280, 2400)) {
            val box = BattleHudOverlayGeometry.panelBox(1080, height, 645, 350, 415, 432, calibration, 3f)
            org.junit.Assert.assertTrue(box.top > .36f * height)
            assertEquals(432, box.height)
            assertEquals(645, box.left)
        }
        val custom = BattleHudOverlayGeometry.panelBox(1080, 2400, 780, 960, 280, 350, calibration, 3f)
        assertEquals(BattleHudOverlayGeometry.PanelBox(780, 960, 280, 350), custom)
    }

    @Test fun `default position attaches to the calibrated opponent badge`() {
        val calibration = BattleCalibration(
            opponentTeamInfoRegion = AnchorRegion(.60f, .06f, .38f, .06f),
            opponentShieldsRegion = AnchorRegion(.70f, .085f, .08f, .02f),
            opponentPokeBallsRegion = AnchorRegion(.82f, .085f, .15f, .02f),
            announcementRegion = AnchorRegion(.07f, .22f, .86f, .04f),
            qteProgressTextRegion = AnchorRegion(.12f, .28f, .76f, .05f),
        )
        val box = BattleHudOverlayGeometry.defaultPanelBox(1080, 2400, 432, calibration, 3f)
        assertEquals(648, box.left)
        assertEquals(410, box.width)
        assertEquals(288, box.top + box.badgeJointPx)
        assertTrue(box.top + box.height < 528)
    }

    @Test fun `Moondrop center joins at 265 with the lower box clear of the announcement`() {
        val calibration = BattleCalibration(
            opponentTeamInfoRegion = AnchorRegion(645f / 1080, 142f / 2400, 415f / 1080, 123f / 2400),
            opponentShieldsRegion = AnchorRegion(.69f, .0807f, .10f, .03f),
            opponentPokeBallsRegion = AnchorRegion(.80f, .0807f, .17f, .0295f),
            announcementRegion = AnchorRegion(.0744f, .2134f, .8512f, .0375f),
        )
        val box = BattleHudOverlayGeometry.defaultPanelBox(1080, 2400, 432, calibration, 3f)
        assertEquals(645, box.left)
        assertEquals(415, box.width)
        assertEquals(265, box.top + box.badgeJointPx)
        assertEquals(511, box.top + box.height)
    }

    @Test fun `explicit Moondrop y 350 stays put after saving and still clears both text crops`() {
        val calibration = BattleCalibration(
            opponentTeamInfoRegion = AnchorRegion(645f / 1080, 142f / 2400, 415f / 1080, 123f / 2400),
            announcementRegion = AnchorRegion(.07440476f, .21341592f, .85119045f, .037508372f),
            qteProgressTextRegion = AnchorRegion(.12f, .285f, .76f, .055f),
        )
        val geometry = BattleHudOverlayGeometry
        val restored = geometry.savedFullListBox(1080, 2400, 645, 350, 415, 432, calibration, 3f)
        assertEquals(BattleHudOverlayGeometry.PanelBox(645, 350, 415, 161), restored)
        assertEquals(restored, geometry.explicitHudBox(1080, 2400, 645, 350, 415, 432, calibration, 3f))
        assertEquals(349, geometry.fieldWindowBox(restored, 84).top)
        assertTrue(restored.top + restored.height < calibration.announcementRegion.y * 2400)
        assertEquals(null, geometry.explicitHudBox(1080, 2400, 645, 540, 415, 432, calibration, 3f))
    }

    @Test fun `Moondrop roster and move labels lift inside the badge-safe window`() {
        val width = 410f
        val (top, bottom) = BattleHudBadgeStyle.rosterPadding(width, 3f)
        assertEquals(BattleHudBadgeStyle.cornerPx(width) + BattleHudBadgeStyle.centerDipPx(width), top, .001f)
        assertEquals(3f, bottom, .001f)
    }

    @Test fun `Moondrop saved position cannot cover either native team badge or its counts`() {
        val calibration = BattleCalibration(
            playerTeamInfoRegion = AnchorRegion(.017857144f, .05760215f, .38934523f, .055234425f),
            opponentTeamInfoRegion = AnchorRegion(.59375f, .05760215f, .38339287f, .055234425f),
            opponentShieldsRegion = AnchorRegion(.6979167f, .08573342f, .08928572f, .02f),
            opponentPokeBallsRegion = AnchorRegion(.8125f, .08573342f, .15625f, .021433357f),
            announcementRegion = AnchorRegion(.07440476f, .21841592f, .85119045f, .032508373f),
            qteProgressTextRegion = AnchorRegion(.12f, .28499997f, .76f, .054999962f),
        )
        val requestedTop = BattleHudOverlayGeometry.windowTopForSavedSeam(259, 1080)
        for (x in listOf(643, 20)) {
            val box = BattleHudOverlayGeometry.panelBox(1080, 2400, x, requestedTop, 415, 432, calibration, 3f)
            if (x == 643) {
                assertTrue("dock top ${box.top}", box.top in 236..241)
                assertEquals(641, box.left)
                assertTrue(box.top + BattleHudBadgeStyle.cornerPx(box.width.toFloat()) > 258)
                assertTrue(box.height >= 147)
                assertTrue(box.top + box.height < calibration.announcementRegion.y * 2400)
            } else {
                // This sample also has independently calibrated rows on the player side.
                assertTrue(box.top > (calibration.playerTeamInfoRegion.y + calibration.playerTeamInfoRegion.height) * 2400)
            }
        }
        // Independently adjusted counter rows may extend outside the badge.
        for (moved in listOf(
            calibration.copy(opponentPokeBallsRegion = AnchorRegion(.82f, .40f, .14f, .025f)),
            calibration.copy(opponentShieldsRegion = AnchorRegion(.69f, .40f, .10f, .025f)),
        )) {
            val box = BattleHudOverlayGeometry.panelBox(1080, 2400, 643, 960, 415, 432, moved, 3f)
            assertTrue(box.top >= 1020 || box.top + box.height <= 960)
        }
    }

    // Pixel 4 XL, 12:28. The old 304 dp relocation covered the opponent's bar.
    private val pixel = BattleCalibration(
        playerPokeBallsRegion = AnchorRegion(.018518519f, .08666665f, .1712963f, .029999997f),
        playerShieldsRegion = AnchorRegion(.2126f, .09079999f, .09370001f, .021699999f),
        chargedImpactHpRegion = AnchorRegion(.25f, .26999998f, .5f, .29500008f),
        opponentTeamInfoRegion = AnchorRegion(.5972222f, .06874999f, .38425925f, .052083332f),
        opponentPokeBallsRegion = AnchorRegion(.8101852f, .08666665f, .1712963f, .029999997f),
        opponentShieldsRegion = AnchorRegion(.6987f, .09079999f, .088700004f, .021699999f),
        playerTeamInfoRegion = AnchorRegion(.018518519f, .06874999f, .3935185f, .052083332f),
        announcementRegion = AnchorRegion(0f, .19999999f, 1f, .054999985f),
        qteProgressTextRegion = AnchorRegion(.12f, .26f, .76f, .06999996f),
        trainerHpRegion = AnchorRegion(.023148147f, .19583328f, .46592593f, .49750018f),
        opponentHpRegion = AnchorRegion(.485f, .19583328f, .49685183f, .3725003f),
    )

    @Test fun oldPixelAnchorInAnnouncementUsesCompactDockAboveHp() {
        val requested = BattleHudOverlayGeometry.PanelBox(759, 649, 553, 654)
        val dock = BattleHudOverlayGeometry.livePanelBox(1440, 3040, requested, pixel, 3.5f)
        assertEquals(860, dock.left)
        assertEquals(367, dock.top + dock.badgeJointPx)
        assertTrue(dock.height - dock.badgeJointPx >= 45 * 3.5f)
        assertTrue(dock.top + dock.height < pixel.opponentHpRegion.y * 3040)
        assertTrue(dock.top + dock.height < pixel.announcementRegion.y * 3040)
        assertEquals(dock, BattleHudOverlayGeometry.livePanelBox(1440, 3040, null, pixel, 3.5f))
        assertEquals(dock, BattleHudOverlayGeometry.livePanelBox(1440, 3040,
            dock.copy(height = requested.height, badgeJointPx = 0), pixel, 3.5f))
    }

    @Test fun upperRosterStaysInThePixelBadgeGapAndNeverSpansTheNativeBadge() {
        val calibration = pixel.copy(
            opponentTeamInfoRegion = pixel.opponentTeamInfoRegion.copy(height = .047083333f),
            opponentActiveTypeRegion = AnchorRegion(.8611111f, .033750005f, .13388889f, .024999999f),
            decisionTimerRegion = AnchorRegion(.4074074f, .038333334f, .18518518f, .08916664f),
            pointerCoordinatesRegion = AnchorRegion(0f, .059166662f, .993571f, .013333335f),
        )
        val geometry = BattleHudOverlayGeometry
        val lower = geometry.livePanelBox(1440, 3040, null, calibration, 3.5f)
        val upper = requireNotNull(geometry.upperRosterBox(1440, 3040, lower, calibration, 3.5f, 98))
        assertTrue(upper.left >= 860)
        assertTrue(upper.left + upper.width < 1240)
        assertTrue(upper.top >= 98)
        assertTrue(upper.top + upper.height < 180)
        assertTrue(upper.top + upper.height < lower.top)
        assertEquals(null, geometry.upperRosterBox(1440, 3040, lower, calibration, 3.5f, 150))
        assertEquals(null, geometry.upperRosterBox(1440, 3040, lower.copy(badgeJointPx = 0), calibration, 3.5f, 98))
        val wideType = calibration.copy(opponentActiveTypeRegion = AnchorRegion(.59f, .03f, .4f, .05f))
        assertEquals(null, geometry.upperRosterBox(1440, 3040, lower, wideType, 3.5f, 98))
    }

    @Test fun threePixelNativeBallCropOverhangKeepsTheCurvedPixelDock() {
        val geometry = BattleHudOverlayGeometry
        val shortenedBadge = pixel.copy(opponentTeamInfoRegion = pixel.opponentTeamInfoRegion.copy(height = .047083333f))
        val dock = geometry.livePanelBox(1440, 3040, null, shortenedBadge, 3.5f)
        assertEquals(860, dock.left)
        assertEquals(553, dock.width)
        assertEquals(38, dock.badgeJointPx)
        assertEquals(356, dock.top + dock.badgeJointPx)
        val rendered = geometry.fieldWindowBox(dock, 84)
        assertTrue(rendered.top + dock.badgeJointPx >= kotlin.math.ceil(
            (shortenedBadge.opponentPokeBallsRegion.y + shortenedBadge.opponentPokeBallsRegion.height) * 3040).toInt())
        assertTrue(rendered.top + rendered.height < shortenedBadge.announcementRegion.y * 3040)
        // A calibrated box with its ears on the badge selects the same safe dock.
        val manuallyAligned = dock.copy(top = 314, height = 654, badgeJointPx = 0)
        assertEquals(dock, geometry.livePanelBox(1440, 3040, manuallyAligned, shortenedBadge, 3.5f))
    }

    @Test fun pixelBadgeDockLiftsFivePhysicalPixelsOnceWithoutChangingTheSavedSeam() {
        val geometry = BattleHudOverlayGeometry
        val oldAnchor = BattleHudOverlayGeometry.PanelBox(759, 649, 553, 654)
        for (density in listOf(3f, 3.5f)) {
            for (anchor in listOf(null, oldAnchor)) {
                val dock = geometry.livePanelBox(1440, 3040, anchor, pixel, density)
                val rendered = geometry.fieldWindowBox(dock, 84)
                assertEquals(367, dock.top + dock.badgeJointPx)
                assertEquals(361, rendered.top + rendered.badgeJointPx)
                assertEquals(859, rendered.left)
                assertTrue(rendered.top + rendered.height < pixel.announcementRegion.y * 3040)
                assertEquals(rendered, geometry.fieldWindowBox(dock, 84))
                assertEquals(327, geometry.fieldWindowBox(dock, 327).top)
            }
        }
    }

    @Test fun independentlyLoweredNativeCountsLimitTheDockLift() {
        val geometry = BattleHudOverlayGeometry
        val lowRow = AnchorRegion(.81f, 340f / 3040, .17f, 24f / 3040)
        for (layout in listOf(pixel.copy(opponentPokeBallsRegion = lowRow),
            pixel.copy(opponentShieldsRegion = lowRow))) {
            val dock = geometry.livePanelBox(1440, 3040, null, layout, 3.5f)
            val rendered = geometry.fieldWindowBox(dock, 84)
            val clear = kotlin.math.ceil((lowRow.y + lowRow.height) * 3040).toInt()
            assertEquals(clear, rendered.top + rendered.badgeJointPx)
        }
    }

    @Test fun pixelDragReleaseAndProfileRestoreKeepSameUpperAnchorOnEitherSide() {
        val geometry = BattleHudOverlayGeometry
        for (left in listOf(23, 882)) {
            val requested = BattleHudOverlayGeometry.PanelBox(left, 390, 553, 654)
            val drag = geometry.livePanelBox(1440, 3040, requested, pixel, 3.5f)
            assertEquals(left, drag.left)
            assertEquals(390, drag.top)
            assertEquals(553, drag.width)
            assertTrue(drag.top + drag.height < pixel.opponentHpRegion.y * 3040)
            assertTrue(drag.height >= 45 * 3.5f)
            val stored = requested.copy(left = (drag.left / 1440f * 1440).roundToInt(),
                top = (drag.top / 3040f * 3040).roundToInt())
            assertEquals(drag, geometry.livePanelBox(1440, 3040, stored, pixel, 3.5f))
            val seam = geometry.savedSeamForWindowTop(drag.top - 84, 1440)
            val restored = stored.copy(top = geometry.windowTopForSavedSeam(seam, 1440) + 84)
            assertEquals(drag, geometry.livePanelBox(1440, 3040, restored, pixel, 3.5f))
            assertEquals(389, geometry.fieldWindowBox(drag, 84).top)
        }
    }
}
