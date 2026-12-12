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

class RecordedPangoroReplayDeviceTest {
    @Test fun originalArchivePreparesAndRendersTheFinishingDragonTail() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("pangoroTrial") == "true")
        val context = instrumentation.targetContext
        val input = File(context.filesDir,
            "match_archives/2026-11-27_20-59-42_cc1d31e2-7360-4344-b1d0-f0b0285333c8.odxmatch.zip")
        assertTrue(input.isFile)
        val before = ReplayRetainedAudioRecovery.sha(input.readBytes())
        assertEquals("436827d98a5aeadf8f96c55a7753f38da072f833ea23c945db0fc6ed9db01e53", before)
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val repo = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repo::getPokemonByName, repo::getAllSpeciesNames)
        val state = prepareReplay(context, archive, Uri.fromFile(input), lookup, {}, openSavedRevision = input::inputStream)
        val replay = requireNotNull(state.replay).model
        val start = requireNotNull(replay.matchStartNanos)
        val playerFaints = replay.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT && it.side == "PLAYER" }
        val quagsire = playerFaints.single { "Quagsire" in it.label }
        val pangoro = playerFaints.single { "Pangoro" in it.label }
        assertEquals(139.602, (quagsire.atNanos - start) / 1e9, .010)
        assertEquals(155.695, (pangoro.atNanos - start) / 1e9, .002)
        assertEquals("Faint · Pangoro · Dragon Tail by Tyrunt", pangoro.label)
        val credit = requireNotNull(pangoro.finishingAttribution)
        assertNull(credit.reception)
        val frame = replay.sceneAt(pangoro.atNanos)
        assertTrue(frame.player!!.isFainted)
        assertTrue(frame.fastMoveActions.any { it.finishingAssociation == credit && it.progress == 1f })
        assertTrue(replay.faintDecision(pangoro)!!.entries.any { "high-confidence KO credit" in it.description })
        assertFalse(replay.sceneAt(start + 154_375_000_000L).player!!.isFainted)
        assertEquals(frame, replay.sceneAt(pangoro.atNanos))
        assertEquals(before, ReplayRetainedAudioRecovery.sha(input.readBytes()))
    }
}
