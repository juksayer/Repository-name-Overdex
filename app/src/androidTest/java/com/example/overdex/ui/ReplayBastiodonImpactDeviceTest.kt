package com.example.overdex.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.ui.screens.observatory.ReplayHpBar
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ReplayBastiodonImpactDeviceTest {
    @get:Rule val compose = createComposeRule()

    private fun recordedBastiodon(): Pair<android.content.Context, MatchReplayModel> {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(target.cacheDir, "bastiodon-impact.odxmatch.zip")
        assumeTrue("The original Moondrop save must be supplied to this opt-in test", input.isFile)
        val archive = input.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        assertEquals("71395fa1-672b-40e5-a774-76b291e96c05", archive.matchId)
        return target to MatchReplayModel(archive)
    }

    @Test fun savedImpactDoesNotRepaintEarlierHpOrInventAFaint() {
        val (_, model) = recordedBastiodon()
        val go = requireNotNull(model.matchStartNanos)
        val cursor = mutableLongStateOf(go + 165_000_000_000L)
        compose.setContent {
            val hp = requireNotNull(model.sceneAt(cursor.longValue).opponentHp)
            ReplayHpBar(hp, "Bastiodon HP",
                Modifier.size(130.dp, 11.dp).testTag("recorded-hp"))
        }
        val bar = compose.onNodeWithTag("recorded-hp")
        fun pixels(color: Int): Int {
            val bitmap = bar.captureToImage().asAndroidBitmap()
            val data = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(data, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return data.count { it == color }
        }
        val oldYellow = 0xffffdf4f.toInt()
        val orange = 0xffffa000.toInt()
        assertTrue("Before impact the earlier fill should still be visible", pixels(oldYellow) > 10)
        for (elapsed in listOf(166_300L, 168_000L, 166_300L)) {
            compose.runOnIdle { cursor.longValue = go + elapsed * 1_000_000L }
            bar.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                "Damage color observed. Remaining HP unknown"))
            assertEquals(0, pixels(oldYellow))
            if (elapsed == 166_300L) assertTrue(pixels(orange) > 10) else assertEquals(0, pixels(orange))
            val scene = model.sceneAt(cursor.longValue)
            assertEquals("Bastiodon", scene.opponent?.speciesName)
            assertFalse(requireNotNull(scene.opponent).isFainted)
            assertNull(scene.opponentHp?.filledFraction)
        }
        assertTrue(model.finishingAttributions.none { it.recipientSpeciesName == "Bastiodon" })
    }
    @Test fun replayKeepsRecordedWinAlongsideTheQualifiedLikelyFinisher() {
        val (context, model) = recordedBastiodon()
        val end = model.endNanos
        val release = requireNotNull(model.likelyTerminalFinisher).releaseAtNanos
        val cursor = mutableLongStateOf(end)
        compose.setContent {
            ReplayBattlefield(model.sceneAt(cursor.longValue), cursor.longValue, context)
        }
        compose.onNodeWithText("YOU WIN", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Likely finisher: Earth Power").assertIsDisplayed()
        compose.onNodeWithText("Faint not verified").assertIsDisplayed()
        compose.onNodeWithText("Bastiodon fainted!", substring = true).assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = release }
        compose.onNodeWithText("Likely finisher: Earth Power").assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = end }
        compose.onNodeWithText("Likely finisher: Earth Power").assertIsDisplayed()
    }

}
