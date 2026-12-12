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

class RecordedLateVaporeonReplayTest {
    @Test fun missingEntranceCry() = checkReplay("23-22")
    @Test fun separateEntranceAndDepartureCries() = checkReplay("23-33")

    @Test fun singleMorningShadowBall() = checkReplay("10-10", 1)

    private fun checkReplay(clock: String, expected: Int = 2) = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(context.cacheDir, "trial-$clock.zip")
        assumeTrue(input.isFile)
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val repository = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repository::getPokemonByName, repository::getAllSpeciesNames)
        val preparation = prepareReplay(context, archive, Uri.fromFile(input), lookup, {},
            openSavedRevision = input::inputStream)
        assertTrue(preparation.complete)
        val replay = requireNotNull(preparation.replay).model
        val start = replay.matchStartNanos!!
        File(context.cacheDir, "trial-$clock-result.txt").bufferedWriter().use { w ->
            w.appendLine("complete=${preparation.complete} error=${preparation.error}")
            for (m in replay.eventMarkers.filter { it.kind in setOf(ReplayEventMarkerKind.CHARGED_MOVE, ReplayEventMarkerKind.FAINT) }) {
                w.appendLine("${(m.atNanos-start)/1e9} ${m.label} credit=${m.finishingAttribution?.attackerSpeciesName} ${m.finishingAttribution?.moveName}")
            }
        }
        val charges = replay.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label }
        assertEquals(expected, charges.size)
        charges.dropLast(1).forEach { assertNull(it.finishingAttribution) }
        val faint = replay.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }
        val link = requireNotNull(faint.finishingAttribution)
        assertEquals("Golbat", link.attackerSpeciesName)
        assertEquals("Shadow Ball", link.moveName)
        assertEquals(link, charges.last().finishingAttribution)
        val landing = replay.sceneAt(faint.atNanos)
        assertTrue(landing.chargedMoveActions.any { it.finishingAssociation == link && it.progress == 1f })
        replay.sceneAt(charges.first().atNanos)
        assertEquals(landing, replay.sceneAt(faint.atNanos))
    }
}
