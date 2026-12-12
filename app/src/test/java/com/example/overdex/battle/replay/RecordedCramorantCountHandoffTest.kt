package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedCramorantCountHandoffTest {
    @Test fun `reviewed count drop and cry keep their clocks and the original count stays late`() {
        val (archive, review, handoff) = fixture()
        val before = row(archive, handoff.beforeBallCountArticleId)
        val after = row(archive, handoff.afterBallCountArticleId)
        val linked = accepted(archive, review)
        assertEquals(3, (before.payload as ArchivedOpponentBattleResourceCountMeasured).visibleCount)
        assertEquals(2, (after.payload as ArchivedOpponentBattleResourceCountMeasured).visibleCount)
        assertEquals(9_497_848_245_796L, after.monotonicTimeNanos)
        assertEquals(9_474_506_135_122L, linked.visual.ballCountDropAtNanos)
        assertEquals(9_474_782_401_789L, linked.visual.faintSourceAtNanos)
        assertEquals("Cramorant", linked.visual.outgoing.speciesName)
        assertEquals("Camerupt", linked.attacker.speciesName)
        assertEquals("Jumpluff", linked.incomingIdentity.speciesName)
        assertTrue(linked.sourceArticleIds.containsAll(listOf(before.articleId, after.articleId,
            handoff.attackerBadgeArticleId, handoff.incomingBadgeArticleId, handoff.incomingEntryArticleId)))

        val original = MatchArchiveSerializer.serialize(archive)
        val model = MatchReplayModel(archive, videoReview = review)
        assertEquals(after, model.timedArticles.single { it.articleId == after.articleId })
        assertEquals(before, model.timedArticles.single { it.articleId == before.articleId })
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
    }

    @Test fun `reviewed Replay counts one faint credits only Camerupt and keeps the Jumpluff body on its own clock`() {
        val (archive, review, handoff) = fixture()
        val linked = accepted(archive, review)
        val original = MatchReplayModel(archive)
        val reviewed = MatchReplayModel(archive, videoReview = review)
        val visual = linked.visual
        val drop = visual.ballCountDropAtNanos
        val cry = visual.faintSourceAtNanos
        val lateCount = requireNotNull(row(archive, handoff.afterBallCountArticleId).monotonicTimeNanos)
        assertEquals(3, original.sceneAt(drop).opponentResources.pokeBalls)
        assertNull(original.sceneAt(drop).reviewedOpponentReplacement)
        assertTrue(cramorantFaints(original).none { it.atNanos == cry && it.lastWitnessedAttack?.ownerOnly == true })

        val marker = cramorantFaints(reviewed).single()
        val owner = requireNotNull(marker.lastWitnessedAttack)
        assertEquals(cry, marker.atNanos)
        assertEquals(cry, marker.sourceAtNanos)
        assertEquals(cry, (marker.faintTiming as ReplayFaintTiming.Cry).onset.atNanos)
        assertEquals("Camerupt", owner.attackerSpeciesName)
        assertTrue(owner.ownerOnly)
        assertNull(owner.moveName)
        assertNull(marker.finishingAttribution)
        assertNull(marker.bestGuess)
        assertTrue("KO credited to Camerupt" in marker.label)
        assertTrue(handoff.afterBallCountArticleId in marker.sourceArticleIds)
        assertTrue(reviewed.finishingAttributions.none { it.recipientSpeciesName == "Cramorant" })

        val probes = listOf(drop - 1, drop, cry, visual.bodyHiddenAtNanos, visual.emptyHpAtNanos,
            visual.badgeAtNanos - 1, visual.badgeAtNanos, visual.bannerAtNanos, visual.sendIn.spriteAtNanos - 1,
            visual.sendIn.spriteAtNanos, visual.sendIn.settledAtNanos, lateCount - 1, lateCount)
        val forward = probes.map(reviewed::sceneAt)
        assertEquals(forward, probes.asReversed().map(reviewed::sceneAt).asReversed())
        assertEquals(listOf(3) + List(probes.size - 1) { 2 }, forward.map { it.opponentResources.pokeBalls })
        assertEquals("Cramorant", reviewed.sceneAt(drop).opponentArtworkCombatant?.speciesName)
        assertFalse(reviewed.sceneAt(visual.bodyHiddenAtNanos).opponentBodyInFrame)
        assertEquals(0f, requireNotNull(reviewed.sceneAt(visual.emptyHpAtNanos).reviewedOpponentReplacement?.hp
            ?.state?.filledFraction), 0f)
        assertEquals("Cramorant", reviewed.sceneAt(visual.badgeAtNanos - 1).reviewedOpponentReplacement?.badgeSpecies)
        val badge = reviewed.sceneAt(visual.badgeAtNanos)
        assertEquals("Jumpluff", badge.reviewedOpponentReplacement?.badgeSpecies)
        assertNull(badge.opponentArtworkCombatant)
        assertTrue(reviewed.sceneAt(visual.bannerAtNanos).lifecycleAnnouncement.orEmpty().contains("Go, Jumpluff!"))
        assertFalse(reviewed.sceneAt(visual.sendIn.spriteAtNanos - 1).opponentBodyInFrame)
        assertEquals("Jumpluff", reviewed.sceneAt(visual.sendIn.spriteAtNanos).opponentArtworkCombatant?.speciesName)
        assertEquals("Jumpluff", reviewed.sceneAt(visual.sendIn.settledAtNanos).opponent?.speciesName)
    }

    @Test fun `late delivery cannot move a source-qualified handoff but missing independent support rejects it`() {
        val (archive, review, handoff) = fixture()
        val initial = accepted(archive, review)
        val after = row(archive, handoff.afterBallCountArticleId)
        val afterCrop = after.evidenceReferences.orEmpty().map { row(archive, it) }.single {
            it.monotonicTimeNanos == after.monotonicTimeNanos && it.payload is ArchivedCropCaptured
        }
        val entry = row(archive, handoff.incomingEntryArticleId)
        val announcement = entry.evidenceReferences.orEmpty().map { row(archive, it) }.single {
            it.sourceId == "ANNOUNCEMENT_WITNESS"
        }
        val delayed = archive.copy(articles = archive.articles.asReversed().map {
            if (it.articleId == after.articleId || it.articleId == entry.articleId) it.copy(recordedAt = it.recordedAt + 30_000L)
            else it
        })
        assertEquals(initial.visual.faintSourceAtNanos, accepted(delayed, review).visual.faintSourceAtNanos)
        assertEquals(cramorantFaints(MatchReplayModel(archive, videoReview = review)).single(),
            cramorantFaints(MatchReplayModel(delayed, videoReview = review)).single())

        val controls = mapOf(
            "missing native count crop" to archive.copy(articles = archive.articles.filterNot { it == afterCrop }),
            "contrary held-out count" to archive.withArticle(after.copy(payload =
                (after.payload as ArchivedOpponentBattleResourceCountMeasured).copy(visibleCount = 3))),
            "contrary native entry" to archive.withArticle(announcement.copy(payload =
                (announcement.payload as ArchivedRawText).copy(value = "Go, Tropius!"))),
            "source count after the recorded match" to archive.copy(articles = archive.articles.map {
                if (it == after || it == afterCrop) it.copy(monotonicTimeNanos = ARCHIVE_END_AT + 1L) else it
            }),
        )
        for ((reason, altered) in controls) {
            assertTrue(reason, review.checked(altered)?.opponentCountHandoffs.orEmpty().isEmpty())
            val model = MatchReplayModel(altered, videoReview = review)
            assertNull(reason, model.sceneAt(initial.visual.ballCountDropAtNanos).reviewedOpponentReplacement)
            assertTrue(reason, cramorantFaints(model).none { it.atNanos == initial.visual.faintSourceAtNanos &&
                it.lastWitnessedAttack?.ownerOnly == true })
        }
    }

    private fun accepted(archive: MatchArchive, review: ReplayVideoReview): ReplayReviewedCountHandoff =
        requireNotNull(review.checked(archive)?.opponentCountHandoffs?.singleOrNull()?.resolve(
            archive, review, GO_AT, ARCHIVE_END_AT, review.visualTime(GO_AT, null)))

    private fun row(archive: MatchArchive, id: String) = archive.articles.single { it.articleId == id }

    private fun MatchArchive.withArticle(replacement: ArchivedRealityArticle) =
        copy(articles = articles.map { if (it.articleId == replacement.articleId) replacement else it })

    private fun cramorantFaints(model: MatchReplayModel) = model.eventMarkers.filter {
        it.kind == ReplayEventMarkerKind.FAINT && it.side == "OPPONENT" && it.label.startsWith("Faint · Cramorant")
    }

    private data class Fixture(val archive: MatchArchive, val review: ReplayVideoReview, val handoff: ReplayOpponentCountHandoffReview)

    private fun fixture(): Fixture {
        val archiveFile = File(System.getenv("OVERDEX_DEC05_TURTONATOR_ARCHIVE")
            ?: "/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs/final-copy/" +
                "2026-12-05_16-33-25_e38f4bb1-3f33-47f0-97c5-cff3820c06a4.odxmatch.zip")
        val reviewFile = File(System.getenv("OVERDEX_DEC05_OPPONENT_HANDOFF_FRAGMENT")
            ?: "/mnt/overdex-backup/archives/replay-dec05-jumpluff-handoff-source-clock-20261211/opponent-handoff-fragment.json")
        assumeTrue("The original December 5 archive and independent native-video handoff review are required",
            archiveFile.isFile && reviewFile.isFile)
        val archive = archiveFile.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val handoff = Json.decodeFromString<ReplayOpponentCountHandoffReview>(reviewFile.readText())
        val review = ReplayVideoReview(archive.matchId, "00afcc9e-bb71-4cc5-8a9c-58d538b115f2",
            "7c66e2aa8e64db02e3a6bd2e4d555f05826a2c0af288cdaf112ffbc7558ef17e", 55_131_745_000L,
            opponentCountHandoffs = listOf(handoff))
        return Fixture(archive, review, handoff)
    }

    private companion object {
        const val GO_AT = 9_374_490_646_789L
        const val ARCHIVE_END_AT = 9_511_332_218_797L
    }
}
