package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.history.battleRecordMode
import com.example.overdex.model.BattleMode
import java.util.Locale

/** A corroborated review of a specific interrupted outgoing QTE, not an automatic video classifier. */
internal object ReviewedQteConcession {
    private const val SECOND = 1_000_000_000L
    fun resolve(archive: MatchArchive, review: ReplayVideoReview): MatchEndConcession.Decision? {
        val cut = review.interruptedQte
        val fade = review.qteBlackout
        if ((cut == null) == (fade == null) || review.departure != null) return null
        val opponent = cut?.opponent ?: fade!!.opponent
        if (review.matchId != archive.matchId || opponent.isBlank() ||
            !review.recordingSha256.matches(Regex("[a-f0-9]{64}")) ||
            battleRecordMode(archive) in setOf(BattleMode.ROCKET, BattleMode.TEAM_LEADER)) return null
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
        fun row(id: String) = rows.singleOrNull { it.articleId == id }
        val go = row(review.startArticleId)?.takeIf { it.payload == ArchivedMatchStarted } ?: return null
        val results = rows.filter { it.payload is ArchivedMatchEnded }
        val end = results.singleOrNull { it.sourceId == "BATTLE_INTERPRETER" } ?: return null
        if (results.any { (it.payload as ArchivedMatchEnded).result != "WIN" }) return null
        val start = go.monotonicTimeNanos!!
        val resultAt = end.monotonicTimeNanos!!
        val frames = if (cut != null) listOf(cut.playerBeforeVideoNanos, cut.opponentDuringVideoNanos,
            cut.playerReturnedVideoNanos, cut.blackoutVideoNanos)
            else fade!!.run { listOf(activeQteVideoNanos, blackoutVideoNanos, targetsOverBlackVideoNanos, winVideoNanos) }
        if (review.videoAtGoNanos !in 0..3600*SECOND ||
            frames.any { it !in review.videoAtGoNanos..3600*SECOND } ||
            frames.zipWithNext().any { (a,b) -> b <= a }) return null

        val (a, b, c, d) = frames.map { review.at(it, start) }
        val before = a
        val blackout = if (cut != null) d else b
        val gradeThrough = if (cut != null) b else a
        val ready = fade?.let { row(it.getReadyArticleId) }
        if (cut != null) {
            if (c - a > 1_200_000_000L || d - c > 4*SECOND) return null
        } else {
            if (b - a > SECOND || c - b > SECOND || d - b > 10*SECOND ||
                kotlin.math.abs(d - resultAt) > SECOND ||
                ready?.payload != ArchivedGetReadyWitnessed || ready.sourceId != "GET_READY_WITNESS" ||
                ready.monotonicTimeNanos!! !in (before - 8*SECOND)..before) return null
        }
        if (before < start || blackout !in before until resultAt || resultAt - blackout > 10*SECOND) return null

        val ball = row(cut?.lastBallArticleId ?: fade!!.lastBallArticleId) ?: return null
        val count = ball.payload as? ArchivedOpponentBattleResourceCountMeasured ?: return null
        if (ball.sourceId != "OPPONENT_POKE_BALLS_WITNESS" || count.resource != "POKE_BALLS" ||
            count.maximumCount != 3 || count.visibleCount != 1 || ball.monotonicTimeNanos!! !in start..before ||
            before - ball.monotonicTimeNanos > 12*SECOND) return null
        val hp = row(cut?.livingHpArticleId ?: fade!!.livingHpArticleId) ?: return null
        val bar = hp.payload as? ArchivedActiveHpBarMeasured ?: return null
        if (hp.sourceId != "OPPONENT_ACTIVE_HP_BAR_WITNESS" || bar.side != "OPPONENT" ||
            !bar.filledFraction.isFinite() || bar.filledFraction <= 0f || bar.filledFraction > 1f ||
            hp.monotonicTimeNanos!! !in start..before || before-hp.monotonicTimeNanos > 12*SECOND) return null
        val hpTime = hp.monotonicTimeNanos
        val grade = row(cut?.qteArticleId ?: fade!!.qteArticleId) ?: return null
        val text = (grade.payload as? ArchivedRawText)?.value?.trim()?.trimEnd('!')?.uppercase(Locale.ROOT)
        if (grade.sourceId != "QTE_PROGRESS_TEXT_WITNESS" || text !in setOf("NICE", "GREAT") ||
            grade.monotonicTimeNanos!! !in (before-4*SECOND)..gradeThrough) return null
        if (ready != null && grade.monotonicTimeNanos!! < ready.monotonicTimeNanos!!) return null
        val active = rows.filter { (it.payload as? ArchivedActivePokemonSpeciesWitnessed)?.side == "OPPONENT" &&
            it.monotonicTimeNanos!! <= before }.maxByOrNull { it.monotonicTimeNanos!! } ?: return null
        val activeName = (active.payload as ArchivedActivePokemonSpeciesWitnessed).speciesName
        if (!activeName.equals(opponent, ignoreCase = true)) return null

        // Do not replace a witnessed finish, timeout, handoff or disconnected result with a review.
        for (r in rows) {
            val at = r.monotonicTimeNanos!!
            if (at !in hpTime..resultAt) continue
            val payload = r.payload
            if (isReplayConnectionInterruption(r)) return null
            if (r.sourceId in setOf("ANNOUNCEMENT_WITNESS", "MATCH_OUTCOME_TEXT_WITNESS")) {
                val words = (payload as? ArchivedRawText)?.value?.trim()?.trimEnd('!', '.')?.lowercase(Locale.ROOT)
                if (words in setOf("time's up", "time’s up", "time up", "time out", "timeout") ||
                    (at >= grade.monotonicTimeNanos!! && words?.contains(" used ") == true)) return null
            }
            when (payload) {
                is ArchivedActivePokemonFaintedWitnessed, is ArchivedFinishingHitCredited -> return null
                is ArchivedActivePokemonSpeciesWitnessed -> if (payload.side == "OPPONENT" &&
                    !payload.speciesName.equals(opponent, true)) return null
                is ArchivedOpponentBattleResourceCountMeasured -> if (payload.resource == "POKE_BALLS" &&
                    at >= ball.monotonicTimeNanos && payload.visibleCount != 1) return null
                is ArchivedActiveHpBarMeasured -> if (payload.side == "OPPONENT" && payload.filledFraction <= 0f) return null
                is ArchivedCompleteHpBarObserved -> if (payload.side == "OPPONENT" && payload.status == "VISIBLE_EMPTY") return null
                is ArchivedChargedMoveEnergySpent, ArchivedChargeMoveUsedAnnounced -> if (at >= grade.monotonicTimeNanos) return null
                ArchivedScreenIgnoredByUser, ArchivedObservationRestartedByUser,
                ArchivedObservationSessionStoppedByUser -> return null
                else -> Unit
            }
        }
        return MatchEndConcession.Decision("OPPONENT", "WIN", blackout, resultAt, hpTime, hpTime,
            listOfNotNull(go.articleId, ball.articleId, hp.articleId, active.articleId, ready?.articleId, grade.articleId, end.articleId).distinct(),
            reviewedQte = true)
    }
}
