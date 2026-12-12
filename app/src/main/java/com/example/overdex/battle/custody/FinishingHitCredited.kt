package com.example.overdex.battle.custody

/**
 * A revisable causal link to an existing faint. This article is never a second faint,
 * a measured damage time, or a new attack. A withdrawal keeps the original sources.
 * For an UNKNOWN move, the source ID and clocks refer to the cry or verified empty HP frame that supported
 * ownership. There is no identified move occurrence or timed landing in that decision.
 */
data class FinishingHitCredited(
    val faintArticleId: String,
    val attackingSide: ActivePokemonSide,
    val attackerSpeciesName: String,
    val damagedSide: ActivePokemonSide,
    val recipientSpeciesName: String,
    val moveName: String,
    val moveKind: String,
    val moveArticleId: String,
    val basis: String,
    val moveSourceAtNanos: Long,
    val landingAtNanos: Long,
    val cryArticleId: String? = null,
    val valid: Boolean = true,
) : TestimonyPayload
