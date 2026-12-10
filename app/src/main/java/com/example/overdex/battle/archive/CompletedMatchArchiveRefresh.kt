package com.example.overdex.battle.archive

import com.example.overdex.battle.custody.*
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.battle.reality.RealityArticle

/** Late interpreted evidence can finish after the result's first archive snapshot. */
internal fun shouldRefreshCompletedMatchArchive(article: RealityArticle, completedMatchId: MatchId): Boolean {
    if (article.matchId != completedMatchId) return false
    return when (val payload = article.payload) {
        // The bounded final batch may publish after result recognition has
        // already taken its first archive snapshot. Preserve gaps as well as
        // positive points; none is a faint conclusion.
        is TerminalParticleObservations -> payload.ended || payload.samples.isNotEmpty()
        is ResultTransitionVisualObserved -> article.sourceId.id == RESULT_TRANSITION_VISUAL_SOURCE &&
            article.monotonicTimeNanos == payload.fieldReturnAtNanos
        is PlayerBenchHpMeasured, is PlayerPokeBallCountMeasured -> true
        is CropCaptured -> PlayerSwitchBallReservation.isCropSource(article.sourceId.id) &&
            payload.cropProvenance.cropName == com.example.overdex.battle.observation.BattleCropContracts.playerPokeBalls.cropName
        is RawTestimony -> article.sourceId.id in COMPLETED_MATCH_TEXT_SOURCES &&
            (payload.data as? String)?.isNotBlank() == true
        GetReadyWitnessed, AttackIncoming, ChargeMoveUsedAnnounced,
        is ChargeMoveQteVibrationPatternInferred, is ChargedMoveEnergySpent,
        is ActivePokemonSpeciesWitnessed, is PlayerActiveIdentityResolved, is ActivePokemonFaintedWitnessed,
        is FinishingHitCredited, is DepartureFastMoveSoundMeasured,
        is FastMoveUseObserved, is FastMoveIdentified, is FastMoveEnergyDerived,
        is StatChangeObserved, is MatchResultMusicMeasured, is MatchResultMusicCompared -> true
        else -> false
    }
}

private val COMPLETED_MATCH_TEXT_SOURCES = setOf("ANNOUNCEMENT_WITNESS", "QTE_PROGRESS_TEXT_WITNESS", PlayerSwitchBallReservation.SOURCE)
