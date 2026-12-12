package com.example.overdex.battle.replay

/** Both controls evaluate the same stored balance against their own cost. */
internal data class ReplayChargeMeter(
    val minimumReady: Int,
    val maximumReady: Int,
    /** From the lower balance only; successive affordable layers paint on top of the first. */
    val fillLayers: List<Float>,
) {
    val readyLabel: String get() = if (minimumReady == maximumReady) "$minimumReady ready"
        else "$minimumReady–$maximumReady ready"

    companion object {
        fun from(cost: Int?, energy: ReplayEnergyState?): ReplayChargeMeter? {
            if (cost == null || cost <= 0 || energy == null) return null
            val low = energy.recordedEnergy.coerceIn(0, REPLAY_ENERGY_CAP)
            val high = energy.maximumEnergy.coerceIn(low, REPLAY_ENERGY_CAP)
            val attainableLayers = (REPLAY_ENERGY_CAP / cost).coerceAtLeast(1)
            return ReplayChargeMeter(low / cost, high / cost,
                List(attainableLayers) { layer -> ((low - layer * cost).toFloat() / cost).coerceIn(0f, 1f) })
        }
    }
}
