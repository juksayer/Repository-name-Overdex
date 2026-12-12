package com.example.overdex.ui

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.BattleSpeciesDisplay
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.replay.ArchivedChargeVisualFixture
import com.example.overdex.battle.replay.ReplayEventMarkerKind
import com.example.overdex.battle.replay.ReplayReferenceLookup
import com.example.overdex.battle.replay.ReplayRetainedAudioRecovery
import com.example.overdex.battle.replay.ReplayScene
import com.example.overdex.battle.replay.ReplayVideoReview
import com.example.overdex.battle.replay.prepareReplay
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.data.PokemonRepository
import com.example.overdex.data.local.PokedexDatabase
import com.example.overdex.ui.ODXFi.ODXFiShell
import com.example.overdex.ui.screens.observatory.MatchReplayScreen
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ReplayArchivedChargeVisualDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun archiveOnlyCuesRenderAndRewindInTheNormalReplayScreen() {
        val f = ArchivedChargeVisualFixture
        val archive = f.archive()
        assertNull(ReplayVideoReview.read(context.filesDir, archive))
        val scene = AtomicReference<ReplayScene?>()
        val lcd = mutableStateOf<(@Composable () -> Unit)?>(null)
        compose.setContent {
            ODXFiShell(showBattleOverlay = false, lcdContent = lcd.value, lcdEdgeToEdgeContent = true) {
                MatchReplayScreen(archive, onBack = {}, initialCursorNanos = f.CONTACT,
                    pairedReplayScene = { rendered, _ -> scene.set(rendered); rendered },
                    onLcdContentUpdate = { lcd.value = it })
            }
        }
        val impactLabel = "Opponent charged move impact"
        val departure = compose.onNodeWithContentDescription("Opponent faint departure", useUnmergedTree = true)
        val impact = compose.onNodeWithContentDescription(impactLabel, useUnmergedTree = true)
        compose.waitUntil(30_000) {
            compose.onAllNodesWithContentDescription(impactLabel, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        impact.assertIsDisplayed()
        departure.assertDoesNotExist()
        val before = requireNotNull(scene.get())
        assertEquals(f.DAMAGE, before.chargeFinishingVisual?.firstDamageAtNanos)
        assertTrue(requireNotNull(before.opponentHp?.filledFraction) > 0f)
        val original = capture("archived-charge-contact")
        try {
            compose.onNodeWithText("+1 sec").performClick()
            impact.assertDoesNotExist()
            departure.assertIsDisplayed()
            capture("archived-charge-departure").recycle()

            compose.onNodeWithText("+1 sec").performClick()
            impact.assertDoesNotExist()
            departure.assertDoesNotExist()

            compose.onNodeWithText("−1 sec").performClick()
            departure.assertIsDisplayed()
            compose.onNodeWithText("−1 sec").performClick()
            impact.assertIsDisplayed()
            departure.assertDoesNotExist()
            assertEquals(before, scene.get())
            val replayed = capture("archived-charge-contact-rewound")
            try { assertTrue(original.sameAs(replayed)) } finally { replayed.recycle() }
        } finally {
            original.recycle()
        }
    }

    @Test fun originalPixelPreparationRetainsTheShieldAndKoWithoutMeasuringMissingCues() = runBlocking<Unit> {
        val input = File(context.cacheDir, "charge-review/pixel.zip")
        assumeTrue("Stage the original November 22 Pixel archive as cache/charge-review/pixel.zip", input.isFile)
        val hash = "fc5e51cc56a26d38ea0a4c9da9f17a45a9e23b9ee94780bf4524003b22585d3f"
        assertEquals(hash, ReplayRetainedAudioRecovery.sha(input.readBytes()))
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val repository = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repository::getPokemonByName, repository::getAllSpeciesNames)
        // The staged video review used by a different test must not affect this archive-only run.
        val scratch = Files.createTempDirectory(context.cacheDir.toPath(), "archive-only-charge-timing-").toFile()
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = scratch
            override fun getCacheDir() = scratch
        }
        try {
            assertNull(ReplayVideoReview.read(isolated.filesDir, archive))
            val state = prepareReplay(isolated, archive, Uri.fromFile(input), lookup, {}, openSavedRevision = input::inputStream)
            val model = requireNotNull(state.playableReplay) { state.error ?: "Preparation did not finish" }.model
            val go = requireNotNull(model.matchStartNanos)
            val shielded = model.sceneAt(go + 106_950_000_000L)
            assertEquals("PLAYER", shielded.protectShield?.defendingSide)
            val firstAce = shielded.chargedMoveActions.single { it.moveName == "Aerial Ace" }
            assertTrue(firstAce.hitsProtectShield)
            assertNull(firstAce.finishingAssociation)
            assertNull(shielded.chargeFinishingVisual)

            val credit = model.finishingChargeAssociations.single { it.moveName == "Aerial Ace" }
            assertEquals("Jumpluff", credit.attackerSpeciesName)
            assertEquals("Gourgeist", BattleSpeciesDisplay.name(credit.recipientSpeciesName))
            assertTrue(credit.moveSourceAtNanos - go in 133_000_000_000L..133_010_000_000L)
            assertNull(credit.reception)
            val inferred = model.sceneAt(credit.landingAtNanos)
            val finalAce = inferred.chargedMoveActions.single { it.finishingAssociation == credit }
            assertFalse(finalAce.hitsProtectShield)
            assertEquals(1, model.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT && it.finishingAttribution == credit })
            // The original recording witnesses these frames, while the original archive has a gap.
            for (offset in listOf(132_465_384_215L, 132_629_561_993L, 134_892_428_660L)) {
                assertNull(model.sceneAt(go + offset).chargeFinishingVisual)
            }
            assertNull(inferred.chargeFinishingVisual)
            assertEquals("LOSS", model.sceneAt(requireNotNull(model.matchEndNanos)).outcome)
            assertEquals(inferred, model.sceneAt(credit.landingAtNanos))
            assertEquals(hash, ReplayRetainedAudioRecovery.sha(input.readBytes()))
        } finally {
            scratch.deleteRecursively()
        }
    }

    private fun capture(name: String): Bitmap = compose.onNodeWithTag("odxfi-crt-bezel")
        .captureToImage().asAndroidBitmap().also { bitmap ->
            File(context.cacheDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
}
