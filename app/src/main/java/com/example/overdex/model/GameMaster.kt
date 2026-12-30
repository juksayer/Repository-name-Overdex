package com.example.overdex.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The root container for the static game data loaded from external sources.
 * 
 * This represents the "Raw Reference Knowledge" as defined by external game data
 * before it is normalized into the Overdex domain model.
 */
@Serializable
data class GameMaster(
    val pokemon: List<GameMasterPokemon>,
    val moves: List<GameMasterMove>,
    val timestamp: String? = null,
)

/** Identifies the source catalogue, including all forms and distinct move entries. */
@Serializable
data class GameMasterIdentity(
    /** Verbatim source metadata, absent when the catalogue supplies no timestamp. */
    val sourceTimestamp: String?,
    /** Lowercase SHA-256 of the original file bytes, including formatting and ignored fields. */
    val sha256: String,
    val pokemonEntryCount: Int,
    val moveEntryCount: Int,
)

/**
 * Raw base stats for a Pokémon as defined in the game files.
 */
@Serializable
data class BaseStats(
    val atk: Int,
    val def: Int,
    val hp: Int
)

/**
 * Raw species data entry in the GameMaster.
 */
@Serializable
data class GameMasterPokemon(
    val dex: Int,
    val speciesId: String,
    val speciesName: String,
    val types: List<String> = emptyList(),
    @SerialName("fastMoves") val sourceFastMoves: List<String>? = null,
    @SerialName("chargedMoves") val sourceChargedMoves: List<String>? = null,
    val baseStats: BaseStats? = null,
    val family: GameMasterFamily? = null,
    // Release describes this form in this snapshot. A battle transformation can still
    // refer to a form that cannot be selected directly (e.g. Aegislash Blade).
    val released: Boolean? = null,
    val tags: List<String>? = null,
    val originalFormId: String? = null,
    val aliasId: String? = null,
    val formChange: GameMasterFormChange? = null,
    val nativeStatBuffs: List<Int>? = null,
    val eliteMoves: List<String>? = null,
    val legacyMoves: List<String>? = null,
    /** Additional definitions, including triggered effects. Not ordinary equipped moves. */
    val extraChargedMoves: List<String>? = null,
) {
    // Existing readers iterate an empty list when absent. Eligibility needs the distinction
    // between an omitted list and a catalogue explicitly listing no moves in that category.
    val fastMoves: List<String> get() = sourceFastMoves.orEmpty()
    val chargedMoves: List<String> get() = sourceChargedMoves.orEmpty()
}

@Serializable
data class GameMasterFormChange(
    val type: String,
    val trigger: String,
    val moveId: String? = null,
    @SerialName("moveIDs") val moveIds: List<String>? = null,
    val effect: String? = null,
    val defaultFormId: String? = null,
    val alternativeFormId: String? = null,
    val resetOnSwitch: Boolean? = null,
    val amount: Double? = null,
    val animationTime: Int? = null,
)

@Serializable
data class GameMasterFamily(
    val id: String,
    val parent: String? = null,
    val evolutions: List<String> = emptyList(),
)

/**
 * One source definition. Stat vectors contain signed [attack, defense] stage changes.
 * Keep the general and side-specific vectors separate even when their values overlap.
 */
@Serializable
data class GameMasterMove(
    val moveId: String,
    val name: String,
    val type: String,
    val power: Int,
    val energy: Int,
    val energyGain: Int,
    @SerialName("turns") val sourceTurns: Int? = null,
    val cooldown: Int? = null,
    val buffs: List<Int>? = null,
    val buffTarget: String? = null,
    val buffApplyChance: String? = null,
    val buffsSelf: List<Int>? = null,
    val buffsOpponent: List<Int>? = null,
    val abbreviation: String? = null,
    val archetype: String? = null,
    val unlisted: Boolean? = null,
    /** Source power has the units specified by damageMethod. No Mega level is implied. */
    val isMegaMove: Boolean? = null,
    val category: String? = null,
    val damageMethod: String? = null,
    val tags: List<String>? = null,
) {
    /** Existing duration calculations use one turn when the source omits it. */
    val turns: Int get() = sourceTurns ?: 1

    /** Retain the original decimal text (for example ".125") alongside this numeric view. */
    val statChangeProbability: Double?
        get() = buffApplyChance?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 }
}
