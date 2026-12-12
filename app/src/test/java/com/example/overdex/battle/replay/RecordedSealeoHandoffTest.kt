package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.inference.LiveFinishingHitResolver
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.battle.observation.ProcessingArchiveInput
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class RecordedSealeoHandoffTest {
    private val archive = javaClass.getResourceAsStream("/replay/nov24-1815.json.gz")!!.use {
        MatchArchiveSerializer.deserialize(GZIPInputStream(it).bufferedReader().readText())
    }
    private val review = Json.decodeFromString<ReplayReviewEvidence>(
        javaClass.getResource("/replay/nov24-1815-review.json")!!.readText())
    private val go = archive.articles.single { it.payload == ArchivedMatchStarted }.monotonicTimeNanos!!

    private fun replay(rows: List<ArchivedRealityArticle> = archive.articles): MatchReplayModel {
        val gm = GameMasterLoader { File("src/main/assets/gamemaster.json").readText() }
        val names = MatchReplayModel.referencedSpeciesNames(archive) + review.identities.map { it.speciesName }
        val species = gm.allPokemon().filter { it.speciesName in names }.associateBy { it.speciesName }
        fun moves(fast: Boolean) = species.mapValues { (_, pokemon) ->
            val ids = if (fast) pokemon.fastMoves else pokemon.chargedMoves
            ids.mapNotNull(gm::getMove).map { move -> Move(move.name, PokemonType.valueOf(move.type.uppercase()),
                move.power, if (fast) move.energyGain else kotlin.math.abs(move.energy), fast, turns = move.turns.takeIf { fast }) }
        }
        return MatchReplayModel(archive.copy(articles = rows), species.mapValues { it.value.dex }, review.identities,
            fastMovesBySpeciesName = moves(true), chargedMovesBySpeciesName = moves(false), audioRecovery = review.audio,
            impactEvidence = review.impact, lastOpponentFastEvidence = review.fastFinish,
            retainedSliverEvidence = review.retainedSliverEvidence, recoveredEndingAnnouncements = review.endingReview.announcements,
            endingDarkCropIds = review.endingReview.darkCropIds)
    }

    @Test fun savedHandoffAndFinalCharge() {
        val model = replay()
        val markers = model.eventMarkers
        val faints = markers.filter { it.kind == ReplayEventMarkerKind.FAINT }
        assertEquals(3, faints.size)
        val sealeo = faints.single { "Sealeo" in it.label }
        assertTrue(sealeo.atNanos < go + 52_000_000_000)
        assertEquals("Vaporeon", model.sceneAt(go + 65_000_000_000).opponent?.speciesName)

        val handoff = go + 50_000_000_000..go + 51_700_000_000
        val sounds = archive.articles.filter { row ->
            val sound = row.payload as? ArchivedFastMoveSoundMeasured
            sound != null && (sound.soundOnsetMonotonicNanos ?: Long.MIN_VALUE) in handoff && sound.referenceCandidates.any { it.moveName == "Water Gun" }
        }
        assertTrue(sounds.isNotEmpty())
        for (sound in sounds) {
            assertTrue(model.timedArticles.contains(sound))
            assertFalse(markers.any { it.kind == ReplayEventMarkerKind.FAST_MOVE && sound.articleId in it.sourceArticleIds })
        }
        assertFalse(markers.any { it.kind == ReplayEventMarkerKind.FAST_MOVE && it.side == "OPPONENT" && it.atNanos in handoff })
        val shadowBalls = markers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label }
        assertEquals(2, shadowBalls.size)
        assertNull(shadowBalls.first().finishingAttribution)
        val credit = model.finishingChargeAssociations.single { it.recipientSpeciesName == "Vaporeon" }
        assertEquals("Golbat", credit.attackerSpeciesName)
        assertEquals("Shadow Ball", credit.moveName)
        assertEquals(credit, shadowBalls.last().finishingAttribution)
        assertEquals(credit, faints.single { "Vaporeon" in it.label }.finishingAttribution)
        assertTrue(credit.moveSourceAtNanos - go in 77_160_000_000..77_180_000_000)
        val landing = model.sceneAt(credit.landingAtNanos)
        assertEquals(credit, landing.chargedMoveActions.single { it.moveName == "Shadow Ball" }.finishingAssociation)
        assertFalse(model.sceneAt(go + 69_000_000_000).opponent!!.isFainted)
        assertEquals(landing, model.sceneAt(credit.landingAtNanos))
    }

    @Test fun compareFinishingCreditWithAndWithoutTheRecordedOrangeImpact() {
        val original = MatchArchiveSerializer.serialize(archive)
        val impactIds = setOf("034aedf8-3eea-44ca-b4f1-01086b31e16c", "74a5328a-53cd-4e53-a381-87c2b15ed0fc")
        val withoutImpact = archive.articles.filterNot { it.articleId in impactIds }
        assertEquals(2, archive.articles.size - withoutImpact.size)
        val base = replay()
        val comparison = replay(withoutImpact)
        fun faint(model: MatchReplayModel) = model.eventMarkers.single {
            it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label
        }
        val originalFaint = faint(base)
        val comparisonFaint = faint(comparison)
        assertEquals(originalFaint.atNanos, comparisonFaint.atNanos)
        assertEquals("Shadow Ball", originalFaint.finishingAttribution?.moveName)
        val attacks = comparison.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
            "Shadow Ball" in it.label }
        assertEquals(2, attacks.size)
        assertNull(attacks.first().finishingAttribution)
        val credit = comparisonFaint.finishingAttribution as? ReplayFinishingChargeAssociation
        assertNotNull(comparisonFaint.label, credit)
        requireNotNull(credit)
        assertEquals("Golbat", credit.attackerSpeciesName)
        assertEquals("Vaporeon", credit.recipientSpeciesName)
        assertEquals("Shadow Ball", credit.moveName)
        assertEquals(credit, attacks.last().finishingAttribution)
        val opening = archive.articles.single { it.articleId == "056ebf6a-9b93-436b-9f2d-8ae5377f20fe" }
        val repeat = archive.articles.single { it.articleId == "846de9fd-b7e1-499a-be80-bd9597e8c9a6" }
        assertEquals(opening.monotonicTimeNanos, credit.moveSourceAtNanos)
        assertTrue(credit.moveArticleIds.containsAll(listOf(opening.articleId, repeat.articleId)))
        assertTrue(credit.evidenceArticleIds.none { it in impactIds })
        assertEquals(comparisonFaint.atNanos, credit.landingAtNanos)
        assertNull(credit.reception)
        val landing = comparison.sceneAt(credit.landingAtNanos)
        assertEquals(credit, landing.chargedMoveActions.single { it.moveName == "Shadow Ball" }.finishingAssociation)
        comparison.sceneAt(attacks.first().atNanos)
        assertEquals(landing, comparison.sceneAt(credit.landingAtNanos))
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
    }

    @Test fun laterSurvivalIsRequiredToDisambiguateTheCount() {
        val rows = archive.articles.filterNot { row ->
            val profile = row.payload as? ArchivedCompleteHpBarObserved
            profile?.side == "OPPONENT" && profile.status == "LIVE_COLOR" && row.monotonicTimeNanos!! > go + 62_775_000_000
        }
        val projection = ReplayTeamLossProjection(archive.copy(articles = rows))
        assertFalse(projection.resolutionsByArticleId.values.any { it.resolved?.speciesName == "Sealeo" })
    }

    @Test fun survivingSliverAndBlockedImpactWithholdChargedCredit() {
        val impact = archive.articles.last { row ->
            val bar = row.payload as? ArchivedCompleteHpBarObserved
            bar?.side == "OPPONENT" && bar.status == "SUSTAINED_DAMAGE_COLOR"
        }
        val survivor = (impact.payload as ArchivedCompleteHpBarObserved).copy(
            liveColumns = 1, status = "LIVE_COLOR", appearanceStartedAtNanos = null)
        val after = impact.monotonicTimeNanos!! + 1
        val banner = archive.articles.single { it.sequenceNumber == 2337L }
        val blocked = banner.copy(articleId = "test-block", monotonicTimeNanos = after,
            payload = (banner.payload as ArchivedRawText).copy(value = "Blocked!"))
        for (extra in listOf(impact.copy(articleId = "test-survivor", monotonicTimeNanos = after, payload = survivor), blocked)) {
            val links = replay(archive.articles + extra).finishingChargeAssociations.filter { it.recipientSpeciesName == "Vaporeon" }
            assertTrue("${extra.articleId}: ${links.map { it.basis }}", links.isEmpty())
        }
    }

    @Test fun finishingBannerInArrivalOrder() = checkFinishingBanner(true)
    @Test fun repeatedBannerStillWorksWithoutOrangeImpact() = checkFinishingBanner(false)

    private fun checkFinishingBanner(includeOrangeImpact: Boolean) {
        val resolver = LiveFinishingHitResolver()
        val decisions = archive.articles.flatMap { row ->
            val payload = row.terminalFinishRecord()?.payload ?: ProcessingArchiveInput.restore(row)
            if (!includeOrangeImpact && payload is CompleteHpBarObserved &&
                com.example.overdex.battle.inference.DepartureCryFaint.orange(payload)) return@flatMap emptyList()
            resolver.accept(RealityArticle(ArticleId(row.articleId), row.perceivedAt, row.recordedAt, SourceId(row.sourceId),
                payload, predecessorIds = row.predecessorIds.map(::ArticleId), confidence = row.confidence,
                matchId = MatchId(archive.matchId), monotonicTimeNanos = row.monotonicTimeNanos,
                evidenceReferences = row.evidenceReferences, sequenceNumber = row.sequenceNumber))
        }.map { it.payload }.filter { it.recipientSpeciesName == "Vaporeon" }
        assertEquals(1, decisions.map { it.faintArticleId }.distinct().size)
        val credit = decisions.single { it.valid && it.moveKind == "CHARGED" }
        assertTrue(credit.valid)
        assertEquals("Golbat", credit.attackerSpeciesName)
        assertEquals("Shadow Ball", credit.moveName)
        // Rows 2337 and 2506 are consecutive reads of the same finishing banner.
        // A complete orange impact supports the first read. Without it, wait for the repeat.
        val sourceSequence = if (includeOrangeImpact) 2337L else 2506L
        assertEquals(archive.articles.single { it.sequenceNumber == sourceSequence }.articleId, credit.moveArticleId)
    }
}
