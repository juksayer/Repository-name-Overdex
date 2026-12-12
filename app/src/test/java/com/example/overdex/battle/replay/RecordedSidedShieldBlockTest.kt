package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedSidedShieldBlockTest {
    private fun archiveFile(id: String): File {
        val root = File(System.getenv("OVERDEX_SIDED_SHIELD_PAIR")
            ?: "/mnt/overdex-backup/archives/2026-12-01-moondrop-shield-pair")
        val file = root.listFiles().orEmpty().singleOrNull { id in it.name && it.name.endsWith(".odxmatch.zip") }
        assumeTrue("Saved Dec. 1 shield fixture unavailable", file != null)
        return requireNotNull(file)
    }

    private fun archive(id: String): MatchArchive = ZipFile(archiveFile(id)).use {
        MatchArchiveSerializer.deserialize(it.getInputStream(it.getEntry("timeline.json")).bufferedReader().readText())
    }

    @Test fun dragonPulseTextDoesNotInventOpponentShield() =
        verify("ab9cd806", "f355d1ac", "OPPONENT", "Dragon Pulse")

    @Test fun superpowerTextDoesNotInventPlayerShield() =
        verify("20c84c0d", "d7aa0b2f", "PLAYER", "Superpower")

    @Test fun hydroPumpRetainedFacetStillShowsThePlayerShield() {
        val matchId = "ab9cd806"
        val archive = archive(matchId)
        val frame = ReplayShieldPanel.candidates(archive.articles).single { it.articleId.startsWith("f0fc9922") }
        val crop = frame.payload as ArchivedCropCaptured
        val image = ZipFile(archiveFile(matchId)).use { zip ->
            zip.getInputStream(zip.getEntry(crop.artifactPath)).use(javax.imageio.ImageIO::read)
        }
        val reading = requireNotNull(ReplayShieldPanel.inspect(frame, image::getRGB))
        val at = requireNotNull(frame.monotonicTimeNanos)
        val withoutLaterCounts = archive.copy(articles = archive.articles.filterNot {
            it.payload is ArchivedPlayerShieldCountMeasured && (it.monotonicTimeNanos ?: Long.MAX_VALUE) >= at
        })
        val model = MatchReplayModel(withoutLaterCounts, shieldPanelReadings = listOf(reading))
        assertEquals(2, model.sceneAt(at).playerResources.shields)
        assertTrue(model.eventMarkers.none { it.kind == ReplayEventMarkerKind.SHIELD && it.side == "PLAYER" && it.atNanos >= at })
        val charge = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && frame.articleId in it.sourceArticleIds }
        assertTrue(charge.inferenceExplanation.orEmpty().contains("Protect Shield visible"))
        assertTrue(charge.inferenceExplanation.orEmpty().contains("Shield spend not confirmed"))
        assertTrue((at..(at + 3_000_000_000L) step 50_000_000L).any {
            val scene = model.sceneAt(it)
            scene.protectShield?.defendingSide == "PLAYER" &&
                scene.chargedMoveActions.any { charge -> charge.moveName == "Hydro Pump" && charge.hitsProtectShield }
        })
    }

    private fun verify(matchId: String, blockId: String, defender: String, move: String) {
        val original = archive(matchId)
        val block = original.articles.single { it.articleId.startsWith(blockId) }
        val at = requireNotNull(block.monotonicTimeNanos)
        val attack = original.articles.filter { row ->
            val p = row.payload as? ArchivedChargedMoveEnergySpent
            p?.moveName == move && p.side != defender &&
                row.monotonicTimeNanos?.let { at - it in 0..4_500_000_000L } == true
        }.single()
        val release = requireNotNull(attack.monotonicTimeNanos)
        val withoutCounts = original.copy(articles = original.articles.filterNot { row ->
            row.payload is ArchivedPlayerShieldCountMeasured ||
                (row.payload as? ArchivedOpponentBattleResourceCountMeasured)?.resource == "SHIELDS"
        })
        fun MatchReplayModel.blockedScene() = (release..at + 3_000_000_000L step 50_000_000L)
            .asSequence().map { it to sceneAt(it) }.firstOrNull { (_, scene) ->
                scene.announcement?.contains("blocked", ignoreCase = true) == true
            }
        val model = MatchReplayModel(withoutCounts)
        val (visualAt, scene) = requireNotNull(model.blockedScene())
        assertNull(scene.protectShield)
        assertNull(scene.playerResources.shields)
        assertNull(scene.opponentResources.shields)
        assertTrue(scene.announcement.orEmpty().contains(move))
        assertTrue(model.eventMarkers.none { it.kind == ReplayEventMarkerKind.SHIELD })
        model.sceneAt(at + 4_000_000_000L)
        assertEquals(scene, model.sceneAt(visualAt))
        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
            block.articleId in it.sourceArticleIds }
        assertTrue(model.eventSources(marker).any { it.id == block.articleId && it.description == "BLOCKED!" })
        assertTrue(marker.inferenceExplanation.orEmpty().contains("Shield spend not confirmed"))

        val without = withoutCounts.articles - block
        assertNull(MatchReplayModel(withoutCounts.copy(articles = without)).blockedScene())
        val wrong = block.copy(sourceId = if (defender == "PLAYER")
            "OPPONENT_HP_EFFECTIVENESS_TEXT_WITNESS" else "PLAYER_HP_EFFECTIVENESS_TEXT_WITNESS")
        assertNull(MatchReplayModel(withoutCounts.copy(articles = without + wrong)).blockedScene())
        val boundary = block.copy(articleId = "test-new-charge-boundary", sourceId = "ATTACK_INCOMING_WITNESS",
            monotonicTimeNanos = at - 500_000_000L, payload = ArchivedAttackIncoming)
        assertNull(MatchReplayModel(withoutCounts.copy(articles = withoutCounts.articles + boundary)).blockedScene())
    }
}
