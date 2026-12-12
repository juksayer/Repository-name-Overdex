package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedBattleCryLocalized
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedLileepHpHandoffTest {
    @Test fun earlyOpponentDamageBelongsToLileepNotPhantump() {
        val file = System.getenv("OVERDEX_DEC05_LILEEP_HP_HANDOFF")?.let(::File)
        assumeTrue("Set OVERDEX_DEC05_LILEEP_HP_HANDOFF to the original Razor Leaf archive", file?.isFile == true)
        val archive = requireNotNull(file).inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val original = MatchArchiveSerializer.serialize(archive)
        val model = MatchReplayModel(archive)
        val go = requireNotNull(model.matchStartNanos)
        fun at(millis: Long) = model.sceneAt(go + millis * 1_000_000L)
        assertEquals("Phantump", at(23_200).opponent?.speciesName)
        assertEquals("Lileep", at(23_550).opponent?.speciesName)
        assertEquals(.936f, requireNotNull(at(23_550).opponentHp?.filledFraction), .006f)
        fun hpAt(offset: Long) = requireNotNull(model.sceneAt(go + offset).opponentHp?.filledFraction)
        assertEquals(.936f, hpAt(23_773_457_232L - 1), .001f)
        assertEquals(.910f, hpAt(23_773_457_232L), .001f)
        assertEquals(.910f, hpAt(24_599_169_847L - 1), .001f)
        assertEquals(.878f, hpAt(24_599_169_847L), .001f)
        assertEquals("Lileep", at(25_450).opponent?.speciesName)
        assertFalse(requireNotNull(at(24_900).opponent).isFainted)
        assertEquals(original, MatchArchiveSerializer.serialize(archive))

        val noEntranceCry = archive.copy(articles = archive.articles.filterNot {
            (it.payload as? ArchivedBattleCryLocalized)?.speciesId == 345 && it.monotonicTimeNanos in go..(go + 26_000_000_000L)
        })
        assertNotEquals("Lileep", MatchReplayModel(noEntranceCry).sceneAt(go + 23_550_000_000L).opponent?.speciesName)
    }
}
