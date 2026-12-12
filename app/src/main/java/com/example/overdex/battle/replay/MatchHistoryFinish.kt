package com.example.overdex.battle.replay

internal data class MatchHistorySurvivor(
    val speciesName: String,
    val speciesId: Int?,
    val hpFraction: Float?,
    val energy: ReplayEnergyState?,
)

internal data class MatchHistoryFinishSide(
    val remaining: Int?,
    val shields: Int?,
    val survivors: List<MatchHistorySurvivor>,
) {
    private val complete get() = remaining == survivors.size
    val hpInFullBars: Float? get() = if (complete && survivors.all { it.hpFraction != null })
        survivors.sumOf { it.hpFraction!!.toDouble() }.toFloat() else null
    val energy: IntRange? get() = if (complete && survivors.all { it.energy != null })
        survivors.sumOf { it.energy!!.recordedEnergy }..survivors.sumOf { it.energy!!.maximumEnergy } else null
}

internal data class MatchHistoryFinish(
    val player: MatchHistoryFinishSide,
    val opponent: MatchHistoryFinishSide,
    val spentEarlyAndFacedLaterCharge: Boolean,
)
