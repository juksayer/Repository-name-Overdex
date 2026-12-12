package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.FastMoveUseEvidence

/** The loss has its own witness. These source-timed observations qualify its cause in completed Replay. */
internal object ReplayPlayerConcession {
    fun resolve(
        actions: List<ArchivedRealityArticle>,
        originals: List<ArchivedRealityArticle>,
        result: ArchivedRealityArticle,
        darkCropIds: List<String>,
        hp: ReplayHpEvidence,
    ): ReplayEventMarker? {
        val prompt = ReplayEndingAnnouncementCrops.recentPlayerSurrender(actions, result) ?: return null
        val at = prompt.monotonicTimeNanos!!
        val end = result.monotonicTimeNanos!!
        val latestPlayerBar = actions.lastOrNull { row ->
            row.matchId == result.matchId && row.monotonicTimeNanos!! <= at &&
                (row.payload as? ArchivedActiveHpBarMeasured)?.side == "PLAYER"
        } ?: return null
        if (!hp.confirmsLiveHp(latestPlayerBar, at)) return null
        val afterPrompt = actions.filter { it.matchId == result.matchId && it.monotonicTimeNanos!! in (at + 1)..end }
        if (afterPrompt.any(::battleContinued)) return null
        val dark = ReplayEndingAnnouncements.terminalDarkPair(originals, darkCropIds, end, at) ?: return null
        val label = afterPrompt.lastOrNull { row ->
            row.monotonicTimeNanos!! >= dark.second.monotonicTimeNanos!! && when (val p = row.payload) {
                is ArchivedRawText -> row.sourceId in setOf("GOOD_EFFORT_WITNESS", "MATCH_OUTCOME_TEXT_WITNESS") &&
                    p.value.filter(Char::isLetter).equals("GOODEFFORT", ignoreCase = true)
                is ArchivedMatchOutcomeLabelWitnessed -> p.result == "LOSS" &&
                    p.rawText.filter(Char::isLetter).equals("GOODEFFORT", ignoreCase = true)
                else -> false
            }
        } ?: return null
        return ReplayEventMarker("player-concession:${result.articleId}", ReplayEventMarkerKind.CONCESSION,
            end, "PLAYER", "Loss by concession · Inferred", sourceAtNanos = at,
            sourceArticleIds = listOf(latestPlayerBar, prompt, dark.first, dark.second, label, result).map { it.articleId },
            inferenceExplanation = "The player had HP when the surrender prompt appeared. The field went dark, then GOOD EFFORT appeared.")
    }

    private fun battleContinued(row: ArchivedRealityArticle): Boolean = when (val p = row.payload) {
        is ArchivedActiveHpBarMeasured, is ArchivedActiveHpBarDamageTickMeasured,
        is ArchivedActivePokemonFaintedWitnessed, is ArchivedActivePokemonSpeciesWitnessed,
        is ArchivedForcedReplacementPromptWitnessed, ArchivedChargeMoveUsedAnnounced,
        ArchivedObservationSessionStoppedByUser, is ArchivedChargedMoveEnergySpent -> true
        is ArchivedFastMoveUseObserved -> FastMoveUseEvidence.establishesUse(p.evidenceKinds)
        else -> (row.sourceId == "MATCH_OUTCOME_TEXT_WITNESS" && p is ArchivedRawText &&
            p.value.trim().lowercase() in setOf("surrender canceled", "surrender cancelled")) ||
            isReplayConnectionInterruption(row) || isReplayPlayerChargeCue(row) || isReplayAttackIncomingCue(row) ||
            (row.sourceId == "ANNOUNCEMENT_WITNESS" && p is ArchivedRawText &&
                (p.value.startsWith("Go, ", ignoreCase = true) || p.value.contains(" used ", ignoreCase = true)))
    }
}
