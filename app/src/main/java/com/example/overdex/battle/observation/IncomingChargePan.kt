package com.example.overdex.battle.observation

import kotlin.math.abs

/**
 * Two separately located bars on ONE ordinary frame. During an incoming charge the
 * camera can center the attacker first. Matching its fill makes player ownership
 * doubtful, even if the outline itself is perfect. This never assigns a hit.
 */
internal data class IncomingChargePan(
    val at: Long,
    val player: ActiveHpBarMeasurement,
    val opponent: ActiveHpBarMeasurement,
) {
    fun disputesPlayer(
        width: Int, cameraAt: Long, bar: ActiveHpBarMeasurement,
        interior: Int? = null, live: Int? = null, pending: Int = 0,
    ): Boolean {
        val columns = interior ?: (bar.width - 2 * maxOf(2, bar.width / 80))
        if (cameraAt - at !in 1..MAX_AGE_NANOS || columns < 40 ||
            player.right > width / 2 || opponent.left < width / 2 ||
            player.centerX >= width * .40f || opponent.centerX <= width * .60f ||
            abs(bar.centerX - width / 2f) > width * .10f ||
            !compatible(player, bar) || !compatible(opponent, bar)) return false
        val edge = live?.toFloat() ?: (bar.filledFraction * columns)
        // Never discard EMPTY or a possible survivor at the resolution limit.
        // A geometry-only anchor has a synthetic zero, so use its measured columns.
        if (edge !in 4f..columns.toFloat() || pending < 0 || edge + pending > columns ||
            (live != null && bar.filledFraction > 0f &&
                abs(bar.filledFraction * columns - edge) > EDGE_TOLERANCE)) return false
        // Real damage can leave both bars at the same percentage. Keep a pending
        // segment that reaches the defender's former edge, and overlapping ranges.
        // The centered bar may match the opponent's pre-charge bar whether
        // the recipient started with more or less HP. In either direction the
        // source frame is ambiguous between an attacker view and a swapped-in
        // recipient, so keep it unassigned until the ordinary camera returns.
        return abs(opponent.filledFraction * columns - edge) <= EDGE_TOLERANCE &&
            abs(player.filledFraction * columns - (edge + pending)) > 2 * EDGE_TOLERANCE
    }

    private fun compatible(previous: ActiveHpBarMeasurement, bar: ActiveHpBarMeasurement) =
        previous.confidence >= .80f && previous.filledFraction in 0f..1f && previous.filledFraction > 0f &&
            ActiveHpBarGeometry.matchesSize(bar.width, bar.bottom - bar.top,
                previous.width, previous.bottom - previous.top)

    companion object {
        const val MAX_AGE_NANOS = 1_500_000_000L
        const val EDGE_TOLERANCE = 3f
    }
}
