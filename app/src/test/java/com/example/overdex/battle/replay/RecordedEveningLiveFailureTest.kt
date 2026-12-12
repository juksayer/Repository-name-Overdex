package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.battle.observation.TeamFaintTracker
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.data.BattleCalibration
import com.example.overdex.model.AnchorRegion
import com.example.overdex.ui.components.BattleHudOverlayGeometry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/** Characterizes the reported failures, not a claim that the acceptance gates pass. */
class RecordedEveningLiveFailureTest {
    @Test fun `candidate does not dock the saved off-badge Moondrop anchor`() {
        val calibration = BattleCalibration(
            opponentTeamInfoRegion = AnchorRegion(.5972222f, .059166666f, .38425925f, .05125f),
            opponentShieldsRegion = AnchorRegion(.6879167f, .08073342f, .104285724f, .029999997f),
            opponentPokeBallsRegion = AnchorRegion(.8025f, .08073342f, .17624998f, .029683247f),
            announcementRegion = AnchorRegion(.07440476f, .21341592f, .85119045f, .037508372f),
            qteProgressTextRegion = AnchorRegion(.12f, .28499997f, .76f, .054999962f),
        )
        val g = BattleHudOverlayGeometry
        val restored = g.savedFullListBox(1080, 2400, 614, 817, 415, 432, calibration, 3f)
        val optimallyAligned = g.savedFullListBox(1080, 2400, 645, 265, 415, 432, calibration, 3f)
        println("saved=$restored alreadyAligned=$optimallyAligned")
        assertEquals(BattleHudOverlayGeometry.PanelBox(614, 817, 415, 432), restored)
        assertEquals(265, optimallyAligned.top + optimallyAligned.badgeJointPx)
        assertTrue(optimallyAligned.badgeJointPx > 0)
        assertTrue(optimallyAligned.top + optimallyAligned.height < 512)
    }

    @Test fun `original publication prefixes distinguish late and unassigned faints from the fast control`() {
        val path = System.getenv("OVERDEX_EVENING_FAINT_FIXTURES")
        assumeTrue("Set OVERDEX_EVENING_FAINT_FIXTURES to the unchanged December 11 archive folder", path != null)
        val dir = File(requireNotNull(path))
        data class Case(val matchPrefix: String, val countPrefix: String, val archivedFaintPrefix: String?)
        val cases = listOf(Case("0de4d05d", "73711bc4", null), Case("3f3aa979", "ffed21f0", "e8d46c12"),
            Case("d460cbf5", "a725396b", "62399615"))
        for (case in cases) {
            val file = dir.listFiles()!!.single { it.name.endsWith(".odxmatch.zip") && case.matchPrefix in it.name }
            val archive = ZipFile(file).use { z ->
                MatchArchiveSerializer.deserialize(z.getInputStream(z.getEntry("timeline.json")).bufferedReader().readText())
            }
            assertTrue(archive.matchId.startsWith(case.matchPrefix))
            val original = archive.articles.associateBy { it.articleId }
            val count = archive.articles.single { it.articleId.startsWith(case.countPrefix) }
            val faint = case.archivedFaintPrefix?.let { prefix -> archive.articles.single { it.articleId.startsWith(prefix) } }
            val tracker = TeamFaintTracker(ActivePokemonSide.OPPONENT)
            val names = linkedMapOf<String, RealityArticle>()
            var atCount = emptySet<String>()
            for (r in archive.articles.sortedWith(compareBy({ it.recordedAt }, { it.sequenceNumber }))) {
                if (r.payload is ArchivedActivePokemonFaintedWitnessed || r.sourceId.startsWith("MATCH_END_")) continue
                val payload = r.terminalPayload() ?: continue
                val row = RealityArticle(ArticleId(r.articleId), r.perceivedAt, r.recordedAt, SourceId(r.sourceId), payload,
                    r.predecessorIds.map(::ArticleId), r.confidence, r.sequenceNumber, r.evidenceReferences,
                    MatchId(archive.matchId), r.monotonicTimeNanos)
                for (d in tracker.acceptAll(row)) {
                    if (d.sourceArticle.id.value != count.articleId) continue
                    names.putIfAbsent(d.speciesName, row)
                    val evidence = d.evidenceReferences.mapNotNull(original::get)
                    println("match=${case.matchPrefix} name=${d.speciesName} trigger=${r.articleId} " +
                        "triggerKind=${r.payload.javaClass.simpleName} afterCountMs=${r.recordedAt - count.recordedAt}")
                    println("evidence=" + evidence.joinToString { "${it.articleId.take(8)}:${it.sourceId}:${it.recordedAt - count.recordedAt}ms" })
                }
                if (r.articleId == count.articleId) atCount = tracker.currentFaintNames().toSet()
            }
            val loss = tracker.resolutions.singleOrNull { it.lossId == count.articleId }
            val archivedDelay = faint?.let { it.recordedAt - count.recordedAt }
            println("match=${case.matchPrefix} namesAtCount=$atCount countReceiptMs=${count.recordedAt-count.perceivedAt} " +
                "archivedAfterCountMs=$archivedDelay reconstructed=${names.keys} " +
                "terminalOwners=${loss?.resolvedCandidates?.map { it.speciesName }}")
            when (case.matchPrefix) {
                "0de4d05d" -> {
                    assertTrue(archive.articles.none { it.payload is ArchivedActivePokemonFaintedWitnessed })
                    assertEquals(3 to 2, requireNotNull(loss).let { it.beforeCount to it.afterCount })
                    assertEquals("Magikarp", loss.resolved?.speciesName)
                    assertEquals(setOf("Magikarp"), names.keys)
                    assertEquals(count.articleId, names.getValue("Magikarp").id.value)
                }
                "3f3aa979" -> {
                    assertTrue(requireNotNull(archivedDelay) > 19_000)
                    assertEquals("Mimikyu", (faint!!.payload as ArchivedActivePokemonFaintedWitnessed).speciesName)
                    assertEquals(setOf("Mimikyu"), names.keys)
                    assertEquals(count.articleId, names.getValue("Mimikyu").id.value)
                }
                "d460cbf5" -> {
                    assertTrue(requireNotNull(archivedDelay) in 0..5000)
                    assertEquals("Kyogre", (faint!!.payload as ArchivedActivePokemonFaintedWitnessed).speciesName)
                    assertEquals(setOf("Kyogre"), names.keys)
                    assertEquals(count.articleId, names.getValue("Kyogre").id.value)
                }
            }
        }
    }
}
