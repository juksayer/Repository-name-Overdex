package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.inference.FastMoveUseEvidence
import com.example.overdex.battle.inference.TeamLossCandidate
import com.example.overdex.battle.inference.TeamLossResolver
import com.example.overdex.battle.inference.TerminalChargedFaintResolution
import com.example.overdex.battle.observation.isSideLocatedSpeciesSource

/** A displayed hypothesis, never an observed faint or a scored KO. */
@ConsistentCopyVisibility
data class ReplayLikelyFinisher internal constructor(
    val side: String,
    val attacker: String,
    val recipient: String,
    val move: String,
    val releaseAtNanos: Long,
    val moveArticleId: String,
    val evidenceArticleIds: List<String>,
) {
    val label: String get() = "Likely finisher: $move"
    val qualification: String get() = "Faint not verified"
    val explanation: String get() = "$attacker used $move and $recipient’s bar showed an orange damage trail. " +
        "No later attack was recorded. The faint and its timing weren’t verified."
}

/** Replay-only corroboration. Missing audio is not evidence of either a faint or survival. */
internal object ReplayTerminalEmptyCharge {
    const val BASIS = "INFERRED_TERMINAL_CHARGE_SETTLED_EMPTY"
    private const val S = 1_000_000_000L
    private fun ArchivedRealityArticle.at() = requireNotNull(monotonicTimeNanos)
    private fun samePhaseDirection(a: ArchivedRealityArticle, b: ArchivedRealityArticle) =
        isReplayAttackIncomingCue(a) == isReplayAttackIncomingCue(b)

    private data class EndingEvidence(val empty: ArchivedRealityArticle?, val recipient: TeamLossCandidate,
        val finisher: ReplayLikelyFinisher)

    fun find(archive: MatchArchive, shieldPanels: List<ReplayShieldPanelReading> = emptyList(),
        shieldImpacts: List<ReplayShieldImpactReading> = emptyList()): TerminalChargedFaintResolution? {
        val evidence = review(archive, shieldPanels, shieldImpacts, allowUnsettled = false) ?: return null
        val empty = evidence.empty ?: return null
        val side = if (evidence.finisher.side == "PLAYER") ActivePokemonSide.OPPONENT else ActivePokemonSide.PLAYER
        return TerminalChargedFaintResolution(side, evidence.recipient, empty.at(), empty.articleId,
            evidence.finisher.evidenceArticleIds, BASIS)
    }

    fun likely(archive: MatchArchive, shieldPanels: List<ReplayShieldPanelReading> = emptyList(),
        shieldImpacts: List<ReplayShieldImpactReading> = emptyList()): ReplayLikelyFinisher? =
        review(archive, shieldPanels, shieldImpacts, allowUnsettled = true)?.takeIf { it.empty == null }?.finisher

    private fun review(archive: MatchArchive, shieldPanels: List<ReplayShieldPanelReading>,
        shieldImpacts: List<ReplayShieldImpactReading>, allowUnsettled: Boolean): EndingEvidence? {
        if (!MatchEndAttackCredit.ready(archive) || MatchEndConcession.saved(archive) != null) return null
        val timed = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
        val byId = timed.groupBy { it.articleId }
        val rows = byId.values.mapNotNull { it.distinct().singleOrNull() }.sortedBy { it.at() }
        val result = rows.singleOrNull { it.payload is ArchivedMatchEnded && it.sourceId == "BATTLE_INTERPRETER" } ?: return null
        val end = result.at()
        val outcome = (result.payload as ArchivedMatchEnded).result
        if (rows.any { (it.payload as? ArchivedMatchEnded)?.result?.let { v -> v != outcome } == true }) return null
        val attacker = when (outcome) { "WIN" -> "PLAYER"; "LOSS" -> "OPPONENT"; else -> return null }
        val side = if (attacker == "PLAYER") "OPPONENT" else "PLAYER"
        val go = rows.lastOrNull { it.payload == ArchivedMatchStarted && it.at() < end }?.at() ?: return null
        val charge = rows.lastOrNull { it.at() in maxOf(go, end - 10*S) until end &&
            it.payload is ArchivedChargedMoveEnergySpent } ?: return null
        val cast = charge.payload as ArchivedChargedMoveEnergySpent
        if (charge.sourceId != "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" || cast.side != attacker ||
            cast.moveName.isBlank()) return null
        val at = charge.at()
        val releaseWords = "${cast.speciesName} used ${cast.moveName}".lowercase()
        fun usedWords(row: ArchivedRealityArticle) = (row.payload as? ArchivedRawText)?.value?.trim()
            ?.trimEnd('!', '.')?.replace(Regex("\\s+"), " ")?.lowercase()
            ?.takeIf { row.sourceId == "ANNOUNCEMENT_WITNESS" && " used " in it }
        val release = (charge.predecessorIds + charge.evidenceReferences.orEmpty()).distinct()
            .mapNotNull { byId[it]?.distinct()?.singleOrNull() }
            .singleOrNull { it.at() == at && usedWords(it) == releaseWords } ?: return null
        if (byId.values.any { copies -> copies.distinct().size > 1 && copies.any { it.at() in go..end } }) return null
        fun nativeIdentity(row: ArchivedRealityArticle, owner: String) =
            (row.payload as? ArchivedActivePokemonSpeciesWitnessed)?.takeIf {
                it.side == owner && it.speciesId != null && isSideLocatedSpeciesSource(row.sourceId) &&
                    row.confidence?.let { c -> c in .8f..1f } == true }
        fun active(owner: String): ArchivedRealityArticle? {
            val choices = rows.filter { it.at() in go..at && nativeIdentity(it, owner) != null }
            val clock = choices.lastOrNull()?.at() ?: return null
            return choices.singleOrNull { it.at() == clock }
        }
        val owner = active(side) ?: return null
        val victim = requireNotNull(nativeIdentity(owner, side))
        fun key(name: String) = TeamLossResolver.speciesKey(name)
        fun linked(row: ArchivedRealityArticle) = (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct()
            .mapNotNull { byId[it]?.distinct()?.singleOrNull() }
        val nativeAttacker = active(attacker)
        val nativeProof = nativeAttacker?.let { source ->
            nativeIdentity(source, attacker)?.takeIf { key(it.speciesName) == key(cast.speciesName) }
                ?.let { it to listOf(source.articleId) }
        }
        // For a hypothesis, accept the exact same release's independently read
        // Team Select slot if the field badge's stale name has not caught up.
        val rosterProof = if (nativeProof == null && allowUnsettled && attacker == "PLAYER" &&
            rows.none { it.at() in (at - 2*S)..at && nativeIdentity(it, attacker)?.let { p ->
                key(p.speciesName) != key(cast.speciesName) } == true }) {
            linked(charge).mapNotNull { resolved ->
                val p = resolved.payload as? ArchivedPlayerActiveIdentityResolved ?: return@mapNotNull null
                if (resolved.sourceId != "PLAYER_ACTIVE_IDENTITY_INFERENCE" || resolved.at() != at ||
                    p.appearanceStartedAtNanos != at || p.speciesId == null ||
                    p.basis != "PLAYER_SPECIES_AND_UNIQUE_ROSTER_SLOT" ||
                    key(p.speciesName) != key(cast.speciesName)) return@mapNotNull null
                val support = linked(resolved)
                val witnessedSlot = support.singleOrNull { row ->
                    val slot = row.payload as? ArchivedPlayerTeamRosterSlotWitnessed
                    row.sourceId == "TEAM_SELECT_PLAYER_SLOT_${p.teamSlot}_OCR_WITNESS" && row.at() < go &&
                        row.confidence?.let { it in .8f..1f } == true &&
                        slot?.slot == p.teamSlot && slot?.speciesId == p.speciesId &&
                        slot?.speciesName?.let(::key) == key(p.speciesName)
                } ?: return@mapNotNull null
                val named = support.singleOrNull { row ->
                    val name = row.payload as? ArchivedActivePokemonSpeciesWitnessed
                    row.sourceId == "ANNOUNCEMENT_SPECIES_ROSTER_ATTRIBUTION_WITNESS" && row.at() == at &&
                        name?.side == attacker && name.speciesId == p.speciesId &&
                        key(name.speciesName) == key(p.speciesName) && linked(row).any { it.articleId == release.articleId }
                } ?: return@mapNotNull null
                (named.payload as ArchivedActivePokemonSpeciesWitnessed) to
                    listOf(resolved.articleId, witnessedSlot.articleId, named.articleId)
            }.singleOrNull()
        } else null
        val (attacking, attackerProofIds) = nativeProof ?: rosterProof ?: return null
        if (victim.speciesId == 778) return null

        fun balls(row: ArchivedRealityArticle) = when (val p = row.payload) {
            is ArchivedPlayerPokeBallCountMeasured -> p.visibleCount.takeIf {
                side == "PLAYER" && p.maximumCount == 3 && row.sourceId == "PLAYER_POKE_BALLS_WITNESS" }
            is ArchivedOpponentBattleResourceCountMeasured -> p.visibleCount.takeIf {
                side == "OPPONENT" && p.resource == "POKE_BALLS" && p.maximumCount == 3 &&
                    row.sourceId == "OPPONENT_POKE_BALLS_WITNESS" }
            else -> null
        }
        val ball = rows.lastOrNull { it.at() in go..at && balls(it) != null } ?: return null
        if (balls(ball) != 1) return null

        fun shields(row: ArchivedRealityArticle) = when (val p = row.payload) {
            is ArchivedPlayerShieldCountMeasured -> p.visibleCount.takeIf {
                side == "PLAYER" && p.maximumCount == 2 && row.sourceId == "PLAYER_SHIELDS_WITNESS" }
            is ArchivedOpponentBattleResourceCountMeasured -> p.visibleCount.takeIf {
                side == "OPPONENT" && p.resource == "SHIELDS" && p.maximumCount == 2 &&
                    row.sourceId == "OPPONENT_SHIELDS_WITNESS" }
            else -> null
        }
        val previousRelease = rows.lastOrNull { it.at() in go until at &&
            it.payload is ArchivedChargedMoveEnergySpent }?.at() ?: go
        val phases = rows.filter { it.at() in (maxOf(previousRelease, at - 20*S) + 1) until at &&
            (isReplayGetReadyCue(it) || isReplayAttackIncomingCue(it)) }
        val phase = phases.lastOrNull()
        val from = phase?.let { close -> phases.firstOrNull { samePhaseDirection(it, close) }?.at() } ?: at
        val shieldBefore = rows.lastOrNull { it.at() in go..from && shields(it) != null }
        val exchangeShields = rows.filter { it.at() in (from+1)..end && shields(it) != null }
        if ((listOfNotNull(shieldBefore) + exchangeShields).zipWithNext().any { (before, after) ->
                shields(before) != shields(after)
            } || rows.any { it.at() in from until at && (isReplayConnectionInterruption(it) ||
                it.payload == ArchivedObservationSessionStoppedByUser || it.payload == ArchivedScreenIgnoredByUser ||
                it.payload == ArchivedObservationRestartedByUser) }) return null

        val retainedBlock = shieldImpacts.any { proof ->
            val crop = byId[proof.cropId]?.distinct()?.singleOrNull()
            crop != null && (proof.visiblePanel || proof.localizedBlockProofId != null) &&
                crop.at() - at in ReplayVisibleShield.impactRange &&
                (ReplayVisibleShield.eligible(crop) || proof.localizedBlockProofId != null) &&
                (crop.sourceId != "OPPONENT_TERMINAL_VISUAL_CAPTURE" || side == "OPPONENT")
        }
        val retainedPanel = side == "PLAYER" && shieldPanels.any { proof ->
            val crop = byId[proof.cropArticleId]?.distinct()?.singleOrNull()
            crop != null && (crop.payload as? ArchivedCropCaptured)?.sha256 == proof.sha256 &&
                ReplayShieldPanel.eligible(crop, at)
        }
        if (retainedBlock || retainedPanel) return null

        val afterRelease = rows.filter { it.at() in at..end }
        if (afterRelease.any { row ->
                val p = row.payload
                val raw = (p as? ArchivedRawText)?.value?.trim()?.trimEnd('!', '.', '?')?.lowercase().orEmpty()
                val opened = (p as? ArchivedSpeciesCheckMeasured)?.let {
                    // A check woken solely by this exact release naming the already seated
                    // attacker isn't contrary testimony. This exception is for the hypothesis
                    // only; a different actor, entry, or actual switch still vetoes it.
                    val fromSameRelease = allowUnsettled && it.side == attacker && it.triggerMonotonicNanos == at &&
                        (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct().singleOrNull()
                            ?.let { id -> byId[id]?.distinct()?.singleOrNull() }
                            ?.let { trigger ->
                                val witness = trigger.payload as? ArchivedActivePokemonSpeciesWitnessed
                                trigger.sourceId == "ANNOUNCEMENT_SPECIES_ROSTER_ATTRIBUTION_WITNESS" &&
                                    trigger.at() == at && witness?.side == attacker &&
                                    witness.speciesId == attacking.speciesId &&
                                    release.articleId in (trigger.predecessorIds + trigger.evidenceReferences.orEmpty())
                            } == true
                    it.status == "OPENED" && it.reason == "SWITCH" && it.triggerMonotonicNanos in from..end && !fromSameRelease
                } == true
                val changed = p is ArchivedActivePokemonSpeciesWitnessed &&
                    ((row.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" && p.side in setOf(side, attacker)) ||
                        nativeIdentity(row, side)?.let { key(it.speciesName) != key(victim.speciesName) } == true ||
                        nativeIdentity(row, attacker)?.let { key(it.speciesName) != key(attacking.speciesName) } == true)
                val newAttack = row.at() > at && (isReplayPlayerChargeCue(row) || isReplayAttackIncomingCue(row) ||
                    p is ArchivedChargedMoveEnergySpent || p is ArchivedFastMoveUseObserved && FastMoveUseEvidence.establishesUse(p.evidenceKinds) ||
                    usedWords(row)?.let { it != releaseWords } == true)
                changed || opened || newAttack || isReplayConnectionInterruption(row) ||
                    p == ArchivedObservationRestartedByUser || p == ArchivedObservationSessionStoppedByUser ||
                    p == ArchivedScreenIgnoredByUser ||
                    raw == "blocked" && row.sourceId in setOf("ANNOUNCEMENT_WITNESS", "MATCH_OUTCOME_TEXT_WITNESS",
                        "${side}_HP_EFFECTIVENESS_TEXT_WITNESS") ||
                    raw.contains("disguise is busted") || raw in setOf("time's up", "time’s up", "timeout", "time up", "time out") ||
                    balls(row)?.let { it > 1 } == true
            }) return null

        fun rail(row: ArchivedRealityArticle, requireClear: Boolean = true): ArchivedCompleteHpBarObserved? =
            (row.payload as? ArchivedCompleteHpBarObserved)?.takeIf { p ->
                row.sourceId == "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" && p.side == side &&
                    row.confidence?.let { it in .8f..1f } == true &&
                    p.appearanceStartedAtNanos?.let { it in go..at } == true &&
                    p.barLeft >= 0 && p.barRight <= p.sourceWidth && p.barTop >= 0 && p.barBottom < p.sourceHeight &&
                    p.barBottom > p.barTop && p.barRight - p.barLeft >= 6*(p.barBottom-p.barTop) &&
                    p.interiorColumns in 1..(p.barRight-p.barLeft) && (!requireClear || p.unmaskedUncertainColumns == 0)
            }
        val exposures = afterRelease.mapNotNull { row -> rail(row)?.let { row to it } }
        val orange = exposures.firstOrNull { (row, p) ->
            row.at()-at in 1..3_500_000_000L && p.liveColumns == 0 && p.damageColumns in 1..p.interiorColumns &&
                p.status in setOf("DAMAGE_COLOR", "SUSTAINED_DAMAGE_COLOR")
        } ?: return null
        val empty = exposures.firstOrNull { (row, p) ->
            row.at()-orange.first.at() in 1..2*S && p.status == "VISIBLE_EMPTY" &&
                p.liveColumns == 0 && p.damageColumns == 0 &&
                p.appearanceStartedAtNanos == orange.second.appearanceStartedAtNanos &&
                p.sourceWidth == orange.second.sourceWidth && p.sourceHeight == orange.second.sourceHeight &&
                kotlin.math.abs(p.barLeft-orange.second.barLeft) <= 6 && kotlin.math.abs(p.barTop-orange.second.barTop) <= 20 &&
                kotlin.math.abs(p.interiorColumns-orange.second.interiorColumns) <= 4
        }?.first
        val sustained = if (empty == null && allowUnsettled) exposures.singleOrNull { (row, p) ->
            row.at() - orange.first.at() in 1..300_000_000L && p.status == "SUSTAINED_DAMAGE_COLOR" &&
                p.liveColumns == 0 && p.damageColumns == orange.second.damageColumns &&
                p.appearanceStartedAtNanos == orange.second.appearanceStartedAtNanos &&
                p.sourceWidth == orange.second.sourceWidth && p.sourceHeight == orange.second.sourceHeight &&
                p.interiorColumns == orange.second.interiorColumns &&
                kotlin.math.abs(p.barLeft - orange.second.barLeft) <= 6 &&
                kotlin.math.abs(p.barTop - orange.second.barTop) <= 20
        }?.first else null
        if (empty == null && sustained == null) return null

        // Evidence of survival beats the inference, including a single live column.
        if (afterRelease.any { row ->
                row.at() > orange.first.at() && when (val p = row.payload) {
                    is ArchivedCompleteHpBarObserved -> rail(row, requireClear = false) != null && p.liveColumns > 0
                    is ArchivedActiveHpBarMeasured -> p.side == side && p.filledFraction in Float.MIN_VALUE..1f &&
                        row.confidence?.let { it in .8f..1f } == true && row.sourceId in setOf(
                            "${side}_ACTIVE_HP_BAR_WITNESS", "CHARGED_IMPACT_${side}_HP_BAR_FRAME_WITNESS")
                    else -> false
                }
            }) return null
        return EndingEvidence(empty, TeamLossCandidate(owner.articleId, owner.at(), victim.speciesName, victim.speciesId),
            ReplayLikelyFinisher(attacker, attacking.speciesName, victim.speciesName, cast.moveName, at, charge.articleId,
                (listOfNotNull(charge.articleId, release.articleId, owner.articleId, ball.articleId,
                    shieldBefore?.articleId, orange.first.articleId, empty?.articleId, sustained?.articleId, result.articleId) +
                    attackerProofIds).distinct()))
    }
}
