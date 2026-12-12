package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.inference.*
import com.example.overdex.battle.observation.isSideLocatedSpeciesSource
import com.example.overdex.model.BattleResult

/** A Replay-only VIS-14b path. Resolves departure, not the attack that caused it. */
internal object ReplayBurstFaint {
    const val BASIS = "REPLAY_MATCHED_BURST_CRY_AND_RESULT"
    const val LAST_BURST = "REPLAY_VERIFIED_LAST_COMBATANT_DEPARTURE_BURST"
    private const val SECOND = 1_000_000_000L

    data class Resolution(
        val faint: TerminalChargedFaintResolution,
        val visualInterval: ReplayFaintVisualInterval?,
    )

    fun resolve(input: List<TerminalFinishRecord>): List<Resolution> {
        val start = input.filter { it.payload == MatchStarted }.maxOfOrNull { it.at } ?: return emptyList()
        val all = input.filter { it.at >= start }
        val groups = all.groupBy { it.id }
        if (groups.values.any { it.distinct().size > 1 }) return emptyList()
        val ordered = groups.values.map { it.first() }.sortedBy { it.at }
        val results = ordered.filter { it.payload is MatchEnded }
        val end = results.firstOrNull()
        val result = (end?.payload as? MatchEnded)?.result
        if (results.any { (it.payload as MatchEnded).result != result }) return emptyList()
        val compatibleSide = when (result) {
            BattleResult.WIN -> ActivePokemonSide.OPPONENT
            BattleResult.LOSS -> ActivePokemonSide.PLAYER
            null -> null
            else -> return emptyList()
        }
        return ActivePokemonSide.entries.filter { compatibleSide == null || it == compatibleSide }
            .flatMap { resolveSide(ordered, start, end, it) }.singleOrNull()?.let(::listOf).orEmpty()
    }

    private fun resolveSide(ordered: List<TerminalFinishRecord>, start: Long, end: TerminalFinishRecord?,
        side: ActivePokemonSide): List<Resolution> {
        val endAt = end?.at ?: Long.MAX_VALUE
        val rows = ordered.takeWhile { it.at <= endAt }
        if (rows.any { it.payload == ScreenIgnoredByUser || it.payload == ObservationRestartedByUser }) return emptyList()
        fun badge(row: TerminalFinishRecord) = (row.payload as? ActivePokemonSpeciesWitnessed)?.takeIf {
            isSideLocatedSpeciesSource(row.source) && row.confidence?.let { it in .80f..1f } == true
        }
        val ownBadges = rows.filter { badge(it)?.side == side }
        val ownerRow = ownBadges.lastOrNull() ?: return emptyList()
        val owner = badge(ownerRow)!!
        val speciesId = owner.speciesId ?: return emptyList()
        val otherBadges = rows.filter { badge(it)?.side?.let { it != side } == true }
        if (otherBadges.isEmpty() || rows.any {
                when (val p = it.payload) {
                    is ActivePokemonSpeciesWitnessed -> p.side != side && p.speciesId == speciesId
                    is PlayerTeamSlotConfigured -> side == ActivePokemonSide.OPPONENT && p.speciesId == speciesId
                    is PlayerTeamRosterSlotWitnessed -> side == ActivePokemonSide.OPPONENT && p.speciesId == speciesId
                    else -> false
                }
            }) return emptyList()
        val earlierOwner = ownBadges.lastOrNull { badge(it)?.speciesId != speciesId }
        if (earlierOwner?.at == ownerRow.at) return emptyList()
        val appearance = ownBadges.first { (earlierOwner == null || it.at > earlierOwner.at) && badge(it)?.speciesId == speciesId }
        val cries = rows.filter {
            val p = it.payload as? BattleCryLocalized
            it.source == "LOCALIZED_BATTLE_CRY_WITNESS" && p?.speciesId == speciesId &&
                p.correlation in .75f..1f && p.durationNanos in 1..3*SECOND && p.referenceSha256.isNotBlank()
        }
        fun liveHp(row: TerminalFinishRecord) = (row.payload as? ActiveHpBarMeasured)?.takeIf {
            it.side == side && row.source == "${side.name}_ACTIVE_HP_BAR_WITNESS" &&
                it.filledFraction in Float.MIN_VALUE..1f && it.fillColor in setOf("RED", "YELLOW", "GREEN") &&
                row.confidence?.let { it in .80f..1f } == true
        }
        val framesByPhase = ordered.filter {
            it.source == "TERMINAL_PARTICLE_WITNESS" && (it.payload as? TerminalParticleObservations)?.requestedRecipient == side
        }.groupBy { (it.payload as TerminalParticleObservations).phaseAtNanos }
        val candidates = framesByPhase.flatMap { (_, batches) ->
            val frames = batches.flatMap { row ->
                val p = row.payload as TerminalParticleObservations
                p.samples.filter { it.sourceAtNanos in maxOf(start,p.phaseAtNanos) until p.sourceDeadlineNanos &&
                    it.sourceAtNanos <= endAt }.map { TerminalEffectFrame(row.id,it) }
            }
            val sequences = TerminalCollapseSequences.find(frames) + if (side == ActivePokemonSide.PLAYER)
                TerminalWhiteCoreSequences.find(frames) else emptyList()
            sequences.mapNotNull { burst ->
                if ((end != null && endAt - burst.clearedAt !in 0..8*SECOND) || appearance.at >= burst.startedAt ||
                    otherBadges.none { it.at <= burst.startedAt }) return@mapNotNull null
                val priorHp = rows.lastOrNull { it.at >= appearance.at && it.at < burst.startedAt && liveHp(it) != null }
                    ?: return@mapNotNull null
                if (burst.startedAt - priorHp.at > 4*SECOND || liveHp(priorHp)!!.filledFraction > .25f) return@mapNotNull null
                fun count(row: TerminalFinishRecord): Int? {
                    if (row.source != "${side.name}_POKE_BALLS_WITNESS") return null
                    return when (val p = row.payload) {
                        is PlayerPokeBallCountMeasured -> p.visibleCount.takeIf { side == ActivePokemonSide.PLAYER && p.maximumCount == 3 }
                        is OpponentBattleResourceCountMeasured -> p.visibleCount.takeIf {
                            side == ActivePokemonSide.OPPONENT && p.maximumCount == 3 && p.resource == OpponentBattleResource.POKE_BALLS
                        }
                        else -> null
                    }?.takeIf { it in 1..3 }
                }
                val lastBall = rows.lastOrNull { it.at < burst.startedAt && count(it) != null }
                    ?.takeIf { count(it) == 1 && (earlierOwner?.at ?: start) < it.at &&
                        rows.none { later -> later.at >= it.at && (count(later) ?: 0) > 1 } }
                // The new route establishes last-active independently of the
                // result. The legacy burst+cry+result route keeps its guards.
                val cry = cries.singleOrNull { (it.payload as BattleCryLocalized).correlation >= .90f &&
                    it.at in (burst.startedAt - SECOND)..burst.clearedAt }
                val earlierCry = cry?.let { departure -> cries.lastOrNull { first ->
                    first.at > (earlierOwner?.at ?: start) && departure.at - first.at >= 3*SECOND &&
                        (first.cryMatchedThroughNanos ?: (first.at + (first.payload as BattleCryLocalized).durationNanos)) < departure.at
                } }
                if (lastBall == null && (end == null || cry == null || earlierCry == null || earlierCry.at > priorHp.at))
                    return@mapNotNull null
                val departureAt = if (lastBall == null) requireNotNull(cry).at else burst.startedAt
                val laterActivity = rows.any { row ->
                    val p = row.payload
                    val after = row.at > burst.clearedAt
                    (row.at >= departureAt && when (p) {
                        is ActivePokemonSpeciesWitnessed -> p.side == side && row.source == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS"
                        is SpeciesCheckMeasured -> p.side == side && p.status == "OPENED" && p.reason == "SWITCH" &&
                            p.triggerMonotonicNanos >= departureAt
                        is ChargedMoveEnergySpent -> p.side == side
                        is FastMoveUseObserved -> p.attackingSide == side && FastMoveUseEvidence.establishesUse(p.evidenceKinds)
                        else -> false
                    }) || (after && (liveHp(row) != null || p == AttackIncoming || p == GetReadyWitnessed))
                }
                if (laterActivity || rows.any { row ->
                        val text = (row.payload as? RawTestimony)?.data as? String
                        row.at in priorHp.at..endAt && text?.let {
                            it.contains("surrender", true) || it.contains("conceded", true)
                        } == true
                    }) return@mapNotNull null
                val clear = frames.lastOrNull { it.sample.sourceAtNanos == burst.clearedAt } ?: return@mapNotNull null
                val faint = TerminalChargedFaintResolution(side,
                    TeamLossCandidate(appearance.id, appearance.at, owner.speciesName, speciesId),
                    burst.clearedAt, clear.articleId,
                    (burst.evidenceReferences + listOf(appearance.id, ownerRow.id, priorHp.id) +
                        if (lastBall != null) listOf(lastBall.id) else listOf(requireNotNull(earlierCry).id,
                            requireNotNull(cry).id, requireNotNull(end).id)).distinct(),
                    if (lastBall != null) LAST_BURST else BASIS)
                Resolution(faint, ReplayFaintVisualInterval(burst.startedAt, burst.clearedAt))
            }
        }
        val byClear = candidates.groupBy { it.faint.atNanos }.values.singleOrNull() ?: return emptyList()
        return listOf(byClear.first().copy(visualInterval = byClear.map { it.visualInterval }.distinct().singleOrNull()))
    }
}

/** Pixel-measurement sequence near a trusted centered damage reading; never an attribution by itself. */
internal fun centeredDamageCollapseSequences(
    frames: List<TerminalEffectFrame>, damageAt: Long, bar: ArchivedCompleteHpBarObserved,
): List<TerminalCollapseSequence> = TerminalCollapseSequences.find(frames) { frame, flash ->
    frame.sourceAtNanos - damageAt in 200_000_000L..2_600_000_000L &&
        frame.sourceWidth == bar.sourceWidth && frame.sourceHeight == bar.sourceHeight &&
        flash.x in (bar.barLeft - bar.sourceWidth * .06)..(bar.barRight + bar.sourceWidth * .14) &&
        kotlin.math.abs(flash.y - bar.barTop) <= bar.sourceHeight * .20
}.filter { it.startedAt - damageAt in 200_000_000L..2_600_000_000L }
