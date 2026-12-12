package com.example.overdex.battle.replay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PairedReplayRenderDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun standalonePixelShowsCameruptAtFortyFourSeconds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "nov22-pixel-1425.zip")
        org.junit.Assume.assumeTrue(source.isFile)
        val archive = source.inputStream().use(com.example.overdex.battle.archive.MatchArchivePackageReader::read)
        val model = MatchReplayModel(archive)
        val cursor = requireNotNull(model.matchStartNanos) + 44_000_000_000L
        val scene = model.sceneAt(cursor)
        assertEquals("Camerupt", scene.heldPlayerSprite?.speciesName)
        compose.setContent { Box(Modifier.fillMaxSize()) { ReplayBattlefield(scene, cursor, context) } }
        compose.waitForIdle()
        File(context.cacheDir, "nov22-pixel-camerupt-44.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.onNodeWithContentDescription("Camerupt", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun recordedBreakingSwipeRendersOnceWithoutKoCredit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val json = Json { ignoreUnknownKeys = true; classDiscriminator = "kind" }
        val fixture = json.parseToJsonElement(File(context.cacheDir, "paired-hp-fixture.json").readText()).jsonObject
        fun archive(name: String): MatchArchive {
            val articles = fixture.getValue(name).jsonObject.getValue("articles").jsonArray.map {
                json.decodeFromString<ArchivedRealityArticle>(it.toString())
            }
            return MatchArchive(matchId = articles.first().matchId, articles = articles)
        }
        val moon = archive("moondrop")
        val pixel = archive("pixel")
        val paired = PairedReplayEvidenceBuilder.build(moon, pixel, PairedReplayEvidenceBuilder.proposedAnchors(moon, pixel))
        val observation = paired.events.flatMap { it.observations }.single {
            it.archiveId == pixel.matchId && it.kind == PairedReplayObservation.Kind.CHARGED_MOVE && it.moveName == "Breaking Swipe"
        }
        val model = MatchReplayModel(moon)
        val start = requireNotNull(model.matchStartNanos)
        val cursor = start + observation.offsetNanos - 200_000_000L
        val scene = PairedReplayProjection(moon.matchId, start, paired).apply(model.sceneAt(cursor), cursor)
        val action = scene.chargedMoveActions.single { it.side == "OPPONENT" && it.moveName == "Breaking Swipe" }
        assertNull(action.finishingAssociation)
        compose.setContent { Box(Modifier.fillMaxSize()) { ReplayBattlefield(scene, cursor, context) } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Charged move projectile", useUnmergedTree = true).assertIsDisplayed()
        File(context.cacheDir, "paired-breaking-swipe.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        assertFalse(scene.player?.isFainted == true && scene.player?.finishingChargeAssociation != null)
    }

    @Test fun pairedMewtwoFaintRendersWithoutInventedMoveAndRewinds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val json = Json { ignoreUnknownKeys = true; classDiscriminator = "kind" }
        val fixture = json.parseToJsonElement(File(context.cacheDir, "paired-hp-fixture.json").readText()).jsonObject
        fun archive(name: String): MatchArchive {
            val articles = fixture.getValue(name).jsonObject.getValue("articles").jsonArray.map {
                json.decodeFromString<ArchivedRealityArticle>(it.toString())
            }
            return MatchArchive(matchId = articles.first().matchId, articles = articles)
        }
        val pixel = archive("pixel")
        val moon = archive("moondrop")
        val evidence = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val faint = evidence.events.flatMap { it.observations }.single { it.article.articleId == "1865ac8b-b0fe-42ba-a8ca-7f44420c8cd8" }
        val model = MatchReplayModel(pixel)
        val start = requireNotNull(model.matchStartNanos)
        val at = start + faint.offsetNanos
        val cursor = mutableLongStateOf(at - 1)
        val projection = PairedReplayProjection(pixel.matchId, start, evidence)
        compose.setContent { Box(Modifier.fillMaxSize()) { ReplayBattlefield(projection.apply(model.sceneAt(cursor.longValue), cursor.longValue), cursor.longValue, context) } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Mewtwo, fainted", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle { cursor.longValue = at }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Mewtwo, fainted", useUnmergedTree = true).assertIsDisplayed()
        File(context.cacheDir, "paired-mewtwo-faint.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        val fainted = projection.apply(model.sceneAt(at), at).player!!
        assertEquals("PAIRED_RECORD", fainted.knockoutBasis)
        assertNull(fainted.finishingChargeAssociation)
        assertNull(fainted.finishingFastMoveAssociation)
        compose.runOnIdle { cursor.longValue = at - 1 }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Mewtwo, fainted", useUnmergedTree = true).assertDoesNotExist()
    }
}
