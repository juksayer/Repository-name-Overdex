package com.example.overdex.model

import kotlinx.serialization.Serializable

/**
 * Represents a Pokémon move and its competitive statistics.
 * 
 * @property name The human-readable name of the move (e.g., "Thunderbolt").
 * @property type The elemental type of the move.
 * @property damage The raw power/damage of the move in battle.
 * @property energy For Fast moves: energy generated per use. For Charged moves: energy cost to fire.
 * @property isFast True if this is a fast move, false if it is a charged move.
 * @property turns The number of PvP turns (0.5s units) required for a fast move.
 */
@Serializable
data class Move(
    val name: String,
    val type: PokemonType,
    val damage: Int,
    val energy: Int, // For Fast: Energy Gain. For Charged: Energy Cost.
    val isFast: Boolean,
    val turns: Int? = null, // PvP turns (1 turn = 0.5s). Only for Fast moves.
    /** Original definition, including both energy fields and any charged-move timing.
     * Older records and moves without a catalogue source have no reference. */
    val reference: GameMasterMove? = null,
) {
    /** The source is the only authority for this ID. Display names can be shared. */
    val moveId: String? get() = reference?.moveId

    /**
     * Damage Per Energy (DPE) ratio. Only applicable for charged moves.
     */
    val dpe: Double? // Damage Per Energy
        get() = if (!isFast && energy > 0) damage.toDouble() / energy else null
}

/** Keep the existing caller-specific type and cost policies while retaining the source. */
internal fun GameMasterMove.toDomainMove(
    resolvedType: PokemonType,
    isFast: Boolean,
    chargedCost: Int = energy,
): Move = Move(
    name = name,
    type = resolvedType,
    damage = power,
    energy = if (isFast) energyGain else chargedCost,
    isFast = isFast,
    turns = if (isFast) turns else null,
    reference = this,
)
