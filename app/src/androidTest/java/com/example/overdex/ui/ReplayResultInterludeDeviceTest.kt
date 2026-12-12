package com.example.overdex.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.ReplayResultRewardKind
import com.example.overdex.battle.replay.ReplayResultVisualPhase
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.ui.screens.observatory.ReplayArenaChoice
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import java.io.File
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ReplayResultInterludeDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val frames get() = File(context.cacheDir, "charge-review")

    @Test fun recordedMoondropLeagueMedalClearsCaptionAndRewinds() {
        verify("dec07-result-concession.zip", "moondrop", "YOU WIN", "WIN", ReplayResultRewardKind.LEAGUE_MEDAL,
            "League medal reward", 147_925_411_111L, 151_874_944_444L, 152_201_555_556L, 3547)
    }

    @Test fun recordedPixelFastTmPlaysAfterTheSavedLossAndRewinds() {
        verify("pixel.zip", "pixel", "GOOD EFFORT", "LOSS", ReplayResultRewardKind.FAST_TM,
            "Fast TM reward", 154_007_444_444L, 155_487_677_778L, 155_842_700_000L, null)
    }

    private fun verify(
        archiveFile: String,
        device: String,
        captionText: String,
        result: String,
        kind: ReplayResultRewardKind,
        rewardDescription: String,
        rewardStartPts: Long,
        rewardClearPts: Long,
        returnedCaptionPts: Long,
        value: Int?,
    ) {
        val file = File(frames, archiveFile)
        assumeTrue("Stage the original $device result archive", file.isFile)
        val archive = file.inputStream().use(MatchArchivePackageReader::read)
        val path = File(context.filesDir, "replay_video_reviews/${archive.matchId}.json")
        assumeTrue("Stage the checked $device interlude review", path.isFile && path.readText().contains("\"interlude\""))
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val transition = requireNotNull(review.resultTransition)
        val interlude = requireNotNull(transition.interlude)
        val clock = requireNotNull(review.calibratedClock(archive))
        fun time(pts: Long) = requireNotNull(clock.resultDecorationTimeNanos(pts, interlude.recordingMonotonicOffsetNanos))

        assertEquals(kind, interlude.rewardKind)
        assertNearNative(rewardStartPts, interlude.rewardStartVideoNanos)
        assertNearNative(rewardClearPts, interlude.rewardClearVideoNanos)
        assertNearNative(returnedCaptionPts, interlude.captionReturnVideoNanos)
        val initial = time(halfway(interlude.captionFullVideoNanos, interlude.captionFadeVideoNanos))
        val gap = time(halfway(interlude.captionClearVideoNanos, interlude.rewardStartVideoNanos))
        val reward = time(halfway(interlude.valueVideoNanos ?: interlude.rewardSolidVideoNanos,
            interlude.rewardClearVideoNanos))
        val returned = time(interlude.captionReturnFullVideoNanos)
        val replay = MatchReplayModel(archive, videoReview = review)
        val baseline = MatchReplayModel(archive, videoReview = review.copy(resultTransition = transition.copy(interlude = null)))
        val resultAt = requireNotNull(baseline.matchEndNanos)
        val rewardTransition = requireNotNull(replay.sceneAt(reward).resultTransition)
        if (kind == ReplayResultRewardKind.FAST_TM) assertTrue(reward > resultAt)
        assertEquals(ReplayResultVisualPhase.RESULT_REWARD, rewardTransition.phase)
        assertEquals(kind, rewardTransition.reward?.kind)
        assertEquals(value, rewardTransition.reward?.value)
        assertNull(rewardTransition.caption)
        assertEquals(resultAt, replay.matchEndNanos)
        assertNull(replay.sceneAt(resultAt - 1).outcome)
        assertEquals(result, replay.sceneAt(resultAt).outcome)
        assertEquals(baseline.eventMarkers, replay.eventMarkers)
        assertEquals(baseline.finishingFastMoveAssociations, replay.finishingFastMoveAssociations)
        assertEquals(baseline.finishingChargeAssociations, replay.finishingChargeAssociations)
        assertTrue(replay.endNanos >= returned)

        val cursor = mutableLongStateOf(initial)
        compose.setContent {
            val at = cursor.longValue
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                ReplayBattlefield(replay.sceneAt(at), at, context, arena = ReplayArenaChoice.FINCH_OBSERVATORY)
            }
        }
        fun seek(at: Long) = compose.runOnIdle { cursor.longValue = at }
        val caption = compose.onNodeWithText(captionText)
        val prize = compose.onNodeWithContentDescription(rewardDescription, useUnmergedTree = true)
        val field = compose.onNodeWithContentDescription("Result field", useUnmergedTree = true)
        field.assertIsDisplayed()
        caption.assertIsDisplayed()
        prize.assertDoesNotExist()
        capture(device, "first-caption").recycle()

        seek(gap)
        field.assertIsDisplayed()
        caption.assertDoesNotExist()
        prize.assertDoesNotExist()
        capture(device, "caption-cleared").recycle()

        seek(reward)
        prize.assertIsDisplayed()
        caption.assertDoesNotExist()
        value?.let { compose.onNodeWithText(NumberFormat.getIntegerInstance(Locale.US).format(it)).assertIsDisplayed() }
        val originalReward = capture(device, "reward")

        seek(returned)
        caption.assertIsDisplayed()
        prize.assertDoesNotExist()
        capture(device, "caption-returned").recycle()

        seek(reward)
        prize.assertIsDisplayed()
        caption.assertDoesNotExist()
        val rewind = capture(device, "reward-rewound")
        assertTrue("Repeated seeks reproduce the same $device reward pixels", originalReward.sameAs(rewind))
        originalReward.recycle()
        rewind.recycle()
    }

    private fun capture(device: String, phase: String): Bitmap =
        compose.onNodeWithTag(STAGE).captureToImage().asAndroidBitmap().also { bitmap ->
            File(frames, "result-interlude-$device-$phase.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }

    private fun halfway(first: Long, second: Long) = first + (second - first) / 2

    private fun assertNearNative(expected: Long, actual: Long) {
        assertTrue("Expected native PTS $expected, got $actual", abs(expected - actual) <= 65_000_000L)
    }

    private companion object {
        const val STAGE = "result-interlude-stage"
    }
}
