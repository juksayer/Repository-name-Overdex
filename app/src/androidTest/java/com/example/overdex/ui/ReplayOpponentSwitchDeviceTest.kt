package com.example.overdex.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.prepareReplaySpriteArt
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ReplayOpponentSwitchDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun recordedLivingCramorantSwitchDrawsFromPreparedArtAndRewinds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "dec05-163325-match.zip")
        val evidence = File(context.cacheDir, "dec05-opponent-switch-review.json")
        assumeTrue("Stage the original match and checked native review in the test cache", source.isFile && evidence.isFile)
        val archive = source.inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = Json.decodeFromString<ReplayVideoReview>(evidence.readText())
        val model = MatchReplayModel(archive, videoReview = review)
        val start = requireNotNull(model.matchStartNanos)
        val prepared = runBlocking { prepareReplaySpriteArt(context, model.combatantAppearancesForSprites()) }
        assertTrue(prepared.keys.any { it.speciesId == 845 && !it.back })
        val cursor = mutableLongStateOf(start + 6_600_000_000L)
        compose.setContent {
            val at = cursor.longValue
            Box(Modifier.fillMaxSize()) { ReplayBattlefield(model.sceneAt(at), at, context, preparedArt = prepared) }
        }
        fun jump(afterStart: Long) {
            compose.runOnIdle { cursor.longValue = start + afterStart }
        }
        fun capture(label: String) {
            File(context.cacheDir, "dec05-cramorant-$label.png").outputStream().use {
                assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        fun avatar(species: String) = compose.onNodeWithContentDescription(species, useUnmergedTree = true)
        fun ball() = compose.onNodeWithContentDescription("Opponent send-in Poké Ball", useUnmergedTree = true)

        avatar("Jumpluff").assertIsDisplayed()
        jump(7_100_000_000L)
        avatar("Jumpluff").assertDoesNotExist()
        avatar("Cramorant").assertDoesNotExist()
        ball().assertIsDisplayed()
        capture("ball")
        jump(8_084_110_554L)
        ball().assertDoesNotExist()
        avatar("Cramorant").assertDoesNotExist()
        capture("before")
        jump(8_084_110_555L)
        avatar("Cramorant").assertIsDisplayed()
        avatar("Jumpluff").assertDoesNotExist()
        avatar("Opponent Cramorant HP").assertDoesNotExist()
        capture("first-sprite")
        jump(8_900_000_000L)
        avatar("Cramorant").assertIsDisplayed()
        avatar("Opponent Cramorant HP").assertDoesNotExist()
        capture("settled")
        jump(7_100_000_000L)
        avatar("Cramorant").assertDoesNotExist()
        ball().assertIsDisplayed()
        jump(8_084_110_555L)
        avatar("Cramorant").assertIsDisplayed()
        capture("rewind-sprite")
    }
}
