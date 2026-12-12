package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedFinalSeviperDepartureTest {
    @Test fun `late badge and two separated cries name Seviper without empty HP or result`() {
        val dir = System.getenv("OVERDEX_POST_CREDIT")
        assumeTrue("Set OVERDEX_POST_CREDIT to the saved Seviper match directory", dir != null)
        val file = File(requireNotNull(dir)).listFiles()!!.single { "79e0b5a3" in it.name && it.name.endsWith(".odxmatch.zip") }
        val archive = ZipFile(file).use {
            MatchArchiveSerializer.deserialize(it.getInputStream(it.getEntry("timeline.json")).bufferedReader().readText())
        }
        val reduced = archive.copy(articles = archive.articles.filterNot {
            when (val p = it.payload) {
                is ArchivedMatchEnded, is ArchivedTerminalParticleObservations, is ArchivedFinishingHitCredited -> true
                is ArchivedActiveHpBarMeasured -> p.filledFraction == 0f
                is ArchivedOpponentBattleResourceCountMeasured -> p.visibleCount == 0
                else -> false
            }
        })
        val model = MatchReplayModel(reduced)
        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && it.label.contains("Seviper") }
        assertTrue(marker.sourceArticleIds.any { it.startsWith("f7ccffa8-") })
        assertTrue(marker.sourceArticleIds.any { it.startsWith("e0fa4e75-") })
        assertNull(marker.finishingAttribution)
        val missing = reduced.copy(articles = reduced.articles.filterNot { it.articleId.startsWith("e0fa4e75-") })
        assertTrue(MatchReplayModel(missing).eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT && it.label.contains("Seviper") })
    }
}
