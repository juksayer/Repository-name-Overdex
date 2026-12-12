package com.example.overdex.battle.replay

import com.example.overdex.battle.BattleSpeciesDisplay
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import org.junit.Assert.assertFalse

/** Score identity, ownership and move independently so omitting a field cannot hide a wrong one. */
internal object ReplayKoScore {
    enum class Status { CORRECT, MISSING, WRONG }

    fun check(
        case: String,
        model: MatchReplayModel,
        marker: ReplayEventMarker?,
        recipient: String?,
        attacker: String?,
        move: String?,
    ): List<Status> {
        val link = marker?.finishingAttribution
        val fallback = marker?.lastWitnessedAttack
        val actual = listOf(
            link?.recipientSpeciesName?.let(BattleSpeciesDisplay::name)
                ?: marker?.label?.removePrefix("Faint · ")?.substringBefore(" · "),
            (link?.attackerSpeciesName ?: fallback?.attackerSpeciesName)?.let(BattleSpeciesDisplay::name),
            link?.moveName ?: fallback?.moveName,
        )
        val expected = listOf(recipient, attacker, move)
        val scores = actual.zip(expected).map { (observed, truth) ->
            when {
                observed == truth -> Status.CORRECT
                observed == null -> Status.MISSING
                else -> Status.WRONG
            }
        }
        println("KO SCORE | $case | recipient=${scores[0]} | attacker=${scores[1]} | move=${scores[2]}")
        if (scores[1] == Status.WRONG) {
            val at = link?.moveSourceAtNanos ?: fallback?.atNanos ?: marker?.sourceAtNanos
            val side = marker?.causeSide ?: if (marker?.side == "PLAYER") "OPPONENT" else "PLAYER"
            val appearances = model.timedArticles.mapNotNull { row ->
                val identity = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@mapNotNull null
                if (identity.side != side) return@mapNotNull null
                if (identity.speciesName != attacker && identity.speciesName != actual[1]) return@mapNotNull null
                "${identity.speciesName} @ ${row.monotonicTimeNanos} ns"
            }.distinct()
            println("WRONG ATTACKER | $case | expected=$attacker | credited=${actual[1]} @ $at ns | source appearances=$appearances")
        }
        assertFalse("$case expected=$expected observed=$actual scores=$scores", Status.WRONG in scores)
        return scores
    }
}
