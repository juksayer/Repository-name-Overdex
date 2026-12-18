package com.example.overdex.battle.inference

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.FastMoveEnergyDerived
import com.example.overdex.battle.custody.FastMoveIdentified
import com.example.overdex.battle.custody.FastMoveSoundCandidate
import com.example.overdex.battle.custody.FastMoveSoundMeasured
import com.example.overdex.battle.custody.FastMoveUseObserved
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.custody.SpeciesCheckMeasured
import com.example.overdex.battle.custody.TestimonyPayload
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.data.PokemonKnowledge
import com.example.overdex.model.GameMasterMove
import com.example.overdex.model.Move
import com.example.overdex.model.Pokemon
import com.example.overdex.model.PokemonType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastMoveEnergyInferenceTest {
    @Test fun `delayed bare Raichu hits get energy from their resolved appearance only`() = runBlocking {
        val spark = Move("Spark", PokemonType.ELECTRIC, 4, 7, true, 2)
        val volt = Move("Volt Switch", PokemonType.ELECTRIC, 12, 16, true, 4)
        val alolan = Pokemon(26, "Raichu (Alolan)", listOf(PokemonType.ELECTRIC, PokemonType.PSYCHIC), "",
            fastMoves = listOf(spark, volt), chargedMoves = emptyList())
        val engine = FastMoveEnergyInference(Knowledge(alolan, alolan.copy(name = "Raichu")))
        fun appearance(name: String, slot: Int?, at: Long) = article("species-$at-$slot",
            ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, name, 26,
                playerTeamSlot = slot, appearanceStartedAtNanos = at * 1_000_000_000L), at * 1_000_000_000L)
        fun move(name: String, move: String, at: Long) = identity("move-$at", name, move, at * 1_000_000_000L,
            "CONFIGURED_PLAYER_TEAM_AND_ACTIVE_SPECIES").let {
                it.copy(payload = (it.payload as FastMoveIdentified).copy(side = ActivePokemonSide.PLAYER))
            }
        fun hit(id: String, at: Long) = article(id, FastMoveUseObserved(id, ActivePokemonSide.PLAYER,
            ActivePokemonSide.OPPONENT, "appearance", "Raichu", listOf("HP_BORDER_PULSE")), at * 1_000_000_000L)
        engine.accept(appearance("Raichu", null, 1))
        assertTrue(engine.accept(hit("early", 2)).isEmpty())
        engine.accept(appearance("Raichu (Alolan)", 1, 1))
        assertEquals(7, engine.accept(move("Raichu (Alolan)", "Spark", 3)).single().payload.totalEnergyGenerated)
        engine.accept(appearance("Raichu", 2, 10))
        assertTrue(engine.accept(move("Raichu", "Volt Switch", 11)).isEmpty())
        assertEquals(16, engine.accept(hit("ordinary", 12)).single().payload.totalEnergyGenerated)
        assertEquals(7, engine.accept(hit("late-alolan", 4)).single().payload.totalEnergyGenerated)
        engine.accept(appearance("Raichu (Alolan)", 1, 20))
        engine.accept(move("Raichu (Alolan)", "Spark", 21))
        assertEquals(7, engine.accept(hit("return", 22)).single().payload.totalEnergyGenerated)
    }
    @Test fun `reference identity enables energy only for separately observed uses`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        val proof = identity("sound-proof", "Sealeo", "Water Gun")
        assertTrue(engine.accept(proof.copy(payload = (proof.payload as FastMoveIdentified).copy(
            basis = "AUDIO_REFERENCE_REPEATED_UNIQUE_LEGAL_SIDE"))).isEmpty())
        // Naming the sound generated no use and no energy. A later canonical hit does.
        val result = engine.accept(use("hit", monotonicNanos = 3_000_000_000L)).single()
        assertEquals(3, result.payload.energyPerUse)
        assertEquals(1, result.payload.observedCompletedUses)
        assertTrue(engine.accept(use("hit", monotonicNanos = 3_000_000_000L)).isEmpty())
    }
    @Test fun `post faint badge and move identity cannot award energy to the fainted pokemon`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        engine.accept(identity("move", "Sealeo", "Water Gun"))
        engine.accept(article("faint", com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed(
            ActivePokemonSide.OPPONENT, "Sealeo", 364, "BALLS"
        ), 2_000_000_000L))
        engine.accept(species("stale", "Sealeo", 2_400_000_000L))
        engine.accept(identity("stale-move", "Sealeo", "Water Gun", 2_400_000_000L))
        assertTrue(engine.accept(use("after-ko", monotonicNanos = 3_000_000_000L)).isEmpty())
        // A delayed but correctly timed pre-KO hit still has valid historical energy.
        assertEquals(3, engine.accept(use("before-ko", monotonicNanos = 1_000_000_000L))
            .single().payload.totalEnergyGenerated)
    }

    private val waterGun = Move("Water Gun", PokemonType.WATER, 3, 3, true, 1)
    private val powderSnow = Move("Powder Snow", PokemonType.ICE, 5, 8, true, 2)
    private val sealeo = Pokemon(
        364, "Sealeo", listOf(PokemonType.ICE, PokemonType.WATER), "Hoenn",
        fastMoves = listOf(waterGun, powderSnow), chargedMoves = emptyList()
    )

    @Test
    fun `species scan requests preserve known fast move energy`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        engine.accept(identity("identity", "Sealeo", "Water Gun"))
        listOf("ENTRY", "SWITCH", "CRY").forEach { reason ->
            engine.accept(article("scan-$reason", SpeciesCheckMeasured(
                ActivePokemonSide.OPPONENT, 1, "OPENED", reason, 1_000_000_000L, 0, 1_500_000_000L
            ), 2_000_000_000L))
        }
        assertEquals(3, engine.accept(use("after-scan", monotonicNanos = 2_100_000_000L)).single().payload.totalEnergyGenerated)
    }

    @Test
    fun `a named pending use survives a switch until its own species move is identified`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        engine.accept(use("old-use", monotonicNanos = 1_000_000_000L))
        engine.accept(article("entry", SpeciesCheckMeasured(
            ActivePokemonSide.OPPONENT, 2, "OPENED", "ENTRY", 2_000_000_000L, 0, 1_500_000_000L
        ), 2_000_000_000L))
        engine.accept(species("replacement", "Vaporeon", 2_200_000_000L))

        val resolved = engine.accept(identity("late-proof", "Sealeo", "Water Gun", 1_800_000_000L))
        assertEquals("old-use", resolved.single().observedArticle.id.value)
        assertEquals(1_000_000_000L, resolved.single().observedArticle.monotonicTimeNanos)
        assertEquals(3, resolved.single().payload.totalEnergyGenerated)
    }

    @Test
    fun `motion or unclassified visual effects alone never award energy`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        engine.accept(identity("identity", "Sealeo", "Water Gun"))
        assertTrue(engine.accept(use("motion", listOf("HP_BAR_MOTION_COMPLETION", "RECIPIENT_VISUAL_ARTIFACT"))).isEmpty())
    }

    @Test
    fun `one fused use generates energy once even when it cites several witnesses`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        engine.accept(identity("identity", "Sealeo", "Water Gun"))

        val use = use("use-1", listOf("HP_BORDER_PULSE", "HP_BORDER_CADENCE", "RECIPIENT_VISUAL_ARTIFACT"))
        val result = engine.accept(use)

        val energy = result.single().payload
        assertEquals(1, energy.observedCompletedUses)
        assertEquals(3, energy.energyPerUse)
        assertEquals(3, energy.totalEnergyGenerated)
        assertEquals(setOf("use-1", "identity"), result.single().predecessorIds.map { it.value }.toSet())
        assertTrue(engine.accept(use).isEmpty())
    }

    @Test
    fun `uses observed before identity receive energy retroactively at their original times`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        val first = use("use-1", monotonicNanos = 1_000_000_000L)
        val second = use("use-2", monotonicNanos = 1_500_000_000L)
        assertTrue(engine.accept(first).isEmpty())
        assertTrue(engine.accept(second).isEmpty())

        val resolved = engine.accept(identity("identity", "Sealeo", "Water Gun", 2_000_000_000L))

        assertEquals(listOf("use-1", "use-2"), resolved.map { it.observedArticle.id.value })
        assertEquals(listOf(1_000_000_000L, 1_500_000_000L), resolved.map { it.observedArticle.monotonicTimeNanos })
        assertEquals(listOf(3, 3), resolved.map { it.payload.totalEnergyGenerated })
    }

    @Test
    fun `confirmed faint clears the former combatant identity`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        engine.accept(identity("identity", "Sealeo", "Water Gun"))
        engine.accept(article("faint", com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed(
            ActivePokemonSide.OPPONENT, "Sealeo", 364, "LEGACY_EXPLICIT_FAINT"
        ), 2_000_000_000L))

        assertTrue(engine.accept(use("new-use", monotonicNanos = 2_500_000_000L)).isEmpty())
        engine.accept(species("species-2", "Sealeo", 2_600_000_000L))
        val resolved = engine.accept(identity("identity-2", "Sealeo", "Powder Snow", 3_000_000_000L))

        // A lingering badge is not another Sealeo returning from a KO.
        assertTrue(resolved.isEmpty())
    }

    @Test
    fun `charge fill alone cannot count exact fast move energy`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        engine.accept(identity("identity", "Sealeo", "Water Gun"))

        val result = engine.accept(use("shade", listOf("PLAYER_CHARGE_FILL_INCREASE")))

        assertTrue(result.isEmpty())
    }

    @Test
    fun `higher energy tie break remains a hypothesis until corroborated`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        engine.accept(identity(
            "assumption", "Sealeo", "Powder Snow", basis =
                "BORDER_PULSE_CADENCE_AND_REFERENCE_KNOWLEDGE_HIGHER_ENERGY_TIE_BREAK_ASSUMPTION"
        ))

        assertTrue(engine.accept(use("use-before-proof")).isEmpty())
        val confirmed = engine.accept(identity(
            "confirmed", "Sealeo", "Powder Snow",
            basis = "SIDE_LOCATED_EFFECTIVENESS_TEXT_AND_ACTIVE_SPECIES_REFERENCE_KNOWLEDGE"
        ))

        assertEquals(8, confirmed.single().payload.totalEnergyGenerated)
    }

    @Test
    fun `single uncorroborated cadence narrows move without starting exact energy`() = runBlocking {
        val engine = FastMoveEnergyInference(Knowledge(sealeo))
        engine.accept(species("species", "Sealeo"))
        engine.accept(identity(
            "cadence-only", "Sealeo", "Water Gun",
            basis = "BORDER_PULSE_CADENCE_AND_REFERENCE_KNOWLEDGE"
        ))

        assertTrue(engine.accept(use("use-before-agreement")).isEmpty())
        val confirmed = engine.accept(identity(
            "cadence-agreed", "Sealeo", "Water Gun",
            basis = "BORDER_PULSE_CADENCE_AND_REFERENCE_KNOWLEDGE_CORROBORATED_BY_AUDIO_PROFILE"
        ))

        assertEquals(3, confirmed.single().payload.totalEnergyGenerated)
    }

    @Test fun `shared Psycho Cut audio and a late form read award only the original witnessed use`() = runBlocking {
        for ((resolvedPokemon, expectedEnergy) in listOf(blade to 9, shield to 6)) {
            val knowledge = Knowledge(shield, blade, golbat, sealeo)
            val cadence = FastMoveCadenceInference(knowledge)
            val energy = FastMoveEnergyInference(knowledge)
            val side = ActivePokemonSide.OPPONENT
            suspend fun feed(input: RealityArticle): List<FastMoveEnergyDerivation> =
                energy.accept(input) + cadence.accept(input).flatMap { resolved ->
                    energy.accept(resolved.observedArticle.copy(
                        id = ArticleId("resolved-${input.id.value}"),
                        payload = resolved.payload,
                    ), resolved)
                }

            feed(article("go", com.example.overdex.battle.custody.MatchStarted, second))
            feed(article("player", ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, "Sealeo", 364), second))
            feed(appearance("bare", "Aegislash", 681, 2, 2))
            val hit = opponentHit("first-hit", "Aegislash", 4)
            assertTrue(feed(hit).isEmpty())
            assertTrue(feed(psychoCutSound("sound-1", 3)).isEmpty())
            assertTrue(feed(psychoCutSound("sound-2", 5)).isEmpty())
            val ambiguous = requireNotNull(cadence.candidateSnapshot(side))
            assertEquals("Psycho Cut", ambiguous.audioNameEvidence?.moveName)
            assertEquals(setOf("PSYCHO_CUT", "AEGISLASH_CHARGE_PSYCHO_CUT"),
                ambiguous.remainingDefinitions.mapNotNull { it.moveId }.toSet())
            assertEquals(null, ambiguous.identifiedDefinition)
            assertTrue(energy.accept(identity("ambiguous-legacy", "Aegislash", "Psycho Cut", 5 * second)).isEmpty())

            val resolved = feed(appearance("form", resolvedPokemon.name, 681, 6, 2)).single()
            assertEquals(expectedEnergy, resolved.payload.energyPerUse)
            assertEquals(hit.id, resolved.observedArticle.id)
            assertEquals(hit.monotonicTimeNanos, resolved.observedArticle.monotonicTimeNanos)
            assertTrue(feed(hit.copy(id = ArticleId("same-hit-new-article"))).isEmpty())

            feed(appearance("switch", "Golbat", 42, 8, 8))
            feed(appearance("return", resolvedPokemon.name, 681, 12, 12))
            assertEquals(null, cadence.candidateSnapshot(side)?.audioNameEvidence)
            assertEquals(null, cadence.candidateSnapshot(side)?.identifiedDefinition)
            assertTrue(feed(opponentHit("return-hit", resolvedPokemon.name, 14)).isEmpty())
            // Delayed proof can still reconcile the old appearance, not the new one.
            val historical = identity("historical-proof", resolvedPokemon.name, "Psycho Cut", 7 * second)
            val historicalHit = opponentHit("late-old-hit", "Aegislash", 7)
            assertEquals(expectedEnergy, energy.accept(historicalHit).single().payload.energyPerUse)
            assertTrue(energy.accept(historical).isEmpty())
            assertTrue(feed(opponentHit("another-return-hit", resolvedPokemon.name, 16)).isEmpty())
        }
    }

    @Test fun `a unique legacy name with contradictory duration cannot award energy`() = runBlocking {
        val energy = FastMoveEnergyInference(Knowledge(golbat))
        energy.accept(appearance("golbat", "Golbat", 42, 1, 1))
        val hit = opponentHit("wing-impact", "Golbat", 4)
        assertTrue(energy.accept(hit).isEmpty())
        val matching = identity("correct", "Golbat", "Wing Attack", 3 * second)
        val contradictory = matching.copy(id = ArticleId("wrong-duration"), payload =
            (matching.payload as FastMoveIdentified).copy(moveDurationNanos = second / 2))
        assertTrue(energy.accept(contradictory).isEmpty())
        assertEquals(8, energy.accept(matching).single().payload.energyPerUse)
    }

    @Test fun `Golbat Wing Attack earns eight only for an independently witnessed hit once`() = runBlocking {
        val energy = FastMoveEnergyInference(Knowledge(golbat))
        energy.accept(appearance("golbat", "Golbat", 42, 1, 1))
        assertTrue(energy.accept(identity("wing", "Golbat", "Wing Attack", 3 * second)).isEmpty())
        val hit = opponentHit("wing-impact", "Golbat", 4)
        val payload = hit.payload as FastMoveUseObserved
        assertTrue(energy.accept(hit.copy(payload = payload.copy(evidenceKinds = listOf(FastMoveUseEvidence.MATCHED_AUDIO)))).isEmpty())
        val result = energy.accept(hit).single()
        assertEquals(8, result.payload.totalEnergyGenerated)
        assertEquals(listOf(hit.id, ArticleId("wing")), result.predecessorIds)
        assertTrue(energy.accept(hit.copy(id = ArticleId("second-witness-same-use"))).isEmpty())
    }

    private val second = 1_000_000_000L

    private fun catalogueMove(id: String, name: String, type: PokemonType, power: Int, gain: Int, turns: Int = 2) =
        Move(name, type, power, gain, true, turns,
            GameMasterMove(id, name, type.name.lowercase(), power, 0, gain, turns))

    private val golbat = Pokemon(42, "Golbat", listOf(PokemonType.POISON, PokemonType.FLYING), "",
        fastMoves = listOf(catalogueMove("WING_ATTACK", "Wing Attack", PokemonType.FLYING, 5, 8)),
        chargedMoves = emptyList())
    private val blade = Pokemon(681, "Aegislash (Blade)", listOf(PokemonType.STEEL, PokemonType.GHOST), "",
        fastMoves = listOf(catalogueMove("PSYCHO_CUT", "Psycho Cut", PokemonType.PSYCHIC, 4, 9),
            catalogueMove("AIR_SLASH", "Air Slash", PokemonType.FLYING, 9, 9, turns = 3)), chargedMoves = emptyList())
    private val shield = blade.copy(name = "Aegislash (Shield)",
        fastMoves = listOf(catalogueMove("AEGISLASH_CHARGE_PSYCHO_CUT", "Psycho Cut", PokemonType.PSYCHIC, 0, 6),
            catalogueMove("AEGISLASH_CHARGE_AIR_SLASH", "Air Slash", PokemonType.FLYING, 0, 6, turns = 3)))

    private fun appearance(id: String, name: String, dex: Int, at: Int, start: Int) = article(id,
        ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, name, dex, appearanceStartedAtNanos = start * second),
        at * second)

    private fun opponentHit(id: String, species: String, at: Int) = article(id,
        FastMoveUseObserved(id, ActivePokemonSide.OPPONENT, ActivePokemonSide.PLAYER,
            attackerSpeciesName = species, evidenceKinds = listOf("HP_BORDER_PULSE")), at * second)

    private fun psychoCutSound(id: String, at: Int): RealityArticle {
        val score = FastMoveSoundCandidate("Psycho Cut", "reference-hash", .98f, .94f, 100_000_000L, 0, 416_000_000L)
        return article(id, FastMoveSoundMeasured(false, null, null, null, .3f,
            cueAttackingSide = ActivePokemonSide.PLAYER,
            analysisVersion = com.example.overdex.battle.audio.FastMoveReferenceMatcher.VERSION,
            referenceMatchAccepted = true, referenceCandidates = listOf(score,
                score.copy(moveName = "Air Slash", similarity = .8f, changingSimilarity = .7f))), at * second)
    }

    private fun species(id: String, name: String, at: Long = 1L) = article(
        id, ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, name, 364), at
    )

    private fun identity(
        id: String,
        species: String,
        move: String,
        at: Long = 1L,
        basis: String = "SIDE_LOCATED_EFFECTIVENESS_TEXT_AND_ACTIVE_SPECIES_REFERENCE_KNOWLEDGE",
    ) = article(
        id,
        FastMoveIdentified(
            ActivePokemonSide.OPPONENT, species, move,
            moveDurationNanos = when (move) {
                "Water Gun" -> 500_000_000L
                "Volt Switch" -> 2_000_000_000L
                else -> 1_000_000_000L
            },
            observedMedianIntervalNanos = null,
            cadenceSampleCount = 0,
            basis = basis
        ),
        at,
        confidence = 0.8f
    )

    private fun use(
        id: String,
        evidence: List<String> = listOf("HP_BORDER_PULSE"),
        monotonicNanos: Long = 1L
    ) = article(
        id,
        FastMoveUseObserved(
            useId = id,
            attackingSide = ActivePokemonSide.OPPONENT,
            damagedSide = ActivePokemonSide.PLAYER,
            appearanceId = "species",
            attackerSpeciesName = "Sealeo",
            evidenceKinds = evidence
        ),
        monotonicNanos,
        confidence = 0.9f
    )

    private fun article(
        id: String,
        payload: TestimonyPayload,
        at: Long,
        confidence: Float? = null
    ) = RealityArticle(
        id = ArticleId(id),
        perceivedAt = at / 1_000_000L,
        recordedAt = 1L,
        sourceId = SourceId("test"),
        payload = payload,
        confidence = confidence,
        monotonicTimeNanos = at
    )

    private class Knowledge(vararg pokemon: Pokemon) : PokemonKnowledge {
        private val byName = pokemon.associateBy { it.name }
        private val byId = pokemon.associateBy { it.id }
        override suspend fun getPokemonByName(name: String): Pokemon? = byName[name]
        override suspend fun getPokemonById(id: Int): Pokemon? = byId[id]
        override suspend fun getAllSpeciesNames(): Set<String> = byName.keys
    }
}
