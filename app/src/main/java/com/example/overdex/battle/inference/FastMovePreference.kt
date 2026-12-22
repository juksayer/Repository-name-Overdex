package com.example.overdex.battle.inference

import com.example.overdex.model.Move

/** A revision-friendly suggestion, never a move identification, use or energy award. */
data class FastMovePreference(
    val moveName: String,
    val basis: Basis,
    val evidenceIds: List<String> = emptyList(),
) {
    enum class Basis { AUDIO_COMPARISON, HIGHER_ENERGY_TIE_BREAK_ASSUMPTION }

    companion object {
        internal fun sameTypeAndDuration(pool: List<Move>): Boolean {
            if (pool.size < 2 || pool.any { !it.isFast }) return false
            val duration = pool.map { if (it.reference == null) it.turns else it.reference.sourceTurns }
                .distinct().singleOrNull() ?: return false
            return duration > 0 && pool.map { it.type }.distinct().size == 1
        }

        internal fun choose(pool: List<Move>, audio: FastMoveAudioPreference?): FastMovePreference? {
            if (pool.size < 2) return null
            // A sound is evidence about a name, never a choice between same-name definitions.
            if (audio != null) {
                val move = pool.singleOrNull { it.name.equals(audio.moveName, ignoreCase = true) } ?: return null
                return FastMovePreference(move.name, Basis.AUDIO_COMPARISON, audio.evidenceIds.map { it.value })
            }
            if (!sameTypeAndDuration(pool) || pool.any { it.energy < 0 } ||
                pool.map { it.name.uppercase() }.distinct().size != pool.size) return null
            val highest = pool.maxOf { it.energy }
            val winner = pool.singleOrNull { it.energy == highest } ?: return null
            return FastMovePreference(winner.name, Basis.HIGHER_ENERGY_TIE_BREAK_ASSUMPTION)
        }
    }
}
