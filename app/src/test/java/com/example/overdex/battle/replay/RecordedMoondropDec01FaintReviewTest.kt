package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.inference.*
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.battle.observation.TeamFaintTracker
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class RecordedMoondropDec01FaintReviewTest {
    @Test fun `saved faint publication and completed replay reviewed independently`() {
        val path = System.getenv("OVERDEX_DEC01_MOONDROP_REVIEW")
        assumeTrue("Set OVERDEX_DEC01_MOONDROP_REVIEW to the original 245a875b archive", path != null)
        val archive = ZipFile(File(requireNotNull(path))).use { file ->
            MatchArchiveSerializer.deserialize(file.getInputStream(file.getEntry("timeline.json")).bufferedReader().readText())
        }
        assertEquals("245a875b-36ae-47b8-8306-b6ee56903c5b", archive.matchId)
        val source = archive.articles.mapNotNull { row ->
            val payload = row.terminalPayload() ?: return@mapNotNull null
            RealityArticle(ArticleId(row.articleId), row.perceivedAt, row.recordedAt, SourceId(row.sourceId), payload,
                row.predecessorIds.map(::ArticleId), row.confidence, row.sequenceNumber, row.evidenceReferences,
                MatchId(archive.matchId), row.monotonicTimeNanos)
        }
        val histories = ActivePokemonSide.entries.associateWith { LiveTeamLossHistory(it) }
        val tracker = ActivePokemonSide.entries.associateWith { TeamFaintTracker(it, histories.getValue(it)) }
        val emissions = source.sortedBy { it.recordedAt }.flatMap { row -> tracker.values.flatMap { it.acceptAll(row) } }
        val savedBallLoss = histories.getValue(ActivePokemonSide.OPPONENT).resolutions
            .single { it.beforeCount == 2 && it.afterCount == 1 }
        assertEquals("be5b65b9-ace6-4c14-bf97-157041639c62", savedBallLoss.lossId)
        val markers = MatchReplayModel(archive).eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT }
        val final = markers.single { it.label.contains("Vaporeon") }
        assertEquals("OPPONENT", final.side)
        assertEquals("Play Rough", final.finishingAttribution?.moveName)
        assertEquals("Azumarill", final.finishingAttribution?.attackerSpeciesName)
        assertEquals("Sealeo", savedBallLoss.resolved?.speciesName)
        val liveSealeo = emissions.single { it.speciesName == "Sealeo" }
        assertEquals(savedBallLoss.lossId, liveSealeo.sourceArticle.id.value)
        val sealeo = markers.single { it.label.contains("Sealeo") }
        assertEquals("OPPONENT", sealeo.side)
        println("Recovered Sealeo marker: " + sealeo.label)
        assertTrue(markers.none { it.label.contains("Unknown") })
        val entrance = archive.articles.single { it.articleId.startsWith("8fec0343-") }
        assertTrue(entrance.articleId in savedBallLoss.evidenceReferences)
        assertTrue(entrance.articleId in sealeo.sourceArticleIds)

        fun secondLoss(input: MatchArchive) = ReplayTeamLossProjection(input)
            .resolutionsByArticleId.values.singleOrNull { it.lossId == savedBallLoss.lossId }
        // The later name alone cannot make earlier side-only HP change ownership.
        assertNull(secondLoss(archive.copy(articles = archive.articles - entrance)))
        val survivorBar = archive.articles.first { row ->
            row.articleId.startsWith("067c1cb8-") && row.payload is ArchivedActiveHpBarMeasured
        }
        // A genuine reading before the replacement cry is still allowed to veto
        // the stale-name correction. Do not black out the whole post-count window.
        val beforeEntrance = survivorBar.copy(articleId = "control-genuine-early-hp",
            monotonicTimeNanos = requireNotNull(entrance.monotonicTimeNanos) - 200_000_000L)
        assertNull(secondLoss(archive.copy(articles = archive.articles + beforeEntrance)))
        assertEquals(listOf("Sneasel", "Vaporeon"), archive.articles.mapNotNull {
            (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.speciesName
        })
    }
}
