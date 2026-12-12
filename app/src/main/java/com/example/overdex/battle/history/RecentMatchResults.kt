package com.example.overdex.battle.history

import com.example.overdex.model.BattleResult

internal data class RecentMatchResult(val matchId: String, val recordedAt: Long, val result: BattleResult)

internal const val RECENT_MATCH_LIMIT = 10

/** Live results go first so a late archive refresh cannot duplicate or replace them. */
internal fun recentMatchResults(
    live: List<RecentMatchResult>,
    cached: List<RecentMatchResult>,
): List<RecentMatchResult> = (live + cached)
    .filter { it.result != BattleResult.UNKNOWN }
    .distinctBy { it.matchId }
    .sortedWith(compareByDescending<RecentMatchResult> { it.recordedAt }.thenBy { it.matchId })
    .take(RECENT_MATCH_LIMIT)

internal fun List<RecentMatchResult>.fieldRecordText(): String? {
    if (isEmpty()) return null
    val short = take(5).recordLine()
    return if (size > 5) "$short\n${take(RECENT_MATCH_LIMIT).recordLine()}" else short
}

private fun List<RecentMatchResult>.recordLine(): String {
    val wins = count { it.result == BattleResult.WIN }
    val losses = count { it.result == BattleResult.LOSS }
    val draws = count { it.result == BattleResult.DRAW }
    return "Last ${size}: ${wins}W · ${losses}L" + if (draws > 0) " · ${draws}D" else ""
}
