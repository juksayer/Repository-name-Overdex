package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.*
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.model.BattleResult
import org.junit.Assert.*
import org.junit.Test

class TeamResourceSnapshotGateTest {
    private val playerBalls = BattleCropContracts.playerPokeBalls.cropName
    private val opponentBalls = BattleCropContracts.opponentPokeBalls.cropName
    private val playerShields = BattleCropContracts.playerShields.cropName
    private val opponentShields = BattleCropContracts.opponentShields.cropName
    private val crops = setOf(playerBalls, opponentBalls, playerShields, opponentShields)
    private val balls = setOf(playerBalls, opponentBalls)
    private var now = 10 * SECOND
    private fun gate() = TeamResourceSnapshotGate(crops, balls, now = { now })
    private fun resolveAll(gate: TeamResourceSnapshotGate, at: Long = now) = crops.forEach { gate.measured(it, at) }

    @Test fun `late entry banner wakes a fresh ball check once and zero cannot complete it`() {
        val gate = gate()
        val source = now
        val banner = article(RawTestimony("Go, Vaporeon!"), source)
            .copy(sourceId = SourceId("ANNOUNCEMENT_WITNESS"))
        now += 13 * SECOND
        gate.observe(banner.copy(sourceId = SourceId("OTHER")))
        assertFalse(gate.isEnabled(opponentBalls))
        gate.observe(banner)
        assertTrue(gate.acceptsFrame(opponentBalls, now))
        assertFalse(gate.acceptsFrame(opponentBalls, source))
        assertFalse(gate.isEnabled(opponentShields))
        gate.observe(article(OpponentBattleResourceCountMeasured(OpponentBattleResource.POKE_BALLS, 0, 3), now))
        assertTrue(gate.isEnabled(opponentBalls))
        now += 4 * SECOND
        gate.observe(banner.copy(monotonicTimeNanos = source + SECOND))
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `unsided entry checks opponent immediately and player only if unresolved or independently triggered`() {
        fun exercise(opponentConfirmed: Boolean) {
            val gate = gate()
            gate.observe(article(MatchStarted, now))
            resolveAll(gate)
            now += SECOND
            gate.observe(article(RawTestimony("Go, Vaporeon!"), now).copy(sourceId = SourceId("ANNOUNCEMENT_WITNESS")))
            assertTrue(gate.isEnabled(opponentBalls))
            assertFalse(gate.isEnabled(playerBalls))
            now += SECOND
            if (opponentConfirmed) gate.observe(article(ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT,
                "Vaporeon", 134), now).copy(sourceId = SourceId("OPPONENT_SPECIES_OVERLAY_PIPELINE")))
            now += 2 * SECOND
            assertEquals(!opponentConfirmed, gate.isEnabled(playerBalls))
            gate.requestDepartureCheck(ActivePokemonSide.PLAYER, now)
            assertTrue(gate.acceptsFrame(playerBalls, now))
        }
        exercise(true)
        exercise(false)
    }

    @Test fun `slow resource decoding admits a confirmation pair and releases on unreadable pixels`() {
        val gate = gate()
        gate.requestSnapshot()
        gate.captured(opponentBalls, now)
        val first = now
        now += SECOND / 4
        gate.captured(opponentBalls, now)
        assertFalse(gate.acceptsFrame(opponentBalls, now))
        gate.finishedRead(opponentBalls, first, false, null)
        assertTrue(gate.acceptsFrame(opponentBalls, now))
        gate.finishedRead(opponentBalls, now, true, now)
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `visual departure keeps a bounded player badge burst even after the live count settles`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        now += SECOND
        val hint = now
        gate.requestVisualDepartureCheck(ActivePokemonSide.PLAYER, hint)
        for (index in 1..12) {
            now += SECOND / 5
            assertTrue(gate.acceptsFrame(playerBalls, now))
            gate.captured(playerBalls, now)
            gate.finishedRead(playerBalls, now, true, now)
            assertFalse(gate.isEnabled(opponentBalls))
            assertFalse(gate.isEnabled(playerShields))
        }
        gate.requestVisualDepartureCheck(ActivePokemonSide.PLAYER, hint)
        assertFalse(gate.isEnabled(playerBalls))
        now = hint + 6 * SECOND
        gate.requestVisualDepartureCheck(ActivePokemonSide.PLAYER, hint)
        assertFalse(gate.isEnabled(playerBalls))
    }

    @Test fun `incoming charge saves the first lower ball pair without a species handoff`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        now += SECOND
        val incomingAt = now
        gate.observe(article(AttackIncoming, incomingAt))
        assertFalse(gate.isEnabled(playerBalls))
        val confirmation = BattleResourceCountConfirmation()
        fun frame(offsetMs: Long, count: Int?): BattleResourceCountConfirmation.Confirmed? {
            now = incomingAt + offsetMs * 1_000_000
            assertTrue(gate.isEnabled(playerBalls))
            assertTrue(gate.acceptsFrame(playerBalls, now))
            gate.captured(playerBalls, now)
            val result = confirmation.observe(article(RawTestimony("test crop"), now), count)
            gate.finishedRead(playerBalls, now, count != null, result?.observed?.monotonicTimeNanos)
            return result
        }
        assertNull(frame(8_000, 2))
        assertEquals(2, frame(8_200, 2)?.count)
        assertNull(frame(8_400, null))
        assertNull(frame(8_600, 1))
        val loss = requireNotNull(frame(8_800, 1))
        assertEquals(1, loss.count)
        assertEquals(incomingAt + 8_600_000_000L, loss.observed.monotonicTimeNanos)
        assertEquals(2, loss.evidence.map { it.monotonicTimeNanos }.distinct().size)
        now = incomingAt + 14 * SECOND
        assertFalse(gate.isEnabled(playerBalls))
    }

    @Test fun `visual return wakes only a prepared incoming charge and reset discards it`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        now += SECOND
        gate.observe(article(GetReadyWitnessed, now))
        now += 5 * SECOND
        gate.onChargeBattlefieldReturn(now)
        assertFalse(gate.isEnabled(playerBalls))

        gate.preparePlayerChargeBadgeReturn(now) // Lower shield prompt, before OCR.
        now += 5 * SECOND
        gate.onChargeBattlefieldReturn(now)
        assertTrue(gate.acceptsFrame(playerBalls, now))

        now += SECOND
        gate.observe(article(ObservationRestartedByUser, now))
        now += 4 * SECOND
        gate.onChargeBattlefieldReturn(now)
        assertFalse(gate.isEnabled(playerBalls))
    }

    @Test fun `living switch with unchanged count does not acquire another loss`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        now += SECOND
        gate.observeSpecies(ActivePokemonSide.PLAYER, "Gourgeist", now)
        now += SECOND
        gate.observeSpecies(ActivePokemonSide.PLAYER, "Camerupt", now)
        val confirmation = BattleResourceCountConfirmation()
        val confirmed = (1..2).mapNotNull {
            now += SECOND / 5
            assertTrue(gate.acceptsFrame(playerBalls, now))
            gate.captured(playerBalls, now)
            confirmation.observe(article(RawTestimony("test crop"), now), 2).also { result ->
                gate.finishedRead(playerBalls, now, true, result?.observed?.monotonicTimeNanos)
            }
        }
        assertEquals(listOf(2), confirmed.map { it.count })
        assertFalse(gate.isEnabled(playerBalls))
    }

    @Test fun `adjacent strip checks share a rate limit and stop at the last ball`() {
        val gate = gate()
        fun counted(n: Int) = gate.observe(article(OpponentBattleResourceCountMeasured(
            OpponentBattleResource.POKE_BALLS, n, 3), now))
        counted(2)
        now += SECOND
        assertNull(gate.opponentBallBaseline(now))
        gate.requestDepartureCheck(ActivePokemonSide.OPPONENT, now)
        assertEquals(2, gate.opponentBallBaseline(now))
        assertNull(gate.opponentBallBaseline(now))
        counted(0)
        now += SECOND
        assertEquals(2, gate.opponentBallBaseline(now))
        counted(1)
        now += SECOND
        assertNull(gate.opponentBallBaseline(now))
    }

    @Test fun `first opponent identity retries its missing baseline after pre-GO window expires`() {
        val gate = gate()
        gate.observeActiveHp(ActivePokemonSide.PLAYER, 1f, now)
        gate.measured(playerBalls, now)
        gate.measured(playerShields, now)
        gate.measured(opponentShields, now)
        now += 4 * SECOND
        assertFalse(gate.isEnabled(opponentBalls))
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Tinkaton", now)
        assertTrue(gate.isEnabled(opponentBalls))
        assertFalse(gate.isEnabled(playerBalls))
        assertFalse(gate.isEnabled(playerShields))
        assertFalse(gate.isEnabled(opponentShields))
        now += 3 * SECOND
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Tinkaton", now)
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `first GO retries an expired missing baseline once and never renews solved crops`() {
        val gate = gate()
        gate.observeActiveHp(ActivePokemonSide.PLAYER, 1f, now)
        gate.measured(playerBalls, now)
        now += 4 * SECOND
        val goAt = now
        gate.observe(article(MatchStarted, goAt))
        assertFalse(gate.isEnabled(playerBalls))
        assertTrue(gate.isEnabled(opponentBalls))
        now += 3 * SECOND
        gate.observe(article(MatchStarted, goAt))
        gate.observe(article(MatchStarted, now))
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `usable candidate gets exactly one three second tail but is not a measurement`() {
        val gate = gate()
        gate.requestSnapshot()
        val firstAt = now
        now += 2 * SECOND
        gate.candidateRead(opponentBalls, firstAt)
        now += SECOND
        assertTrue(gate.isEnabled(opponentBalls))
        assertFalse(gate.isEnabled(playerBalls))
        assertTrue(gate.acceptsFrame(opponentBalls, now))
        repeat(3) {
            gate.candidateRead(opponentBalls, now)
            now += SECOND
        }
        assertFalse(gate.isEnabled(opponentBalls))
        gate.candidateRead(opponentBalls, firstAt)
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `late decoding can use only the remainder of the fixed confirmation tail`() {
        val gate = gate()
        gate.requestSnapshot()
        val sourceAt = now + SECOND
        now += 4 * SECOND
        assertFalse(gate.isEnabled(opponentBalls))
        gate.candidateRead(opponentBalls, sourceAt)
        assertTrue(gate.isEnabled(opponentBalls))
        now += 2 * SECOND
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `old assignment candidate cannot extend newer request and successful count closes tail`() {
        val gate = gate()
        gate.requestSnapshot()
        val oldAt = now
        now += 4 * SECOND
        gate.requestDepartureCheck(ActivePokemonSide.OPPONENT, now)
        val newAt = now
        gate.candidateRead(opponentBalls, oldAt)
        now += 3 * SECOND
        assertFalse(gate.isEnabled(opponentBalls))
        gate.candidateRead(opponentBalls, newAt)
        assertTrue(gate.isEnabled(opponentBalls))
        gate.measured(opponentBalls, newAt)
        assertFalse(gate.isEnabled(opponentBalls))
        gate.candidateRead(opponentBalls, newAt)
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `stop and restart reject old and future candidate feedback`() {
        val gate = gate()
        gate.requestSnapshot()
        val oldAt = now
        gate.stop()
        gate.candidateRead(opponentBalls, oldAt)
        assertFalse(gate.isEnabled(opponentBalls))
        now += SECOND
        gate.observe(article(ObservationRestartedByUser, now))
        gate.observe(article(MatchStarted, now))
        gate.candidateRead(opponentBalls, oldAt)
        gate.candidateRead(opponentBalls, now + SECOND)
        now += 3 * SECOND
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `saved images do not complete assignments but usable readings do independently`() {
        val gate = gate()
        gate.requestSnapshot()
        repeat(4) { gate.captured(playerBalls) }
        assertTrue(gate.isEnabled(playerBalls))
        gate.measured(playerBalls, now)
        assertFalse(gate.isEnabled(playerBalls))
        assertTrue(gate.isEnabled(opponentBalls))
        gate.measured(opponentBalls, now)
        gate.measured(playerShields, now)
        assertTrue(gate.isEnabled(opponentShields))
        gate.measured(opponentShields, now)
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `unreadable assignment expires even when no sample was preserved`() {
        val gate = gate()
        gate.requestSnapshot()
        now += 3 * SECOND
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `initial battle resources are read once and all accepted count payloads finish their own crop`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        gate.observe(article(PlayerPokeBallCountMeasured(3), now))
        gate.observe(article(PlayerShieldCountMeasured(2), now))
        gate.observe(article(OpponentBattleResourceCountMeasured(OpponentBattleResource.POKE_BALLS, 3, 3), now))
        assertFalse(gate.isEnabled(playerBalls))
        assertFalse(gate.isEnabled(playerShields))
        assertFalse(gate.isEnabled(opponentBalls))
        assertTrue(gate.isEnabled(opponentShields))
        gate.observe(article(OpponentBattleResourceCountMeasured(OpponentBattleResource.SHIELDS, 2, 2), now))
        now += SECOND
        gate.observe(article(MatchStarted, 10 * SECOND))
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `charge and QTE cues wake shields without waking balls`() {
        for (cue in listOf(GetReadyWitnessed, AttackIncoming, ChargeMoveUsedAnnounced)) {
            val gate = gate()
            gate.observe(article(MatchStarted, now))
            resolveAll(gate)
            now += SECOND
            gate.observe(article(cue, now))
            assertEquals(cue != GetReadyWitnessed, gate.isEnabled(playerShields))
            assertEquals(cue != AttackIncoming, gate.isEnabled(opponentShields))
            assertFalse(gate.isEnabled(playerBalls))
            assertFalse(gate.isEnabled(opponentBalls))
            now += 3 * SECOND
            assertTrue(crops.none(gate::isEnabled))
        }
    }

    @Test fun `two late named Rock Tombs request the opponent shield at receipt without waiting for generic banners`() {
        val gate = gate()
        val shot = ChargedMoveEnergySpent(ActivePokemonSide.PLAYER, "Camerupt", "Rock Tomb", 50,
            "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST")
        val ms = 1_000_000L
        now = 107_865 * ms
        gate.measured(opponentShields, now)
        for ((source, namedReceipt, genericReceipt) in listOf(
            Triple(109_411L, 119_743L, 121_956L),
            Triple(135_969L, 140_624L, 140_785L),
        )) {
            now = namedReceipt * ms
            gate.observe(article(shot, source * ms))
            assertTrue(gate.acceptsFrame(opponentShields, now))
            assertFalse(gate.acceptsFrame(opponentShields, source * ms))
            assertTrue((crops - opponentShields).none(gate::isEnabled))
            now = genericReceipt * ms
            gate.observe(article(ChargeMoveUsedAnnounced, source * ms))
            assertTrue((crops - opponentShields).none(gate::isEnabled))
            now = namedReceipt * ms + 3 * SECOND
            assertEquals(now < source * ms + 9 * SECOND, gate.isEnabled(opponentShields))
            now = maxOf(now, source * ms + 9 * SECOND)
            assertTrue(crops.none(gate::isEnabled))
        }
    }

    @Test fun `a late named move preserves the defender of the next charge and corrects an unsided cue`() {
        val gate = gate()
        val first = now
        val moonblast = ChargedMoveEnergySpent(ActivePokemonSide.OPPONENT, "Altaria", "Moonblast", 60,
            "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST")
        now += SECOND
        gate.observe(article(GetReadyWitnessed, now))
        gate.measured(opponentShields, now)
        now += SECOND
        gate.observe(article(moonblast, first))
        assertTrue(gate.isEnabled(playerShields))
        gate.measured(playerShields, now)
        gate.observe(article(ChargeMoveUsedAnnounced, first))
        assertTrue(crops.none(gate::isEnabled))
        now += SECOND
        gate.observe(article(ChargeMoveUsedAnnounced, now))
        assertTrue(gate.isEnabled(opponentShields))
        assertFalse(gate.isEnabled(playerShields))
        gate.observe(article(moonblast, now))
        assertTrue(gate.isEnabled(playerShields))
    }

    @Test fun `red HP and nonterminal damage never wake count readers`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        repeat(20) {
            now += SECOND
            gate.observeActiveHp(ActivePokemonSide.OPPONENT, .08f, now)
            gate.observeDamageTick(ActivePokemonSide.OPPONENT, .04f, now)
            assertTrue(crops.none(gate::isEnabled))
        }
    }

    @Test fun `first zero wakes only that ball badge and repeated zero cannot keep polling`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        now += SECOND
        gate.observeActiveHp(ActivePokemonSide.OPPONENT, 0f, now)
        assertTrue(gate.isEnabled(opponentBalls))
        assertFalse(gate.isEnabled(playerBalls))
        assertFalse(gate.isEnabled(opponentShields))
        gate.measured(opponentBalls, now)
        repeat(10) {
            now += SECOND
            gate.observeActiveHp(ActivePokemonSide.OPPONENT, 0f, now)
            assertFalse(gate.isEnabled(opponentBalls))
        }
    }

    @Test fun `delayed zero opens one current frame assignment without repeated zero polling`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        val delayedZeroAt = now + SECOND / 2
        now += 4 * SECOND
        gate.observeActiveHp(ActivePokemonSide.OPPONENT, 0f, delayedZeroAt)
        assertTrue(gate.isEnabled(opponentBalls))
        assertFalse(gate.acceptsFrame(opponentBalls, now - 1))
        val receivedAt = now
        now += SECOND
        gate.observeActiveHp(ActivePokemonSide.OPPONENT, 0f, now)
        assertTrue(gate.isEnabled(opponentBalls))
        assertFalse(gate.isEnabled(playerBalls))
        assertFalse(gate.isEnabled(opponentShields))
        now = receivedAt + 3 * SECOND
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `new species wakes only its resources while confirmations remain asleep`() {
        val gate = gate()
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", now)
        resolveAll(gate)
        now += SECOND
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "golbat", now)
        assertTrue(crops.none(gate::isEnabled))
        now += SECOND
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Camerupt", now)
        assertTrue(gate.isEnabled(opponentBalls))
        assertTrue(gate.isEnabled(opponentShields))
        assertFalse(gate.isEnabled(playerBalls))
        assertFalse(gate.isEnabled(playerShields))
    }

    @Test fun `unanswered opponent count retries on a later native badge exactly once`() {
        val gate = gate()
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Machamp", now)
        resolveAll(gate)
        now += SECOND
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Politoed", now)
        val switchAt = now
        now += 7 * SECOND
        fun badge(source: String, at: Long) = article(
            ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, "Politoed", 186), at
        ).copy(sourceId = SourceId(source))
        gate.observe(badge("OPPONENT_SPECIES_OVERLAY_PIPELINE", switchAt + SECOND))
        gate.observe(badge("ENTRY_ANNOUNCEMENT_SPECIES_WITNESS", now))
        assertFalse(gate.isEnabled(opponentBalls))
        now += SECOND
        gate.observe(badge("OPPONENT_SPECIES_OVERLAY_PIPELINE", now))
        assertTrue(gate.acceptsFrame(opponentBalls, now))
        assertFalse(gate.acceptsFrame(opponentBalls, now - 1))
        assertTrue((crops - opponentBalls).none(gate::isEnabled))
        now += 4 * SECOND
        gate.observe(badge("OPPONENT_SPECIES_OVERLAY_PIPELINE", now))
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `a native shield reading can retry an unanswered count but never a completed count`() {
        val gate = gate()
        gate.requestDepartureCheck(ActivePokemonSide.OPPONENT, now)
        now += 4 * SECOND
        fun shields() = article(OpponentBattleResourceCountMeasured(OpponentBattleResource.SHIELDS, 0, 2), now)
            .copy(sourceId = SourceId("OPPONENT_SHIELDS_WITNESS"))
        gate.observe(shields())
        assertTrue(gate.acceptsFrame(opponentBalls, now))
        gate.measured(opponentBalls, now)
        now += 4 * SECOND
        gate.observe(shields())
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `faint refreshes affected shields but its already accepted ball count stays complete`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        now += SECOND
        gate.observe(article(PlayerPokeBallCountMeasured(2), now))
        gate.observe(article(ActivePokemonFaintedWitnessed(ActivePokemonSide.PLAYER, "Gourgeist"), now))
        assertFalse(gate.isEnabled(playerBalls))
        assertTrue(gate.isEnabled(playerShields))
        assertFalse(gate.isEnabled(opponentShields))
    }

    @Test fun `source late equal and future requests cannot reopen a completed assignment`() {
        val gate = gate()
        gate.requestSnapshot()
        now += SECOND
        resolveAll(gate)
        gate.requestSnapshot(observedAt = now)
        gate.requestSnapshot(observedAt = now - SECOND)
        gate.requestSnapshot(observedAt = now + SECOND)
        assertTrue(crops.none(gate::isEnabled))
        now += SECOND
        gate.requestSnapshot(observedAt = now)
        assertTrue(crops.all(gate::isEnabled))
        assertFalse(gate.acceptsFrame(playerBalls, now - 1))
        assertTrue(gate.acceptsFrame(playerBalls, now))
    }

    @Test fun `old measurement cannot finish newer assignment or revive its deadline`() {
        val gate = gate()
        gate.requestSnapshot()
        now += SECOND
        gate.requestSnapshot()
        gate.measured(playerBalls, now - 1)
        assertTrue(gate.isEnabled(playerBalls))
        now += 3 * SECOND
        assertFalse(gate.isEnabled(playerBalls))
        gate.requestSnapshot(observedAt = 11 * SECOND)
        assertFalse(gate.isEnabled(playerBalls))
    }

    @Test fun `delayed changed identity acquires resources once and repeated same name does not extend window`() {
        val gate = gate()
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", now)
        resolveAll(gate)
        val delayedEntryAt = now + SECOND
        now += 5 * SECOND
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Camerupt", delayedEntryAt)
        val receivedAt = now
        assertFalse(gate.acceptsFrame(opponentBalls, now - 1))
        now += SECOND
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Camerupt", now)
        assertTrue(gate.isEnabled(opponentBalls))
        assertTrue(gate.isEnabled(opponentShields))
        assertFalse(gate.isEnabled(playerBalls))
        assertFalse(gate.isEnabled(playerShields))
        now = receivedAt + 3 * SECOND
        assertTrue(crops.none(gate::isEnabled))
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Camerupt", now)
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `departure scheduler hint checks only affected balls and never asserts a faint`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        now += SECOND
        gate.requestDepartureCheck(ActivePokemonSide.OPPONENT, now)
        assertTrue(gate.isEnabled(opponentBalls))
        assertFalse(gate.isEnabled(playerBalls))
        assertFalse(gate.isEnabled(opponentShields))
        assertFalse(gate.isEnabled(playerShields))
        now += 3 * SECOND
        assertFalse(gate.isEnabled(opponentBalls))
        gate.requestDepartureCheck(ActivePokemonSide.OPPONENT, now - 3 * SECOND)
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `late old species and HP cannot rearm departed member resources`() {
        val gate = gate()
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", now)
        resolveAll(gate)
        now += SECOND
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Camerupt", now)
        resolveAll(gate)
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", now)
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", now - SECOND)
        gate.observeActiveHp(ActivePokemonSide.OPPONENT, 0f, now - 1)
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `late lifecycle reports use their trigger clock rather than delivery clock`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        val oldTrigger = now
        now += SECOND
        gate.observe(article(SpeciesCheckMeasured(ActivePokemonSide.OPPONENT, 1, "OPENED", "SWITCH",
            oldTrigger, SECOND, SECOND), now))
        assertTrue(crops.none(gate::isEnabled))
        now += SECOND
        gate.observe(article(SpeciesCheckMeasured(ActivePokemonSide.OPPONENT, 2, "OPENED", "SWITCH",
            now, 0, SECOND), now))
        assertTrue(gate.isEnabled(opponentBalls))
        assertFalse(gate.isEnabled(playerBalls))
    }

    @Test fun `delayed initial GO acquires a current baseline once without changing its source time`() {
        val gate = gate()
        val cue = article(MatchStarted, now - 5 * SECOND)
        gate.observe(cue)
        assertTrue(crops.all(gate::isEnabled))
        assertEquals(now - 5 * SECOND, cue.monotonicTimeNanos!!)
        assertFalse(gate.acceptsFrame(playerBalls, now - 1))
        resolveAll(gate)
        gate.observeActiveHp(ActivePokemonSide.PLAYER, 1f, now)
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `accepted incoming cue wakes only defender before typed delivery and impact independently rearms it`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)

        val captured = now + SECOND
        now = captured + 4_411_000_000L // Dec 5: OCR had finished well before typed receipt.
        val accepted = AcceptedChargeCaptureCue(AcceptedChargeCaptureCueKind.ATTACK_INCOMING, "cue", captured, now, 0L)
        gate.acceptChargePreparation(accepted)
        assertTrue(gate.acceptsFrame(playerShields, now))
        assertFalse(gate.acceptsFrame(playerShields, now - 1))
        assertFalse(gate.isEnabled(opponentShields))
        assertFalse(gate.isEnabled(playerBalls))
        assertFalse(gate.isEnabled(opponentBalls))

        // A pre-choice reading may close the first window. The duplicate typed
        // warning must not create a second one; the independent impact still can.
        now += 200_000_000L
        gate.measured(playerShields, now)
        gate.observe(article(AttackIncoming, captured))
        assertFalse(gate.isEnabled(playerShields))
        now += SECOND
        gate.observe(article(AttackIncoming, now))
        assertFalse("A later source frame of the same choice does not rearm", gate.isEnabled(playerShields))
        now = captured + 8 * SECOND
        gate.observe(article(ChargeMoveUsedAnnounced, now))
        assertTrue(gate.isEnabled(playerShields))
        assertFalse(gate.isEnabled(opponentShields))
        now += SECOND
        gate.observeMatchEnded(now)
        gate.acceptChargePreparation(accepted.copy(capturedAtNanos = now, recognizedAtNanos = now))
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `accepted Get Ready schedules an opponent shield crop but a grade schedules none`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        resolveAll(gate)
        now += SECOND
        val ready = AcceptedChargeCaptureCue(AcceptedChargeCaptureCueKind.GET_READY, "cue", now, now, 0L)
        gate.acceptChargePreparation(ready.copy(kind = AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS))
        assertTrue(crops.none(gate::isEnabled))
        gate.acceptChargePreparation(ready)
        assertTrue(gate.isEnabled(opponentShields))
        assertFalse(gate.isEnabled(playerShields))
        assertFalse(gate.isEnabled(opponentBalls))
    }

    @Test fun `recorded long and near deadline charge delays receive full windows for fresh confirmation frames`() {
        for (lag in listOf(5_301_000_000L, 6 * SECOND, 10 * SECOND, 2_429_000_000L, 2_926_000_000L)) {
            now = 10 * SECOND
            val gate = gate()
            gate.observe(article(MatchStarted, now))
            resolveAll(gate)
            val cueAt = now + SECOND
            now = cueAt + lag
            val receivedAt = now
            gate.observe(article(AttackIncoming, cueAt))
            assertTrue("lag=$lag", gate.isEnabled(playerShields))
            assertFalse(gate.isEnabled(opponentBalls))
            assertFalse(gate.acceptsFrame(playerShields, receivedAt - 1))
            assertTrue(gate.acceptsFrame(playerShields, receivedAt))
            now += 200_000_000L
            assertTrue(gate.acceptsFrame(playerShields, now))
            // A confirmation first citing an old queued candidate cannot close
            // the new assignment. Its next unchanged fresh count can do so.
            gate.measured(playerShields, receivedAt - 1)
            assertTrue(gate.isEnabled(playerShields))
            gate.measured(playerShields, now)
            assertFalse(gate.isEnabled(playerShields))
            now = receivedAt + 3 * SECOND - 1
            gate.observe(article(AttackIncoming, cueAt))
            assertFalse(gate.isEnabled(opponentShields))
            // Preparation that finished before the source-time return window
            // still owes one shield-only follow-up; a later first read is enough.
            val returnDue = cueAt + 7 * SECOND
            assertEquals(lag < 7 * SECOND && now >= returnDue, gate.isEnabled(playerShields))
            now = cueAt + 16 * SECOND
            assertFalse(gate.isEnabled(playerShields))
            gate.observe(article(AttackIncoming, cueAt))
            assertTrue(crops.none(gate::isEnabled))
        }
    }

    @Test fun `later successful count covers delayed cue and superseded species cannot reverse acquisition order`() {
        val gate = gate()
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", now)
        resolveAll(gate)
        val earlierCue = now + SECOND
        now += 2 * SECOND
        gate.measured(opponentBalls, now)
        gate.measured(opponentShields, now)
        now += 10 * SECOND
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Camerupt", earlierCue)
        assertTrue(crops.none(gate::isEnabled))
        val newerCue = now
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Gourgeist", newerCue)
        assertTrue(gate.isEnabled(opponentBalls))
        val receivedAt = now
        now += SECOND
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", earlierCue - 1)
        gate.measured(opponentBalls, receivedAt - 1)
        assertTrue(gate.isEnabled(opponentBalls))
        now = receivedAt + 3 * SECOND
        assertTrue(crops.none(gate::isEnabled))
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", earlierCue)
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `later same name OCR does not replace counting or invalidate a delayed departure check`() {
        for (hint in listOf("DEPARTURE", "FAINT", "SWITCH")) {
            now = 10 * SECOND
            val gate = gate()
            gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", now)
            resolveAll(gate)
            val cueAt = now + SECOND
            now += 2 * SECOND
            gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", now)
            now += 10 * SECOND
            when (hint) {
                "DEPARTURE" -> gate.requestDepartureCheck(ActivePokemonSide.OPPONENT, cueAt)
                "FAINT" -> gate.observe(article(ActivePokemonFaintedWitnessed(ActivePokemonSide.OPPONENT), cueAt))
                else -> gate.observe(article(SpeciesCheckMeasured(ActivePokemonSide.OPPONENT, 1, "OPENED", "SWITCH",
                    cueAt, 0, SECOND), now))
            }
            assertTrue("hint=$hint", gate.isEnabled(opponentBalls))
            assertFalse(gate.isEnabled(playerBalls))
            assertFalse(gate.acceptsFrame(opponentBalls, now - 1))
        }
    }

    @Test fun `newer appearance request supersedes old side hints even after its window expires`() {
        val gate = gate()
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Golbat", now)
        resolveAll(gate)
        val oldHint = now + SECOND
        val newerAppearance = now + 2 * SECOND
        now += 10 * SECOND
        gate.observeSpecies(ActivePokemonSide.OPPONENT, "Camerupt", newerAppearance)
        now += 3 * SECOND
        gate.requestDepartureCheck(ActivePokemonSide.OPPONENT, oldHint)
        gate.observe(article(ActivePokemonFaintedWitnessed(ActivePokemonSide.OPPONENT), oldHint))
        gate.observe(article(SpeciesCheckMeasured(ActivePokemonSide.OPPONENT, 1, "OPENED", "SWITCH",
            oldHint, 0, SECOND), now))
        assertTrue(crops.none(gate::isEnabled))
    }

    @Test fun `old stop result and repeated restart cannot cancel or rewind the new attempt`() {
        val gate = gate()
        gate.observe(article(MatchStarted, now))
        now += 10 * SECOND
        val restartedAt = now
        gate.observe(article(ObservationRestartedByUser, restartedAt))
        gate.observe(article(MatchStarted, restartedAt))
        now += SECOND
        gate.measured(playerBalls, now)
        gate.observe(article(ObservationSessionStoppedByUser, restartedAt - 1))
        gate.observe(article(MatchEnded(BattleResult.LOSS), restartedAt - 1))
        gate.observe(article(ObservationRestartedByUser, restartedAt))
        gate.observe(article(ObservationRestartedByUser, restartedAt - 1))
        gate.observe(article(ObservationRestartedByUser, now + SECOND))
        assertFalse(gate.isEnabled(playerBalls))
        assertTrue(gate.isEnabled(opponentBalls))
        assertFalse(gate.acceptsFrame(opponentBalls, restartedAt - 1))
        gate.observe(article(MatchEnded(BattleResult.WIN), now))
        gate.observe(article(ObservationRestartedByUser, restartedAt + 1))
        gate.requestSnapshot()
        assertTrue(crops.none(gate::isEnabled))
        now += SECOND
        gate.observe(article(ObservationRestartedByUser, now))
        gate.observe(article(MatchStarted, now))
        assertTrue(crops.all(gate::isEnabled))
    }

    @Test fun `result and stop reject every later wake until explicit restart`() {
        for (stop in listOf(false, true)) {
            val gate = gate()
            gate.requestSnapshot()
            if (stop) gate.stop() else gate.observe(article(MatchEnded(BattleResult.WIN), now))
            now += SECOND
            gate.observeSpecies(ActivePokemonSide.OPPONENT, "Late", now)
            gate.observeActiveHp(ActivePokemonSide.OPPONENT, 0f, now)
            gate.requestResourceWatch()
            gate.requestFaintWatch()
            assertTrue(crops.none(gate::isEnabled))
            gate.observe(article(ObservationRestartedByUser, now))
            gate.observe(article(MatchStarted, now - SECOND))
            assertTrue(crops.none(gate::isEnabled))
            now += SECOND
            gate.observe(article(MatchStarted, now))
            assertTrue(crops.all(gate::isEnabled))
        }
    }

    private fun article(payload: TestimonyPayload, at: Long) = RealityArticle(
        ArticleId(java.util.UUID.randomUUID().toString()), 0, 0, SourceId("TEST"), payload, monotonicTimeNanos = at)
    private companion object { const val SECOND = 1_000_000_000L }
}
