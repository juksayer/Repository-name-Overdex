package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedNonFinalDrainPunchCreditTest {
    @Test fun `a sided departure and damage trail credit the named charge without measured zero HP`() {
        val path = System.getenv("OVERDEX_NONFINAL_DRAIN_REVIEW")
        assumeTrue("Point OVERDEX_NONFINAL_DRAIN_REVIEW to the saved c3a18fd7 archive", path != null)
        val file = File(requireNotNull(path))
        val archive = ZipFile(file).use {
            MatchArchiveSerializer.deserialize(it.getInputStream(it.getEntry("timeline.json")).bufferedReader().readText())
        }
        assertEquals("c3a18fd7-3c0f-42fa-81b6-e1bd8180c6f8", archive.matchId)
        val review = Json.decodeFromString<ReplayReviewEvidence>(file.resolveSibling("prepared-review.json").readText())
        fun model(a: MatchArchive, r: ReplayReviewEvidence = review) = MatchReplayModel(a,
            archivedCropIdentities = r.identities, audioRecovery = r.audio, impactEvidence = r.impact,
            lastOpponentFastEvidence = r.fastFinish, retainedSliverEvidence = r.retainedSliverEvidence,
            recoveredEndingAnnouncements = r.endingReview.announcements, endingDarkCropIds = r.endingReview.darkCropIds,
            shieldPanelReadings = r.endingReview.shieldPanels)
        fun faint(m: MatchReplayModel) = m.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Sealeo" in it.label }
        val base = model(archive)
        val marker = faint(base)
        val link = requireNotNull(marker.finishingAttribution) {
            "Missing Sealeo credit: " + base.faintDecision(marker)
        } as ReplayFinishingChargeAssociation
        assertEquals("Quagsire", link.attackerSpeciesName)
        assertEquals("Drain Punch", link.moveName)
        assertEquals(ReplayFinishingEvidence.COUNT_CHARGE_DEPARTURE, link.basis)
        assertNull(link.reception)
        assertTrue(link.impactSupportArticleIds.any { it.startsWith("3e688b60-") })
        assertTrue(link.departedBy?.articleId?.startsWith("505d5657-") == true)
        assertEquals("Drain Punch", faint(model(archive, ReplayReviewEvidence())).finishingAttribution?.moveName)

        fun without(vararg prefixes: String) =
            archive.copy(articles = archive.articles.filterNot { a -> prefixes.any(a.articleId::startsWith) })
        for (prefix in listOf("505d5657-", "3e688b60-", "b8ee09c6-", "c9697396-")) {
            assertNull("Credit without $prefix", faint(model(without(prefix))).finishingAttribution)
        }
        val shield = archive.articles.single { it.articleId.startsWith("c9697396-") }
        val blocked = shield.copy(payload = (shield.payload as ArchivedOpponentBattleResourceCountMeasured).copy(visibleCount = 1))
        assertNull(faint(model(archive.copy(articles = archive.articles - shield + blocked))).finishingAttribution)
        val drop = archive.articles.single { it.articleId.startsWith("e32d3f9d-") }
        val livingSwitch = archive.copy(articles = archive.articles.map { a ->
            val p = a.payload as? ArchivedOpponentBattleResourceCountMeasured
            if (p?.resource == "POKE_BALLS" && p.visibleCount == 1)
                a.copy(payload = p.copy(visibleCount = 2)) else a
        })
        assertFalse(model(livingSwitch).finishingChargeAssociations.any { it.recipientSpeciesName == "Sealeo" })
        val damaged = archive.articles.single { it.articleId.startsWith("3e688b60-") }
        assertTrue(base.faintDecision(marker)?.entries?.any {
            it.description.contains("KO inferred from the damage trail")
        } == true)
        val otherUse = archive.articles.first { (it.payload as? ArchivedFastMoveUseObserved)?.attackingSide == "PLAYER" }
        val competing = otherUse.copy(articleId = "test-competing-fast-use",
            monotonicTimeNanos = link.moveSourceAtNanos + 350_000_000L)
        assertNull(faint(model(archive.copy(articles = archive.articles + competing))).finishingAttribution)
        val noResult = archive.copy(articles = archive.articles.filterNot { it.payload is ArchivedMatchEnded })
        assertFalse(model(noResult).finishingChargeAssociations.any { it.recipientSpeciesName == "Sealeo" })
        assertTrue(damaged.monotonicTimeNanos!! < drop.monotonicTimeNanos!!)
    }
}
