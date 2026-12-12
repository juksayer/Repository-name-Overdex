package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import org.junit.Assert.*
import org.junit.Test
import java.util.zip.GZIPInputStream

class ReplayBurstFaintTest {
    private val videoOriginNanos = 49487111510645L
    private val collapseAtNanos = videoOriginNanos + 137_900_000_000L
    private val clearAtNanos = videoOriginNanos + 138_550_000_000L

    private fun recorded(): MatchArchive = GZIPInputStream(requireNotNull(javaClass.getResourceAsStream(
        "/battle/recorded-evidence/vis14/moondrop-1605-burst-control.json.gz"
    ))).bufferedReader().use { MatchArchiveSerializer.deserialize(it.readText()) }

    @Test fun `saved final Swampert has a replay faint with no attack testimony`() {
        val archive = recorded()
        val original = MatchArchiveSerializer.serialize(archive)
        val result = ReplayBurstFaint.resolve(archive.articles.mapNotNull { it.terminalFinishRecord() }).single()
        assertEquals("Swampert", result.faint.owner.speciesName)
        assertEquals(clearAtNanos, result.faint.atNanos)
        assertEquals(ReplayFaintVisualInterval(collapseAtNanos, clearAtNanos), result.visualInterval)
        val model = MatchReplayModel(archive)
        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT }
        assertTrue(marker.label, marker.label.contains("Swampert") && marker.label.contains("inferred") &&
            marker.label.contains("finishing move unknown"))
        assertNull(marker.finishingAttribution)
        assertNull(marker.lastWitnessedAttack)
        assertTrue(marker.faintTiming is ReplayFaintTiming.Window)
        assertTrue(model.sceneAt(result.faint.atNanos).opponent!!.isFainted)
        assertTrue(marker.sourceArticleIds.containsAll(result.faint.evidenceReferences))
        assertEquals(original,MatchArchiveSerializer.serialize(archive))
        assertEquals(result, ReplayBurstFaint.resolve(archive.articles.reversed().mapNotNull { it.terminalFinishRecord() }).single())
    }

    @Test fun `saved collapse finishes on its clear frame and restores the same poses when seeking backwards`() {
        val archive = recorded()
        val original = MatchArchiveSerializer.serialize(archive)
        val model = MatchReplayModel(archive)
        val middle = collapseAtNanos + 325_000_000L
        val cursors = listOf(collapseAtNanos - 1, collapseAtNanos, middle, clearAtNanos - 1, clearAtNanos)
        fun poseAt(cursor: Long): ReplayCombatantEndPose? {
            val scene = model.sceneAt(cursor)
            assertEquals("Swampert", scene.opponent?.speciesName)
            assertEquals(cursor >= clearAtNanos, scene.opponent?.isFainted)
            assertNull(scene.playerFaintVisualInterval)
            return ReplayCombatantEndPose.at(scene.opponent, cursor, false, scene.opponentFaintVisualInterval)
        }
        val forward = cursors.map(::poseAt)
        assertNull(forward[0])
        assertEquals(1f, forward[1]!!.opacity, 0f)
        assertTrue(forward[2]!!.rotationDegrees in 1f..89f)
        assertTrue(forward[3]!!.opacity > 0f)
        assertEquals(0f, forward[4]!!.opacity, 0f)
        assertEquals(forward.reversed(), cursors.reversed().map(::poseAt))
        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT }
        assertEquals(clearAtNanos, marker.atNanos)
        assertEquals(clearAtNanos, marker.sourceAtNanos)
        assertNull(marker.finishingAttribution)
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
    }

    @Test fun `an earlier acoustic faint timestamp cannot start the measured collapse pose early`() {
        val scene = MatchReplayModel(recorded()).sceneAt(collapseAtNanos - 1)
        val earlierCry = videoOriginNanos + 137_014_750_000L
        val opponent = scene.opponent!!.copy(isFainted = true, faintedAtNanos = earlierCry,
            knockoutPresentationAtNanos = earlierCry)
        val interval = requireNotNull(scene.opponentFaintVisualInterval)
        assertNull(ReplayCombatantEndPose.at(opponent, collapseAtNanos - 1, false, interval))
        assertNotNull(ReplayCombatantEndPose.at(opponent, collapseAtNanos, false, interval))
    }

    @Test fun `living switch terminal silence and incomplete cues are not final faints`() {
        val a = recorded()
        val controls = listOf(
            a.articles.filterNot { it.articleId == "offline-video-batch-134.5" },
            a.articles.filterNot { it.payload is ArchivedBattleCryLocalized },
            a.articles.filterNot { it.payload is ArchivedMatchEnded },
            a.articles.filterNot { it.articleId == "offline-swampert-cry-110.13475" },
        )
        for (rows in controls) {
            assertTrue(ReplayBurstFaint.resolve(rows.mapNotNull { it.terminalFinishRecord() }).isEmpty())
            val model = MatchReplayModel(a.copy(articles = rows))
            assertTrue(model.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT })
            assertNull(model.sceneAt(clearAtNanos).opponentFaintVisualInterval)
        }
        val switchFrame = MatchReplayModel(a).sceneAt(videoOriginNanos + 101_500_000_000L)
        assertNull(switchFrame.opponentFaintVisualInterval)
    }

    @Test fun `independent last ball makes the recorded visual departure sufficient without cries or result`() {
        val a = recorded()
        val badge = a.articles.single { it.articleId.startsWith("6080a9e9") }
        val lastBall = badge.copy(articleId = "control-native-last-ball", sourceId = "OPPONENT_POKE_BALLS_WITNESS",
            payload = ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3))
        val rows = a.articles.filterNot { it.payload is ArchivedBattleCryLocalized || it.payload is ArchivedMatchEnded } + lastBall
        val model = MatchReplayModel(a.copy(articles = rows))
        val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT }
        assertTrue(faint.label.contains("Swampert"))
        assertNull(faint.finishingAttribution)
        assertTrue(lastBall.articleId in faint.sourceArticleIds)
        val surrender = badge.copy(articleId = "control-surrender", sourceId = "ANNOUNCEMENT_WITNESS",
            monotonicTimeNanos = 49487111510645L + 139_000_000_000L, payload = ArchivedRawText("Surrender?"))
        val control = MatchReplayModel(a.copy(articles = rows + surrender))
        assertTrue(control.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT })
    }

    @Test fun `later living HP and fighting veto an earlier matched collapse`() {
        val a = recorded()
        val hp = a.articles.last { (it.payload as? ArchivedActiveHpBarMeasured)?.let { bar ->
            bar.side == "OPPONENT" && it.sourceId == "OPPONENT_ACTIVE_HP_BAR_WITNESS" && bar.filledFraction > 0f } == true }
        val at = 49487111510645L + 139_000_000_000L
        val lateHp = hp.copy(articleId = "test-later-hp", monotonicTimeNanos = at)
        val lateCharge = hp.copy(articleId = "test-later-move", monotonicTimeNanos = at,
            sourceId = "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER",
            payload = ArchivedChargedMoveEnergySpent("OPPONENT","Swampert","Hydro Cannon",40,
                "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST"))
        for (later in listOf(lateHp, lateCharge)) {
            val rows = a.articles + later
            assertTrue(ReplayBurstFaint.resolve(rows.mapNotNull { it.terminalFinishRecord() }).isEmpty())
            assertTrue(MatchReplayModel(a.copy(articles = rows)).eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT })
        }
    }
}
