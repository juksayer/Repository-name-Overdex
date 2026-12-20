package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.model.AnchorRegion
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Short-lived, capture-space HP evidence. Normal strips and impact use separate budgets. */
internal class HpCropLookback(val impactRegion: AnchorRegion,
    private val prioritizeImpact: (Long) -> Boolean = { false }, val enabled: () -> Boolean) {
    data class Source(val stream: Long, val attempt: Long, val width: Int, val height: Int,
        val matchId: String? = null, val displayWidth: Int? = null, val displayHeight: Int? = null)

    class Crop internal constructor(val source: Source, val bounds: BattleCropBounds,
        val at: Long, val wallTime: Long, internal val epoch: Long, private val rgba: IntArray) {
        internal val bytes: Long get() = rgba.size.toLong() * Int.SIZE_BYTES

        fun pixelAt(x: Int, y: Int): Int {
            require(x in bounds.left until bounds.right && y in bounds.top until bounds.bottom)
            return Integer.rotateRight(rgba[(y - bounds.top) * (bounds.right - bounds.left) + x - bounds.left], 8)
        }
    }

    data class Counts(val copied: Long, val expired: Long, val capacityEvictions: Long, val rejected: Long)
    private data class NormalTarget(val bounds: BattleCropBounds, val width: Int, val height: Int, val at: Long)
    private class Lane(val byteLimit: Long, val interval: Long) {
        val crops = ArrayDeque<Crop>()
        var bytes = 0L
        var lastOffer = Long.MIN_VALUE
        fun clear() { crops.clear(); bytes = 0; lastOffer = Long.MIN_VALUE }
        fun removeOldest() { bytes -= crops.removeFirst().bytes }
    }

    private val normal = ActivePokemonSide.entries.associateWith { Lane(1_048_576, 16_000_000) }
    private val impact = Lane(8_388_608, 30_000_000)
    private val targets = mutableMapOf<ActivePokemonSide, NormalTarget>()
    private var source: Source? = null
    private var epoch = 0L
    private var copied = 0L
    private var expired = 0L
    private var capacityEvictions = 0L
    private var rejected = 0L

    @Synchronized fun clear() {
        epoch++
        targets.clear()
        normal.values.forEach(Lane::clear)
        impact.clear()
    }

    @Synchronized fun counts() = Counts(copied, expired, capacityEvictions, rejected)

    @Synchronized fun seed(side: ActivePokemonSide, width: Int, height: Int, at: Long,
                           anchor: ActiveHpBarMeasurement, territory: BattleCropBounds?,
                           capturedSource: Source? = null) {
        // A late locator must never teach the new stream an old tracking window.
        if (capturedSource != null && capturedSource != source) return
        if (at <= (targets[side]?.at ?: Long.MIN_VALUE)) return
        TrackedTerminalHpBarMeasurer.searchBounds(width, height, anchor, territory)?.let {
            targets[side] = NormalTarget(it, width, height, at)
        }
    }

    /** Runs on the capture thread. Copying happens outside the monitor while the image is open. */
    fun offer(source: Source, at: Long, wallTime: Long, impactBounds: BattleCropBounds?,
              statusBarBottom: Int, overlay: AnchorRegion?, badge: AnchorRegion?,
              copy: (BattleCropBounds) -> IntArray?) {
        val fastImpact = prioritizeImpact(at)
        val (epoch, work) = synchronized(this) {
            if (at < source.attempt) return
            val old = this.source
            if (old != source) {
                if (old != null && (source.stream < old.stream || source.attempt < old.attempt)) return
                clear()
                this.source = source
            }
            val targetsNow = normal.mapNotNull { (side, lane) ->
                val target = targets[side]?.takeIf { it.width == source.width && it.height == source.height &&
                    at - it.at in 0..MAX_NORMAL_ANCHOR_AGE_NANOS } ?: return@mapNotNull null
                lane to target.bounds
            } + listOfNotNull(impactBounds?.let { impact to it })
            epoch to targetsNow.filter { (lane, box) ->
                val interval = if (lane === impact && fastImpact) 16_000_000L else lane.interval
                if (lane.lastOffer != Long.MIN_VALUE && at - lane.lastOffer < interval) return@filter false
                lane.lastOffer = at
                val bytes = (box.right - box.left).toLong() * (box.bottom - box.top) * Int.SIZE_BYTES
                val visible = box.left >= 0 && box.top >= statusBarBottom && box.right in (box.left + 1)..source.width &&
                    box.bottom in (box.top + 1)..source.height && bytes in 1..lane.byteLimit &&
                    !overlaps(box, overlay, source) && !overlaps(box, badge, source)
                if (!visible) rejected++
                visible
            }
        }
        for ((lane, box) in work) {
            val pixels = copy(box)
            synchronized(this) {
                if (epoch != this.epoch || this.source != source) return@synchronized
                if (pixels == null || pixels.size != (box.right - box.left) * (box.bottom - box.top)) {
                    rejected++
                    return@synchronized
                }
                val crop = Crop(source, box, at, wallTime, epoch, pixels)
                while (lane.crops.isNotEmpty() && at - lane.crops.first().at > MAX_AGE_NANOS) {
                    lane.removeOldest()
                    expired++
                }
                while (lane.crops.size >= MAX_CROPS || lane.bytes + crop.bytes > lane.byteLimit) {
                    lane.removeOldest()
                    capacityEvictions++
                }
                lane.crops.addLast(crop)
                lane.bytes += crop.bytes
                copied++
            }
        }
    }

    @Synchronized fun normalBefore(side: ActivePokemonSide, source: Source, after: Long, before: Long): Crop? =
        recent(normal.getValue(side), source, after, before).lastOrNull()

    @Synchronized fun impactBefore(source: Source, after: Long, before: Long, limit: Int): List<Crop> =
        recent(impact, source, after, before).takeLast(limit)

    @Synchronized fun current(crop: Crop) = crop.epoch == epoch && crop.source == source

    private fun recent(lane: Lane, source: Source, after: Long, before: Long): List<Crop> {
        if (source != this.source) return emptyList()
        return lane.crops.filter { it.at > after && it.at < before && before - it.at <= MAX_AGE_NANOS }
    }

    private fun overlaps(box: BattleCropBounds, region: AnchorRegion?, source: Source): Boolean =
        region != null && box.right > region.x * source.width && box.bottom > region.y * source.height &&
            box.left < (region.x + region.width) * source.width && box.top < (region.y + region.height) * source.height

    companion object {
        const val MAX_AGE_NANOS = 350_000_000L
        private const val MAX_NORMAL_ANCHOR_AGE_NANOS = 500_000_000L
        private const val MAX_CROPS = 16
    }
}

/** Copy RGBA_8888 rows, respecting the plane's initial position and row padding. */
internal class HpRgbaRows(buffer: ByteBuffer, private val rowStride: Int, private val pixelStride: Int) {
    private val pixels = buffer.duplicate().order(ByteOrder.BIG_ENDIAN).asIntBuffer()

    fun copy(bounds: BattleCropBounds): IntArray? {
        if (pixelStride != Int.SIZE_BYTES || rowStride % Int.SIZE_BYTES != 0) return null
        val row = rowStride / Int.SIZE_BYTES
        val width = bounds.right - bounds.left
        val height = bounds.bottom - bounds.top
        if (bounds.left < 0 || bounds.top < 0 || width <= 0 || height <= 0 || bounds.right > row ||
            (bounds.bottom - 1L) * row + bounds.right > pixels.limit()) return null
        val copy = IntArray(width * height)
        for (y in 0 until height) {
            pixels.position((bounds.top + y) * row + bounds.left)
            pixels.get(copy, y * width, width)
        }
        return copy
    }
}
