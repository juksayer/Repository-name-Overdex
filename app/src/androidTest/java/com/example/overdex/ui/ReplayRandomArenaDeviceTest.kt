package com.example.overdex.ui

import android.graphics.Bitmap
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.data.PokemonRepository
import com.example.overdex.data.local.PokedexDatabase
import com.example.overdex.ui.ODXFi.ODXFiShell
import com.example.overdex.ui.screens.observatory.MatchReplayScreen
import com.example.overdex.ui.screens.observatory.selectReplayArena
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class ReplayRandomArenaDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun recordedMatchKeepsTheSameArenaAcrossSeekAndReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "arena-source.odxmatch.zip")
        assumeTrue(source.isFile)
        val archive = source.inputStream().use(MatchArchivePackageReader::read)
        val start = requireNotNull(archive.articles.first { it.payload is ArchivedMatchStarted }.monotonicTimeNanos)
        val id = "replay-arena-${selectReplayArena(archive.matchId).name}"
        val repo = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lcd = mutableStateOf<(@androidx.compose.runtime.Composable () -> Unit)?>(null)
        val cursor = mutableLongStateOf(start + 48_000_000_000L)
        val open = mutableStateOf(true)
        compose.setContent {
            if (open.value) {
                ODXFiShell(showBattleOverlay = false, lcdContent = lcd.value, lcdEdgeToEdgeContent = true) {
                    MatchReplayScreen(archive, onBack = {}, initialCursorNanos = cursor.longValue,
                        resolveSpeciesNames = repo::getAllSpeciesNames,
                        resolveSpeciesId = { repo.getPokemonByName(it)?.id },
                        onLcdContentUpdate = { lcd.value = it })
                }
            }
        }
        fun awaitArena() {
            compose.waitUntil(90_000) { compose.onAllNodesWithTag(id, useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
        }
        awaitArena()
        compose.waitForIdle()
        File(context.cacheDir, "arena-crt.png").outputStream().use {
            compose.onNodeWithTag(id, useUnmergedTree = true).captureToImage().asAndroidBitmap()
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.runOnIdle { cursor.longValue = start + 12_000_000_000L }
        awaitArena()
        compose.runOnIdle { open.value = false }
        compose.waitUntil { compose.onAllNodesWithTag(id, useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { open.value = true }
        awaitArena()
    }
}
