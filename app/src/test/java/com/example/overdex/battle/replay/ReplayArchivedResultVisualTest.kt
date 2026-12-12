package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchOutcomeLabelWitnessed
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedResultTransitionVisualObserved
import com.example.overdex.battle.archive.ArchivedTestimonyPayload
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.custody.RESULT_TRANSITION_VISUAL_SOURCE
import com.example.overdex.battle.custody.ResultTransitionFadeSample
import com.example.overdex.model.observation.OcrTextEvidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplayArchivedResultVisualTest {
    private val fade = 9_500_000_000L
    private val black = 10_000_000_000L
    private val field = 11_000_000_000L
    private val resultAt = 12_500_000_000L
    private val change = ArchivedResultTransitionVisualObserved(
        lastLitAtNanos = black - 70_000_000L,
        blackoutAtNanos = black,
        lastBlackAtNanos = field - 50_000_000L,
        fieldReturnAtNanos = field,
        fadeStartNanos = fade,
        fadeSamples = listOf(ResultTransitionFadeSample(fade + 250_000_000L, .68f)),
    )
    private val picture = row(
        "crop", "MATCH_OUTCOME_CROP_CAPTURE", resultAt,
        ArchivedCropCaptured("artifacts/crops/sha256/${"a".repeat(64)}.png", "a".repeat(64), 4_000,
            "image/png", "MatchOutcomeCrop", 672, 1419, 84, 574, 586, 836),
    )
    private val nativeText = row("text", "MATCH_OUTCOME_TEXT_WITNESS", resultAt, ArchivedRawText("GOOD EFFORT"), listOf("crop"))
    private val phrase = row("label", "GOOD_EFFORT_WITNESS", resultAt, ArchivedRawText("GOOD EFFORT"), listOf("text"))
    private val result = row("result", "BATTLE_INTERPRETER", resultAt, ArchivedMatchEnded("LOSS"), listOf("label"))

    @Test fun `native evidence renders fading then blackout then result and rewinds deterministically`() {
        val rows = listOf(picture, nativeText, phrase, result)
        val data = archive(*rows.toTypedArray())
        val model = MatchReplayModel(data)
        fun visual(at: Long) = model.sceneAt(at).resultTransition
        assertNull(visual(fade - 1))
        val fading = visual(fade + 250_000_000L)
        assertEquals(ReplayResultVisualFrame(ReplayResultVisualPhase.FADING, fadeAlpha = .68f), fading)
        assertEquals(ReplayResultVisualFrame(ReplayResultVisualPhase.BLACKOUT, fadeAlpha = 1f), visual(black))
        assertEquals(ReplayResultVisualFrame(ReplayResultVisualPhase.RESULT_FIELD), visual(field))
        assertNull(model.sceneAt(resultAt - 1).outcome)
        assertEquals("LOSS", model.sceneAt(resultAt).outcome)
        assertEquals(
            ReplayResultVisualFrame(ReplayResultVisualPhase.RESULT_CAPTION, caption = "GOOD EFFORT"),
            visual(resultAt),
        )
        assertEquals(fading, visual(fade + 250_000_000L))
        assertEquals(data.articles.toSet(), model.timedArticles.toSet())
        val withoutVisual = MatchReplayModel(data.copy(articles = data.articles.filterNot { it.sourceId == RESULT_TRANSITION_VISUAL_SOURCE }))
        assertEquals(withoutVisual.eventMarkers, model.eventMarkers)
    }

    @Test fun `an abrupt ending has no invented fade and may use an accepted partial win label`() {
        val reading = OcrTextEvidence("TEST", "YOU WI", "YOU WI", emptyList(), 672, null)
        val label = ArchivedMatchOutcomeLabelWitnessed("WIN", "YOU WI",
            "PARTIAL_EXPECTED_LABEL_WITH_RESULT_GEOMETRY", reading, 1)
        val data = archive(
            picture, nativeText.copy(payload = ArchivedRawText("YOU WI", reading)),
            phrase.copy(sourceId = "YOU_WIN_WITNESS", payload = label),
            result.copy(payload = ArchivedMatchEnded("WIN")),
            visual(change.copy(fadeStartNanos = null, fadeSamples = emptyList())), addVisual = false,
        )
        val model = MatchReplayModel(data)
        assertNull(model.sceneAt(black - 1).resultTransition)
        assertEquals(ReplayResultVisualPhase.BLACKOUT, model.sceneAt(black).resultTransition?.phase)
        assertEquals(ReplayResultVisualPhase.RESULT_FIELD, model.sceneAt(field).resultTransition?.phase)
        assertEquals("YOU WIN", model.sceneAt(resultAt).resultTransition?.caption)
        assertEquals("WIN", model.sceneAt(resultAt).outcome)
    }

    @Test fun `blackout itself or an uncited or contradictory caption cannot establish a result scene`() {
        val cases = listOf(
            archive(picture, nativeText, phrase),
            archive(nativeText, phrase, result),
            archive(picture, nativeText, phrase.copy(evidenceReferences = emptyList()), result),
            archive(picture, nativeText.copy(payload = ArchivedRawText("YOU WIN")), phrase, result),
            archive(picture, nativeText, phrase, result, result.copy(articleId = "conflict", payload = ArchivedMatchEnded("WIN"))),
        )
        cases.forEach { assertNull(MatchReplayModel(it).sceneAt(field).resultTransition) }
    }

    @Test fun `a battle return an interrupted capture or two unexplained candidates prevent automatic timing`() {
        val interveningMove = row("move", "ANNOUNCEMENT_WITNESS", field + 40_000_000L, ArchivedChargeMoveUsedAnnounced)
        val restart = row("restart", "SESSION", fade + 50_000_000L, ArchivedObservationRestartedByUser)
        val twoDarkIntervals = visual(
            change.copy(lastLitAtNanos = 7_950_000_000L, blackoutAtNanos = 8_000_000_000L,
                lastBlackAtNanos = 8_400_000_000L, fieldReturnAtNanos = 8_500_000_000L,
                fadeStartNanos = null, fadeSamples = emptyList())
        ).copy(articleId = "earlier-darkness")
        listOf(interveningMove, restart, twoDarkIntervals).forEach { blocker ->
            val model = MatchReplayModel(archive(picture, nativeText, phrase, result, blocker))
            assertNull(model.sceneAt(field).resultTransition)
            assertEquals("LOSS", model.sceneAt(resultAt).outcome)
        }
        // A witnessed return invalidates only the first black interval.
        val earlierMove = interveningMove.copy(monotonicTimeNanos = 9_000_000_000L)
        assertEquals(ReplayResultVisualPhase.RESULT_FIELD,
            MatchReplayModel(archive(picture, nativeText, phrase, result, earlierMove, twoDarkIntervals))
                .sceneAt(field).resultTransition?.phase)
    }

    @Test fun `unsupported gaps and malformed source stamp cannot assert blackout duration`() {
        val cases = listOf(
            visual(change.copy(lastBlackAtNanos = black + 100_000_000L)),
            visual(change.copy(lastBlackAtNanos = field - 360_000_000L)),
            visual(change).copy(monotonicTimeNanos = field + 1),
            visual(change).copy(sourceId = "UNRELATED_SOURCE"),
        )
        cases.forEach {
            val model = MatchReplayModel(archive(picture, nativeText, phrase, result, it, addVisual = false))
            assertNull(model.sceneAt(field).resultTransition)
            assertEquals("LOSS", model.sceneAt(resultAt).outcome)
        }
    }

    private fun archive(vararg rows: ArchivedRealityArticle, addVisual: Boolean = true) = MatchArchive(
        matchId = "match",
        articles = (listOf(row("start", "MATCH_START", 1_000_000_000L, ArchivedMatchStarted)) +
            listOfNotNull(visual(change).takeIf { addVisual }) + rows).asReversed(),
    )

    private fun visual(evidence: ArchivedResultTransitionVisualObserved) =
        row("transition", RESULT_TRANSITION_VISUAL_SOURCE, evidence.fieldReturnAtNanos, evidence)

    private fun row(id: String, source: String, at: Long, payload: ArchivedTestimonyPayload, refs: List<String> = emptyList()) =
        ArchivedRealityArticle(id, "match", 0, 0, source, payload, emptyList(), null, null, refs, at)
}
