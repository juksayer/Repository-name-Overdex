package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedPlayerChargeButtonFillHeightMeasured
import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.inference.FastMoveUseEvidence
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedPlayerQteAfterBlockTest {
    private fun originalArchive() = run {
        val source = File(System.getenv("OVERDEX_NOV22_MOONDROP_ARCHIVE")
            ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426/2026-11-22_14-26-37_dc17f020-bf69-4bf4-b1af-f2dcf1aba095.odxmatch.zip")
        assumeTrue("The original November 22 Moondrop archive is required", source.isFile)
        source.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
    }

    @Test fun `a native block and named release bound the missing first Aerial Ace preparation`() {
        val archive = originalArchive()
        fun prepare(rows: List<ArchivedRealityArticle>, stablePair: Boolean = true) =
            ReplayChargeTransitions(rows) { null }.estimatePlayerAfterBlock(RELEASE_AT, setOf(RELEASE),
                PREVIOUS_RELEASE_AT, BLOCK_AT) { stablePair }

        val from = 36_711_944_460_418L
        val firstUnavailable = 36_713_497_363_495L
        val release = requireNotNull(prepare(archive.articles))
        assertEquals(from..firstUnavailable, release.possibleStartNanos)
        assertEquals(GO + 98_941_529_083L, release.displayAtNanos)
        assertTrue(release.displayAtNanos - GO in 98_583_378_001L..99_011_089_000L)
        assertTrue(release.sourceArticleIds.containsAll(setOf(RELEASE, BLOCK, BLOCK_CROP, FIRST_RIM)))
        assertFalse(archive.articles.any { isReplayGetReadyCue(it) && it.monotonicTimeNanos in release.possibleStartNanos })
        assertEquals(release, prepare(archive.articles.asReversed()))

        assertNull(prepare(archive.articles, stablePair = false))
        assertNull(prepare(archive.articles.filterNot { it.articleId == BLOCK }))
        assertNull(prepare(archive.articles.filterNot { it.articleId == BLOCK_CROP }))
        assertNull(prepare(archive.articles.filterNot { it.articleId == RELEASE }))
        assertNull(prepare(archive.articles.filterNot { it.sourceId == "PLAYER_CHARGE_BUTTON_FILL_HEIGHT_WITNESS" }))

        val rim = archive.articles.single { it.articleId == FIRST_RIM }
        val early = rim.copy(articleId = "test-early-native", monotonicTimeNanos = GO + 99_000_000_000L)
        assertNull(prepare(archive.articles + early.copy(sourceId = "ANNOUNCEMENT_WITNESS", payload = ArchivedRawText("Get Ready!"))))
        assertNull(prepare(archive.articles + early.copy(payload = ArchivedScreenIgnoredByUser)))

        val visible = (rim.payload as ArchivedPlayerChargeButtonFillHeightMeasured).copy(
            status = "UNKNOWN_SEPARATOR", centerX = 140, centerY = 110, radius = 55)
        val clearControls = listOf(1, 2).map { slot ->
            early.copy(articleId = "test-visible-rim-$slot", payload = visible.copy(slot = slot))
        }
        assertNull(prepare(archive.articles + clearControls))
        val supportedAttack = archive.articles.first { row ->
            val use = row.payload as? ArchivedFastMoveUseObserved
            use != null && FastMoveUseEvidence.establishesUse(use.evidenceKinds)
        }
        assertNull(prepare(archive.articles + supportedAttack.copy(articleId = "test-fast-move", monotonicTimeNanos = early.monotonicTimeNanos)))
    }

    @Test fun `normal Moondrop Replay carries first Aerial Ace preparation without a separate review`() {
        val archive = originalArchive()
        val replay = MatchReplayModel(archive)
        val queryAt = GO + 99_011_089_000L
        val frame = replay.sceneAt(queryAt)
        val preparation = frame.chargedMoveActions.single { it.side == "PLAYER" && it.moveName == "Aerial Ace" }
        assertEquals(ReplayChargePhase.CHARGING, preparation.phase)
        assertTrue("ESTIMATED_QTE_AFTER_CONFIRMED_BLOCK" in preparation.evidenceKinds)
        assertFalse(frame.announcement.orEmpty().contains("Get Ready", ignoreCase = true))
        val releases = replay.eventMarkers.filter {
            it.side == "PLAYER" && it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
                it.label.startsWith("Charged move · Aerial Ace")
        }
        assertEquals(listOf(RELEASE_AT, 36_746_121_151_497L), releases.map { it.sourceAtNanos })
        val released = replay.sceneAt(RELEASE_AT + 1).chargedMoveActions.single { it.side == "PLAYER" && it.moveName == "Aerial Ace" }
        assertEquals(ReplayChargePhase.STRIKING, released.phase)
        assertEquals(RELEASE_AT, released.startedAtNanos)
        assertEquals(frame.chargedMoveActions, replay.sceneAt(queryAt).chargedMoveActions)
        assertEquals(frame.announcement, replay.sceneAt(queryAt).announcement)
    }

    companion object {
        private const val GO = 36_613_779_382_873L
        private const val RELEASE_AT = 36_721_444_460_418L
        private const val PREVIOUS_RELEASE_AT = 36_711_462_782_572L
        private const val BLOCK_AT = 36_711_270_321_726L
        private const val RELEASE = "759af823-dbac-47f6-9f41-c3218b122323"
        private const val BLOCK = "ccb9196f-a691-48f5-bab2-bac2e3827915"
        private const val BLOCK_CROP = "1f933f49-3a54-3680-b3f1-5aa1934fed03"
        private const val FIRST_RIM = "1c014ee4-7d35-413c-ad74-17e4a09b421a"
    }
}
