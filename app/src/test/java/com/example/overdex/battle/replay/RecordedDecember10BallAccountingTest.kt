package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.MatchArchiveSerializer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class RecordedDecember10BallAccountingTest {
    @Test fun `Camerupt's witnessed final cry clears the last displayed ball without rewriting the save`() {
        val path = System.getenv("OVERDEX_DEC10_BALL_ARCHIVE")
        assumeTrue("Set OVERDEX_DEC10_BALL_ARCHIVE to the original 07:46 Moondrop ZIP", !path.isNullOrBlank())
        val file = File(requireNotNull(path))
        val expected = "f89da0f21f964c81b298ca777ea8f96e3ab8a40e32237fdc1f51556ba1918e0a"
        assertEquals(expected, ReplayRetainedAudioRecovery.sha(file.readBytes()))
        val archive = ZipFile(file).use { zip ->
            zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use {
                MatchArchiveSerializer.deserialize(it.readText())
            }
        }
        val replay = MatchReplayModel(archive)
        val go = requireNotNull(replay.matchStartNanos)
        fun at(ms: Long) = replay.sceneAt(go + ms * 1_000_000)
        assertEquals(3, at(3_000).playerResources.pokeBalls)
        assertEquals(2, at(55_500).playerResources.pokeBalls)
        assertEquals(1, at(136_500).playerResources.pokeBalls)
        val ending = at(138_000)
        assertEquals("Camerupt", ending.player?.speciesName)
        assertTrue(ending.player!!.isFainted)
        assertEquals(0, ending.playerResources.pokeBalls)
        assertEquals(2, ending.opponentResources.pokeBalls)
        assertEquals(1, at(136_500).playerResources.pokeBalls)
        assertEquals(expected, ReplayRetainedAudioRecovery.sha(file.readBytes()))
    }

    @Test fun `late second opposing ball loss does not blank the independently confirmed Tinkaton`() {
        val path = System.getenv("OVERDEX_DEC10_TINKATON_ARCHIVE")
        assumeTrue("Set OVERDEX_DEC10_TINKATON_ARCHIVE to the original 07:50 Moondrop ZIP", !path.isNullOrBlank())
        val file = File(requireNotNull(path))
        assertEquals("c4ba155a43c54f1d845885247de93e48dd89454b2ccf700923bfcd8ca8d760f3",
            ReplayRetainedAudioRecovery.sha(file.readBytes()))
        val archive = ZipFile(file).use { zip ->
            zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use {
                MatchArchiveSerializer.deserialize(it.readText())
            }
        }
        val replay = MatchReplayModel(archive)
        val go = requireNotNull(replay.matchStartNanos)
        assertEquals(2, replay.sceneAt(go + 119_700_000_000).opponentResources.pokeBalls)
        for (ms in listOf(121_000L, 124_000L, 128_000L)) {
            val scene = replay.sceneAt(go + ms * 1_000_000L)
            assertEquals("Tinkaton at ${ms}ms", "Tinkaton", scene.opponent?.speciesName)
            assertFalse(scene.opponent!!.isFainted)
            assertEquals(1, scene.opponentResources.pokeBalls)
        }
        assertTrue(replay.eventMarkers.any { it.kind == ReplayEventMarkerKind.FAINT &&
            it.side == "OPPONENT" && it.label.contains("Unknown Pokémon") })
    }

}
