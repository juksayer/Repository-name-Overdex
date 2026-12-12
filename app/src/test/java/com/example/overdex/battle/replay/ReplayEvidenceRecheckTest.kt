package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReplayEvidenceRecheckTest {
    @Test fun selectedFaintRechecksItsBoundedSourceWindowWithoutRewritingSavedCredit() {
        val file = File(System.getenv("OVERDEX_GOLBAT_ROCK_TOMB")
            ?: "/mnt/overdex-backup/archives/2026-12-01-moondrop-rock-tomb/2026-12-01_22-02-30_57530f50-20b9-4154-9a11-36dd8056f266.odxmatch.zip")
        assumeTrue("Saved Golbat match unavailable", file.isFile)
        val hash = ReplayRetainedAudioRecovery.sha(file.readBytes())
        val archive = MatchArchivePackageReader.read(file.inputStream())
        val model = MatchReplayModel(archive)
        val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Golbat" in it.label }
        val window = ReplayEvidenceRecheck.window(faint, model.matchStartNanos!!, model.matchEndNanos)
        assertTrue(faint.finishingAttribution!!.moveSourceAtNanos in window)
        assertTrue(window.last - window.first <= 12_000_000_000L)
        val clips = ReplayRetainedAudioRecovery.selectedArticles(archive, window, includeOverlap = true)
        assertTrue("Saved exchange includes targeted audio", clips.isNotEmpty())
        val report = ReplayEvidenceRecheck.report(archive, faint.side, window, ReplayEndingReview(),
            ReplayRetainedSliverEvidence(), ReplayAudioRecovery(), emptyMap(), ReplayRecheckCoverage(0), ReplayRecheckCoverage(0))
        assertTrue(report.findings.all { it.atNanos in window })
        assertTrue("Retained collapse is recovered separately from pixels: window=$window, marker=$faint",
            report.findings.any { "recorded particle measurements" in it.description })
        val bytes = ByteArrayOutputStream().also {
            MatchArchivePackageWriter.write(archive.forExport(MatchArchiveExportMode.TIMELINE_ONLY), it)
        }.toByteArray()
        val timelineOnly = MatchArchivePackageReader.read(bytes.inputStream())
        val unavailable = runBlocking { ReplayEvidenceRecheck.readSaved(timelineOnly, faint, window, emptyList(), emptyMap(),
            { error("Timeline-only copy must not be opened for media") }, { error("No assets needed") }) }
        assertTrue(unavailable.summary.startsWith("Timeline only"))
        assertEquals("Rock Tomb", MatchReplayModel(timelineOnly).eventMarkers.single { it.id == faint.id }.finishingAttribution?.moveName)
        assertEquals(hash, ReplayRetainedAudioRecovery.sha(file.readBytes()))
        assertEquals(faint.finishingAttribution, model.faintDecision(faint)?.credit)
    }

    @Test fun noReadableMediaIsDifferentFromNoSupportedMatch() {
        fun report(frames: Int) = ReplayEvidenceRecheck.report(MatchArchive(matchId = "m", articles = emptyList()),
            "OPPONENT", 0L..1L, ReplayEndingReview(), ReplayRetainedSliverEvidence(), ReplayAudioRecovery(),
            emptyMap(), ReplayRecheckCoverage(0), ReplayRecheckCoverage(frames))
        assertEquals("No saved media could be checked here", report(0).summary)
        assertEquals("No supported match in the evidence checked", report(1).summary)
    }

    @Test fun onlyAnInWindowLinkedBlockRulesOutTheNamedCharge() {
        fun frame(id: String, at: Long) = ArchivedRealityArticle(id, "m", 0, 0, "TEST",
            ArchivedCropCaptured(id, "hash", 100, "image/png", "fixture", 320, 480, 0, 0, 100, 80),
            emptyList(), null, null, emptyList(), at)
        val archive = MatchArchive(matchId = "m", articles = listOf(frame("banner", 10), frame("blocked", 15)))
        val text = ReplayEndingReview(listOf(ReplayEndingAnnouncement("banner", "Cradily used Grass Knot!", "blocked")))
        fun recheck(window: LongRange) = ReplayEvidenceRecheck.report(archive, "PLAYER", window, text,
            ReplayRetainedSliverEvidence(), ReplayAudioRecovery(), emptyMap(),
            ReplayRecheckCoverage(0), ReplayRecheckCoverage(1)).findings.single()
        assertTrue(recheck(9L..16L).description.startsWith("Shielded charge"))
        assertEquals(listOf("banner", "blocked"), recheck(9L..16L).sourceArticleIds)
        assertTrue(recheck(9L..12L).description.startsWith("Frame text"))
        assertEquals(listOf("banner"), recheck(9L..12L).sourceArticleIds)
    }

    @Test fun overlappingAudioDoesNotReportAnOutOfWindowCandidateOrSource() {
        val outside = ReplayAudioFragment("old", 10, "asset", "reference", 0L, 0L, 1, .99f)
        val inside = outside.copy(articleId = "cross", queryOffsetNanos = 6)
        val audio = ReplayAudioRecovery(fastEffects = listOf(
            ReplayRecoveredFastEffect("Outside", 10, listOf(outside)),
            ReplayRecoveredFastEffect("Inside", 16, listOf(outside, inside))))
        val report = ReplayEvidenceRecheck.report(MatchArchive(matchId = "m", articles = emptyList()),
            "OPPONENT", 15L..17L, ReplayEndingReview(), ReplayRetainedSliverEvidence(), audio,
            emptyMap(), ReplayRecheckCoverage(1), ReplayRecheckCoverage(0))
        assertEquals(listOf("cross"), report.findings.single().sourceArticleIds)
        assertTrue("Inside" in report.findings.single().description)
    }
}
