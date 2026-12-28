package com.example.overdex.battle.replay

import com.example.overdex.battle.BattleSpeciesDisplay

/** Trainer's attribution convention; it is not proof of the lethal occurrence or its landing. */
data class ReplayLastWitnessedAttack internal constructor(
    val atNanos: Long,
    val attackerSpeciesName: String,
    val moveName: String?,
    val charged: Boolean,
    val sourceArticleIds: List<String>,
    val ownerOnly: Boolean = false,
    /** Source-time appearance for terminal credit without an identified attack. */
    val attackerAppearanceAtNanos: Long? = null,
) {
    internal val inferredFast get() = ownerOnly && moveName != null
    internal val label: String
        get() = if (inferredFast) "$moveName by ${BattleSpeciesDisplay.name(attackerSpeciesName)} · inferred"
        else if (ownerOnly) "KO credited to ${BattleSpeciesDisplay.name(attackerSpeciesName)}" +
            if (attackerAppearanceAtNanos != null) " · move unknown" else ""
        else "${moveName ?: if (charged) "Charged Move" else "Fast Move"} by ${BattleSpeciesDisplay.name(attackerSpeciesName)}"

    companion object {
        /** A tied time with conflicting moves or owners does not select a winner. */
        internal fun latest(candidates: List<ReplayLastWitnessedAttack>): ReplayLastWitnessedAttack? {
            val at = candidates.maxOfOrNull { it.atNanos } ?: return null
            val latest = candidates.filter { it.atNanos == at }
            val key = latest.map { Triple(it.attackerSpeciesName, it.moveName, it.charged) }.distinct().singleOrNull()
                ?: return null
            return ReplayLastWitnessedAttack(at, key.first, key.second, key.third,
                latest.flatMap { it.sourceArticleIds }.distinct().sorted())
        }
    }
}
