package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.inference.FastMoveUseEvidence
import java.util.TreeMap
import kotlin.math.abs

internal data class ReplayArchivedNonlethalHpTrailFrame(
    val liveFraction: Float,
    val trailEndFraction: Float,
    val capturedAtCursor: Boolean,
    val sourceArticleIds: List<String>,
)

/** Reads a fully visible mixed rail for display without creating a hit or a causal HP observation. */
internal class ReplayArchivedNonlethalHpTrails(
    rows: List<ArchivedRealityArticle>,
    private val evidence: ReplayHpEvidence,
    private val confirmedAppearance: (side: String, from: Long, through: Long) -> Long?,
) {
    private data class Profile(
        val at: Long,
        val bar: ArchivedCompleteHpBarObserved,
        val articleIds: List<String>,
    ) {
        fun agreesWith(bar: ArchivedCompleteHpBarObserved) =
            this.bar.sourceWidth == bar.sourceWidth && this.bar.sourceHeight == bar.sourceHeight &&
                this.bar.interiorColumns == bar.interiorColumns &&
                this.bar.liveColumns == bar.liveColumns && this.bar.damageColumns == bar.damageColumns &&
                abs(this.bar.barLeft - bar.barLeft) <= (bar.barRight - bar.barLeft) / 4 &&
                abs(this.bar.barTop - bar.barTop) <= (bar.barBottom - bar.barTop) * 2 &&
                abs((this.bar.barBottom - this.bar.barTop) - (bar.barBottom - bar.barTop)) <= 2
    }

    private data class Window(val first: Profile, val last: Profile, val appearanceStart: Long)

    private val windows = run {
        val timed = TreeMap(rows.filter { it.monotonicTimeNanos != null }.groupBy { requireNotNull(it.monotonicTimeNanos) })
        listOf("PLAYER", "OPPONENT").associateWith { side ->
            val complete = rows.filter {
                (it.payload as? ArchivedCompleteHpBarObserved)?.side == side && it.monotonicTimeNanos != null
            }.groupBy { requireNotNull(it.monotonicTimeNanos) }.toSortedMap()
            complete.map { (at, frame) -> qualification(side, at, frame, timed.getValue(at)) }
                .zipWithNext().mapNotNull { (first, last) ->
                    if (first == null || last == null || last.at - first.at !in 1..MAX_PROFILE_GAP_NANOS ||
                        !first.agreesWith(last.bar)) return@mapNotNull null
                    val appearance = confirmedAppearance(side, first.at, last.at) ?: return@mapNotNull null
                    if (listOf(first, last).any { it.bar.appearanceStartedAtNanos?.let { start -> start != appearance } == true } ||
                        timed.subMap(first.at, true, last.at, true).values.any { frame ->
                            frame.any { row -> interrupts(row, side, first.bar) }
                        }) return@mapNotNull null
                    Window(first, last, appearance)
                }
        }
    }

    fun at(side: String, cursor: Long): ReplayArchivedNonlethalHpTrailFrame? {
        val window = windows[side]?.lastOrNull { cursor in it.first.at..it.last.at } ?: return null
        if (confirmedAppearance(side, cursor, cursor) != window.appearanceStart) return null
        val bar = window.first.bar
        return ReplayArchivedNonlethalHpTrailFrame(
            bar.liveColumns.toFloat() / bar.interiorColumns,
            (bar.liveColumns + bar.damageColumns).toFloat() / bar.interiorColumns,
            cursor == window.first.at || cursor == window.last.at,
            (window.first.articleIds + window.last.articleIds).distinct(),
        )
    }

    private fun qualification(
        side: String,
        at: Long,
        complete: List<ArchivedRealityArticle>,
        frame: List<ArchivedRealityArticle>,
    ): Profile? {
        val measurement = complete.sortedBy { it.articleId }.distinctBy { it.payload }.singleOrNull() ?: return null
        val bar = measurement.payload as ArchivedCompleteHpBarObserved
        if (measurement.sourceId != "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" || !measurement.reliable() ||
            !evidence.accepts(measurement) || !ReplaySliverExchange.whole(bar, side) ||
            !ReplaySliverExchange.inBattlePosition(bar) || bar.status != "LIVE_COLOR" ||
            bar.liveColumns == 0 || bar.damageColumns == 0 || bar.backgroundMaskedColumns != 0 ||
            bar.coherentDamageColor == false) return null
        val uncertain = bar.unmaskedUncertainColumns ?: return null
        if (uncertain !in 0..COLUMN_TOLERANCE) return null
        val scalar = if (uncertain > 0) {
            frame.filter { scalarRow ->
                val hp = scalarRow.payload as? ArchivedActiveHpBarMeasured ?: return@filter false
                scalarRow.sourceId == "${side}_ACTIVE_HP_BAR_WITNESS" && hp.side == side &&
                    evidence.supportsSurvivalAtCapture(scalarRow) && hp.fillColor != "EMPTY" &&
                    hp.sourceWidth == bar.sourceWidth && hp.sourceHeight == bar.sourceHeight &&
                    hp.barLeft == bar.barLeft && hp.barRight == bar.barRight &&
                    abs(hp.barTop - bar.barTop) <= 1 && abs(hp.barBottom - bar.barBottom) <= 1 &&
                    abs(hp.filledFraction * bar.interiorColumns - bar.liveColumns) <= COLUMN_TOLERANCE
            }.sortedBy { it.articleId }.distinctBy { it.payload }.singleOrNull() ?: return null
        } else null
        return Profile(at, bar, listOfNotNull(measurement.articleId, scalar?.articleId))
    }

    private fun interrupts(row: ArchivedRealityArticle, side: String, bar: ArchivedCompleteHpBarObserved): Boolean {
        if (isReplayConnectionInterruption(row)) return true
        return when (val payload = row.payload) {
            is ArchivedActiveHpBarDamageTickMeasured -> payload.damagedSide == side && evidence.accepts(row)
            is ArchivedFastMoveUseObserved -> payload.damagedSide == side &&
                FastMoveUseEvidence.establishesUse(payload.evidenceKinds)
            is ArchivedActiveHpBarMeasured -> payload.side == side && row.reliable() &&
                row.sourceId == "${side}_ACTIVE_HP_BAR_WITNESS" && evidence.accepts(row) &&
                abs(payload.filledFraction * bar.interiorColumns - bar.liveColumns) > COLUMN_TOLERANCE
            is ArchivedActivePokemonFaintedWitnessed, ArchivedChargeMoveUsedAnnounced, is ArchivedChargedMoveEnergySpent,
            is ArchivedMatchEnded, ArchivedMatchStarted, ArchivedObservationRestartedByUser,
            ArchivedObservationSessionStoppedByUser, ArchivedScreenIgnoredByUser -> true
            else -> false
        }
    }

    private fun ArchivedRealityArticle.reliable() = confidence?.let { it in .80f..1f } == true

    private companion object {
        const val COLUMN_TOLERANCE = 2
        const val MAX_PROFILE_GAP_NANOS = 2_000_000_000L
    }
}
