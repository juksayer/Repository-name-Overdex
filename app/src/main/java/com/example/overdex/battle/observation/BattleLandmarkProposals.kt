package com.example.overdex.battle.observation

import java.util.EnumMap
import kotlin.math.abs
import kotlin.math.roundToInt

/** Diagnostic only. A proposed rectangle never becomes a region or a frame assignment. */
internal data class LandmarkTrial(
    val phase: Phase,
    val support: List<Long> = emptyList(),
    val box: BattleCropBounds? = null,
    val contained: Boolean? = null,
) {
    enum class Phase { UNAVAILABLE, EXCLUDED, LATE, COVERED, PENDING, REJECTED, PROPOSED, HIDDEN, SCORED }
}

private typealias Phase = LandmarkTrial.Phase

/**
 * One forward pass per recording or diagnostic session. Freeze the first supported
 * correction for each field, then measure its successes AND failures on later frames.
 * Holds at most three small observations per field. Never keeps an image or a frame.
 */
internal class BattleLandmarkProposals {
    private data class Sample(val sequence: Long, val time: Long, val seen: BattleCropBounds)
    private class Field(val assigned: BattleCropBounds) {
        val recent = ArrayDeque<Sample>(3)
        var frozen: LandmarkTrial? = null
    }

    private val fields = EnumMap<BattleRegionId, Field>(BattleRegionId::class.java)
    private var source: HpCropLookback.Source? = null
    private var profile: String? = null
    private var lastTime = Long.MIN_VALUE
    private var lastSequence = Long.MIN_VALUE

    fun evaluate(frame: BattleFrameGeometry, rows: List<BattleLandmarkComparison>): List<BattleLandmarkComparison> {
        val next = frame.source
        val previous = source
        if (previous != null && previous.matchId == next.matchId) {
            val stale = next.attempt < previous.attempt || (next.attempt == previous.attempt &&
                (next.stream < previous.stream || frame.capturedAtNanos <= lastTime ||
                    (next.stream == previous.stream && frame.acquiredSequence <= lastSequence)))
            if (stale) return rows.map { it.copy(trial = LandmarkTrial(Phase.LATE)) }
        }
        if (next != previous || profile != frame.layout.profileId) fields.clear()
        source = next
        profile = frame.layout.profileId
        lastTime = frame.capturedAtNanos
        lastSequence = frame.acquiredSequence

        val measured = rows.filter { it.landmark.status == BattleLandmark.Status.MEASURED }
            .associate { it.landmark.region to it.landmark.bounds }
        val left = measured[BattleRegionId.PLAYER_HP]
        val right = measured[BattleRegionId.OPPONENT_HP]
        val center = rows.find { it.landmark.region == BattleRegionId.CHARGED_IMPACT_HP }
        val paired = left != null && right != null && left.right <= right.left &&
            center?.landmark?.status == BattleLandmark.Status.UNAVAILABLE
        return rows.map { row ->
            val eligible = when (row.landmark.region) {
                BattleRegionId.PLAYER_HP, BattleRegionId.OPPONENT_HP -> paired
                BattleRegionId.CHARGED_IMPACT_HP -> left == null && right == null
                else -> true
            }
            row.copy(trial = observe(row, next, eligible))
        }
    }

    private fun observe(row: BattleLandmarkComparison, image: HpCropLookback.Source, eligible: Boolean): LandmarkTrial {
        val id = row.landmark.region
        val saved = row.assigned
        if (saved == null) {
            fields.remove(id)
            return LandmarkTrial(Phase.EXCLUDED)
        }
        // A manual edit can keep the same profile ID.
        val field = fields[id]?.takeIf { it.assigned == saved } ?: Field(saved).also { fields[id] = it }
        val seen = row.landmark.bounds?.takeIf { row.landmark.status == BattleLandmark.Status.MEASURED }
        field.frozen?.let {
            return if (seen == null) it.copy(phase = Phase.HIDDEN)
            else it.copy(phase = Phase.SCORED, contained = checkNotNull(it.box).encloses(seen))
        }
        val window = field.recent
        if (seen == null || !eligible) {
            if (row.landmark.status != BattleLandmark.Status.UNAVAILABLE) window.clear()
            return LandmarkTrial(if (seen == null) Phase.UNAVAILABLE else Phase.EXCLUDED)
        }
        while (window.isNotEmpty() && (window.size >= 3 || lastTime - window.first().time > 2_000_000_000L)) {
            window.removeFirst()
        }
        window.addLast(Sample(lastSequence, lastTime, seen))
        if (saved.encloses(seen)) return LandmarkTrial(Phase.COVERED)
        if (window.size < 3) return LandmarkTrial(Phase.PENDING)

        val hp = id == BattleRegionId.PLAYER_HP || id == BattleRegionId.OPPONENT_HP ||
            id == BattleRegionId.CHARGED_IMPACT_HP
        val boxes = window.map { it.seen }
        val tolerance = maxOf(2, image.width / 100)
        fun agrees(edge: (BattleCropBounds) -> Int) = boxes.maxOf(edge) - boxes.minOf(edge) <= tolerance
        if (!agrees { it.left } || !agrees { it.right } ||
            (!hp && (!agrees { it.top } || !agrees { it.bottom }))) return LandmarkTrial(Phase.PENDING)

        val proposed = if (hp) hpCorridor(saved, boxes, image.width)
            else fixedField(saved, boxes, image.width, image.height)
        if (proposed == saved) return LandmarkTrial(Phase.PENDING)
        if (!bounded(saved, proposed, image, hp)) return LandmarkTrial(Phase.REJECTED)
        return LandmarkTrial(Phase.PROPOSED, window.map { it.sequence }, proposed).also {
            field.frozen = it
            window.clear()
        }
    }

    // Only widen repeatedly missed caps. Preserve every pixel of the original travel
    // corridor. Neither a bar's height on screen nor its lane identifies its owner.
    private fun hpCorridor(saved: BattleCropBounds, boxes: List<BattleCropBounds>, width: Int): BattleCropBounds {
        fun median(edge: (BattleCropBounds) -> Int) = boxes.map(edge).sorted()[1]
        val margin = (median { it.right - it.left } * .05f).roundToInt()
        return saved.copy(
            left = if (boxes.all { it.left < saved.left }) maxOf(0, median { it.left } - margin) else saved.left,
            right = if (boxes.all { it.right > saved.right }) minOf(width, median { it.right } + margin) else saved.right,
        )
    }

    // Correct only the axis with repeated clipping. Keep the original size when it
    // fits the observed envelope, with a small allowance for antialiasing and jitter.
    private fun fixedField(saved: BattleCropBounds, boxes: List<BattleCropBounds>, width: Int, height: Int): BattleCropBounds {
        val margin = maxOf(2, (width * .005f).roundToInt())
        fun axis(start: Int, end: Int, limit: Int, low: (BattleCropBounds) -> Int, high: (BattleCropBounds) -> Int): Pair<Int, Int> {
            if (!boxes.all { low(it) < start } && !boxes.all { high(it) > end }) return start to end
            val lo = maxOf(0, boxes.minOf(low) - margin)
            val hi = minOf(limit, boxes.maxOf(high) + margin)
            val size = maxOf(end - start, hi - lo)
            val pos = start.coerceIn(maxOf(0, hi - size), minOf(lo, limit - size))
            return pos to pos + size
        }
        val x = axis(saved.left, saved.right, width, { it.left }, { it.right })
        val y = axis(saved.top, saved.bottom, height, { it.top }, { it.bottom })
        return BattleCropBounds(x.first, y.first, x.second, y.second)
    }

    private fun bounded(old: BattleCropBounds, box: BattleCropBounds, image: HpCropLookback.Source, hp: Boolean): Boolean {
        fun BattleCropBounds.area() = (right - left).toLong() * (bottom - top)
        return box.right - box.left >= 16 && box.bottom - box.top >= 16 &&
            abs(box.left - old.left) <= image.width * .08 &&
            abs(box.top - old.top) <= image.height * .08 &&
            box.area() <= old.area() * (if (hp) 1.20 else 1.25)
    }
}
