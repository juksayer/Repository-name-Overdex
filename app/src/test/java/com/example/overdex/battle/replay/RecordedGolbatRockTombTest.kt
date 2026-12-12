package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedGolbatRockTombTest {
    @Test fun finalRockTombKeepsItsArchivedGolbatCredit() {
        val file = File(System.getenv("OVERDEX_GOLBAT_ROCK_TOMB")
            ?: "/mnt/overdex-backup/archives/2026-12-01-moondrop-rock-tomb/2026-12-01_22-02-30_57530f50-20b9-4154-9a11-36dd8056f266.odxmatch.zip")
        assumeTrue("Saved Golbat match unavailable", file.isFile)
        val archive = ZipFile(file).use { zip ->
            MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().readText())
        }
        val release = archive.articles.single { it.articleId.startsWith("ed462bed") }
        val nearImpact = archive.articles.single { it.articleId.startsWith("63f0dcec") }
        val preImpactHp = archive.articles.single { it.articleId.startsWith("feace18b") }
        val original = MatchArchiveSerializer.serialize(archive)
        val model = MatchReplayModel(archive)
        val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && it.label.contains("Golbat") }
        val link = requireNotNull(faint.finishingAttribution)
        assertEquals("Rock Tomb", link.moveName)
        assertEquals("Camerupt", link.attackerSpeciesName)
        assertEquals("Golbat", link.recipientSpeciesName)
        assertEquals(release.monotonicTimeNanos, link.moveSourceAtNanos)
        assertEquals(release.monotonicTimeNanos, faint.sourceAtNanos)
        assertTrue(link.landingAtNanos > preImpactHp.monotonicTimeNanos!!)
        val sources = model.eventSources(faint)
        assertTrue(sources.any { it.id == nearImpact.articleId })
        val burst = archive.articles.single { it.articleId.startsWith("09714ef7") }
        assertTrue("Retained departure sequence must support the credit without a cry",
            sources.any { it.id == burst.articleId })
        assertTrue(model.faintDecision(faint)!!.entries.any { "departure burst" in it.description &&
            burst.articleId in it.sourceArticleIds })
        val noBurst = MatchReplayModel(archive.copy(articles = archive.articles.filterNot {
            it.payload is ArchivedTerminalParticleObservations
        }))
        val fallback = noBurst.finishingChargeAssociations.single { it.moveName == "Rock Tomb" }
        assertTrue(nearImpact.articleId in fallback.evidenceArticleIds)
        assertFalse(burst.articleId in fallback.evidenceArticleIds)
        assertEquals(link, model.sceneAt(faint.atNanos).opponent?.finishingChargeAssociation)
        assertEquals(original, MatchArchiveSerializer.serialize(archive))

        fun stillCredits(rows: List<ArchivedRealityArticle>) = MatchReplayModel(archive.copy(articles = rows))
            .finishingChargeAssociations.any { it.moveName == "Rock Tomb" && it.recipientSpeciesName == "Golbat" }
        assertFalse(stillCredits(archive.articles - nearImpact))
        val after = preImpactHp.copy(articleId = "test-later-survival",
            monotonicTimeNanos = link.landingAtNanos + 100_000_000L)
        assertFalse(stillCredits(archive.articles + after))
        val blocked = nearImpact.copy(articleId = "test-blocked-rock-tomb",
            sourceId = "OPPONENT_HP_EFFECTIVENESS_TEXT_WITNESS",
            monotonicTimeNanos = nearImpact.monotonicTimeNanos!! - 1,
            payload = ArchivedRawText("BLOCKED!"))
        assertFalse(stillCredits(archive.articles + blocked))
    }
}
