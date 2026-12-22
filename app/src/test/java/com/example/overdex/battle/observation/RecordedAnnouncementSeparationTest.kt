package com.example.overdex.battle.observation

import com.example.overdex.battle.artifact.FileCropArtifactStore
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT
import com.example.overdex.battle.custody.ActivePokemonSide.PLAYER
import com.example.overdex.battle.reality.InMemoryRealityTimeline
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.model.Move
import com.example.overdex.model.Pokemon
import com.example.overdex.model.PokemonType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RecordedAnnouncementSeparationTest {
    private val lopunny = Pokemon(428, "Lopunny", listOf(PokemonType.NORMAL), "Sinnoh",
        fastMoves = emptyList(), chargedMoves = listOf(
            Move("Triple Axel", PokemonType.ICE, 60, 45, false),
            Move("Thunder Punch", PokemonType.ELECTRIC, 60, 40, false),
        ))

    private class Pause {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
    }

    private suspend fun exercise(withBadges: Boolean = true, block: suspend CoroutineScope.(Match, Pause, Long) -> Unit) {
        val pause = Pause()
        val knowledge = object : FakePokemonKnowledge() {
            override suspend fun getAllSpeciesNames() = setOf("Lopunny", "Pikachu", "Charizard")
            override suspend fun getPokemonByName(name: String): Pokemon? {
                if (name == "wait for earlier interpretation") {
                    pause.entered.complete(Unit)
                    pause.resume.await()
                }
                return if (name.equals("Lopunny", true)) lopunny else super.getPokemonByName(name)
            }
        }
        DroidballOverlayPresentation.reset()
        val match = Match("separate", custody = InMemoryTestimonyCustody(),
            realityTimeline = InMemoryRealityTimeline(), pokemonKnowledge = knowledge)
        try {
            withTimeout(10_000) {
                val start = System.nanoTime()
                match.custody.submitTestimony(SourceId(BattleWitnessContracts.countdownGlyph.witnessId),
                    CountdownGlyphWitnessed("GO", 1f, 1), 500L, 1f, listOf("go"), start)
                if (withBadges) {
                    match.custody.submitTestimony(SourceId("PLAYER_SPECIES_OVERLAY_PIPELINE"),
                        ActivePokemonSpeciesWitnessed(PLAYER, "Pikachu", 25), 600L, .99f, listOf("player"), start+1)
                    match.custody.submitTestimony(SourceId("OPPONENT_SPECIES_OVERLAY_PIPELINE"),
                        ActivePokemonSpeciesWitnessed(OPPONENT, "Lopunny", 428), 700L, .99f, listOf("badge"), start+2)
                }
                match.awaitEvidenceQueueDrained()
                block(match, pause, start)
            }
        } finally {
            pause.resume.complete(Unit)
            match.release()
            DroidballOverlayPresentation.reset()
        }
    }

    private fun Match.banner(move: String, at: Long) = custody.submitTestimony(SourceId("ANNOUNCEMENT_WITNESS"),
        RawTestimony("Lopunny used $move!"), 1000L + at / 1_000_000L, null, listOf("frame-$at", "ocr-$at"), at)

    @Test fun `a badge after the banner cannot fill in for a missing earlier appearance`() = runBlocking {
        exercise(withBadges = false) { match, _, start ->
            val text = match.banner("Triple Axel", start + 20_000_000_000L)
            fun badge(seconds: Long) = match.custody.submitTestimony(SourceId("OPPONENT_SPECIES_OVERLAY_PIPELINE"),
                ActivePokemonSpeciesWitnessed(OPPONENT, "Lopunny", 428), 700L, .99f,
                listOf("badge-$seconds"), start + seconds * 1_000_000_000L)
            badge(25)
            match.awaitEvidenceQueueDrained()
            assertTrue(match.realityTimeline.getArticles().none { it.payload is ChargedMoveEnergySpent })
            val original = badge(15)
            match.awaitArchiveEvidencePublished()
            val spend = match.realityTimeline.getArticles().single { it.payload is ChargedMoveEnergySpent }
            assertEquals(text.monotonicTimeNanos, spend.monotonicTimeNanos)
            assertEquals(listOf(text, original).map { match.awaitRawArticlePublished(it.sequenceNumber).id }, spend.predecessorIds)
        }
    }

    @Test fun `a late roster can identify a pending charge only if captured before the banner`() = runBlocking {
        exercise(withBadges = false) { match, _, start ->
            val text = match.banner("Triple Axel", start + 20_000_000_000L)
            fun roster(seconds: Long) = match.custody.submitTestimony(SourceId("CURRENT_TEAM_CONFIGURATION"),
                PlayerTeamSlotConfigured(2, "Lopunny", 428, "Low Kick", listOf("Triple Axel")),
                600L, 1f, emptyList(), start + seconds * 1_000_000_000L)
            roster(26)
            match.awaitEvidenceQueueDrained()
            assertTrue(match.realityTimeline.getArticles().none { it.payload is ChargedMoveEnergySpent })
            val original = roster(10)
            match.awaitArchiveEvidencePublished()
            val spend = match.realityTimeline.getArticles().single { it.payload is ChargedMoveEnergySpent }
            assertEquals(PLAYER, (spend.payload as ChargedMoveEnergySpent).side)
            assertEquals(text.monotonicTimeNanos, spend.monotonicTimeNanos)
            assertTrue(match.awaitRawArticlePublished(original.sequenceNumber).id in spend.predecessorIds)
        }
    }

    @Test fun `immediate save includes the last typed used signal exactly once`() = runBlocking {
        exercise { match, _, start ->
            val witness = PersistedAnnouncementPhraseWitness.chargeMoveUsed(FileCropArtifactStore(File(".")))
            try {
                witness.start(match)
                val last = match.banner("Triple Axel", start + 10_000_000_000L)
                match.awaitArchiveEvidencePublished()
                val rows = match.realityTimeline.getArticles()
                val used = rows.single { it.payload == ChargeMoveUsedAnnounced }
                assertEquals(last.monotonicTimeNanos, used.monotonicTimeNanos)
                assertEquals(1, rows.count { it.payload is ChargedMoveEnergySpent })
            } finally {
                witness.stop()
            }
        }
    }

    @Test fun `the used witness can catch up from the recorder before interpretation resumes`() = runBlocking {
        exercise { match, pause, start ->
            match.custody.submitTestimony(SourceId("SPECIES_WITNESS"),
                RawTestimony("wait for earlier interpretation"), 900L)
            pause.entered.await()
            val receipt = match.banner("Triple Axel", start + 10_000_000_000L)
            val banner = match.awaitRawArticlePublished(receipt.sequenceNumber)
            match.banner("Triple Axel", start + 10_100_000_000L)
            val witness = PersistedAnnouncementPhraseWitness.chargeMoveUsed(FileCropArtifactStore(File(".")))
            try {
                witness.start(match)
                val typed = match.custody.testimonyFlow.first { it.payload == ChargeMoveUsedAnnounced }
                val signal = match.awaitRawArticlePublished(typed.sequenceNumber)
                assertEquals(listOf(banner.id.value), signal.evidenceReferences)
                assertEquals(banner.monotonicTimeNanos, signal.monotonicTimeNanos)
                assertTrue(match.realityTimeline.getArticles().none { it.payload is ChargedMoveEnergySpent })
                pause.resume.complete(Unit)
                match.awaitArchiveEvidencePublished()
                val timeline = match.realityTimeline.getArticles()
                assertEquals(1, timeline.count { it.payload == ChargeMoveUsedAnnounced })
                assertEquals(1, timeline.count { it.payload is ChargedMoveEnergySpent })
            } finally {
                witness.stop()
            }
        }
    }

    @Test fun `preview requires an unambiguous pair and never borrows a replacement badge`() = runBlocking {
        exercise { _, _, start ->
            val preview = OpponentAnnouncementPreview("separate")
            fun submit(source: String, delta: Long, payload: TestimonyPayload, refs: List<String>? = listOf("crop")) {
                preview.accept(RealityArticle(ArticleId("id-$delta"), 0, 0, SourceId(source), payload,
                    evidenceReferences = refs, monotonicTimeNanos = start + delta), start) { _, _ -> true }
            }
            fun badge(delta: Long) = submit("OPPONENT_SPECIES_OVERLAY_PIPELINE", delta, ActivePokemonSpeciesWitnessed(OPPONENT, "Lopunny", 428))
            fun banner(delta: Long) = submit("ANNOUNCEMENT_WITNESS", delta, RawTestimony("Lopunny used Triple Axel!"))
            fun shown() = DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.chargedMoves.any { it.isAnnouncementPreview }
            badge(3)
            banner(4)
            assertFalse(shown())
            submit("PLAYER_SPECIES_OVERLAY_PIPELINE", 5, ActivePokemonSpeciesWitnessed(PLAYER, "Lopunny", 428))
            banner(6)
            assertFalse(shown())
            submit("PLAYER_SPECIES_OVERLAY_PIPELINE", 7, ActivePokemonSpeciesWitnessed(PLAYER, "Pikachu", 25))
            submit("ANNOUNCEMENT_WITNESS", 8, RawTestimony("Lopunny used Triple Axel!"), null)
            assertFalse(shown())
            badge(10)
            banner(9)
            assertTrue(shown())
            submit("SPECIES_CHECK_COORDINATOR", 11, SpeciesCheckMeasured(OPPONENT, 1, "OPENED", "BALL_DECREASE", start + 11, 0, 0))
            assertFalse(shown())
            banner(12)
            assertFalse(shown())
            badge(14)
            banner(13)
            assertFalse(shown())
            banner(18)
            assertTrue(shown())
            submit("PLAYER_SPECIES_OVERLAY_PIPELINE", 16, ActivePokemonSpeciesWitnessed(PLAYER, "Lopunny", 428))
            assertFalse(shown())
            submit("PLAYER_SPECIES_OVERLAY_PIPELINE", 19, ActivePokemonSpeciesWitnessed(PLAYER, "Pikachu", 25))
            banner(21)
            assertTrue(shown())
            submit("SPECIES_CHECK_COORDINATOR", 22, SpeciesCheckMeasured(OPPONENT, 2, "OPENED", "SWITCH", start + 20, 0, 0))
            assertFalse(shown())
        }
    }

    @Test fun `publication and preview continue through a blocked lookup while saving waits for analysis`() = runBlocking {
        exercise { match, pause, start ->
            val hud = DroidballOverlayPresentation
            assertEquals("Lopunny", hud.activeOpponentMovePossibilities.value?.speciesName)
            match.custody.submitTestimony(SourceId("SPECIES_WITNESS"),
                RawTestimony("wait for earlier interpretation"), 900L)
            pause.entered.await()
            val entries = listOf("Triple Axel", "Thunder Punch", "Thunder Punch").mapIndexed { i, move ->
                val receipt = match.banner(move, start + (i + 1) * 10_000_000_000L)
                val raw = match.awaitRawArticlePublished(receipt.sequenceNumber)
                assertSame(raw, match.realityTimeline.articleForSequence(receipt.sequenceNumber))
                assertEquals(receipt.timestamp, raw.perceivedAt)
                assertEquals(receipt.monotonicTimeNanos, raw.monotonicTimeNanos)
                assertEquals(receipt.evidenceReferences, raw.evidenceReferences)
                hud.activeOpponentMovePossibilities.first { pool ->
                    pool?.chargedMoves?.singleOrNull { it.isAnnouncementPreview }?.let {
                        it.name == move && it.lastAnnouncementNanos == raw.monotonicTimeNanos && !it.isConfirmed
                    } == true
                }
                raw
            }
            val save = async(start = CoroutineStart.UNDISPATCHED) { match.awaitArchiveEvidencePublished() }
            assertFalse(save.isCompleted)
            assertTrue(match.realityTimeline.getArticles().none { it.payload is ChargedMoveEnergySpent })
            pause.resume.complete(Unit)
            save.await()
            val all = match.realityTimeline.getArticles()
            val spends = all.filter { it.payload is ChargedMoveEnergySpent }
            assertEquals(entries.map { it.id }, spends.map { it.predecessorIds.first() })
            assertEquals(entries.map { it.monotonicTimeNanos }, spends.map { it.monotonicTimeNanos })
            assertEquals(entries.map { it.id }, all.filter { it.sourceId.id == "ANNOUNCEMENT_WITNESS" }.map { it.id })
            assertTrue(hud.activeOpponentMovePossibilities.value!!.chargedMoves.all { it.isConfirmed && !it.isAnnouncementPreview })
        }
    }

    @Test fun `late capture before a switch resolves once for the old opponent after the result`() = runBlocking {
        exercise { match, _, start ->
            match.custody.submitTestimony(SourceId("OPPONENT_SPECIES_OVERLAY_PIPELINE"),
                ActivePokemonSpeciesWitnessed(OPPONENT, "Charizard", 6), 19000L, .99f, listOf("next"), start+19_000_000_000L)
            match.custody.submitTestimony(SourceId("GOOD_EFFORT_WITNESS"), RawTestimony("GOOD EFFORT"),
                20000L, 1f, listOf("result"), start+20_000_000_000L)
            match.awaitEvidenceQueueDrained()
            DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.RESULT)
            val receipt = match.banner("Triple Axel", start+10_000_000_000L)
            match.banner("Triple Axel", start+10_500_000_000L)
            match.awaitArchiveEvidencePublished()
            val rows = match.realityTimeline.getArticles()
            val spend = rows.single { it.payload is ChargedMoveEnergySpent }
            assertEquals(receipt.monotonicTimeNanos, spend.monotonicTimeNanos)
            assertEquals(receipt.timestamp, spend.perceivedAt)
            assertEquals(match.realityTimeline.articleForSequence(receipt.sequenceNumber)!!.id, spend.predecessorIds.first())
            assertEquals("Lopunny", (spend.payload as ChargedMoveEnergySpent).speciesName)
            assertEquals(2, rows.count { it.sourceId.id == "ANNOUNCEMENT_WITNESS" })
            assertEquals(1, rows.count { it.payload is MatchEnded })
            assertEquals(DroidballOverlayMode.RESULT, DroidballOverlayPresentation.mode.value)
        }
    }
}
