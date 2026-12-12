package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedAttackIncoming
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchiveSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordedShieldOutcomeCropTest {
    @Test fun `the original Pixel outcome image enters panel inspection without typed energy`() {
        val evidence = ReplayVisibleShield.outcomeShieldEvidence(rows)
        assertEquals(setOf(OUTCOME_ID), evidence.keys)
        val support = requireNotNull(evidence[OUTCOME_ID])
        assertEquals(BLOCK_ID, support.block.articleId)
        assertEquals(RELEASE_ID, support.charge.articleId)
        assertEquals(BANNER_ID, support.banner.articleId)
        assertEquals(ANNOUNCEMENT_ID, support.announcementCrop.articleId)
        assertEquals(606_094_436L, time(OUTCOME_ID) - time(RELEASE_ID))
        val candidate = ReplayVisibleShield.candidates(rows).single { it.row.articleId == OUTCOME_ID }
        assertEquals(article(OUTCOME_ID), candidate.row)
        assertNull(candidate.bar)
        assertFalse(ReplayVisibleShield.eligible(candidate.row))
    }

    @Test fun `an approximate raw word or a processed-only exact word cannot admit another outcome crop`() {
        assertNoOutcome(OUTCOME_ID, rows.filterNot { it.articleId == BLOCK_ID })
        assertNoOutcome(EARLIER_OUTCOME_ID, rows)
        assertNoOutcome(EFFECTIVE_OUTCOME_ID, rows)
        val changed = rows.map { row ->
            if (row.articleId != BLOCK_ID) row
            else {
                val text = row.payload as ArchivedRawText
                val ocr = requireNotNull(text.ocr)
                row.copy(payload = text.copy(ocr = ocr.copy(treatment = "WHITE_TEXT_210_PADDED")))
            }
        }
        assertNoOutcome(OUTCOME_ID, changed)
    }

    @Test fun `matching text must refer directly to its original same-clock image`() {
        val otherClock = rows.map { row ->
            if (row.articleId == BLOCK_ID) row.copy(monotonicTimeNanos = time(BLOCK_ID) + 1) else row
        }
        assertNoOutcome(OUTCOME_ID, otherClock)
        val noLink = rows.map { row ->
            if (row.articleId == BLOCK_ID) row.copy(evidenceReferences = emptyList()) else row
        }
        assertNoOutcome(OUTCOME_ID, noLink)
        val otherMatch = rows.map { row ->
            if (row.articleId == BLOCK_ID) row.copy(matchId = "other-match") else row
        }
        assertNoOutcome(OUTCOME_ID, otherMatch)
    }

    @Test fun `a charge announcement needs both the original typed release and preserved banner crop`() {
        for (missing in listOf(RELEASE_ID, BANNER_ID, ANNOUNCEMENT_ID)) {
            assertNoOutcome(OUTCOME_ID, rows.filterNot { it.articleId == missing })
        }
        val unlinkedBanner = rows.map { row ->
            if (row.articleId == BANNER_ID) row.copy(evidenceReferences = emptyList()) else row
        }
        assertNoOutcome(OUTCOME_ID, unlinkedBanner)
        val wrongTimeBanner = rows.map { row ->
            if (row.articleId == ANNOUNCEMENT_ID) row.copy(monotonicTimeNanos = time(ANNOUNCEMENT_ID) + 1)
            else row
        }
        assertNoOutcome(OUTCOME_ID, wrongTimeBanner)
    }

    @Test fun `a competing release or new preparation makes the outcome ambiguous`() {
        val between = (time(RELEASE_ID) + time(OUTCOME_ID)) / 2
        val competing = article(RELEASE_ID).copy(articleId = "competing-release", monotonicTimeNanos = between)
        assertNoOutcome(OUTCOME_ID, rows + competing)
        val warning = competing.copy(articleId = "second-incoming", sourceId = "ATTACK_INCOMING_WITNESS",
            payload = ArchivedAttackIncoming)
        assertNoOutcome(OUTCOME_ID, rows + warning)
    }

    @Test fun `the first few images per release fit within the outcome inspection budget`() {
        val multiple = (0 until 33).flatMap { episode ->
            val chargeAt = time(RELEASE_ID) + episode * 5_000_000_000L
            val release = article(RELEASE_ID).copy(articleId = "release-$episode", monotonicTimeNanos = chargeAt,
                evidenceReferences = listOf("banner-$episode"))
            val banner = article(BANNER_ID).copy(articleId = "banner-$episode", monotonicTimeNanos = chargeAt,
                evidenceReferences = listOf("announcement-$episode"))
            val announcement = article(ANNOUNCEMENT_ID).copy(articleId = "announcement-$episode", monotonicTimeNanos = chargeAt)
            val outcomes = (0..3).flatMap { index ->
                val at = chargeAt + 500_000_000L + index
                val cropId = "outcome-$episode-$index"
                listOf(article(OUTCOME_ID).copy(articleId = cropId, monotonicTimeNanos = at),
                    article(BLOCK_ID).copy(articleId = "block-$episode-$index", monotonicTimeNanos = at,
                        evidenceReferences = listOf(cropId)))
            }
            listOf(release, banner, announcement) + outcomes
        }
        val candidates = ReplayVisibleShield.candidates(multiple).map { it.row.articleId }
        assertEquals(32, candidates.size)
        assertEquals(listOf("outcome-0-0", "outcome-0-1", "outcome-0-2"), candidates.take(3))
        assertFalse("outcome-0-3" in candidates)
        assertFalse("outcome-32-0" in candidates)
    }

    @Test fun `ordinary shield-crop eligibility survives while invalid outcome crop geometry is excluded`() {
        val ordinary = rows.first { row ->
            (row.payload as? ArchivedCropCaptured)?.cropName == "OpponentTerminalVisualCrop"
        }
        assertTrue(ReplayVisibleShield.eligible(ordinary))
        val invalid = rows.map { row ->
            if (row.articleId != OUTCOME_ID) row
            else row.copy(payload = (row.payload as ArchivedCropCaptured).copy(cropLeft = -1))
        }
        assertNoOutcome(OUTCOME_ID, invalid)
        assertNotNull(ReplayVisibleShield.outcomeShieldEvidence(rows)[OUTCOME_ID])
    }

    private fun assertNoOutcome(id: String, source: List<ArchivedRealityArticle>) {
        assertFalse(id in ReplayVisibleShield.outcomeShieldEvidence(source))
        assertTrue(ReplayVisibleShield.candidates(source).none { it.row.articleId == id })
    }

    private fun article(id: String) = rows.single { it.articleId == id }
    private fun time(id: String) = requireNotNull(article(id).monotonicTimeNanos)

    private companion object {
        // These are original Pixel Timeline rows and archive image references.
        val rows by lazy {
            val source = requireNotNull(RecordedShieldOutcomeCropTest::class.java
                .getResource("/replay/nov22-pixel-shield-outcome.json"))
            MatchArchiveSerializer.deserialize(source.readText()).articles
        }
        const val OUTCOME_ID = "1d2270ab-c764-4b1d-ba9e-e01cb3204f32"
        const val BLOCK_ID = "8bad85d9-ebe8-463f-bd0e-84e27111f699"
        const val RELEASE_ID = "015da53e-057e-48d1-bafa-064c85140193"
        const val BANNER_ID = "f2539839-f20c-45b8-8276-30c6842f464a"
        const val ANNOUNCEMENT_ID = "5ece02fc-5e7c-36e7-95a6-1b1a9649ed8a"
        const val EFFECTIVE_OUTCOME_ID = "282540c8-0aeb-4ca2-8491-26869af7200e"
        const val EARLIER_OUTCOME_ID = "e1aa725f-20d5-4a5f-aa26-517f193b4c36"
    }
}
