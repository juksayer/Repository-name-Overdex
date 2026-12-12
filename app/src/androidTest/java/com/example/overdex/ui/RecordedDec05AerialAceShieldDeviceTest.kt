package com.example.overdex.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.ReplayEventMarkerKind
import com.example.overdex.battle.replay.ReplayResultVisualPhase
import com.example.overdex.battle.replay.ReplayReviewedShieldPlane
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.prepareReplaySpriteArt
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class RecordedDec05AerialAceShieldDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyFirstAerialAceSpendsAShieldAndItsArtworkOutlastsTheWait() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val frames = File(context.cacheDir, "charge-review")
        val archiveFile = File(frames, "dec05.zip")
        assumeTrue("The original December 5 archive is required", archiveFile.isFile)
        val archive = archiveFile.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        assertEquals(review.recordingSha256, review.verifiedRecordingSha256)
        val phase = review.stalledReceivingCharges.single().phases
        val model = MatchReplayModel(archive, videoReview = review,
            fastMovesBySpeciesName = mapOf("Camerupt" to listOf(Move("Incinerate", PokemonType.FIRE,
                damage = 20, energy = 20, isFast = true, turns = 5))),
            chargedMoveTypesByName = mapOf("AERIALACE" to PokemonType.FLYING))
        val toArchive = review.visualTime(requireNotNull(model.matchStartNanos), review.calibratedClock(archive))
        fun at(pts: Long) = requireNotNull(toArchive(pts))
        val cursor = mutableLongStateOf(at(phase.choice))
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        // Move the Replay cursor on our clock. Commit and draw the new scene before
        // sampling it, especially when a seek remounts the constrained battlefield.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ReplayBattlefield(model.sceneAt(cursor.longValue), cursor.longValue, context, preparedArt = art)
        }
        fun frame(name: String, pts: Long) = model.sceneAt(at(pts)).also {
            compose.runOnIdle { cursor.longValue = at(pts) }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            try {
                File(frames, "dec05-aerial-ace-$name.png").outputStream().use { output ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
            } finally {
                bitmap.recycle()
            }
        }

        val shield = compose.onNodeWithTag("replay-reviewed-player-shield", useUnmergedTree = true)
        val choice = compose.onNodeWithTag("replay-shield-choice", useUnmergedTree = true)
        val spinner = compose.onNodeWithContentDescription("Waiting for the battle to reconnect")
        val slash = compose.onNodeWithContentDescription("Aerial Ace diagonal strike")
        val playerRail = compose.onNodeWithContentDescription("Player Camerupt HP", useUnmergedTree = true)
        val opponentRail = compose.onNodeWithContentDescription("Opponent Jumpluff HP", useUnmergedTree = true)
        val blocked = compose.onNodeWithTag("replay-blocked-player", useUnmergedTree = true)
        val projectile = compose.onNodeWithContentDescription("Charged move projectile")
        val body = compose.onNodeWithTag("replay-reviewed-player-body", useUnmergedTree = true)
        val field = compose.onNodeWithTag("replay-battle-viewport", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        fun bodyBounds(): Rect {
            body.assertIsDisplayed()
            return body.fetchSemanticsNode().boundsInRoot
        }
        fun orangeFootprint(name: String): Rect {
            val bitmap = requireNotNull(BitmapFactory.decodeFile(File(frames, "dec05-aerial-ace-$name.png").path))
            return try {
                val left = field.left.roundToInt().coerceIn(0, bitmap.width - 1)
                val right = field.right.roundToInt().coerceIn(left + 1, bitmap.width)
                val top = (field.top + field.height * .45f).roundToInt().coerceIn(0, bitmap.height - 1)
                val bottom = field.bottom.roundToInt().coerceIn(top + 1, bitmap.height)
                var firstX = right
                var lastX = left
                var firstY = bottom
                var lastY = top
                val row = IntArray(right - left)
                for (y in top until bottom) {
                    bitmap.getPixels(row, 0, row.size, left, y, row.size, 1)
                    row.forEachIndexed { i, pixel ->
                        val r = Color.red(pixel)
                        val g = Color.green(pixel)
                        val b = Color.blue(pixel)
                        if (r < 155 || r - g < 75 || g - b < 15 || b > 100) return@forEachIndexed
                        firstX = minOf(firstX, left + i)
                        lastX = maxOf(lastX, left + i + 1)
                        firstY = minOf(firstY, y)
                        lastY = maxOf(lastY, y + 1)
                    }
                }
                assertTrue("Camerupt's authored orange pelt is visible in $name", lastX > firstX && lastY > firstY)
                Rect(firstX.toFloat(), firstY.toFloat(), lastX.toFloat(), lastY.toFloat())
            } finally {
                bitmap.recycle()
            }
        }
        fun assertCloseShieldOverPelt(name: String) {
            val bitmap = requireNotNull(BitmapFactory.decodeFile(File(frames, "dec05-aerial-ace-$name.png").path))
            try {
                // The native close plate overlays this part of Camerupt's lower pelt.
                // Pink blended over orange is brighter in red than the shield over the arena.
                val left = (field.left + field.width * .32f).roundToInt()
                val right = (field.left + field.width * .68f).roundToInt()
                val top = (field.top + field.height * .76f).roundToInt()
                val bottom = (field.top + field.height * .87f).roundToInt()
                val row = IntArray(right - left)
                var pinkPelt = 0
                for (y in top until bottom) {
                    bitmap.getPixels(row, 0, row.size, left, y, row.size, 1)
                    pinkPelt += row.count { pixel ->
                        val red = Color.red(pixel)
                        val green = Color.green(pixel)
                        val blue = Color.blue(pixel)
                        red > 195 && green in 45..140 && blue >= 120 && blue - green >= 25
                    }
                }
                assertTrue("The translucent shield tints Camerupt's pelt in $name",
                    pinkPelt > row.size * (bottom - top) / 5)
            } finally {
                bitmap.recycle()
            }
        }

        val choiceScene = frame("choice", phase.choice)
        assertEquals(1, choiceScene.reviewedShieldChoiceCount)
        assertEquals(1, choiceScene.playerResources.shields)
        choice.assertIsDisplayed()
        compose.onNodeWithText("Use a Protect Shield?").assertIsDisplayed()
        shield.assertDoesNotExist()
        val forming = requireNotNull(frame("forming", 168_802_766_667L).protectShield)
        val expandedScene = frame("wide", 169_632_200_000L)
        val expanded = requireNotNull(expandedScene.protectShield)
        assertEquals(ReplayReviewedShieldPlane.WIDE, expanded.reviewedPlane)
        assertEquals(1f, requireNotNull(expanded.reviewedBounds).width, .001f)
        assertTrue(requireNotNull(forming.reviewedBounds).width < .5f)
        assertFalse(expanded.reviewedWireframe)
        shield.assertIsDisplayed()
        opponentRail.assertIsDisplayed()
        val passage = frame("lattice", 172_873_233_333L)
        assertTrue(requireNotNull(passage.protectShield).reviewedWireframe)
        assertEquals("Jumpluff used Aerial Ace!", passage.announcement)
        shield.assertIsDisplayed()
        frame("strike", phase.firstSlash)
        slash.assertIsDisplayed()
        projectile.assertDoesNotExist()
        frame("pan-gap", 173_237_933_333L)
        shield.assertDoesNotExist()
        opponentRail.assertDoesNotExist()
        assertEquals(1, frame("last-shield", phase.lastOneShield).playerResources.shields)

        val consumed = frame("only-shield-spend", phase.firstSpend)
        assertEquals(0, consumed.playerResources.shields)
        assertEquals(ReplayReviewedShieldPlane.CLOSE, consumed.protectShield?.reviewedPlane)
        assertFalse(requireNotNull(consumed.protectShield).reviewedWireframe)
        assertTrue(requireNotNull(consumed.reviewedPlayerChargeHp?.filledFraction) > 0f)
        shield.assertIsDisplayed()
        playerRail.assertIsDisplayed()
        slash.assertDoesNotExist()
        blocked.assertDoesNotExist()
        val closeBody = bodyBounds()

        val waiting = frame("connection-wait", phase.waitStart + 800_000_000L)
        assertEquals(0, waiting.playerResources.shields)
        assertTrue(waiting.chargeControlsHeld)
        assertEquals(requireNotNull(consumed.reviewedPlayerChargeHp?.filledFraction),
            requireNotNull(waiting.reviewedPlayerChargeHp?.filledFraction), 1f / 298f)
        assertEquals(consumed.protectShield?.reviewedBounds, waiting.protectShield?.reviewedBounds)
        spinner.assertIsDisplayed()
        shield.assertIsDisplayed()
        assertCloseShieldOverPelt("connection-wait")
        val waitingBody = bodyBounds()
        assertTrue(waitingBody.height > field.height * .38f)
        assertEquals(closeBody.top, waitingBody.top, field.height * .04f)
        val waitingBounds = spinner.fetchSemanticsNode().boundsInRoot
        assertEquals(field.left + field.width * .081f, waitingBounds.center.x, 2f)
        assertEquals(field.top + field.height * .192f, waitingBounds.center.y, 2f)
        val laterBanner = frame("second-banner", phase.secondRelease)
        assertEquals("Jumpluff used Aerial Ace!", laterBanner.announcement)
        assertEquals(0, laterBanner.playerResources.shields)
        assertNull(laterBanner.reviewedShieldChoiceCount)
        spinner.assertIsDisplayed()
        shield.assertIsDisplayed()
        val terminal = frame("second-impact-orange", phase.secondImpact)
        assertEquals(0, terminal.playerResources.shields)
        assertEquals(0f, requireNotNull(terminal.reviewedPlayerChargeHp?.filledFraction), 0f)
        assertTrue(requireNotNull(terminal.reviewedPlayerChargeHp?.damageTrailFraction) > 0f)
        assertEquals(ReplayReviewedShieldPlane.CLOSE, terminal.protectShield?.reviewedPlane)
        spinner.assertDoesNotExist()
        projectile.assertDoesNotExist()
        slash.assertDoesNotExist()
        shield.assertIsDisplayed()
        playerRail.assertIsDisplayed()
        assertCloseShieldOverPelt("second-impact-orange")

        val pan = frame("second-pan-gap", 184_979_933_333L)
        assertEquals("Camerupt", pan.playerArtworkCombatant?.displayName)
        val panPose = requireNotNull(pan.reviewedStalledPlayerBody)
        assertTrue(panPose.width >= 1f)
        assertTrue(panPose.height >= .49f)
        val panBody = bodyBounds()
        assertTrue(panBody.width > field.width * .95f)
        assertTrue(panBody.height > field.height * .47f)
        assertTrue(orangeFootprint("second-pan-gap").width > field.width * .68f)
        shield.assertDoesNotExist()
        playerRail.assertIsDisplayed()
        assertEquals(0f, requireNotNull(pan.reviewedPlayerChargeHp?.filledFraction), 0f)
        assertEquals(114f / 304f, requireNotNull(pan.reviewedPlayerChargeHp?.damageTrailFraction), .01f)
        val panFollowing = frame("second-pan-orange-holds", 185_013_200_000L)
        playerRail.assertIsDisplayed()
        assertEquals(pan.reviewedPlayerChargeHp, panFollowing.reviewedPlayerChargeHp)
        assertTrue(bodyBounds().width > field.width * .95f)
        val returning = frame("residual-outline-return", 185_259_677_778L)
        assertTrue(requireNotNull(returning.protectShield).reviewedWireframe)
        assertEquals(0, returning.playerResources.shields)
        shield.assertIsDisplayed()
        playerRail.assertDoesNotExist()
        opponentRail.assertDoesNotExist()
        assertTrue(bodyBounds().height > field.height * .35f)
        val residual = frame("residual-outline-faint", 186_419_544_444L)
        assertTrue(requireNotNull(residual.protectShield).reviewedWireframe)
        assertEquals(0, residual.playerResources.shields)
        shield.assertIsDisplayed()
        val faintBody = bodyBounds()
        assertTrue(faintBody.height > field.height * .19f)
        assertTrue(faintBody.bottom > field.top + field.height * .75f)
        assertTrue(orangeFootprint("residual-outline-faint").height > field.height * .10f)
        frame("body-clear", phase.faintClear)
        body.assertDoesNotExist()
        val faint = model.eventMarkers.single {
            it.side == "PLAYER" && it.kind == ReplayEventMarkerKind.FAINT && it.label.startsWith("Faint · Camerupt")
        }
        assertEquals("Faint · Camerupt · Aerial Ace by Jumpluff", faint.label)
        val moves = model.eventMarkers.filter {
            it.side == "OPPONENT" && it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Aerial Ace" in it.label
        }
        assertEquals(2, moves.size)
        assertNull(moves.first().finishingAttribution)
        assertEquals(faint.finishingAttribution, moves.last().finishingAttribution)

        val fade = requireNotNull(frame("result-fading", 187_209_366_667L).resultTransition)
        assertEquals(ReplayResultVisualPhase.FADING, fade.phase)
        assertEquals(.413f, fade.fadeAlpha, .001f)
        compose.onNodeWithContentDescription("Battlefield fading").assertIsDisplayed()
        body.assertDoesNotExist()
        val blackout = requireNotNull(frame("result-blackout", 187_601_755_556L).resultTransition)
        assertEquals(ReplayResultVisualPhase.BLACKOUT, blackout.phase)
        compose.onNodeWithContentDescription("Battlefield blackout").assertIsDisplayed()
        body.assertDoesNotExist()
        shield.assertDoesNotExist()
        playerRail.assertDoesNotExist()
        opponentRail.assertDoesNotExist()
        val fieldReturns = requireNotNull(frame("result-field", 189_118_522_222L).resultTransition)
        assertEquals(ReplayResultVisualPhase.RESULT_FIELD, fieldReturns.phase)
        assertNull(fieldReturns.caption)
        compose.onNodeWithContentDescription("Result field").assertIsDisplayed()
        val good = compose.onNodeWithText("GOOD")
        val effort = compose.onNodeWithText("EFFORT!")
        good.assertDoesNotExist()
        effort.assertDoesNotExist()
        val firstCaption = requireNotNull(frame("result-caption-outline", 190_286_566_667L).resultTransition)
        assertEquals(ReplayResultVisualPhase.RESULT_CAPTION, firstCaption.phase)
        assertEquals("GOOD EFFORT", firstCaption.caption)
        assertEquals(listOf("GOOD", "EFFORT!"), firstCaption.reviewedCaptionLines)
        assertEquals(.443f, firstCaption.captionAlpha, .001f)
        good.assertIsDisplayed()
        effort.assertIsDisplayed()
        val fullCaption = requireNotNull(frame("result-caption-full", 190_384_500_000L).resultTransition)
        assertEquals(ReplayResultVisualPhase.RESULT_CAPTION, fullCaption.phase)
        assertEquals(1f, fullCaption.captionAlpha, 0f)
        assertTrue(good.fetchSemanticsNode().boundsInRoot.bottom <= effort.fetchSemanticsNode().boundsInRoot.top)
        good.assertIsDisplayed()
        effort.assertIsDisplayed()

        assertEquals(terminal, frame("second-impact-rewound", phase.secondImpact))
        playerRail.assertIsDisplayed()
        assertEquals(faint, model.eventMarkers.single { it.id == faint.id })
        assertEquals(pan, frame("second-pan-gap-rewound", 184_979_933_333L))
        assertEquals(panBody, bodyBounds())
        val paintedPan = orangeFootprint("second-pan-gap")
        val paintedRewind = orangeFootprint("second-pan-gap-rewound")
        assertEquals(paintedPan.left, paintedRewind.left, 2f)
        assertEquals(paintedPan.top, paintedRewind.top, 2f)
        assertEquals(paintedPan.right, paintedRewind.right, 2f)
        assertEquals(paintedPan.bottom, paintedRewind.bottom, 2f)
        assertEquals(waiting, frame("connection-wait-rewound", phase.waitStart + 800_000_000L))
        assertEquals(waitingBody, bodyBounds())
    }
}
