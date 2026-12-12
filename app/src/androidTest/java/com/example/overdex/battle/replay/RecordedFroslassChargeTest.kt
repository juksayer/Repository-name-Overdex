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
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedFroslassChargeTest {
    @Test fun originalPixelsThroughPreparedReplay() = runBlocking<Unit> {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.filesDir, "match_archives").listFiles()?.singleOrNull { "e4ce20ad" in it.name }
        assumeTrue(file != null)
        val input = requireNotNull(file)
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val repo = PokemonRepository(PokedexDatabase.getDatabase(ctx).pokemonDao(), LocalSpriteProvider(ctx.assets), GameMasterLoader(ctx))
        val lookup = ReplayReferenceLookup.fromRepository(repo::getPokemonByName, repo::getAllSpeciesNames)
        val state = prepareReplay(ctx, archive, Uri.fromFile(input), lookup, {}, openSavedRevision = input::inputStream)
        val model = requireNotNull(state.replay).model
        val markers = model.eventMarkers.filter { it.finishingAttribution?.recipientSpeciesName == "Froslass" }
        val faint = markers.singleOrNull { it.kind == ReplayEventMarkerKind.FAINT }
        assertNotNull("Ending readings: ${state.replay.reviewEvidence.endingReview.announcements}; markers: ${model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE }.map { it.label }}", faint)
        val link = requireNotNull(faint).finishingAttribution as ReplayFinishingChargeAssociation
        assertEquals("Hydreigon", link.attackerSpeciesName)
        assertEquals("Brutal Swing", link.moveName)
        assertEquals(link, markers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE }.finishingAttribution)
        assertTrue(model.sceneAt(link.landingAtNanos).chargedMoveActions.any { it.finishingAssociation == link && it.progress == 1f })
        assertTrue(model.sceneAt(faint.atNanos).opponent!!.isFainted)
        assertNull(model.matchEndNanos)
    }
}
