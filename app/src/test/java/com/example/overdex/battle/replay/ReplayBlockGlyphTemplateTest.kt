package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchRecordStarted
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.model.observation.OcrBox
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReplayBlockGlyphTemplateTest {
    @Test fun `matching local glyphs need coverage and the same source geometry`() {
        val crop = ArchivedCropCaptured("", "", 0, "image/png", "test", 672, 1493, 228, 671, 440, 993)
        val word = OcrBox(52f, 77f, 165f, 94f)
        fun ink(x: Int, y: Int): Boolean = x in 52 until 165 && y in 77 until 94 &&
            (x % 14 in 0..1 || (y % 5 == 0 && x % 14 < 6))
        val white = 0xfffafafa.toInt()
        val dark = 0xff624692.toInt()
        val template = requireNotNull(ReplayBlockGlyphTemplate.from(crop, word) { x, y ->
            if (ink(x, y)) white else dark
        })

        assertTrue(template.matches(crop) { x, y -> if (ink(x, y + 3)) white else dark })
        assertFalse(template.matches(crop.copy(sourceWidth = 673)) { x, y -> if (ink(x, y + 3)) white else dark })
        assertFalse(template.matches(crop) { x, y -> if (x < 113 && ink(x, y + 3)) white else dark })
        assertFalse(template.matches(crop) { _, _ -> white })
        assertFalse(template.matches(crop) { _, _ -> dark })
    }

    @Test fun `the saved shield crop corroborates the later localized Blocked glyphs`() {
        val source = File(System.getenv("OVERDEX_DEC05_TURTONATOR_ARCHIVE")
            ?: "/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs/final-copy/" +
                "2026-12-05_16-33-25_e38f4bb1-3f33-47f0-97c5-cff3820c06a4.odxmatch.zip")
        assumeTrue("The original December 5 archive is required", source.isFile)
        val archive = source.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val candidates = ReplayVisibleShield.candidates(archive.articles).associateBy { it.row.articleId }
        val nativeWord = candidates.getValue(BLOCKED_CROP_ID)
        val before = candidates.getValue(FIRST_SHIELD_PNG_ID)
        val visible = candidates.getValue(SECOND_SHIELD_PNG_ID)
        assertTrue(BLOCKED_CROP_ID in before.blockReferenceIds)
        assertTrue(BLOCKED_CROP_ID in visible.blockReferenceIds)

        ZipFile(source).use { zip ->
            fun originalImage(candidate: ReplayVisibleShield.Candidate) =
                (candidate.row.payload as ArchivedCropCaptured).let { crop ->
                    val bytes = zip.getInputStream(zip.getEntry(crop.artifactPath)).use { it.readBytes() }
                    val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                    assertEquals(crop.sha256, sha)
                    crop to requireNotNull(ImageIO.read(bytes.inputStream()))
                }
            val (referenceCrop, referenceImage) = originalImage(nativeWord)
            val template = requireNotNull(ReplayBlockGlyphTemplate.from(referenceCrop,
                requireNotNull(nativeWord.blockWord), referenceImage::getRGB))
            val (beforeCrop, beforeImage) = originalImage(before)
            val (visibleCrop, visibleImage) = originalImage(visible)
            assertFalse(template.matches(beforeCrop, beforeImage::getRGB))
            assertTrue(template.matches(visibleCrop, visibleImage::getRGB))
        }
    }

    @Test fun `local glyph confirmation survives disk cache without changing shared Replay v1`() {
        val reading = ReplayShieldImpactReading(SECOND_SHIELD_PNG_ID, true, BLOCKED_CROP_ID)
        val evidence = ReplayReviewEvidence(endingReview = ReplayEndingReview(shieldImpacts = listOf(reading)))
        val cached = CachedReplayReview(evidence, ReplayReviewVisualGaps())
        assertEquals(cached, Json.decodeFromString<CachedReplayReview>(Json.encodeToString(cached)))

        val archive = MatchArchive(matchId = "demo", articles = listOf(ArchivedRealityArticle(
            "start", "demo", 0L, 0L, "DROIDBALL_SESSION", ArchivedMatchRecordStarted,
            emptyList(), null, null, null, 1L,
        )))
        val prepared = PreparedReplay(archive, MatchReplayModel(archive), emptyList(), emptyMap(), emptyMap(), evidence)
        val bytes = ReplayShare.encode(prepared)
        val json = GZIPInputStream(bytes.inputStream()).bufferedReader().use { it.readText() }
        assertFalse("localizedBlockProofId" in json)
        assertEquals(listOf(reading.copy(localizedBlockProofId = null)),
            ReplayShare.decode(bytes).readings.endingReview.shieldImpacts)
        assertEquals(listOf(reading), prepared.reviewEvidence.endingReview.shieldImpacts)
    }

    private companion object {
        const val BLOCKED_CROP_ID = "9ee588b6-d13b-3f5e-884b-130aad891444"
        const val FIRST_SHIELD_PNG_ID = "a9dcb7fc-91de-432f-ad4e-ed37f02f925d"
        const val SECOND_SHIELD_PNG_ID = "8b333d67-6e1d-48de-83c6-6b60f3ba20d9"
    }
}
