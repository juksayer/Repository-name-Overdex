package com.example.overdex.ui.screens.observatory

import com.example.overdex.R
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.history.battleRecordContext
import com.example.overdex.battle.observation.TeamLeader
import com.example.overdex.model.BattleMode
import java.security.MessageDigest

internal enum class ReplayArenaChoice(val drawable: Int, val label: String, val experimental: Boolean = false) {
    FINCH_OBSERVATORY(R.drawable.replay_arena_finch_observatory, "Finch Observatory"),
    DROIDBALL_CRICKET(R.drawable.replay_arena_droidball_cricket, "Droidball Cricket"),
    SUBLEVEL_RALLY(R.drawable.replay_arena_sublevel_rally, "Sublevel Rally"),
    TEAM_INSTINCT(R.drawable.replay_arena_team_instinct, "Team Instinct"),
    TEAM_MYSTIC(R.drawable.replay_arena_team_mystic, "Team Mystic"),
    TEAM_VALOR(R.drawable.replay_arena_team_valor, "Team Valor"),
    TEAM_ROCKET(R.drawable.replay_arena_team_rocket, "Team Rocket"),
    WOODLAND_COURT(R.drawable.replay_arena_woodland_court, "Woodland Court", experimental = true),
}

private val randomArenas = ReplayArenaChoice.entries.filterNot { it.experimental }
private val neutralArenas = listOf(ReplayArenaChoice.FINCH_OBSERVATORY,
    ReplayArenaChoice.DROIDBALL_CRICKET, ReplayArenaChoice.SUBLEVEL_RALLY)

/** Draw from the established courts with the saved match ID as seed. */
internal fun selectReplayArena(matchId: String): ReplayArenaChoice = seededArena(matchId, randomArenas)

private fun seededArena(matchId: String, pool: List<ReplayArenaChoice>): ReplayArenaChoice {
    val digest = MessageDigest.getInstance("SHA-256").digest(matchId.toByteArray(Charsets.UTF_8))
    val seed = digest.take(4).fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 255) }
    return pool[(seed % pool.size).toInt()]
}

internal sealed interface ReplayArenaPreference {
    val label: String
    val storedValue: String?

    data object Random : ReplayArenaPreference {
        override val label = "Random"
        override val storedValue: String? = null
    }

    data object MatchBattlefield : ReplayArenaPreference {
        override val label = "Match Battlefield"
        override val storedValue = "MATCH_BATTLEFIELD"
    }

    data object MatchTheme : ReplayArenaPreference {
        override val label = "Match Theme"
        override val storedValue = "MATCH_THEME"
    }

    data class Manual(val arena: ReplayArenaChoice) : ReplayArenaPreference {
        override val label get() = arena.label
        override val storedValue get() = arena.name
    }
}

/** An explicit choice only belongs to the replay being watched. */
internal fun replayArenaPreferenceKey(matchId: String): String = "battlefield_theme:$matchId"

internal fun replayArenaPreference(value: String?, witnessed: Boolean = false): ReplayArenaPreference =
    when (value) {
        null -> if (witnessed) ReplayArenaPreference.MatchBattlefield else ReplayArenaPreference.Random
        "RANDOM" -> ReplayArenaPreference.Random
        ReplayArenaPreference.MatchBattlefield.storedValue -> ReplayArenaPreference.MatchBattlefield
        ReplayArenaPreference.MatchTheme.storedValue -> ReplayArenaPreference.MatchTheme
        else -> ReplayArenaChoice.entries.firstOrNull { it.name == value }?.let { ReplayArenaPreference.Manual(it) }
            ?: ReplayArenaPreference.Random
    }

internal fun ReplayArenaPreference.valueForMatch(witnessed: Boolean): String? =
    if (this == ReplayArenaPreference.Random && witnessed) "RANDOM" else storedValue

internal fun nextReplayArenaPreference(
    current: ReplayArenaPreference,
    witnessed: Boolean = false,
): ReplayArenaPreference = when (current) {
    ReplayArenaPreference.Random ->
        if (witnessed) ReplayArenaPreference.MatchBattlefield else ReplayArenaPreference.MatchTheme
    ReplayArenaPreference.MatchBattlefield -> ReplayArenaPreference.MatchTheme
    ReplayArenaPreference.MatchTheme -> ReplayArenaPreference.Manual(ReplayArenaChoice.entries.first())
    is ReplayArenaPreference.Manual -> ReplayArenaChoice.entries.getOrNull(current.arena.ordinal + 1)
        ?.let { ReplayArenaPreference.Manual(it) } ?: ReplayArenaPreference.Random
}

internal fun resolveReplayArena(
    archive: MatchArchive,
    preference: ReplayArenaPreference,
    review: RecordedBattlefieldReview? = ReplayBattlefieldCatalog.reviewFor(archive.matchId),
): ReplayArenaChoice =
    when (preference) {
        ReplayArenaPreference.Random -> selectReplayArena(archive.matchId)
        ReplayArenaPreference.MatchBattlefield -> review?.replayArena ?: selectReplayArena(archive.matchId)
        ReplayArenaPreference.MatchTheme -> matchThemeArena(archive)
        is ReplayArenaPreference.Manual -> preference.arena
    }

private fun matchThemeArena(archive: MatchArchive): ReplayArenaChoice {
    val context = battleRecordContext(archive)
    if (context.mode == BattleMode.ROCKET) return ReplayArenaChoice.TEAM_ROCKET
    return when (context.teamLeader) {
        TeamLeader.BLANCHE -> ReplayArenaChoice.TEAM_MYSTIC
        TeamLeader.CANDELA -> ReplayArenaChoice.TEAM_VALOR
        TeamLeader.SPARK -> ReplayArenaChoice.TEAM_INSTINCT
        null -> seededArena(archive.matchId, neutralArenas)
    }
}

/** Geometry of the common square art, applied to both the backdrop and the stage actors. */
internal data class ReplayArenaViewport(
    val stageWidth: Float,
    val stageHeight: Float,
    val arena: ReplayArenaChoice? = null,
) {
    private val woodland = arena == ReplayArenaChoice.WOODLAND_COURT
    val artSize = minOf(stageWidth, stageHeight * 2.7f).coerceAtLeast(1f)
    val left = (stageWidth - artSize) / 2
    val top = if (stageHeight >= artSize) (stageHeight - artSize) / 2
        else -(artSize * (if (woodland) .58f else .61f) - stageHeight / 2).coerceIn(0f, artSize - stageHeight)

    fun xOffset(sourceX: Int) = left + artSize * sourceX / 724f - stageWidth / 2
    fun yOffset(sourceY: Int) = top + artSize * sourceY / 724f - stageHeight / 2

    // Coordinates use the common 724-unit square. Woodland's circles have their own centers.
    val playerX get() = xOffset(if (woodland) 174 else 156)
    val playerGroundY get() = yOffset(if (woodland) 510 else 545)
    val opponentX get() = xOffset(if (woodland) 556 else 541)
    val opponentGroundY get() = yOffset(if (woodland) 328 else 363)
}
