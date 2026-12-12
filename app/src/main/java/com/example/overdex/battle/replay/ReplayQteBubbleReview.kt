package com.example.overdex.battle.replay

import com.example.overdex.model.PokemonType
import kotlinx.serialization.Serializable

/** Screen-relative decoration sampled from the calibrated original recording. */
@Serializable
data class ReplayQteBubbleReview(
    val type: PokemonType,
    val frames: List<Frame>,
    val firstClearVideoNanos: Long,
) {
    @Serializable
    data class Frame(val videoNanos: Long, val bubbles: List<ReplayReviewedQteBubble>)

    internal fun resolve(
        clock: ReplayCalibratedVideoClock,
        preparationAt: Long,
        releaseAt: Long,
    ): ReplayReviewedQte? {
        if (frames.size !in 1..360) return null
        val clear = clock.nativeVideoToArchiveNanos(firstClearVideoNanos) ?: return null
        if (clear !in (preparationAt + 1)..releaseAt) return null
        var previous = preparationAt - 1
        val sampled = frames.map { frame ->
            val at = clock.nativeVideoToArchiveNanos(frame.videoNanos) ?: return null
            if (at <= previous || at >= clear || frame.bubbles.size > 18 ||
                frame.bubbles.any { !it.valid() } ||
                frame.bubbles.map(ReplayReviewedQteBubble::id).distinct().size != frame.bubbles.size) return null
            previous = at
            ReplayReviewedQte.Sample(at, frame.bubbles)
        }
        if (sampled.first().bubbles.isEmpty() || sampled.last().bubbles.isEmpty() ||
            clear - sampled.last().atNanos > MAX_HOLD_NANOS) return null
        return ReplayReviewedQte(type, sampled, clear)
    }
}

/** Diameter is relative to screen width, with centers expressed in screen coordinates. */
@Serializable
data class ReplayReviewedQteBubble(
    val id: Int,
    val x: Float,
    val y: Float,
    val diameter: Float,
    val opacity: Float,
) {
    internal fun valid(): Boolean {
        if (id !in 0..4095 || diameter !in 0.01f..0.45f || opacity !in 0.01f..1f) return false
        // A measured partial circle can have its center beyond the visible edge.
        val radius = diameter / 2
        return x in -radius..(1f + radius) && y in -radius..(1f + radius)
    }

    internal fun toward(next: ReplayReviewedQteBubble, fraction: Float) = copy(
        x = x + (next.x - x) * fraction,
        y = y + (next.y - y) * fraction,
        diameter = diameter + (next.diameter - diameter) * fraction,
        opacity = opacity + (next.opacity - opacity) * fraction,
    )
}

data class ReplayReviewedQteFrame(val type: PokemonType, val bubbles: List<ReplayReviewedQteBubble>)

internal class ReplayReviewedQte(
    val type: PokemonType,
    private val samples: List<Sample>,
    private val clearAtNanos: Long,
) {
    internal data class Sample(val atNanos: Long, val bubbles: List<ReplayReviewedQteBubble>)

    fun frameAt(cursor: Long): ReplayReviewedQteFrame? {
        if (cursor !in samples.first().atNanos until clearAtNanos) return null
        val found = samples.binarySearchBy(cursor, selector = Sample::atNanos)
        val index = if (found >= 0) found else -found - 2
        val sample = samples[index]
        if (sample.bubbles.isEmpty() || cursor - sample.atNanos >= MAX_HOLD_NANOS) return null
        val next = samples.getOrNull(index + 1)
        if (cursor == sample.atNanos || next == null || next.atNanos - sample.atNanos > MAX_HOLD_NANOS) {
            return ReplayReviewedQteFrame(type, sample.bubbles)
        }
        val fraction = (cursor - sample.atNanos).toFloat() / (next.atNanos - sample.atNanos)
        // Only matched discs move between samples. Entry, disappearance and
        // the clear frame belong to the actual observed frame boundaries.
        return ReplayReviewedQteFrame(type, sample.bubbles.map { bubble ->
            next.bubbles.firstOrNull { it.id == bubble.id }?.let { bubble.toward(it, fraction) } ?: bubble
        })
    }
}

private const val MAX_HOLD_NANOS = 100_000_000L
