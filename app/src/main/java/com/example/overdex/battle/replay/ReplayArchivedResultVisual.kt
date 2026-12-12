package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchOutcomeLabelWitnessed
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedResultTransitionVisualObserved
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.custody.RESULT_TRANSITION_VISUAL_SOURCE
import com.example.overdex.battle.inference.FastMoveUseEvidence
import com.example.overdex.battle.observation.MatchOutcomePhrase
import com.example.overdex.battle.observation.MatchOutcomeTextResolver

/** A native light change can time a result backdrop only when a separate saved caption establishes this outcome. */
internal object ReplayArchivedResultVisual {
    fun resolve(
        archive: MatchArchive,
        matchStartNanos: Long,
        acceptedResult: ArchivedRealityArticle,
    ): ReplayResultVisualInterval? {
        val resultAt = acceptedResult.monotonicTimeNanos ?: return null
        val outcome = when ((acceptedResult.payload as? ArchivedMatchEnded)?.result) {
            "WIN" -> MatchOutcomePhrase.WIN
            "LOSS" -> MatchOutcomePhrase.LOSS
            else -> return null
        }
        if (acceptedResult.matchId != archive.matchId || acceptedResult.sourceId != "BATTLE_INTERPRETER") return null

        val transitions = archive.articles.mapNotNull { row ->
            val change = row.payload as? ArchivedResultTransitionVisualObserved ?: return@mapNotNull null
            change.takeIf {
                row.matchId == archive.matchId && row.sourceId == RESULT_TRANSITION_VISUAL_SOURCE &&
                    row.monotonicTimeNanos == it.fieldReturnAtNanos &&
                    it.lastLitAtNanos in maxOf(0L, matchStartNanos) until it.blackoutAtNanos &&
                    it.blackoutAtNanos - it.lastLitAtNanos <= 250_000_000L &&
                    it.lastBlackAtNanos in it.blackoutAtNanos until it.fieldReturnAtNanos &&
                    it.lastBlackAtNanos - it.blackoutAtNanos in 120_000_000L..4_000_000_000L &&
                    it.fieldReturnAtNanos - it.lastBlackAtNanos <= 350_000_000L &&
                    it.fieldReturnAtNanos <= resultAt && resultAt - it.fieldReturnAtNanos <= 12_000_000_000L
            }
        }.distinct()
        if (transitions.isEmpty()) return null
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
        val recordedResults = rows.filter { it.payload is ArchivedMatchEnded }
        if (recordedResults.minByOrNull { it.monotonicTimeNanos!! } != acceptedResult ||
            recordedResults.any { it.payload != acceptedResult.payload } ||
            !hasRecordedCaption(rows, acceptedResult, resultAt, outcome)) return null

        val hpEvidence = ReplayHpEvidence(rows)
        val (transition, fade) = transitions.map { it to measuredFade(it, matchStartNanos) }.singleOrNull { (change, curve) ->
            val from = minOf(change.lastLitAtNanos, curve.first().first)
            rows.none { row -> row.monotonicTimeNanos!! in from..resultAt &&
                (isReplayConnectionInterruption(row) || endsVisualContinuity(row) ||
                    (row.monotonicTimeNanos >= change.blackoutAtNanos && confirmsBattlefield(row, hpEvidence))) }
        } ?: return null
        return ReplayResultVisualInterval(
            transition.blackoutAtNanos, transition.fieldReturnAtNanos, resultAt, fade,
            if (outcome == MatchOutcomePhrase.WIN) "YOU WIN" else "GOOD EFFORT",
        )
    }

    private fun hasRecordedCaption(
        rows: List<ArchivedRealityArticle>,
        result: ArchivedRealityArticle,
        resultAt: Long,
        outcome: MatchOutcomePhrase,
    ): Boolean {
        val byId = rows.groupBy { it.articleId }
        fun linked(row: ArchivedRealityArticle): List<ArchivedRealityArticle> =
            (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct().mapNotNull { byId[it]?.singleOrNull() }
        val source = if (outcome == MatchOutcomePhrase.WIN) "YOU_WIN_WITNESS" else "GOOD_EFFORT_WITNESS"
        val label = linked(result).singleOrNull { it.sourceId == source && it.monotonicTimeNanos == resultAt }
            ?: return false
        val rawFrames = linked(label).mapNotNull { row ->
            val raw = row.payload as? ArchivedRawText ?: return@mapNotNull null
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            if (row.sourceId != "MATCH_OUTCOME_TEXT_WITNESS" || at > resultAt ||
                linked(row).none { it.monotonicTimeNanos == at && isNativeResultCrop(it) }) return@mapNotNull null
            at to raw
        }
        return when (val payload = label.payload) {
            is ArchivedRawText -> MatchOutcomeTextResolver.resolve(payload.value) == outcome &&
                rawFrames.any { (at, raw) -> at == resultAt && MatchOutcomeTextResolver.resolve(raw.value) == outcome }
            is ArchivedMatchOutcomeLabelWitnessed -> payload.result == outcome.name &&
                payload.supportingFrameCount in 1..rawFrames.map { it.first }.distinct().size &&
                rawFrames.any { (at, raw) -> at == resultAt && raw.value == payload.rawText }
            else -> false
        }
    }

    private fun isNativeResultCrop(row: ArchivedRealityArticle): Boolean {
        val crop = row.payload as? ArchivedCropCaptured ?: return false
        return row.sourceId in setOf("MATCH_OUTCOME_CROP_CAPTURE", "MATCH_OUTCOME_PROBE_CAPTURE") &&
            crop.cropName == "MatchOutcomeCrop" && crop.mediaType == "image/png" &&
            crop.cropLeft in 0 until crop.cropRight && crop.cropRight <= crop.sourceWidth &&
            crop.cropTop in 0 until crop.cropBottom && crop.cropBottom <= crop.sourceHeight &&
            crop.byteCount > 0 && crop.sha256.matches(SHA_256) &&
            crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png"
    }

    private fun endsVisualContinuity(row: ArchivedRealityArticle): Boolean = when (row.payload) {
        ArchivedMatchStarted, ArchivedObservationRestartedByUser, ArchivedObservationSessionStoppedByUser,
        ArchivedScreenIgnoredByUser -> true
        else -> false
    }

    private fun confirmsBattlefield(row: ArchivedRealityArticle, hpEvidence: ReplayHpEvidence): Boolean = when (val p = row.payload) {
        is ArchivedCompleteHpBarObserved -> row.sourceId == "COMPLETE_${p.side}_HP_BAR_FRAME_WITNESS" &&
            row.confidence?.let { it in .8f..1f } == true && p.status == "LIVE_COLOR" && p.liveColumns > 0 &&
            p.unmaskedUncertainColumns == 0 && ReplaySliverExchange.whole(p, p.side) && ReplaySliverExchange.inBattlePosition(p)
        is ArchivedActiveHpBarMeasured -> row.sourceId == "${p.side}_ACTIVE_HP_BAR_WITNESS" &&
            hpEvidence.supportsSurvivalAtCapture(row)
        is ArchivedActiveHpBarDamageTickMeasured -> row.sourceId == "${p.damagedSide}_ACTIVE_HP_BAR_DAMAGE_TICK_WITNESS" &&
            p.beforeFraction in 0f..1f && p.afterFraction >= 0f && p.afterFraction < p.beforeFraction
        is ArchivedFastMoveUseObserved -> FastMoveUseEvidence.establishesUse(p.evidenceKinds)
        is ArchivedChargeMoveUsedAnnounced, is ArchivedChargedMoveEnergySpent -> true
        else -> isReplayAttackIncomingCue(row) || isReplayPlayerChargeCue(row)
    }

    private fun measuredFade(change: ArchivedResultTransitionVisualObserved, matchStartNanos: Long): List<Pair<Long, Float>> {
        val black = change.blackoutAtNanos to 1f
        val fade = change.fadeStartNanos ?: return listOf(black)
        if (fade !in maxOf(matchStartNanos, change.blackoutAtNanos - 650_000_000L)..change.lastLitAtNanos ||
            change.fadeSamples.size > 8) return listOf(black)
        val curve = listOf(fade to 0f) + change.fadeSamples.map { it.atNanos to it.alpha } + black
        return if (change.fadeSamples.any { !(it.alpha > 0f && it.alpha < 1f) } ||
            curve.zipWithNext().any { (a, b) -> a.first >= b.first || a.second > b.second }) listOf(black)
        else curve
    }

    private val SHA_256 = Regex("[a-f0-9]{64}")
}
