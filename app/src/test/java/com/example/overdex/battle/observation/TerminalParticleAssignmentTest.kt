package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.*
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import org.junit.Assert.*
import org.junit.Test

class TerminalParticleAssignmentTest {
    private val second = 1_000_000_000L
    private val start = 100 * second
    private var clock = start
    private val gate = TerminalVisualCaptureGate { clock }.also { it.beginSession(start) }
    private val opponent = ActivePokemonSide.OPPONENT
    private val player = ActivePokemonSide.PLAYER
    private fun cue(kind: AcceptedChargeCaptureCueKind, at: Long = clock, id: String = "cue-$at") =
        AcceptedChargeCaptureCue(kind, id, at, clock, 1000L)
    private fun article(payload: TestimonyPayload, at: Long = clock, id: String = "article-$at") =
        RealityArticle(ArticleId(id), 1000L, 2000L, SourceId("TEST"), payload, monotonicTimeNanos = at)

    @Test fun `QTE measurement survives exhaustion and drainage of sparse PNG slots`() {
        assertTrue(gate.prepare(cue(AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS)))
        repeat(34) { i ->
            clock = start + i * 250_000_000L
            val ticket = requireNotNull(gate.takeFrame(opponent, clock))
            gate.finishFrame(ticket, 1000L, false)
        }
        assertNull(gate.captureWindow(opponent))
        gate.drainCompleted()
        val assignment = requireNotNull(gate.particleAssignment())
        assertEquals(start, assignment.phaseAt)
        assertEquals(start + 8_500_000_000L, assignment.until)
        clock = assignment.until
        assertNull(gate.particleAssignment())
        assertFalse(gate.prepare(cue(AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS)))
    }

    @Test fun `recorded Cramorant late Used still has measuring coverage without empty HP`() {
        val gradeAt = start + 135_722_650_469L
        clock = start + 138_141_021_316L
        gate.prepare(cue(AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS, gradeAt, "grade"))
        clock = start + 141_500_000_000L
        val first = requireNotNull(gate.particleAssignment())
        assertEquals(opponent, first.side)
        clock = start + 143_080_000_000L
        gate.observe(article(ChargeMoveUsedAnnounced, start + 138_709_973_239L, "used"))
        val later = requireNotNull(gate.particleAssignment())
        assertEquals(first.until, later.until)
        assertEquals(listOf("grade", "used"), later.evidenceReferences)
    }

    @Test fun `both attack directions start at preparation and never extend past source budget`() {
        for (kind in listOf(AcceptedChargeCaptureCueKind.GET_READY, AcceptedChargeCaptureCueKind.ATTACK_INCOMING)) {
            gate.beginSession(start); clock = start + 2 * second
            gate.prepare(cue(kind, start, "prepare"))
            val first = requireNotNull(gate.particleAssignment())
            assertEquals(if (kind == AcceptedChargeCaptureCueKind.GET_READY) opponent else player, first.side)
            assertEquals(start + 20 * second, first.until)
            clock = start + 6 * second
            gate.observe(article(ChargeMoveUsedAnnounced, start + 4 * second, "used"))
            val later = requireNotNull(gate.particleAssignment())
            assertEquals(start + 10 * second, later.until)
            clock = later.until
            assertNull(gate.particleAssignment())
        }
    }

    @Test fun `repeated early grades retain initial deadline and all initial cue references`() {
        gate.prepare(cue(AcceptedChargeCaptureCueKind.GET_READY, id = "ready"))
        clock += 4 * second
        gate.prepare(cue(AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS, id = "grade"))
        val first = requireNotNull(gate.particleAssignment())
        assertEquals(listOf("ready", "grade"), first.evidenceReferences)
        clock += second
        assertFalse(gate.prepare(cue(AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS, id = "later")))
        assertEquals(first, gate.particleAssignment())
    }

    @Test fun `new opposite phase retires the previous assignment without inheriting its recipient`() {
        gate.prepare(cue(AcceptedChargeCaptureCueKind.GET_READY))
        clock += second
        gate.prepare(cue(AcceptedChargeCaptureCueKind.ATTACK_INCOMING))
        assertEquals(player, gate.particleAssignment()?.side)
        gate.observe(article(GetReadyWitnessed, start))
        assertEquals(player, gate.particleAssignment()?.side)
    }

    @Test fun `either combatant replacement invalidates a prepared charge even before QTE`() {
        for (side in ActivePokemonSide.entries) {
            clock = start
            gate.beginSession(start)
            gate.prepare(cue(AcceptedChargeCaptureCueKind.GET_READY))
            clock += second
            gate.observe(article(ActivePokemonSpeciesWitnessed(side, "New", appearanceStartedAtNanos = clock)))
            assertNull(gate.particleAssignment())
        }
    }

    @Test fun `lifecycle and a real new coordinate space close measurement`() {
        gate.observeDimensions(672,1493,clock)
        gate.prepare(cue(AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS))
        clock += second
        gate.observeDimensions(816,1808,clock)
        assertNull(gate.particleAssignment())
        clock += second
        gate.prepare(cue(AcceptedChargeCaptureCueKind.ATTACK_INCOMING))
        assertNotNull(gate.particleAssignment())
        gate.observe(article(ScreenIgnoredByUser))
        assertNull(gate.particleAssignment())
    }

    @Test fun `player white core arms at charge impact but own verified fast use stops it`() {
        gate.prepare(cue(AcceptedChargeCaptureCueKind.ATTACK_INCOMING))
        assertFalse(gate.scanPlayerWhiteCore(clock))
        clock += second
        gate.observe(article(ChargeMoveUsedAnnounced))
        val impact = clock
        assertTrue(gate.scanPlayerWhiteCore(clock))
        clock += second
        val use = FastMoveUseObserved("use", player, opponent, evidenceKinds = listOf("HP_DAMAGE_TICK"))
        gate.observe(article(use, impact - 1).copy(sourceId = SourceId("FAST_MOVE_USE_INTERPRETER")))
        assertTrue(gate.scanPlayerWhiteCore(clock))
        gate.observe(article(use.copy(evidenceKinds = listOf("ACTOR_MOTION"))).copy(sourceId = SourceId("FAST_MOVE_USE_INTERPRETER")))
        assertTrue(gate.scanPlayerWhiteCore(clock))
        gate.observe(article(use).copy(sourceId = SourceId("FAST_MOVE_USE_INTERPRETER")))
        assertFalse(gate.scanPlayerWhiteCore(clock))
        assertNotNull("Existing charge measurements remain independent", gate.particleAssignment())
        clock += second
        gate.observe(article(ChargedMoveEnergySpent(opponent, "Jumpluff", "Aerial Ace", 45,
            "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST")).copy(sourceId = SourceId("CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER")))
        assertTrue(gate.scanPlayerWhiteCore(clock))
    }

    @Test fun `native shield decrement and new player appearance close independent low hp attention`() {
        fun shield(count: Int) = gate.observe(article(PlayerShieldCountMeasured(count)).copy(sourceId = SourceId("PLAYER_SHIELDS_WITNESS")))
        shield(2)
        clock += second
        gate.observe(article(ActiveHpBarMeasured(player, 0, 0, 100, 10, .12f)))
        assertTrue(gate.scanPlayerWhiteCore(clock))
        clock += 100_000_000
        shield(2)
        assertTrue(gate.scanPlayerWhiteCore(clock))
        clock += 100_000_000
        shield(1)
        assertFalse(gate.scanPlayerWhiteCore(clock))
        clock += 100_000_000
        gate.observe(article(FastMoveUseObserved("incoming", opponent, player, evidenceKinds = listOf("HP_DAMAGE_TICK"))))
        assertTrue(gate.scanPlayerWhiteCore(clock))
        clock += 100_000_000
        gate.observe(article(ActivePokemonSpeciesWitnessed(player, "New", appearanceStartedAtNanos = clock)))
        assertFalse(gate.scanPlayerWhiteCore(clock))
    }

    @Test fun `orange opens once and a performed player charge closes it until a fresh orange transition`() {
        fun color(live: Int, damage: Int, status: String) = gate.observe(article(CompleteHpBarObserved(
            player, 0, 0, 100, 10, 544, 1136, 100, live, damage, status, null, null, 185f, null
        )).copy(sourceId = SourceId("COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS")))
        color(0, 20, "DAMAGE_COLOR")
        assertTrue(gate.scanPlayerWhiteCore(clock))
        clock += 100_000_000
        gate.observe(article(ChargedMoveEnergySpent(player, "Gourgeist", "Seed Bomb", 45,
            "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST")).copy(sourceId = SourceId("CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER")))
        assertFalse(gate.scanPlayerWhiteCore(clock))
        clock += 100_000_000
        color(0, 20, "SUSTAINED_DAMAGE_COLOR")
        assertFalse(gate.scanPlayerWhiteCore(clock))
        clock += 100_000_000
        color(30, 0, "LIVE_COLOR")
        clock += 100_000_000
        color(0, 15, "DAMAGE_COLOR")
        assertTrue(gate.scanPlayerWhiteCore(clock))
        clock += TerminalVisualCaptureGate.WINDOW_NANOS
        assertFalse(gate.scanPlayerWhiteCore(clock))
    }

    @Test fun `departure opens only the bounded particle window outside a charge`() {
        gate.request(opponent, TerminalVisualTrigger.DEPARTURE, clock, listOf("departure"))
        assertNotNull(gate.captureWindow(opponent))
        val assignment = requireNotNull(gate.particleAssignment())
        assertEquals(opponent, assignment.side)
        assertEquals(listOf("departure"), assignment.evidenceReferences)
        clock += TerminalVisualCaptureGate.WINDOW_NANOS
        assertNull(gate.particleAssignment())
    }

    @Test fun `low living HP can admit a visual count cue without a missing bar or cry`() {
        for (side in ActivePokemonSide.entries) {
            clock = start
            gate.beginSession(start)
            gate.observe(article(ActiveHpBarMeasured(side, 0, 0, 100, 10, .12f)))
            val assignment = requireNotNull(gate.particleAssignment())
            assertEquals(side, assignment.side)
            val startedAt = start + 200_000_000L
            clock = start + 800_000_000L
            val clearedAt = clock
            assertTrue(gate.allowsDepartureBurst(assignment, startedAt, clearedAt))
            clock += 100_000_000L
            gate.observe(article(ActivePokemonSpeciesWitnessed(side, "New", appearanceStartedAtNanos = clock)))
            assertFalse(gate.allowsDepartureBurst(assignment, startedAt, clearedAt))
        }
    }

    @Test fun `charge effects can cue a badge only after release on the receiving side`() {
        gate.prepare(cue(AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS))
        val assignment = requireNotNull(gate.particleAssignment())
        clock = start + second
        assertFalse(gate.allowsDepartureBurst(assignment, start, clock))

        val releaseAt = clock
        gate.observe(article(ChargeMoveUsedAnnounced))
        clock += 700_000_000L
        val clearedAt = clock
        assertFalse(gate.allowsDepartureBurst(assignment, releaseAt - 1, clearedAt))
        assertFalse(gate.allowsDepartureBurst(assignment.copy(side = player), releaseAt, clearedAt))
        assertTrue(gate.allowsDepartureBurst(assignment, releaseAt, clearedAt))
        clock += TerminalVisualCaptureGate.MAX_SOURCE_AGE_NANOS + 1
        assertFalse(gate.allowsDepartureBurst(assignment, releaseAt, clearedAt))
        gate.endSession()
        assertFalse(gate.allowsDepartureBurst(assignment, releaseAt, clock))
    }
}
