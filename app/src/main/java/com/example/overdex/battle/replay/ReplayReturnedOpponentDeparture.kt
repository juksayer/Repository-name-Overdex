package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.TerminalCollapseSequences
import com.example.overdex.battle.inference.TerminalEffectFrame

/** The last opponent was recovered by Replay, not by a fresh native name badge. */
internal data class ReplayReturnedOpponentDeparture(
    val identity: ReplayIdentityObservation,
    val cry: ReplayTimeBound,
    val clear: ReplayTimeBound,
    val end: Long,
    val references: List<String>,
) {
    companion object {
        const val BASIS = "RECOVERED_LAST_OPPONENT_CRY_AND_FLASH"
        private const val S = 1_000_000_000L

        fun find(rows: List<ArchivedRealityArticle>, identity: ReplayIdentityObservation): ReplayReturnedOpponentDeparture? {
            if (identity.sourceId != ReplayLastBallReturn.SOURCE || identity.side != "OPPONENT" ||
                identity.speciesId == null) return null
            fun at(r: ArchivedRealityArticle) = r.monotonicTimeNanos!!
            val cited = rows.filter { it.articleId in identity.evidenceArticleIds }
            val cry = cited.singleOrNull {
                val p = it.payload as? ArchivedBattleCryLocalized
                it.sourceId == "LOCALIZED_BATTLE_CRY_WITNESS" && p?.speciesId == identity.speciesId &&
                    at(it) - identity.atNanos in 1..15 * S
            } ?: return null
            val result = cited.singleOrNull { (it.payload as? ArchivedMatchEnded)?.result == "WIN" } ?: return null
            val end = at(result)
            val count = cited.singleOrNull {
                val p = it.payload as? ArchivedOpponentBattleResourceCountMeasured
                it.sourceId == "OPPONENT_POKE_BALLS_WITNESS" && p?.resource == "POKE_BALLS" &&
                    p.maximumCount == 3 && p.visibleCount == 1 && at(it) in identity.atNanos..at(cry)
            } ?: return null

            val interval = rows.filter { at(it) in identity.atNanos..end }
            if (interval.any { row ->
                when (val p = row.payload) {
                    is ArchivedObservationRestartedByUser, is ArchivedObservationSessionStoppedByUser,
                    is ArchivedScreenIgnoredByUser -> true
                    is ArchivedOpponentBattleResourceCountMeasured -> p.resource == "POKE_BALLS" &&
                        at(row) > at(count) && p.visibleCount > 1
                    is ArchivedSpeciesCheckMeasured -> p.side == "OPPONENT" && p.reason == "SWITCH" &&
                        p.status == "OPENED" && p.triggerMonotonicNanos in identity.atNanos..end
                    is ArchivedRawText -> isReplayConnectionInterruption(row) ||
                        Regex("""\b(conceded|surrendered|forfeited)\b""", RegexOption.IGNORE_CASE).containsMatchIn(p.value)
                    else -> at(row) > at(cry) && (isReplayAttackIncomingCue(row) || isReplayGetReadyCue(row))
                }
            }) return null
            val captures = interval.filter { row ->
                row.sourceId == "OPPONENT_TERMINAL_VISUAL_CAPTURE" &&
                    (row.payload as? ArchivedCropCaptured)?.cropName == "OpponentTerminalVisualCrop"
            }
            val baseline = captures.lastOrNull { at(cry) - at(it) in 1..S } ?: return null
            val dimensions = baseline.payload as ArchivedCropCaptured
            val framesByPhase = interval.mapNotNull { row ->
                val p = row.payload as? ArchivedTerminalParticleObservations
                if (row.sourceId != "TERMINAL_PARTICLE_WITNESS" || p?.requestedRecipient != "OPPONENT")
                    return@mapNotNull null
                p.phaseAtNanos to p.samples.filter { s ->
                    s.sourceAtNanos in at(cry)..minOf(end, at(cry) + 3 * S) &&
                        s.sourceAtNanos in p.phaseAtNanos until p.sourceDeadlineNanos &&
                        s.sourceWidth == dimensions.sourceWidth && s.sourceHeight == dimensions.sourceHeight
                }.map { TerminalEffectFrame(row.articleId, it) }
            }.groupBy({ it.first }, { it.second })
            val seen = framesByPhase.values.mapNotNull { batches ->
                val frames = batches.flatten()
                val burst = TerminalCollapseSequences.find(frames) { sample, core ->
                    core.x in sample.sourceWidth * .65..sample.sourceWidth * .88 &&
                        core.y in sample.sourceHeight * .38..sample.sourceHeight * .65 &&
                        core.area >= sample.sourceWidth.toDouble() * sample.sourceHeight * .005
                }.singleOrNull { it.startedAt - at(cry) in 0..1_500_000_000L &&
                    end - it.clearedAt in 1..6 * S } ?: return@mapNotNull null
                val contraction = captures.singleOrNull { row ->
                    at(row) in burst.peakAt..burst.contractedAt && frames.any { frame ->
                        val p = row.payload as ArchivedCropCaptured
                        val s = frame.sample
                        s.sourceAtNanos == at(row) && s.flashes.isNotEmpty() &&
                            s.bounds == listOf(p.cropLeft, p.cropTop, p.cropRight, p.cropBottom)
                    }
                } ?: return@mapNotNull null
                val clear = frames.filter { it.sample.sourceAtNanos == burst.clearedAt }.minByOrNull { it.articleId }
                    ?: return@mapNotNull null
                ReplayReturnedOpponentDeparture(identity, ReplayTimeBound(at(cry), cry.articleId),
                    ReplayTimeBound(burst.clearedAt, clear.articleId), end,
                    (identity.evidenceArticleIds + burst.evidenceReferences +
                        listOf(baseline.articleId, contraction.articleId)).distinct())
            }
            return seen.singleOrNull()
        }
    }
}
