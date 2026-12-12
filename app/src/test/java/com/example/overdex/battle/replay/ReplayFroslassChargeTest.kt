package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test

class ReplayFroslassChargeTest {
    private val archive by lazy {
        GZIPInputStream(javaClass.getResourceAsStream("/replay/nov21-froslass-timeline.json.gz")!!).bufferedReader()
            .use { MatchArchiveSerializer.deserialize(it.readText()) }
    }
    private val banner = ReplayEndingAnnouncement("eadf4d1e-5ff8-30ad-9f34-bc364d513a86", "Hydreigon used Brutal Swing!")
    private fun model(rows: List<ArchivedRealityArticle>, readings: List<ReplayEndingAnnouncement> = listOf(banner)) =
        MatchReplayModel(archive.copy(articles = rows), chargedMovesBySpeciesName = mapOf(
            "Hydreigon" to listOf(Move("Brutal Swing", PokemonType.DARK, 55, 35, false))),
            recoveredEndingAnnouncements = readings)

    @Test fun finalCastLandsAndReceivesOneCryTimedFaint() {
        val impact = archive.articles.single { it.articleId == "d058b1f2-0a72-444e-a2bc-3f5564b621c5" }
        val laterFrame = impact.copy(articleId = "next-frame", monotonicTimeNanos = impact.monotonicTimeNanos!! + 33_000_000L)
        for (rows in listOf(archive.articles, archive.articles.reversed(), archive.articles + laterFrame)) {
            val m = model(rows)
            assertNull(m.matchEndNanos)
            val markers = m.eventMarkers.filter { it.finishingAttribution?.recipientSpeciesName == "Froslass" }
            val faint = markers.single { it.kind == ReplayEventMarkerKind.FAINT }
            val charge = markers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE }
            val link = faint.finishingAttribution as ReplayFinishingChargeAssociation
            assertEquals(link, charge.finishingAttribution)
            assertEquals("Hydreigon", link.attackerSpeciesName)
            assertEquals("Brutal Swing", link.moveName)
            assertTrue(banner.cropArticleId in link.moveArticleIds)
            assertEquals(60.805, (link.landingAtNanos - m.matchStartNanos!!) / 1e9, .001)
            assertEquals(61.619, (faint.atNanos - m.matchStartNanos!!) / 1e9, .001)
            val hit = m.sceneAt(link.landingAtNanos)
            assertTrue(hit.chargedMoveActions.any { it.finishingAssociation == link && it.progress == 1f })
            assertFalse(hit.opponent!!.isFainted)
            assertTrue(m.sceneAt(faint.atNanos).opponent!!.isFainted)
            assertEquals(hit, m.sceneAt(link.landingAtNanos))
        }
    }
    @Test fun missingEvidenceAndSurvivingOpponentWithholdCredit() {
        val rows = archive.articles
        fun noCredit(m: MatchReplayModel) = assertFalse(m.finishingChargeAssociations.any { it.recipientSpeciesName == "Froslass" })
        noCredit(model(rows, emptyList()))
        val cry = rows.single { it.articleId == "cf5ae72a-ed27-4144-b346-0c0564633b6f" }
        noCredit(model(rows - cry))
        val badge = rows.single { (it.payload as? ArchivedOpponentBattleResourceCountMeasured)?.let { p ->
            p.resource == "POKE_BALLS" && p.visibleCount == 1 } == true }
        noCredit(model(rows - badge + badge.copy(payload = (badge.payload as ArchivedOpponentBattleResourceCountMeasured).copy(visibleCount = 2))))
        val otherHit = rows.first { (it.payload as? ArchivedFastMoveUseObserved)?.attackingSide == "PLAYER" }
        noCredit(model(rows + otherHit.copy(articleId = "another-hit", monotonicTimeNanos = cry.monotonicTimeNanos!! - 1)))
        noCredit(model(rows - cry + cry.copy(payload = (cry.payload as ArchivedBattleCryLocalized).copy(speciesId = 635))))
        val before = rows.single { it.articleId == "d058b1f2-0a72-444e-a2bc-3f5564b621c5" }
        val bar = before.payload as ArchivedCompleteHpBarObserved
        noCredit(model(rows + before.copy(articleId = "survives", monotonicTimeNanos = cry.monotonicTimeNanos!! - 1,
            payload = bar.copy(status = "LIVE_COLOR", liveColumns = 1))))
        noCredit(model(rows + cry.copy(articleId = "blocked", sourceId = "ANNOUNCEMENT_WITNESS", payload = ArchivedRawText("Blocked!"))))
    }
}
