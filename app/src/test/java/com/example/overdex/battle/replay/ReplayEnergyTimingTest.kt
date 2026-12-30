package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.model.PokemonType
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReplayEnergyTimingTest {
    private fun event(id: String, seconds: Double, payload: ArchivedTestimonyPayload, predecessors: List<String> = emptyList()) = ArchivedRealityArticle(
        id, "match", (seconds * 1000).toLong(), (seconds * 1000).toLong(), "TEST", payload,
        predecessors, 1f, null, emptyList(), (seconds * 1e9).toLong())
    private fun use(id: String, at: Double) = event(id, at, ArchivedFastMoveUseObserved(id, "OPPONENT", "PLAYER", "appearance", "Sealeo", listOf("HP_DAMAGE_TICK"), "TEST"))
    private fun energy(id: String, at: Double, use: String) = event(id, at, ArchivedFastMoveEnergyDerived("OPPONENT", "Powder Snow", 1, 8, 8, "OBSERVED_USE"), listOf(use))
    private fun witness(id: String, at: Double) = ReplayFastMoveWitness("OPPONENT", (at * 1e9).toLong(), "Powder Snow", PokemonType.ICE,
        1_000_000_000, 0, 20_000_000_000, setOf("HP_DAMAGE_TICK"), setOf(id), setOf((at * 1e9).toLong()))

    @Test fun `one receipt per witnessed use and no residual after a forty energy spend`() {
        val identity = event("id", 1.0, ArchivedFastMoveIdentified("PLAYER", "Annihilape",
            "Low Kick", 1_000_000_000, null, 0, "TEST"))
        val rows = mutableListOf(identity)
        for (i in 1..18) {
            val at = if (i <= 5) i.toDouble() else i + 10.0
            val id = "kick-$i"
            rows += event(id, at, ArchivedFastMoveUseObserved(id, "PLAYER", "OPPONENT", "lead",
                "Annihilape", listOf("HP_DAMAGE_TICK"), "TEST"))
            val gain = event("gain-$i", at, ArchivedFastMoveEnergyDerived("PLAYER", "Low Kick", 1, 8, 8,
                com.example.overdex.battle.inference.CANONICAL_USE_ENERGY), listOf(id, "id"))
                .copy(sourceId = "FAST_MOVE_ENERGY_INTERPRETER")
            rows += gain
            rows += gain.copy(articleId = "duplicate-$i")
            rows += gain.copy(articleId = "cross-side-$i", payload =
                (gain.payload as ArchivedFastMoveEnergyDerived).copy(side = "OPPONENT"))
        }
        rows += event("spend", 15.0, ArchivedChargedMoveEnergySpent("PLAYER", "Annihilape", "Rage Fist", 40, "TEST"))
        val track = ReplayEnergyTrack(rows, { _, _ -> ReplayCombatant("Annihilape", 979, 0) }, emptyList())
        fun balance(seconds: Long) = track.stateAt("PLAYER", "Annihilape", seconds * 1_000_000_000)?.recordedEnergy
        assertEquals(32, balance(4))
        assertEquals(40, balance(5))
        assertEquals(40, balance(14))
        assertEquals(0, balance(15))
        assertEquals(32, balance(19))
        assertEquals(40, balance(20))
        assertEquals(100, balance(28))
        assertNull(track.supportedStateAt("OPPONENT", "Annihilape", Long.MAX_VALUE))
    }

    @Test fun `Moondrop Moonblast with missing fast move identity shows a bounded remainder`() {
        val folder = System.getenv("OVERDEX_REPLAY_ENERGY_RECORDINGS")
        assumeTrue("Set OVERDEX_REPLAY_ENERGY_RECORDINGS to the original match backups", !folder.isNullOrBlank())
        val file = File(folder, "2026-11-19_19-51-11_60de85bb-24d4-468c-910a-814a3105f26e.odxmatch.zip")
        val archive = ZipFile(file).use { zip ->
            zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use {
                MatchArchiveSerializer.deserialize(it.readText())
            }
        }
        val charge = archive.articles.single {
            val spend = it.payload as? ArchivedChargedMoveEnergySpent
            spend?.speciesName == "Cresselia" && spend.side == "PLAYER" && spend.moveName == "Moonblast"
        }
        val cost = (charge.payload as ArchivedChargedMoveEnergySpent).energyCost
        val replay = MatchReplayModel(archive)
        val scene = replay.sceneAt(requireNotNull(charge.monotonicTimeNanos))
        assertEquals("Cresselia", scene.player?.speciesName)
        assertEquals(ReplayEnergyState(0, 0, cost, 100 - cost), scene.playerEnergy)
        println("Moonblast cost $cost; Replay estimated remainder ${scene.playerEnergy?.balanceLabel}")
    }

    @Test fun `a supported hit with trusted reference gain earns energy without a saved derivation`() {
        val records = listOf(use("hit", 3.0))
        val hit = witness("hit", 3.0).copy(supportedReferenceGain = 8)
        val predicted = hit.copy(observedAtNanos = 4_000_000_000L, articleIds = emptySet(),
            evidenceKinds = setOf(ReplayFastMoveRhythm.INFERRED))
        val cycles = ReplayFastMoveSchedule.build(listOf(hit, predicted))
        val track = ReplayEnergyTrack(records, { _, _ -> ReplayCombatant("Sealeo", 364, 0) }, cycles)
        assertEquals(0, track.stateAt("OPPONENT", "Sealeo", 2_999_999_999L)?.recordedEnergy)
        assertEquals(ReplayEnergyState(8, 8, 0), track.stateAt("OPPONENT", "Sealeo", 4_100_000_000L))
    }

    @Test fun `an underfunded witnessed charge narrows an incomplete balance without creating energy`() {
        val charge = event("charge", 6.0, ArchivedChargedMoveEnergySpent("OPPONENT", "Sealeo", "Test Charge", 45, "TEST"))
        val first = witness("first", 3.0).copy(supportedReferenceGain = 8)
        val second = witness("second", 8.0).copy(supportedReferenceGain = 8)
        val track = ReplayEnergyTrack(listOf(charge), { _, _ -> ReplayCombatant("Sealeo", 364, 0) },
            ReplayFastMoveSchedule.build(listOf(first, second)))
        assertEquals(ReplayEnergyState(0, 8, 45, 55), track.stateAt("OPPONENT", "Sealeo", 6_100_000_000L))
        assertEquals(ReplayEnergyState(8, 16, 45, 63), track.stateAt("OPPONENT", "Sealeo", 8_100_000_000L))
        assertEquals(ReplayEnergyState(8, 8, 0), track.stateAt("OPPONENT", "Sealeo", 3_100_000_000L))
    }

    @Test fun `merged and excluded attacks cannot add extra energy while replay is idle`() {
        val records = listOf(use("one", 10.0), energy("energy1", 10.0, "one"),
            use("jitter", 10.2), energy("energy2", 10.2, "jitter"),
            use("two", 10.9), energy("energy3", 10.9, "two"),
            use("excluded", 15.0), energy("energy4", 15.0, "excluded"))
        val before = records.toList()
        val cycles = ReplayFastMoveSchedule.build(listOf(witness("one", 10.0), witness("jitter", 10.2), witness("two", 10.9)))
        assertEquals(2, cycles.size)
        val track = ReplayEnergyTrack(records, { _, _ -> ReplayCombatant("Sealeo", 364, 0) }, cycles)
        fun at(s: Double) = track.stateAt("OPPONENT", "Sealeo", (s * 1e9).toLong())?.recordedEnergy
        assertEquals(0, at(9.9))
        assertEquals(8, at(10.0))
        assertEquals(8, at(10.9)) // The next hit was regularized to 11.0, not its early witness.
        assertEquals(16, at(11.0))
        assertEquals(16, at(18.0)) // Excluded hit does not secretly generate energy.
        assertEquals(8, at(10.5)) // Backward scrub rebuilds the same balance.
        assertEquals(before, records)
    }

    @Test fun `first witnessed hit cannot credit energy before one full reference cycle`() {
        val records = listOf(use("early", .1), energy("gain", .1, "early"))
        val cycles = ReplayFastMoveSchedule.build(listOf(witness("early", .1)))
        val track = ReplayEnergyTrack(records, { _, _ -> ReplayCombatant("Sealeo", 364, 0) }, cycles)
        assertEquals(0, track.stateAt("OPPONENT", "Sealeo", 999_000_000)?.recordedEnergy)
        assertEquals(8, track.stateAt("OPPONENT", "Sealeo", 1_000_000_000)?.recordedEnergy)
    }

    @Test fun `later matching derivation replaces wrong move gain without double credit`() {
        val wrong = event("wrong", 3.0, ArchivedFastMoveEnergyDerived("OPPONENT", "Other move", 1, 20, 20, "OLD_GUESS"), listOf("hit"))
        val corrected = energy("corrected", 4.0, "hit")
        val records = listOf(use("hit", 3.0), wrong, corrected)
        val cycles = ReplayFastMoveSchedule.build(listOf(witness("hit", 3.0)))
        val track = ReplayEnergyTrack(records, { _, _ -> ReplayCombatant("Sealeo", 364, 0) }, cycles)
        assertEquals(8, track.stateAt("OPPONENT", "Sealeo", 3_000_000_000)?.recordedEnergy)
        assertEquals(8, track.stateAt("OPPONENT", "Sealeo", 5_000_000_000)?.generated)
        val unresolved = ReplayEnergyTrack(records.dropLast(1), { _, _ -> ReplayCombatant("Sealeo", 364, 0) }, cycles)
        assertNull(unresolved.stateAt("OPPONENT", "Sealeo", 3_000_000_000))
        assertEquals(20, (wrong.payload as ArchivedFastMoveEnergyDerived).energyPerUse)
    }

    @Test fun `unknown duration cannot show exact energy and faint restores zero`() {
        val records = listOf(use("hit", 3.0), energy("gain", 3.0, "hit"),
            event("faint", 5.0, ArchivedActivePokemonFaintedWitnessed("OPPONENT", "Sealeo", 364, "BALLS")))
        val cycles = ReplayFastMoveSchedule.build(listOf(witness("hit", 3.0).copy(durationNanos = null)))
        val track = ReplayEnergyTrack(records, { _, _ -> ReplayCombatant("Sealeo", 364, 0) }, cycles)
        assertNull(track.stateAt("OPPONENT", "Sealeo", 4_000_000_000))
        assertEquals(0, track.stateAt("OPPONENT", "Sealeo", 5_000_000_000)?.recordedEnergy)
        assertNull(track.stateAt("OPPONENT", "Sealeo", 4_000_000_000))
    }

    @Test fun `over-cap gain is discarded and is not restored when spending`() {
        val hits = (1..5).map { witness("hit-$it", it.toDouble()).copy(supportedReferenceGain = 19) } +
            listOf(witness("cap", 6.0), witness("overflow", 7.0), witness("after-spend", 9.0))
                .map { it.copy(supportedReferenceGain = 20) }
        val spend = event("charge", 8.0, ArchivedChargedMoveEnergySpent("OPPONENT", "Sealeo", "Test Charge", 35, "TEST"))
        val track = ReplayEnergyTrack(listOf(spend), { _, _ -> ReplayCombatant("Sealeo", 364, 0) }, ReplayFastMoveSchedule.build(hits))
        fun at(s: Int) = track.stateAt("OPPONENT", "Sealeo", s * 1_000_000_000L)
        assertEquals(ReplayEnergyState(95, 95, 0), at(5))
        assertEquals(ReplayEnergyState(100, 100, 0), at(6))
        assertEquals(ReplayEnergyState(100, 100, 0), at(7))
        assertEquals(ReplayEnergyState(65, 100, 35), at(8))
        assertEquals(ReplayEnergyState(85, 120, 35), at(9))
    }

    @Test fun `legacy aggregates remain testimony but cannot supply an unbounded balance`() {
        val record = event("aggregate", 1.0, ArchivedFastMoveEnergyDerived("OPPONENT", "Powder Snow", 20, 8, 160, "LEGACY"))
        val track = ReplayEnergyTrack(listOf(record), { _, _ -> ReplayCombatant("Sealeo", 364, 0) }, emptyList())
        assertEquals(0, track.stateAt("OPPONENT", "Sealeo", 999_000_000)?.recordedEnergy)
        assertNull(track.stateAt("OPPONENT", "Sealeo", 1_000_000_000))
        assertEquals(160, (record.payload as ArchivedFastMoveEnergyDerived).totalEnergyGenerated)
    }

    @Test fun `charge and decision time cannot provide extra generation capacity`() {
        val records = listOf(use("before", 1.0), energy("before-gain", 1.0, "before"),
            use("excluded", 5.0), energy("excluded-gain", 5.0, "excluded"),
            use("after", 10.1), energy("after-gain", 10.1, "after"))
        val cycles = ReplayFastMoveSchedule.build(listOf(
            witness("before", 1.0).copy(windowEndNanos = 2_000_000_000),
            witness("after", 10.1).copy(windowStartNanos = 10_000_000_000)))
        val track = ReplayEnergyTrack(records, { _, _ -> ReplayCombatant("Sealeo", 364, 0) }, cycles)
        assertEquals(8, track.stateAt("OPPONENT", "Sealeo", 10_999_000_000)?.recordedEnergy)
        assertEquals(16, track.stateAt("OPPONENT", "Sealeo", 11_000_000_000)?.recordedEnergy)
    }

}
