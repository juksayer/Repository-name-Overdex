package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.model.PokemonType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayFastMoveVisualTest {
    private val go = 935_942_839_910L
    private val videoGo = 13_387_011_000L
    private val useId = "3e8c0f43-2e12-48bb-9534-1835a7bfcbf4"
    private val damageId = "cddde273-3954-4a24-b76b-bb3fb1a3daf0"
    private val observedImpact = 979_780_389_059L
    private val review = ReplayFastMoveVisualReview(
        "PLAYER", "Camerupt", "Incinerate", useId,
        onsetVideoNanos = 56_267_744_000L,
        peakVideoNanos = 56_603_989_000L,
        settledVideoNanos = 57_709_922_000L,
        effectVideoNanos = 56_267_744_000L,
    )
    private val witness = ReplayFastMoveWitness(
        "PLAYER", observedImpact, "Incinerate", PokemonType.FIRE, null,
        go + 41_749_000_000L, go + 62_000_000_000L, setOf("HP_DAMAGE_TICK"),
        setOf(useId, damageId), setOf(observedImpact),
        damageTicks = listOf(ReplayFastMoveDamage(observedImpact, .7989418f, .5873016f)),
        archivedUseWithDamage = true,
    )
    private val cycle = ReplayFastMoveSchedule.build(listOf(witness)).single()

    @Test fun `measured effect and body clocks leave the source backed landing and cycle intact`() {
        val visual = checkNotNull(resolve())
        assertSame(cycle, visual.cycle)
        assertEquals(go + 42_880_733_000L, visual.onsetAtNanos)
        assertEquals(go + 43_216_978_000L, visual.peakAtNanos)
        assertEquals(go + 44_322_911_000L, visual.settledAtNanos)
        assertNull(visual.bodyProgressAt(visual.onsetAtNanos - 1))
        assertNull(visual.artworkProgressAt(visual.effectAtNanos - 1))
        assertEquals(0f, visual.artworkProgressAt(visual.effectAtNanos)!!, 0f)
        assertNull(cycle.actionAt(visual.effectAtNanos))
        assertEquals(1f, visual.bodyProgressAt(visual.peakAtNanos)!!, 0f)
        assertNull(visual.bodyProgressAt(visual.settledAtNanos))
        val landing = checkNotNull(cycle.actionAt(observedImpact))
        assertTrue(visual.matches(landing))
        assertEquals(1f, visual.artworkProgressAt(observedImpact)!!, 0f)
        assertEquals(450_000_000L, landing.durationNanos)
        assertEquals(setOf(useId, damageId), landing.sourceArticleIds)
        assertEquals(setOf(observedImpact), landing.damageObservationTimesNanos)
        assertEquals(1f, visual.bodyProgressAt(visual.peakAtNanos)!!, 0f)
    }

    @Test fun `source onset can precede a late cycle boundary inside the same verified appearance`() {
        val laterWindow = go + 42_949_217_550L
        val fittedCycle = cycle.copy(witness = witness.copy(windowStartNanos = laterWindow), startedAtNanos = laterWindow)
        val visual = checkNotNull(resolve(cycles = listOf(fittedCycle)))
        assertTrue(visual.onsetAtNanos < laterWindow)
        assertSame(fittedCycle, visual.cycle)

        val interrupted = ReplayFastMoveVisual.resolve(review, videoGo, { go + it - videoGo }, listOf(fittedCycle)) { _, _, from, _ ->
            from >= laterWindow
        }
        assertNull(interrupted)
        val tooFar = fittedCycle.copy(witness = fittedCycle.witness.copy(
            windowStartNanos = visual.onsetAtNanos + REPLAY_TURN_NANOS + 1,
        ))
        assertNull(resolve(cycles = listOf(tooFar)))
    }

    @Test fun `bad anchors and windows do not create a visual attack`() {
        assertNull(resolve(review.copy(move = "Volt Switch")))
        assertNull(resolve(review.copy(side = "OPPONENT")))
        assertNull(resolve(review.copy(species = "Turtonator")))
        assertNull(resolve(review.copy(useArticleId = "unknown")))
        assertNull(resolve(review.copy(effectVideoNanos = videoGo + 44_000_000_000L)))
        assertNull(resolve(cycles = emptyList()))
        assertNull(resolve(cycles = listOf(cycle, cycle)))
        assertNull(resolve(cycles = listOf(cycle.copy(witness = cycle.witness.copy(
            evidenceKinds = setOf(ReplayFastMoveRhythm.INFERRED),
        )))))
        assertNull(resolve(cycles = listOf(cycle.copy(witness = cycle.witness.copy(
            windowStartNanos = cycle.startedAtNanos,
        )))))
        val next = cycle.copy(witness = witness.copy(articleIds = setOf("another")), impactAtNanos = observedImpact + 50_000_000L)
        assertNull(resolve(cycles = listOf(cycle, next)))
    }

    @Test fun `archived side can corroborate a hit despite a stale species label`() {
        val row = ArchivedRealityArticle(useId, "match", 0, 0, "FAST_MOVE_USE_INTERPRETER",
            ArchivedFastMoveUseObserved(useId, "PLAYER", "OPPONENT", "earlier-appearance", "Turtonator",
                listOf("HP_DAMAGE_TICK"), "FUSED_SIDE_ATTRIBUTED_FAST_MOVE_EVIDENCE"),
            listOf(damageId), null, null, emptyList(), observedImpact)
        val archive = MatchArchive(matchId = "match", articles = listOf(row))
        assertTrue(review.hasSource(archive))
        assertFalse(review.copy(side = "OPPONENT").hasSource(archive))
        assertFalse(review.hasSource(archive.copy(articles = listOf(row, row))))
    }

    private fun resolve(review: ReplayFastMoveVisualReview = this.review, cycles: List<ReplayFastMoveCycle> = listOf(cycle)) =
        ReplayFastMoveVisual.resolve(review, videoGo, { go + it - videoGo }, cycles) { side, species, from, through ->
            side == "PLAYER" && species == "Camerupt" && from >= witness.windowStartNanos && through < witness.windowEndNanos
        }
}
