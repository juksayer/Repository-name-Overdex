package com.example.overdex.battle.replay

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import org.junit.Rule
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.data.PokemonRepository
import com.example.overdex.data.local.PokedexDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedStandaloneEntranceDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun inspectStandalone() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(context.cacheDir, "nov22-pixel-1425.zip")
        assumeTrue(input.isFile)
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val repository = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repository::getPokemonByName, repository::getAllSpeciesNames)
        val replay = requireNotNull(prepareReplay(context, archive, Uri.fromFile(input), lookup, {},
            openSavedRevision = input::inputStream).replay).model

        val go = requireNotNull(replay.matchStartNanos)
        val report = File(context.cacheDir, "pixel-nov22-handoff-reviewed.txt")
        report.bufferedWriter().use { out ->
            for (ms in listOf(77500,80000,81000,82000,83000,85030,90000,95764,99723,106334,109128,112650,120370,132500,83000)) {
                val scene = replay.sceneAt(go + ms * 1000000L)
                out.appendLine("$ms player=${scene.player?.speciesName} opponent=${scene.opponent?.speciesName} held=${scene.heldOpponentSprite?.speciesName} hp=${scene.opponentHp?.filledFraction} charge=${scene.chargedMoveActions.map { it.side to it.moveName }}")
            }
            for (marker in replay.eventMarkers.filter { it.side == "OPPONENT" && it.kind == ReplayEventMarkerKind.FAST_MOVE &&
                it.atNanos - go in 82_000_000_000L..90_000_000_000L }) {
                out.appendLine("marker=${(marker.atNanos-go)/1000000} ${marker.label}")
            }
            for (event in replay.attackSoundEvents.filter { it.atNanos - go in 78_000_000_000..137_000_000_000 }) {
                val scene = replay.sceneAt(event.atNanos)
                out.appendLine("attack=${(event.atNanos-go)/1000000} ${event.side} ${event.moveName} actor=${if (event.side=="PLAYER") scene.player?.speciesName else scene.opponent?.speciesName}")
            }
        }
        for (ms in listOf(83000L, 90000L, 100000L, 83000L)) {
            assertEquals("Opponent at $ms", "Jumpluff", replay.sceneAt(go + ms * 1_000_000L).opponent?.speciesName)
        }
        val cursor = go + 83_000_000_000L
        val scene = replay.sceneAt(cursor)
        compose.setContent { Box(Modifier.fillMaxSize()) { ReplayBattlefield(scene, cursor, context) } }
        compose.onNodeWithContentDescription("Jumpluff", useUnmergedTree = true).assertIsDisplayed()
        File(context.cacheDir, "pixel-standalone-jumpluff-83.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val markers = replay.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAST_MOVE &&
            it.side == "OPPONENT" && it.atNanos - go in 82_000_000_000L..90_000_000_000L }
        assertTrue(markers.toString(), markers.isNotEmpty() && markers.all {
            "Fairy Wind" in it.label && replay.sceneAt(it.atNanos).opponent?.speciesName == "Jumpluff"
        })
        val moves = replay.attackSoundEvents.filter {
            it.side == "OPPONENT" && it.atNanos-go in 82_000_000_000L..90_000_000_000L
        }
        assertTrue(moves.toString(), moves.isNotEmpty() && moves.all { it.moveName == "Fairy Wind" &&
            replay.sceneAt(it.atNanos).opponent?.speciesName == "Jumpluff" })
    }
}
