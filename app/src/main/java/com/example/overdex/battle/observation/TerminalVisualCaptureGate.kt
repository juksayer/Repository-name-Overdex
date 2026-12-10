package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.*
import com.example.overdex.battle.inference.FastMoveUseEvidence
import com.example.overdex.battle.reality.RealityArticle

/** Attention reasons only. None asserts a disappearance, a zero bar, or a knockout. */
enum class TerminalVisualTrigger {
    LOW_HP_TRANSITION, FAST_MOVE_WITH_LOW_HP, INDEPENDENT_IMPACT_WITH_LOW_HP,
    CHARGED_IMPACT, CHARGED_RETURN, DEPARTURE, PLAYER_QTE_PROGRESS, COMPLETE_BAR_DAMAGE_HINT, FRAME_COLOR_HINT,
}

internal data class TerminalVisualCaptureWindow(
    val id: Long, val side: ActivePokemonSide, val trigger: TerminalVisualTrigger,
    val from: Long, val until: Long, val evidenceReferences: List<String> = emptyList(),
)

internal data class TerminalVisualCaptureTicket(
    val windowId: Long, val side: ActivePokemonSide, val sourceAt: Long,
)

/** Scheduling context only: the requested recipient need not yet be visible in this territory. */
internal data class TerminalParticleAssignment(
    val side: ActivePokemonSide, val phaseAt: Long, val until: Long,
    val evidenceReferences: List<String>,
)

internal data class TerminalVisualCapturedSequence(
    val payload: TerminalVisualSequenceCaptured,
    val perceivedAt: Long,
    val evidenceReferences: List<String>,
)

/**
 * Bounded raw-image attention. A fresh event can request one fixed three-second
 * window, or one longer fixed QTE budget; repeated readings never move its end. Low HP is an attention hint,
 * not a faint conclusion. No bitmap, sprite classifier, or frame queue lives here.
 */
class TerminalVisualCaptureGate(private val now: () -> Long = System::nanoTime) {
    private data class Hp(val at: Long, val fraction: Float, val articleId: String)
    private data class Charge(val recipient: ActivePokemonSide, val at: Long, val articleId: String?,
        val impactAt: Long? = null, val impactArticleId: String? = null, val returnedAt: Long? = null,
        val qteAt: Long? = null, val qteArticleId: String? = null, val promptPixelsUntil: Long? = null)
    private data class Frame(
        val at: Long, var wallTime: Long? = null, var finished: Boolean = false,
        var preserved: Boolean = false, var articleId: String? = null,
    )
    private data class Window(
        val id: Long, val side: ActivePokemonSide, val trigger: TerminalVisualTrigger,
        val from: Long, val until: Long, val refs: List<String>,
        val interval: Long = FRAME_INTERVAL_NANOS, val limit: Int = MAX_FRAMES,
        val frames: MutableList<Frame> = mutableListOf(), var closed: Boolean = false,
    )
    private var playerBurst: TerminalParticleAssignment? = null
    private var playerSurvivedAt = Long.MIN_VALUE
    private var playerShieldCount: Pair<Long, Int>? = null
    private var playerOrangeAt: Long? = null
    private var playerColorAt = Long.MIN_VALUE

    private val windows = linkedMapOf<Long, Window>()
    private val lowHp = mutableMapOf<ActivePokemonSide, Hp>()
    private val latestHpAt = mutableMapOf<ActivePokemonSide, Long>()
    private val latestIdentity = mutableMapOf<ActivePokemonSide, Pair<Long, String>>()
    private val cooldownUntil = mutableMapOf<ActivePokemonSide, Long>()
    private val boundaries = mutableMapOf<ActivePokemonSide, Long>()
    private val triggerKeys = linkedSetOf<String>()
    private var nextId = 0L
    private var accepting = false
    private var sessionAt = Long.MIN_VALUE
    private var lifecycleAt = Long.MIN_VALUE
    private var charge: Charge? = null
    private var latestUsedAt = Long.MIN_VALUE
    private var dimensions: Pair<Int, Int>? = null
    private var dimensionsAt = Long.MIN_VALUE

    @Synchronized fun beginSession(at: Long = now()) {
        windows.clear(); lowHp.clear(); latestHpAt.clear(); latestIdentity.clear()
        cooldownUntil.clear(); boundaries.clear(); triggerKeys.clear()
        charge = null
        playerBurst = null; playerSurvivedAt = Long.MIN_VALUE; playerShieldCount = null; playerOrangeAt = null; playerColorAt = Long.MIN_VALUE
        latestUsedAt = Long.MIN_VALUE
        dimensions = null; dimensionsAt = Long.MIN_VALUE
        accepting = true; sessionAt = at; lifecycleAt = at
    }

    @Synchronized fun endSession() {
        accepting = false
        windows.values.forEach { it.closed = true }
        lowHp.clear()
        charge = null; playerBurst = null
    }

    /** External cues must carry their original source clock and supporting article IDs. */
    @Synchronized fun request(
        side: ActivePokemonSide, trigger: TerminalVisualTrigger, sourceAt: Long,
        evidenceReferences: List<String> = emptyList(),
    ): Boolean = requestInternal(side, trigger, sourceAt, evidenceReferences, false)

    private fun requestInternal(side: ActivePokemonSide, trigger: TerminalVisualTrigger, sourceAt: Long,
        evidenceReferences: List<String>, validatedFrame: Boolean): Boolean {
        expire()
        if (!accepting || !triggerFresh(sourceAt) || sourceAt < sessionAt ||
            sourceAt <= (boundaries[side] ?: Long.MIN_VALUE)) return false
        if (trigger == TerminalVisualTrigger.FRAME_COLOR_HINT && !validatedFrame) return false
        // Return has one owned-phase budget and must use the checked helper.
        if (trigger == TerminalVisualTrigger.CHARGED_RETURN || trigger == TerminalVisualTrigger.PLAYER_QTE_PROGRESS) return false
        if (trigger == TerminalVisualTrigger.CHARGED_IMPACT &&
            (charge?.qteAt != null || charge?.recipient != side || charge?.impactAt != sourceAt ||
                charge?.impactArticleId?.let { it in evidenceReferences } != true)) return false
        val hp = lowHp[side]?.takeIf { sourceAt - it.at in 0..LOW_HP_FRESH_NANOS }
        if (trigger in LOW_HP_REQUIRED && hp == null) return false
        val refs = (evidenceReferences + listOfNotNull(hp?.articleId)).filter { it.isNotBlank() }.distinct()
        // These direct callbacks precede Article publication. Their later
        // crops are evidence; do not invent an Article ID for the cue.
        if (refs.isEmpty() && trigger !in setOf(TerminalVisualTrigger.DEPARTURE, TerminalVisualTrigger.FRAME_COLOR_HINT)) return false
        val key = "$side:$trigger:${evidenceReferences.sorted().joinToString(",").ifEmpty { sourceAt.toString() }}"
        if (!triggerKeys.add(key)) return false
        while (triggerKeys.size > 128) triggerKeys.remove(triggerKeys.first())
        if (side == player) when (trigger) {
            TerminalVisualTrigger.CHARGED_IMPACT -> armPlayerBurst(sourceAt, refs, 2 * WINDOW_NANOS)
            TerminalVisualTrigger.LOW_HP_TRANSITION, TerminalVisualTrigger.FAST_MOVE_WITH_LOW_HP,
            TerminalVisualTrigger.INDEPENDENT_IMPACT_WITH_LOW_HP -> armPlayerBurst(sourceAt, refs)
            else -> Unit
        }
        if (windows.values.any { it.side == side && !it.closed } ||
            sourceAt < (cooldownUntil[side] ?: Long.MIN_VALUE)) return false
        openWindow(side, trigger, sourceAt, refs)
        return true
    }

    /** Accepted complete-bar measurement can schedule work before Timeline publication. */
    @Synchronized internal fun requestFrameColorHint(payload: CompleteHpBarObserved, sourceAt: Long): Boolean {
        if (now() - sourceAt !in 0..MAX_SOURCE_AGE_NANOS) return false
        val orange = isCompleteBarAttentionHint(payload)
        if (payload.side == player && accepting && sourceAt >= sessionAt &&
            sourceAt > (boundaries[player] ?: Long.MIN_VALUE)) observePlayerOrange(sourceAt, orange, emptyList())
        if (!orange) return false
        return requestInternal(payload.side, TerminalVisualTrigger.FRAME_COLOR_HINT, sourceAt, emptyList(), true)
    }

    private fun observePlayerOrange(at: Long, orange: Boolean, refs: List<String>) {
        if (at <= playerColorAt) return
        playerColorAt = at
        val previous = playerOrangeAt
        // Adjacent readings of the same orange episode are not a fresh trigger.
        playerOrangeAt = if (orange) at else null
        if (orange && (previous == null || at - previous > LOW_HP_FRESH_NANOS)) armPlayerBurst(at, refs)
    }

    private fun armPlayerBurst(at: Long, refs: List<String>, duration: Long = WINDOW_NANOS) {
        if (!accepting || !triggerFresh(at) || at < sessionAt ||
            at <= maxOf(playerSurvivedAt, boundaries[player] ?: Long.MIN_VALUE)) return
        val current = playerBurst
        if (current != null && (at < current.phaseAt ||
                (at < current.until && duration == WINDOW_NANOS))) return
        playerBurst = TerminalParticleAssignment(player, at, at + duration, refs)
    }

    private fun retirePlayerBurst(at: Long) {
        if (!accepting || at < sessionAt || at > now()) return
        playerSurvivedAt = maxOf(playerSurvivedAt, at)
        if (playerBurst?.let { it.phaseAt <= at } == true) playerBurst = null
    }

    /** New measurement only; existing visual and appearance readers keep their own budgets. */
    @Synchronized internal fun scanPlayerWhiteCore(at: Long): Boolean =
        accepting && fresh(at) && playerBurst?.let { at in it.phaseAt until it.until } == true

    private fun openWindow(side: ActivePokemonSide, trigger: TerminalVisualTrigger, sourceAt: Long, refs: List<String>,
        duration: Long = WINDOW_NANOS, interval: Long = FRAME_INTERVAL_NANOS, limit: Int = MAX_FRAMES) {
        val window = Window(++nextId, side, trigger, sourceAt, sourceAt + duration, refs, interval, limit)
        windows[window.id] = window
        cooldownUntil[side] = window.until + COOLDOWN_NANOS
        // Pending publication is bounded too. Raw crop testimony remains in custody.
        while (windows.size > 8) windows.remove(windows.keys.first())
    }

    @Synchronized internal fun takeFrame(side: ActivePokemonSide, sourceAt: Long): TerminalVisualCaptureTicket? {
        expire()
        if (!accepting || !fresh(sourceAt)) return null
        val window = windows.values.lastOrNull { it.side == side && !it.closed } ?: return null
        if (sourceAt !in window.from until window.until || window.frames.size >= window.limit ||
            window.frames.lastOrNull()?.let { sourceAt - it.at < window.interval } == true) return null
        window.frames += Frame(sourceAt)
        if (window.frames.size == window.limit) window.closed = true
        return TerminalVisualCaptureTicket(window.id, side, sourceAt)
    }

    @Synchronized internal fun isCapturing(side: ActivePokemonSide): Boolean {
        expire()
        return accepting && windows.values.any { it.side == side && !it.closed }
    }

    @Synchronized internal fun captureWindow(side: ActivePokemonSide): TerminalVisualCaptureWindow? {
        expire()
        if (!accepting) return null
        return windows.values.lastOrNull { it.side == side && !it.closed }?.let {
            TerminalVisualCaptureWindow(it.id, it.side, it.trigger, it.from, it.until, it.refs)
        }
    }

    /**
     * Cheap measurements have their own cadence, independent of PNG attempt quotas.
     * Preparation permits observing the transition before delayed Used testimony.
     * All observations remain neutral; this assignment is not proof of impact.
     */
    @Synchronized internal fun particleAssignment(): TerminalParticleAssignment? {
        if (!accepting) return null
        val phase = charge
        if (phase != null) {
            val until = chargeDeadline(phase)
            if (now() in phase.at until until) return TerminalParticleAssignment(phase.recipient, phase.at, until,
                listOfNotNull(phase.articleId, phase.qteArticleId, phase.impactArticleId).distinct())
        }
        expire()
        playerBurst?.takeIf { now() in it.phaseAt until it.until }?.let { return it }
        // Reuse the bounded low-HP/departure assignment and the same frame
        // feed. A measured visual sequence is not itself a faint or a switch.
        val window = windows.values.lastOrNull {
            !it.closed && now() in it.from until it.until && it.trigger in PARTICLE_WINDOW_TRIGGERS
        } ?: return null
        return TerminalParticleAssignment(window.side, window.from, window.until, window.refs)
    }

    /** Exclude pre-release charge effects, a retired appearance and stale clearance. */
    @Synchronized internal fun allowsDepartureBurst(window: TerminalParticleAssignment, startedAt: Long,
        clearedAt: Long): Boolean {
        if (!accepting || !fresh(clearedAt) || startedAt !in window.phaseAt until clearedAt ||
            clearedAt >= window.until || startedAt < sessionAt ||
            startedAt <= (boundaries[window.side] ?: Long.MIN_VALUE)) return false
        val phase = charge?.takeIf { startedAt < chargeDeadline(it) && clearedAt >= it.at } ?: return true
        return phase.recipient == window.side && phase.impactAt?.let { startedAt >= it } == true
    }

    private fun chargeDeadline(phase: Charge): Long = minOf(
        phase.at + MAX_CHARGE_PHASE_NANOS,
        phase.promptPixelsUntil ?: Long.MAX_VALUE,
        phase.qteAt?.plus(QTE_WINDOW_NANOS) ?: Long.MAX_VALUE,
        phase.impactAt?.plus(2 * WINDOW_NANOS) ?: Long.MAX_VALUE,
    )

    /** A new coordinate space retires all older attention; old frames cannot change it back. */
    @Synchronized internal fun observeDimensions(width: Int, height: Int, sourceAt: Long): Boolean {
        if (width <= 0 || height <= 0 || !accepting || sourceAt < sessionAt || sourceAt > now()) return false
        val size = width to height
        if (sourceAt < dimensionsAt) return size == dimensions
        dimensionsAt = sourceAt
        if (dimensions != null && dimensions != size) {
            windows.values.forEach { it.closed = true }
            lowHp.clear(); charge = null; playerBurst = null; playerOrangeAt = null
            ActivePokemonSide.entries.forEach { boundaries[it] = maxOf(boundaries[it] ?: Long.MIN_VALUE, sourceAt) }
            latestUsedAt = maxOf(latestUsedAt, sourceAt)
        }
        dimensions = size
        return true
    }

    /** Trusted, match-owned early text. Only raw-image attention; no hit or faint assertion. */
    @Synchronized internal fun prepare(cue: AcceptedChargeCaptureCue): Boolean {
        val at = cue.capturedAtNanos
        if (!accepting || cue.cropArticleId.isBlank() || at < sessionAt || at < 0L ||
            cue.recognizedAtNanos < at || cue.recognizedAtNanos > now() ||
            boundaries.values.any { at <= it }) return false
        if (cue.kind != AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS) {
            return preparePhase(if (cue.kind == AcceptedChargeCaptureCueKind.GET_READY) opponent else player,
                at, cue.cropArticleId)
        }
        expire()
        if (now() - at !in 0 until QTE_WINDOW_NANOS || at <= latestUsedAt) return false
        val current = charge
        if (current != null && at < current.at) return false
        // Repeated grades share one phase even after that budget expires. Only
        // a later independently owned phase or a grade after its Used can rearm.
        if (current?.qteAt != null && (current.impactAt == null || at <= current.impactAt)) return false
        retireQte()
        windows.values.filter { it.side == opponent && !it.closed }.forEach { it.closed = true }
        val preparation = current?.takeIf { it.recipient == opponent && it.impactAt == null &&
            it.qteAt == null && at - it.at in 0..MAX_CHARGE_PHASE_NANOS }
        charge = Charge(opponent, preparation?.at ?: at,
            preparation?.articleId ?: cue.cropArticleId,
            qteAt = at, qteArticleId = cue.cropArticleId)
        val refs = listOfNotNull(charge?.articleId, cue.cropArticleId).distinct()
        openWindow(opponent, TerminalVisualTrigger.PLAYER_QTE_PROGRESS, at, refs,
            QTE_WINDOW_NANOS, QTE_FRAME_INTERVAL_NANOS, QTE_MAX_FRAMES)
        return true
    }

    /** Pixel scheduling hint only. Later OCR supplies the actual grade and move evidence. */
    @Synchronized internal fun preparePlayerGradeVisualHint(at: Long): Boolean {
        if (!accepting || !fresh(at) || at <= latestUsedAt ||
            at <= (boundaries[opponent] ?: Long.MIN_VALUE) ||
            charge?.let { at <= it.at || it.recipient == opponent && it.impactAt == null } == true) return false
        retireQte()
        windows.values.filter { it.side == opponent && !it.closed }.forEach { it.closed = true }
        charge = Charge(opponent, at, null, qteAt = at)
        openWindow(opponent, TerminalVisualTrigger.PLAYER_QTE_PROGRESS, at, emptyList(),
            QTE_WINDOW_NANOS, QTE_FRAME_INTERVAL_NANOS, QTE_MAX_FRAMES)
        return true
    }

    /** Native prompt pixels arm player-side sampling without publishing shield or attack testimony. */
    @Synchronized internal fun prepareReceivingPromptVisualHint(at: Long): Boolean =
        fresh(at) && preparePhase(player, at, null)

    private fun retireQte() {
        windows.values.filter { it.trigger == TerminalVisualTrigger.PLAYER_QTE_PROGRESS }.forEach { it.closed = true }
    }

    private fun preparePhase(recipient: ActivePokemonSide, at: Long, articleId: String?): Boolean {
        val current = charge
        if (!accepting || now() - at !in 0..MAX_CHARGE_PHASE_NANOS || at < sessionAt ||
            boundaries.values.any { at <= it }) return false
        if (recipient == player && articleId != null && current?.promptPixelsUntil != null && current.articleId == null &&
            now() < chargeDeadline(current) &&
            at in (current.at - 120_000_000L) until (current.impactAt ?: chargeDeadline(current))) {
            charge = current.copy(articleId = articleId)
            return true
        }
        if (at <= latestUsedAt) return false
        if (current != null && at <= current.at) return false
        if (current?.recipient == recipient && at <= (current.promptPixelsUntil ?: current.at + MAX_CHARGE_PHASE_NANOS)) {
            if (current.qteAt != null && at <= current.qteAt) return false
            if (current.impactAt != null && at - current.impactAt < WINDOW_NANOS + COOLDOWN_NANOS) return false
            if (current.qteAt == null && current.impactAt == null) return false
        }
        retireQte()
        charge = Charge(recipient, at, articleId,
            promptPixelsUntil = if (articleId == null) at + ChargedImpactHpWatchPolicy.PREPARATION_WINDOW_NANOS else null)
        return true
    }

    /**
     * One measured return transition may replace the impact window with a fixed
     * tail. It cites the same owned phase and can end no later than impact+6s.
     * Repeated normal frames cannot spend another return or extend that tail.
     */
    @Synchronized fun requestChargedReturn(side: ActivePokemonSide, sourceAt: Long): Boolean {
        val current = charge?.takeIf { it.recipient == side } ?: return false
        if (current.qteAt != null) return false
        val impactAt = current.impactAt ?: return false
        if (!accepting || !fresh(sourceAt) || sourceAt < sessionAt || current.returnedAt != null ||
            sourceAt <= (boundaries[side] ?: Long.MIN_VALUE) || sourceAt - impactAt !in 0..WINDOW_NANOS) return false
        charge = current.copy(returnedAt = sourceAt)
        windows.values.filter { it.side == side && !it.closed }.forEach { it.closed = true }
        openWindow(side, TerminalVisualTrigger.CHARGED_RETURN, sourceAt,
            listOfNotNull(current.articleId, requireNotNull(current.impactArticleId)))
        return true
    }

    /** A failed or obscured attempt consumes its cadence slot, never becomes an absent sprite. */
    @Synchronized internal fun finishFrame(ticket: TerminalVisualCaptureTicket, wallTime: Long, preserved: Boolean) {
        val frame = windows[ticket.windowId]?.frames?.firstOrNull { it.at == ticket.sourceAt } ?: return
        frame.wallTime = wallTime; frame.preserved = preserved; frame.finished = true
    }

    /** Called only for this sampler's actual CropCaptured articles, after normal publication. */
    @Synchronized internal fun published(side: ActivePokemonSide, sourceAt: Long, articleId: String) {
        windows.values.lastOrNull { it.side == side && it.frames.any { frame -> frame.at == sourceAt } }
            ?.frames?.firstOrNull { it.at == sourceAt }?.articleId = articleId
    }

    @Synchronized internal fun drainCompleted(force: Boolean = false): List<TerminalVisualCapturedSequence> {
        expire()
        val complete = mutableListOf<TerminalVisualCapturedSequence>()
        val iterator = windows.iterator()
        while (iterator.hasNext()) {
            val (_, window) = iterator.next()
            if (!window.closed) continue
            val pending = window.frames.any { !it.finished || (it.preserved && it.articleId == null) }
            if (pending && !force && now() < window.until + PUBLICATION_GRACE_NANOS) continue
            val actual = window.frames.filter { it.finished && it.preserved && it.articleId != null }.sortedBy { it.at }
            if (actual.isNotEmpty()) complete += TerminalVisualCapturedSequence(
                TerminalVisualSequenceCaptured(window.side, window.trigger.name, actual.first().at, actual.last().at, actual.size),
                requireNotNull(actual.last().wallTime),
                (window.refs + actual.map { requireNotNull(it.articleId) }).distinct(),
            )
            iterator.remove()
        }
        return complete
    }

    /** Source-ordered HP/identity context; archived conclusions cannot arm capture. */
    @Synchronized internal fun observe(article: RealityArticle) {
        val at = article.monotonicTimeNanos ?: return
        when (val payload = article.payload) {
            ScreenIgnoredByUser, ObservationSessionStoppedByUser, is MatchEnded -> if (at >= lifecycleAt) {
                lifecycleAt = at
                endSession()
            }
            ObservationRestartedByUser -> if (at >= lifecycleAt && triggerFresh(at)) beginSession(maxOf(at, now()))
            MatchStarted -> if (!accepting && at > lifecycleAt && triggerFresh(at)) beginSession(at)
            is PlayerChargeButtonTouchWitnessed -> {
                if (article.sourceId.id == "PLAYER_CHARGE_BUTTON_TOUCH_WITNESS" && payload.slot in 1..2)
                    preparePhase(opponent, at, article.id.value)
            }
            GetReadyWitnessed, AttackIncoming -> {
                preparePhase(if (payload == GetReadyWitnessed) opponent else player, at, article.id.value)
            }
            ChargeMoveUsedAnnounced -> {
                if (!accepting || at < sessionAt || at > now()) return
                latestUsedAt = maxOf(latestUsedAt, at)
                val current = charge ?: return
                if (at - current.at !in 0..MAX_CHARGE_PHASE_NANOS || current.impactAt != null ||
                    current.qteAt?.let { at < it } == true) return
                charge = current.copy(impactAt = at, impactArticleId = article.id.value)
                // Early QTE capture already owns its whole budget; delayed Used
                // adds phase closure without stacking or extending image work.
                if (current.qteAt != null || !triggerFresh(at)) return
                request(current.recipient, TerminalVisualTrigger.CHARGED_IMPACT, at,
                    listOfNotNull(current.articleId, article.id.value))
            }
            is RawTestimony -> if (article.sourceId.id == "QTE_PROGRESS_TEXT_WITNESS" &&
                payload.ocr == null && isPlayerQteGradeText(payload.data as? String ?: "") && !article.evidenceReferences.isNullOrEmpty()) {
                prepare(AcceptedChargeCaptureCue(AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS,
                    article.evidenceReferences.orEmpty().first(), at, now(), article.perceivedAt))
            }
            is ActivePokemonSpeciesWitnessed -> {
                // Identity may publish late. Its source boundary still retires
                // old low-HP attention, without reopening a capture window.
                if (!accepting || at > now() || at < sessionAt) return
                val key = payload.speciesName.lowercase().substringBefore('(').trim()
                val old = latestIdentity[payload.side]
                if (old != null && at <= old.first) return
                latestIdentity[payload.side] = at to key
                if ((old != null && old.second != key) || payload.appearanceStartedAtNanos != null) {
                    appearanceBoundary(payload.side, payload.appearanceStartedAtNanos?.takeIf { it in 0L..at } ?: at)
                }
            }
            is ActivePokemonFaintedWitnessed -> appearanceBoundary(payload.side, at)
            is PlayerActiveIdentityResolved -> appearanceBoundary(player, payload.appearanceStartedAtNanos)
            is SpeciesCheckMeasured -> if (payload.status == "OPENED" && payload.reason in setOf("SWITCH", "FAINT", "EMPTY_HP")) {
                // A check opening on a suspected faint/empty bar is not proof
                // that the player switched. Let an already armed disk see the burst.
                appearanceBoundary(payload.side, payload.triggerMonotonicNanos, retireWhiteCore = false)
            }
            is ActiveHpBarMeasured -> {
                if (!accepting || !fresh(at) || at < sessionAt || at <= (latestHpAt[payload.side] ?: Long.MIN_VALUE) ||
                    at <= (boundaries[payload.side] ?: Long.MIN_VALUE)) return
                latestHpAt[payload.side] = at
                val previous = lowHp[payload.side]
                if (payload.filledFraction > 0f && payload.filledFraction <= LOW_HP_FRACTION) {
                    lowHp[payload.side] = Hp(at, payload.filledFraction, article.id.value)
                    if (previous == null) {
                        request(payload.side, TerminalVisualTrigger.LOW_HP_TRANSITION, at, listOf(article.id.value))
                    }
                } else lowHp.remove(payload.side)
            }
            is FastMoveUseObserved -> {
                if (payload.attackingSide == player && article.sourceId.id == "FAST_MOVE_USE_INTERPRETER" &&
                    FastMoveUseEvidence.establishesUse(payload.evidenceKinds)) retirePlayerBurst(at)
                request(payload.damagedSide, TerminalVisualTrigger.FAST_MOVE_WITH_LOW_HP, at, listOf(article.id.value))
            }
            is ChargedMoveEnergySpent -> if (article.sourceId.id == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER") {
                if (payload.side == player) retirePlayerBurst(at)
                else if (charge?.impactAt != at) armPlayerBurst(at, listOf(article.id.value), 2 * WINDOW_NANOS)
            }
            is PlayerShieldCountMeasured -> if (accepting && article.sourceId.id == "PLAYER_SHIELDS_WITNESS" &&
                payload.maximumCount == 2 && at in sessionAt..now()) {
                val previous = playerShieldCount
                if (previous == null || at > previous.first) {
                    playerShieldCount = at to payload.visibleCount
                    if (previous != null && payload.visibleCount < previous.second) retirePlayerBurst(at)
                }
            }
            is CompleteHpBarObserved -> {
                // A small visible color span can be obscured or nonlethal. It
                // only opens an acquisition window, even when pixels are unknown.
                if (article.sourceId.id == "COMPLETE_${payload.side.name}_HP_BAR_FRAME_WITNESS") {
                    val orange = isCompleteBarAttentionHint(payload)
                    if (payload.side == player && fresh(at) && accepting && at >= sessionAt &&
                        at > (boundaries[player] ?: Long.MIN_VALUE)) observePlayerOrange(at, orange, listOf(article.id.value))
                    if (orange) request(payload.side, TerminalVisualTrigger.COMPLETE_BAR_DAMAGE_HINT, at, listOf(article.id.value))
                }
            }
            else -> Unit
        }
    }

    private fun appearanceBoundary(side: ActivePokemonSide, at: Long, retireWhiteCore: Boolean = true) {
        if (!accepting || at < sessionAt || at > now()) return
        boundaries[side] = maxOf(boundaries[side] ?: Long.MIN_VALUE, at)
        if (side == player && retireWhiteCore) {
            retirePlayerBurst(at)
            if (playerOrangeAt?.let { it <= at } == true) playerOrangeAt = null
        }
        lowHp[side]?.takeIf { it.at <= at }?.let { lowHp.remove(side) }
        windows.values.filter { it.side == side && it.from <= at }.forEach { it.closed = true }
        val current = charge
        if (current?.qteAt != null && current.qteAt <= at) {
            retireQte(); charge = null
        } else if (current != null && current.qteAt == null && current.at <= at) charge = null
    }

    private fun expire() { windows.values.filter { now() >= it.until }.forEach { it.closed = true } }
    private fun fresh(at: Long): Boolean = now() - at in 0..MAX_SOURCE_AGE_NANOS
    private fun triggerFresh(at: Long): Boolean = now() - at in 0 until WINDOW_NANOS

    companion object {
        const val WINDOW_NANOS = 3_000_000_000L
        const val FRAME_INTERVAL_NANOS = 100_000_000L
        const val MAX_FRAMES = 30
        const val QTE_WINDOW_NANOS = 8_500_000_000L
        const val QTE_FRAME_INTERVAL_NANOS = 250_000_000L
        const val QTE_MAX_FRAMES = 34
        const val MAX_SOURCE_AGE_NANOS = 500_000_000L
        const val LOW_HP_FRESH_NANOS = 1_000_000_000L
        const val COOLDOWN_NANOS = 1_000_000_000L
        private const val PUBLICATION_GRACE_NANOS = 2_000_000_000L
        private const val MAX_CHARGE_PHASE_NANOS = 20_000_000_000L
        private const val LOW_HP_FRACTION = .25f
        private val PARTICLE_WINDOW_TRIGGERS = setOf(TerminalVisualTrigger.LOW_HP_TRANSITION,
            TerminalVisualTrigger.FAST_MOVE_WITH_LOW_HP, TerminalVisualTrigger.INDEPENDENT_IMPACT_WITH_LOW_HP,
            TerminalVisualTrigger.DEPARTURE, TerminalVisualTrigger.COMPLETE_BAR_DAMAGE_HINT,
            TerminalVisualTrigger.FRAME_COLOR_HINT)
        private val player = ActivePokemonSide.PLAYER
        private val opponent = ActivePokemonSide.OPPONENT
        private val LOW_HP_REQUIRED = setOf(TerminalVisualTrigger.LOW_HP_TRANSITION,
            TerminalVisualTrigger.FAST_MOVE_WITH_LOW_HP, TerminalVisualTrigger.INDEPENDENT_IMPACT_WITH_LOW_HP)
    }
}

internal fun isCompleteBarAttentionHint(payload: CompleteHpBarObserved): Boolean {
    val area = payload.interiorColumns
    return payload.sourceWidth > 0 && payload.sourceHeight > 0 && payload.barLeft >= 0 &&
        payload.barTop >= 0 && payload.barRight <= payload.sourceWidth &&
        payload.barBottom <= payload.sourceHeight && payload.barRight > payload.barLeft &&
        payload.barBottom > payload.barTop && area in 1..(payload.barRight - payload.barLeft) &&
        payload.liveColumns in 0..area && payload.damageColumns in 1..area &&
        payload.liveColumns.toLong() + payload.damageColumns <= area / 4 &&
        (payload.status in setOf("DAMAGE_COLOR", "SUSTAINED_DAMAGE_COLOR", "UNRESOLVED_COLOR") ||
            // A few red columns on a mostly orange bar can be surviving HP.
            // They can request more frames while retaining their LIVE_COLOR status.
            (payload.status == "LIVE_COLOR" && payload.liveColumns in 1..2 &&
                payload.damageColumns >= 4 * payload.liveColumns))
}
