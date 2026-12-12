package com.example.overdex.battle.replay

import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.observation.ownedOcrPixels
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedCramorantDiveOcrDeviceTest {
    @Test fun readsExactDiveFromEarlierRetainedPixels() = runBlocking {
        val (source, archive) = fixture()
        val earlyCrops = listOf(FIRST_RETAINED_CROP, FOLLOWING_RETAINED_CROP)
        val readings = ZipFile(source).use { zip ->
            earlyCrops.associateWith { id ->
                val row = archive.articles.single { it.articleId == id }
                val crop = row.payload as ArchivedCropCaptured
                val data = zip.getInputStream(zip.getEntry(crop.artifactPath)).use { it.readBytes() }
                val bitmap = requireNotNull(ArchivedImpactFrameRecognizer.decode(data,
                    crop.cropRight - crop.cropLeft, crop.cropBottom - crop.cropTop))
                    .ownedOcrPixels(crop.statusBarRows, crop.overlayBounds)
                try { ReplayEndingAnnouncements.readNamedBanner(bitmap, crop) } finally { bitmap.recycle() }
            }
        }
        println("Recorded Cramorant Dive crop OCR $readings")
        assertTrue(readings.toString(), readings.values.any { it.equals("Cramorant used Dive!", true) })
    }

    @Test fun confirmsTheEarlierDiveFromItsRetainedGlyphsAndKeepsTheOriginalRelease() = runBlocking {
        val (source, archive) = fixture()
        val candidates = ReplayRecoveredChargeBannerReader.candidates(archive)
        val charge = candidates.single { it.release.articleId == SECOND_RELEASE }
        assertEquals(SECOND_RELEASE_NANOS, charge.clipped.at)
        assertEquals("Div", charge.clipped.move)
        assertEquals("Dive", charge.exact.move)

        val saved = ReplayEndingAnnouncements.read(archive, { source.inputStream() }, onIncomplete = {},
            recoveredChargeCandidates = listOf(charge), readRecoveredChargeText = { _, _ -> null })
        val recovered = saved.recoveredChargeBanners.single()
        assertEquals(SECOND_RELEASE, recovered.releaseArticleId)
        assertTrue(recovered.cropArticleId in listOf(FIRST_RETAINED_CROP, FOLLOWING_RETAINED_CROP))
        assertEquals(ReplayRecoveredChargeBannerMethod.GLYPH_AGREEMENT, recovered.method)

        val model = MatchReplayModel(archive, recoveredChargeBanners = saved.recoveredChargeBanners,
            shieldCountReviews = saved.shieldCountReviews)
        val second = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && it.sourceAtNanos == SECOND_RELEASE_NANOS }
        assertEquals("OPPONENT", second.side)
        assertEquals("Charged move · Dive · KO", second.label)
        assertEquals("Turtonator", second.finishingAttribution?.recipientSpeciesName)
        assertTrue(second.sourceArticleIds.contains(FIRST_RETAINED_CROP))
        val scene = model.sceneAt(SECOND_RELEASE_NANOS)
        val action = scene.chargedMoveActions.single()
        assertEquals("Dive", action.moveName)
        assertEquals("Cramorant", scene.opponent?.speciesName)
        assertEquals("Turtonator", scene.player?.speciesName)
        assertEquals(2, scene.playerResources.shields)
        assertNull(scene.protectShield)
        assertEquals(1, model.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT && it.label.startsWith("Faint · Turtonator") })

        val conflicting = ReplayEndingAnnouncements.read(archive, { source.inputStream() }, onIncomplete = {},
            recoveredChargeCandidates = listOf(charge), readRecoveredChargeText = { _, _ -> "Cramorant used Surf!" })
        assertTrue(conflicting.recoveredChargeBanners.isEmpty())
    }

    @Test fun matchesTheShieldedDiveToItsEarlierNativePanel() = runBlocking {
        val (source, archive) = fixture()
        val review = ReplayEndingAnnouncements.read(archive, { source.inputStream() }, onIncomplete = {})
        val observed = review.earlyShieldedCharges.single()
        assertEquals(THIRD_RELEASE, observed.releaseArticleId)
        assertEquals(THIRD_SHIELD_CROP, observed.shieldCropArticleId)
        val proof = ReplayEarlyShieldedChargeReader.validate(archive, listOf(observed)).getValue(THIRD_RELEASE)
        assertEquals(THIRD_RELEASE_NANOS, proof.release.monotonicTimeNanos)
        assertEquals(9471278306102L, proof.shieldCrop.monotonicTimeNanos)
        assertEquals("Cramorant", proof.exact.performer)
        assertEquals("Dive", proof.exact.move)
        assertTrue(ReplayEarlyShieldedChargeReader.validate(archive.copy(articles = archive.articles.filterNot {
            it.articleId == proof.exact.ocrId
        }), listOf(observed)).isEmpty())

        val model = MatchReplayModel(archive, earlyShieldedCharges = review.earlyShieldedCharges,
            shieldCountReviews = review.shieldCountReviews)
        val release = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && it.sourceAtNanos == THIRD_RELEASE_NANOS }
        assertEquals("OPPONENT", release.side)
        assertEquals("Charged move · Dive", release.label)
        assertTrue(THIRD_SHIELD_CROP in release.sourceArticleIds)
        assertNull(release.finishingAttribution)
        val scene = model.sceneAt(THIRD_RELEASE_NANOS)
        assertEquals("Camerupt", scene.player?.speciesName)
        assertEquals("Cramorant", scene.opponent?.speciesName)
        assertTrue(scene.chargedMoveActions.single().hitsProtectShield)
        assertNull(scene.chargedMoveActions.single().finishingAssociation)
    }

    private fun fixture(): Pair<File, MatchArchive> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cramorantDiveSourceFixture") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "cramorant-dive-original.odxmatch.zip")
        val archive = source.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        return source to archive
    }

    private companion object {
        const val SECOND_RELEASE = "b66d745d-843f-48e1-a60a-c24bd3ff625d"
        const val SECOND_RELEASE_NANOS = 9432700313792L
        const val FIRST_RETAINED_CROP = "5c952506-27b0-3339-b889-8d449e4d786b"
        const val THIRD_RELEASE = "d8811e73-c444-4a1c-aff7-5b5b2b9edadd"
        const val THIRD_RELEASE_NANOS = 9472808898795L
        const val THIRD_SHIELD_CROP = "85fcca23-3539-427b-a097-22b74e740bb0"
        const val FOLLOWING_RETAINED_CROP = "f3163da7-1188-3e79-ab0d-e3e2d2530bc4"
    }
}
