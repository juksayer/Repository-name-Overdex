package com.example.overdex.battle.inference

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActiveHpBarMeasured
import com.example.overdex.battle.custody.AttackIncoming
import com.example.overdex.battle.custody.BattleDecisionTimerObserved
import com.example.overdex.battle.custody.ChargeMoveUsedAnnounced
import com.example.overdex.battle.custody.GetReadyWitnessed
import com.example.overdex.battle.custody.MatchEnded
import com.example.overdex.battle.custody.MatchStarted
import com.example.overdex.battle.custody.TestimonyPayload
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.battle.reality.ArticleId
import java.util.EnumMap
import java.util.TreeSet
import java.util.TreeMap

/**
 * A physical ceiling on derived energy, not another attack witness. Each credit
 * reserves a full reference cycle ending no later than its observed source time.
 * A small past-only completion window accommodates capture delay; rebuilding the
 * schedule prevents that allowance from accumulating into extra cycles.
 */
internal class FastMoveEnergyTiming {
    enum class ReservationDecision { RESERVED, DEFERRED_UNKNOWN_FAINT_END, REJECTED }
    private data class Pause(val start: Long, var end: Long)
    private data class Reservation(
        val observedAt: Long,
        val duration: Long,
        val earliestStart: Long,
        val loss: FastMoveEnergyLosses.Loss?,
        // Evidence arriving later cannot rewrite already-emitted energy. Keep
        // the constraints known when a reservation was accepted, while every
        // new credit must satisfy all boundaries currently known for its time.
        val pauses: List<Pair<Long, Long>>,
    )

    private val losses = FastMoveEnergyLosses()
    private val reservations = EnumMap<ActivePokemonSide, MutableList<Reservation>>(ActivePokemonSide::class.java)
    private val appearanceBoundaries = EnumMap<ActivePokemonSide, TreeSet<Long>>(ActivePokemonSide::class.java)
    private val faintTimes = EnumMap<ActivePokemonSide, TreeSet<Long>>(ActivePokemonSide::class.java)
    private var hpFaintTimes: Map<ActivePokemonSide, Set<Long>> = emptyMap()
    private val chargedPauses = mutableListOf<Pause>()
    private val decisionPauses = mutableListOf<Pause>()
    private val phaseCues = TreeMap<Long, MutableList<TestimonyPayload>>()
    private val chargedHpCamera = ChargedHpCameraGuard()
    private var matchStart: Long? = null
    private var matchEnd: Long? = null

    fun observe(article: RealityArticle) {
        val at = article.monotonicTimeNanos ?: return
        losses.observe(article)
        chargedHpCamera.advanceTo(at)
        when (val payload = article.payload) {
            is ActiveHpBarMeasured -> chargedHpCamera.observeHp(article.id.value, at, payload.side.name,
                payload.barLeft, payload.barTop, payload.barRight, payload.barBottom,
                payload.sourceWidth, payload.sourceHeight,
                com.example.overdex.battle.observation.ChargedImpactHpSource.matches(article.sourceId.id))
            ChargeMoveUsedAnnounced -> chargedHpCamera.observeCharge(at)
            else -> Unit
        }
        when (val payload = article.payload) {
            MatchStarted -> matchStart = minOf(matchStart ?: at, at)
            is MatchEnded -> matchEnd = minOf(matchEnd ?: at, at)
            AttackIncoming, GetReadyWitnessed, ChargeMoveUsedAnnounced, is BattleDecisionTimerObserved -> {
                val cues = phaseCues.getOrPut(at) { mutableListOf() }
                if (payload !in cues) cues += payload
                rebuildPauses()
            }
            else -> Unit
        }
    }

    private fun rebuildPauses() {
        // An end cue can finish OCR before its start cue. Rebuild in source
        // order so that late delivery cannot extend an already completed QTE.
        chargedPauses.clear()
        decisionPauses.clear()
        for ((at, cues) in phaseCues) for (payload in cues) when (payload) {
            AttackIncoming, GetReadyWitnessed -> {
                if (chargedPauses.none { at >= it.start && at < it.end })
                    chargedPauses += Pause(at, add(at, CHARGED_MAX_PHASE_NANOS))
            }
            ChargeMoveUsedAnnounced -> {
                decisionPauses.lastOrNull { at >= it.start && at < it.end }?.end = at
                val phase = chargedPauses.lastOrNull { at >= it.start && at < it.end }
                    ?: Pause(at, at).also { chargedPauses += it }
                phase.end = add(at, CHARGED_IMPACT_TAIL_NANOS)
            }
            is BattleDecisionTimerObserved -> {
                val active = decisionPauses.lastOrNull { at >= it.start && at < it.end }
                val remaining = payload.secondsRemaining
                if (remaining == null) active?.end = at
                else if (remaining in 0..15) {
                    val end = add(at, (remaining + 1L) * 1_000_000_000L)
                    if (active == null) decisionPauses += Pause(at, end) else active.end = end
                }
            }
            else -> Unit
        }
    }

    /** A genuine appearance transition is a barrier; a request to scan is not. */
    fun appearanceStarted(side: ActivePokemonSide, at: Long) {
        chargedHpCamera.observeBoundary(at)
        appearanceBoundaries.getOrPut(side) { TreeSet() }.add(at)
    }

    fun fainted(side: ActivePokemonSide, at: Long) {
        chargedHpCamera.observeBoundary(at, includeImpactAtBoundary = true)
        faintTimes.getOrPut(side) { TreeSet() }.add(at)
    }

    fun reconcileHpFaints(times: Map<ActivePokemonSide, Set<Long>>) { hpFaintTimes = times }

    fun reserve(side: ActivePokemonSide, observedAt: Long, duration: Long): Boolean =
        reserveDecision(side, observedAt, duration) == ReservationDecision.RESERVED

    fun reserveDecision(side: ActivePokemonSide, observedAt: Long, duration: Long,
                        use: RealityArticle? = null, onSupport: (List<ArticleId>) -> Unit = {}): ReservationDecision {
        if (duration <= 0 || matchEnd?.let { observedAt >= it } == true) return ReservationDecision.REJECTED
        val lag = minOf(duration / 4, MAX_CAPTURE_LAG_NANOS)
        var earliestStart = subtract(subtract(observedAt, lag), duration)
        // Without GO or an appearance boundary, one in-flight completion may
        // precede the start of observation. Its full interval still excludes
        // overlapping credits; elapsed idle time never becomes a credit bank.
        matchStart?.let { earliestStart = maxOf(earliestStart, it) }
        appearanceBoundaries[side]?.floor(observedAt)?.let { earliestStart = maxOf(earliestStart, it) }
        // Neither side can generate Fast Move energy while a fainted opponent
        // has not yet been replaced. An unreadable entry keeps this unavailable.
        val faintPauses = ActivePokemonSide.entries.flatMap { faintedSide ->
            val times = faintTimes[faintedSide].orEmpty() + hpFaintTimes[faintedSide].orEmpty()
            times.map { it to appearanceBoundaries[faintedSide]?.higher(it) }
        }
        val closedFaintPauses = faintPauses.mapNotNull { (start, end) -> end?.let { start to it } }
        val openFaintPauses = faintPauses.filter { it.second == null }.map { it.first to Long.MAX_VALUE }
        val cameraPauses = chargedHpCamera.windows().map { it.first to add(it.last, 1L) }
        val knownPauses = ((chargedPauses + decisionPauses).map { it.start to it.end } + closedFaintPauses + cameraPauses)
            .sortedBy { it.first }
        // A delayed capture is not permission to reinterpret an observation
        // made during a known pause as an earlier completed attack.
        if (chargedHpCamera.isChargeImpact(observedAt) ||
            (chargedPauses + decisionPauses).any { observedAt >= it.start && observedAt < it.end } ||
            closedFaintPauses.any { (start, end) -> observedAt > start && observedAt < end })
            return ReservationDecision.REJECTED
        val accepted = reservations.getOrPut(side) { mutableListOf() }
        val candidate = Reservation(observedAt, duration, earliestStart, use?.let(losses::bracket), knownPauses)
        // Unknown vacancy is the only retryable timing failure. First establish
        // that GO, full cycles, known pauses and previously published credits
        // already permit this particular witnessed use. Deferral reserves no
        // energy and never converts a burst into a later attack.
        val adjustment = if (fitsSchedule(accepted, candidate)) null else
            pairedLosses(accepted, candidate) ?: return ReservationDecision.REJECTED
        val schedule = adjustment?.first ?: accepted
        val proposed = adjustment?.second ?: candidate
        if (adjustment != null && !fitsSchedule(schedule, proposed)) return ReservationDecision.REJECTED
        val withOpenFaints = proposed.copy(pauses = (knownPauses + openFaintPauses).sortedBy { it.first })
        if (openFaintPauses.any { (start, end) -> observedAt > start && observedAt < end } ||
            !fitsSchedule(schedule, withOpenFaints)) return ReservationDecision.DEFERRED_UNKNOWN_FAINT_END
        if (adjustment != null) {
            accepted.clear()
            accepted.addAll(schedule)
            onSupport(adjustment.third)
        }
        accepted += withOpenFaints
        return ReservationDecision.RESERVED
    }

    // Only the earlier receipt can be late. Never advance the later receipt,
    // count an orange fade, or spend unbounded idle time on a cluster of reads.
    private fun pairedLosses(accepted: List<Reservation>, candidate: Reservation):
        Triple<List<Reservation>, Reservation, List<ArticleId>>? {
        val ordered = (accepted + candidate).sortedBy { it.observedAt }
        val pairs = ordered.zipWithNext().filter { (a, b) ->
            (a === candidate || b === candidate) && a.duration == b.duration &&
                b.observedAt - a.observedAt in 1 until a.duration &&
                a.loss != null && b.loss != null && a.loss.after == b.loss.before &&
                a.loss.tick != b.loss.tick && a.loss.appearance == b.loss.appearance &&
                kotlin.math.abs(a.loss.columns - b.loss.columns) <= 2
        }
        val (first, second) = pairs.singleOrNull() ?: return null
        val a = requireNotNull(first.loss)
        val b = requireNotNull(second.loss)
        val earliestEnd = maxOf(add(a.beforeAt, 1), add(subtract(first.observedAt, first.duration), 1))
        val start = subtract(earliestEnd, first.duration)
        if (start >= first.earliestStart || matchStart?.let { start < it } == true ||
            appearanceBoundaries.values.any { it.higher(start)?.let { cut -> cut <= second.observedAt } == true } ||
            (first.pauses + second.pauses).any { (from, until) -> from < second.observedAt && until > start }) return null
        val adjusted = first.copy(earliestStart = start)
        return Triple(accepted.map { if (it === first) adjusted else it },
            if (first === candidate) adjusted else candidate, listOf(a.before, a.after, b.after, a.tick, b.tick))
    }

    private fun fitsSchedule(accepted: List<Reservation>, candidate: Reservation): Boolean {
        val ordered = (accepted + candidate).sortedBy { it.observedAt }
        var previousEnd: Long? = null
        for (use in ordered) {
            var start = maxOf(use.earliestStart, previousEnd ?: Long.MIN_VALUE)
            val latestStart = subtract(use.observedAt, use.duration)
            for ((pauseStart, pauseEnd) in use.pauses) {
                if (start >= pauseEnd) continue
                if (add(start, use.duration) <= pauseStart) break
                start = pauseEnd
            }
            if (start > latestStart) return false
            previousEnd = add(start, use.duration)
        }
        return true
    }

    private fun add(value: Long, delta: Long): Long =
        if (value > Long.MAX_VALUE - delta) Long.MAX_VALUE else value + delta

    private fun subtract(value: Long, delta: Long): Long =
        if (value < Long.MIN_VALUE + delta) Long.MIN_VALUE else value - delta

    private companion object {
        const val MAX_CAPTURE_LAG_NANOS = 250_000_000L
        // Match the existing observed-use charged-phase suppression window.
        const val CHARGED_MAX_PHASE_NANOS = 12_000_000_000L
        const val CHARGED_IMPACT_TAIL_NANOS = 750_000_000L
    }
}
