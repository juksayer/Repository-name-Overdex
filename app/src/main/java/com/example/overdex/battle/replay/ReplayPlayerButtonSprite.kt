package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.observation.MoveTextAliases
import java.util.TreeMap

/** Artwork only. A button identifies an equipped move, never an attack or its recipient. */
internal class ReplayPlayerButtonSprite(
    articles: List<ArchivedRealityArticle>,
    team: List<ArchivedPlayerTeamSlotConfigured>,
    start: Long?,
) {
    private val samples = TreeMap<Long, ReplayCombatant?>()

    init {
        if (start != null && team.map { it.slot }.toSet() == setOf(1, 2, 3) &&
            team.size == 3 && team.all { it.chargedMoveNames.size == 2 && it.chargedMoveNames.none(String::isBlank) }) {
            val byId = articles.associateBy { it.articleId }
            val boundaries = mutableSetOf<Long>()
            for (article in articles) {
                val at = article.monotonicTimeNanos ?: continue
                when (val p = article.payload) {
                    is ArchivedPlayerChargeMoveLabelRead -> {
                        if (p.slot !in 1..2 || p.basis != "OCR" ||
                            article.sourceId != "PLAYER_CHARGE_MOVE_LABEL_${p.slot}_WITNESS") continue
                        val region = if (p.slot == 1) "PlayerChargeMoveNameLeftCrop" else "PlayerChargeMoveNameRightCrop"
                        val crop = article.evidenceReferences.orEmpty().mapNotNull(byId::get)
                            .singleOrNull { (it.payload as? ArchivedCropCaptured)?.cropName == region } ?: continue
                        val captured = crop.monotonicTimeNanos ?: continue
                        if (captured < start) continue
                        val text = MoveTextAliases.buttonLabelText(p.text)
                        if (text.isBlank()) continue
                        val owner = team.singleOrNull { member ->
                            member.chargedMoveNames.any { MoveTextAliases.matches(text, it) }
                        }
                        val sprite = owner?.let { ReplayCombatant(it.speciesName, it.speciesId, captured,
                            "PLAYER CHARGE BUTTON AND CONFIGURED TEAM", playerTeamSlot = it.slot) }
                        if (samples.containsKey(captured) && samples[captured] != sprite) boundaries += captured
                        samples[captured] = sprite
                    }
                    is ArchivedSpeciesCheckMeasured -> if (p.side == "PLAYER" && p.status == "OPENED" &&
                        p.reason in setOf("ENTRY", "SWITCH", "FAINT", "DEPARTURE", "BALL_DECREASE", "HP_CONTRADICTION")) {
                        boundaries += p.triggerMonotonicNanos
                    }
                    is ArchivedActivePokemonFaintedWitnessed -> if (p.side == "PLAYER") boundaries += at
                    is ArchivedMatchEnded, ArchivedForcedReplacementPromptWitnessed, ArchivedObservationRestartedByUser,
                    ArchivedScreenIgnoredByUser -> boundaries += at
                    else -> Unit
                }
            }
            for (at in boundaries) samples[at] = null
        }
    }

    fun at(cursor: Long, gap: LongRange): ReplayCombatant? =
        samples.floorEntry(cursor)?.takeIf { it.key in gap }?.value
}
