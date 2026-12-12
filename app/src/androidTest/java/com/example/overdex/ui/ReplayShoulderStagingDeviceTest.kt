package com.example.overdex.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.ReplayChargeCameraWindow
import com.example.overdex.battle.replay.ReplayCombatant
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.ReplaySpriteArt
import com.example.overdex.ui.screens.observatory.replaySpriteVisibleBounds
import com.example.overdex.ui.screens.observatory.spriteArtKey
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ReplayShoulderStagingDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bothAttackDirectionsKeepTheShoulderAndAnUnscaledOpponent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val player = ReplayCombatant("Camerupt", 323, 0)
        val opponent = ReplayCombatant("Hydreigon", 635, 0)
        fun marker(color: Int): ReplaySpriteArt {
            val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawRect(14f, 14f, 86f, 86f, Paint().apply { this.color = color })
            return ReplaySpriteArt(bitmap.asImageBitmap(), replaySpriteVisibleBounds(bitmap))
        }
        val amber = 0xffff7200.toInt()
        val cyan = 0xff00e6ff.toInt()
        val art = mapOf(requireNotNull(player.spriteArtKey(true)) to marker(amber),
            requireNotNull(opponent.spriteArtKey(false)) to marker(cyan))
        val base = MatchReplayModel(MatchArchive(matchId = "device-staging", articles = emptyList())).sceneAt(0)
            .copy(player = player, opponent = opponent)
        val cursor = mutableLongStateOf(0L)
        val camera = mutableStateOf<ReplayChargeCameraWindow?>(null)
        compose.setContent {
            Box(Modifier.size(330.dp, 450.dp).testTag("shoulder-test-stage")) {
                ReplayBattlefield(base.copy(chargeCamera = camera.value), cursor.longValue, context, preparedArt = art)
            }
        }
        fun capture() = compose.onNodeWithTag("shoulder-test-stage").captureToImage().asAndroidBitmap()
        fun bounds(image: Bitmap, color: Int): Rect {
            val row = IntArray(image.width)
            val r = Rect()
            for (y in 0 until image.height) {
                image.getPixels(row, 0, image.width, 0, y, image.width, 1)
                for (x in row.indices) if (row[x] == color) r.union(x, y, x + 1, y + 1)
            }
            assertFalse("Missing silhouette", r.isEmpty)
            return r
        }
        val wide = capture()
        val neutralFar = bounds(wide, cyan)
        for (side in listOf("PLAYER", "OPPONENT")) {
            compose.runOnIdle {
                camera.value = ReplayChargeCameraWindow.estimated(side, 1_000_000_000L, 2_000_000_000L,
                    3_000_000_000L, 3_750_000_000L)
                cursor.longValue = 3_000_000_000L
            }
            val tight = capture()
            val near = bounds(tight, amber)
            val far = bounds(tight, cyan)
            assertTrue(near.top > tight.height * .83f)
            assertTrue(near.height() > 15)
            assertEquals(tight.width * .25f, near.exactCenterX(), 7f)
            assertEquals(tight.width * .75f, far.exactCenterX(), 7f)
            assertTrue(abs(far.width() - neutralFar.width()) <= 2)
            assertTrue(abs(far.height() - neutralFar.height()) <= 2)
            compose.runOnIdle { cursor.longValue = 3_750_000_000L }
            assertEquals(neutralFar, bounds(capture(), cyan))
            compose.runOnIdle { cursor.longValue = 3_000_000_000L }
            assertEquals(near, bounds(capture(), amber))
        }
    }
}
