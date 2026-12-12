package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class RecordedDec6ShieldsAndSpriteRechecksTest {
    private fun archive(): MatchArchive {
        val source = System.getenv("OVERDEX_DEC06_SHIELD_GAPS")?.let(::File)
        assumeTrue(source?.isFile == true)
        return source!!.inputStream().use { MatchArchivePackageReader.read(it) }
    }

    @Test fun `two independent blocks allocate two shield spends but not Disguise`() {
        val archive = archive()
        fun shields(model: MatchReplayModel, atMs: Long) =
            model.sceneAt(model.matchStartNanos!! + atMs * 1_000_000)
                .chargedMoveActions.filter { it.hitsProtectShield }.map { it.moveName }
        val model = MatchReplayModel(archive)
        assertEquals(listOf("Brutal Swing"), shields(model, 49_000))
        assertEquals(listOf("Seed Bomb"), shields(model, 77_600))
        assertTrue(shields(model, 143_800).isEmpty()) // Mimikyu with no native shields.
        val go = model.matchStartNanos!!
        val withoutFirstBlock = MatchReplayModel(archive.copy(articles = archive.articles.filterNot {
            it.sourceId == "MATCH_OUTCOME_TEXT_WITNESS" &&
                it.monotonicTimeNanos?.let { at -> at - go in 51_200_000_000..51_300_000_000 } == true &&
                (it.payload as? ArchivedRawText)?.value == "BLOCKED!"
        }))
        assertTrue(shields(withoutFirstBlock, 49_000).isEmpty())
        assertTrue(shields(withoutFirstBlock, 77_600).isEmpty()) // The 2→0 count alone cannot assign either spend.
    }

    @Test fun `same-appearance rechecks hold sprites but never add another active identity or erase actual switches`() {
        val model = MatchReplayModel(archive())
        val start = model.matchStartNanos!!
        fun at(ms: Long) = model.sceneAt(start + ms * 1_000_000)
        assertEquals("Gourgeist", at(67_000).heldPlayerSprite?.speciesName)
        assertNull(at(67_000).player)
        assertEquals("Mimikyu", at(130_000).heldOpponentSprite?.speciesName)
        assertNull(at(130_000).opponent)
        assertEquals("Camerupt", at(151_100).heldPlayerSprite?.speciesName)
        assertNull(at(119_850).heldPlayerSprite) // Different next player appearance.
        assertNull(at(155_100).heldOpponentSprite) // Recorded loss; do not retain Mimikyu.
        assertEquals(1, at(155_100).opponentResources.pokeBalls)
    }
}
