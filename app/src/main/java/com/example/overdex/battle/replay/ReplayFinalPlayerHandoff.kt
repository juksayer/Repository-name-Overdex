package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.BattleCryLocalized
import com.example.overdex.battle.inference.DepartureCryFaint
import com.example.overdex.battle.inference.TeamLossCandidate
import com.example.overdex.battle.inference.TerminalChargedFaintResolution
import com.example.overdex.battle.inference.TerminalFinishRecord
import kotlin.math.abs

/** Recover a lost last-ball handoff without publishing a new badge count. */
internal object ReplayFinalPlayerHandoff {
    private const val S = 1_000_000_000L

    fun resolve(
        rows: List<ArchivedRealityArticle>,
        cries: List<TerminalFinishRecord>,
    ): List<TerminalChargedFaintResolution> {
        val result = rows.firstOrNull { it.payload is ArchivedMatchEnded } ?: return emptyList()
        if ((result.payload as ArchivedMatchEnded).result != "LOSS") return emptyList()
        val end = result.monotonicTimeNanos!!
        val combat = rows.filter { it.monotonicTimeNanos!! <= end }
        fun player(row: ArchivedRealityArticle) = (row.payload as? ArchivedActivePokemonSpeciesWitnessed)
            ?.takeIf { it.side == "PLAYER" && it.speciesId != null }
        val badges = combat.filter { it.sourceId == "PLAYER_SPECIES_OVERLAY_PIPELINE" &&
            it.confidence?.let { score -> score in .90f..1f } == true && player(it) != null }
        val finalBadge = badges.lastOrNull() ?: return emptyList()
        val final = requireNotNull(player(finalBadge))
        val entry = combat.lastOrNull { it.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" && player(it) != null }
            ?.takeIf { it.confidence?.let { score -> score in .90f..1f } == true } ?: return emptyList()
        if (player(entry)?.speciesId != final.speciesId ||
            finalBadge.monotonicTimeNanos!! - entry.monotonicTimeNanos!! !in 0..2*S) return emptyList()
        val arrived = entry.monotonicTimeNanos
        val outgoing = badges.lastOrNull { it.monotonicTimeNanos!! < arrived } ?: return emptyList()
        val prior = requireNotNull(player(outgoing))
        if (prior.speciesId == final.speciesId) return emptyList()
        val counts = combat.filter { it.sourceId == "PLAYER_POKE_BALLS_WITNESS" &&
            (it.payload as? ArchivedPlayerPokeBallCountMeasured)?.maximumCount == 3 }
        val two = counts.lastOrNull { it.monotonicTimeNanos!! < arrived } ?: return emptyList()
        if ((two.payload as ArchivedPlayerPokeBallCountMeasured).visibleCount != 2 ||
            arrived - two.monotonicTimeNanos!! > 15*S ||
            counts.any { it.monotonicTimeNanos!! >= arrived && (it.payload as ArchivedPlayerPokeBallCountMeasured).visibleCount != 1 })
            return emptyList()
        val firstLoss = combat.singleOrNull { row ->
            val faint = row.payload as? ArchivedActivePokemonFaintedWitnessed
            row.monotonicTimeNanos!! <= two.monotonicTimeNanos &&
                row.sourceId == "PLAYER_POKEMON_FAINT_WITNESS" && faint?.side == "PLAYER" &&
                faint.speciesId != null && faint.speciesId != prior.speciesId && faint.speciesId != final.speciesId &&
                faint.basis.startsWith("PLAYER_POKE_BALL_COUNT_DECREASE")
        } ?: return emptyList()
        fun cryFor(id: Int?, window: LongRange) = cries.singleOrNull {
            it.at in window && (it.payload as? BattleCryLocalized)?.speciesId == id
        }
        val exitCry = cryFor(prior.speciesId, (arrived - 3*S) until arrived) ?: return emptyList()
        val entrance = cryFor(final.speciesId, (arrived - S)..(arrived + S)) ?: return emptyList()
        val handoffSpecies = setOf(prior.speciesId, final.speciesId)
        if (combat.any {
                val species = it.payload as? ArchivedActivePokemonSpeciesWitnessed
                species?.side == "OPPONENT" && species.speciesId in handoffSpecies
            }) return emptyList()
        val depleted = combat.lastOrNull { row ->
            val bar = row.payload as? ArchivedCompleteHpBarObserved ?: return@lastOrNull false
            row.monotonicTimeNanos!! in (exitCry.at - S)..exitCry.at && validPlayerBar(row, bar) &&
                bar.liveColumns == 0 && bar.damageColumns in 1..(bar.interiorColumns / 8)
        } ?: return emptyList()
        val damage = depleted.payload as ArchivedCompleteHpBarObserved
        val sliver = combat.lastOrNull { row ->
            val bar = row.payload as? ArchivedCompleteHpBarObserved ?: return@lastOrNull false
            depleted.monotonicTimeNanos!! - row.monotonicTimeNanos!! in 1..600_000_000L &&
                validPlayerBar(row, bar) && abs(bar.liveColumns - damage.damageColumns) <= 1 && bar.liveColumns > 0 &&
                bar.sourceWidth == damage.sourceWidth && bar.sourceHeight == damage.sourceHeight &&
                bar.appearanceStartedAtNanos == damage.appearanceStartedAtNanos &&
                abs(bar.barLeft - damage.barLeft) <= 8 && abs(bar.barTop - damage.barTop) <= 20
        } ?: return emptyList()
        val burst = combat.singleOrNull { row ->
            val batch = row.payload as? ArchivedTerminalParticleObservations ?: return@singleOrNull false
            row.sourceId == "TERMINAL_PARTICLE_WITNESS" && batch.requestedRecipient == "PLAYER" &&
                batch.phaseAtNanos == depleted.monotonicTimeNanos && batch.samples.any { sample ->
                    sample.sourceAtNanos in exitCry.at until arrived && sample.status == "SAMPLED" &&
                        sample.sourceWidth == damage.sourceWidth && sample.sourceHeight == damage.sourceHeight &&
                        sample.flashes.any { flash ->
                            val width = damage.barRight - damage.barLeft
                            flash.x in damage.barLeft.toDouble()..damage.barRight.toDouble() &&
                                flash.y in damage.barBottom.toDouble()..(damage.barBottom + 3.0 * width) &&
                                flash.area.toDouble() in (.025 * width * width)..(.70 * width * width)
                        }
                }
        } ?: return emptyList()
        if (combat.any { row -> row.monotonicTimeNanos!! in (depleted.monotonicTimeNanos!! + 1) until arrived &&
                confirmsLivingBar(row) }) return emptyList()
        if (combat.any { row ->
                row.monotonicTimeNanos!! >= arrived && player(row)?.let { it.speciesId != final.speciesId } == true
            }) return emptyList()

        val handoff = listOf(firstLoss.articleId, two.articleId, outgoing.articleId, sliver.articleId,
            depleted.articleId, exitCry.id, burst.articleId, entry.articleId, finalBadge.articleId, entrance.id)
        val replaced = TerminalChargedFaintResolution(ActivePokemonSide.PLAYER,
            TeamLossCandidate(outgoing.articleId, outgoing.monotonicTimeNanos!!, prior.speciesName, prior.speciesId),
            exitCry.at, exitCry.id, handoff, DepartureCryFaint.REPLACED)
        val lastCry = cryFor(final.speciesId, (end - 12*S)..end) ?: return listOf(replaced)
        if (lastCry.at - entrance.at < 3*S ||
            (entrance.payload as BattleCryLocalized).referenceSha256 != (lastCry.payload as BattleCryLocalized).referenceSha256)
            return listOf(replaced)
        val finalSliver = combat.lastOrNull { row ->
            val bar = row.payload as? ArchivedActiveHpBarMeasured ?: return@lastOrNull false
            row.monotonicTimeNanos!! in maxOf(arrived, lastCry.at - 2*S)..lastCry.at &&
                row.sourceId == "PLAYER_ACTIVE_HP_BAR_WITNESS" && bar.side == "PLAYER" && bar.fillColor == "RED" &&
                bar.filledFraction in Float.MIN_VALUE..0.125f && row.confidence?.let { it in .90f..1f } == true
        } ?: return listOf(replaced)
        if (combat.any { row ->
                val at = row.monotonicTimeNanos!!
                (at > lastCry.at && (confirmsLivingBar(row) ||
                    row.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" && player(row) != null)) ||
                    at >= arrived && interrupted(row)
            }) return listOf(replaced)
        val finished = TerminalChargedFaintResolution(ActivePokemonSide.PLAYER,
            TeamLossCandidate(entry.articleId, arrived, final.speciesName, final.speciesId),
            lastCry.at, lastCry.id, handoff + listOf(finalSliver.articleId, lastCry.id, result.articleId), DepartureCryFaint.LAST)
        return listOf(replaced, finished)
    }

    private fun confirmsLivingBar(row: ArchivedRealityArticle) = when (val bar = row.payload) {
        is ArchivedCompleteHpBarObserved -> validPlayerBar(row, bar) && bar.liveColumns > 0
        is ArchivedActiveHpBarMeasured -> bar.side == "PLAYER" && bar.filledFraction > 0f &&
            bar.fillColor in setOf("GREEN", "YELLOW", "RED") && row.confidence?.let { it in .80f..1f } == true
        else -> false
    }

    private fun interrupted(row: ArchivedRealityArticle) = when (val p = row.payload) {
        ArchivedObservationRestartedByUser, ArchivedScreenIgnoredByUser, ArchivedObservationSessionStoppedByUser -> true
        is ArchivedRawText -> p.value.contains("surrender", ignoreCase = true) || isReplayConnectionInterruption(row)
        else -> false
    }

    private fun validPlayerBar(row: ArchivedRealityArticle, bar: ArchivedCompleteHpBarObserved) =
        row.sourceId == "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS" && row.confidence?.let { it in .90f..1f } == true &&
            ReplaySliverExchange.whole(bar, "PLAYER") && ReplaySliverExchange.inBattlePosition(bar)
}
