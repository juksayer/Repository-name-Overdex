package com.example.overdex.battle.replay

internal data class ReplayRhythmReception(val atNanos: Long, val articleIds: Set<String>)

/** Extra animation beats for completed Replay. No projected cycle is evidence for a subsequent one. */
internal object ReplayFastMoveRhythm {
    const val INFERRED = "INFERRED_FAST_MOVE_RHYTHM"
    const val HP_RECEPTION = "RHYTHM_ALIGNED_TO_WITNESSED_HP_RECEPTION"
    private const val TURN = 500_000_000L
    // Imported archives may contain corrupt clocks. An implausible gap cannot allocate unbounded animations.
    private const val MAX_PREDICTIONS = 8_192

    /** Time-ordered native count losses on one side. A sample is not a loss without a baseline. */
    fun countCuts(readings: Sequence<Pair<Long, Int>>): List<Long> {
        var lastCount: Int? = null
        return readings.filter { it.second in 0..3 }.groupBy({ it.first }, { it.second })
            .toSortedMap().mapNotNull { (at, counts) ->
                val count = counts.distinct().singleOrNull() ?: return@mapNotNull null
                val previous = lastCount
                if (previous == null || count < previous) lastCount = count
                at.takeIf { previous != null && count < previous }
            }
    }

    fun present(
        supported: List<ReplayFastMoveCycle>,
        startNanos: Long,
        endNanos: Long,
        resetAtNanos: List<Long>,
        chargeWindows: List<LongRange>,
        canPredict: (side: String, start: Long, impact: Long) -> Boolean,
        contradicted: (anchor: ReplayFastMoveCycle, landing: Long, windowStart: Long, windowEnd: Long) -> Boolean,
        fixedImpact: (ReplayFastMoveCycle) -> Boolean = { false },
        oneReception: (ReplayFastMoveCycle, Long, Long, Long, Long) -> ReplayRhythmReception? = { _, _, _, _, _ -> null },
        contradictedProjection: (ReplayFastMoveCycle, Long, Long, Long) -> Boolean = contradicted,
    ): List<ReplayFastMoveCycle> {
        if (endNanos <= startNanos || endNanos == Long.MAX_VALUE) return supported
        val resets = (resetAtNanos.filter { it in startNanos until endNanos } + startNanos + endNanos).distinct().sorted()
        val charges = chargeWindows.filter { !it.isEmpty() && it.last >= startNanos && it.first < endNanos }
        // Each interval is ordinary combat, [start, end). Only a charge gap can carry an
        // anchor across intervals. A hard cut splits even two otherwise adjoining intervals.
        val cuts = (resets + charges.flatMap {
            listOf(maxOf(startNanos, it.first), minOf(endNanos - 1, it.last) + 1)
        }).distinct().sorted()
        val ordinary = cuts.zipWithNext().filter { (from, _) -> charges.none { from in it } }
        val result = mutableListOf<ReplayFastMoveCycle>()
        var inferredCount = 0
        for ((side, uses) in supported.groupBy { it.witness.side }) {
            val ordered = uses.sortedWith(compareBy({ it.impactAtNanos }, { it.startedAtNanos })).toMutableList()
            // Keep the evidence schedule intact. Fit the presentation (including
            // supported damage) to the established phase when source jitter permits.
            for (i in 1 until ordered.size) {
                val previous = ordered[i - 1]
                val use = ordered[i]
                val window = ordinary.firstOrNull { (from, until) ->
                    previous.startedAtNanos >= from && use.impactAtNanos < until &&
                        previous.impactAtNanos < use.impactAtNanos
                }
                val aligned = if (window == null) use else alignUse(
                    previous, use, ordered.getOrNull(i + 1), window, canPredict, contradicted, fixedImpact)
                ordered[i] = aligned
            }
            result += ordered
            for ((index, anchor) in ordered.withIndex()) {
                val witness = anchor.witness
                val duration = witness.durationNanos ?: continue
                if (witness.moveName.isNullOrBlank() || duration !in TURN..10 * TURN ||
                    duration % TURN != 0L || witness.articleIds.isEmpty() || INFERRED in witness.evidenceKinds ||
                    anchor.impactAtNanos !in startNanos until endNanos) continue
                val hardEnd = resets.first { it > anchor.impactAtNanos }
                val previousReset = resets.last { it <= anchor.impactAtNanos }
                if (anchor.startedAtNanos < previousReset) continue // Outgoing hit at an appearance boundary.
                val next = ordered.getOrNull(index + 1)
                val occupiedFrom = next?.startedAtNanos ?: endNanos
                val tolerance = minOf(400_000_000L, duration / 4)
                interval@ for ((from, until) in ordinary) {
                    if (until <= anchor.impactAtNanos) continue
                    if (from >= hardEnd || from >= occupiedFrom) break
                    var start = maxOf(from, anchor.impactAtNanos)
                    var lastProjection: ReplayFastMoveCycle? = null
                    while (start < occupiedFrom && start <= until - duration) {
                        val expected = start + duration
                        if (expected >= until) break // Do not infer a hit on a switch, charge or final boundary.
                        // A real hit reserves its own flight. Nearby capture jitter may
                        // shorten only the preceding decorative flight, just as it does
                        // for the existing supported schedule. Off-beat uses reset phase.
                        if (expected > occupiedFrom && expected - occupiedFrom > tolerance) break@interval
                        if (next != null && next.impactAtNanos >= expected &&
                            next.impactAtNanos - expected <= tolerance) break@interval
                        val landing = minOf(expected, occupiedFrom)
                        if (!canPredict(side, start, landing)) break@interval
                        val previous = lastProjection
                        val reception = previous?.let { oneReception(anchor, it.impactAtNanos, landing, from, until) }
                        val edge = reception?.atNanos
                        if (previous != null && reception != null && edge != null &&
                            edge in previous.impactAtNanos..landing && reception.articleIds.isNotEmpty()) {
                            // The loss is now supported. The move's name still comes
                            // from the rhythm anchor, not an independent read at this hit.
                            val resolved = previous.witness.copy(observedAtNanos = edge,
                                evidenceKinds = setOf(HP_RECEPTION), articleIds = reception.articleIds,
                                sourceTimesNanos = setOf(edge), supportedReferenceGain = null)
                            result[result.lastIndex] = ReplayFastMoveCycle(resolved, edge - duration, edge, timingAdjusted = true,
                                cadenceSourceArticleIds = anchor.witness.articleIds)
                            break@interval
                        }
                        if (contradictedProjection(anchor, landing, from, until)) break@interval
                        val presentation = witness.copy(
                            windowStartNanos = from, windowEndNanos = until,
                            evidenceKinds = setOf(INFERRED), articleIds = emptySet(), sourceTimesNanos = emptySet(),
                            damageTicks = emptyList(), archivedUseWithDamage = false, endsAtTerminalBoundary = false,
                        )
                        if (++inferredCount > MAX_PREDICTIONS) return supported
                        lastProjection = ReplayFastMoveCycle(presentation, start, landing, timingAdjusted = landing != expected,
                            cadenceSourceArticleIds = witness.articleIds)
                        result += lastProjection
                        if (landing == occupiedFrom) break@interval
                        start = landing
                    }
                }
            }
        }
        return result.sortedWith(compareBy({ it.impactAtNanos }, { it.witness.side }))
    }

    private fun alignUse(
        previous: ReplayFastMoveCycle,
        use: ReplayFastMoveCycle,
        following: ReplayFastMoveCycle?,
        window: Pair<Long, Long>,
        eligible: (String, Long, Long) -> Boolean,
        contradicted: (ReplayFastMoveCycle, Long, Long, Long) -> Boolean,
        fixedImpact: (ReplayFastMoveCycle) -> Boolean,
    ): ReplayFastMoveCycle {
        val witness = use.witness
        val duration = witness.durationNanos ?: return use
        if (duration !in TURN..10 * TURN || duration % TURN != 0L ||
            duration != previous.witness.durationNanos || witness.moveName.isNullOrBlank() ||
            witness.moveName != previous.witness.moveName || witness.articleIds.isEmpty() ||
            previous.witness.articleIds.isEmpty() || fixedImpact(use) ||
            (witness.endsAtTerminalBoundary && witness.observedAtNanos >= witness.windowEndNanos) ||
            witness.damageTicks.any { it.after <= 0f }) return use
        // A source-timed launch is not an impact witness. Do not retime an
        // already fitted landing by rounding its launch onto an impact grid.
        if (use.timingAdjusted && witness.damageTicks.isEmpty() &&
            witness.observedAtNanos == use.startedAtNanos) return use
        // Round the positive interval to the nearest whole cycle. Only a full,
        // uninterrupted span of eligible intervening beats can maintain phase.
        val gap = witness.observedAtNanos - previous.impactAtNanos
        if (gap <= 0 || gap > duration * MAX_PREDICTIONS) return use
        val beats = (gap + duration / 2) / duration
        if (beats < 1) return use
        val correction = beats * duration - gap
        if (kotlin.math.abs(correction) > minOf(400_000_000L, duration / 4)) return use
        val impact = witness.observedAtNanos + correction
        if (impact == use.impactAtNanos) return use
        val start = impact - duration
        val (from, until) = window
        if (impact !in from until until || witness.observedAtNanos !in from until until ||
            witness.damageTicks.any { it.observedAtNanos !in from until until } ||
            start < maxOf(from, witness.windowStartNanos) || impact >= witness.windowEndNanos ||
            (following != null && impact > following.startedAtNanos)) return use
        var beatStart = previous.impactAtNanos
        repeat(beats.toInt()) { index ->
            val landing = beatStart + duration
            // A real hit owns the final beat; HP plateaus only veto missing beats.
            // A border-only witness can still be contradicted by settled HP.
            val measuredEndpoint = index.toLong() == beats - 1 &&
                witness.damageTicks.any { it.observedAtNanos == witness.observedAtNanos && it.after < it.before }
            if (!eligible(witness.side, beatStart, landing) ||
                (!measuredEndpoint && contradicted(previous, landing, from, until))) return use
            beatStart = landing
        }
        return use.copy(startedAtNanos = start, impactAtNanos = impact, timingAdjusted = true,
            cadenceSourceArticleIds = previous.witness.articleIds - witness.articleIds)
    }
}
