package com.example.overdex.battle.observation

import com.example.overdex.model.AnchorRegion
import com.example.overdex.model.observation.CapturedVisualFrame

/** Match-local native opponent ball readings on the capture path. */
internal class OpponentBallLookback(
    private val region: AnchorRegion,
    private val onConfirmed: (Confirmed) -> Unit,
) {
    data class Reading(
        val at: Long,
        val wallTime: Long,
        val provenance: BattleCropProvenance,
        val argb: IntArray,
        val count: Int,
        val acquiredFrameSequence: Long? = null,
    ) {
        val bytes get() = argb.size * Int.SIZE_BYTES
    }

    data class Confirmed(
        val source: HpCropLookback.Source,
        val first: Reading,
        val second: Reading,
        val previousCount: Int?,
    ) {
        val count get() = first.count
    }

    private data class Sample(val at: Long, val reading: Reading?)
    private data class Check(val from: Long, val until: Long)
    private data class Baseline(val at: Long, val count: Int)
    private val recent = ArrayDeque<Sample>()
    private var bytes = 0
    private var attempt = Long.MIN_VALUE
    private var source: HpCropLookback.Source? = null
    private var sampledAt: Long? = null
    private var sampledSequence: Long? = null
    private var check: Check? = null
    private var cuesThrough = Long.MIN_VALUE
    private var baseline: Baseline? = null
    private data class Geometry(val source: HpCropLookback.Source, val bounds: BattleCropBounds?, val at: Long)
    private var geometry: Geometry? = null
    private var nextGeometryCheckAt = Long.MIN_VALUE

    /**
     * A published native frame can correct the crop for the acquired-frame reader.
     * This teaches coordinates only. Each acquired frame still has to show all
     * native ball slots and a drop still needs two distinct source frames.
     */
    fun refreshGeometry(source: HpCropLookback.Source, at: Long, locate: () -> BattleCropBounds?) {
        val probe = synchronized(this) {
            if (at < source.attempt || !selectAttempt(source.attempt) ||
                source.stream < maxOf(this.source?.stream ?: Long.MIN_VALUE, geometry?.source?.stream ?: Long.MIN_VALUE))
                return
            if (geometry?.source != source) {
                geometry = Geometry(source, null, at)
                nextGeometryCheckAt = Long.MIN_VALUE
            }
            if (at < nextGeometryCheckAt) return
            nextGeometryCheckAt = at + GEOMETRY_PROBE_INTERVAL
            geometry
        }
        val verified = locate() ?: return
        synchronized(this) {
            if (geometry === probe) geometry = Geometry(source, verified, at)
        }
    }

    /** Freeze the previous alignment at receipt for images without a published bitmap. */
    @Synchronized fun alignedBounds(source: HpCropLookback.Source, at: Long): BattleCropBounds? =
        geometry?.takeIf { it.source == source && it.at <= at }?.bounds

    fun offer(
        geometry: BattleFrameGeometry, published: CapturedVisualFrame?, wallTime: Long,
        statusBarBottom: Int, overlay: AnchorRegion?, copy: (BattleCropBounds) -> IntArray?,
    ) {
        sample(geometry.source, geometry.capturedAtNanos, wallTime, statusBarBottom, overlay, copy,
            geometry.acquiredSequence) {
            geometry.bounds(BattleCropContracts.opponentPokeBalls, published)
        }
    }

    fun offer(
        source: HpCropLookback.Source,
        at: Long,
        wallTime: Long,
        statusBarBottom: Int,
        overlay: AnchorRegion?,
        copy: (BattleCropBounds) -> IntArray?,
        acquiredFrameSequence: Long? = null,
    ) = sampleWithGeometry(source, at, wallTime, statusBarBottom, overlay, copy, acquiredFrameSequence) {
        val contract = BattleCropContracts.opponentPokeBalls
        BattleCropResolver.resolveBounds(region, source.width, source.height, contract.minimumSize, contract.areaInRegion)
    }

    internal fun sampleWithGeometry(
        source: HpCropLookback.Source,
        at: Long,
        wallTime: Long,
        statusBarBottom: Int,
        overlay: AnchorRegion?,
        copy: (BattleCropBounds) -> IntArray?,
        acquiredFrameSequence: Long? = null,
        assignedBounds: () -> BattleCropBounds?,
    ) = sample(source, at, wallTime, statusBarBottom, overlay, copy, acquiredFrameSequence) {
        alignedBounds(source, at) ?: assignedBounds()
    }

    internal fun sample(
        source: HpCropLookback.Source,
        at: Long,
        wallTime: Long,
        statusBarBottom: Int,
        overlay: AnchorRegion?,
        copy: (BattleCropBounds) -> IntArray?,
        acquiredFrameSequence: Long? = null,
        bounds: () -> BattleCropBounds?,
    ) {
        if (!beginSample(source, at, acquiredFrameSequence)) return
        val reading = bounds()?.let { read(source, at, wallTime, statusBarBottom, overlay, it, copy, acquiredFrameSequence) }
        acceptSample(source, at, reading)?.let(onConfirmed)
    }

    /** A side-qualified hint only schedules observation. Overlapping cues share the first deadline. */
    fun request(attempt: Long, cueAt: Long, now: Long = System.nanoTime()) {
        val confirmed = synchronized(this) {
            if (cueAt < attempt || now - cueAt !in 0 until HISTORY_AGE || !selectAttempt(attempt) ||
                cueAt <= cuesThrough) return
            cuesThrough = cueAt
            expireCheck(now)
            if (check != null) return
            openCheck(cueAt, now)
            // A delayed cue can immediately use frames acquired since its source time.
            var first: Reading? = null
            var confirmation: Confirmed? = null
            for (sample in recent) {
                if (sample.at > now) break
                val reading = sample.reading
                if (first != null && reading != null) confirmation = confirm(first, reading)
                if (confirmation != null) break
                first = reading
            }
            confirmation
        }
        confirmed?.let(onConfirmed)
    }

    /** The durable native count can seed the live baseline; old or increasing results cannot move it. */
    @Synchronized fun observeBaseline(attempt: Long, sourceAt: Long, count: Int) {
        if (sourceAt < attempt || count !in 1..3 || !selectAttempt(attempt)) return
        val old = baseline
        if (old != null && (sourceAt <= old.at || count >= old.count)) return
        baseline = Baseline(sourceAt, count)
    }

    /** Independent survival evidence can close the departure check that preceded it. */
    @Synchronized fun cancel(attempt: Long, observedAt: Long) {
        if (this.attempt != attempt || observedAt < attempt) return
        cuesThrough = maxOf(cuesThrough, observedAt)
        if (check?.let { observedAt >= it.from } == true) check = null
    }

    @Synchronized private fun beginSample(source: HpCropLookback.Source, at: Long, sequence: Long?): Boolean {
        if (at < source.attempt || !selectAttempt(source.attempt)) return false
        val old = this.source
        if (old != null && source.stream < old.stream) return false
        expireCheck(at)
        val interval = if (check != null) CHECK_INTERVAL else MONITOR_INTERVAL
        val last = sampledAt
        val lastSequence = sampledSequence
        if (old?.stream == source.stream && sequence != null && lastSequence != null && sequence <= lastSequence) return false
        val frameBudget = if (check != null) CHECK_FRAME_INTERVAL else MONITOR_FRAME_INTERVAL
        val framesElapsed = if (source == old && sequence != null && lastSequence != null) sequence - lastSequence else 0L
        if (last != null && (at <= last || source == old && at - last < interval && framesElapsed < frameBudget)) return false
        if (source != old) {
            clearHistory()
            this.source = source
        }
        sampledAt = at
        sampledSequence = sequence
        return true
    }

    private fun selectAttempt(next: Long): Boolean {
        if (next < attempt) return false
        if (next != attempt) {
            attempt = next
            source = null
            sampledAt = null
            sampledSequence = null
            baseline = null
            geometry = null
            nextGeometryCheckAt = Long.MIN_VALUE
            check = null
            cuesThrough = Long.MIN_VALUE
            clearHistory()
        }
        return true
    }

    private fun clearHistory() {
        recent.clear()
        bytes = 0
    }

    private fun read(
        source: HpCropLookback.Source,
        at: Long,
        wallTime: Long,
        statusBarBottom: Int,
        overlay: AnchorRegion?,
        bounds: BattleCropBounds,
        copy: (BattleCropBounds) -> IntArray?,
        acquiredFrameSequence: Long?,
    ): Reading? {
        val width = bounds.right - bounds.left
        val height = bounds.bottom - bounds.top
        val size = width.toLong() * height
        if (bounds.left < 0 || bounds.top < maxOf(0, statusBarBottom) || bounds.right > source.width ||
            bounds.bottom > source.height || width <= 0 || height <= 0 || size !in 1..MAX_FRAME_PIXELS) return null
        val provenance = BattleCropProvenance(BattleCropContracts.opponentPokeBalls.cropName, source.width, source.height, bounds)
        val overlayBounds = provenance.overlayBounds(overlay)
        val pixels = copy(bounds)?.takeIf { it.size.toLong() == size } ?: return null
        // MediaProjection rows are RGBA, while the resource counter and archived PNG use ARGB.
        for (i in pixels.indices) pixels[i] = Integer.rotateRight(pixels[i], 8)
        val count = OpponentBattleResourceCounter.pokeBallCount(width, height, overlayBounds) { x, y ->
            pixels[y * width + x]
        } ?: return null
        return Reading(at, wallTime, provenance.copy(hudBounds = overlayBounds), pixels, count, acquiredFrameSequence)
    }

    @Synchronized private fun acceptSample(source: HpCropLookback.Source, at: Long, reading: Reading?): Confirmed? {
        if (source != this.source || at != sampledAt) return null
        val bytesToAdd = reading?.bytes ?: 0
        while (recent.isNotEmpty() && (at - recent.first().at >= HISTORY_AGE ||
            bytes + bytesToAdd > HISTORY_BYTES)) bytes -= recent.removeFirst().reading?.bytes ?: 0
        expireCheck(at)
        val before = recent.lastOrNull()?.reading
        recent.addLast(Sample(at, reading))
        bytes += bytesToAdd
        if (reading == null) return null
        // A readable initial row supplies a baseline. Thereafter only a native decrease
        // wakes the check without another hint, and an unchanged pair leaves it open.
        if (check == null && reading.at > (baseline?.at ?: Long.MIN_VALUE) && reading.count < (baseline?.count ?: 4)) {
            openCheck(at, at)
        }
        return before?.let { confirm(it, reading) }
    }

    private fun openCheck(cueAt: Long, wakeAt: Long) {
        check = Check(cueAt, minOf(wakeAt + WINDOW, cueAt + HISTORY_AGE))
    }

    private fun expireCheck(at: Long) {
        if (check?.let { at >= it.until } == true) check = null
    }

    private fun confirm(first: Reading, second: Reading): Confirmed? {
        val currentSource = source ?: return null
        val window = check ?: return null
        val old = baseline
        if (first.at < window.from || first.at <= (old?.at ?: Long.MIN_VALUE) || second.at >= window.until ||
            second.at - first.at !in 1..MAX_PAIR_GAP || first.count != second.count ||
            first.count >= (old?.count ?: 4)) return null
        baseline = Baseline(first.at, first.count)
        check = null
        cuesThrough = maxOf(cuesThrough, second.at)
        return Confirmed(currentSource, first, second, old?.count)
    }

    private companion object {
        const val MONITOR_INTERVAL = PlayerSwitchBadgeLookback.INTERVAL
        const val CHECK_INTERVAL = 80_000_000L
        const val GEOMETRY_PROBE_INTERVAL = 250_000_000L
        // At higher source rates use both clocks, leaving draw time inside the
        // 30-frame budget even when a change follows the last idle sample.
        const val MONITOR_FRAME_INTERVAL = 8L
        const val CHECK_FRAME_INTERVAL = 4L
        const val MAX_PAIR_GAP = 1_000_000_000L
        const val WINDOW = TeamBadgeCaptureWindow.NANOS
        const val HISTORY_AGE = 2 * WINDOW
        const val HISTORY_BYTES = 1024 * 1024
        const val MAX_FRAME_PIXELS = (PlayerSwitchBadgeLookback.MAX_FRAME_BYTES / Int.SIZE_BYTES).toLong()
    }
}
