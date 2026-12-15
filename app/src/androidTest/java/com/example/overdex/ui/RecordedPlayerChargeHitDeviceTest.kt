package com.example.overdex.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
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
import com.example.overdex.battle.replay.ReplayCalibratedVideoClock
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.screens.observatory.ReplayArenaChoice
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.prepareReplaySpriteArt
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class RecordedPlayerChargeHitDeviceTest {
    @get:Rule val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private data class ChargeFixture(
        val frames: File,
        val review: ReplayVideoReview,
        val clock: ReplayCalibratedVideoClock,
        val model: MatchReplayModel,
    )

    private fun loadDragonClaw(): ChargeFixture {
        val frames = File(context.cacheDir, "charge-review")
        val original = File(frames, "pixel.zip")
        assumeTrue("The original November 22 Pixel archive is required", original.isFile)
        val archive = original.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val clock = requireNotNull(review.calibratedClock(archive))
        val game = GameMasterLoader(context)
        val species = requireNotNull(game.getPokemon("turtonator"))
        val moves = species.chargedMoves.map {
            val move = requireNotNull(game.getMove(it))
            Move(move.name, PokemonType.valueOf(move.type.uppercase()), move.power, move.energy, false)
        }
        val model = MatchReplayModel(archive, videoReview = review, chargedMovesBySpeciesName = mapOf(species.speciesName to moves))
        return ChargeFixture(frames, review, clock, model)
    }

    @Test fun woodlandDragonClawLandsOnceOnTheLivingRecipientWithoutAShield() {
        val (frames, review, clock, model) = loadDragonClaw()
        val hit = review.playerChargeHits.single()
        val camera = requireNotNull(hit.camera)
        fun time(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        val cursor = mutableLongStateOf(time(camera.attackerFramedVideoNanos))
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent {
            ReplayBattlefield(model.sceneAt(cursor.longValue), cursor.longValue, context,
                arena = ReplayArenaChoice.WOODLAND_COURT, preparedArt = art)
        }
        val arena = compose.onNodeWithTag("replay-arena-WOODLAND_COURT", useUnmergedTree = true)
        val player = compose.onNodeWithContentDescription("Turtonator")
        val recipient = compose.onNodeWithContentDescription("Golbat")
        val impact = compose.onNodeWithContentDescription("Dragon Claw on opponent")
        val shield = compose.onNodeWithContentDescription("Opponent Protect Shield")
        fun seek(pts: Long) {
            compose.runOnIdle { cursor.longValue = time(pts) }
        }
        seek(requireNotNull(hit.gradeOnVideoNanos))
        arena.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "PREPARATION"))
        player.assertIsDisplayed()
        recipient.assertDoesNotExist()
        seek(hit.effectContactVideoNanos)
        arena.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "IMPACT"))
        recipient.assertIsDisplayed()
        player.assertDoesNotExist()
        shield.assertDoesNotExist()
        impact.assertIsDisplayed()
        val scene = model.sceneAt(cursor.longValue)
        assertTrue(requireNotNull(scene.reviewedOpponentChargeHp).filledFraction!! > 0f)
        assertTrue(scene.opponent?.isFainted == false)
        val bounds = recipient.fetchSemanticsNode().boundsInRoot
        File(frames, "woodland-unshielded-impact.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        seek(camera.wideVideoNanos + 1)
        arena.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "WIDE"))
        seek(hit.effectContactVideoNanos)
        assertEquals(bounds, recipient.fetchSemanticsNode().boundsInRoot)
        impact.assertIsDisplayed()
    }

    @Test fun pixelDragonClawShowsGradeThenLivingImpactAndRestoresControls() {
        val (frames, review, clock, model) = loadDragonClaw()
        val hit = review.playerChargeHits.single()
        val cursor = mutableLongStateOf(requireNotNull(clock.nativeVideoToArchiveNanos(requireNotNull(hit.controlsBeforeVideoNanos))))
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent { ReplayBattlefield(model.sceneAt(cursor.longValue), cursor.longValue, context, preparedArt = art) }

        fun frame(name: String, videoNanos: Long) {
            compose.runOnIdle { cursor.longValue = requireNotNull(clock.nativeVideoToArchiveNanos(videoNanos)) }
            File(frames, "dragon-claw-$name.png").outputStream().use {
                compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }

        val controls = compose.onNodeWithContentDescription("Player charged move 1: Dragon Claw")
        val grade = compose.onNodeWithText("NICE")
        val effect = compose.onNodeWithContentDescription("Dragon Claw on opponent")
        val health = compose.onNodeWithContentDescription("Opponent Golbat HP")
        val playerHealth = compose.onNodeWithContentDescription("Player Turtonator HP")
        val turtonator = compose.onNodeWithContentDescription("Turtonator")
        val golbat = compose.onNodeWithContentDescription("Golbat")
        val targets = compose.onNodeWithContentDescription("Dragon charged-move targets")
        val playerHpPlacement = compose.onNodeWithTag("replay-reviewed-player-hp", useUnmergedTree = true)
        val opponentHpPlacement = compose.onNodeWithTag("replay-reviewed-opponent-hp", useUnmergedTree = true)
        fun renderedHpPlacement(bar: SemanticsNodeInteraction, centerX: Float, centerY: Float, width: Float, height: Float): Rect {
            val field = compose.onNodeWithTag("replay-battle-viewport", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            bar.assertIsDisplayed()
            val bounds = bar.fetchSemanticsNode().boundsInRoot
            assertEquals(centerX, (bounds.center.x - field.left) / field.width, 2f / field.width)
            assertEquals(centerY, (bounds.center.y - field.top) / field.height, 2f / field.height)
            assertEquals(width, bounds.width / field.width, 2f / field.width)
            assertEquals(height, bounds.height / field.height, 2f / field.height)
            assertTrue(bounds.left > field.left && bounds.top > field.top && bounds.right < field.right && bounds.bottom < field.bottom)
            return bounds
        }
        fun targetXPositions(): List<Float> {
            val bubbles = requireNotNull(model.sceneAt(cursor.longValue).reviewedQte).bubbles
            val field = targets.fetchSemanticsNode().boundsInRoot
            targets.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "${bubbles.size} visible targets"))
            return bubbles.indices.map { index ->
                val target = compose.onNodeWithTag("replay-reviewed-qte-bubble-$index", useUnmergedTree = true)
                val bounds = target.fetchSemanticsNode().boundsInRoot
                (bounds.center.x - field.left) / field.width
            }
        }
        fun barColors(): List<Int> {
            val bar = health.captureToImage().asAndroidBitmap()
            return try {
                (0 until bar.width).map { bar.getPixel(it, bar.height / 2) }
            } finally {
                bar.recycle()
            }
        }
        fun List<Int>.hasSurvivingRed() =
            any { Color.red(it) >= 220 && Color.green(it) in 65..120 && Color.blue(it) in 55..115 }
        fun List<Int>.hasOrange() =
            any { Color.red(it) >= 240 && Color.green(it) in 130..180 && Color.blue(it) <= 30 }

        frame("between", requireNotNull(hit.controlsBeforeVideoNanos))
        controls.assertExists()
        effect.assertDoesNotExist()
        playerHpPlacement.assertDoesNotExist()
        opponentHpPlacement.assertDoesNotExist()
        frame("hp-opening", 30_160_655_555L)
        val openingPlayer = renderedHpPlacement(playerHpPlacement, .2049632f, .3600352f, .2849265f, .0140845f)
        renderedHpPlacement(opponentHpPlacement, .6443015f, .2508803f, .2886029f, .0140845f)
        frame("hp-opening-pivot", 30_272_755_555L)
        renderedHpPlacement(playerHpPlacement, .4292279f, .3934859f, .2849265f, .0140845f)
        frame("ready", requireNotNull(hit.readyVideoNanos))
        controls.assertDoesNotExist()
        compose.onNodeWithText("Get Ready!").assertExists()
        targets.assertDoesNotExist()
        frame("qte-first-glyph", 31_589_422_222L)
        targets.assertIsDisplayed()
        val earlyTargets = targetXPositions()
        assertTrue(earlyTargets.any { it < .20f })
        frame("qte-overlap", 32_575_533_333L)
        val overlap = targetXPositions()
        assertTrue(overlap.any { it < .30f } && overlap.any { it > .65f })
        frame("nice", requireNotNull(hit.gradeOnVideoNanos))
        grade.assertExists()
        targets.assertIsDisplayed()
        turtonator.assertExists()
        playerHealth.assertDoesNotExist()
        health.assertDoesNotExist()
        playerHpPlacement.assertDoesNotExist()
        opponentHpPlacement.assertDoesNotExist()
        frame("qte-last-visible", 37_051_044_444L)
        targets.assertIsDisplayed()
        frame("after-nice", requireNotNull(hit.gradeClearVideoNanos))
        grade.assertDoesNotExist()
        targets.assertDoesNotExist()
        frame("named", hit.releaseVideoNanos)
        compose.onNodeWithText("Turtonator used Dragon Claw!").assertExists()
        effect.assertDoesNotExist()
        targets.assertDoesNotExist()
        playerHealth.assertIsDisplayed()
        renderedHpPlacement(playerHpPlacement, .5027574f, .5061620f, .2849265f, .0140845f)
        frame("attacker-bar-after-body", 38_938_655_555L)
        turtonator.assertDoesNotExist()
        playerHealth.assertIsDisplayed()
        renderedHpPlacement(playerHpPlacement, .2049632f, .6505282f, .2849265f, .0140845f)
        frame("recipient-bar-before-body", 38_999_966_666L)
        golbat.assertDoesNotExist()
        health.assertIsDisplayed()
        playerHealth.assertDoesNotExist()
        val opponentBeforeBody = renderedHpPlacement(opponentHpPlacement, .8005515f, .4471831f, .2849265f, .0140845f)
        frame("orange", hit.damageTrailVideoNanos)
        effect.assertDoesNotExist()
        val colors = barColors()
        assertTrue(colors.hasSurvivingRed())
        assertTrue(colors.hasOrange())

        frame("first-slash", hit.effectStartVideoNanos)
        effect.assertExists()
        frame("contact", hit.effectContactVideoNanos)
        val contact = model.sceneAt(cursor.longValue)
        effect.assertExists()
        compose.onNodeWithContentDescription("Charged move projectile").assertDoesNotExist()
        compose.onNodeWithContentDescription("Opponent Protect Shield").assertDoesNotExist()
        golbat.assertExists()
        frame("effect-clear", hit.effectClearVideoNanos)
        effect.assertDoesNotExist()
        controls.assertDoesNotExist()
        frame("orange-clear", requireNotNull(hit.orangeTrail).clearVideoNanos)
        val clear = barColors()
        assertTrue(clear.hasSurvivingRed())
        assertTrue(!clear.hasOrange())
        frame("attacker-bar-on-return", 40_290_844_444L)
        turtonator.assertDoesNotExist()
        playerHealth.assertIsDisplayed()
        val playerBeforeReturn = renderedHpPlacement(playerHpPlacement, .2031250f, .6500880f, .2849265f, .0149648f)
        val opponentOnReturn = renderedHpPlacement(opponentHpPlacement, .5909926f, .3595951f, .2886029f, .0132042f)
        assertTrue(playerBeforeReturn.right < opponentOnReturn.left)
        frame("controls", hit.controlsReturnVideoNanos)
        controls.assertExists()
        turtonator.assertExists()
        assertTrue(!barColors().hasOrange())
        playerHpPlacement.assertDoesNotExist()
        opponentHpPlacement.assertDoesNotExist()
        frame("rewound-attacker-bar-on-return", 40_290_844_444L)
        assertEquals(playerBeforeReturn, renderedHpPlacement(playerHpPlacement, .2031250f, .6500880f, .2849265f, .0149648f))
        frame("rewound-contact", hit.effectContactVideoNanos)
        assertEquals(contact, model.sceneAt(cursor.longValue))
        effect.assertExists()
        frame("rewound-recipient-bar-before-body", 38_999_966_666L)
        assertEquals(opponentBeforeBody, renderedHpPlacement(opponentHpPlacement, .8005515f, .4471831f, .2849265f, .0140845f))
        frame("rewound-qte-first-glyph", 31_589_422_222L)
        assertEquals(earlyTargets, targetXPositions())
        playerHealth.assertDoesNotExist()
        frame("rewound-hp-opening", 30_160_655_555L)
        assertEquals(openingPlayer, renderedHpPlacement(playerHpPlacement, .2049632f, .3600352f, .2849265f, .0140845f))
    }
}
