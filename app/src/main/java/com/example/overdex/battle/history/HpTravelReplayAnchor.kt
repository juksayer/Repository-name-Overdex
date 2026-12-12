package com.example.overdex.battle.history

import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.MatchArchive

/** A source citation, not a Replay-relative offset or a publication time. */
internal data class HpTravelReplayAnchor(val matchId: String, val articleId: String, val sourceNanos: Long) {
    fun isPresentIn(archive: MatchArchive): Boolean {
        if (archive.matchId != matchId) return false
        val start = archive.articles.asSequence().filter { it.matchId == matchId && it.payload is ArchivedMatchStarted }
            .mapNotNull { it.monotonicTimeNanos }.minOrNull() ?: return false
        if (sourceNanos < start || archive.articles.any {
                it.matchId == matchId && it.payload is ArchivedMatchEnded &&
                    it.monotonicTimeNanos?.let { at -> at in start until sourceNanos } == true
            }) return false
        val row = archive.articles.singleOrNull { it.articleId == articleId } ?: return false
        return row.matchId == matchId && row.monotonicTimeNanos == sourceNanos && row.payload is ArchivedActiveHpBarMeasured
    }

    fun isNamedArchive(name: String): Boolean =
        name.endsWith("_$matchId.odxmatch.zip") || name.endsWith("_${matchId}_recovered.odxmatch.zip")
}

internal sealed interface HpTravelReplaySource {
    data class Found(val archive: MatchArchive, val uri: android.net.Uri) : HpTravelReplaySource
    data object NotOnDevice : HpTravelReplaySource
    data object Unreadable : HpTravelReplaySource
    data object ReadingNotInCopy : HpTravelReplaySource
}
