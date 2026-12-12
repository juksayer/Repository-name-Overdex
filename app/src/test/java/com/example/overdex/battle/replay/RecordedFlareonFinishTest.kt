package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test

class RecordedFlareonFinishTest {
    private val archive = javaClass.getResourceAsStream("/replay/nov18-flareon-finish.json.gz")!!
        .use { GZIPInputStream(it).readBytes() }.let { original ->
            assertEquals("90125a64ad3c460323b0b909d3e4f685263ccabd9126c173957582717b0be8c1",
                ReplayRetainedAudioRecovery.sha(original))
            MatchArchiveSerializer.deserialize(original.decodeToString())
        }
    private val orange = archive.articles.single { it.articleId == "7c6636a1-c5a0-4133-a93b-1380ba70ee0e" }
    private val live = archive.articles.single { it.articleId == "6c50d7c5-a6ba-48e4-af42-92eaa99b992a" }
    private val hit = orange.monotonicTimeNanos!!
    private val clearBatch = archive.articles.single { it.articleId == "2e546263-ff6e-4657-8500-6d8e659a0c6f" }
    private val cleared = (clearBatch.payload as ArchivedTerminalParticleObservations).samples.last().sourceAtNanos

    @Test fun `Dragon Pulse lands and credits Flareon at its one replay faint marker`() {
        val original = MatchArchiveSerializer.serialize(archive)
        for (rows in listOf(archive.articles, archive.articles.reversed().mapIndexed { i, row ->
            row.copy(recordedAt = 500_000L + i)
        })) {
            val model = replay(rows)
            val faint = flareonFaint(model)!!
            val link = faint.finishingAttribution as ReplayFinishingChargeAssociation
            assertEquals(ReplayChargeDeparture.BASIS, link.basis)
            assertEquals("Faint · Flareon · Dragon Pulse by Turtonator · inferred", faint.label)
            assertEquals("PLAYER", faint.initiatingSide)
            assertEquals(hit, link.landingAtNanos)
            assertNull(link.reception)
            assertEquals(cleared, faint.atNanos)
            assertEquals(ReplayFaintTiming.Window(ReplayTimeBound(live.monotonicTimeNanos!!, live.articleId),
                ReplayTimeBound(cleared, clearBatch.articleId)), faint.faintTiming)
            assertEquals(1, model.eventMarkers.count { it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
                it.finishingAttribution == link })
            val landing = model.sceneAt(hit)
            val action = landing.chargedMoveActions.single { it.finishingAssociation == link }
            assertEquals(1f, ReplayChargePose.at(action, true).projectileProgress, 0f)
            assertEquals("Flareon", landing.opponent?.speciesName)
            assertFalse(landing.opponent!!.isFainted)
            val defeated = model.sceneAt(faint.atNanos)
            assertTrue(defeated.opponent!!.isFainted)
            assertEquals(link, defeated.opponent.finishingChargeAssociation)
            assertEquals(0f, defeated.opponentHp!!.filledFraction!!, 0f)
            assertEquals(landing, model.sceneAt(hit))
        }
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
    }

    @Test fun `small surviving fill disputed ownership and missing departure do not turn wins into faints`() {
        val profile = orange.payload as ArchivedCompleteHpBarObserved
        val laterLive = orange.copy(articleId = "later-tiny-survivor", monotonicTimeNanos = hit + 600_000_000L,
            payload = profile.copy(liveColumns = 1, status = "LIVE_COLOR"))
        // A name reported from the announcement strip cannot establish a replacement.
        val wrongChannel = laterLive.copy(articleId = "unrelated-name", sourceId = "OPPONENT_SPECIES_OVERLAY_PIPELINE",
            payload = ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Vaporeon", 134, "Vaporeon", "EXACT_CATALOGUE_TEXT"))
        assertNotNull(flareonFaint(replay(archive.articles + wrongChannel)))
        val originalBadge = archive.articles.first { (it.payload as? ArchivedCropCaptured)?.cropName == "OpponentActiveSpeciesTextCrop" }
        val badge = originalBadge.copy(articleId = "new-opponent-badge", monotonicTimeNanos = laterLive.monotonicTimeNanos,
            predecessorIds = emptyList(), evidenceReferences = emptyList())
        val newActor = wrongChannel.copy(articleId = "new-actor", predecessorIds = emptyList(), evidenceReferences = listOf(badge.articleId))
        val shield = laterLive.copy(articleId = "blocked", sourceId = "ANNOUNCEMENT_WITNESS", payload = ArchivedRawText("Blocked!"))
        val wrongColor = archive.articles.map { if (it == orange) laterLive.copy(
            articleId = orange.articleId, monotonicTimeNanos = hit) else it }
        val incomplete = archive.articles.filterNot { it.articleId == clearBatch.articleId }
        for (rows in listOf(wrongColor, incomplete, archive.articles + laterLive, archive.articles + listOf(badge, newActor),
            archive.articles + shield)) {
            val model = replay(rows)
            assertNull(flareonFaint(model))
            assertTrue(model.finishingAttributions.none { it.recipientSpeciesName == "Flareon" })
        }
    }

    @Test fun `last witnessed attack labels Flareons established faint without making it a measured hit`() {
        val extra = orange.copy(articleId = "competing-use", sourceId = "FAST_MOVE_USE_INTERPRETER",
            monotonicTimeNanos = hit + 400_000_000L, payload = ArchivedFastMoveUseObserved(
                "competing-use", "PLAYER", "OPPONENT", attackerSpeciesName = "Turtonator",
                evidenceKinds = listOf("HP_BORDER_PULSE"), basis = "test"))
        val model = replay(archive.articles + extra)
        val faint = flareonFaint(model)!!
        assertNull(faint.finishingAttribution)
        assertEquals("Faint · Flareon · Dragon Pulse by Turtonator · last witnessed · inferred", faint.label)
        assertEquals("PLAYER", faint.initiatingSide)
        assertEquals("Dragon Pulse", faint.lastWitnessedAttack?.moveName)
        assertEquals("Turtonator", faint.lastWitnessedAttack?.attackerSpeciesName)
        assertEquals(faint.lastWitnessedAttack, model.faintDecision(faint)?.lastWitnessedAttack)
        assertEquals(cleared, faint.atNanos)
        assertTrue(model.sceneAt(faint.atNanos).opponent!!.isFainted)
    }

    private fun replay(rows: List<ArchivedRealityArticle>) = MatchReplayModel(archive.copy(articles = rows))
    private fun flareonFaint(model: MatchReplayModel) = model.eventMarkers.singleOrNull {
        it.kind == ReplayEventMarkerKind.FAINT && it.label.startsWith("Faint · Flareon")
    }
}
