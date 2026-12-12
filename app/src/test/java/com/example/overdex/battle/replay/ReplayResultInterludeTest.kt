package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedTestimonyPayload
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchiveSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayResultInterludeTest {
    @Test fun `the win caption fades around the league medal and deterministic playback restores it`() {
        val source = archive("WIN")
        val original = MatchArchiveSerializer.serialize(source)
        val interlude = medalReview()
        val model = MatchReplayModel(source, videoReview = review("WIN", interlude))
        val baseline = MatchReplayModel(source)

        val firstCaption = frame(model, interlude.captionFullVideoNanos)
        assertEquals(ReplayResultVisualPhase.RESULT_CAPTION, firstCaption.phase)
        assertEquals("YOU WIN", firstCaption.caption)
        assertEquals(1f, firstCaption.captionAlpha, .001f)
        val fade = frame(model, halfway(interlude.captionFadeVideoNanos, interlude.captionClearVideoNanos))
        assertEquals("YOU WIN", fade.caption)
        assertTrue(fade.captionAlpha > 0f && fade.captionAlpha < 1f)
        assertClearField(model, halfway(interlude.captionClearVideoNanos, interlude.rewardStartVideoNanos))

        val arriving = frame(model, halfway(interlude.rewardStartVideoNanos, interlude.rewardSolidVideoNanos))
        val arrivingReward = requireNotNull(arriving.reward)
        assertEquals(ReplayResultVisualPhase.RESULT_REWARD, arriving.phase)
        assertNull(arriving.caption)
        assertTrue(arrivingReward.alpha > 0f && arrivingReward.alpha < 1f)
        assertEquals(.4f, arriving.shadeAlpha, .001f)
        val solid = requireNotNull(frame(model, interlude.rewardSolidVideoNanos).reward)
        assertEquals(ReplayResultRewardKind.LEAGUE_MEDAL, solid.kind)
        assertEquals(1f, solid.alpha, .001f)
        assertNull(solid.value)
        val pulseAt = halfway(interlude.rewardSolidVideoNanos, requireNotNull(interlude.pulseEndVideoNanos))
        val pulse = requireNotNull(frame(model, pulseAt).reward).pulseProgress
        assertTrue(requireNotNull(pulse) > 0f && pulse < 1f)
        val valueAt = requireNotNull(interlude.valueVideoNanos)
        assertNull(frame(model, valueAt - 1).reward?.value)
        assertEquals(7, frame(model, valueAt).reward?.value)
        assertClearField(model, halfway(interlude.rewardClearVideoNanos, interlude.captionReturnVideoNanos))

        val restored = frame(model, interlude.captionReturnFullVideoNanos)
        assertEquals("YOU WIN", restored.caption)
        assertEquals(1f, restored.captionAlpha, .001f)
        assertEquals(0f, restored.shadeAlpha, .001f)
        assertNull(restored.reward)
        assertEquals(arriving, frame(model, halfway(interlude.rewardStartVideoNanos, interlude.rewardSolidVideoNanos)))
        assertEquals(firstCaption, frame(model, interlude.captionFullVideoNanos))

        assertEquals(archiveTime(RESULT_VIDEO_NANOS), model.matchEndNanos)
        assertNull(model.sceneAt(archiveTime(RESULT_VIDEO_NANOS) - 1).outcome)
        assertEquals("WIN", model.sceneAt(archiveTime(RESULT_VIDEO_NANOS)).outcome)
        assertEquals(baseline.eventMarkers, model.eventMarkers)
        assertEquals(baseline.finishingChargeAssociations, model.finishingChargeAssociations)
        assertEquals(baseline.finishingFastMoveAssociations, model.finishingFastMoveAssociations)
        assertEquals(original, MatchArchiveSerializer.serialize(source))
    }

    @Test fun `post-result Fast TM and caption return use a checked recording clock`() {
        val source = archive("LOSS")
        val interlude = fastTmReview()
        val model = MatchReplayModel(source, videoReview = review("LOSS", interlude))
        assertEquals("GOOD EFFORT", frame(model, interlude.captionFullVideoNanos).caption)
        assertEquals("LOSS", model.sceneAt(archiveTime(interlude.rewardSolidVideoNanos)).outcome)
        val solid = frame(model, interlude.rewardSolidVideoNanos)
        assertEquals(ReplayResultVisualPhase.RESULT_REWARD, solid.phase)
        assertEquals(ReplayResultRewardKind.FAST_TM, solid.reward?.kind)
        assertNull(solid.reward?.value)
        assertNull(solid.caption)
        assertEquals("GOOD EFFORT", frame(model, interlude.captionReturnFullVideoNanos).caption)
        assertTrue(model.endNanos >= archiveTime(interlude.captionReturnFullVideoNanos))
        assertEquals(archiveTime(RESULT_VIDEO_NANOS), model.matchEndNanos)
    }

    @Test fun `invalid spacing or an unchecked clock leaves the supported result caption available`() {
        val interlude = medalReview()
        val invalid = listOf(
            "first caption clear before its fade" to interlude.copy(captionClearVideoNanos = interlude.captionFadeVideoNanos - 1),
            "reward overlaps initial caption" to interlude.copy(rewardStartVideoNanos = interlude.captionClearVideoNanos - 1),
            "caption returns before reward clears" to interlude.copy(captionReturnVideoNanos = interlude.rewardClearVideoNanos - 1),
            "caption return far outside the recorded interlude" to interlude.copy(captionReturnFullVideoNanos = 100 * SECOND),
        )
        for ((description, candidate) in invalid) {
            val source = archive("WIN")
            val reviewed = review("WIN", candidate)
            assertNull(description, reviewed.checked(source)?.resultTransition?.interlude)
            val model = MatchReplayModel(source, videoReview = reviewed)
            val visible = frame(model, interlude.rewardSolidVideoNanos)
            assertEquals(description, ReplayResultVisualPhase.RESULT_CAPTION, visible.phase)
            assertEquals(description, "YOU WIN", visible.caption)
            assertNull(description, visible.reward)
        }

        val fastTm = fastTmReview()
        for (candidate in listOf(fastTm.copy(recordingMonotonicOffsetNanos = null),
                fastTm.copy(recordingClockSha256 = null), fastTm.copy(recordingClockSha256 = "bad-digest"),
                fastTm.copy(recordingMonotonicOffsetNanos = OFFSET + SECOND))) {
            val source = archive("LOSS")
            val reviewed = review("LOSS", candidate)
            assertNull(reviewed.checked(source)?.resultTransition?.interlude)
            val model = MatchReplayModel(source, videoReview = reviewed)
            assertEquals("GOOD EFFORT", frame(model, fastTm.rewardSolidVideoNanos).caption)
            assertNull(frame(model, fastTm.rewardSolidVideoNanos).reward)
        }
    }

    private fun assertClearField(model: MatchReplayModel, videoNanos: Long) {
        val frame = frame(model, videoNanos)
        assertEquals(ReplayResultVisualPhase.RESULT_FIELD, frame.phase)
        assertNull(frame.caption)
        assertNull(frame.reward)
    }

    private fun frame(model: MatchReplayModel, videoNanos: Long) =
        requireNotNull(model.sceneAt(archiveTime(videoNanos)).resultTransition)

    private fun review(outcome: String, interlude: ReplayResultInterludeReview): ReplayVideoReview {
        val beforeCaption = if (outcome == "WIN") 21 * SECOND + 500_000_000L else 24 * SECOND + 250_000_000L
        return ReplayVideoReview(MATCH_ID, "start", "f".repeat(64), 10 * SECOND,
            clockCalibration = ReplayVideoClockCalibration(10 * SECOND - 40_000_000L, listOf(early, late, result)),
            resultTransition = ReplayResultTransitionReview("result", "text", "result-crop", outcome,
                19 * SECOND, 19 * SECOND + 500_000_000L, 20 * SECOND, beforeCaption, interlude = interlude))
    }

    private fun archive(outcome: String) = MatchArchive(matchId = MATCH_ID, articles = listOf(
        crop(early, "CountdownGlyphCrop", "COUNTDOWN_GLYPH_CAPTURE"),
        article("start", ArchivedMatchStarted, 10 * SECOND),
        crop(late, "AnnouncementCrop", "ANNOUNCEMENT_CROP_CAPTURE"),
        crop(result, "MatchOutcomeCrop", "MATCH_OUTCOME_PROBE_CAPTURE"),
        article("text", ArchivedRawText(if (outcome == "WIN") "YOU WIN!" else "GOOD EFFORT!"), RESULT_VIDEO_NANOS,
            "MATCH_OUTCOME_TEXT_WITNESS", listOf(result.cropArticleId)),
        article("result", ArchivedMatchEnded(outcome), RESULT_VIDEO_NANOS),
    ))

    private fun crop(anchor: ReplayVideoClockCalibration.Anchor, cropName: String, sourceId: String) =
        article(anchor.cropArticleId, ArchivedCropCaptured(
            "artifacts/crops/sha256/${anchor.cropSha256}.png", anchor.cropSha256, 128,
            "image/png", cropName, 672, 1493, 50, 100, 600, 700), anchor.videoFrameNanos, sourceId)

    private fun article(id: String, payload: ArchivedTestimonyPayload, videoNanos: Long,
                        source: String = "TEST", refs: List<String> = emptyList()) =
        ArchivedRealityArticle(id, MATCH_ID, 0, 0, source, payload, emptyList(), null, null, refs, archiveTime(videoNanos))

    private fun medalReview() = ReplayResultInterludeReview(
        captionFullVideoNanos = 21_700_000_000L,
        captionFadeVideoNanos = 21_900_000_000L,
        captionClearVideoNanos = 22_100_000_000L,
        rewardStartVideoNanos = 22_400_000_000L,
        rewardSolidVideoNanos = 22_600_000_000L,
        rewardClearVideoNanos = 24_100_000_000L,
        captionReturnVideoNanos = 24_400_000_000L,
        captionReturnFullVideoNanos = 24_700_000_000L,
        rewardKind = ReplayResultRewardKind.LEAGUE_MEDAL,
        value = 7,
        valueVideoNanos = 22_900_000_000L,
        pulseEndVideoNanos = 22_800_000_000L,
        shadeStartVideoNanos = 22_300_000_000L,
        shadeClearVideoNanos = 24_200_000_000L,
    )

    private fun fastTmReview() = ReplayResultInterludeReview(
        captionFullVideoNanos = 24_400_000_000L,
        captionFadeVideoNanos = 25_150_000_000L,
        captionClearVideoNanos = 25_350_000_000L,
        rewardStartVideoNanos = 25_600_000_000L,
        rewardSolidVideoNanos = 25_750_000_000L,
        rewardClearVideoNanos = 27_100_000_000L,
        captionReturnVideoNanos = 27_450_000_000L,
        captionReturnFullVideoNanos = 27_650_000_000L,
        rewardKind = ReplayResultRewardKind.FAST_TM,
        recordingMonotonicOffsetNanos = OFFSET,
        recordingClockSha256 = "d".repeat(64),
    )

    private fun archiveTime(videoNanos: Long) = videoNanos + OFFSET

    private fun halfway(first: Long, second: Long) = first + (second - first) / 2

    private val early = ReplayVideoClockCalibration.Anchor("early-crop", "a".repeat(64), 5 * SECOND, 10_000_000L)
    private val late = ReplayVideoClockCalibration.Anchor("late-crop", "b".repeat(64), 15 * SECOND, 10_000_000L)
    private val result = ReplayVideoClockCalibration.Anchor("result-crop", "c".repeat(64), RESULT_VIDEO_NANOS, 10_000_000L)

    private companion object {
        const val MATCH_ID = "reviewed-reward"
        const val SECOND = 1_000_000_000L
        const val OFFSET = 600 * SECOND
        const val RESULT_VIDEO_NANOS = 25 * SECOND
    }
}
