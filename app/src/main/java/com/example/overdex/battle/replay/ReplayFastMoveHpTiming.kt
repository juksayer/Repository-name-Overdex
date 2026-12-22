package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedCountdownGlyphWitnessed
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.model.Move
import kotlin.math.abs
import kotlin.math.roundToInt

/** One prepared clock for ordinary Fast Move flights, markers and HP. Never an input to
 * energy, identity, move counts, terminal attribution or the archive. */
internal object ReplayFastMoveHpTiming {
    const val OPENING = "ESTIMATED_OPENING_HP_STEPS"
    const val INTERMEDIATE = "MEASURED_INTERMEDIATE_HP_STEP"
    private const val TURN = 500_000_000L
    private const val EPS = .015f

    /** Agreement on turns is weaker than agreement on identity. A missing source value
     * must not vote for the domain model's default turn count. */
    internal fun commonDuration(pool: List<Move>): Long? = pool.filter { it.isFast }
        .map { if (it.reference != null) it.reference.sourceTurns else it.turns }
        .distinct().singleOrNull()?.takeIf { it in 1..10 }?.times(TURN)

    private data class Read(val row: ArchivedRealityArticle, val bar: ArchivedActiveHpBarMeasured) {
        val at get() = requireNotNull(row.monotonicTimeNanos)
        // Never let the tolerance classify both edges of a small loss as the same plateau.
        fun near(value: Float, loss: Float = 1f) = abs(bar.filledFraction - value) <= minOf(EPS, loss * .45f)
    }

    private data class Hit(val cycle: ReplayFastMoveCycle, val damage: ReplayFastMoveDamage, val period: Long) {
        val at get() = damage.observedAtNanos
        val loss get() = damage.before - damage.after
    }

    fun fit(
        cycles: List<ReplayFastMoveCycle>,
        articles: List<ArchivedRealityArticle>,
        evidence: ReplayHpEvidence,
        pool: (String, Long) -> List<Move>,
        uninterrupted: (String, Long, Long) -> Boolean,
        fixed: (ReplayFastMoveCycle) -> Boolean,
        recordedOpening: Long? = null,
    ): List<ReplayFastMoveCycle> {
        if (cycles.isEmpty()) return cycles
        val ticks = articles.filter { it.payload is ArchivedActiveHpBarDamageTickMeasured &&
            it.monotonicTimeNanos != null && evidence.accepts(it) }.associateBy { it.articleId }
        val reads = articles.mapNotNull { row ->
            val bar = row.payload as? ArchivedActiveHpBarMeasured ?: return@mapNotNull null
            if (row.monotonicTimeNanos == null || row.sourceId != "${bar.side}_ACTIVE_HP_BAR_WITNESS" ||
                row.confidence?.let { it in .8f..1f } != true || !evidence.accepts(row)) return@mapNotNull null
            Read(row, bar)
        }.sortedBy { it.at }.groupBy { it.bar.side }
        val go = articles.filter { (it.payload as? ArchivedCountdownGlyphWitnessed)?.glyph == "GO" }
            .minByOrNull { it.monotonicTimeNanos ?: Long.MAX_VALUE }?.monotonicTimeNanos

        return cycles.groupBy { it.witness.side }.flatMap { (side, sameSide) ->
            val recipient = if (side == "PLAYER") "OPPONENT" else "PLAYER"
            val bars = reads[recipient].orEmpty()
            val ordered = sameSide.sortedBy { it.impactAtNanos }
            fun linked(c: ReplayFastMoveCycle): Hit? {
                val w = c.witness
                if (c.hpDisplayStep != null || fixed(c)) return null
                val period = w.durationNanos ?: commonDuration(pool(side, w.observedAtNanos)) ?: return null
                if (period !in TURN..10 * TURN || period % TURN != 0L) return null
                val recorded = w.articleIds.mapNotNull { id ->
                    val row = ticks[id] ?: return@mapNotNull null
                    val tick = row.payload as ArchivedActiveHpBarDamageTickMeasured
                    if (tick.damagedSide != recipient) return@mapNotNull null
                    ReplayFastMoveDamage(row.monotonicTimeNanos!!, tick.beforeFraction, tick.afterFraction)
                }.distinct()
                // A second pass over the native bar can corroborate a hit without a
                // fused use article. Require the actual cited edge on this recipient.
                val damage = if (w.archivedUseWithDamage) recorded.singleOrNull() else {
                    if ("REPLAY_CORROBORATED_HP_STEP" !in w.evidenceKinds) return null
                    val step = w.damageTicks.distinct().singleOrNull() ?: return null
                    if (recorded.any { it != step } || bars.none {
                            it.at == step.observedAtNanos && it.row.articleId in w.articleIds && it.near(step.after)
                        }) return null
                    step
                } ?: return null
                if (damage.before !in 0f..1f || damage.after !in 0f..1f || damage.after <= 0 ||
                    damage.before - damage.after < .006f || damage.observedAtNanos !in w.windowStartNanos until w.windowEndNanos ||
                    abs(damage.observedAtNanos - c.impactAtNanos) > period) return null
                return Hit(c, damage, period)
            }
            val hits = ordered.map { linked(it) }
            buildList<ReplayFastMoveCycle> {
                var i = 0
                while (i < ordered.size) {
                    val first = hits[i]
                    if (first == null) { add(ordered[i++]); continue }
                    val run = mutableListOf(first)
                    val period = first.period
                    val tolerance = minOf(400_000_000L, period / 4)
                    while (true) {
                        val next = hits.getOrNull(i + run.size) ?: break
                        val beat = first.at + run.size * period
                        val prior = run.last()
                        if (next.period != period || next.cycle.witness.moveName != first.cycle.witness.moveName ||
                            next.cycle.witness.windowStartNanos != first.cycle.witness.windowStartNanos ||
                            next.cycle.witness.windowEndNanos != first.cycle.witness.windowEndNanos ||
                            abs(next.damage.before - prior.damage.after) > EPS ||
                            next.at <= prior.at || next.at - beat !in -(period / 2)..period ||
                            !uninterrupted(side, prior.at, maxOf(next.at, beat))) break
                        // A settled tick can be late. Find the first matching lower bar, and
                        // reject a beat contradicted by a surviving higher bar or earlier loss.
                        val between = bars.filter { it.at > prior.at && it.at <= maxOf(next.at, beat) }
                        val edge = between.firstOrNull { it.near(next.damage.after, next.loss) } ?: break
                        // The first capture can itself be late. A full cadence can
                        // still fit between the last higher and first lower frames.
                        // align() checks the shared phase against every surviving bar.
                        val lateFirst = edge.at < beat - tolerance && edge.at == next.at &&
                            abs(prior.loss - next.loss) <= EPS && prior.loss > 2 * EPS &&
                            between.any { it.at < edge.at && it.near(next.damage.before, next.loss) }
                        if ((!lateFirst && abs(edge.at - beat) > tolerance) || between.any {
                                !replayHpBaselineContinues(edge.bar, it.bar) ||
                                    (it.at >= beat && it.near(next.damage.before, next.loss)) ||
                                    (!it.near(next.damage.before, next.loss) && !it.near(next.damage.after, next.loss))
                            }) break
                        run.add(next)
                    }
                    val previous = lastOrNull()?.impactAtNanos
                    val following = ordered.getOrNull(i + run.size)?.startedAtNanos
                    val singleLateTick = first.cycle.witness.durationNanos == null &&
                        first.at != first.cycle.impactAtNanos
                    val fitted = if (run.size < 2 && !singleLateTick) null
                        else align(run, bars, go, recordedOpening, previous, following, uninterrupted)
                    addAll(fitted ?: run.map { it.cycle })
                    i += run.size
                }
            }
        }.sortedBy { it.impactAtNanos }
    }

    private fun align(
        run: List<Hit>, bars: List<Read>, go: Long?, opening: Long?, previous: Long?, following: Long?,
        uninterrupted: (String, Long, Long) -> Boolean,
    ): List<ReplayFastMoveCycle>? {
        val first = run.first()
        val w = first.cycle.witness
        val period = first.period
        // A lower reading bounds a landing from above. Pick the latest common
        // phase that puts no hit after its own linked loss. A late confirmation
        // cannot pull the entire series back past a still-higher bar.
        val phase = run.indices.minOf { run[it].at - it * period }
        // A recovered edge cannot shorten the very first turn after a
        // witnessed countdown. Keep the scheduled opening cadence intact.
        if (!w.archivedUseWithDamage && opening != null && phase < opening + period) return null
        val end = run.last().at
        if (phase < w.windowStartNanos || run.indices.any { i ->
                val hit = run[i]
                val beat = phase + i * period
                bars.any { it.at in beat until hit.at && it.near(hit.damage.before, hit.loss) }
            }) return null
        if (end >= w.windowEndNanos || (following != null && end >= following)) return null
        val full = maxOf(phase - period, w.windowStartNanos, previous ?: Long.MIN_VALUE)
        // The first ordinary use after a charge can prove the return to play
        // without establishing that a whole windup was visible beforehand.
        val start = if (full < phase && uninterrupted(w.side, full, end)) full else {
            val clipped = maxOf(full, first.cycle.startedAtNanos)
            if (clipped >= phase || !uninterrupted(w.side, clipped, end)) return null
            clipped
        }
        val baseline = bars.lastOrNull { it.at < first.at && it.near(first.damage.before, first.loss) &&
            it.at >= maxOf(w.windowStartNanos, first.at - period * 2) } ?: return null
        val local = bars.filter { it.at in baseline.at..end }
        if (local.any { it.bar.filledFraction !in 0f..1f || !replayHpBaselineContinues(baseline.bar, it.bar) } ||
            run.any { hit -> local.none { it.at == hit.at && it.near(hit.damage.after, hit.loss) } }) return null
        val prefix = local.filter { it.at < first.at && !it.near(first.damage.after, first.loss) }
        val middle = prefix.filterNot { it.near(first.damage.before, first.loss) }
        val support = run.flatMap { it.cycle.witness.articleIds }.toSet() + local.map { it.row.articleId }
        val lead = mutableListOf<ReplayFastMoveCycle>()
        // Only split an aggregate with a real intermediate reading, two independent
        // subsequent losses of the same size and repeated supporting endpoints.
        if (middle.isNotEmpty()) {
            val mid = middle.first()
            val level = mid.bar.filledFraction
            val high = first.damage.before
            val step = high - level
            val extraBeat = phase - period
            val extraStart = extraBeat - period
            if (level !in 0f..1f || step < .025f || abs(level - first.damage.after - step) > EPS ||
                run.size < 3 || run.drop(1).take(2).any { abs(it.loss - step) > EPS } ||
                extraStart < w.windowStartNanos || (previous != null && extraStart < previous) ||
                mid.at < extraBeat || baseline.at > extraBeat || middle.any { !it.near(level) } ||
                local.none { it.at in (first.at + 90_000_000L) until run[1].at && it.near(first.damage.after, first.loss) } ||
                !uninterrupted(w.side, extraStart, end)) return null
            val early = bars.filter { it.at in extraStart..baseline.at }
            if (early.none { it.at <= baseline.at - 90_000_000L } ||
                early.any { !it.near(high) || !replayHpBaselineContinues(baseline.bar, it.bar) }) return null

            fun inferred(row: Read, from: Long, at: Long, before: Float, after: Float, basis: String) =
                ReplayFastMoveCycle(w.copy(observedAtNanos = row.at, durationNanos = period,
                    evidenceKinds = setOf(basis), articleIds = setOf(row.row.articleId),
                    sourceTimesNanos = emptySet(), damageTicks = emptyList(),
                    archivedUseWithDamage = false, supportedReferenceGain = null, endsAtTerminalBoundary = false),
                    from, at, timingAdjusted = true, cadenceSourceArticleIds = support,
                    hpDisplayStep = ReplayCompressedHpSteps.DisplayStep(before, after, at..end))

            // Only the opening pair can use Replay's full-health convention. Require
            // agreement between the number of legal turns since GO and the HP deficit.
            val count = ((1f - high) / step).roundToInt()
            val firstBeat = extraStart - (count - 1) * period
            if (previous == null && go != null && go >= w.windowStartNanos && count in 1..5 &&
                abs(1f - high - count * step) <= EPS &&
                abs(extraStart - count * period - go) <= minOf(period / 4, 400_000_000L) &&
                bars.none { it.at in go until extraStart && (it.at >= firstBeat || !it.near(1f)) } &&
                uninterrupted(w.side, go, end)) {
                fun remaining(n: Int) = 1f - (1f - high) * n / count
                for (n in 1..count) {
                    val at = extraStart - (count - n) * period
                    lead += inferred(early.first(), maxOf(go, at - period), at,
                        remaining(n - 1), remaining(n), OPENING)
                }
            }
            lead += inferred(mid, extraStart, extraBeat, high, level, INTERMEDIATE)
        }
        val from = minOf(phase, local.firstOrNull { it.near(first.damage.after, first.loss) }?.at ?: first.at)
        return lead + run.mapIndexed { index, hit ->
            val at = phase + index * period
            val before = if (index == 0) lead.lastOrNull()?.hpDisplayStep?.after ?: first.damage.before
                else run[index - 1].damage.after
            hit.cycle.copy(witness = hit.cycle.witness.copy(durationNanos = period),
                startedAtNanos = if (index == 0) start else at - period, impactAtNanos = at, timingAdjusted = true,
                cadenceSourceArticleIds = if (hit.cycle.cadenceSourceArticleIds.isEmpty()) support
                    else hit.cycle.cadenceSourceArticleIds + support,
                hpDisplayStep = ReplayCompressedHpSteps.DisplayStep(before, hit.damage.after, from..end))
        }
    }
}
