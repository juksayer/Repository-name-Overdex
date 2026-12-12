package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedRealityArticle
import kotlinx.serialization.Serializable

/** Reviewed native frames for a faint that already has independent archive evidence. */
@Serializable
data class ReplayFaintMotionReview(
    val faintArticleId: String,
    val emptyBarArticleId: String,
    val lastFullSizeVideoNanos: Long,
    val firstContractedVideoNanos: Long,
    val lastVisibleVideoNanos: Long,
    val firstClearVideoNanos: Long,
) {
    internal fun checked(
        row: (String) -> ArchivedRealityArticle?,
        videoTime: (Long) -> Boolean,
        toReplay: (Long) -> Long,
    ): Boolean {
        val samples = listOf(lastFullSizeVideoNanos, firstContractedVideoNanos, lastVisibleVideoNanos, firstClearVideoNanos)
        if (samples.any { !videoTime(it) } || samples.zipWithNext().any { (earlier, later) -> earlier >= later } ||
            firstContractedVideoNanos - lastFullSizeVideoNanos > 250_000_000L ||
            firstClearVideoNanos - lastVisibleVideoNanos > 250_000_000L ||
            firstClearVideoNanos - lastFullSizeVideoNanos > 1_500_000_000L) return false
        val witness = row(faintArticleId) ?: return false
        val faint = witness.payload as? ArchivedActivePokemonFaintedWitnessed ?: return false
        val capture = row(emptyBarArticleId) ?: return false
        val bar = capture.payload as? ArchivedCompleteHpBarObserved ?: return false
        val start = toReplay(lastFullSizeVideoNanos)
        val clear = toReplay(firstClearVideoNanos)
        val barAt = capture.monotonicTimeNanos ?: return false
        val faintAt = witness.monotonicTimeNanos ?: return false
        return faint.side in setOf("PLAYER", "OPPONENT") && faint.speciesId?.let { it > 0 } == true &&
            bar.side == faint.side && capture.sourceId == "COMPLETE_${faint.side}_HP_BAR_FRAME_WITNESS" &&
            bar.status == "VISIBLE_EMPTY" && bar.liveColumns == 0 && bar.damageColumns == 0 &&
            bar.appearanceStartedAtNanos?.let { it <= start } == true &&
            barAt in start..(clear + 650_000_000L) && faintAt in start..(clear + 4_000_000_000L)
    }

    internal fun interval(toReplay: (Long) -> Long) = ReplayFaintVisualInterval(
        toReplay(lastFullSizeVideoNanos), toReplay(firstClearVideoNanos), contraction = true,
    )
}
