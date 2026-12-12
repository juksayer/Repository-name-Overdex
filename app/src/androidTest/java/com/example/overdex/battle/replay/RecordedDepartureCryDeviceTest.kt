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

/** Supply read-only copies of the November 23 archives and their original review evidence in cacheDir. */
class RecordedDepartureCryDeviceTest {
    @Test fun lastVaporeonFaintsExactlyOnceOnItsDepartureCry() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(context.cacheDir, "nov23-2037.zip")
        val readings = File(context.cacheDir, "nov23-2037.json")
        assumeTrue(input.isFile && readings.isFile)
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val database = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(database::getPokemonByName, database::getAllSpeciesNames)
        val reviewed = Json.decodeFromString<ReplayReviewEvidence>(readings.readText())
        val prepared = prepareReplay(context, archive, Uri.fromFile(input), lookup, {},
            openSavedRevision = input::inputStream, sharedReadings = reviewed)
        assertTrue(prepared.error, prepared.complete)
        val model = requireNotNull(prepared.replay).model
        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }
        assertEquals(83_041_637_914_872L, marker.atNanos)
        assertEquals("OPPONENT", marker.side)
        val uses = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label }
        assertEquals(2, uses.size)
        assertNull(uses.first().finishingAttribution)
        val credit = marker.finishingAttribution as ReplayFinishingChargeAssociation
        assertEquals("Golbat", credit.attackerSpeciesName)
        assertEquals("Vaporeon", credit.recipientSpeciesName)
        assertEquals("Shadow Ball", credit.moveName)
        assertEquals(credit, uses.last().finishingAttribution)
        val landing = model.sceneAt(credit.landingAtNanos)
        assertTrue(landing.chargedMoveActions.any { it.progress == 1f && it.finishingAssociation == credit })
        assertFalse(model.sceneAt(uses.first().atNanos + 2_000_000_000L).opponent!!.isFainted)
        assertEquals(landing, model.sceneAt(credit.landingAtNanos))
        assertTrue(model.sceneAt(marker.atNanos).opponent!!.isFainted)
        assertFalse(model.sceneAt(marker.atNanos - 1_000_000_000L).opponent!!.isFainted)
        assertTrue(model.sceneAt(marker.atNanos).opponent!!.isFainted)
        // Remove one input stream at a time from a copy. The retained review
        // contains opponent identities and audio, with no prepared KO attribution.
        for (missing in listOf("PLAYER_SPECIES_OVERLAY_PIPELINE_OCR_RAW", "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS")) {
            val copy = archive.copy(articles = archive.articles.filterNot { it.sourceId == missing })
            val reconstructed = prepareReplay(context, copy, null, lookup, {}, sharedReadings = reviewed)
            val replay = requireNotNull(reconstructed.replay).model
            val survivor = replay.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label }
            assertEquals(missing, 2, survivor.size)
            assertNull(missing, survivor.first().finishingAttribution)
            val ko = replay.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }
            val link = ko.finishingAttribution as? ReplayFinishingChargeAssociation
            assertNotNull(missing, link)
            assertEquals(missing, credit.moveSourceAtNanos, link!!.moveSourceAtNanos)
            assertEquals(missing, credit.attackerSpeciesName, link.attackerSpeciesName)
            assertEquals(missing, marker.atNanos, ko.atNanos)
            assertEquals(missing, link, survivor.last().finishingAttribution)
        }
    }

    @Test fun savedWeatherBallAndSurvivingLeafBlade() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(database::getPokemonByName, database::getAllSpeciesNames)
        for (stamp in listOf("1732", "1734")) {
            val input = File(context.cacheDir, "nov23-$stamp.zip")
            val readings = File(context.cacheDir, "nov23-$stamp.json")
            assumeTrue(input.isFile && readings.isFile)
            val archive = input.inputStream().use(MatchArchivePackageReader::read)
            val prepared = prepareReplay(context, archive, Uri.fromFile(input), lookup, {},
                openSavedRevision = input::inputStream, sharedReadings = Json.decodeFromString(readings.readText()))
            assertTrue(prepared.error, prepared.complete)
            val model = requireNotNull(prepared.replay).model
            if (stamp == "1734") {
                assertFalse(model.finishingAttributions.any { it.recipientSpeciesName == "Blastoise" })
                continue
            }
            val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Jumpluff" in it.label }
            val link = faint.finishingAttribution as ReplayFinishingChargeAssociation
            assertEquals("Abomasnow", link.attackerSpeciesName)
            assertEquals("Weather Ball (Ice)", link.moveName)
            val landing = model.sceneAt(link.landingAtNanos)
            assertTrue(landing.chargedMoveActions.any { it.finishingAssociation == link })
            assertTrue(model.sceneAt(faint.atNanos).player!!.isFainted)
            assertEquals(landing, model.sceneAt(link.landingAtNanos))
        }
    }
}
