package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedAttackIncoming
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedGetReadyWitnessed
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedStatChangeObserved
import com.example.overdex.battle.observation.ChargedImpactHpSource
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Vetoes a decorative beat only when that move previously dealt measurable damage in this exchange. */
internal class ReplayRhythmHp(
    articles: List<ArchivedRealityArticle>,
    evidence: ReplayHpEvidence,
    supported: List<ReplayFastMoveCycle> = emptyList(),
) {
    private val hpSourceIds = articles.asSequence().mapNotNull { row ->
        val side = when (val p = row.payload) {
            is ArchivedActiveHpBarMeasured -> p.side
            is ArchivedCompleteHpBarObserved -> p.side
            else -> return@mapNotNull null
        }
        if (row.monotonicTimeNanos == null || ChargedImpactHpSource.matches(row.sourceId)) return@mapNotNull null
        (side to row.monotonicTimeNanos) to row.articleId
    }.groupBy({ it.first }, { it.second })
    private val samples = mutableMapOf<String, TreeMap<Long, ArchivedActiveHpBarMeasured>>()
    private val profiles = mutableMapOf<String, TreeMap<Long, ArchivedCompleteHpBarObserved>>()
    private val nativeProfileTimes = mutableMapOf<String, MutableSet<Long>>()
    private val nativeSampleTimes = mutableMapOf<String, MutableSet<Long>>()
    private val unusableProfiles = mutableMapOf<String, MutableSet<Long>>()
    private val uncertainFrames = mutableMapOf<String, java.util.TreeSet<Long>>()
    private val damageTrails = mutableMapOf<String, java.util.TreeSet<Long>>()
    private val statChanges = java.util.TreeSet<Long>()
    private val playerCharges = mutableSetOf<Long>()
    private val incomingCharges = mutableSetOf<Long>()
    private val measuredUses = supported.filter { it.witness.damageTicks.isNotEmpty() }
        .groupBy { it.witness.side to it.witness.moveName }

    init {
        for (article in articles) {
            val time = article.monotonicTimeNanos ?: continue
            when (val hp = article.payload) {
                is ArchivedActiveHpBarMeasured -> {
                    val bars = samples.getOrPut(hp.side) { TreeMap() }
                    val width = hp.sourceWidth ?: 0
                    val height = hp.sourceHeight ?: 0
                    val conflicting = bars[time]?.let { it != hp } == true
                    if (conflicting || ChargedImpactHpSource.matches(article.sourceId) || hp.barLeft < 0 ||
                        hp.barTop < 0 || hp.barRight >= width || hp.barBottom >= height ||
                        !evidence.supportsSurvivalAtCapture(article)) {
                        uncertainFrames.getOrPut(hp.side) { java.util.TreeSet() }.add(time)
                    } else {
                        bars[time] = hp
                        if (article.sourceId == "${hp.side}_ACTIVE_HP_BAR_WITNESS")
                            nativeSampleTimes.getOrPut(hp.side) { mutableSetOf() }.add(time)
                    }
                }
                is ArchivedCompleteHpBarObserved -> {
                    val previous = profiles.getOrPut(hp.side) { TreeMap() }.put(time, hp)
                    if ((previous != null && previous != hp) || article.confidence?.let { it in .8f..1f } != true ||
                        ChargedImpactHpSource.matches(article.sourceId)) {
                        unusableProfiles.getOrPut(hp.side) { mutableSetOf() } += time
                    }
                    if (article.sourceId == "COMPLETE_${hp.side}_HP_BAR_FRAME_WITNESS")
                        nativeProfileTimes.getOrPut(hp.side) { mutableSetOf() }.add(time)
                    if (hp.status != "LIVE_COLOR" || hp.liveColumns < 1) {
                        uncertainFrames.getOrPut(hp.side) { java.util.TreeSet() }.add(time)
                    }
                    if (hp.damageColumns > 0) damageTrails.getOrPut(hp.side) { java.util.TreeSet() }.add(time)
                }
                is ArchivedStatChangeObserved -> statChanges.add(time)
                ArchivedGetReadyWitnessed -> playerCharges.add(time)
                ArchivedAttackIncoming -> incomingCharges.add(time)
                else -> Unit
            }
        }
        // Some background columns are unclassifiable even on a clear sliver. Use the classified
        // live extent to cross-check the numeric endpoint, rather than treating background as HP.
        for (article in articles) {
            val hp = article.payload as? ArchivedCompleteHpBarObserved ?: continue
            val time = article.monotonicTimeNanos ?: continue
            val sample = samples[hp.side]?.get(time) ?: continue
            // The independent full-profile and fill locators can choose adjacent pixels
            // along the same anti-aliased outline. Compare counts in whole source columns.
            if (hp.interiorColumns <= 0 || abs(hp.barLeft - sample.barLeft) > 1 ||
                abs(hp.barRight - sample.barRight) > 1 || abs(hp.barTop - sample.barTop) > 1 ||
                abs(hp.barBottom - sample.barBottom) > 1 ||
                abs((sample.filledFraction * hp.interiorColumns).roundToInt() - hp.liveColumns) > 2) {
                uncertainFrames.getOrPut(hp.side) { java.util.TreeSet() }.add(time)
            }
        }
    }

    fun contradicts(anchor: ReplayFastMoveCycle, landingAtNanos: Long, windowStartNanos: Long, windowEndNanos: Long) =
        unchanged(anchor, landingAtNanos, windowStartNanos, windowEndNanos, projected = false)

    fun contradictsProjection(anchor: ReplayFastMoveCycle, landingAtNanos: Long, windowStartNanos: Long, windowEndNanos: Long) =
        unchanged(anchor, landingAtNanos, windowStartNanos, windowEndNanos, projected = true) ||
            settledBeforeIncoming(anchor, landingAtNanos, windowStartNanos, windowEndNanos)

    /**
     * A supported hit's classified live edge can remain unchanged until the
     * opponent's charge interrupts the next expected beat. The final ordinary
     * frame may precede the generic settle deadline. Use paired native profiles
     * and a continuous numeric plateau, not a post-camera reading. This only
     * vetoes decoration; it neither rejects a supported use nor edits HP.
     */
    private fun settledBeforeIncoming(anchor: ReplayFastMoveCycle, landing: Long, from: Long, until: Long): Boolean {
        val move = anchor.witness
        val duration = move.durationNanos ?: return false
        if (move.side != "PLAYER" || until !in incomingCharges) return false
        val tolerance = minOf(400_000_000L, duration / 4)
        val hit = move.damageTicks.singleOrNull() ?: return false
        if (hit.observedAtNanos !in from until landing || hit.after <= 0f || hit.after >= hit.before) return false
        val side = "OPPONENT"
        val full = profiles[side] ?: return false
        val bars = samples[side] ?: return false
        val impact = full[hit.observedAtNanos] ?: return false
        val pre = full.lowerEntry(hit.observedAtNanos) ?: return false
        val last = full.lowerEntry(until) ?: return false
        if (pre.key < from || hit.observedAtNanos - pre.key > ReplayHpEvidence.FRESH_HP_NANOS ||
            last.key < landing + tolerance || until - last.key > ReplayHpEvidence.FRESH_HP_NANOS ||
            last.key >= landing + tolerance + 350_000_000L) return false
        val appearance = impact.appearanceStartedAtNanos ?: return false
        val nativeProfiles = nativeProfileTimes[side] ?: return false
        val nativeSamples = nativeSampleTimes[side] ?: return false
        val firstBar = bars[pre.key] ?: return false
        val impactBar = bars[hit.observedAtNanos] ?: return false
        val lastBar = bars[last.key] ?: return false
        val width = impact.interiorColumns
        val lost = pre.value.liveColumns - impact.liveColumns
        if (lost <= 2 || abs(impact.damageColumns - lost) > 1 ||
            pre.value.damageColumns != 0 || last.value.damageColumns != 0 ||
            last.value.liveColumns != impact.liveColumns ||
            abs(firstBar.filledFraction - hit.before) > 2 * pixelWidth(firstBar) ||
            abs(impactBar.filledFraction - hit.after) > 2 * pixelWidth(impactBar) ||
            abs((firstBar.filledFraction - impactBar.filledFraction) * width - lost) > 2f) return false
        val series = full.subMap(pre.key, true, last.key, true)
        if (series.any { (at, p) ->
                val sample = bars[at]
                !ReplaySliverExchange.whole(p) || !ReplaySliverExchange.inBattlePosition(p) ||
                    p.status != "LIVE_COLOR" || p.liveColumns <= 0 || p.backgroundMaskedColumns != 0 ||
                    p.appearanceStartedAtNanos != appearance || p.interiorColumns != width ||
                    at !in nativeProfiles || at !in nativeSamples ||
                    unusableProfiles[side]?.contains(at) == true || sample == null ||
                    !replayHpBaselineContinues(firstBar, sample) ||
                    abs(p.barLeft - sample.barLeft) > 1 || abs(p.barRight - sample.barRight) > 1 ||
                    abs(p.barTop - sample.barTop) > 1 || abs(p.barBottom - sample.barBottom) > 1 ||
                    // Compare the change in independent live-edge readings; a small
                    // consistent rail offset does not turn a plateau into a hit.
                    abs((sample.filledFraction - impactBar.filledFraction) * width -
                        (p.liveColumns - impact.liveColumns)) > 2f ||
                    (at >= hit.observedAtNanos && p.liveColumns != impact.liveColumns) ||
                    (at > hit.observedAtNanos && p.damageColumns != 0)
            }) return false
        val stable = bars.subMap(hit.observedAtNanos, true, until, false)
        val error = pixelWidth(impactBar) + pixelWidth(lastBar)
        val invalid = uncertainFrames[side]
        if (invalid?.subSet(hit.observedAtNanos, true, until, false)?.any { it !in series } == true ||
            statChanges.ceiling(pre.key)?.let { it < until } == true ||
            stable.size < 4 || stable.keys.any { it !in nativeSamples } ||
            stable.keys.zipWithNext().any { (a, b) -> b - a > ReplayHpEvidence.FRESH_HP_NANOS } ||
            stable.values.any { !replayHpBaselineContinues(impactBar, it) ||
                abs(it.filledFraction - impactBar.filledFraction) > error } ||
            lost.toFloat() / width <= 2 * error) return false
        return true
    }

    private fun unchanged(anchor: ReplayFastMoveCycle, landingAtNanos: Long, windowStartNanos: Long,
                          windowEndNanos: Long, projected: Boolean): Boolean {
        val move = anchor.witness
        val duration = move.durationNanos ?: return false
        val bars = samples[if (move.side == "PLAYER") "OPPONENT" else "PLAYER"] ?: return false
        // Allow existing schedule jitter and the HP reader's 350 ms settle period.
        val tolerance = minOf(400_000_000L, duration / 4)
        val beforeAt = landingAtNanos - tolerance
        val afterAt = landingAtNanos + tolerance + 350_000_000L
        val before = bars.floorEntry(beforeAt) ?: return false
        val after = bars.ceilingEntry(afterAt)?.takeIf { it.key < windowEndNanos } ?: run {
            // Get Ready can hide the bar before the next settled sample. Only a decorative
            // beat can be vetoed by a clean post-impact outline and a separate later read
            // beyond the jitter allowance. Never borrow the first frame after the charge.
            if (!projected || move.side != "PLAYER" || windowEndNanos !in playerCharges) return false
            val last = bars.lowerEntry(windowEndNanos) ?: return false
            if (last.key < landingAtNanos + tolerance || windowEndNanos - last.key > 350_000_000L) return false
            val outline = profiles["OPPONENT"]?.lowerEntry(windowEndNanos) ?: return false
            val p = outline.value
            if (outline.key <= landingAtNanos || outline.key >= last.key || outline.key !in bars ||
                unusableProfiles[p.side]?.contains(outline.key) == true ||
                !ReplaySliverExchange.whole(p) || !ReplaySliverExchange.inBattlePosition(p) ||
                p.backgroundMaskedColumns != 0 || p.unmaskedUncertainColumns !in 0..4 ||
                p.damageColumns != 0 || p.liveColumns <= 0) return false
            last
        }
        // A pair of actual samples can bracket one missed beat even on slower archived
        // captures. Use at most the ordinary damage reader's 1.25 s continuity interval.
        val bracketGap = (duration / 2).coerceIn(ReplayHpEvidence.FRESH_HP_NANOS, 1_250_000_000L)
        if (before.key < windowStartNanos || after.key >= windowEndNanos ||
            beforeAt - before.key > bracketGap || after.key - afterAt > bracketGap ||
            !replayHpBaselineContinues(before.value, after.value)) return false
        val invalid = uncertainFrames[before.value.side]
        if (invalid?.ceiling(before.key)?.let { it <= after.key } == true) return false
        if (damageTrails[before.value.side]?.ceiling(before.key)?.let { it <= after.key } == true) return false
        val plateau = bars.subMap(before.key, true, after.key, true).values
        // Allow for one column's rounding at each endpoint. A larger swing or relocated
        // bar is evidence of change or ambiguity; neither establishes an idle interval.
        val pixelError = pixelWidth(before.value) + pixelWidth(after.value)
        if (plateau.any { !replayHpBaselineContinues(before.value, it) } ||
            plateau.maxOf { it.filledFraction } - plateau.minOf { it.filledFraction } > pixelError) return false

        val from = maxOf(windowStartNanos, statChanges.floor(after.key) ?: windowStartNanos)
        val minLoss = minMeasuredLoss(anchor, bars, from, before.key) ?: return false
        return minLoss > max(0f, before.value.filledFraction - after.value.filledFraction) + pixelError
    }

    /** One positive, source-timed orange edge replaces two decorations only if two ordinary hits could not fit. */
    fun oneReception(anchor: ReplayFastMoveCycle, first: Long, second: Long, from: Long, until: Long): ReplayRhythmReception? {
        val duration = anchor.witness.durationNanos ?: return null
        if (second - first != duration || duration <= 0) return null
        val recipient = if (anchor.witness.side == "PLAYER") "OPPONENT" else "PLAYER"
        val bars = samples[recipient] ?: return null
        val full = profiles[recipient] ?: return null
        val tolerance = minOf(400_000_000L, duration / 4)
        val before = full.floorEntry(first - tolerance) ?: return null
        val after = full.ceilingEntry(second + tolerance + 350_000_000L) ?: return null
        if (before.key < from || before.key < anchor.impactAtNanos || first - before.key > duration ||
            after.key >= until || after.key - second > duration || after.value.damageColumns != 0 ||
            statChanges.ceiling(before.key)?.let { it <= after.key } == true) return null
        val firstBar = bars[before.key] ?: return null
        val lastBar = bars[after.key] ?: return null
        val width = before.value.interiorColumns
        val lossColumns = before.value.liveColumns - after.value.liveColumns
        if (lossColumns <= 2 || width <= 0 || after.value.liveColumns < 1) return null
        val series = full.subMap(before.key, true, after.key, true)
        // A low-confidence standalone numeric read can be ignored between these independently
        // qualified full profiles. A conflicting or obscured complete profile disqualifies the comparison.
        if (series.any { (t, p) ->
                val sample = bars[t]
                abs(p.interiorColumns - width) > 1 || p.status != "LIVE_COLOR" || p.liveColumns <= 0 ||
                    unusableProfiles[recipient]?.contains(t) == true || uncertainFrames[recipient]?.contains(t) == true ||
                    sample == null || !replayHpBaselineContinues(firstBar, sample)
            }) return null
        val edge = series.entries.firstOrNull { it.value.liveColumns != before.value.liveColumns } ?: return null
        if (edge.key !in first..second || edge.value.liveColumns != after.value.liveColumns ||
            abs(edge.value.damageColumns - lossColumns) > 1 ||
            series.tailMap(edge.key, true).values.any { it.liveColumns != after.value.liveColumns }) return null
        val error = pixelWidth(firstBar) + pixelWidth(lastBar)
        // All reliable numeric observations must also be consistent with this one drop.
        if (bars.subMap(before.key, true, after.key, true).any { (t, hp) ->
                val expected = if (t < edge.key) firstBar else lastBar
                !replayHpBaselineContinues(firstBar, hp) || abs(hp.filledFraction - expected.filledFraction) > error
            }) return null
        val measuredFrom = maxOf(from, before.key - 2 * duration, statChanges.floor(before.key) ?: from)
        val minLoss = minMeasuredLoss(anchor, bars, measuredFrom, before.key) ?: return null
        val observed = lossColumns.toFloat() / width
        if (minLoss > observed + error || 2 * minLoss <= observed + error) return null
        return ReplayRhythmReception(edge.key,
            listOf(before.key, edge.key, after.key).flatMap { hpSourceIds[recipient to it].orEmpty() }.toSet())
    }

    private fun minMeasuredLoss(anchor: ReplayFastMoveCycle, bars: TreeMap<Long, ArchivedActiveHpBarMeasured>,
                                from: Long, through: Long): Float? {
        val move = anchor.witness
        val invalid = uncertainFrames[if (move.side == "PLAYER") "OPPONENT" else "PLAYER"]

        val uses = measuredUses[move.side to move.moveName].orEmpty()
        val ticks = (sequenceOf(anchor) + uses.asSequence()).filter {
            it.impactAtNanos in from..through
        }.flatMap { it.witness.damageTicks.asSequence() }
        // A referenced tick must agree with actual source pixels on both sides of its
        // change. A multi-hit gap or an unmeasurably small tick is no damage baseline.
        return ticks.filter { it.observedAtNanos in from..through }.mapNotNull { tick ->
            val prior = bars.lowerEntry(tick.observedAtNanos) ?: return@mapNotNull null
            val settled = bars.ceilingEntry(tick.observedAtNanos) ?: return@mapNotNull null
            if (prior.key < from || tick.observedAtNanos - prior.key > ReplayHpEvidence.FRESH_HP_NANOS ||
                settled.key - tick.observedAtNanos > ReplayHpEvidence.FRESH_HP_NANOS ||
                invalid?.ceiling(prior.key)?.let { it <= settled.key } == true ||
                !replayHpBaselineContinues(prior.value, settled.value) ||
                abs(prior.value.filledFraction - tick.before) > pixelWidth(prior.value) ||
                abs(settled.value.filledFraction - tick.after) > pixelWidth(settled.value)) null
            else tick.before - tick.after - pixelWidth(prior.value) - pixelWidth(settled.value)
        }.minOrNull()
    }

    private fun pixelWidth(hp: ArchivedActiveHpBarMeasured): Float {
        val width = hp.barRight - hp.barLeft
        return 1f / (width - 2 * max(2, width / 80)).coerceAtLeast(1)
    }
}
