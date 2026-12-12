package com.example.overdex.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.*
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.ReplaySpriteArt
import com.example.overdex.ui.screens.observatory.ReplaySpriteArtKey
import com.example.overdex.ui.screens.observatory.replaySpriteVisibleBounds
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReplayOrdinaryContinuityDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bothKnownBodiesDrawThroughSparseOrdinaryPlayAndRewind() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val second = 1_000_000_000L
        fun row(id: String, at: Long, p: ArchivedTestimonyPayload, src: String = id) =
            ArchivedRealityArticle(id, "ordinary", at * 1_000, at * 1_000, src, p,
                emptyList(), 1f, null, emptyList(), at * second)
        val replay = MatchReplayModel(MatchArchive(matchId = "ordinary", articles = listOf(
            row("go", 1, ArchivedMatchStarted),
            row("player", 2, ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Camerupt", 323), "PLAYER_SPECIES_OVERLAY_PIPELINE"),
            row("opponent", 2, ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Ninetales", 38), "OPPONENT_SPECIES_OVERLAY_PIPELINE"),
            row("left-check", 3, ArchivedSpeciesCheckMeasured("PLAYER", 1, "OPENED", "HP_CONTRADICTION", 3 * second, 0, second)),
            row("right-check", 3, ArchivedSpeciesCheckMeasured("OPPONENT", 1, "OPENED", "HP_CONTRADICTION", 3 * second, 0, second)),
            row("end", 10, ArchivedMatchEnded("WIN")),
        )))
        val amber = 0xffff7200.toInt()
        val cyan = 0xff00e6ff.toInt()
        fun art(color: Int): ReplaySpriteArt {
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            return ReplaySpriteArt(bitmap.asImageBitmap(), replaySpriteVisibleBounds(bitmap))
        }
        val art = mapOf(ReplaySpriteArtKey(323, "Camerupt", true) to art(amber),
            ReplaySpriteArtKey(38, "Ninetales", false) to art(cyan))
        val cursor = mutableLongStateOf(2 * second)
        compose.setContent {
            Box(Modifier.size(330.dp, 450.dp).testTag("ordinary-continuity-stage")) {
                ReplayBattlefield(replay.sceneAt(cursor.longValue), cursor.longValue, context, preparedArt = art)
            }
        }
        fun assertPainted() {
            val pixels = compose.onNodeWithTag("ordinary-continuity-stage").captureToImage().asAndroidBitmap()
            val rows = IntArray(pixels.width)
            var amberOnLeft = 0
            var cyanOnRight = 0
            for (y in 0 until pixels.height) {
                pixels.getPixels(rows, 0, pixels.width, 0, y, pixels.width, 1)
                for (x in rows.indices) {
                    if (x < pixels.width / 2 && rows[x] == amber) amberOnLeft++
                    if (x >= pixels.width / 2 && rows[x] == cyan) cyanOnRight++
                }
            }
            assertTrue("Player art disappeared", amberOnLeft > 200)
            assertTrue("Opponent art disappeared", cyanOnRight > 200)
        }
        assertPainted()
        for (at in listOf(4L, 8L, 4L)) {
            compose.runOnIdle { cursor.longValue = at * second }
            assertPainted()
        }
    }
}
