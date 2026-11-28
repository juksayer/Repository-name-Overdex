package com.example.overdex.data.matchup

import com.example.overdex.model.Effectiveness
import com.example.overdex.model.PokemonType

object TypeEffectivenessEngine {
    
    fun getEffectiveness(attackType: PokemonType, defenderTypes: List<PokemonType>): Effectiveness {
        val multiplier = attackType.damageMultiplierAgainst(defenderTypes)
        return when {
            multiplier >= 1.6 -> Effectiveness.SUPER_EFFECTIVE
            multiplier <= 0.4 -> Effectiveness.IMMUNE
            multiplier < 1.0 -> Effectiveness.NOT_VERY_EFFECTIVE
            else -> Effectiveness.NEUTRAL
        }
    }
}
