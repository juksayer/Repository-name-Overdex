package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedNonFinalKoChainTest {
    private fun archive(id: String): MatchArchive {
        val directory = System.getenv("OVERDEX_POST_CREDIT")
        assumeTrue("Set OVERDEX_POST_CREDIT to the directory with both original match archives", directory != null)
        val file = File(requireNotNull(directory)).listFiles()!!.single { id in it.name && it.name.endsWith(".zip") }
        return ZipFile(file).use {
            MatchArchiveSerializer.deserialize(it.getInputStream(it.getEntry("timeline.json")).bufferedReader().readText())
        }
    }

    @Test fun `three to two names the finishing charge with count and independent damage evidence`() {
        val recorded = archive("eb4c06a4")
        fun mark(a: MatchArchive) = MatchReplayModel(a).eventMarkers.single {
            it.kind == ReplayEventMarkerKind.FAINT && "Clefable" in it.label
        }
        val credit = requireNotNull(mark(recorded).finishingAttribution)
        assertEquals("Rock Tomb", credit.moveName)
        assertEquals("Camerupt", credit.attackerSpeciesName)
        assertEquals(ReplayFinishingEvidence.COUNT_CHARGE_DEPARTURE, credit.basis)
        assertNull(credit.reception)
        // The solid charged frame is optional if the trail, cry and count agree.
        val noEmpty = recorded.copy(articles = recorded.articles.filterNot {
            it.articleId.startsWith("7a19584f-") || it.articleId.startsWith("71147637-")
        })
        assertEquals("Rock Tomb", mark(noEmpty).finishingAttribution?.moveName)
        val shield = recorded.articles.single { it.articleId.startsWith("8860cd8c-") }
        val changed = shield.copy(payload = (shield.payload as ArchivedOpponentBattleResourceCountMeasured).copy(visibleCount = 1))
        assertNull(mark(recorded.copy(articles = recorded.articles - shield + changed)).finishingAttribution)
        val noDeparture = recorded.copy(articles = recorded.articles.filterNot { it.articleId.startsWith("df51653c-") })
        assertNull(mark(noDeparture).finishingAttribution)
    }

    @Test fun `two to one uses a late badge to assign consistent HP to the replacement`() {
        val recorded = archive("79e0b5a3")
        fun marks(a: MatchArchive) = MatchReplayModel(a).eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT }
        val mark = marks(recorded).single { "Murkrow" in it.label }
        assertEquals("OPPONENT", mark.side)
        assertEquals("Dragon Pulse", mark.finishingAttribution?.moveName)
        assertEquals("Turtonator", mark.finishingAttribution?.attackerSpeciesName)
        assertEquals(ReplayFinishingEvidence.COUNT_CHARGE_DEPARTURE, mark.finishingAttribution?.basis)
        assertNull(mark.finishingAttribution?.reception)
        assertTrue(mark.faintTiming is ReplayFaintTiming.Window)
        val shield = recorded.articles.single { it.articleId.startsWith("a16d2c1f-") }
        val changedShield = shield.copy(payload = (shield.payload as ArchivedOpponentBattleResourceCountMeasured).copy(visibleCount = 0))
        val blocked = recorded.copy(articles = recorded.articles - shield + changedShield)
        assertNull(marks(blocked).single { "Murkrow" in it.label }.finishingAttribution)
        assertTrue(mark.sourceArticleIds.any { it.startsWith("a6050ff7-") })
        assertTrue(mark.sourceArticleIds.any { it.startsWith("e0fa4e75-") })
        assertTrue(mark.sourceArticleIds.any { it.startsWith("b1e94c87-") })
        assertTrue(mark.sourceArticleIds.any { it.startsWith("e77b6d51-") })
        assertFalse(marks(recorded).any { it.label.contains("Unknown") })
        for (id in listOf("e0fa4e75-", "5b432f39-", "2c97e62c-")) {
            val changed = recorded.copy(articles = recorded.articles.filterNot { it.articleId.startsWith(id) })
            assertTrue("Expected an unnamed faint without $id", marks(changed).any { "Unknown" in it.label })
        }
        val early = recorded.articles.single { it.articleId.startsWith("e0fa4e75-") }.monotonicTimeNanos!! - 30_000_000L
        val hp = recorded.articles.single { it.articleId.startsWith("b1e94c87-") }
        val living = hp.copy(articleId = "test-earlier-living-hp", monotonicTimeNanos = early)
        assertTrue(marks(recorded.copy(articles = recorded.articles + living)).any { "Unknown" in it.label })
    }
}
