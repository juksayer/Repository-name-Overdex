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

class RecordedMoondropAnnouncementNamesTest {
    @Test fun preparedReplayIncludesTheFinalEnergyBallAndGravelerFaint() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(context.cacheDir, "nov23-1047.zip")
        assumeTrue(input.isFile)
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val repository = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repository::getPokemonByName, repository::getAllSpeciesNames)
        val replay = requireNotNull(prepareReplay(context, archive, Uri.fromFile(input), lookup, {},
            openSavedRevision = input::inputStream).replay).model
        val charges = replay.attackSoundEvents.filter { it.charged }
        assertEquals(listOf("Poison Fang", "Poison Fang", "Mud Bomb", "Close Combat", "Energy Ball",
            "Mud Bomb", "Mud Bomb", "Energy Ball", "Energy Ball"), charges.map { it.moveName })
        assertEquals("Jumpluff", replay.sceneAt(charges.last().atNanos).player?.speciesName)
        val finish = replay.finishingChargeAssociations.single { it.recipientSpeciesName == "Graveler" }
        assertEquals(charges.last().atNanos, finish.moveSourceAtNanos)
        assertEquals("Jumpluff", finish.attackerSpeciesName)
        assertTrue(replay.sceneAt(finish.faintSourceAtNanos + 500_000_000L).opponent!!.isFainted)
        val fairyWinds = replay.eventMarkers.filter {
            it.kind == ReplayEventMarkerKind.FAST_MOVE && it.side == "PLAYER" &&
                replay.sceneAt(it.atNanos).player?.speciesName == "Jumpluff"
        }
        assertTrue(fairyWinds.isNotEmpty())
        assertTrue(fairyWinds.map { it.label }.toString(), fairyWinds.all { "Fairy Wind" in it.label })
    }
}
