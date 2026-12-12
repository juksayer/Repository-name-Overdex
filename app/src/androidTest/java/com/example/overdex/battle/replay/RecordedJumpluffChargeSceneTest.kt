package com.example.overdex.battle.replay

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.data.PokemonRepository
import com.example.overdex.data.local.PokedexDatabase
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class RecordedJumpluffChargeSceneTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun preparationSurvivesActorConfirmationAndSeek() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = File(context.cacheDir, "charge-review")
        val args = InstrumentationRegistry.getArguments()
        val archiveOnly = args.getString("archiveOnly") == "true"
        val pixelFile = File(files, "pixel.zip")
        val moonFile = File(files, "moon.zip")
        assumeTrue(pixelFile.isFile && moonFile.isFile)
        val moon = moonFile.inputStream().use(MatchArchivePackageReader::read)
        val pixel = pixelFile.inputStream().use(MatchArchivePackageReader::read)
        val renderPixel = args.getString("perspective") == "pixel"
        val (local, peer) = if (renderPixel) pixel to moon else moon to pixel
        val input = if (renderPixel) pixelFile else moonFile
        val model = if (archiveOnly) MatchReplayModel(local,
            chargedMoveTypesByName = mapOf("AERIALACE" to PokemonType.FLYING)) else runBlocking {
            val repo = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
                LocalSpriteProvider(context.assets), GameMasterLoader(context))
            val lookup = ReplayReferenceLookup.fromRepository(repo::getPokemonByName, repo::getAllSpeciesNames)
            val prepared = prepareReplay(context, local, Uri.fromFile(input), lookup, {},
                openSavedRevision = input::inputStream)
            requireNotNull(prepared.replay) { prepared.error ?: "Replay preparation did not finish" }.model
        }
        val evidence = PairedReplayEvidenceBuilder.build(local, peer,
            PairedReplayEvidenceBuilder.proposedAnchors(local, peer))
        val paired = model.pairedWith(evidence)
        val start = requireNotNull(model.matchStartNanos)
        val projection = PairedReplayProjection(local.matchId, start, evidence, model = paired)
        fun scene(at: Long) = projection.apply(paired.sceneAt(at), at)
        val atCharge = start + 100_000_000_000L
        if (renderPixel && args.getString("requirePromptOcr") == "true") {
            val standalone = model.sceneAt(atCharge)
            assertNull(standalone.opponent)
            val received = model.sceneAt(start + 106_500_000_000L).chargedMoveActions.single()
            assertEquals("Aerial Ace", received.moveName)
            assertTrue(received.hitsProtectShield)
            assertTrue("Retained shield prompt failed to establish defensive preparation",
                standalone.chargedMoveActions.any { it.side == "OPPONENT" && it.phase == ReplayChargePhase.CHARGING })
        }
        val cursor = mutableLongStateOf(atCharge)
        val report = File(files, if (renderPixel) "pixel-scenes.txt" else "moon-scenes.txt")
        report.bufferedWriter().use { writer ->
            for (ms in 80_000..135_000 step 100) {
                val time = start + ms * 1_000_000L
                for ((mode, view) in listOf("solo" to model.sceneAt(time), "paired" to scene(time))) {
                    writer.appendLine("$ms $mode ${view.player?.speciesName}|${view.opponent?.speciesName} " +
                        view.chargedMoveActions.joinToString { "${it.side}/${it.phase}/${it.moveName}/shield=${it.hitsProtectShield}" })
                }
            }
        }
        File(files, if (renderPixel) "pixel-markers.tsv" else "moon-markers.tsv").bufferedWriter().use { writer ->
            writer.appendLine("mode\toffset_s\tside\tkind\tlabel\tfinishing_credit\tsources")
            for ((name, replay) in listOf("solo" to model, "paired" to paired)) {
                for (m in replay.eventMarkers) {
                    writer.appendLine(listOf(name, (m.atNanos - start) / 1e9, m.side, m.kind, m.label,
                        m.finishingAttribution?.attackerSpeciesName, m.sourceArticleIds.joinToString(",")).joinToString("\t"))
                }
            }
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent { ReplayBattlefield(scene(cursor.longValue), cursor.longValue, context) }
            }
            compose.waitForIdle()
            if (args.getString("frames") == "true") {
                val frameIndices = if (archiveOnly) listOf(11, 44, 45, 49, 52, 55) else (0..65).toList()
                for (i in frameIndices) {
                    compose.runOnIdle { cursor.longValue = start + (98_000L + 200L * i) * 1_000_000L }
                    val name = (if (renderPixel) "pixel" else "moon") + "-%03d.jpg".format(i)
                    File(files, name).outputStream().use {
                        compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 92, it)
                    }
                }
            }
        }
        if (archiveOnly && !renderPixel) {
            val early = start + 106_900_000_000L
            assertEquals(ReplayChargePhase.CHARGING, model.sceneAt(early).chargedMoveActions.single().phase)
            val strike = scene(early).chargedMoveActions.single()
            assertEquals("Aerial Ace", strike.moveName)
            assertEquals(ReplayChargePhase.STRIKING, strike.phase)
            assertEquals("OPPONENT", scene(start + 108_415_077_546L).protectShield?.defendingSide)
            assertEquals(strike, scene(early).chargedMoveActions.single())
        }
        if (renderPixel) {
            val afterBlock = scene(start + 107_400_000_000L)
            assertTrue("Duplicate throw after the recorded block: ${afterBlock.chargedMoveActions}",
                afterBlock.chargedMoveActions.none { it.side == "OPPONENT" })
            val finalThrow = scene(start + 133_100_000_000L).chargedMoveActions.single { it.moveName == "Aerial Ace" }
            assertEquals("OPPONENT", finalThrow.side)
            assertFalse(finalThrow.hitsProtectShield)
        }
        val before = scene(atCharge)
        scene(start + 110_000_000_000L)
        assertEquals(before, scene(atCharge))
        val side = if (renderPixel) "OPPONENT" else "PLAYER"
        assertEquals("Jumpluff", (if (renderPixel) before.opponent else before.player)?.speciesName)
        assertTrue(before.chargedMoveActions.toString(), before.chargedMoveActions.any {
            it.side == side && it.moveName == "Aerial Ace" && it.phase == ReplayChargePhase.CHARGING })
    }
}
