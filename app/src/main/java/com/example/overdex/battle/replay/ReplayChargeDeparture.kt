package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedTerminalParticleObservations
import com.example.overdex.battle.custody.TerminalFlashFeature
import com.example.overdex.battle.inference.TerminalEffectFrame
import kotlin.math.hypot

/** A locally measured discharge and two later measured clear samples. A source gap
 * can widen the interval between them but cannot supply any of these observations. */
internal data class ReplayChargeDeparture(
    val by: ReplayTimeBound,
    val sourceArticleIds: List<String>,
) {
    companion object {
        const val BASIS = "CHARGE_DAMAGE_COLOR_AND_TRACKED_DEPARTURE"

        fun find(
            rows: List<ArchivedRealityArticle>, side: String, impactAt: Long, end: Long,
            bar: ArchivedCompleteHpBarObserved,
        ): ReplayChargeDeparture? {
            val framesByPhase = rows.mapNotNull { row ->
                val batch = row.payload as? ArchivedTerminalParticleObservations
                if (row.sourceId != "TERMINAL_PARTICLE_WITNESS" ||
                    batch?.requestedRecipient != side || impactAt !in batch.phaseAtNanos until batch.sourceDeadlineNanos)
                    return@mapNotNull null
                batch.phaseAtNanos to batch.samples.filter { sample ->
                    sample.sourceAtNanos in impactAt..minOf(end, impactAt + 4_000_000_000L) &&
                        sample.sourceAtNanos < batch.sourceDeadlineNanos
                }.map { TerminalEffectFrame(row.articleId, it) }
            }.groupBy({ it.first }, { it.second })
            val cropName = if (side == "PLAYER") "PlayerTerminalVisualCrop" else "OpponentTerminalVisualCrop"
            val crops = rows.filter { (it.payload as? ArchivedCropCaptured)?.cropName == cropName }
                .groupBy { it.monotonicTimeNanos }
            return framesByPhase.values.flatMap { batches ->
                val frames = batches.flatten().groupBy { it.sample.sourceAtNanos }.toSortedMap().values
                    .map { copies -> copies.sortedBy { it.articleId } }
                // A peak, a smaller particle-emitting core, and actual clear readings
                // must come from the same calibrated source window.
                frames.mapIndexedNotNull { index, copies ->
                    val burst = copies.singleReading() ?: return@mapIndexedNotNull null
                    val sample = burst.sample
                    if (sample.sourceAtNanos - impactAt !in 400_000_000L..2_750_000_000L ||
                        sample.status != "SAMPLED" || sample.publicationStream == null ||
                        sample.publicationSequence == null || !burst.isInFrame(bar)) return@mapIndexedNotNull null
                    val footprint = sample.sourceWidth.toDouble() * sample.sourceHeight
                    val core = sample.flashes.singleOrNull()?.takeIf {
                        it.area >= footprint * .0015 && it.density in .5..1.0 && nearBar(it, bar)
                    } ?: return@mapIndexedNotNull null
                    if (sample.points.count {
                            it.freshFraction in .65..1.0 && it.area > 0 &&
                                hypot(it.x - core.x, it.y - core.y) <= sample.sourceWidth * .15
                        } < 4) return@mapIndexedNotNull null
                    val crop = crops[sample.sourceAtNanos].orEmpty().singleOrNull { row ->
                        val p = row.payload as ArchivedCropCaptured
                        row.sourceId == "${side}_TERMINAL_VISUAL_CAPTURE" &&
                            p.sourceWidth == sample.sourceWidth && p.sourceHeight == sample.sourceHeight &&
                            listOf(p.cropLeft, p.cropTop, p.cropRight, p.cropBottom) == sample.bounds
                    } ?: return@mapIndexedNotNull null
                    val peak = frames.subList(0, index).asReversed().asSequence().takeWhile {
                        sample.sourceAtNanos - it.first().sample.sourceAtNanos <= 1_250_000_000L
                    }.map { it.singleReading() }.takeWhile { it != null }.filterNotNull().firstOrNull { previous ->
                        previous.sameWindow(burst) && previous.sample.status == "SAMPLED" &&
                            previous.sample.flashes.any {
                                it.area >= footprint * .005 && it.area >= 2L * core.area &&
                                    it.density in .4..1.0 && nearBar(it, bar) &&
                                    hypot(it.x - core.x, it.y - core.y) <= sample.sourceWidth * .12
                            }
                    } ?: return@mapIndexedNotNull null
                    val later = frames.subList(index + 1, frames.size).takeWhile {
                        it.first().sample.sourceAtNanos - sample.sourceAtNanos <= 1_100_000_000L
                    }
                    val clear = mutableListOf<TerminalEffectFrame>()
                    var last = burst
                    for (sameTime in later) {
                        val next = sameTime.singleReading() ?: return@mapIndexedNotNull null
                        if (!last.sameWindow(next)) return@mapIndexedNotNull null
                        last = next
                        if (next.sample.status == "SOURCE_GAP") continue
                        if (next.sample.status != "SAMPLED" || next.sample.points.isNotEmpty() ||
                            next.sample.flashes.isNotEmpty()) return@mapIndexedNotNull null
                        clear += next
                    }
                    if (clear.size < 2) return@mapIndexedNotNull null
                    val first = clear.first()
                    ReplayChargeDeparture(ReplayTimeBound(first.sample.sourceAtNanos, first.articleId),
                        (listOf(peak.articleId, burst.articleId, crop.articleId) + clear.map { it.articleId }).distinct())
                }
            }.singleOrNull()
        }

        private fun List<TerminalEffectFrame>.singleReading(): TerminalEffectFrame? =
            first().takeIf { frame -> all { it.sample == frame.sample } }

        private fun TerminalEffectFrame.sameWindow(next: TerminalEffectFrame): Boolean =
            next.sample.sourceWidth == sample.sourceWidth && next.sample.sourceHeight == sample.sourceHeight &&
                next.sample.bounds == sample.bounds && next.sample.publicationStream == sample.publicationStream &&
                sample.publicationSequence?.let { prev -> next.sample.publicationSequence?.let { it > prev } } == true

        private fun TerminalEffectFrame.isInFrame(bar: ArchivedCompleteHpBarObserved): Boolean {
            val b = sample.bounds ?: return false
            if (b.size != 4 || b[0] < 0 || b[1] < 0 || b[2] > sample.sourceWidth || b[3] > sample.sourceHeight ||
                b[0] >= b[2] || b[1] >= b[3] || sample.sourceWidth != bar.sourceWidth ||
                sample.sourceHeight != bar.sourceHeight || sample.points.size > 128 || sample.flashes.size > 16) return false
            fun inside(x: Double, y: Double) = x >= b[0] && x < b[2] && y >= b[1] && y < b[3]
            return sample.points.all { inside(it.x, it.y) } && sample.flashes.all { inside(it.x, it.y) }
        }

        private fun nearBar(core: TerminalFlashFeature, bar: ArchivedCompleteHpBarObserved): Boolean =
            core.x in (bar.barLeft - bar.sourceWidth * .06)..(bar.barRight + bar.sourceWidth * .14) &&
                kotlin.math.abs(core.y - bar.barTop) <= bar.sourceHeight * .20
    }
}
