package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCountdownGlyphWitnessed
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedPixelCountdownReviewTest {
    private val review = Json.decodeFromString<ReplayVideoReview>(requireNotNull(
        javaClass.getResource("/replay/nov22-pixel-reviewed-countdown.json")).readText())

    @Test fun rendersAllMeasuredGlyphsAndGapsWhileTheArchivedStartStaysInPlace() {
        val pixel = archive("d2895133")
        val moon = archive("dc17f020")
        val original = MatchArchiveSerializer.serialize(pixel)
        val standalone = MatchReplayModel(pixel, videoReview = review)
        val pair = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val model = standalone.pairedWith(pair)
        val prior = MatchReplayModel(pixel).pairedWith(pair)
        assertEquals("1", prior.sceneAt(GO).countdownGlyph)
        assertEquals("GO", prior.sceneAt(CLEAR).countdownGlyph)
        assertEquals(GO, model.reviewedGoAtNanos)
        assertEquals(932_430_213_014L, model.reviewedCountdownStartNanos)
        assertEquals(935_942_839_910L, model.matchStartNanos)

        val phases = listOf(
            Triple("3", 932_430_213_014L, 933_246_368_570L),
            Triple("2", 933_441_124_125L, 934_166_768_570L),
            Triple("1", 934_284_613_014L, 935_047_357_458L),
            Triple("GO", GO, CLEAR),
        )
        for ((glyph, first, clear) in phases) {
            assertNull(model.sceneAt(first - 1).countdownGlyph)
            val beginning = requireNotNull(model.sceneAt(first).countdownFrame)
            assertEquals(glyph, beginning.glyph)
            assertEquals(ReplayCountdownTiming.REVIEWED_VIDEO, beginning.timingBasis)
            assertEquals("2" == glyph, beginning.observedArticleIds.isNotEmpty())
            assertEquals(beginning, standalone.sceneAt(first).countdownFrame)
            val solid = requireNotNull(model.sceneAt(first + 250_000_000L).countdownFrame)
            assertEquals(1f, solid.opacity, .001f)
            val fading = requireNotNull(model.sceneAt(clear - 20_000_000L).countdownFrame)
            assertTrue(fading.opacity in 0f..0.5f)
            assertTrue(fading.scale > solid.scale)
            assertNull(model.sceneAt(clear).countdownGlyph)
            assertEquals(beginning, model.sceneAt(first).countdownFrame)
        }

        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.MATCH_START }
        assertEquals(GO, marker.atNanos)
        assertEquals(935_942_839_910L, marker.sourceAtNanos)
        assertTrue(review.startArticleId in marker.sourceArticleIds)
        assertEquals(prior.eventMarkers.filterNot { it.kind == ReplayEventMarkerKind.MATCH_START },
            model.eventMarkers.filterNot { it.kind == ReplayEventMarkerKind.MATCH_START })
        assertEquals(prior.attackSoundEvents, model.attackSoundEvents)
        assertEquals(prior.finishingAttributions, model.finishingAttributions)
        assertEquals(original, MatchArchiveSerializer.serialize(pixel))
    }

    @Test fun rejectsMisorderedUnanchoredAndInterruptedOpenings() {
        val pixel = archive("d2895133")
        val phases = requireNotNull(review.countdown).glyphs
        fun check(candidate: ReplayVideoReview, source: MatchArchive = pixel) {
            assertNull(candidate.checked(source)?.countdown)
            assertNull(MatchReplayModel(source, videoReview = candidate).reviewedCountdownStartNanos)
        }
        fun change(index: Int, glyph: ReplayCountdownVideoReview.Glyph) = review.copy(
            countdown = ReplayCountdownVideoReview(phases.mapIndexed { i, old -> if (i == index) glyph else old }))
        check(change(0, phases[0].copy(firstVisibleVideoNanos = review.videoAtGoNanos - 3_500_000_001L)))
        check(change(0, phases[0].copy(firstClearVideoNanos = phases[1].firstVisibleVideoNanos + 1)))
        check(change(3, phases[3].copy(firstVisibleVideoNanos = review.videoAtGoNanos + 1)))
        check(review.copy(clockCalibration = null))
        val witness = pixel.articles.single { it.payload is ArchivedCountdownGlyphWitnessed }
        check(review, pixel.copy(articles = pixel.articles - witness))
        val restart = witness.copy(articleId = "interruption", payload = ArchivedObservationRestartedByUser,
            monotonicTimeNanos = 932_600_000_000L)
        check(review, pixel.copy(articles = pixel.articles + restart))
    }

    private fun archive(prefix: String): MatchArchive {
        val directory = File(System.getenv("OVERDEX_PAIRED_1426") ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426")
        val source = directory.listFiles().orEmpty().singleOrNull { prefix in it.name && it.name.endsWith(".odxmatch.zip") }
        assumeTrue("Stage the original November 22 archive $prefix", source != null)
        return requireNotNull(source).inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
    }

    private companion object {
        const val GO = 935_186_524_125L
        const val CLEAR = 935_950_146_347L
    }
}
