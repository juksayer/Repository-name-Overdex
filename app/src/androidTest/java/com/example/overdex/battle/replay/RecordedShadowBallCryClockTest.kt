package com.example.overdex.battle.replay

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.data.PokemonRepository
import com.example.overdex.data.local.PokedexDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Supply the Nov 24 archives and their saved audio reviews in cache/trial-{clock}.{zip,json}. */
class RecordedShadowBallCryClockTest {
    @Test fun bannerAfterDepartureStillCreditsGolbat() = verify("09-58", 1, 74.493787697, 87.717455082)
    @Test fun onlySecondShadowBallEndsCombat() = verify("10-08", 2, 75.584142159, 85.623161852)

    @Test fun eveningOpponentRemainsThroughSecondShadowBall() = verify("19-30", 2, 79.277002775, 84.459355313)

    @Test fun november26MorningSliverFinishFromOriginalArchive() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(context.filesDir,
            "match_archives/2026-11-26_09-09-08_14f4f930-4074-49eb-afcc-57c1fce50d6f.odxmatch.zip")
        assumeTrue("Requires the November 26 9:09 Moondrop archive", input.isFile)
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val repo = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repo::getPokemonByName, repo::getAllSpeciesNames)
        val ready = prepareReplay(context, archive, Uri.fromFile(input), lookup, {}, openSavedRevision = input::inputStream)
        val model = requireNotNull(ready.replay).model
        val start = requireNotNull(model.matchStartNanos)
        val relevant = model.eventMarkers.filter {
            it.kind == ReplayEventMarkerKind.CHARGED_MOVE || it.kind == ReplayEventMarkerKind.FAINT
        }
        for (marker in relevant) {
            android.util.Log.i("MorningReplayCheck", "${(marker.atNanos - start) / 1e9} ${marker.label}")
        }
        val uses = relevant.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label }
        assertEquals(2, uses.size)
        assertNull(uses.first().finishingAttribution)
        val faint = relevant.single { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }
        val credit = requireNotNull(faint.finishingAttribution) { faint.label }
        assertEquals("Golbat", credit.attackerSpeciesName)
        assertEquals("Shadow Ball", credit.moveName)
        assertEquals("Vaporeon", credit.recipientSpeciesName)
        assertEquals(uses.last().finishingAttribution, credit)
        val impact = model.sceneAt(credit.landingAtNanos)
        assertTrue(impact.chargedMoveActions.any { it.finishingAssociation == credit && it.progress == 1f })
    }

    private fun verify(clock: String, expectedUses: Int, crySeconds: Double, resultSeconds: Double) = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(context.cacheDir, "trial-$clock.zip")
        val review = File(context.cacheDir, "trial-$clock.json")
        assumeTrue("Requires both saved fixtures for $clock", input.isFile && review.isFile)
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val repo = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repo::getPokemonByName, repo::getAllSpeciesNames)
        val savedReadings = Json.decodeFromString<ReplayReviewEvidence>(review.readText())
        val evidence = if (clock == "19-30") {
            val retained = ReplayRetainedSliverReader.read(archive, input::inputStream)
            assertTrue("Native last-ball crop recovered from the archive", retained.lastBallReadings.isNotEmpty())
            savedReadings.copy(retainedSliverEvidence = retained)
        } else savedReadings
        val state = prepareReplay(context, archive, Uri.fromFile(input), lookup, {},
            openSavedRevision = input::inputStream, sharedReadings = evidence)
        val model = requireNotNull(state.replay).model
        val start = requireNotNull(model.matchStartNanos)
        val end = requireNotNull(model.combatEndNanos)
        val result = requireNotNull(model.matchEndNanos)
        assertEquals(crySeconds, (end - start) / 1e9, .000001)
        assertEquals(resultSeconds, (result - start) / 1e9, .000001)
        val uses = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label }
        assertEquals(expectedUses, uses.size)
        for (earlier in uses.dropLast(1)) {
            assertNull(earlier.finishingAttribution)
            val scene = model.sceneAt(earlier.atNanos)
            assertEquals(false, scene.opponent?.isFainted)
            assertTrue(scene.chargedMoveActions.any { it.moveName == "Shadow Ball" && it.finishingAssociation == null })
        }
        if (clock == "19-30") for (ms in 66_535L..79_277L step 50L) {
            assertEquals("Opponent at ${ms}ms", "Vaporeon", model.sceneAt(start + ms * 1_000_000).opponent?.speciesName)
        }
        val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }
        val link = requireNotNull(faint.finishingAttribution)
        assertEquals(link, uses.last().finishingAttribution)
        assertEquals("PLAYER", link.attackingSide)
        assertEquals("Golbat", link.attackerSpeciesName)
        assertEquals("Vaporeon", link.recipientSpeciesName)
        assertEquals("Shadow Ball", link.moveName)
        assertEquals(end, faint.atNanos)
        assertEquals(end, link.landingAtNanos)
        assertNull(link.reception)
        if (expectedUses == 1) assertTrue(link.moveSourceAtNanos > end)
        val decision = requireNotNull(model.faintDecision(faint))
        assertEquals(link, decision.credit)
        if (expectedUses == 2) {
            assertTrue(decision.entries.any { it.atNanos == uses.first().sourceAtNanos && "no KO credit" in it.description })
            assertTrue(decision.entries.any { "live HP columns" in it.description })
        }
        assertEquals(end, decision.entries.single { "departure cry" in it.description }.atNanos)
        val landed = model.sceneAt(end)
        assertTrue(landed.chargedMoveActions.any { it.finishingAssociation == link && it.progress == 1f })
        assertEquals(true, landed.opponent?.isFainted)
        assertTrue(landed.announcement.orEmpty().contains("used Shadow Ball!"))
        assertTrue(landed.combatEnded)
        assertNull(landed.outcome)
        assertEquals("WIN", model.sceneAt(result).outcome)
        assertFalse(model.sceneAt(end - 1).combatEnded)
        assertEquals(landed, model.sceneAt(end))
        assertTrue(model.attackSoundEvents.none { it.atNanos > end })
        assertNull(model.sceneAt(result - 1).outcome)
    }
}
