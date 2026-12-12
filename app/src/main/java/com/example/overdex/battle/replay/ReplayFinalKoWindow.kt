package com.example.overdex.battle.replay

/** Provisional terminal lookback. A supported later hit can veto an earlier
 * proposal without establishing a finishing hit of its own. */
internal object ReplayFinalKoWindow {
    const val NANOS = 3_000_000_000L
    const val CONFLICT = "A separate supported attack could have landed between this hit and the verified departure."
    const val BASIS = "UNCONTESTED_ATTACK_BEFORE_VERIFIED_FINAL_DEPARTURE"

    data class Hit(
        val charged: Boolean,
        val impactAt: Long,
        val ids: Set<String>,
        val attackerSide: String,
        val attackerAppearance: Long,
        val recipientAppearance: Long,
    )

    fun interrupted(chosen: Hit, departure: Long, candidates: List<Hit>): Boolean =
        candidates.any { other ->
            other.charged != chosen.charged &&
                other.attackerSide == chosen.attackerSide &&
                other.attackerAppearance == chosen.attackerAppearance &&
                other.recipientAppearance == chosen.recipientAppearance &&
                other.ids.none(chosen.ids::contains) &&
                other.impactAt > chosen.impactAt && other.impactAt in (departure - NANOS)..departure
        }
}
