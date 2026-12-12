package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import org.junit.Assert.*
import org.junit.Test

class ReplayUnnamedOpponentFaintsTest {
    private fun row(id: String, ms: Long, source: String, payload: ArchivedTestimonyPayload) =
        ArchivedRealityArticle(id, "match", ms, ms, source, payload, emptyList(), .99f, null, null, ms * 1_000_000)
    private fun count(ms: Long, value: Int) = row("count-$ms", ms, "OPPONENT_POKE_BALLS_WITNESS",
        ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", value, 3))
    private fun hp(ms: Long, fraction: Float, color: String?) = row("hp-$ms", ms, "OPPONENT_ACTIVE_HP_BAR_WITNESS",
        ArchivedActiveHpBarMeasured("OPPONENT", 400, 610, 590, 628, fraction, 672, 1493, color))
    private fun markers(vararg rows: ArchivedRealityArticle, named: List<ReplayEventMarker> = emptyList()) =
        ReplayUnnamedOpponentFaints.markers(MatchArchive(matchId = "match",
            articles = listOf(row("go", 0, "start", ArchivedMatchStarted)) + rows +
                row("win", 9000, "result", ArchivedMatchEnded("WIN"))), named)

    @Test fun `two count drops survive without species or a final KO inferred from winning`() {
        val events = markers(count(10, 3), count(20, 2), count(21, 2), count(40, 1), hp(50, .0159f, "RED"))
        assertEquals(listOf(20_000_000L, 40_000_000L), events.map { it.atNanos })
        assertTrue(events.all { it.label == "Faint · Unknown Pokémon" && it.finishingAttribution == null })
        assertEquals(ReplayFaintTiming.Window(ReplayTimeBound(21_000_000, "count-21"),
            ReplayTimeBound(40_000_000, "count-40")), events.last().faintTiming)
    }

    @Test fun `verified player drops have one anonymous marker per unmatched loss`() {
        fun player(ms: Long, value: Int) = row("player-$ms", ms, "PLAYER_POKE_BALLS_WITNESS",
            ArchivedPlayerPokeBallCountMeasured(value, 3)).copy(evidenceReferences = listOf("a-$ms", "b-$ms"))
        val archive = MatchArchive(matchId = "match", articles = listOf(
            row("go", 0, "start", ArchivedMatchStarted), player(10, 3), player(20, 2),
            player(21, 2), player(40, 1), player(41, 0),
        ))
        val named = ReplayEventMarker("named", ReplayEventMarkerKind.FAINT, 20_000_000, "PLAYER",
            "Faint · Camerupt", sourceArticleIds = listOf("player-20"))
        val events = ReplayUnnamedOpponentFaints.markers(archive, listOf(named), "PLAYER")
        assertEquals(40_000_000L, events.single().atNanos)
        assertEquals("PLAYER", events.single().side)
        assertNull(events.single().finishingAttribution)
    }

    @Test fun `a named marker consumes the same count interval`() {
        val named = ReplayEventMarker("named", ReplayEventMarkerKind.FAINT, 20_000_000, "OPPONENT",
            "Faint · Sneasel", sourceArticleIds = listOf("count-20"))
        val events = markers(count(10, 3), count(20, 2), count(40, 1), named = listOf(named))
        assertEquals(listOf(40_000_000L), events.map { it.atNanos })
    }

    @Test fun `verified red to empty works without a name but an unreadable bar does not`() {
        val one = count(10, 1)
        val red = hp(200, .0159f, "RED")
        val zero = hp(300, 0f, "EMPTY")
        assertEquals(ReplayFaintTiming.ZeroHp(ReplayTimeBound(300_000_000, "hp-300")),
            markers(one, red, zero).single().faintTiming)
        assertTrue(markers(one, red, hp(300, 0f, null)).isEmpty())
        assertTrue(markers(one, red, zero, hp(600, .24f, "RED")).isEmpty())
        assertTrue(markers(one, red, hp(1000, 0f, "EMPTY")).isEmpty())
    }

    @Test fun `bad counts do not create phantom events`() {
        assertEquals(1, markers(count(10, 3), count(20, 2), count(30, 3), count(40, 2)).size)
        assertTrue(markers(count(10, 3), count(20, 1)).isEmpty())
        assertTrue(markers(count(10, 3), count(20, 2), count(20, 1)).isEmpty())
    }
}
