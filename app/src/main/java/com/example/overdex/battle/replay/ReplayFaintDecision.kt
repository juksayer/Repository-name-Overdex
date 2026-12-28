package com.example.overdex.battle.replay

import com.example.overdex.battle.inference.FinishingCandidates

import com.example.overdex.battle.BattleSpeciesDisplay
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedTerminalParticleObservations
import com.example.overdex.battle.archive.MatchEndAttackCredit
import com.example.overdex.battle.archive.MatchEndSimultaneousFaint
import com.example.overdex.battle.archive.MatchEndRepeatedFastName

data class ReplayDecisionEntry(val atNanos: Long, val description: String, val sourceArticleIds: List<String>)

/** A display hypothesis, not a hit, knockout credit, or new archived event. */
data class ReplayFinishingGuess(
    val moveName: String,
    val attackerSpeciesName: String,
    val attackingSide: String,
    val evidence: List<ReplayDecisionEntry>,
)

data class ReplayFaintDecision(
    val markerId: String,
    val credit: ReplayFinishingAttribution?,
    val entries: List<ReplayDecisionEntry>,
    val markerArticleIds: List<String>,
    val lastWitnessedAttack: ReplayLastWitnessedAttack? = null,
    val bestGuess: ReplayFinishingGuess? = null,
)

internal fun ReplayFinishingAttribution.creditLabel(): String =
    "${moveName ?: if (this is ReplayFinishingFastAssociation) "Fast Move" else "Charged Move"} by ${BattleSpeciesDisplay.name(attackerSpeciesName)}"

/** Read-only explanation of an existing marker, assembled only when a faint is inspected. */
internal class ReplayFaintDecisionReader(
    private val replayArticles: List<ArchivedRealityArticle>,
    private val replayArticlesById: Map<String, ArchivedRealityArticle>,
    private val finishingChargeCandidates: List<ReplayFinishingChargeCandidate>,
    private val appearanceAt: (String, Long) -> Long,
    private val finishingEvidence: ReplayFinishingEvidence,
    private val hpEvidence: ReplayHpEvidence,
    private val rejections: List<FinishingCandidates.Rejection>,
) {
    fun read(marker: ReplayEventMarker, appearance: Long?): ReplayFaintDecision {
        val link = marker.finishingAttribution
        val entries = buildList {
            if (link != null) {
                earlierCharges(link)
                recipientEvidence(link)
                add(ReplayDecisionEntry(link.moveSourceAtNanos,
                    "${link.creditLabel()} → ${link.recipientSpeciesName} · " +
                        if (link.basis == ReplayLastOpponentFastFinish.CONFIRMED_PLAYER_HANDOFF) "high-confidence KO credit"
                        else if (link.basis == MatchEndSimultaneousFaint.BASIS) "KO inferred from the move sound and both final cries"
                        else if (link.basis == MatchEndAttackCredit.BASIS) "KO inferred from the last performed attack and match result"
                        else if (link.basis == ReplayFinishingEvidence.COUNT_CHARGE_DEPARTURE)
                            "KO inferred from the damage trail, departure cry, and count drop"
                        else if (link.basis == ReplayFinalKoWindow.BASIS)
                            "KO inferred from a supported hit before the verified departure"
                        else if (link.basis == ReplayTerminalEmptyCharge.BASIS)
                            "KO inferred from the named hit, orange trail, and settled empty bar"
                        else "credited use", (link.moveArticleIds + if (link.basis == ReplayFinishingEvidence.COUNT_CHARGE_DEPARTURE)
                            link.corroboratingArticleIds else emptyList()).distinct()))
                if (link is ReplayFinishingChargeAssociation && link.basis == MatchEndAttackCredit.BASIS) {
                    val burst = link.impactSupportArticleIds.mapNotNull(replayArticlesById::get)
                        .filter { it.payload is ArchivedTerminalParticleObservations && it.monotonicTimeNanos != null }
                    burst.minOfOrNull { it.monotonicTimeNanos!! }?.let { time ->
                        add(ReplayDecisionEntry(time, "A retained departure burst supports this faint.",
                            burst.map { it.articleId }))
                    }
                }
                val repeatedAudio = link.corroboratingArticleIds.mapNotNull(replayArticlesById::get)
                    .filter { it.sourceId == MatchEndRepeatedFastName.AUDIO_SOURCE }
                if (repeatedAudio.size == 2) add(ReplayDecisionEntry(link.moveSourceAtNanos,
                    "Move name inferred from two independent, cadence-aligned sound matches; original hit time retained.",
                    repeatedAudio.flatMap { listOf(it.articleId) + it.predecessorIds }.distinct()))
                link.reception?.let { hit ->
                    add(ReplayDecisionEntry(hit.atNanos, "Measured hit on ${link.recipientSpeciesName}", hit.articleIds))
                }
                add(ReplayDecisionEntry(link.landingAtNanos, when {
                    link.reception != null -> "Projectile lands in Replay"
                    marker.faintTiming is ReplayFaintTiming.Cry && marker.faintTiming.onset.atNanos == link.landingAtNanos ->
                        "Replay places the landing at the cry. The exact damage frame is unknown."
                    else -> "Replay landing · exact damage frame unknown"
                }, link.reception?.articleIds ?: link.departedBy?.articleId
                    ?.takeIf { link.basis == ReplayFinishingEvidence.COUNT_CHARGE_DEPARTURE }?.let(::listOf)
                    ?: link.faintArticleIds))
            }
            val rejected = rejections.filter { it.candidate.recipientSide == marker.side &&
                it.candidate.recipientAppearanceAtNanos == appearance }
            for ((candidate, reason) in rejected) {
                add(ReplayDecisionEntry(candidate.moveSourceAtNanos, "${candidate.creditLabel()} · $reason", candidate.evidenceArticleIds))
            }
            val fallback = marker.lastWitnessedAttack
            if (fallback != null) add(ReplayDecisionEntry(fallback.atNanos,
                when {
                    fallback.inferredFast -> "${fallback.label} from the identified move and terminal exchange evidence. Exact hit time unknown."
                    fallback.attackerAppearanceAtNanos != null ->
                        "${fallback.label} · same opposing Pokémon throughout the supported faint window."
                    fallback.ownerOnly -> "${fallback.label} · active opponent at the confirmed final cry. Move unknown."
                    else -> "${fallback.label} · credited by last-witnessed-attack rule. Exact finishing impact was not measured."
                },
                fallback.sourceArticleIds))
            marker.bestGuess?.let { addAll(it.evidence) }
            if (link == null && fallback == null && rejected.isEmpty() && marker.bestGuess == null) add(ReplayDecisionEntry(marker.atNanos,
                "No supported attack was proposed for this faint.", emptyList()))
            markerTiming(marker)
        }
        return ReplayFaintDecision(marker.id, link, entries.distinct().sortedBy { it.atNanos }, marker.sourceArticleIds, marker.lastWitnessedAttack, marker.bestGuess)
    }

    private fun MutableList<ReplayDecisionEntry>.earlierCharges(link: ReplayFinishingAttribution) {
        val prior = finishingChargeCandidates.filter { performed ->
            performed.completed && performed.side == link.attackingSide && performed.uniquelyOwned &&
                performed.sourceAtNanos < link.moveSourceAtNanos &&
                appearanceAt(performed.side, performed.sourceAtNanos) == link.attackerAppearanceAtNanos &&
                appearanceAt(link.recipientSide, performed.sourceAtNanos) == link.recipientAppearanceAtNanos
        }.sortedBy { it.sourceAtNanos }
        prior.forEachIndexed { index, performed ->
            val move = performed.moveName ?: "charged move"
            add(ReplayDecisionEntry(performed.sourceAtNanos,
                "Earlier $move by ${link.attackerSpeciesName}" +
                    if (performed.confirmedBlocked) " · shielded" else " · no KO credit",
                performed.articleIds.sorted()))
            val until = prior.getOrNull(index + 1)?.sourceAtNanos ?: link.moveSourceAtNanos
            val survived = replayArticles.firstOrNull { row ->
                val p = row.payload as? ArchivedCompleteHpBarObserved ?: return@firstOrNull false
                row.monotonicTimeNanos!! > maxOf(performed.sourceAtNanos, performed.impactAtNanos) &&
                    row.monotonicTimeNanos < until && p.damageColumns == 0 &&
                    (finishingEvidence.witnessedDamagedBar(row, link.recipientSide, link.recipientAppearanceAtNanos) ||
                        (p.side == link.recipientSide && appearanceAt(p.side, row.monotonicTimeNanos) ==
                            link.recipientAppearanceAtNanos && hpEvidence.corroboratedLiveProfile(row)))
            }
            if (survived != null) {
                val hp = survived.payload as ArchivedCompleteHpBarObserved
                add(ReplayDecisionEntry(survived.monotonicTimeNanos!!,
                    "${link.recipientSpeciesName} still had ${hp.liveColumns}/${hp.interiorColumns} live HP columns and no orange damage.",
                    listOf(survived.articleId)))
            }
        }
    }

    private fun MutableList<ReplayDecisionEntry>.recipientEvidence(link: ReplayFinishingAttribution) {
        for (source in link.faintArticleIds.mapNotNull(replayArticlesById::get)) {
            when (val payload = source.payload) {
                is ArchivedActivePokemonSpeciesWitnessed -> if (payload.side == link.recipientSide &&
                    payload.speciesName.equals(link.recipientSpeciesName, true)) {
                    val description = when (source.sourceId) {
                        "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" -> "Entry announcement · ${payload.speciesName}"
                        "OPPONENT_SPECIES_OVERLAY_PIPELINE", "PLAYER_SPECIES_OVERLAY_PIPELINE" ->
                            "Team Info badge · ${payload.speciesName}"
                        else -> null
                    }
                    if (description != null) add(ReplayDecisionEntry(source.monotonicTimeNanos!!, description,
                        listOf(source.articleId)))
                }
                is ArchivedOpponentBattleResourceCountMeasured -> if (link.recipientSide == "OPPONENT" &&
                    payload.resource == "POKE_BALLS" && payload.visibleCount == 1) {
                    add(ReplayDecisionEntry(source.monotonicTimeNanos!!, "One opponent Poké Ball remained.",
                        (listOf(source.articleId) + source.evidenceReferences.orEmpty()).distinct()))
                }
                else -> Unit
            }
        }
    }

    private fun MutableList<ReplayDecisionEntry>.markerTiming(marker: ReplayEventMarker) {
        val timing = marker.faintTiming
        when (timing) {
            is ReplayFaintTiming.Cry -> add(ReplayDecisionEntry(timing.onset.atNanos,
                "Faint marker · departure cry", listOf(timing.onset.articleId)))
            is ReplayFaintTiming.ZeroHp -> add(ReplayDecisionEntry(timing.frame.atNanos,
                "Faint marker · zero HP", listOf(timing.frame.articleId)))
            is ReplayFaintTiming.Window -> {
                timing.after?.let { add(ReplayDecisionEntry(it.atNanos, "Faint occurred after this observation", listOf(it.articleId))) }
                add(ReplayDecisionEntry(timing.by.atNanos, "Fainted by this observation", listOf(timing.by.articleId)))
            }
            else -> add(ReplayDecisionEntry(marker.atNanos,
                if (timing is ReplayFaintTiming.TrainerMark) "Trainer-marked faint" else "Faint marker · exact time unknown",
                marker.sourceArticleIds))
        }
    }
}
