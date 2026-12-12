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

class RecordedMissingTickReplayTest {
    @Test fun preparedSavedMatchesRespectTheFaintWindow() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.filesDir, "match_archives")
        val cases = mapOf(
            "9489a918" to "34c7a814aa2a2d84228c13382a88ae077be7f94a8bcef767ff40c8a204ccdfa9",
            "acae1d92" to "a93674864b122a787a366fc3c2d1dbb73f90f66e3c306872520d52f5dcad3fac",
        )
        val repo = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repo::getPokemonByName, repo::getAllSpeciesNames)
        for ((id, hash) in cases) {
            val file = dir.listFiles()?.singleOrNull { id in it.name }
            assumeTrue(file != null)
            val input = requireNotNull(file)
            assertEquals(hash, ReplayRetainedAudioRecovery.sha(input.readBytes()))
            val archive = input.inputStream().use(MatchArchivePackageReader::read)
            val state = prepareReplay(context, archive, Uri.fromFile(input), lookup, {}, openSavedRevision = input::inputStream)
            assertTrue(state.complete)
            val model = requireNotNull(state.replay).model
            if (id == "9489a918") {
                val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }
                val link = faint.finishingAttribution as ReplayFinishingFastAssociation
                assertEquals("Golbat", link.attackerSpeciesName)
                assertEquals("Wing Attack", link.moveName)
                assertNull(link.reception)
                assertEquals(1,model.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAST_MOVE && it.finishingAttribution == link })
                val atHit = model.sceneAt(link.landingAtNanos)
                assertEquals(1,atHit.fastMoveActions.count { it.finishingAssociation == link })
                assertTrue(model.sceneAt(faint.atNanos).opponent!!.isFainted)
                assertEquals(atHit, model.sceneAt(link.landingAtNanos))
            } else {
                assertTrue(model.eventMarkers.any { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Discharge" in it.label })
                assertTrue(model.finishingFastMoveAssociations.none { it.recipientSpeciesName == "Galvantula" })
            }
            assertEquals(hash, ReplayRetainedAudioRecovery.sha(input.readBytes()))
        }
    }
}
