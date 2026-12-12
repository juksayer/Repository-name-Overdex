package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class RecordedGolbat1528ReplayTest {
    private lateinit var archive: MatchArchive
    private var go = 0L

    @Before fun openArchive() {
        val path = System.getenv("OVERDEX_GOLBAT_1528_ARCHIVE")
        assumeTrue("Set OVERDEX_GOLBAT_1528_ARCHIVE to the preserved 3:28 match", !path.isNullOrEmpty())
        archive = ZipFile(requireNotNull(path)).use { zip ->
            zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use {
                MatchArchiveSerializer.deserialize(it.readText())
            }
        }
        go = archive.articles.single { it.payload == ArchivedMatchStarted }.monotonicTimeNanos!!
    }

    private fun replay(vararg omitted: String): MatchReplayModel {
        val gm = GameMasterLoader { File("src/main/assets/gamemaster.json").readText() }
        val names = MatchReplayModel.referencedSpeciesNames(archive)
        val species = gm.allPokemon().filter { it.speciesName in names }.associateBy { it.speciesName }
        fun moves(fast: Boolean) = species.mapValues { (_, pokemon) ->
            (if (fast) pokemon.fastMoves else pokemon.chargedMoves).mapNotNull(gm::getMove).map { move ->
                Move(move.name, PokemonType.valueOf(move.type.uppercase()), move.power,
                    if (fast) move.energyGain else abs(move.energy), fast, turns = move.turns.takeIf { fast })
            }
        }
        return MatchReplayModel(archive.copy(articles = archive.articles.filterNot { it.articleId in omitted }),
            species.mapValues { it.value.dex }, fastMovesBySpeciesName = moves(true), chargedMovesBySpeciesName = moves(false))
    }

    @Test fun `keep Sealeo visible and distinguish the two Shadow Balls`() {
        val model = replay()
        for (ms in 23_700..56_900 step 25) {
            val opponent = model.sceneAt(go + ms * 1_000_000L).opponent
            assertEquals("Opponent at ${ms}ms", "Sealeo", opponent?.speciesName)
            assertFalse(requireNotNull(opponent).isFainted)
        }
        val attacks = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label }
        assertEquals(2, attacks.size)
        val earlier = attacks.first()
        assertEquals(archive.articles.single { it.articleId == FIRST }.monotonicTimeNanos, earlier.atNanos)
        assertTrue(earlier.sourceArticleIds.containsAll(listOf(FIRST, REPEAT)))
        assertNull(earlier.finishingAttribution)
        ReplayKoScore.check("Vaporeon second Shadow Ball", model, model.eventMarkers.singleOrNull {
            it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label
        }, "Vaporeon", "Golbat", "Shadow Ball")
        val credit = model.finishingChargeAssociations.single { it.recipientSpeciesName == "Vaporeon" }
        assertEquals("Golbat", credit.attackerSpeciesName)
        assertEquals("Shadow Ball", credit.moveName)
        assertEquals(credit, attacks.last().finishingAttribution)
        assertEquals(archive.articles.single { it.articleId == VAPOREON_CRY }.monotonicTimeNanos, credit.faintSourceAtNanos)
        assertEquals(credit, model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT &&
            "Vaporeon" in it.label }.finishingAttribution)
        val landing = model.sceneAt(credit.landingAtNanos)
        assertEquals(credit, landing.chargedMoveActions.single { it.moveName == "Shadow Ball" }.finishingAssociation)
        model.sceneAt(go + 30_000_000_000L)
        assertEquals(landing, model.sceneAt(credit.landingAtNanos))
    }

    @Test fun `a lone clipped nickname banner cannot borrow the later KO move name`() {
        val model = replay(REPEAT)
        val attacks = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE }
        assertTrue(attacks.any { it.atNanos - go in 72_350_000_000L..72_360_000_000L && "unknown" in it.label })
        assertEquals(1, attacks.count { "Shadow Ball" in it.label })
    }

    @Test fun `an entry without the pre-count native badge leaves a later check open`() {
        val model = replay(SEA_BADGE)
        val scene = model.sceneAt(go + 30_000_000_000L)
        assertNull(scene.opponent)
    }

    private companion object {
        const val FIRST = "2c1b64d5-bf52-4442-8ad3-645950af1832"
        const val REPEAT = "680807c2-7daf-4169-9a51-6a6ec6f0b11b"
        const val SEA_BADGE = "ff4f9327-0d6f-4047-b422-67690ec7660e"
        const val VAPOREON_CRY = "f88dbd3f-9efc-4419-a41e-6454a340ad3a"
    }
}
