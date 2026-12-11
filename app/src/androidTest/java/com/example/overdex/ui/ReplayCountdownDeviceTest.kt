package com.example.overdex.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.ArchivedCountdownGlyphWitnessed
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The real archive is copied to app cache; the original archive is never modified. */
class ReplayCountdownDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pixelReviewedGoFadesClearsAndRewindsAtTheNativeFrames() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "charge-review")
        val file = File(directory, "pixel.zip")
        assumeTrue("Stage the original November 22 Pixel archive", file.isFile)
        val archive = file.inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val model = MatchReplayModel(archive, videoReview = review)
        val solid = 935_255_224_125L
        val fading = 935_919_857_458L
        val clear = 935_950_146_347L
        var cursor by mutableLongStateOf(935_151_513_014L)
        compose.setContent { ReplayBattlefield(model.sceneAt(cursor), cursor, context) }
        fun seek(time: Long) = compose.runOnIdle { cursor = time }
        fun capture(name: String): Bitmap = compose.onRoot().captureToImage().asAndroidBitmap().also { bitmap ->
            File(directory, "pixel-countdown-$name.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        val go = compose.onNodeWithText("GO", useUnmergedTree = true)
        go.assertDoesNotExist()
        capture("before-go").recycle()
        seek(solid)
        go.assertIsDisplayed()
        val bright = capture("solid-go")
        seek(fading)
        go.assertIsDisplayed()
        val faded = capture("fading-go")
        assertFalse(bright.sameAs(faded))
        faded.recycle()
        seek(clear)
        go.assertDoesNotExist()
        capture("clear-go").recycle()
        seek(solid)
        go.assertIsDisplayed()
        val rewound = capture("rewound-go")
        assertTrue(bright.sameAs(rewound))
        rewound.recycle()
        bright.recycle()
    }

    @Test fun recordedPartialCountdownRendersEveryEvenBeat() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "replay-countdown.json")
        val original = source.readText()
        val archive = MatchArchiveSerializer.deserialize(original)
        val model = MatchReplayModel(archive)
        val countdown = requireNotNull(model.countdown)
        // The October 13 18:21 archive only witnessed 3 and 2.
        assertEquals(setOf("3", "2"), archive.articles.mapNotNull {
            (it.payload as? ArchivedCountdownGlyphWitnessed)?.glyph
        }.toSet())
        var cursor by mutableLongStateOf(countdown.startNanos)
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF163721))) {
                ReplayBattlefield(model.sceneAt(cursor), cursor, context)
            }
        }
        for ((index, glyph) in listOf("3", "2", "1", "GO").withIndex()) {
            for (withinBeat in listOf(0L, 999_999_999L)) {
                compose.runOnIdle { cursor = countdown.startNanos + index * 1_000_000_000L + withinBeat }
                compose.onNodeWithText(glyph, useUnmergedTree = true).assertIsDisplayed()
            }
            File(context.cacheDir, "replay-countdown-$glyph.png").outputStream().use {
                compose.onRoot().captureToImage().asAndroidBitmap()
                    .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.runOnIdle { cursor = countdown.endNanos }
        compose.onNodeWithText("GO", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(original, source.readText())
        assertEquals(archive.articles.associateBy { it.articleId }, model.timedArticles.associateBy { it.articleId })
    }
}
