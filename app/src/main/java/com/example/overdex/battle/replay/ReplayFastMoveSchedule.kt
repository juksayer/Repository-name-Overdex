package com.example.overdex.battle.replay

import com.example.overdex.model.PokemonType
import kotlin.math.abs

/** Input times are impact witnesses, not animation starts. Never rewrite their Articles. */
internal data class ReplayFastMoveWitness(
    val side: String,
    val observedAtNanos: Long,
    val moveName: String?,
    val type: PokemonType?,
    val durationNanos: Long?,
    val windowStartNanos: Long,
    val windowEndNanos: Long,
    val evidenceKinds: Set<String>,
    val articleIds: Set<String>,
    val sourceTimesNanos: Set<Long>,
    val damageTicks: List<ReplayFastMoveDamage> = emptyList(),
    val endsAtTerminalBoundary: Boolean = false,
    val archivedUseWithDamage: Boolean = false,
    val supportedReferenceGain: Int? = null,
)

/** Settled damage on the recipient, linked by the use's source Article IDs. */
internal data class ReplayFastMoveDamage(
    val observedAtNanos: Long,
    val before: Float,
    val after: Float,
)

internal data class ReplayFastMoveCycle(
    val witness: ReplayFastMoveWitness,
    val startedAtNanos: Long,
    val impactAtNanos: Long,
    val timingAdjusted: Boolean = false,
    /** Supporting cadence history only; never a witnessed use of this attack. */
    val cadenceSourceArticleIds: Set<String> = emptySet(),
    val hpDisplayStep: ReplayCompressedHpSteps.DisplayStep? = null,
) {
    val durationNanos get() = impactAtNanos - startedAtNanos
    val hasReferenceDuration get() = witness.durationNanos != null
    val visibleUntilNanos get() = minOf(witness.windowEndNanos,
        impactAtNanos + IMPACT_HOLD_NANOS)

    fun actionAt(cursor: Long, includeTerminalImpact: Boolean = false): ReplayFastMoveAction? {
        val visibleUntil = if (includeTerminalImpact) maxOf(visibleUntilNanos, impactAtNanos + IMPACT_HOLD_NANOS)
            else visibleUntilNanos
        if (cursor !in startedAtNanos until visibleUntil) return null
        return ReplayFastMoveAction(
            side = witness.side, moveName = witness.moveName, type = witness.type,
            startedAtNanos = startedAtNanos,
            progress = if (durationNanos == 0L) 1f
                else ((cursor - startedAtNanos).toFloat() / durationNanos).coerceIn(0f, 1f),
            evidenceKinds = witness.evidenceKinds,
            durationNanos = durationNanos, impactAtNanos = impactAtNanos,
            sourceArticleIds = witness.articleIds, observedAtNanos = witness.sourceTimesNanos,
            timingReconstructed = hasReferenceDuration,
            damageObservationTimesNanos = witness.damageTicks.map { it.observedAtNanos }.toSet(),
        )
    }

    /** Associate the bar's short draining tail with the same hit, not a second attack. */
    fun coversHpSample(at: Long): Boolean = hasReferenceDuration &&
        at >= startedAtNanos && at < witness.windowEndNanos &&
        at >= (witness.sourceTimesNanos.minOrNull() ?: witness.observedAtNanos) - HP_SETTLE_NANOS &&
        at <= (witness.sourceTimesNanos.maxOrNull() ?: witness.observedAtNanos) + HP_SETTLE_NANOS

    companion object {
        private const val IMPACT_HOLD_NANOS = 120_000_000L
        private const val HP_SETTLE_NANOS = 350_000_000L
    }
}

/** A bounded replay reconstruction. Missing observations never create extra move cycles. */
internal object ReplayFastMoveSchedule {
    fun build(witnesses: List<ReplayFastMoveWitness>): List<ReplayFastMoveCycle> =
        witnesses.groupBy { it.side }.values.flatMap { sideWitnesses ->
            val cycles = mutableListOf<ReplayFastMoveCycle>()
            var lastKnownCycle: ReplayFastMoveCycle? = null
            for (witness in sideWitnesses.sortedBy { it.observedAtNanos }) {
                val duration = witness.durationNanos
                if (duration == null) {
                    // The witness timestamps an impact, even when its move is
                    // unidentified. End the decorative neutral flight there so
                    // the glyph lands with source-timed HP loss, not 450 ms later.
                    // Short windows shorten only the decoration; they never gain
                    // reference cadence or borrow time from an earlier appearance.
                    val impact = witness.observedAtNanos
                    if (impact !in witness.windowStartNanos..witness.windowEndNanos ||
                        witness.windowEndNanos <= witness.windowStartNanos) continue
                    val start = maxOf(witness.windowStartNanos, impact - UNKNOWN_MOVE_VISUAL_NANOS)
                    val presentationEvidence = setOf("NEUTRAL_PRESENTATION_ENDS_AT_IMPACT") +
                        if (witness.endsAtTerminalBoundary) setOf("TERMINAL_NEUTRAL_PRESENTATION_FIT") else emptySet()
                    cycles += ReplayFastMoveCycle(witness.copy(
                        evidenceKinds = witness.evidenceKinds + presentationEvidence), start, impact)
                    continue
                }
                val previous = cycles.lastOrNull()?.takeIf {
                    it.witness.windowStartNanos == witness.windowStartNanos &&
                        it.witness.windowEndNanos == witness.windowEndNanos
                }
                // A revised identity cannot create spare attack time. Even when
                // the previous duration is unknown, its observed hit occupies
                // that instant; a new known move still needs one full cycle.
                // A neutral witness can occur before a known cycle's jitter-
                // adjusted impact. It must not erase that already occupied time.
                val previousKnown = lastKnownCycle?.takeIf {
                    it.witness.windowStartNanos == witness.windowStartNanos &&
                        it.witness.windowEndNanos == witness.windowEndNanos
                }
                val previousImpact = listOfNotNull(previous?.let {
                    if (it.hasReferenceDuration) it.impactAtNanos else it.witness.observedAtNanos
                }, previousKnown?.impactAtNanos).maxOrNull()
                val sameReference = previous?.hasReferenceDuration == true &&
                    previous.witness.moveName == witness.moveName && previous.witness.durationNanos == duration
                // Allow capture jitter around one cycle, but never queue a burst of
                // impossible uses to play later during an unobserved/idle interval.
                val tolerance = minOf(400_000_000L, duration / 4)
                val expected = previousImpact?.plus(duration)
                // Confirmation can lag behind the actual hit by different amounts.
                // In the Oct 13 recording, two settled Incinerate losses (99->74,
                // 74->47 percent) were confirmed only 1.63 seconds apart. Cadence
                // alone must not collapse those independent losses into one hit.
                val separateDamage = sameReference && expected != null &&
                    // Separate settled losses can correct confirmation jitter,
                    // but cannot queue intermediate draining levels several
                    // moves into the future. Bound reconstruction to half a cycle.
                    expected - witness.observedAtNanos <= duration / 2 &&
                    continuesDamageSequence(previous.witness, witness, duration)
                // A previous late landing can exhaust the half-cycle jitter allowance.
                // Two independently settled losses plus a measured intervening plateau
                // still mark distinct hits. Re-anchor this landing to its source tick.
                val reanchor = sameReference && expected != null && !separateDamage &&
                    witness.observedAtNanos < expected - tolerance && witness.observedAtNanos > previousImpact!! &&
                    "HP_PLATEAU_CONTINUITY" in witness.evidenceKinds && witness.archivedUseWithDamage &&
                    witness.damageTicks.any { it.observedAtNanos == witness.observedAtNanos } &&
                    continuesDamageSequence(previous.witness, witness, duration)
                if (expected != null && witness.observedAtNanos < expected - tolerance && !separateDamage && !reanchor) {
                    // Keep incompatible raw testimony in the archive, without
                    // merging its identity into a different accepted move.
                    if (!sameReference) continue
                    cycles[cycles.lastIndex] = previous!!.copy(witness = previous.witness.copy(
                        evidenceKinds = previous.witness.evidenceKinds + witness.evidenceKinds,
                        articleIds = previous.witness.articleIds + witness.articleIds,
                        sourceTimesNanos = previous.witness.sourceTimesNanos + witness.sourceTimesNanos,
                        damageTicks = (previous.witness.damageTicks + witness.damageTicks).distinct(),
                    ))
                    continue
                }
                val observed = witness.observedAtNanos
                // Fit the windup to the visible part of this appearance. A witnessed
                // impact cannot be delayed just because the camera cut off its start.
                // A recovered damage step exactly at a reopening is the evidence
                // that ended the pause. Replaying its full windup afterwards can
                // merge the next independently settled loss into this hit.
                val measuredOpening = witness.archivedUseWithDamage ||
                    (observed == witness.windowStartNanos && "REPLAY_CORROBORATED_HP_STEP" in witness.evidenceKinds)
                val openingHit = previousImpact == null && measuredOpening && observed in witness.windowStartNanos..witness.windowEndNanos &&
                    witness.damageTicks.any { it.observedAtNanos == observed && it.after < it.before }
                // A short gap can still be in rhythm. Only align the witnessed
                // endpoint, leaving every unwitnessed beat empty.
                val laterBeat = if (sameReference && previousImpact != null && !witness.endsAtTerminalBoundary &&
                    witness.damageTicks.isEmpty()) (2..3).map { previousImpact + duration * it }
                    .firstOrNull { it <= witness.windowEndNanos && abs(observed - it) <= tolerance } else null
                var impact = when {
                    expected != null && (abs(observed - expected) <= tolerance ||
                        (separateDamage && observed < expected)) -> expected
                    reanchor || openingHit -> observed
                    laterBeat != null -> laterBeat
                    else -> maxOf(observed, witness.windowStartNanos + duration)
                }
                var start = maxOf(witness.windowStartNanos, impact - duration, if (reanchor) previousImpact!! else Long.MIN_VALUE)
                // Both combatants must remain on the field for this cycle. Charge
                // sequences, switches, faints and match boundaries split windows.
                if (impact > witness.windowEndNanos) {
                    // Cadence correction must not push an already witnessed
                    // finishing impact beyond its faint/result and erase it.
                    // Fit only the existing jitter allowance before that boundary;
                    // retain its source time and never overlap the preceding hit.
                    if (!witness.endsAtTerminalBoundary ||
                        witness.observedAtNanos > witness.windowEndNanos) continue
                    impact = witness.observedAtNanos
                    start = maxOf(witness.windowStartNanos, impact - duration,
                        previousImpact ?: witness.windowStartNanos)
                    if (impact - start < duration - tolerance) continue
                }
                val cycle = ReplayFastMoveCycle(witness, start, impact,
                    timingAdjusted = impact != observed || impact - start != duration)
                cycles += cycle
                lastKnownCycle = cycle
            }
            cycles
        }.sortedBy { it.startedAtNanos }

    private fun continuesDamageSequence(
        previous: ReplayFastMoveWitness,
        current: ReplayFastMoveWitness,
        duration: Long,
    ): Boolean {
        val before = previous.damageTicks.maxByOrNull { it.observedAtNanos } ?: return false
        return current.damageTicks.any { after ->
            // A bar's short draining tail is still one hit. Separate settled
            // losses must join at the intervening HP level, not repeat it.
            after.observedAtNanos - before.observedAtNanos >= minOf(350_000_000L, duration / 2) &&
                abs(after.before - before.after) <= .015f &&
                after.after < before.after - .006f
        }
    }

    private const val UNKNOWN_MOVE_VISUAL_NANOS = 450_000_000L
}
