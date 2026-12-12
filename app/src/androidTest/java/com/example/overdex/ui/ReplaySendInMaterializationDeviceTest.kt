package com.example.overdex.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.PairedReplayEvidenceBuilder
import com.example.overdex.battle.replay.PairedReplayProjection
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.ui.screens.observatory.ReplayArenaChoice
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import com.example.overdex.ui.screens.observatory.prepareReplaySpriteArt
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ReplaySendInMaterializationDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val frames get() = File(context.cacheDir, "charge-review")

    @Test fun recordedCramorantSendsInWithThreeLightPhasesAndRewinds() {
        val zip = File(frames, "dec05.zip")
        assumeTrue("Stage the original December 5 archive", zip.isFile)
        val archive = zip.inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val sidecar = File(context.filesDir, "replay_video_reviews/${archive.matchId}.json")
        assumeTrue("Stage the checked Cramorant materialization review", sidecar.isFile &&
            sidecar.readText().contains("\"materialization\""))
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val handoff = review.opponentSwitches.single()
        requireNotNull(handoff.materialization)
        val reviewed = MatchReplayModel(archive, videoReview = review)
        val withoutLight = MatchReplayModel(archive, videoReview =
            review.copy(opponentSwitches = listOf(handoff.copy(materialization = null))))
        val start = requireNotNull(reviewed.matchStartNanos)
        fun at(pts: Long) = review.at(pts, start)

        // Original 90 kHz PTS samples from the archived native frame review.
        val before = at(62_722_200_000L)
        val upper = at(62_938_711_111L)
        val halo = at(63_215_855_556L)
        val feet = at(63_322_355_556L)
        val overlappingFire = at(63_524_166_667L)
        val cleared = at(63_860_655_556L)
        fun phase(time: Long) = reviewed.sceneAt(time).opponentSendInMaterialization?.phase?.name
        assertNull(phase(before))
        assertEquals("UPPER_ORB", phase(upper))
        assertEquals("BODY_HALO", phase(halo))
        assertEquals("FEET_BLOOM", phase(feet))
        assertEquals("FEET_BLOOM", phase(overlappingFire))
        assertNull(phase(cleared))
        assertNull(reviewed.sceneAt(upper).opponentArtworkCombatant)
        assertEquals("Cramorant", reviewed.sceneAt(halo).opponentArtworkCombatant?.speciesName)
        assertTrue("The native lower bloom continues after the sprite settles", feet > at(handoff.settledVideoNanos))
        assertNull(reviewed.sceneAt(feet).opponentSwitchArtwork?.pose)
        assertEquals("Cramorant", reviewed.sceneAt(cleared).opponentArtworkCombatant?.speciesName)
        assertEquals(withoutLight.eventMarkers, reviewed.eventMarkers)
        assertEquals(withoutLight.finishingAttributions, reviewed.finishingAttributions)
        for (sourceTime in listOf(before, upper, halo, feet, overlappingFire, cleared)) {
            assertEquals(withoutLight.sceneAt(sourceTime),
                reviewed.sceneAt(sourceTime).copy(opponentSendInMaterialization = null))
        }

        val cursor = mutableLongStateOf(before)
        val hideLight = mutableStateOf(false)
        val art = runBlocking {
            prepareReplaySpriteArt(context, reviewed.combatantAppearancesForSprites(), reviewed.combatantAlternateFacingsForSprites())
        }
        compose.setContent {
            val sourceTime = cursor.longValue
            val scene = reviewed.sceneAt(sourceTime)
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                ReplayBattlefield(scene.copy(opponentSendInMaterialization = scene.opponentSendInMaterialization
                    .takeUnless { hideLight.value }), sourceTime, context, arena = ReplayArenaChoice.FINCH_OBSERVATORY,
                    preparedArt = art)
            }
        }
        fun seek(to: Long) = compose.runOnIdle { cursor.longValue = to }
        val entryLight = compose.onNodeWithContentDescription("Opponent send-in light", useUnmergedTree = true)
        val cramorant = compose.onNodeWithContentDescription("Cramorant", useUnmergedTree = true)
        entryLight.assertDoesNotExist()
        capture("before").recycle()

        val litFrames = listOf("upper-orb" to upper, "body-halo" to halo, "feet-bloom" to feet).map { (name, time) ->
            seek(time)
            entryLight.assertIsDisplayed()
            if (time == upper) cramorant.assertDoesNotExist() else cramorant.assertIsDisplayed()
            val lit = capture(name)
            compose.runOnIdle { hideLight.value = true }
            entryLight.assertDoesNotExist()
            val baseline = capture("$name-without-light")
            assertFalse("The $name changes the pixels of the same source moment", lit.sameAs(baseline))
            baseline.recycle()
            compose.runOnIdle { hideLight.value = false }
            Triple(name, time, lit)
        }

        seek(cleared)
        entryLight.assertDoesNotExist()
        cramorant.assertIsDisplayed()
        capture("cleared").recycle()
        for ((name, time, original) in litFrames.reversed()) {
            seek(time)
            entryLight.assertIsDisplayed()
            val rewind = capture("$name-rewound")
            assertTrue("Reverse seeking restores the same $name pixels", original.sameAs(rewind))
            rewind.recycle()
            original.recycle()
        }
    }

    @Test fun recordedPixelCameruptHaloAndBloomContinueThroughTheSettledSpriteAndRewind() {
        val pixelFile = File(frames, "pixel.zip")
        val moonFile = File(frames, "moon.zip")
        assumeTrue("Stage both November 22 recordings' original archives", pixelFile.isFile && moonFile.isFile)
        val pixel = pixelFile.inputStream().use(MatchArchivePackageReader::read)
        val moon = moonFile.inputStream().use(MatchArchivePackageReader::read)
        val sidecar = File(context.filesDir, "replay_video_reviews/${pixel.matchId}.json")
        assumeTrue("Stage the checked Pixel Camerupt materialization review", sidecar.isFile &&
            sidecar.readText().contains("\"materialization\""))
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, pixel))
        val handoff = review.sendIns.single()
        val light = requireNotNull(handoff.materialization)
        assertNull(light.orb)
        val pair = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val model = MatchReplayModel(pixel, videoReview = review).pairedWith(pair)
        val start = requireNotNull(model.matchStartNanos)
        val projection = PairedReplayProjection(pixel.matchId, start, pair, model = model)
        val clock = requireNotNull(review.calibratedClock(pixel))
        fun at(pts: Long) = requireNotNull(clock.nativeVideoToArchiveNanos(pts))
        fun scene(sourceTime: Long) = projection.apply(model.sceneAt(sourceTime), sourceTime)

        // These exact original frames show the lit body, broad bloom, small core and clear.
        val before = at(55_214_766_667L)
        val halo = at(55_378_566_667L)
        val bloom = at(55_494_800_000L)
        val small = at(56_156_155_556L)
        val cleared = at(56_195_011_111L)
        assertEquals(977_294_313_014L, bloom)
        assertEquals(977_994_524_125L, cleared)
        assertNull(scene(before).playerSendInMaterialization)
        assertEquals("BODY_HALO", scene(halo).playerSendInMaterialization?.phase?.name)
        assertEquals("FEET_BLOOM", scene(bloom).playerSendInMaterialization?.phase?.name)
        val settled = scene(small)
        assertEquals("FEET_BLOOM", settled.playerSendInMaterialization?.phase?.name)
        assertNull(settled.playerSendInPose)
        assertNull(scene(cleared).playerSendInMaterialization)
        assertEquals("Camerupt", scene(cleared).player?.speciesName)

        val cursor = mutableLongStateOf(before)
        val hideLight = mutableStateOf(false)
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent {
            val sourceTime = cursor.longValue
            val at = scene(sourceTime)
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                ReplayBattlefield(at.copy(playerSendInMaterialization = at.playerSendInMaterialization
                    .takeUnless { hideLight.value }), sourceTime, context, arena = ReplayArenaChoice.FINCH_OBSERVATORY,
                    preparedArt = art)
            }
        }
        fun seek(to: Long) = compose.runOnIdle { cursor.longValue = to }
        val entryLight = compose.onNodeWithContentDescription("Player send-in light", useUnmergedTree = true)
        val camerupt = compose.onNodeWithContentDescription("Camerupt", useUnmergedTree = true)
        entryLight.assertDoesNotExist()
        capture("before", "pixel").recycle()

        val litFrames = listOf("body-halo" to halo, "feet-bloom" to bloom, "small-bloom" to small).map { (name, time) ->
            seek(time)
            entryLight.assertIsDisplayed()
            camerupt.assertIsDisplayed()
            val lit = capture(name, "pixel")
            compose.runOnIdle { hideLight.value = true }
            entryLight.assertDoesNotExist()
            val baseline = capture("$name-without-light", "pixel")
            assertFalse("The Pixel $name changes the pixels of the same source moment", lit.sameAs(baseline))
            baseline.recycle()
            compose.runOnIdle { hideLight.value = false }
            Triple(name, time, lit)
        }

        seek(cleared)
        entryLight.assertDoesNotExist()
        camerupt.assertIsDisplayed()
        capture("cleared", "pixel").recycle()
        for ((name, time, original) in litFrames.reversed()) {
            seek(time)
            entryLight.assertIsDisplayed()
            val rewind = capture("$name-rewound", "pixel")
            assertTrue("Reverse seeking restores the same Pixel $name pixels", original.sameAs(rewind))
            rewind.recycle()
            original.recycle()
        }
    }

    @Test fun recordedIncinerateOverlapsCramorantSendInAndRewinds() {
        val zip = File(frames, "dec05.zip")
        assumeTrue("Stage the original December 5 archive", zip.isFile)
        val archive = zip.inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = requireNotNull(ReplayVideoReview.read(context.filesDir, archive))
        val fireReview = review.fastMoveEffects.single()
        val model = MatchReplayModel(archive, videoReview = review)
        val start = requireNotNull(model.matchStartNanos)
        val before = review.at(63_405_966_667L, start)
        val overlap = review.at(fireReview.reachesRecipientVideoNanos, start)
        val afterLight = review.at(63_860_655_556L, start)
        val cleared = review.at(fireReview.firstClearVideoNanos, start)
        val receipt = start + 10_589_195_077L

        val cursor = mutableLongStateOf(before)
        val art = runBlocking {
            prepareReplaySpriteArt(context, model.combatantAppearancesForSprites(), model.combatantAlternateFacingsForSprites())
        }
        compose.setContent {
            val time = cursor.longValue
            Box(Modifier.fillMaxSize().testTag(STAGE)) {
                ReplayBattlefield(model.sceneAt(time), time, context,
                    arena = ReplayArenaChoice.FINCH_OBSERVATORY, preparedArt = art)
            }
        }
        fun seek(time: Long) = compose.runOnIdle { cursor.longValue = time }
        val fire = compose.onNodeWithContentDescription("PLAYER Incinerate projectile", useUnmergedTree = true)
        val light = compose.onNodeWithContentDescription("Opponent send-in light", useUnmergedTree = true)
        fire.assertDoesNotExist()
        capture("fire-before").recycle()
        seek(overlap)
        fire.assertIsDisplayed()
        light.assertIsDisplayed()
        compose.onNodeWithContentDescription("Cramorant", useUnmergedTree = true).assertIsDisplayed()
        val first = capture("fire-overlap")
        seek(afterLight)
        light.assertDoesNotExist()
        fire.assertIsDisplayed()
        capture("fire-after-light").recycle()
        seek(cleared)
        fire.assertDoesNotExist()
        capture("fire-cleared").recycle()
        seek(receipt)
        fire.assertDoesNotExist()
        seek(overlap)
        fire.assertIsDisplayed()
        light.assertIsDisplayed()
        val rewind = capture("fire-rewound")
        assertTrue("Reverse seeking restores the same fire and bloom", first.sameAs(rewind))
        rewind.recycle()
        first.recycle()
    }

    private fun capture(label: String, recording: String = "dec05"): Bitmap =
        compose.onNodeWithTag(STAGE).captureToImage().asAndroidBitmap().also { bitmap ->
            File(frames, "$recording-materialization-$label.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }

    private companion object {
        const val STAGE = "send-in-materialization-stage"
    }
}
