package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedFearowReplayTest {
    private fun match(): MatchArchive {
        val dir = File(System.getenv("OVERDEX_FEAROW_FIXTURE_DIR")
            ?: "/mnt/overdex-backup/archives/2026-12-02-moondrop-replay")
        val file = dir.listFiles()?.singleOrNull { "e60eba11" in it.name && it.name.endsWith(".odxmatch.zip") }
        assumeTrue("Saved Fearow match fixture unavailable", file != null)
        return ZipFile(requireNotNull(file)).use { zip ->
            zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use {
                MatchArchiveSerializer.deserialize(it.readText())
            }
        }
    }

    @Test fun lateBlocksStillAnimateAtTheCorrectBrutalSwingAndNotTheThird() {
        val archive = match()
        val model = MatchReplayModel(archive)
        val charges = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Brutal Swing" in it.label }
        assertEquals(3, charges.size)
        for ((index, charge) in charges.withIndex()) {
            val source = model.eventSources(charge)
            val block = source.singleOrNull { it.description == "BLOCKED!" }?.atNanos
            val at = charge.sourceAtNanos
            val impact = (at..(at + 2_000_000_000L) step 25_000_000L).firstOrNull {
                val scene = model.sceneAt(it)
                scene.protectShield?.defendingSide == "OPPONENT" &&
                    scene.chargedMoveActions.any { c -> c.moveName == "Brutal Swing" && c.hitsProtectShield }
            }
            if (index < 2) {
                assertNotNull("No block citation for charge ${index+1}", block)
                assertNotNull("No visible opponent shield for charge ${index+1}", impact)
                assertTrue(requireNotNull(impact) < requireNotNull(block))
            } else {
                assertNull(block)
                assertNull(impact)
            }
        }
    }

    @Test fun lateGenericBlockCannotBeAssignedWithoutTheDefenderCountDrop() {
        val archive = match()
        val model = MatchReplayModel(archive.copy(articles = archive.articles.filterNot {
            (it.payload as? ArchivedOpponentBattleResourceCountMeasured)?.resource == "SHIELDS"
        }))
        val go = requireNotNull(model.matchStartNanos)
        assertTrue((go + 16_700_000_000L..go + 19_000_000_000L step 100_000_000L).none {
            model.sceneAt(it).protectShield?.defendingSide == "OPPONENT"
        })
    }

    @Test fun openingHpFallsOnTwoCadencedImpactsInsteadOfOneLargeChunk() {
        val model = MatchReplayModel(match())
        val go = requireNotNull(model.matchStartNanos)
        val hits = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAST_MOVE &&
            it.side == "PLAYER" && it.atNanos in go..(go + 8_000_000_000L) &&
            it.label.startsWith("HP step") }
        assertEquals("Opening HP timeline: ${model.eventMarkers.take(25)}", 2, hits.size)
        assertEquals(2_500_000_000L, hits.last().atNanos - hits.first().atNanos)
        val initial = model.sceneAt(hits.first().atNanos - 1).opponentHp!!.filledFraction!!
        val middle = model.sceneAt(hits.first().atNanos).opponentHp!!
        val final = model.sceneAt(hits.last().atNanos).opponentHp!!
        assertEquals(.995f, initial, .01f)
        assertEquals(.862f, middle.filledFraction!!, .01f)
        assertEquals(.706f, final.filledFraction!!, .01f)
        assertTrue(middle.damageTimingReconstructed && middle.estimatedBetweenMeasurements)
        assertTrue(final.damageTimingReconstructed)
        assertEquals(middle, model.sceneAt(hits.first().atNanos).opponentHp)
    }

    @Test fun missingMiddlePlateauDoesNotTurnAnAggregateIntoExtraHits() {
        val archive = match()
        val model = MatchReplayModel(archive.copy(articles = archive.articles.filterNot {
            val p = it.payload as? ArchivedActiveHpBarMeasured
            p?.side == "OPPONENT" && p.filledFraction in .84f.. .87f
        }))
        val go = requireNotNull(model.matchStartNanos)
        assertTrue(model.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAST_MOVE &&
            it.side == "PLAYER" && it.atNanos in go..(go + 8_000_000_000L) && it.label.startsWith("HP step") })
    }
}
