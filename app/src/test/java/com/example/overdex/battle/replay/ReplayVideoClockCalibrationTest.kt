package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedTestimonyPayload
import com.example.overdex.battle.archive.MatchArchive
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayVideoClockCalibrationTest {
    private val review = Json.decodeFromString<ReplayVideoReview>(requireNotNull(
        javaClass.getResource("/replay/nov22-pixel-display-clock.json")).readText())
    private val calibration = checkNotNull(review.clockCalibration)
    private val early = calibration.anchors.first()
    private val late = calibration.anchors.last()
    private val archiveStart = 935_942_839_910L
    private val earlyCrop = crop(early, "CountdownGlyphCrop", 933_942_839_910L, 137, 553, 578, 887)
    private val lateCrop = crop(late, "AnnouncementCrop", 1_042_274_986_118L, 40, 299, 642, 356)
    private val outcomeAnchor = ReplayVideoClockCalibration.Anchor(
        "282540c8-0aeb-4ca2-8491-26869af7200e",
        "1ac3d888a335b433faaa8fbd06297b0fb6e90a2fe2cdcd318918eed915fee345",
        125_858_900_000L, 55_000_000L,
    )
    private val outcomeCrop = crop(outcomeAnchor, "MatchOutcomeCrop", 1_047_679_657_282L, 84, 574, 586, 836,
        byteCount = 168_899).copy(sourceId = "MATCH_OUTCOME_PROBE_CAPTURE")
    private val archive = MatchArchive(matchId = review.matchId, articles = listOf(
        earlyCrop,
        article(review.startArticleId, ArchivedMatchStarted, archiveStart),
        lateCrop,
        article("result", ArchivedMatchEnded("LOSS"), 1_080_000_000_000L),
    ))
    private val archiveWithOutcome = archive.copy(articles = archive.articles + outcomeCrop)

    @Test fun `reviewed result phases have their own clock and replay after a reverse seek`() {
        val fixture = resultReview("LOSS")
        val reviewed = checkNotNull(fixture.checked(resultArchive("LOSS")))
        val source = resultArchive("LOSS")
        val clock = checkNotNull(reviewed.calibratedClock(source))
        val visual = checkNotNull(reviewed.resolveResult(source, clock, archiveStart))
        val phase = checkNotNull(reviewed.resultTransition)
        val fade = checkNotNull(clock.nativeVideoToArchiveNanos(phase.fadeVideoNanos))
        val middle = fade + 300_000_000L
        assertNull(visual.at(fade - 1))
        assertEquals(ReplayResultVisualFrame(ReplayResultVisualPhase.FADING), visual.at(fade))
        val fading = visual.at(middle)
        assertEquals(ReplayResultVisualPhase.FADING, fading?.phase)
        assertEquals(.7f, checkNotNull(fading).fadeAlpha, .001f)
        assertEquals(ReplayResultVisualPhase.BLACKOUT, visual.at(visual.blackoutAtNanos)?.phase)
        assertEquals(ReplayResultVisualPhase.RESULT_FIELD, visual.at(visual.fieldAtNanos)?.phase)
        assertNull(visual.at(visual.captionAtNanos - 1)?.caption)
        assertEquals("GOOD EFFORT", visual.at(visual.captionAtNanos)?.caption)
        assertTrue(visual.captionAtNanos < checkNotNull(outcomeCrop.monotonicTimeNanos))
        assertEquals(fading, visual.at(middle))
    }

    @Test fun `a reviewed win shows the result before delayed OCR without deciding why the battle ended`() {
        val source = resultArchive("WIN")
        val review = resultReview("WIN")
        val clock = checkNotNull(review.calibratedClock(source))
        val visual = checkNotNull(review.resolveResult(source, clock, archiveStart))
        assertEquals("YOU WIN", visual.at(visual.captionAtNanos)?.caption)
        assertTrue(checkNotNull(outcomeCrop.monotonicTimeNanos) - visual.captionAtNanos > 5_000_000_000L)
        assertNull(MatchReplayModel(source, videoReview = review).sceneAt(visual.captionAtNanos).outcome)
    }

    @Test fun `result timing requires its archived caption crop and ordered calibrated phases`() {
        val source = resultArchive("LOSS")
        val review = resultReview("LOSS")
        val phase = checkNotNull(review.resultTransition)
        val text = source.articles.single { it.articleId == "result-text" }
        val conflicting = article("conflicting-result", ArchivedMatchEnded("WIN"), outcomeCrop.monotonicTimeNanos!! + 1)
        assertNull(review.checked(source.copy(articles = source.articles + conflicting))?.resultTransition)
        assertNull(review.checked(source.copy(articles = source.articles - text))?.resultTransition)
        assertNull(review.checked(source.copy(articles = source.articles - text + text.copy(evidenceReferences = emptyList())))
            ?.resultTransition)
        assertNull(review.checked(resultArchive("WIN"))?.resultTransition)
        assertNull(review.copy(resultTransition = phase.copy(cropArticleId = late.cropArticleId))
            .checked(source)?.resultTransition)
        assertNull(review.copy(resultTransition = phase.copy(blackoutVideoNanos = phase.resultFieldVideoNanos))
            .checked(source)?.resultTransition)
        assertNull(review.copy(resultTransition = phase.copy(captionVideoNanos = outcomeAnchor.videoFrameNanos + 1))
            .checked(source)?.resultTransition)
        assertNull(review.copy(resultTransition = phase.copy(fadeSamples = listOf(
            ReplayResultTransitionReview.FadeSample(phase.fadeVideoNanos + 200_000_000L, .7f),
            ReplayResultTransitionReview.FadeSample(phase.fadeVideoNanos + 300_000_000L, .3f),
        ))).checked(source)?.resultTransition)
    }

    @Test fun `reviewed animation maps to the crop clock while the archive retains Match Start`() {
        val clock = checkNotNull(review.checked(archive)?.calibratedClock(archive))
        assertEquals(935_122_719_451L..935_215_317_688L, clock.visualGoRangeNanos)
        assertEquals(935_169_018_569L, clock.visualGoAtNanos)

        val fire = 56_267_744_444L
        assertEquals(978_038_463_895L..978_096_051_021L, clock.nativeVideoToArchiveRangeNanos(fire))
        assertEquals(978_067_257_458L, checkNotNull(clock.nativeVideoToArchiveNanos(fire)))
        assertEquals(978_067_257_458L, review.visualTime(archiveStart, clock)(fire))
        assertEquals(archiveStart + 42_880_733_333L, review.visualTime(archiveStart, null)(fire))
        assertNull(review.visualTime(archiveStart, clock)(early.videoFrameNanos - 1))
        assertNull(review.visualTime(archiveStart, clock)(late.videoFrameNanos + 1))
        assertEquals(archiveStart, archive.articles.single { it.articleId == review.startArticleId }.monotonicTimeNanos)
    }

    @Test fun `calibration requires independent checked frames spanning GO in the same attempt`() {
        assertNull(review.calibratedClock(archive.copy(articles = archive.articles - lateCrop)))
        assertNull(review.calibratedClock(archive.copy(articles = archive.articles + lateCrop)))
        assertNull(review.copy(matchId = "another-match").calibratedClock(archive))
        assertNull(review.copy(startArticleId = early.cropArticleId).calibratedClock(archive))
        assertNull(review.copy(clockCalibration = calibration.copy(anchors = listOf(early, early))).calibratedClock(archive))
        assertNull(withLate(late.copy(cropSha256 = early.cropSha256)).calibratedClock(archive))
        assertNull(withLate(late.copy(videoFrameNanos = early.videoFrameNanos + 2)).calibratedClock(archive))
        val reset = article("reset", ArchivedObservationRestartedByUser, archiveStart - 1)
        assertNull(review.calibratedClock(archive.copy(articles = archive.articles + reset)))
    }

    @Test fun `incompatible offset bounds or imprecise GO discard only calibration`() {
        val skewed = withLate(late.copy(videoFrameNanos = late.videoFrameNanos + 160_000_000L))
        assertNull(skewed.calibratedClock(archive))
        val checked = checkNotNull(skewed.checked(archive))
        assertNull(checked.clockCalibration)
        assertEquals(review.at(56_267_744_444L, archiveStart), checked.at(56_267_744_444L, archiveStart))
        assertNull(review.copy(clockCalibration = calibration.copy(goAbsentVideoNanos = review.videoAtGoNanos))
            .calibratedClock(archive))
        assertNull(withLate(late.copy(uncertaintyNanos = Long.MAX_VALUE)).calibratedClock(archive))
        assertNotNull(review.copy(clockCalibration = calibration.copy(anchors = listOf(late, early))).calibratedClock(archive))
    }

    @Test fun `later Pixel outcome crop extends mapping beyond Aerial Ace without shifting GO or prior frames`() {
        val original = checkNotNull(review.calibratedClock(archive))
        val extended = withOutcome(outcomeAnchor)
        val clock = checkNotNull(extended.checked(archiveWithOutcome)?.calibratedClock(archiveWithOutcome))
        assertEquals(original.visualGoRangeNanos, clock.visualGoRangeNanos)
        assertEquals(original.visualGoAtNanos, clock.visualGoAtNanos)
        for (pts in listOf(early.videoFrameNanos, review.videoAtGoNanos, late.videoFrameNanos)) {
            assertEquals(original.nativeVideoToArchiveRangeNanos(pts), clock.nativeVideoToArchiveRangeNanos(pts))
        }

        val firstOrdinaryControls = 122_328_744_444L
        assertNull(original.nativeVideoToArchiveRangeNanos(firstOrdinaryControls))
        assertEquals(1_044_099_463_895L..1_044_157_051_021L, clock.nativeVideoToArchiveRangeNanos(firstOrdinaryControls))
        assertEquals(1_044_128_257_458L, checkNotNull(clock.nativeVideoToArchiveNanos(firstOrdinaryControls)))
        assertNotNull(clock.nativeVideoToArchiveRangeNanos(outcomeAnchor.videoFrameNanos))
        assertNull(clock.nativeVideoToArchiveRangeNanos(outcomeAnchor.videoFrameNanos + 1))
        assertEquals(review.at(firstOrdinaryControls, archiveStart), extended.at(firstOrdinaryControls, archiveStart))
    }

    @Test fun `a late extension needs distinct and compatible retained frames`() {
        val extended = withOutcome(outcomeAnchor)
        assertNull(extended.calibratedClock(archive))
        assertNull(extended.calibratedClock(archiveWithOutcome.copy(articles = archiveWithOutcome.articles + outcomeCrop)))
        assertNull(withOutcome(late).calibratedClock(archiveWithOutcome))
        val repeatedImage = outcomeAnchor.copy(cropSha256 = late.cropSha256)
        val repeatedCrop = crop(repeatedImage, "MatchOutcomeCrop", 1_047_679_657_282L, 84, 574, 586, 836)
        assertNull(withOutcome(repeatedImage).calibratedClock(archive.copy(articles = archive.articles + repeatedCrop)))
        assertNull(withOutcome(outcomeAnchor.copy(videoFrameNanos = late.videoFrameNanos)).calibratedClock(archiveWithOutcome))
        val skewed = outcomeAnchor.copy(videoFrameNanos = outcomeAnchor.videoFrameNanos + 160_000_000L)
        assertNull(withOutcome(skewed).calibratedClock(archiveWithOutcome))

        // These two post-GO crops admit a common offset, but cannot extend the clock
        // when both describe the same archive instant.
        val coTimed = outcomeAnchor.copy(videoFrameNanos = late.videoFrameNanos + 1)
        val coTimedCrop = outcomeCrop.copy(monotonicTimeNanos = lateCrop.monotonicTimeNanos)
        assertNull(withOutcome(coTimed).calibratedClock(archive.copy(articles = archive.articles + coTimedCrop)))
    }

    @Test fun `a discontinuity after the first late anchor rejects the full extension`() {
        val afterAnnouncement = requireNotNull(lateCrop.monotonicTimeNanos) + 1
        val stops = listOf(
            article("restart", ArchivedObservationRestartedByUser, afterAnnouncement),
            article("stop", ArchivedObservationSessionStoppedByUser, afterAnnouncement),
            article("connection", ArchivedRawText("Connection lost!"), afterAnnouncement).copy(sourceId = "ANNOUNCEMENT_WITNESS"),
        )
        for (stop in stops) {
            val interrupted = archiveWithOutcome.copy(articles = archiveWithOutcome.articles + stop)
            assertNotNull(review.calibratedClock(interrupted))
            assertNull(withOutcome(outcomeAnchor).calibratedClock(interrupted))
        }
    }

    private fun withOutcome(anchor: ReplayVideoClockCalibration.Anchor) =
        review.copy(clockCalibration = calibration.copy(anchors = listOf(late, anchor, early)))

    private fun resultReview(outcome: String): ReplayVideoReview {
        val anchor = outcomeAnchor.videoFrameNanos
        val fade = anchor - if (outcome == "WIN") 9_000_000_000L else 3_000_000_000L
        return withOutcome(outcomeAnchor).copy(resultTransition = ReplayResultTransitionReview(
            resultArticleId = "result",
            textArticleId = "result-text",
            cropArticleId = outcomeAnchor.cropArticleId,
            outcome = outcome,
            fadeVideoNanos = fade,
            blackoutVideoNanos = fade + 600_000_000L,
            resultFieldVideoNanos = fade + 1_550_000_000L,
            captionVideoNanos = fade + 2_900_000_000L,
            fadeSamples = listOf(ReplayResultTransitionReview.FadeSample(fade + 300_000_000L, .7f)),
        ))
    }

    private fun resultArchive(outcome: String): MatchArchive {
        val at = checkNotNull(outcomeCrop.monotonicTimeNanos)
        val text = if (outcome == "WIN") "YOU WIN!" else "GOOD\nEFFORT!"
        return archiveWithOutcome.copy(articles = archiveWithOutcome.articles.filterNot { it.articleId == "result" } + listOf(
            article("result", ArchivedMatchEnded(outcome), at),
            article("result-text", ArchivedRawText(text), at).copy(sourceId = "MATCH_OUTCOME_TEXT_WITNESS",
                evidenceReferences = listOf(outcomeAnchor.cropArticleId)),
        ))
    }

    private fun withLate(anchor: ReplayVideoClockCalibration.Anchor) =
        review.copy(clockCalibration = calibration.copy(anchors = listOf(early, anchor)))

    private fun crop(anchor: ReplayVideoClockCalibration.Anchor, name: String, time: Long,
        left: Int, top: Int, right: Int, bottom: Int, byteCount: Long = 30_000L) = article(anchor.cropArticleId, ArchivedCropCaptured(
            "artifacts/crops/sha256/${anchor.cropSha256}.png", anchor.cropSha256, byteCount,
            "image/png", name, 672, 1419, left, top, right, bottom,
        ), time)

    private fun article(id: String, payload: ArchivedTestimonyPayload, time: Long) =
        ArchivedRealityArticle(id, review.matchId, 0, 0, "TEST", payload, emptyList(), null, null, emptyList(), time)
}
