package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.*
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect

/** Source-ordered cues request fresh, bounded acquisition; only usable readings complete it. */
private class BoundedCaptureAssignments(
    private val cropNames: Set<String>,
    private val now: () -> Long,
    private val concierge: TeamBadgeConcierge? = null,
) {
    private data class Assignment(val from: Long, val until: Long, val confirmationRequested: Boolean = false,
                                 val retriedOnBadge: Boolean = false, val hardDeadline: Long = Long.MAX_VALUE)
    private val pending = mutableMapOf<String, Assignment>()
    private val requestedThrough = mutableMapOf<String, Long>()
    private val measuredThrough = mutableMapOf<String, Long>()

    fun request(crops: Set<String>, at: Long, reason: String = "resource_snapshot",
                cue: AcceptedChargeCaptureCue? = null) {
        val current = now()
        if (at > current) return
        crops.filter { it in cropNames }.forEach { crop ->
            if (at <= (requestedThrough[crop] ?: Long.MIN_VALUE) ||
                at <= (measuredThrough[crop] ?: Long.MIN_VALUE)) return@forEach
            requestedThrough[crop] = at
            // Recognition can arrive several seconds after its source frame.
            // Keep that source time for ordering, but acquire current pixels for
            // a full window. Earlier queued frames/readings cannot finish it.
            pending[crop] = Assignment(current, current + WINDOW_NANOS)
            concierge?.open(crop, reason, at, current, current + WINDOW_NANOS, cue)
        }
    }
    /** A delayed, single shield assignment, separate from an early/pre-impact read. */
    fun badgeReturn(crop: String, at: Long, due: Long, until: Long, cue: AcceptedChargeCaptureCue?) {
        val current = now()
        if (crop !in cropNames || current >= until ||
            (measuredThrough[crop] ?: Long.MIN_VALUE) >= due ||
            pending[crop]?.let { it.from >= due && it.until >= until } == true) return
        requestedThrough[crop] = maxOf(at, requestedThrough[crop] ?: Long.MIN_VALUE)
        pending[crop] = Assignment(current, until, hardDeadline = until)
        concierge?.open(crop, "post_impact_badge_return", at, current, until, cue)
    }

    fun enabled(crop: String): Boolean = pending[crop]?.let { now() < it.until } == true
    fun accepts(crop: String, at: Long): Boolean = pending[crop]?.let {
        enabled(crop) && at >= it.from && at < it.until && at <= now()
    } == true
    fun hasMeasurement(crop: String): Boolean = crop in measuredThrough

    /** An unanswered assignment may retry once when another native badge reader sees the row again. */
    fun retryOnVisibleBadge(crop: String, at: Long) {
        val previous = pending[crop] ?: return
        val current = now()
        if (previous.retriedOnBadge || at < previous.until || at > current) return
        requestedThrough[crop] = at
        pending[crop] = Assignment(current, current + WINDOW_NANOS, retriedOnBadge = true)
        concierge?.open(crop, "badge_visible_retry", at, current, current + WINDOW_NANOS)
    }

    /** A first usable frame earns one bounded chance to collect an independent confirmation. */
    fun candidate(crop: String, at: Long) {
        val assignment = pending[crop] ?: return
        val current = now()
        val finalDeadline = minOf(assignment.hardDeadline, maxOf(assignment.until, assignment.from + 2 * WINDOW_NANOS))
        // A queued frame from an earlier assignment cannot extend this one.
        // Neither repeated candidates nor slow decoding can keep capture alive.
        if (assignment.confirmationRequested || at < assignment.from || at >= assignment.until ||
            at > current || current >= finalDeadline) return
        pending[crop] = assignment.copy(until = finalDeadline, confirmationRequested = true)
        concierge?.extend(crop, finalDeadline)
    }
    fun measured(crop: String, at: Long) {
        if (crop !in cropNames || at > now() || at <= (measuredThrough[crop] ?: Long.MIN_VALUE)) return
        measuredThrough[crop] = at
        pending[crop]?.let { if (at >= it.from) pending.remove(crop) }
    }
    fun clear() { pending.clear(); requestedThrough.clear(); measuredThrough.clear() }
    companion object { const val WINDOW_NANOS = TeamBadgeCaptureWindow.NANOS }
}

/** Resource readers sleep after a successful assignment and wake only when that resource can change. */
class TeamResourceSnapshotGate(
    private val cropNames: Set<String>,
    private val pokeBallCropNames: Set<String>,
    private val now: () -> Long = System::nanoTime,
) : Observer {
    override val observerId = ObserverId("TEAM_RESOURCE_SNAPSHOT_GATE", ObservationSource.SCREEN_CAPTURE)
    override val name = "Team Resource Snapshot Gate"
    override val managesAvailability = true
    private var scope: CoroutineScope? = null
    private var detachPreparation: (() -> Unit)? = null
    private var preparationGeneration = 0L
    private var receiptMatch: Match? = null
    internal var alarmReceiptSink: ((BadgeAlarmReceipt) -> Unit)? = null
    private val concierge = TeamBadgeConcierge { receipt ->
        alarmReceiptSink?.invoke(receipt)
        receiptMatch?.let {
            it.badgeAlarmJournal.record(receipt)
            android.util.Log.i("BADGE_CONCIERGE", "match=${it.matchId} $receipt")
        }
    }
    private val assignments = BoundedCaptureAssignments(cropNames, now, concierge)
    private var opponentBallCount: Int? = null
    private data class ShieldReturn(val cueAt: Long, val due: Long, val until: Long,
                                    val cue: AcceptedChargeCaptureCue?)
    private val shieldReturns = mutableMapOf<String, ShieldReturn>()
    private var lastSidedImpactAt: Long? = null
    private var chargeDefender: Pair<ActivePokemonSide, Long>? = null
    private var lastAdjacentCheckAt: Long? = null
    private var lastImpactAt: Long? = null
    private var impactCheckFrom: Long? = null
    private val awaitingRead = mutableMapOf<String, MutableSet<Long>>()
    private val decodedThrough = mutableMapOf<String, Long>()
    private var opponentCountAt = Long.MIN_VALUE
    private var lastEntry: Pair<String, Long>? = null
    private data class UnsidedEntry(val name: String, val at: Long, val received: Long)
    private var unsidedEntry: UnsidedEntry? = null
    private var lastSwitchReservationAt = Long.MIN_VALUE
    private var tentativePlayerBurstFrom: Long? = null
    private var tentativePlayerBurstFrames = 0
    private var playerChargeReturnAt: Long? = null
    private var playerChargeReturnPending = false

    private fun tentativePlayerBurst(cropName: String, at: Long): Boolean =
        cropName == ballCrop(ActivePokemonSide.PLAYER) && tentativePlayerBurstFrames < 12 &&
            tentativePlayerBurstFrom?.let { at - it in 0 until 6_000_000_000L } == true

    /** Retain a brief group of native badge frames without requiring any Replay work. */
    @Synchronized fun requestVisualDepartureCheck(side: ActivePokemonSide, observedAt: Long) {
        requestDepartureCheck(side, observedAt)
        if (side != ActivePokemonSide.PLAYER || ended || !startObserved || observedAt < attemptFrom ||
            observedAt > now() || now() - observedAt >= 6_000_000_000L ||
            tentativePlayerBurstFrom?.let { observedAt - it < 6_000_000_000L } == true) return
        tentativePlayerBurstFrom = observedAt
        tentativePlayerBurstFrames = 0
    }

    /** A receiving charge can hide both the HP-based departure cue and the badge. */
    @Synchronized internal fun preparePlayerChargeBadgeReturn(at: Long) {
        val current = now()
        if (ended || !startObserved || at < attemptFrom || at > current ||
            current - at >= PLAYER_RETURN_EXPIRES ||
            playerChargeReturnAt?.let { at - it < 6 * SECOND } == true ||
            chargeDefender?.let { it.first == ActivePokemonSide.OPPONENT && it.second > at } == true) return
        playerChargeReturnAt = at
        playerChargeReturnPending = true
    }

    @Synchronized internal fun onChargeBattlefieldReturn(at: Long) {
        wakePlayerChargeReturn(at, visual = true)
    }

    private fun wakePlayerChargeReturn(at: Long, visual: Boolean) {
        val prepared = playerChargeReturnAt ?: return
        val current = now()
        if (!playerChargeReturnPending || ended || at > current ||
            at - prepared < (if (visual) PLAYER_RETURN_VISUAL_MIN else PLAYER_RETURN_FALLBACK)) return
        playerChargeReturnPending = false
        if (at - prepared >= PLAYER_RETURN_EXPIRES || current - prepared >= PLAYER_RETURN_EXPIRES) return
        requestSnapshot(setOf(ballCrop(ActivePokemonSide.PLAYER)), at, "incoming_charge_badge_return")
        // Keep the raw frames through an unchanged pair or a briefly obscured
        // badge. Only the existing pixel witness can publish a new count.
        if (tentativePlayerBurstFrom?.let { at - it < 6 * SECOND } != true) {
            tentativePlayerBurstFrom = at
            tentativePlayerBurstFrames = 0
        }
    }

    /** Only inspect the adjacent strip while a known native count can still decrease. */
    @Synchronized fun opponentBallBaseline(at: Long): Int? {
        val count = opponentBallCount ?: return null
        if (ended || count <= 1 || at <= opponentCountAt || at > now() ||
            (!assignments.accepts(ballCrop(ActivePokemonSide.OPPONENT), at) &&
                impactCheckFrom?.let { at - it in 0 until BoundedCaptureAssignments.WINDOW_NANOS } != true) ||
            lastAdjacentCheckAt?.let { at - it < 400_000_000L } == true) return null
        lastAdjacentCheckAt = at
        return count
    }

    private val shieldCropNames = cropNames - pokeBallCropNames
    private val speciesBySide = mutableMapOf<ActivePokemonSide, String>()
    private val speciesAtBySide = mutableMapOf<ActivePokemonSide, Long>()
    private val hpAtBySide = mutableMapOf<ActivePokemonSide, Long>()
    private val emptyHpSides = mutableSetOf<ActivePokemonSide>()
    private var initialized = false
    private var startObserved = false
    private var ended = false
    private var attemptFrom = Long.MIN_VALUE
    private var lifecycleAt = Long.MIN_VALUE

    private fun checkPendingPlayerEntry(cropName: String) {
        if (cropName != ballCrop(ActivePokemonSide.PLAYER)) return
        val entry = unsidedEntry ?: return
        if (now() - entry.received < ENTRY_SIDE_WAIT_NANOS) return
        unsidedEntry = null
        requestSnapshot(setOf(cropName), entry.at)
    }
    private fun wakeShieldReturn(crop: String) {
        val retry = shieldReturns[crop] ?: return
        if (ended || now() < retry.due) return
        shieldReturns.remove(crop)
        // No worker wake or frames outside the fixed source-time interval.
        assignments.badgeReturn(crop, retry.cueAt, retry.due, retry.until, retry.cue)
    }

    @Synchronized fun isEnabled(cropName: String): Boolean {
        checkPendingPlayerEntry(cropName)
        if (cropName == ballCrop(ActivePokemonSide.PLAYER)) {
            playerChargeReturnAt?.let { wakePlayerChargeReturn(it + PLAYER_RETURN_FALLBACK, visual = false) }
        }
        wakeShieldReturn(cropName)
        concierge.sweep(cropName, now())
        return !ended && (assignments.enabled(cropName) || tentativePlayerBurst(cropName, now()))
    }
    @Synchronized fun acceptsFrame(cropName: String, at: Long): Boolean {
        checkPendingPlayerEntry(cropName)
        if (ended || at < attemptFrom || at > now()) return false
        wakeShieldReturn(cropName)
        if (tentativePlayerBurst(cropName, at) && tentativePlayerBurst(cropName, now())) return true
        if (!assignments.accepts(cropName, at)) return false
        // A shield count persists. Once initialized, allow its previous frame to finish
        // before taking another. Ball drops still get a pair immediately during departures.
        val limit = if (cropName in shieldCropNames && assignments.hasMeasurement(cropName)) 1 else 2
        return awaitingRead[cropName].orEmpty().count { assignments.accepts(cropName, it) } < limit
    }

    /** Preservation alone cannot establish that a badge was visible or successfully interpreted. */
    @Synchronized fun captured(cropName: String, at: Long = now()) {
        if (!ended && tentativePlayerBurst(cropName, at)) tentativePlayerBurstFrames++
        if (!assignments.accepts(cropName, at) || at <= (decodedThrough[cropName] ?: Long.MIN_VALUE)) return
        concierge.capture(cropName, at)
        val pending = awaitingRead.getOrPut(cropName) { mutableSetOf() }
        pending.removeAll { !assignments.accepts(cropName, it) }
        pending.add(at)
    }

    /** Release the capture slot on decode, without waiting for count testimony to cross the timeline. */
    @Synchronized fun finishedRead(cropName: String, at: Long, candidate: Boolean, confirmedAt: Long?) {
        if (ended || at < attemptFrom || at > now()) return
        awaitingRead[cropName]?.remove(at)
        decodedThrough[cropName] = maxOf(at, decodedThrough[cropName] ?: Long.MIN_VALUE)
        if (candidate) candidateRead(cropName, at)
        concierge.read(cropName, at, candidate, confirmedAt, now())
        if (confirmedAt != null) measured(cropName, confirmedAt)
    }

    @Synchronized internal fun requestSnapshot(requestedCrops: Set<String> = cropNames, observedAt: Long = now(),
                                               reason: String = "resource_snapshot") {
        if (!ended && observedAt >= attemptFrom) {
            assignments.request(requestedCrops, observedAt, reason)
        }
    }
    @Synchronized internal fun requestPokeBallSnapshot(observedAt: Long = now()) = requestSnapshot(pokeBallCropNames, observedAt)
    @Synchronized internal fun requestResourceWatch(observedAt: Long = now()) = requestSnapshot(shieldCropNames, observedAt, "charge_impact")
    @Synchronized internal fun requestFaintWatch(observedAt: Long = now()) = requestPokeBallSnapshot(observedAt)
    /** A scheduler hint requests independent counting; it carries no departure or faint testimony. */
    @Synchronized fun requestDepartureCheck(side: ActivePokemonSide, observedAt: Long) {
        if (!ended && side == ActivePokemonSide.OPPONENT) receiptMatch?.requestOpponentBallCheck(observedAt)
        requestSnapshot(setOf(ballCrop(side)), observedAt, "departure_check")
    }
    @Synchronized internal fun measured(cropName: String, observedAt: Long) {
        if (!ended && observedAt >= attemptFrom) assignments.measured(cropName, observedAt)
    }
    /** Scheduling feedback only; a candidate is not a count or faint testimony. */
    @Synchronized fun candidateRead(cropName: String, capturedAt: Long) {
        if (!ended && capturedAt >= attemptFrom) assignments.candidate(cropName, capturedAt)
    }

    private fun requestMissingBaseline(crops: Set<String>, at: Long) {
        requestSnapshot(crops.filterTo(linkedSetOf()) {
            !assignments.hasMeasurement(it) && !assignments.enabled(it)
        }, at)
    }

    private fun initialize(at: Long) {
        if (initialized || ended || at < attemptFrom || at > now()) return
        initialized = true
        requestSnapshot(observedAt = at, reason = "baseline")
    }
    private fun sideCrops(side: ActivePokemonSide): Set<String> = cropNames.filterTo(linkedSetOf()) {
        it == ballCrop(side) || it == shieldCrop(side)
    }
    private fun ballCrop(side: ActivePokemonSide): String = if (side == ActivePokemonSide.PLAYER)
        BattleCropContracts.playerPokeBalls.cropName else BattleCropContracts.opponentPokeBalls.cropName
    private fun shieldCrop(side: ActivePokemonSide): String = if (side == ActivePokemonSide.PLAYER)
        BattleCropContracts.playerShields.cropName else BattleCropContracts.opponentShields.cropName

    @Synchronized internal fun observeSpecies(side: ActivePokemonSide, species: String, observedAt: Long = now()) {
        if (ended || observedAt < attemptFrom || observedAt > now() ||
            observedAt <= (speciesAtBySide[side] ?: Long.MIN_VALUE)) return
        speciesAtBySide[side] = observedAt
        initialize(observedAt)
        val previous = speciesBySide.put(side, species)
        if (previous == null) {
            // The first pre-GO window may contain only one readable frame.
            // This independent entry cue retries only the still-missing side.
            requestMissingBaseline(sideCrops(side), observedAt)
        } else if (!species.equals(previous, ignoreCase = true)) {
            emptyHpSides -= side
            hpAtBySide[side] = maxOf(hpAtBySide[side] ?: Long.MIN_VALUE, observedAt)
            requestSnapshot(sideCrops(side), observedAt, "species_change")
        }
    }
    /** Empty HP can wake the count reader; red HP belongs to the separate terminal HP watch. */
    @Synchronized internal fun observeActiveHp(side: ActivePokemonSide, filledFraction: Float, observedAt: Long = now()) {
        if (ended || observedAt < attemptFrom || observedAt > now() || !filledFraction.isFinite() ||
            filledFraction !in 0f..1f || observedAt <= (hpAtBySide[side] ?: Long.MIN_VALUE)) return
        hpAtBySide[side] = observedAt
        initialize(observedAt)
        if (filledFraction == 0f) {
            if (emptyHpSides.add(side)) requestSnapshot(setOf(ballCrop(side)), observedAt, "empty_hp")
        } else emptyHpSides -= side
    }
    @Synchronized internal fun observeDamageTick(damagedSide: ActivePokemonSide, afterFraction: Float, observedAt: Long = now()) {
        // A confirmed zero is useful even when its direct HP publication was missed.
        if (afterFraction == 0f) observeActiveHp(damagedSide, afterFraction, observedAt)
    }

    /** The accepted cue wakes capture only. It never supplies a number or a spend. */
    @Synchronized internal fun acceptChargePreparation(cue: AcceptedChargeCaptureCue) {
        val defender = when (cue.kind) {
            AcceptedChargeCaptureCueKind.ATTACK_INCOMING -> ActivePokemonSide.PLAYER
            AcceptedChargeCaptureCueKind.GET_READY -> ActivePokemonSide.OPPONENT
            AcceptedChargeCaptureCueKind.PLAYER_QTE_PROGRESS -> return
        }
        if (cue.recognizedAtNanos < cue.capturedAtNanos || cue.recognizedAtNanos > now()) return
        observeChargePreparation(defender, cue.capturedAtNanos, cue)
    }

    private fun observeChargePreparation(defender: ActivePokemonSide, at: Long, cue: AcceptedChargeCaptureCue? = null) {
        if (ended || at < attemptFrom || at > now() ||
            at <= (lastImpactAt ?: Long.MIN_VALUE) ||
            at <= (chargeDefender?.second ?: Long.MIN_VALUE)) return
        // OCR from the lower prompt and a later upper text frame can describe
        // the same choice even when their source frames are not identical.
        if (chargeDefender?.let { it.first == defender && at - it.second <= 6_000_000_000L } == true) return
        chargeDefender = defender to at
        if (defender == ActivePokemonSide.PLAYER) preparePlayerChargeBadgeReturn(at)
        else if (playerChargeReturnAt?.let { at > it } == true) playerChargeReturnPending = false
        val crop = shieldCrop(defender)
        assignments.request(setOf(crop), at, "charge_preparation", cue)
        // The early OCR route can arrive well ahead of the typed charge used.
        // Arm one fallback for the likely return of the native badge even if
        // the preparation already confirmed the old (pre-spend) count.
        if (now() < at + 7 * SECOND)
            scheduleShieldReturn(crop, at, at + 7 * SECOND, at + 16 * SECOND, cue)
    }

    private fun scheduleShieldReturn(crop: String, at: Long, due: Long, until: Long,
                                     cue: AcceptedChargeCaptureCue? = null) {
        if (crop !in shieldCropNames || now() >= until) return
        if (shieldReturns[crop]?.let { it.cueAt >= at } == true) return
        shieldReturns[crop] = ShieldReturn(at, due, until, cue)
    }

    private fun observeChargeImpact(at: Long, namedDefender: ActivePokemonSide? = null) {
        val previous = lastImpactAt
        if (previous != null && (at < previous || (at == previous && namedDefender == null))) return
        val phase = chargeDefender?.takeIf { at - it.second in 0..12_000_000_000L }
        val defender = namedDefender ?: phase?.first
        if (defender == null) requestResourceWatch(at) else {
            val crop = shieldCrop(defender)
            requestSnapshot(setOf(crop), at, "charge_impact")
            if (chargeDefender?.let { it.second > at } != true &&
                lastSidedImpactAt?.let { at - it in 0..2 * SECOND } != true) {
                lastSidedImpactAt = at
                val prior = shieldReturns[crop]
                scheduleShieldReturn(crop, at, at + 3 * SECOND, maxOf(at + 9 * SECOND, prior?.until ?: at))
            }
        }
        if (phase != null) chargeDefender = null
        // A later generic report for the same pixels cannot restart the shield or adjacent ball check.
        if (previous != at) {
            lastImpactAt = at
            impactCheckFrom = now()
        }
    }

    @Synchronized internal fun observe(article: RealityArticle) {
        val at = article.monotonicTimeNanos ?: return
        if (at > now()) return
        when (val payload = article.payload) {
            ObservationRestartedByUser -> if (at > lifecycleAt) reset(at)
            ScreenIgnoredByUser, ObservationSessionStoppedByUser, is MatchEnded -> observeMatchEnded(at)
            else -> {
                if (ended || at < attemptFrom) return
                when (payload) {
                    MatchStarted -> {
                        initialize(at)
                        if (!startObserved) {
                            startObserved = true
                            requestMissingBaseline(cropNames, at)
                        }
                    }
                    GetReadyWitnessed, AttackIncoming -> observeChargePreparation(
                        if (payload == GetReadyWitnessed) ActivePokemonSide.OPPONENT else ActivePokemonSide.PLAYER, at)
                    ChargeMoveUsedAnnounced -> observeChargeImpact(at)
                    is ChargedMoveEnergySpent -> observeChargeImpact(at, when (payload.side) {
                        ActivePokemonSide.PLAYER -> ActivePokemonSide.OPPONENT
                        ActivePokemonSide.OPPONENT -> ActivePokemonSide.PLAYER
                    })
                    is RawTestimony -> if (article.sourceId.id == "ANNOUNCEMENT_WITNESS") {
                        val name = EntryAnnouncementSpeciesTextResolver.entryField(payload.data as? String ?: return)
                            ?: return
                        val previous = lastEntry
                        if (previous == null || at > previous.second &&
                            (!name.equals(previous.first, true) || at - previous.second > 4_000_000_000L)) {
                            lastEntry = name to at
                            // Protect the brief opponent ball change immediately. If the player's baseline is
                            // already known, a fresh opponent badge can settle which side entered.
                            requestDepartureCheck(ActivePokemonSide.OPPONENT, at)
                            val playerBalls = ballCrop(ActivePokemonSide.PLAYER)
                            if (!assignments.hasMeasurement(playerBalls) || assignments.enabled(playerBalls) ||
                                speciesBySide[ActivePokemonSide.OPPONENT].equals(name, true)) {
                                requestSnapshot(setOf(playerBalls), at)
                                unsidedEntry = null
                            } else {
                                unsidedEntry?.let { requestSnapshot(setOf(playerBalls), it.at) }
                                unsidedEntry = UnsidedEntry(name, at, now())
                            }
                        }
                    }
                    is ActivePokemonSpeciesWitnessed -> {
                        val entry = unsidedEntry
                        if (entry != null && at >= entry.at && isSideLocatedSpeciesSource(article.sourceId.id) &&
                            entry.name.equals(payload.speciesName, true)) {
                            if (payload.side == ActivePokemonSide.PLAYER)
                                requestDepartureCheck(ActivePokemonSide.PLAYER, entry.at)
                            unsidedEntry = null
                        }
                        observeSpecies(payload.side, payload.speciesName, at)
                        if (payload.side == ActivePokemonSide.OPPONENT && at == speciesAtBySide[payload.side] &&
                            article.sourceId.id == "OPPONENT_SPECIES_OVERLAY_PIPELINE")
                            assignments.retryOnVisibleBadge(ballCrop(payload.side), at)
                    }
                    is ActiveHpBarMeasured -> observeActiveHp(payload.side, payload.filledFraction, at)
                    is ActiveHpBarDamageTickMeasured -> observeDamageTick(payload.damagedSide, payload.afterFraction, at)
                    is ActivePokemonFaintedWitnessed -> requestSnapshot(sideCrops(payload.side), at, "faint")
                    is ForcedReplacementPromptWitnessed -> requestSnapshot(sideCrops(ActivePokemonSide.PLAYER), at, "forced_replacement")
                    is SpeciesCheckMeasured -> if (payload.status == "OPENED" && payload.reason in setOf("SWITCH", "FAINT"))
                        requestSnapshot(sideCrops(payload.side), payload.triggerMonotonicNanos, "identity_recheck")
                    is PlayerPokeBallCountMeasured -> if (payload.maximumCount == 3 && payload.visibleCount in 1..3)
                        publishedCount(BattleCropContracts.playerPokeBalls.cropName, at, payload.visibleCount, article,
                            "PLAYER_POKE_BALLS_WITNESS")
                    is PlayerShieldCountMeasured -> publishedCount(BattleCropContracts.playerShields.cropName, at, payload.visibleCount,
                        article, "PLAYER_SHIELDS_WITNESS")
                    is OpponentBattleResourceCountMeasured -> {
                        if (payload.resource == OpponentBattleResource.POKE_BALLS) {
                            if (payload.maximumCount != 3 || payload.visibleCount !in 1..3) return
                            if (at > opponentCountAt && payload.visibleCount <= (opponentBallCount ?: 3)) {
                                opponentCountAt = at
                                opponentBallCount = payload.visibleCount
                            }
                            publishedCount(BattleCropContracts.opponentPokeBalls.cropName, at, payload.visibleCount, article, "OPPONENT_POKE_BALLS_WITNESS")
                        } else {
                            publishedCount(BattleCropContracts.opponentShields.cropName, at, payload.visibleCount, article, "OPPONENT_SHIELDS_WITNESS")
                            if (article.sourceId.id == "OPPONENT_SHIELDS_WITNESS")
                                assignments.retryOnVisibleBadge(BattleCropContracts.opponentPokeBalls.cropName, at)
                        }
                    }
                    else -> Unit
                }
            }
        }
    }
    private fun publishedCount(crop: String, at: Long, count: Int, article: RealityArticle, expected: String) {
        if (article.sourceId.id == expected) concierge.published(crop, at, now(), article.recordedAt, count)
        measured(crop, at)
    }

    @Synchronized override fun start(match: Match) {
        if (scope != null) return
        reset(Long.MIN_VALUE)
        receiptMatch = match
        val generation = ++preparationGeneration
        detachPreparation = match.acceptedChargeCapturePreparation.attach(AcceptedChargeCaptureConsumer.TEAM_RESOURCES) { cue ->
            synchronized(this) {
                if (generation == preparationGeneration) acceptChargePreparation(cue)
            }
        }
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { gateScope ->
            gateScope.launch(start = CoroutineStart.UNDISPATCHED) {
                match.articles.collect { article ->
                    reservePlayerSwitchBallCheck(match, article)
                    observe(article)
                }
            }
        }
    }
    @Synchronized private fun reservePlayerSwitchBallCheck(match: Match, article: RealityArticle) {
        val reservation = com.example.overdex.battle.archive.PlayerSwitchBallReservation
        val articleAt = article.monotonicTimeNanos ?: return
        val nativeBadge = article.sourceId.id == "PLAYER_SPECIES_OVERLAY_PIPELINE" &&
            (article.payload as? ActivePokemonSpeciesWitnessed)?.side == ActivePokemonSide.PLAYER &&
            article.evidenceReferences?.takeIf { it.isNotEmpty() }?.let { references ->
                match.realityTimeline.getArticles().any { crop ->
                    crop.matchId == article.matchId && crop.id.value in references &&
                        crop.monotonicTimeNanos == articleAt && crop.sourceId.id == "PLAYER_ACTIVE_SPECIES_TEXT_CAPTURE" &&
                        (crop.payload as? CropCaptured)?.let {
                            it.nativeTeamBadgePresent == true &&
                                it.cropProvenance.cropName == BattleCropContracts.playerActiveSpeciesText.cropName
                        } == true
                }
            } == true
        val at = playerSwitchBallCueAt(article, startObserved, speciesBySide[ActivePokemonSide.PLAYER], nativeBadge)
            ?: return
        if (article.payload is ActivePokemonSpeciesWitnessed &&
            at <= (speciesAtBySide[ActivePokemonSide.PLAYER] ?: Long.MIN_VALUE)) return
        if (article.matchId != MatchId(match.matchId) || ended || at < attemptFrom || at > now() ||
            at <= lastSwitchReservationAt || (lastSwitchReservationAt != Long.MIN_VALUE &&
                at - lastSwitchReservationAt < reservation.WINDOW_NANOS)) return
        lastSwitchReservationAt = at
        match.playerSwitchBadgeLookback?.buffer?.reserve(match.observationAttemptStartedAtNanos, at)
        requestDepartureCheck(ActivePokemonSide.PLAYER, at)
        match.custody.submitTestimony(SourceId(reservation.SOURCE), RawTestimony(reservation.OPENED),
            article.perceivedAt + (at - articleAt) / 1_000_000L, null, listOf(article.id.value), at)
    }
    @Synchronized override fun stop() {
        preparationGeneration++
        detachPreparation?.invoke()
        detachPreparation = null
        scope?.cancel("Resource snapshot gate stopped"); scope = null
        observeMatchEnded()
        receiptMatch = null
    }
    @Synchronized internal fun observeMatchEnded(at: Long = now()) {
        if (at < attemptFrom || at < lifecycleAt || at > now()) return
        lifecycleAt = at
        ended = true
        unsidedEntry = null
        concierge.close(now(), "match_ended")
        assignments.clear()
        shieldReturns.clear()
    }
    private fun reset(from: Long) {
        concierge.close(now(), "attempt_reset")
        ended = false; initialized = false; startObserved = false; attemptFrom = from; lifecycleAt = from; assignments.clear()
        opponentBallCount = null; lastAdjacentCheckAt = null; opponentCountAt = Long.MIN_VALUE; lastEntry = null; unsidedEntry = null
        lastSwitchReservationAt = Long.MIN_VALUE
        tentativePlayerBurstFrom = null; tentativePlayerBurstFrames = 0
        playerChargeReturnAt = null; playerChargeReturnPending = false
        awaitingRead.clear(); decodedThrough.clear(); impactCheckFrom = null; lastImpactAt = null; lastSidedImpactAt = null; chargeDefender = null
        shieldReturns.clear()
        speciesBySide.clear(); speciesAtBySide.clear(); hpAtBySide.clear(); emptyHpSides.clear()
    }
    private companion object {
        const val PLAYER_RETURN_VISUAL_MIN = 3_000_000_000L
        const val PLAYER_RETURN_FALLBACK = 8_000_000_000L
        const val PLAYER_RETURN_EXPIRES = 12_000_000_000L
        const val ENTRY_SIDE_WAIT_NANOS = 2_000_000_000L
        const val SECOND = 1_000_000_000L
    }
}

/**
 * This is an acquisition cue, not a species change or faint verdict.
 * A sided send-in can confirm a real handoff without a window named SWITCH.
 * DEPARTURE hints still wake capture through the frame-local path, but cannot
 * make Replay wait: the same fighter can return from behind an occlusion.
 */
internal fun playerSwitchBallCueAt(article: RealityArticle, battleStarted: Boolean, previousPlayer: String?,
                                   nativeBadge: Boolean = false): Long? {
    if (!battleStarted) return null
    val at = article.monotonicTimeNanos ?: return null
    return when (val cue = article.payload) {
        is ForcedReplacementPromptWitnessed -> at
        is SpeciesCheckMeasured -> cue.triggerMonotonicNanos.takeIf {
            cue.side == ActivePokemonSide.PLAYER && cue.status == "OPENED" &&
                cue.reason in setOf("SWITCH", "FAINT") && it <= at
        }
        is ActivePokemonSpeciesWitnessed -> at.takeIf {
            cue.side == ActivePokemonSide.PLAYER &&
                (article.sourceId.id == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" ||
                    article.sourceId.id == "PLAYER_SPECIES_OVERLAY_PIPELINE" && nativeBadge) &&
                !previousPlayer.isNullOrBlank() && !cue.speciesName.equals(previousPlayer, ignoreCase = true)
        }
        else -> null
    }
}

/** Initial player bench acquisition, then bounded assignments for player changes or replacement text. */
class InactiveBenchSnapshotGate(
    private val cropNames: Set<String>,
    private val now: () -> Long = System::nanoTime,
) : Observer {
    override val observerId = ObserverId("INACTIVE_BENCH_SNAPSHOT_GATE", ObservationSource.SCREEN_CAPTURE)
    override val name = "Inactive Bench Snapshot Gate"
    override val managesAvailability = true
    private var scope: CoroutineScope? = null
    private val assignments = BoundedCaptureAssignments(cropNames, now)
    private var initialized = false
    private var species: String? = null
    private var speciesAt = Long.MIN_VALUE
    private var ended = false
    private var attemptFrom = Long.MIN_VALUE
    private var lifecycleAt = Long.MIN_VALUE

    @Synchronized fun isEnabled(cropName: String): Boolean = !ended && assignments.enabled(cropName)
    @Synchronized fun acceptsFrame(cropName: String, at: Long): Boolean =
        !ended && at >= attemptFrom && assignments.accepts(cropName, at)
    fun captured(@Suppress("UNUSED_PARAMETER") cropName: String) = Unit
    @Synchronized internal fun requestSpritePair(at: Long) {
        val name = BattleCropContracts.playerInactiveSpritePair.cropName
        if (!ended && at >= attemptFrom && !assignments.enabled(name)) assignments.request(setOf(name), at)
    }
    private fun initialize(at: Long) {
        if (initialized || ended || at < attemptFrom || at > now()) return
        initialized = true; requestSnapshot(at)
    }
    private fun requestSnapshot(at: Long) {
        if (!ended && at >= attemptFrom) assignments.request(cropNames, at)
    }
    @Synchronized internal fun measured(cropName: String, at: Long) {
        if (!ended && at >= attemptFrom) assignments.measured(cropName, at)
    }
    @Synchronized internal fun observe(article: RealityArticle) {
        val at = article.monotonicTimeNanos ?: return
        if (at > now()) return
        when (val payload = article.payload) {
            ObservationRestartedByUser -> if (at > lifecycleAt) reset(at)
            ScreenIgnoredByUser, ObservationSessionStoppedByUser, is MatchEnded -> end(at)
            else -> {
                if (ended || at < attemptFrom || at > now()) return
                when (payload) {
                    MatchStarted -> initialize(at)
                    is ActiveHpBarMeasured -> if (payload.side == ActivePokemonSide.PLAYER) initialize(at)
                    is ActivePokemonSpeciesWitnessed -> if (payload.side == ActivePokemonSide.PLAYER && at > speciesAt) {
                        speciesAt = at
                        initialize(at)
                        if (species != null && !payload.speciesName.equals(species, true)) requestSnapshot(at)
                        species = payload.speciesName
                    }
                    is ActivePokemonFaintedWitnessed -> if (payload.side == ActivePokemonSide.PLAYER) requestSnapshot(at)
                    is ForcedReplacementPromptWitnessed -> requestSnapshot(at)
                    is SpeciesCheckMeasured -> if (payload.side == ActivePokemonSide.PLAYER && payload.status == "OPENED" &&
                        payload.reason in setOf("SWITCH", "FAINT")) requestSnapshot(payload.triggerMonotonicNanos)
                    is PlayerInactiveHpBarMeasured -> measured(if (payload.slot == 0)
                        BattleCropContracts.playerInactiveUpperHpBar.cropName else BattleCropContracts.playerInactiveLowerHpBar.cropName, at)
                    is PlayerBenchHpMeasured -> measured(if (payload.screenSlot == 0)
                        BattleCropContracts.playerInactiveUpperHpBar.cropName else BattleCropContracts.playerInactiveLowerHpBar.cropName, at)
                    is PlayerInactiveSpeciesSpriteFingerprintMeasured -> {
                        if (article.sourceId.id == PersistedPlayerBenchSpritePairWitness.SOURCE_ID) {
                            // The paired witness emits both only after both were measured on the same crop.
                            if (payload.slot == 1) measured(BattleCropContracts.playerInactiveSpritePair.cropName, at)
                        } else measured(if (payload.slot == 0) BattleCropContracts.playerInactiveUpperSpeciesSprite.cropName
                            else BattleCropContracts.playerInactiveLowerSpeciesSprite.cropName, at)
                    }
                    else -> Unit
                }
            }
        }
    }
    override fun start(match: Match) {
        if (scope != null) return
        synchronized(this) { reset(Long.MIN_VALUE) }
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { gateScope ->
            gateScope.launch(start = CoroutineStart.UNDISPATCHED) { match.articles.collect(::observe) }
        }
    }
    override fun stop() {
        scope?.cancel("Bench snapshot gate stopped"); scope = null
        synchronized(this) { end(now()) }
    }
    private fun end(at: Long) {
        if (at < attemptFrom || at < lifecycleAt || at > now()) return
        lifecycleAt = at
        ended = true
        assignments.clear()
    }
    private fun reset(from: Long) {
        initialized = false; species = null; speciesAt = Long.MIN_VALUE
        ended = false; attemptFrom = from; lifecycleAt = from; assignments.clear()
    }
}

/** Urgent result attention plus a sparse check for concessions with healthy reserves. */
class MatchOutcomeCaptureGate(
    private val now: () -> Long = System::nanoTime
) : Observer {
    override val observerId = ObserverId("MATCH_OUTCOME_CAPTURE_GATE", ObservationSource.SCREEN_CAPTURE)
    override val name = "Match Outcome Capture Gate"
    override val managesAvailability = true
    private var scope: CoroutineScope? = null
    @Volatile private var battleStartedAt: Long? = null
    private val lastHpSeenAt = mutableMapOf<ActivePokemonSide, Long>()
    private val lastBattlefieldHpSeenAt = mutableMapOf<ActivePokemonSide, Long>()
    @Volatile private var probeUntil: Long = 0L
    @Volatile private var ended = false
    @Volatile private var playerBallCount: Int? = null
    @Volatile private var opponentBallCount: Int? = null
    private data class ShieldReturn(val cueAt: Long, val due: Long, val until: Long,
                                    val cue: AcceptedChargeCaptureCue?)
    private val shieldReturns = mutableMapOf<String, ShieldReturn>()
    private var lastSidedImpactAt: Long? = null
    private var chargeDefender: Pair<ActivePokemonSide, Long>? = null
    private val finalCriticalHpSides = mutableSetOf<ActivePokemonSide>()
    private var lastChargedMoveAt: Long? = null
    private var lastProbeFrameAt: Long? = null

    @Synchronized fun isEnabled(): Boolean {
        if (ended) return false
        val current = now()
        if (current <= probeUntil) return true
        battleStartedAt ?: return false
        return ActivePokemonSide.entries.any { side ->
            val lastHp = lastHpSeenAt[side] ?: return@any false
            if (!isLastTeamMember(side)) return@any false
            val age = current - lastHp
            (side in finalCriticalHpSides && age in BATTLEFIELD_ABSENCE_NANOS..FINAL_TEAM_PROBE_NANOS) ||
                age in FINAL_MEMBER_HP_LOST_NANOS..FINAL_MEMBER_RECOVERY_NANOS
        }
    }

    /** Wake the inexpensive panel probe after combat has cleared. The visible summary identifies Rocket. */
    @Synchronized internal fun acceptsRocketSummaryFrame(at: Long): Boolean {
        val started = battleStartedAt ?: return false
        val latestBattlefield = maxOf(started, lastBattlefieldHpSeenAt.values.maxOrNull() ?: started)
        return !ended && at <= now() && at - latestBattlefield >= BATTLEFIELD_ABSENCE_NANOS
    }

    /**
     * A concession can end an established battle with healthy HP and reserves.
     * Keep a sparse independent check until result text is accepted; an urgent
     * window already supplies the same crop and suppresses this duplicate lane.
     */
    @Synchronized fun isProbeEnabled(): Boolean = !ended && battleStartedAt != null && !isEnabled()

    /**
     * Normal sparse checks stay two seconds apart. A final-member charged move
     * may finish before a long Rocket dialog, after the original fast window
     * has expired. Retain a short, denser tail without extending four-Hz OCR.
     * This changes acquisition only; pixels still have to establish the result.
     */
    @Synchronized fun acceptsProbeFrame(capturedAtNanos: Long): Boolean {
        val startedAt = battleStartedAt ?: return false
        if (!isProbeEnabled() || capturedAtNanos !in startedAt..now()) return false
        val interval = probeIntervalNanos(capturedAtNanos)
        val previous = lastProbeFrameAt
        if (previous != null && (capturedAtNanos <= previous || capturedAtNanos - previous < interval)) return false
        lastProbeFrameAt = capturedAtNanos
        return true
    }

    @Synchronized internal fun probeIntervalNanos(at: Long = now()): Long {
        val chargedAt = lastChargedMoveAt ?: return PROBE_CAPTURE_INTERVAL_NANOS
        if (ended || at < chargedAt || at - chargedAt > LATE_CHARGED_RESULT_NANOS) return PROBE_CAPTURE_INTERVAL_NANOS
        val finalBarMissing = ActivePokemonSide.entries.any { side ->
            // A measured charge-camera bar, including a finishing zero, does
            // not establish that the normal battlefield has returned.
            val hpAt = lastBattlefieldHpSeenAt[side] ?: return@any false
            val sideCount = if (side == ActivePokemonSide.PLAYER) playerBallCount else opponentBallCount
            val otherCount = if (side == ActivePokemonSide.PLAYER) opponentBallCount else playerBallCount
            sideCount != null && sideCount in 0..1 && (otherCount ?: 0) > 0 && chargedAt >= hpAt &&
                at - hpAt in FINAL_MEMBER_HP_LOST_NANOS..LATE_FINAL_BAR_ABSENCE_NANOS
        }
        return if (finalBarMissing) LATE_PROBE_CAPTURE_INTERVAL_NANOS else PROBE_CAPTURE_INTERVAL_NANOS
    }

    @Synchronized internal fun observeChargedMove(at: Long) {
        val startedAt = battleStartedAt ?: return
        if (!ended && at in startedAt..now() && (lastChargedMoveAt == null || at > lastChargedMoveAt!!)) {
            lastChargedMoveAt = at
        }
    }

    internal fun observeMatchStarted(at: Long) {
        battleStartedAt = at
    }

    @Synchronized internal fun observeActiveHp(
        side: ActivePokemonSide, at: Long, filledFraction: Float, chargedCamera: Boolean = false,
    ) {
        if (lastHpSeenAt[side]?.let { at < it } == true) return
        lastHpSeenAt[side] = at
        if (!chargedCamera) lastBattlefieldHpSeenAt[side] = at
        if (battleStartedAt == null) battleStartedAt = at
        // Either team can lose its final member while the other still has a
        // bench. Red HP on a side with reserves must not open this window.
        if (isLastTeamMember(side) && filledFraction <= CRITICAL_HP_FRACTION) {
            finalCriticalHpSides += side
            probeUntil = maxOf(probeUntil, at + FAINT_PROBE_NANOS)
        } else if (filledFraction > CRITICAL_HP_FRACTION) {
            finalCriticalHpSides -= side
        }
    }

    @Synchronized internal fun observePlayerBallCount(at: Long, visibleCount: Int) {
        playerBallCount = visibleCount
        updateTeamState(at)
    }

    @Synchronized internal fun observeOpponentBallCount(at: Long, visibleCount: Int) {
        opponentBallCount = visibleCount
        updateTeamState(at)
    }

    /** A team running out opens a result check; the result text still decides the outcome. */
    private fun updateTeamState(at: Long) {
        val player = playerBallCount ?: return
        val opponent = opponentBallCount ?: return
        finalCriticalHpSides.removeAll { !isLastTeamMember(it) }
        if ((player == 0 && opponent > 0) || (opponent == 0 && player > 0)) {
            probeUntil = maxOf(probeUntil, at + FINAL_TEAM_PROBE_NANOS)
        }
    }

    private fun isLastTeamMember(side: ActivePokemonSide): Boolean = when (side) {
        ActivePokemonSide.PLAYER -> playerBallCount == 1 && (opponentBallCount ?: 0) > 0
        ActivePokemonSide.OPPONENT -> opponentBallCount == 1 && (playerBallCount ?: 0) > 0
    }

    internal fun observeMatchEnded() {
        ended = true
    }

    /** A matched result track opens OCR even if the final team badges were hidden.
     * Use the end of the measured clip, not publication time, to bound stale evidence.
     */
    @Synchronized internal fun observeResultMusic(at: Long) {
        val start = battleStartedAt ?: return
        if (ended || at < start || at > now()) return
        probeUntil = maxOf(probeUntil, at + FINAL_TEAM_PROBE_NANOS)
    }

    /** The caption can flash well after the field returns. Wake the existing urgent crop lane briefly. */
    @Synchronized internal fun observeFieldReturnAfterBlackout(at: Long) {
        val start = battleStartedAt ?: return
        if (ended || at < start || now() - at !in 0L..1_250_000_000L) return
        probeUntil = maxOf(probeUntil, at + FIELD_RETURN_PROBE_NANOS)
    }

    override fun start(match: Match) {
        if (scope != null) return
        scope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { gateScope ->
            gateScope.launch {
                match.articles.collect { article ->
                    val at = article.monotonicTimeNanos ?: now()
                    when (val payload = article.payload) {
                        is MatchStarted -> observeMatchStarted(at)
                        is ChargeMoveUsedAnnounced -> observeChargedMove(at)
                        is ActiveHpBarMeasured -> observeActiveHp(payload.side, at, payload.filledFraction,
                            chargedCamera = ChargedImpactHpSource.matches(article.sourceId.id))
                        is PlayerPokeBallCountMeasured -> observePlayerBallCount(at, payload.visibleCount)
                        is OpponentBattleResourceCountMeasured -> if (payload.resource == OpponentBattleResource.POKE_BALLS) {
                            observeOpponentBallCount(at, payload.visibleCount)
                        }
                        is MatchEnded -> observeMatchEnded()
                        is MatchResultMusicMeasured -> if (payload.theme == "WIN" || payload.theme == "LOSS") {
                            observeResultMusic(at + payload.durationNanos)
                        }
                    }
                }
            }
        }
    }

    @Synchronized override fun stop() {
        scope?.cancel("Gate stopped")
        scope = null
        battleStartedAt = null
        lastHpSeenAt.clear()
        lastBattlefieldHpSeenAt.clear()
        probeUntil = 0L
        ended = false
        playerBallCount = null
        opponentBallCount = null
        finalCriticalHpSides.clear()
        lastChargedMoveAt = null
        lastProbeFrameAt = null
    }

    companion object {
        const val PROBE_CAPTURE_INTERVAL_NANOS = 2_000_000_000L
        const val LATE_PROBE_CAPTURE_INTERVAL_NANOS = 500_000_000L
        private const val LATE_CHARGED_RESULT_NANOS = 45_000_000_000L
        private const val LATE_FINAL_BAR_ABSENCE_NANOS = 60_000_000_000L
        private const val BATTLEFIELD_ABSENCE_NANOS = 250_000_000L
        private const val FAINT_PROBE_NANOS = 8_000_000_000L
        private const val FIELD_RETURN_PROBE_NANOS = 3_000_000_000L
        private const val FINAL_TEAM_PROBE_NANOS = 10_000_000_000L
        // The final bar can vanish above red, before the last ball dims. This
        // only opens a bounded OCR window; it never declares a winner itself.
        private const val FINAL_MEMBER_HP_LOST_NANOS = 2_000_000_000L
        private const val FINAL_MEMBER_RECOVERY_NANOS = 35_000_000_000L
        private const val CRITICAL_HP_FRACTION = 0.20f
    }
}
