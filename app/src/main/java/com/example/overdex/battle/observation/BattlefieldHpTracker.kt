package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.data.BattleCalibration
import com.example.overdex.model.observation.CapturedVisualFrame
import kotlin.math.abs

/** Search/assignment facts only; these do not assert a hidden bar or battle phase. */
internal enum class HpBarLocatorOutcome {
    FOUND,
    INVALID_CALIBRATION,
    OUT_OF_ORDER_FRAME,
    NO_CANDIDATE,
    OBSCURED_CANDIDATES,
    UNASSIGNED_CANDIDATES,
    RECOVERY_SCAN_THROTTLED,
}

internal data class HpBarFrameDiagnostics(
    val measurements: Map<ActivePokemonSide, ActiveHpBarMeasurement>,
    val outcomes: Map<ActivePokemonSide, HpBarLocatorOutcome>,
    val timings: HpBarLocatorTimings? = null,
    /** Existing final-pass geometry only, for conservative scheduler checks; never another pixel search. */
    val candidates: List<ActiveHpBarMeasurement>? = null,
) {
    companion object {
        fun unavailable(outcome: HpBarLocatorOutcome) = HpBarFrameDiagnostics(
            emptyMap(), ActivePokemonSide.entries.associateWith { outcome },
        )
    }
}

/**
 * One geometry pass shared by the two HP witnesses. Search stays inside the
 * calibrated vertical battlefield band, but includes both horizontal end caps
 * when the camera shifts. Neither tracking nor recovery writes calibration.
 */
internal class LiveBattlefieldHpTracker(
    private val calibration: BattleCalibration,
    private val elapsedTimeNanos: () -> Long = System::nanoTime,
    private val threadCpuTimeNanos: () -> Long? = ::hpLocatorThreadCpuTimeNanos,
    private val acquisition: HpAcquisitionCalibration? = null,
) {
    val learnsAcquisition get() = acquisition != null

    @Synchronized fun observeOrdinaryPair(at: Long, player: CompleteHpBarSample, opponent: CompleteHpBarSample) {
        acquisition?.observe(at, player, opponent)
    }

    private val tracker = BattlefieldHpTracker()
    private val species = mutableMapOf<ActivePokemonSide, Pair<String, Long>>()
    private val appearanceBoundaries = mutableMapOf<ActivePokemonSide, Long>()
    private var latestFrameAt: Long? = null
    private var lastWideScanAt: Long? = null
    private var cachedAt: Long? = null
    private var cachedSize: Pair<Int, Int>? = null
    private var cachedSource: HpCropLookback.Source? = null
    private var cachedProfile: String? = null
    private var cachedRegions: Map<ActivePokemonSide, BattleCropBounds>? = null
    private var cached = HpBarFrameDiagnostics(emptyMap(), emptyMap())
    private var recoveryEpoch = 0L
    private var recoveryInFlight = false
    private val returnAnchors = mutableMapOf<ActivePokemonSide, Pair<Long, ActiveHpBarMeasurement>>()

    internal class RecoveryRequest(
        val at: Long,
        val size: Pair<Int, Int>,
        val epoch: Long,
        val regions: Map<ActivePokemonSide, BattleCropBounds>,
        val missing: Set<ActivePokemonSide>,
        val assignment: BattlefieldHpTracker,
        val boundaries: Map<ActivePokemonSide, Long>,
    ) {
        val bounds = BattleCropBounds(0, regions.values.minOf { it.top }, size.first, regions.values.maxOf { it.bottom })
    }

    internal data class LiveLocation(val local: HpBarFrameDiagnostics, val recovery: RecoveryRequest?)

    @Synchronized fun invalidateRecovery() {
        acquisition?.boundary()
        recoveryEpoch++
        lastWideScanAt = null
        returnAnchors.clear()
    }

    /** Only called for two independently remeasured normal-camera outlines. */
    @Synchronized fun acceptCameraReturn(side: ActivePokemonSide, bar: ActiveHpBarMeasurement, at: Long): Boolean {
        if (at <= (appearanceBoundaries[side] ?: Long.MIN_VALUE) || latestFrameAt?.let { at < it } == true) return false
        if (!tracker.acceptRecovery(side, bar, at)) return false
        returnAnchors[side] = at to bar
        return true
    }

    /** Only the freshly verified return outline can extend the ordinary band temporarily. */
    private fun returnTerritory(side: ActivePokemonSide, normal: BattleCropBounds,
        height: Int, at: Long): BattleCropBounds {
        val (anchorAt, bar) = returnAnchors[side] ?: return normal
        if (at - anchorAt !in 1..1_000_000_000L) return normal
        val padding = (bar.width * .30f).toInt()
        return normal.copy(top = minOf(normal.top, (bar.top - padding).coerceAtLeast(0)),
            bottom = maxOf(normal.bottom, (bar.bottom + padding).coerceAtMost(height)))
    }

    /** Capture-space territory for the receiving side; no pixels or cached measurement. */
    fun hpTerritory(side: ActivePokemonSide, frame: CapturedVisualFrame): BattleCropBounds? {
        val contract = if (side == ActivePokemonSide.PLAYER) BattleCropContracts.playerHpEvidence
            else BattleCropContracts.opponentHpEvidence
        return contract.bounds(calibration, frame)
    }

    @Synchronized fun reset(side: ActivePokemonSide) {
        tracker.reset(side)
        species.remove(side)
        cachedAt = null
        invalidateRecovery()
    }

    /** A new visit by the SAME species is also a new geometry/identity interval. */
    @Synchronized fun appearanceBoundary(side: ActivePokemonSide, at: Long) {
        if (at <= (appearanceBoundaries[side] ?: Long.MIN_VALUE)) return
        appearanceBoundaries[side] = at
        reset(side)
    }

    @Synchronized fun observeSpecies(side: ActivePokemonSide, name: String, at: Long) {
        val previous = species[side]
        if (previous != null && at < previous.second) return
        if (previous?.first != name) {
            reset(side)
        }
        species[side] = name to at
    }

    fun measure(frame: CapturedVisualFrame, side: ActivePokemonSide): ActiveHpBarMeasurement? = measureFrame(frame)[side]

    fun measureFrame(frame: CapturedVisualFrame): Map<ActivePokemonSide, ActiveHpBarMeasurement> =
        measureFrameWithDiagnostics(frame).measurements

    fun measureFrameWithDiagnostics(frame: CapturedVisualFrame): HpBarFrameDiagnostics =
        locateFrame(frame, null)

    fun locateLiveFrame(frame: CapturedVisualFrame): LiveLocation {
        var recovery: RecoveryRequest? = null
        val result = locateFrame(frame) { recovery = it }
        return LiveLocation(result, recovery)
    }

    private fun locateFrame(
        frame: CapturedVisualFrame,
        deferRecovery: ((RecoveryRequest) -> Unit)?,
    ): HpBarFrameDiagnostics = withTiming { timing ->
        val bitmap = frame.bitmap
        measureFrameLocked(
            width = bitmap.width,
            height = bitmap.height,
            at = frame.capturedAtMonotonicTimeNanos,
            resolveRegions = {
                ActivePokemonSide.entries.mapNotNull { side ->
                    hpTerritory(side, frame)?.let {
                        side to returnTerritory(side, it, bitmap.height, frame.capturedAtMonotonicTimeNanos)
                    }
                }.toMap()
            },
            scan = { scanFrame(frame, it, timing) },
            canObserve = { observable(frame, it) },
            timing = timing,
            source = frame.geometry?.source,
            profileId = frame.geometry?.layout?.profileId,
            verification = HpOutlineVerification(frame),
            deferRecovery = deferRecovery,
        )
    }

    private fun observable(frame: CapturedVisualFrame, bar: ActiveHpBarMeasurement) =
        frame.canObserve(BattleCropBounds(bar.left, bar.top, bar.right, bar.bottom))

    private fun scanFrame(
        frame: CapturedVisualFrame, bounds: BattleCropBounds, timing: HpBarLocatorTimingProbe,
    ): List<ActiveHpBarMeasurement> {
        val bitmap = frame.bitmap
        val w = bounds.right - bounds.left
        val h = bounds.bottom - bounds.top
        val pixels = timing.measure(HpBarLocatorStage.PIXEL_EXTRACTION) {
            IntArray(w * h).also { bitmap.getPixels(it, 0, w, bounds.left, bounds.top, w, h) }
        }
        return timing.measure(HpBarLocatorStage.GEOMETRY_DETECTION) {
            ActiveHpBarMeasurer.measureAll(w, h, bitmap.width * 2 / 7, pixels)
        }.map {
            it.copy(left = it.left + bounds.left, right = it.right + bounds.left,
                top = it.top + bounds.top, bottom = it.bottom + bounds.top)
        }
    }

    fun recoverLiveFrame(frame: CapturedVisualFrame, request: RecoveryRequest): HpBarFrameDiagnostics? =
        recoverLiveFrame(request, HpOutlineVerification(frame)) { bounds, timing ->
            scanFrame(frame, bounds, timing).filter { observable(frame, it) }
        }

    /**
     * Only one wide scan can run. Pixel extraction and detection run outside
     * the locator monitor. Use the source frame's assignment context, not
     * a later frame's camera, and never overwrite a newer per-side reading.
     */
    internal fun recoverLiveFrame(
        request: RecoveryRequest,
        verification: HpOutlineVerification? = null,
        scan: (BattleCropBounds, HpBarLocatorTimingProbe) -> List<ActiveHpBarMeasurement>,
    ): HpBarFrameDiagnostics? {
        val requestedAt = elapsedTimeNanos()
        val cpuStarted = threadCpuTimeNanos()
        val timing = synchronized(this) {
            val started = elapsedTimeNanos()
            if (recoveryInFlight || latestFrameAt != request.at || !isCurrent(request, started) ||
                !recoveryAllowed(request.at)) return null
            recoveryInFlight = true
            lastWideScanAt = request.at
            HpBarLocatorTimingProbe(elapsedTimeNanos, threadCpuTimeNanos, cpuStarted, started - requestedAt)
        }
        try {
            val bars = timing.measure(HpBarLocatorStage.RECOVERY_SEARCH) { scan(request.bounds, timing) }
            val measurements = timing.measure(HpBarLocatorStage.ASSIGNMENT) {
                val assigned = request.assignment.assign(request.size.first, request.at, request.regions, bars,
                    appearanceBoundaries = request.boundaries, commit = false, verification = verification)
                synchronized(this) {
                    if (!isCurrent(request, elapsedTimeNanos())) emptyMap() else assigned.filter { (side, bar) ->
                        side in request.missing && tracker.acceptRecovery(side, bar, request.at)
                    }
                }
            }
            // Recovery results do not replay frame-level departure/forecast
            // state transitions. Only their original source-side readings pass on.
            return HpBarFrameDiagnostics(measurements, emptyMap(), timing.finish())
        } finally {
            synchronized(this) { recoveryInFlight = false }
        }
    }

    private fun isCurrent(request: RecoveryRequest, now: Long) =
        recoveryEpoch == request.epoch && cachedSize == request.size && cachedRegions == request.regions &&
            now - request.at in 0L..MAX_RECOVERY_AGE_NANOS

    private fun recoveryAllowed(at: Long) = lastWideScanAt?.let { at - it >= RECOVERY_INTERVAL_NANOS } ?: true

    private companion object {
        const val RECOVERY_INTERVAL_NANOS = 250_000_000L
        // Includes delivery, local search and the one deferred scan. Do not
        // extend lock continuity, color history or downstream HP freshness.
        const val MAX_RECOVERY_AGE_NANOS = 2_000_000_000L
    }

    /** Pure scan seam: live pixels and recorded/test candidates use the same cache and search policy. */
    internal fun measureFrameWithDiagnostics(
        width: Int,
        height: Int,
        at: Long,
        resolveRegions: () -> Map<ActivePokemonSide, BattleCropBounds>,
        scan: (BattleCropBounds) -> List<ActiveHpBarMeasurement>,
        canObserve: (ActiveHpBarMeasurement) -> Boolean,
    ): HpBarFrameDiagnostics = withTiming { timing ->
        measureFrameLocked(width, height, at, resolveRegions, scan, canObserve, timing)
    }

    internal fun locateLiveFrame(
        width: Int, height: Int, at: Long,
        regions: Map<ActivePokemonSide, BattleCropBounds>,
        verification: HpOutlineVerification? = null,
        source: HpCropLookback.Source? = null,
        scan: (BattleCropBounds) -> List<ActiveHpBarMeasurement>,
    ): LiveLocation {
        var recovery: RecoveryRequest? = null
        val local = withTiming { timing ->
            measureFrameLocked(width, height, at, { regions }, scan, { true }, timing,
                source = source, verification = verification) { recovery = it }
        }
        return LiveLocation(local, recovery)
    }

    private fun withTiming(work: (HpBarLocatorTimingProbe) -> HpBarFrameDiagnostics): HpBarFrameDiagnostics {
        val cpuStarted = threadCpuTimeNanos()
        val requestedAt = elapsedTimeNanos()
        return synchronized(this) {
            val acquiredAt = elapsedTimeNanos()
            val timing = HpBarLocatorTimingProbe(elapsedTimeNanos, threadCpuTimeNanos, cpuStarted, acquiredAt - requestedAt)
            work(timing).copy(timings = timing.finish())
        }
    }

    /** Caller holds this tracker's existing monitor for the complete state/scan pass. */
    private fun measureFrameLocked(
        width: Int,
        height: Int,
        at: Long,
        resolveRegions: () -> Map<ActivePokemonSide, BattleCropBounds>,
        scan: (BattleCropBounds) -> List<ActiveHpBarMeasurement>,
        canObserve: (ActiveHpBarMeasurement) -> Boolean,
        timing: HpBarLocatorTimingProbe,
        source: HpCropLookback.Source? = null,
        profileId: String? = null,
        verification: HpOutlineVerification? = null,
        deferRecovery: ((RecoveryRequest) -> Unit)? = null,
    ): HpBarFrameDiagnostics {
        val size = width to height
        if (latestFrameAt?.let { at < it } == true) {
            return HpBarFrameDiagnostics.unavailable(HpBarLocatorOutcome.OUT_OF_ORDER_FRAME)
        }
        if (cachedSize != null && (cachedSize != size || cachedSource != source || cachedProfile != profileId)) {
            ActivePokemonSide.entries.forEach(tracker::reset)
            cachedAt = null
            invalidateRecovery()
        }
        if (cachedAt != at) {
            latestFrameAt = at
            val regions = resolveRegions()
            // A delayed result must not re-enter after its effective HP
            // bands changed, including an excursion through a return camera.
            if (cachedRegions != null && cachedRegions != regions) {
                recoveryEpoch++
                lastWideScanAt = null
            }
            cachedRegions = regions
            if (regions.size != 2) return HpBarFrameDiagnostics.unavailable(HpBarLocatorOutcome.INVALID_CALIBRATION)
            var rawCandidates = emptyList<ActiveHpBarMeasurement>()
            var observableCandidates = emptyList<ActiveHpBarMeasurement>()
            fun scanWindows(windows: List<BattleCropBounds>): List<ActiveHpBarMeasurement> {
                val raw = mutableListOf<ActiveHpBarMeasurement>()
                observableCandidates = windows.flatMap { bounds ->
                    scan(bounds).also(raw::addAll).filter(canObserve)
                }
                rawCandidates = raw
                return observableCandidates
            }
            // The optional layout estimate moves only a fresh opponent search.
            // Tracking, calibrated evidence crops and recovery keep their own bounds.
            acquisition?.begin(source, profileId, regions, at)
            val windows = tracker.searchWindows(width, regions, acquisition)
            val local = if (windows.isEmpty()) emptyList() else timing.measure(HpBarLocatorStage.LOCAL_SEARCH) {
                scanWindows(windows)
            }
            val recoveryAllowed = recoveryAllowed(at)
            var measurements = timing.measure(HpBarLocatorStage.ASSIGNMENT) {
                // A partial narrow result is provisional when this frame will
                // also search the full band. Do not let its home-size lock
                // reject the real bar found by that final recovery pass.
                if (deferRecovery == null) {
                    tracker.assign(width, at, regions, local, commitPartial = !recoveryAllowed,
                        appearanceBoundaries = appearanceBoundaries, verification = verification)
                } else {
                    tracker.refreshLocal(width, at, regions, local, appearanceBoundaries, verification)
                }
            }
            var wideScanPerformed = false
            if (measurements.size < 2 && recoveryAllowed && deferRecovery != null) {
                deferRecovery(RecoveryRequest(at, size, recoveryEpoch, regions,
                    ActivePokemonSide.entries.toSet() - measurements.keys, tracker.snapshot(), appearanceBoundaries.toMap()))
            }
            if (measurements.size < 2 && recoveryAllowed && deferRecovery == null) {
                val bounds = BattleCropBounds(0, regions.values.minOf { it.top }, width, regions.values.maxOf { it.bottom })
                val recovered = timing.measure(HpBarLocatorStage.RECOVERY_SEARCH) { scanWindows(listOf(bounds)) }
                measurements = timing.measure(HpBarLocatorStage.ASSIGNMENT) {
                    tracker.assign(width, at, regions, recovered, appearanceBoundaries = appearanceBoundaries,
                        verification = verification)
                }
                lastWideScanAt = at
                wideScanPerformed = true
            }
            cached = HpBarFrameDiagnostics(measurements, ActivePokemonSide.entries.associateWith { side ->
                // A band-compatible candidate is not necessarily owned by this
                // side. Report unassigned geometry rather than guessing why a
                // combatant's bar was absent or which battle phase was active.
                val region = regions.getValue(side)
                fun ActiveHpBarMeasurement.inBand() = top >= region.top && bottom <= region.bottom
                when {
                    side in measurements -> HpBarLocatorOutcome.FOUND
                    windows.isEmpty() && !wideScanPerformed -> HpBarLocatorOutcome.RECOVERY_SCAN_THROTTLED
                    rawCandidates.none { it.inBand() } -> HpBarLocatorOutcome.NO_CANDIDATE
                    observableCandidates.none { it.inBand() } -> HpBarLocatorOutcome.OBSCURED_CANDIDATES
                    else -> HpBarLocatorOutcome.UNASSIGNED_CANDIDATES
                }
            }, candidates = rawCandidates)
            cachedAt = at
            cachedSize = size
            cachedSource = source
            cachedProfile = profileId
        } else {
            // Cached geometry/outcomes are shared, but cached work timings must
            // never be reported as a second search or assignment pass.
            timing.workPerformed = false
        }
        return cached
    }
}

/** Pixel-only core, so recorded source frames exercise exactly the live locator. */
internal class BattlefieldHpTracker {
    private data class Track(val home: ActiveHpBarMeasurement, val latest: ActiveHpBarMeasurement, val at: Long)
    private val tracks = mutableMapOf<ActivePokemonSide, Track>()

    fun reset(side: ActivePokemonSide) { tracks.remove(side) }

    fun searchWindows(width: Int, regions: Map<ActivePokemonSide, BattleCropBounds>,
        acquisition: HpAcquisitionCalibration? = null): List<BattleCropBounds> =
        ActivePokemonSide.entries.mapNotNull { side ->
            val region = regions[side] ?: return@mapNotNull null
            val track = tracks[side]
            track?.let { trackingWindow(width, region, it.latest) }?.let { return@mapNotNull it }
            val start = acquisitionWindow(width, region) ?: return@mapNotNull null
            if (track == null && side == ActivePokemonSide.OPPONENT) acquisition?.aim(start) ?: start else start
        }

    fun trackingWindows(width: Int, regions: Map<ActivePokemonSide, BattleCropBounds>): List<BattleCropBounds> =
        ActivePokemonSide.entries.mapNotNull { side ->
            val track = tracks[side] ?: return@mapNotNull null
            val region = regions[side] ?: return@mapNotNull null
            trackingWindow(width, region, track.latest)
        }

    private fun trackingWindow(width: Int, region: BattleCropBounds, bar: ActiveHpBarMeasurement): BattleCropBounds? {
        val margin = (bar.width * .30f).toInt().coerceAtLeast(12)
        return BattleCropBounds(
            (bar.left - margin).coerceAtLeast(0),
            (bar.top - margin).coerceAtLeast(region.top),
            (bar.right + margin).coerceAtMost(width),
            (bar.bottom + margin).coerceAtMost(region.bottom),
        ).takeIf { it.bottom - it.top >= 24 && it.right - it.left >= 32 }
    }

    private fun acquisitionWindow(width: Int, region: BattleCropBounds): BattleCropBounds? {
        val centerY = region.top + (region.bottom - region.top) / 2
        // The central third leaves room for the full outline and a modest
        // initial camera offset. Small, tightly calibrated crops keep their
        // available height. Horizontal margin retains both real end caps when
        // the saved crop hugs the bar; this never changes the saved calibration.
        val halfHeight = ((region.bottom - region.top) / 6).coerceAtLeast(24)
        val marginX = (width * 2 / 7 * .30f).toInt().coerceAtLeast(12)
        return BattleCropBounds(
            (region.left - marginX).coerceAtLeast(0),
            (centerY - halfHeight).coerceAtLeast(region.top),
            (region.right + marginX).coerceAtMost(width),
            (centerY + halfHeight).coerceAtMost(region.bottom),
        ).takeIf { it.bottom - it.top >= 24 && it.right - it.left >= 32 }
    }

    fun measure(
        width: Int,
        height: Int,
        at: Long,
        regions: Map<ActivePokemonSide, BattleCropBounds>,
        pixelAt: (Int, Int) -> Int,
    ): Map<ActivePokemonSide, ActiveHpBarMeasurement> {
        if (regions.size != 2 || width <= 0 || height <= 0) return emptyMap()
        val top = regions.values.minOf { it.top }.coerceIn(0, height)
        val bottom = regions.values.maxOf { it.bottom }.coerceIn(top, height)
        val pixels = IntArray(width * (bottom - top))
        for (y in top until bottom) for (x in 0 until width) pixels[(y - top) * width + x] = pixelAt(x, y)
        return measurePixels(width, height, at, regions, pixels)
    }

    internal fun measurePixels(
        width: Int,
        height: Int,
        at: Long,
        regions: Map<ActivePokemonSide, BattleCropBounds>,
        pixels: IntArray,
    ): Map<ActivePokemonSide, ActiveHpBarMeasurement> {
        val top = regions.values.minOf { it.top }.coerceIn(0, height)
        val bottom = regions.values.maxOf { it.bottom }.coerceIn(top, height)
        // GO's active bars are about 2/7 of the source width. This bound excludes
        // the much smaller benched HP bars and does not depend on crop width.
        val candidates = ActiveHpBarMeasurer.measureAll(width, bottom - top, width * 2 / 7, pixels).map { it.copy(top = it.top + top, bottom = it.bottom + top) }
        val band = BattleCropBounds(0, top, width, bottom)
        val verification = HpOutlineVerification(width, height, band) { bar ->
            TrackedTerminalHpBarMeasurer.measureComplete(width, height, bar, band) { x, y ->
                pixels[(y - top) * width + x]
            }
        }
        return assign(width, at, regions, candidates, verification = verification)
    }

    fun snapshot() = BattlefieldHpTracker().also { it.tracks.putAll(tracks) }

    fun acceptRecovery(side: ActivePokemonSide, bar: ActiveHpBarMeasurement, at: Long): Boolean {
        val old = tracks[side]
        if (old != null && at <= old.at) return false
        tracks[side] = Track(old?.home ?: bar, bar, at)
        return true
    }

    fun refreshLocal(
        width: Int, at: Long, regions: Map<ActivePokemonSide, BattleCropBounds>,
        candidates: List<ActiveHpBarMeasurement>, appearanceBoundaries: Map<ActivePokemonSide, Long>,
        verification: HpOutlineVerification? = null,
    ): Map<ActivePokemonSide, ActiveHpBarMeasurement> {
        val assigned = assign(width, at, regions, candidates, appearanceBoundaries = appearanceBoundaries,
            commit = false, verification = verification)
        // A lone midpoint candidate is not acquisition proof. Only an already
        // confirmed, recent outline can advance without a second side or wide scan.
        val confirmed = if (assigned.size == 2) assigned else assigned.filter { (side, bar) ->
            val old = tracks[side] ?: return@filter false
            at - old.at in 0..CONTINUITY_NANOS && sameOutline(old.latest, bar)
        }
        confirmed.forEach { (side, bar) -> acceptRecovery(side, bar, at) }
        return confirmed
    }

    private fun compatibleDimensions(bar: ActiveHpBarMeasurement, reference: ActiveHpBarMeasurement) =
        ActiveHpBarGeometry.matchesSize(bar.width, bar.bottom - bar.top,
            reference.width, reference.bottom - reference.top)

    internal fun assign(
        width: Int,
        at: Long,
        regions: Map<ActivePokemonSide, BattleCropBounds>,
        measurements: List<ActiveHpBarMeasurement>,
        commitPartial: Boolean = true,
        appearanceBoundaries: Map<ActivePokemonSide, Long> = emptyMap(),
        commit: Boolean = true,
        verification: HpOutlineVerification? = null,
    ): Map<ActivePokemonSide, ActiveHpBarMeasurement> {
        // A thick outline, or a white sprite behind it, can generate several
        // nested row pairs for one bar. Keep the strongest rectangle when the
        // candidates share an edge and most of their vertical interior. Merely
        // comparing their top rows left tall duplicates behind, making two
        // visible bars look like three and suppressing BOTH combatants.
        val distinct = mutableListOf<ActiveHpBarMeasurement>()
        measurements.sortedByDescending { it.confidence }.forEach { candidate ->
            if (distinct.none { sameOutline(it, candidate) || weakerOverlappingArtwork(it, candidate) }) distinct += candidate
        }
        // At first acquisition GO can cover a rail while a strip of sprite
        // artwork survives the color scan. Do not make that strip the home
        // size for the entire visit. A sole verified bar must still pass the
        // ordinary single-side test below. Never relax a lock already held.
        val conflictingStart = distinct.size == 2 && tracks.isEmpty() && verification != null &&
            !compatibleDimensions(distinct[0], distinct[1]) && !compatibleDimensions(distinct[1], distinct[0])
        val bars = if (distinct.size > 2 || conflictingStart)
            verification?.verifiedOutlines(distinct, ::sameOutline) ?: return emptyMap()
        else distinct
        fun inBand(side: ActivePokemonSide, bar: ActiveHpBarMeasurement): Boolean {
            if (at <= (appearanceBoundaries[side] ?: Long.MIN_VALUE)) return false
            val region = regions[side] ?: return false
            return bar.top >= region.top && bar.bottom <= region.bottom
        }
        fun sameSize(side: ActivePokemonSide, bar: ActiveHpBarMeasurement): Boolean = tracks[side]?.home?.let {
            compatibleDimensions(bar, it)
        } ?: true

        val selected = mutableMapOf<ActivePokemonSide, ActiveHpBarMeasurement>()
        if (bars.size == 2) {
            val ordered = bars.sortedBy { it.centerX }
            // Two visibly separate bars retain left/player and right/opponent
            // order even while both move toward the middle during a charge.
            if (ordered[1].centerX - ordered[0].centerX > width * .12f) {
                listOf(ActivePokemonSide.PLAYER, ActivePokemonSide.OPPONENT).forEachIndexed { i, side ->
                    if (inBand(side, ordered[i]) && sameSize(side, ordered[i])) selected[side] = ordered[i]
                }
            }
        } else if (bars.size == 1) {
            val bar = bars.single()
            val obviousSide = when {
                bar.centerX < width * .40f -> ActivePokemonSide.PLAYER
                bar.centerX > width * .60f -> ActivePokemonSide.OPPONENT
                else -> null
            }
            val possible = ActivePokemonSide.entries.filter { side ->
                if (!inBand(side, bar) || !sameSize(side, bar)) return@filter false
                val track = tracks[side]
                if (obviousSide != null) return@filter side == obviousSide
                // One centered bar could be the attacker OR the recipient. Only
                // continuous motion from a uniquely owned lock can carry a side
                // into this area. An announcement alone cannot assign the camera.
                track != null && at - track.at in 0..CONTINUITY_NANOS &&
                    abs(bar.centerX - track.latest.centerX) <= track.home.width * .25f
            }
            possible.singleOrNull()?.let { selected[it] = bar }
        }
        // After resolving surplus shapes, both sides must also pass the normal ownership gates.
        if (distinct.size > 2 && selected.size != 2) return emptyMap()
        if (commit && (commitPartial || selected.size == ActivePokemonSide.entries.size)) {
            selected.forEach { (side, bar) -> tracks[side] = Track(tracks[side]?.home ?: bar, bar, at) }
        }
        return selected
    }

    private fun sameOutline(a: ActiveHpBarMeasurement, b: ActiveHpBarMeasurement): Boolean {
        if (abs(a.left - b.left) >= 5 || abs(a.right - b.right) >= 5) return false
        if (abs(a.top - b.top) >= 5 && abs(a.bottom - b.bottom) >= 5) return false
        val overlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        val smallerHeight = minOf(a.bottom - a.top, b.bottom - b.top)
        return smallerHeight > 0 && overlap >= smallerHeight * .75f
    }

    private fun weakerOverlappingArtwork(stronger: ActiveHpBarMeasurement, weaker: ActiveHpBarMeasurement): Boolean {
        // Orange Pokémon art can extend one apparent pulsing outline sideways,
        // while the real white rectangle is still complete. Unlike nested edge
        // duplicates, these candidates do not have matching end caps. Suppress
        // only a substantially weaker rectangle occupying the SAME bar area;
        // a separate shape or an equally plausible alternative stays ambiguous.
        if (stronger.confidence < .85f || stronger.confidence - weaker.confidence < .15f) return false
        val overlapWidth = minOf(stronger.right, weaker.right) - maxOf(stronger.left, weaker.left)
        val overlapHeight = minOf(stronger.bottom, weaker.bottom) - maxOf(stronger.top, weaker.top)
        val smallerHeight = minOf(stronger.bottom - stronger.top, weaker.bottom - weaker.top)
        return overlapWidth >= maxOf(stronger.width, weaker.width) * .80f &&
            smallerHeight > 0 && overlapHeight >= smallerHeight * .75f
    }

    private companion object { const val CONTINUITY_NANOS = 500_000_000L }
}
