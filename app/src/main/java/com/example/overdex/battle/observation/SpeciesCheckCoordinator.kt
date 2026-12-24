package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.PlayerTeamSlotConfigured
import com.example.overdex.battle.custody.SpeciesCheckMeasured
import com.example.overdex.battle.reality.RealityArticle

/** Monotonic species checks with a measured latency target. Capture workers and OCR share this per-match state. */
class SpeciesCheckCoordinator(
    private val now: () -> Long = System::nanoTime,
    private val report: (SpeciesCheckMeasured, List<String>) -> Unit
) {
    data class Window(val id: Long, val openedAt: Long, val triggerAt: Long, val reason: String, val triggerId: String?)
    private data class AcceptedBadge(
        val window: Window, val capturedAt: Long, val cropId: String, val species: String, val nativeBadge: Boolean,
    )
    private data class State(
        var window: Window? = null,
        var nextRecoveryAt: Long = 0,
        var candidate: String? = null,
        val reads: MutableList<String> = mutableListOf(),
        var completed: Window? = null,
        var targetMissed: Boolean = false,
        var deliveredSpecies: String? = null,
        val recentWindows: LinkedHashMap<Long, Window> = linkedMapOf(),
        var latestAcceptedWindowOpenedAt: Long = Long.MIN_VALUE,
        var identityResolved: Boolean = false,
        var verifySince: Long? = null,
        var verifiedAt: Long? = null,
        var acceptedBadge: AcceptedBadge? = null,
    )
    private val states = ActivePokemonSide.entries.associateWith { State() }
    private var serial = 0L
    private var stopped = false
    private var playerBadge = PlayerBadgeReadPolicy()

    @Synchronized internal fun observePlayerBadgeCue(article: RealityArticle, selectedLead: PlayerTeamSlotConfigured? = null) {
        playerBadge.observe(article, selectedLead)
    }

    private fun resting(side: ActivePokemonSide) = side == ActivePokemonSide.PLAYER && playerBadge.resting(now())

    @Synchronized fun needsNativeBadge(side: ActivePokemonSide) = states.getValue(side).verifySince != null

    /** A replacement badge may already be accepted while its article is still queued. */
    @Synchronized internal fun allowsOpponentForm(species: String, at: Long): Boolean {
        val state = states.getValue(ActivePokemonSide.OPPONENT)
        if (state.verifySince != null) return false
        val badge = state.acceptedBadge ?: return true
        return !badge.nativeBadge || badge.capturedAt < at || badge.species.equals(species, ignoreCase = true)
    }

    @Synchronized fun confirmedVerification(side: ActivePokemonSide, at: Long) = states.getValue(side).verifiedAt == at

    /** Independent suspicion. Keep the read side-local and keep trying when a camera hides its badge. */
    @Synchronized fun verifyAppearance(side: ActivePokemonSide, reason: String, source: String?, at: Long) {
        if (stopped || at < 0L) return
        val state = states.getValue(side)
        if ((state.acceptedBadge?.takeIf { it.nativeBadge }?.capturedAt ?: Long.MIN_VALUE) >= at) return
        if (side == ActivePokemonSide.PLAYER) playerBadge.changed(at)
        if (state.verifySince != null) {
            state.verifySince = maxOf(state.verifySince!!, at)
            return
        }
        state.verifySince = at
        state.identityResolved = false
        request(side, reason, source, at)
    }

    @Synchronized fun request(side: ActivePokemonSide, reason: String, triggerId: String?, triggerAt: Long = now()) {
        if (stopped) return
        val state = states.getValue(side)
        if (side == ActivePokemonSide.PLAYER && reason in PLAYER_IDENTITY_CHANGE_REASONS) {
            playerBadge.changed(triggerAt)
        }
        if (resting(side)) return
        if (reason == "RECOVERY" && state.identityResolved && !(side == ActivePokemonSide.PLAYER && playerBadge.requiresRecheck())) return
        if (reason == "ENTRY" && !triggerId.isNullOrBlank() && triggerAt >= 0L) {
            val badge = state.acceptedBadge?.takeIf { triggerAt < it.capturedAt && it.capturedAt <= now() }
            if (badge != null) {
                // A native badge already captured after this delayed entry cue
                // has completed its assignment. This is scheduling coverage,
                // not another identity or permission to retire a newer check.
                emit(side, badge.window.copy(triggerAt = triggerAt, reason = reason, triggerId = triggerId),
                    "COVERED", badge.species, listOf(triggerId, badge.cropId).distinct())
                return
            }
        }
        reportMissedTarget(side, state)
        if (state.window != null) {
            // A lifecycle cue supersedes an unrelated recovery/countdown check.
            // Several independent witnesses commonly report the same entry in
            // quick succession (announcement, cry, inferred switch). Keep the
            // first lifecycle window so OCR already running for a valid badge
            // crop cannot be invalidated by the supporting cue that follows it.
            if (reason !in LIFECYCLE_REASONS || triggerId != null && state.window?.triggerId == triggerId && state.window?.reason == reason) return
            if (state.window?.reason in LIFECYCLE_REASONS && reason !in VERIFICATION_REASONS) return
            val superseded = state.window!!
            emit(side, superseded, "SUPERSEDED", null, listOfNotNull(superseded.triggerId))
            state.recentWindows.remove(superseded.id)
        }
        val window = Window(++serial, now(), triggerAt, reason, triggerId)
        if (reason in setOf("ENTRY", "SWITCH", "FAINT")) state.identityResolved = false
        state.window = window
        state.recentWindows[window.id] = window
        while (state.recentWindows.size > MAX_RETAINED_WINDOWS) {
            state.recentWindows.remove(state.recentWindows.keys.first())
        }
        state.targetMissed = false
        state.candidate = null
        state.reads.clear()
        emit(side, window, "OPENED", null, listOfNotNull(triggerId))
    }

    @Synchronized fun captureEnabled(side: ActivePokemonSide): Boolean {
        if (stopped || resting(side)) return false
        val state = states.getValue(side)
        reportMissedTarget(side, state)
        // Unknown appearances retain recovery. A confirmed appearance rests until a real cue.
        if ((!state.identityResolved || side == ActivePokemonSide.PLAYER && playerBadge.requiresRecheck()) && state.window == null && now() >= state.nextRecoveryAt) request(side, "RECOVERY", null)
        return state.window != null
    }

    @Synchronized fun windowFor(side: ActivePokemonSide, capturedAt: Long): Window? {
        if (resting(side)) return null
        val state = states.getValue(side)
        reportMissedTarget(side, state)
        return state.window?.takeIf { capturedAt >= it.openedAt }
    }

    /** Raw entry evidence may arrive after OCR closes the check. Select by its
     * immutable capture clock; never reopen a species read or extend its deadline. */
    @Synchronized internal fun opponentEntryEvidenceWindowAt(capturedAt: Long): Window? {
        if (stopped) return null
        return states.getValue(ActivePokemonSide.OPPONENT).recentWindows.values
            .lastOrNull { capturedAt >= it.openedAt }
            ?.takeIf { capturedAt - it.openedAt <= TARGET_NANOS }
    }

    /** Two agreeing, distinct source frames; raw contradictory reads remain separate testimony. */
    @Synchronized fun read(side: ActivePokemonSide, windowId: Long, species: String?, cropId: String): List<String>? {
        if (stopped) return null
        val state = states.getValue(side)
        reportMissedTarget(side, state)
        val window = state.window?.takeIf { it.id == windowId } ?: return null
        if (state.verifySince != null) return null
        if (species == null) { state.candidate = null; state.reads.clear(); return null }
        if (state.candidate != species) {
            if (state.candidate != null) emit(side, window, "DISAGREEMENT", species, state.reads + cropId)
            state.candidate = species
            state.reads.clear()
        }
        if (cropId !in state.reads) state.reads += cropId
        if (state.reads.size < 2) return null
        val refs = listOfNotNull(window.triggerId) + state.reads
        state.window = null
        state.nextRecoveryAt = now() + RECOVERY_INTERVAL_NANOS
        state.completed = window
        state.latestAcceptedWindowOpenedAt = window.openedAt
        state.deliveredSpecies = species
        state.identityResolved = true
        emit(side, window, "CONFIRMED", species, refs)
        return refs
    }

    /** Accepts one high-confidence, purpose-specific badge read for live presentation. */
    @Synchronized fun acceptImmediate(
        side: ActivePokemonSide,
        windowId: Long,
        species: String,
        cropId: String,
        capturedAtMonotonicTimeNanos: Long? = null,
        nativeBadge: Boolean = false,
        trustedPlayerName: Boolean = true,
    ): List<String>? {
        if (stopped) return null
        val state = states.getValue(side)
        val window = state.recentWindows[windowId] ?: return null
        val capturedAt = capturedAtMonotonicTimeNanos ?: now()
        val since = state.verifySince
        if (since != null && (!nativeBadge || capturedAtMonotonicTimeNanos == null || capturedAt < since)) return null
        if (capturedAt < window.openedAt ||
            capturedAt - window.openedAt > MAX_WINDOW_NANOS ||
            window.openedAt < state.latestAcceptedWindowOpenedAt
        ) return null
        val refs = listOfNotNull(window.triggerId) + cropId
        if (state.window?.id == windowId || since != null && capturedAt >= since) state.window = null
        state.nextRecoveryAt = now() + RECOVERY_INTERVAL_NANOS
        state.completed = window
        state.latestAcceptedWindowOpenedAt = window.openedAt
        state.deliveredSpecies = species
        // Earlier preserved OCR may finish during a replacement's newer check.
        // Its historical acceptance must not retire that unresolved appearance's recovery.
        if (state.window == null) {
            state.identityResolved = true
            if (side == ActivePokemonSide.PLAYER && nativeBadge && trustedPlayerName && capturedAtMonotonicTimeNanos != null)
                playerBadge.badge(species, capturedAt)
            if (since != null) state.verifiedAt = capturedAt
            state.verifySince = null
        }
        state.candidate = species
        state.reads.clear()
        state.reads += cropId
        // Legacy callers may use completion time for eligibility, but only an
        // explicit source-frame clock can cover another delayed entry request.
        if (capturedAtMonotonicTimeNanos != null && capturedAt in 0L..now() &&
            cropId.isNotBlank() && species.isNotBlank() &&
            capturedAt > (state.acceptedBadge?.capturedAt ?: Long.MIN_VALUE)) {
            state.acceptedBadge = AcceptedBadge(window, capturedAt, cropId, species, nativeBadge)
        }
        emit(side, window, "CONFIRMED", species, refs)
        return refs
    }

    /** Called after the identity article updates presentation, including repeated confirmations. */
    @Synchronized fun delivered(side: ActivePokemonSide, species: String, articleId: String) {
        val state = states.getValue(side)
        val window = state.completed?.takeIf { state.deliveredSpecies == species } ?: return
        emit(side, window, "IDENTITY_DELIVERED", species, listOf(articleId))
        state.completed = null
    }

    @Synchronized fun isChecking(side: ActivePokemonSide): Boolean = states.getValue(side).window != null

    /** A recovery timer is not evidence that navigation has reached a battlefield. */
    @Synchronized fun hasBattleCue(side: ActivePokemonSide): Boolean {
        if (stopped) return false
        val window = states.getValue(side).window ?: return false
        return window.reason in BATTLE_CUE_REASONS && now() - window.openedAt in 0 until MAX_WINDOW_NANOS
    }

    /** Skip leftover crops from a confirmed/superseded check before native OCR starts. */
    @Synchronized fun needsReading(side: ActivePokemonSide, windowId: Long, capturedAt: Long): Boolean {
        if (stopped || resting(side)) return false
        val state = states.getValue(side)
        val window = state.recentWindows[windowId] ?: return false
        return window.openedAt > state.latestAcceptedWindowOpenedAt &&
            capturedAt - window.openedAt in 0..MAX_WINDOW_NANOS
    }

    @Synchronized fun isStopped(): Boolean = stopped

    @Synchronized fun tick() { states.forEach { (side, state) -> reportMissedTarget(side, state) } }

    /**
     * Closes only the current attempt's incomplete work. The Match and its
     * earlier testimony remain intact, and later Team Select cues may open new
     * windows in the same field session.
     */
    @Synchronized fun restartObservationAttempt() {
        if (stopped) return
        playerBadge = PlayerBadgeReadPolicy()
        states.forEach { (side, state) ->
            state.window?.let { emit(side, it, "RESTARTED", state.candidate, listOfNotNull(it.triggerId) + state.reads) }
            state.window = null
            state.nextRecoveryAt = 0L
            state.candidate = null
            state.reads.clear()
            state.completed = null
            state.targetMissed = false
            state.deliveredSpecies = null
            state.recentWindows.clear()
            state.latestAcceptedWindowOpenedAt = Long.MIN_VALUE
            state.identityResolved = false
            state.acceptedBadge = null
            state.verifySince = null
            state.verifiedAt = null
        }
    }

    @Synchronized fun stop() {
        stopped = true
        states.forEach { (side, state) ->
            state.window?.let { emit(side, it, "STOPPED", null, listOfNotNull(it.triggerId)) }
            state.window = null
            state.acceptedBadge = null
        }
    }
    private fun reportMissedTarget(side: ActivePokemonSide, state: State) {
        val window = state.window ?: return
        val elapsed = now() - window.openedAt
        if (!state.targetMissed && elapsed >= TARGET_NANOS) {
            emit(side, window, "TIMED_OUT", state.candidate, listOfNotNull(window.triggerId) + state.reads)
            // Keep collecting briefly after the latency target. This preserves
            // a late second agreeing read without leaving stale OCR active for
            // the rest of the match.
            state.targetMissed = true
        }
        if (elapsed >= MAX_WINDOW_NANOS) {
            emit(side, window, "EXPIRED", state.candidate, listOfNotNull(window.triggerId) + state.reads)
            state.window = null
            state.candidate = null
            state.reads.clear()
            state.nextRecoveryAt = if (state.verifySince == null) now() + RECOVERY_INTERVAL_NANOS else now()
        }
    }
    private fun emit(side: ActivePokemonSide, window: Window, status: String, species: String?, refs: List<String>) {
        report(SpeciesCheckMeasured(side, window.id, status, window.reason, window.triggerAt,
            (now() - window.triggerAt).coerceAtLeast(0), TARGET_NANOS, species), refs)
    }
    companion object {
        const val TARGET_NANOS = 1_500_000_000L
        const val MAX_WINDOW_NANOS = 3_000_000_000L
        const val SAMPLE_INTERVAL_NANOS = 150_000_000L
        const val RECOVERY_INTERVAL_NANOS = 5_000_000_000L
        const val MAX_RETAINED_WINDOWS = 8
        internal val VERIFICATION_REASONS = setOf("BALL_DECREASE", "DEPARTURE", "HP_CONTRADICTION")
        private val PLAYER_IDENTITY_CHANGE_REASONS = VERIFICATION_REASONS + setOf("SWITCH", "FAINT")
        private val LIFECYCLE_REASONS = VERIFICATION_REASONS + setOf("ENTRY", "SWITCH", "FAINT", "CRY", "MATCH_START", "CHARGE", "QTE")
        private val BATTLE_CUE_REASONS = LIFECYCLE_REASONS + setOf("VS", "COUNTDOWN")
    }
}
