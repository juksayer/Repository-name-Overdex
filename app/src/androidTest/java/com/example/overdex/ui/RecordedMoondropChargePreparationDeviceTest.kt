package com.example.overdex.ui

import android.graphics.Bitmap
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.ReplayChargePhase
import com.example.overdex.battle.replay.ReplayEventMarkerKind
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.prepareReplaySpriteArt
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class RecordedMoondropChargePreparationDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun retainedRimsAndBlockShowJumpluffChargingBeforeTheNamedRelease() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val frames = File(context.cacheDir, "charge-review")
        val file = File(frames, "moon.zip")
        assumeTrue("The original November 22 Moondrop archive is required", file.isFile)
        val archive = file.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val model = MatchReplayModel(archive, chargedMoveTypesByName = mapOf("AERIALACE" to PokemonType.FLYING))
        val preparationAt = requireNotNull(model.matchStartNanos) + 99_011_089_000L
        val releaseAt = 36_721_444_460_418L
        val cursor = mutableLongStateOf(preparationAt)
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val at = cursor.longValue
            ReplayBattlefield(model.sceneAt(at), at, context, preparedArt = art)
        }
        fun frame(name: String, at: Long) = model.sceneAt(at).also {
            compose.runOnIdle { cursor.longValue = at }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            try {
                File(frames, "camera-moon-trigger-$name.png").outputStream().use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
            } finally {
                bitmap.recycle()
            }
        }

        val actor = compose.onNodeWithContentDescription("Jumpluff", useUnmergedTree = true)
        val charging = compose.onNodeWithContentDescription("Charging move", useUnmergedTree = true)
        val controls = compose.onAllNodes(hasContentDescription("Player charged move", substring = true))
        val getReady = compose.onNodeWithText("Get Ready", substring = true)
        val namedBanner = compose.onNodeWithText("Jumpluff used Aerial Ace!", substring = true)
        val before = frame("preparation", preparationAt)
        assertEquals("Jumpluff", before.player?.speciesName)
        val preparation = before.chargedMoveActions.single { it.side == "PLAYER" && it.moveName == "Aerial Ace" }
        assertEquals(ReplayChargePhase.CHARGING, preparation.phase)
        assertTrue("ESTIMATED_QTE_AFTER_CONFIRMED_BLOCK" in preparation.evidenceKinds)
        assertFalse(before.announcement.orEmpty().contains("Get Ready", ignoreCase = true))
        actor.assertIsDisplayed()
        charging.assertIsDisplayed()
        controls.assertCountEquals(0)
        getReady.assertDoesNotExist()
        namedBanner.assertDoesNotExist()
        val actorBounds = actor.fetchSemanticsNode().boundsInRoot
        val preparationBounds = charging.fetchSemanticsNode().boundsInRoot

        val released = frame("release", releaseAt + 1)
        val use = released.chargedMoveActions.single { it.side == "PLAYER" && it.moveName == "Aerial Ace" }
        assertEquals(ReplayChargePhase.STRIKING, use.phase)
        assertEquals(releaseAt, use.startedAtNanos)
        namedBanner.assertIsDisplayed()
        assertEquals(releaseAt, model.eventMarkers.single {
            it.side == "PLAYER" && it.kind == ReplayEventMarkerKind.CHARGED_MOVE && it.atNanos == releaseAt
        }.sourceAtNanos)

        assertEquals(before, frame("preparation-rewound", preparationAt))
        assertEquals(actorBounds, actor.fetchSemanticsNode().boundsInRoot)
        assertEquals(preparationBounds, charging.fetchSemanticsNode().boundsInRoot)
        controls.assertCountEquals(0)
        getReady.assertDoesNotExist()
    }
}
