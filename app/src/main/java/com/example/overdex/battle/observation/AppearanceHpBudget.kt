package com.example.overdex.battle.observation

/**
 * Conservative HP accounting for one continuous appearance. Each complete,
 * settled bar bounds the true fraction. Unclassified columns may still be HP.
 * Repeated views intersect the previous bounds, and one column of quantization
 * is allowed at either end. A contradiction requests identity, never a KO.
 */
internal class AppearanceHpBudget {
    private var latest = Long.MIN_VALUE
    private var remainingUpper = 1.0
    private var hudLatest = Long.MIN_VALUE
    private var hudUpper = 1.0

    private var species: String? = null
    private val previous = mutableMapOf<String, Double>()

    fun beginAppearance(name: String, at: Long) {
        if (at < latest) return
        val next = name.lowercase()
        if (next == species) return
        species?.let { previous[it] = remainingUpper }
        // A noisy identification history should not grow an unbounded roster.
        if (previous.size > 3) previous.remove(previous.keys.first())
        latest = at
        remainingUpper = previous[next] ?: 1.0
        resetHud(at)
        species = next
    }

    fun clear(at: Long) {
        previous.clear()
        species = null
        reset(at)
    }

    fun reset(at: Long) {
        if (at < latest) return
        latest = at
        remainingUpper = 1.0
        resetHud(at)
    }

    /** Settled presentation may use denser readings without tightening the ledger's budget. */
    fun acceptHudReading(at: Long, width: Int, live: Int, uncertain: Int): Boolean {
        if (at < hudLatest || lower(width, live, uncertain) > minOf(remainingUpper, hudUpper)) return false
        hudLatest = at
        hudUpper = minOf(hudUpper, upper(width, live, uncertain))
        return true
    }

    private fun resetHud(at: Long) { hudLatest = at; hudUpper = 1.0 }

    private fun lower(width: Int, live: Int, uncertain: Int) = (live - uncertain - 1).coerceAtLeast(0).toDouble() / width

    private fun upper(width: Int, live: Int, uncertain: Int) = (live + uncertain + 1).coerceAtMost(width).toDouble() / width

    fun contradicts(at: Long, status: String, width: Int, live: Int, orange: Int, uncertain: Int?): Boolean {
        if (at <= latest || width <= 0 || live !in 0..width || orange != 0 ||
            uncertain == null || uncertain !in 0..width || (status != "LIVE_COLOR" && status != "VISIBLE_EMPTY") ||
            (status == "VISIBLE_EMPTY") != (live == 0)) return false
        latest = at
        // Mixed pixels in a live-colored column can also be counted as uncertain.
        // If consecutive intervals overlap there is a physically possible
        // nonincreasing history. Never debit an animation or nominal move power.
        if (lower(width, live, uncertain) > remainingUpper) return true
        remainingUpper = minOf(remainingUpper, upper(width, live, uncertain))
        return false
    }
}
