package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedAttackIncoming
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedTestimonyPayload
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReplayArchivedNonlethalHpTrailsTest {
    @Test fun `mixed complete samples preserve an observed trail without backdating or inventing a clearance`() {
        val initial = profile("first", 10)
        val repeated = profile("repeat", 12, uncertain = 2)
        val scalar = scalar("native scalar", 12, 93f / 189)
        val warning = row("incoming", 11, "ATTACK_INCOMING_WITNESS", ArchivedAttackIncoming)
        val rows = listOf(initial, warning, repeated, scalar, profile("last", 13))
        val model = trails(rows)
        assertNull(model.at("OPPONENT", ns(10) - 1))
        assertNull(model.at("PLAYER", ns(11)))
        assertEquals(91f / 189, requireNotNull(model.at("OPPONENT", ns(11))).liveFraction, 0f)
        assertEquals(126f / 189, requireNotNull(model.at("OPPONENT", ns(11))).trailEndFraction, 0f)
        assertFalse(requireNotNull(model.at("OPPONENT", ns(11))).capturedAtCursor)
        assertTrue(requireNotNull(model.at("OPPONENT", ns(12))).capturedAtCursor)
        assertEquals(listOf("first", "repeat", "native scalar"), model.at("OPPONENT", ns(11))?.sourceArticleIds)
        assertNull(model.at("OPPONENT", ns(13) + 1))
        val reversed = trails(rows.reversed())
        for (at in listOf(ns(13), ns(12), ns(11), ns(10))) {
            assertEquals(model.at("OPPONENT", at), reversed.at("OPPONENT", at))
        }
    }

    @Test fun `one live column is still surviving HP and zero does not enter this visual path`() {
        val surviving = trails(listOf(profile("first", 10, live = 1), profile("repeat", 11, live = 1)))
        assertEquals(1f / 189, requireNotNull(surviving.at("OPPONENT", ns(10))).liveFraction, 0f)
        val orangeOnly = trails(listOf(profile("first", 10, live = 0), profile("repeat", 11, live = 0)))
        assertNull(orangeOnly.at("OPPONENT", ns(10)))
    }

    @Test fun `malformed unknown contradictory and interrupted input cannot bridge an unsupported trail`() {
        val first = profile("first", 10)
        val repeat = profile("repeat", 12)
        val middle = ns(11)
        val tick = row("second hit", 11, "OPPONENT_ACTIVE_HP_BAR_DAMAGE_TICK_WITNESS",
            ArchivedActiveHpBarDamageTickMeasured("OPPONENT", .50f, .42f, .08f))
        val result = row("result", 11, "MATCH_OUTCOME_WITNESS", ArchivedMatchEnded("WIN"))
        val restored = scalar("restored", 11, .70f)
        val orangeCleared = profile("cleared", 11, damage = 0)
        val contradictory = profile("conflict", 12, damage = 32)
        val untrustedCases = listOf(
            listOf(first, profile("too late", 13)),
            listOf(first, profile("uncertain without scalar", 12, uncertain = 2)),
            listOf(first, profile("excess uncertainty", 12, uncertain = 40), scalar("scalar", 12, 91f / 189)),
            listOf(first, profile("uncertain with wrong scalar", 12, uncertain = 2), scalar("scalar", 12, .7f)),
            listOf(first, repeat.copy(sourceId = "CHARGED_IMPACT_OPPONENT_HP_BAR_FRAME_WITNESS")),
            listOf(first, profile("wrong side", 12, side = "PLAYER")),
            listOf(first, profile("prior appearance", 12, recordedAppearance = 2)),
            listOf(first, repeat, tick),
            listOf(first, repeat, result),
            listOf(first, repeat, restored),
            listOf(first, repeat, orangeCleared),
            listOf(first, repeat, contradictory),
        )
        untrustedCases.forEach { rows ->
            assertNull(rows.joinToString { it.articleId }, trails(rows).at("OPPONENT", middle))
        }
        val switched = trails(listOf(first, repeat)) { _, from, through ->
            1L.takeUnless { from < middle && through >= middle }
        }
        assertNull(switched.at("OPPONENT", middle))
        assertNull(trails(listOf(first, repeat)) { _, _, _ -> null }.at("OPPONENT", middle))
    }

    @Test fun `Dec 5 archive shows Jumpluff's saved first mixed HP and keeps all original action markers`() {
        val file = File(System.getenv("OVERDEX_DEC05_TURTONATOR_ARCHIVE") ?:
            "/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs/final-copy/" +
                "2026-12-05_16-33-25_e38f4bb1-3f33-47f0-97c5-cff3820c06a4.odxmatch.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        val archive = file.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val first = "be898dba-1437-4a74-a3e2-c1aee7267a34"
        val warning = "b6ab35e4-75a9-4218-bcfa-68dca0416608"
        val last = "fb18e437"
        fun time(id: String) = requireNotNull(archive.articles.single { it.articleId.startsWith(id) }.monotonicTimeNanos)
        val original = MatchArchiveSerializer.serialize(archive)
        val model = MatchReplayModel(archive)
        val without = MatchReplayModel(archive.copy(articles = archive.articles.filterNot { it.articleId == first }))
        val earlier = model.sceneAt(time(first) - 1)
        assertEquals("Jumpluff", earlier.opponent?.speciesName)
        assertNull(earlier.opponentHp?.damageTrailFraction)
        val points = listOf(time(first), time(warning), time(last))
        val views = points.map(model::sceneAt)
        views.forEachIndexed { index, scene ->
            assertEquals("Jumpluff", scene.opponent?.speciesName)
            val hp = requireNotNull(scene.opponentHp)
            assertEquals(91f / 189, requireNotNull(hp.filledFraction), .0001f)
            assertEquals(126f / 189, hp.damageTrailFraction ?: 0f, .0001f)
            assertEquals(index != 1, hp.currentHpConfirmed)
            assertEquals(without.sceneAt(points[index]).opponentHp?.lastDamageSourceAtNanos, hp.lastDamageSourceAtNanos)
        }
        assertTrue(requireNotNull(views[1].opponentHp).estimatedBetweenMeasurements)
        assertNull(model.sceneAt(time(last) + 1).opponentHp?.damageTrailFraction)
        assertEquals(views, points.asReversed().map(model::sceneAt).asReversed())
        fun actionMarkers(replay: MatchReplayModel) = replay.eventMarkers.filter {
            it.kind in setOf(ReplayEventMarkerKind.FAST_MOVE, ReplayEventMarkerKind.CHARGED_MOVE, ReplayEventMarkerKind.FAINT)
        }
        assertEquals(actionMarkers(without), actionMarkers(model))
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
    }

    private fun trails(
        rows: List<ArchivedRealityArticle>,
        appearance: (String, Long, Long) -> Long? = { _, _, _ -> 1L },
    ) = ReplayArchivedNonlethalHpTrails(rows, ReplayHpEvidence(rows), appearance)

    private fun profile(id: String, seconds: Long, live: Int = 91, damage: Int = 35, uncertain: Int = 0,
        side: String = "OPPONENT", recordedAppearance: Long? = null): ArchivedRealityArticle {
        val left = if (side == "PLAYER") 38 else 395
        return row(id, seconds, "COMPLETE_${side}_HP_BAR_FRAME_WITNESS",
            ArchivedCompleteHpBarObserved(side, left, 635, left + 193, 652, 672, 1493,
                189, live, damage, "LIVE_COLOR", null, recordedAppearance, 235f, 72f,
                unmaskedUncertainColumns = uncertain))
    }

    private fun scalar(id: String, seconds: Long, fraction: Float) =
        row(id, seconds, "OPPONENT_ACTIVE_HP_BAR_WITNESS",
            ArchivedActiveHpBarMeasured("OPPONENT", 395, 635, 588, 652, fraction, 672, 1493))

    private fun row(id: String, seconds: Long, source: String, payload: ArchivedTestimonyPayload) =
        ArchivedRealityArticle(id, "test", 0, 0, source, payload, emptyList(), .99f, null, emptyList(), ns(seconds))

    private fun ns(seconds: Long) = seconds * 1_000_000_000
}
