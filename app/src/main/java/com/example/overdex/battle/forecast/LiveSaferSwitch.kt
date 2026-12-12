package com.example.overdex.battle.forecast

import com.example.overdex.battle.observation.OpponentMovePossibilities
import com.example.overdex.model.PokemonType

internal data class SwitchBenchOption(val speciesName: String, val types: List<PokemonType>, val speciesId: Int? = null)
internal data class SaferSwitchCell(val speciesName: String, val speciesId: Int?)
internal data class SaferSwitchHint(
    val against: String, val speciesName: String, val speciesId: Int? = null,
    val cells: List<SaferSwitchCell> = listOf(SaferSwitchCell(speciesName, speciesId)),
    val cardConflict: Boolean = false,
)

/** Defensive typing only. The move pool is possible coverage, not measured damage. */
internal fun saferSwitchHint(
    currentTypes: List<PokemonType>,
    opponent: OpponentMovePossibilities,
    bench: List<SwitchBenchOption>,
    switchAvailable: Boolean,
): SaferSwitchHint? {
    if (!switchAvailable || currentTypes.isEmpty() || opponent.fastMoves.isEmpty()) return null
    val threats = (opponent.fastMoves + opponent.chargedMoves).map { it.type }.distinct()
    val current = threats.map { it.damageMultiplierAgainst(currentTypes) }
    val fast = opponent.fastMoves.map { it.type }.distinct()
    val pressured = current.count { it > 1.0 } * 2 >= current.size ||
        fast.all { it.damageMultiplierAgainst(currentTypes) > 1.0 }
    if (!pressured) return null
    val ranked = bench.filter { it.types.isNotEmpty() }.mapNotNull { option ->
        val risks = threats.map { it.damageMultiplierAgainst(option.types) }
        // Don't call a swap safer if it trades one weakness for another.
        if (risks.max() >= current.max() || risks.indices.any { risks[it] > current[it] }) null
        else Triple(option, risks.max(), risks.average())
    }.sortedWith(compareBy({ it.second }, { it.third }, { it.first.speciesName }))
    val pick = ranked.firstOrNull() ?: return null
    return SaferSwitchHint(opponent.speciesName, pick.first.speciesName, pick.first.speciesId,
        bench.map { SaferSwitchCell(it.speciesName, it.speciesId) })
}

/** Presentation-only, conservative source-time estimate; deliberately not a dial reading. */
internal class SaferSwitchAvailability {
    private val field = ForecastBattlefieldVisibility()
    private var latest = Long.MIN_VALUE
    private var visible = false

    @Synchronized fun observe(at: Long, seen: Boolean) {
        if (at <= latest) return
        latest = at
        visible = seen
        field.observe(at, seen)
    }

    @Synchronized fun canSuggest(now: Long, blockedSince: Long?): Boolean =
        visible && latest != Long.MIN_VALUE && now - latest in 0..500_000_000L &&
            field.contains(latest) &&
            (blockedSince == null || field.elapsed(blockedSince, latest) >= MIN_VISIBLE_COOLDOWN_NANOS)

    @Synchronized fun reset() {
        field.clear()
        latest = Long.MIN_VALUE
        visible = false
    }

    companion object {
        // Intentionally longer than the supported GBL clock, excluding camera
        // omissions. This cannot testify to exact seconds remaining.
        const val MIN_VISIBLE_COOLDOWN_NANOS = 60_000_000_000L
    }
}
