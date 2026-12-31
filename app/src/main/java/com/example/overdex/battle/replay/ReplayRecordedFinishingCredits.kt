package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.TerminalExchangeEvidence
import com.example.overdex.battle.inference.FastMoveUseEvidence
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.FastMoveSoundMeasured
import com.example.overdex.battle.custody.FastMoveSoundCandidate
import com.example.overdex.battle.custody.FastMoveSoundSearchScope
import com.example.overdex.battle.inference.LiveFinishingHitResolver

/** Read the latest live decision in ledger order. A decision always points to a separate faint. */
internal object ReplayRecordedFinishingCredits {
    /** Only an explicit pair of saved decisions can close both appearances. A draw alone has no victims. */
    fun simultaneousCries(archive: MatchArchive): Map<String, ReplayTimeBound> {
        val result = archive.articles.singleOrNull { it.matchId == archive.matchId && it.payload is ArchivedMatchEnded }
            ?: return emptyMap()
        if ((result.payload as ArchivedMatchEnded).result != "DRAW" || !MatchEndAttackCredit.ready(archive)) return emptyMap()
        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val faints = rows.filter { it.sourceId == "MATCH_END_INTERPRETER" &&
            (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.basis == MatchEndSimultaneousFaint.BASIS }
        if (faints.size != 2 || faints.map { (it.payload as ArchivedActivePokemonFaintedWitnessed).side }.toSet() !=
            setOf("PLAYER", "OPPONENT")) return emptyMap()
        return faints.associate { row ->
            val victim = row.payload as ArchivedActivePokemonFaintedWitnessed
            val at = row.monotonicTimeNanos ?: return emptyMap()
            if (at > (result.monotonicTimeNanos ?: return emptyMap()) || victim.speciesId == null) return emptyMap()
            val refs = row.predecessorIds + row.evidenceReferences.orEmpty()
            val cry = rows.singleOrNull {
                it.articleId in refs && it.monotonicTimeNanos == at &&
                    (it.payload as? ArchivedBattleCryLocalized)?.speciesId == victim.speciesId
            } ?: return emptyMap()
            row.articleId to ReplayTimeBound(at, cry.articleId)
        }.takeIf { it.size == 2 && it.values.distinct().size == 2 }.orEmpty()
    }

    /** A saved owner decision identifies a Pokémon without publishing an attack or landing. */
    fun readOwners(
        archive: MatchArchive,
        revisions: List<ArchivedRealityArticle>,
    ): Map<String, ReplayLastWitnessedAttack> {
        val latest = revisions.associateBy { (it.payload as ArchivedFinishingHitCredited).faintArticleId }
        val owners = latest.filterValues {
            val hit = it.payload as ArchivedFinishingHitCredited
            hit.valid && hit.moveKind == "UNKNOWN"
        }
        if (owners.isEmpty()) return emptyMap()
        val byId = archive.articles.filter { it.matchId == archive.matchId }.associateBy { it.articleId }
        return owners.mapNotNull { (faintId, decision) ->
            val hit = decision.payload as ArchivedFinishingHitCredited
            if (setOf(hit.damagedSide, hit.attackingSide) != setOf("PLAYER", "OPPONENT")) return@mapNotNull null
            val refs = (decision.predecessorIds + decision.evidenceReferences.orEmpty()).distinct()
            val faint = byId[faintId] ?: return@mapNotNull null
            val loss = faint.payload as? ArchivedActivePokemonFaintedWitnessed ?: return@mapNotNull null
            if (hit.basis == LiveFinishingHitResolver.FINAL_HP_OWNER) {
                val empty = byId[hit.moveArticleId] ?: return@mapNotNull null
                val emptyAt = empty.monotonicTimeNanos ?: return@mapNotNull null
                val hp = empty.payload as? ArchivedActiveHpBarMeasured ?: return@mapNotNull null
                if (faintId !in refs || empty.articleId !in refs || loss.side != hit.damagedSide ||
                    loss.speciesName != hit.recipientSpeciesName || hp.side != loss.side || hp.fillColor != "EMPTY" ||
                    hp.filledFraction != 0f || emptyAt != faint.monotonicTimeNanos) return@mapNotNull null
                val owner = refs.mapNotNull(byId::get).filter { row ->
                    val species = row.payload as? ArchivedActivePokemonSpeciesWitnessed
                    species?.side == hit.attackingSide && species.speciesName == hit.attackerSpeciesName
                }.minByOrNull { it.monotonicTimeNanos ?: Long.MAX_VALUE } ?: return@mapNotNull null
                return@mapNotNull faintId to ReplayLastWitnessedAttack(emptyAt,
                    hit.attackerSpeciesName, null, false, refs + decision.articleId, ownerOnly = true,
                    attackerAppearanceAtNanos = owner.monotonicTimeNanos)
            }
            if (hit.basis == MatchEndAttackCredit.FOLLOWUP_BASIS) {
                // Shared Match adjudication already selected a likely move, not a lethal
                // occurrence. Do not promote its source use to a measured hit.
                val useRow = byId[hit.moveArticleId] ?: return@mapNotNull null
                val use = useRow.payload as? ArchivedFastMoveUseObserved ?: return@mapNotNull null
                if (faintId !in refs || useRow.articleId !in refs || loss.side != hit.damagedSide ||
                    loss.speciesName != hit.recipientSpeciesName || use.attackingSide != hit.attackingSide ||
                    use.damagedSide != loss.side || use.attackerSpeciesName != hit.attackerSpeciesName ||
                    hit.moveName.isBlank() || hit.cryArticleId != null ||
                    useRow.monotonicTimeNanos != hit.moveSourceAtNanos || faint.monotonicTimeNanos != hit.landingAtNanos)
                    return@mapNotNull null
                return@mapNotNull faintId to ReplayLastWitnessedAttack(hit.landingAtNanos,
                    hit.attackerSpeciesName, hit.moveName, false, refs + decision.articleId, ownerOnly = true)
            }
            val inferred = hit.basis == TerminalExchangeEvidence.FAST
            if (!inferred && hit.basis != LiveFinishingHitResolver.FINAL_CRY_OWNER) return@mapNotNull null
            val cry = byId[hit.cryArticleId] ?: return@mapNotNull null
            val cryAt = cry.monotonicTimeNanos ?: return@mapNotNull null
            if (faintId !in refs || cry.articleId !in refs || loss.side != hit.damagedSide ||
                !loss.speciesName.equals(hit.recipientSpeciesName, true) ||
                (cry.payload as? ArchivedBattleCryLocalized)?.speciesId != loss.speciesId ||
                cryAt != faint.monotonicTimeNanos) return@mapNotNull null
            faintId to ReplayLastWitnessedAttack(cryAt, hit.attackerSpeciesName, hit.moveName.takeIf { inferred }, false,
                refs + decision.articleId, ownerOnly = true)
        }.toMap()
    }

    fun read(
        archive: MatchArchive,
        knockouts: List<ReplayKnockout>,
        charges: List<ReplayFinishingChargeCandidate>,
        otherLinks: List<ReplayFinishingAttribution>,
        actorAt: (String, Long) -> ReplayCombatant?,
        appearanceAt: (String, Long) -> Long,
        revisions: List<ArchivedRealityArticle> = FinishingCreditContract.reconciledRows(archive),
        sameAnnouncementEpisode: (Long, Long) -> Boolean = { first, second -> first == second },
        matchEndChargeEvidenceByFaintId: Map<String, List<String>> = emptyMap(),
    ): List<ReplayFinishingAttribution> {
        if (revisions.isEmpty()) return emptyList()
        val latest = revisions.associateBy { (it.payload as ArchivedFinishingHitCredited).faintArticleId }
        val byId = archive.articles.filter { it.matchId == archive.matchId }.associateBy { it.articleId }
        val firstCry = knockouts.filter { it.basis == MatchEndSimultaneousFaint.BASIS }.minOfOrNull { it.recordedAtNanos }
        // The first generation of paired saves used the cry as a landing proxy.
        // Fit those from exactly the same testimony as a fresh save, without rewriting them.
        val joint = firstCry?.let {
            val pair = latest.values.map { row -> row.payload as ArchivedFinishingHitCredited }
                .filter { hit -> hit.valid && hit.basis == MatchEndSimultaneousFaint.BASIS }
            val soundsMatch = pair.all { hit ->
                val sound = byId[hit.moveArticleId]
                val measured = sound?.payload as? ArchivedDepartureFastMoveSoundMeasured
                sound?.sourceId == "MATCH_END_AUDIO_REVIEW" && measured?.moveName == hit.moveName &&
                    measured.excerptAtNanos == hit.moveSourceAtNanos && hit.faintArticleId in sound.evidenceReferences.orEmpty()
            }
            if (soundsMatch) SimultaneousFastImpact.estimate(byId.values, pair, it) else null
        }
        return latest.values.mapNotNull { decision ->
            val hit = decision.payload as ArchivedFinishingHitCredited
            if (!hit.valid || hit.moveKind == "UNKNOWN" || setOf(hit.damagedSide, hit.attackingSide) != setOf("PLAYER", "OPPONENT")) return@mapNotNull null
            val refs = (decision.predecessorIds + decision.evidenceReferences.orEmpty()).distinct()
            if (hit.faintArticleId !in refs || hit.moveArticleId !in refs) return@mapNotNull null
            val faint = byId[hit.faintArticleId] ?: return@mapNotNull null
            val loss = faint.payload as? ArchivedActivePokemonFaintedWitnessed ?: return@mapNotNull null
            if (loss.side != hit.damagedSide || !loss.speciesName.equals(hit.recipientSpeciesName, true)) return@mapNotNull null
            val move = byId[hit.moveArticleId] ?: return@mapNotNull null
            val clipAt = move.monotonicTimeNanos ?: return@mapNotNull null
            if (move.payload !is ArchivedFastMoveSoundMeasured && move.payload !is ArchivedDepartureFastMoveSoundMeasured && clipAt != hit.moveSourceAtNanos) return@mapNotNull null
            val owner = actorAt(hit.attackingSide, hit.moveSourceAtNanos) ?: return@mapNotNull null
            // Match-end charge credits can retain the announcement as their
            // only timestamp. Resolve the recipient at the completed impact,
            // while requiring that it still belongs to the same appearance.
            val terminalImpact = if (hit.basis == MatchEndAttackCredit.BASIS && hit.moveKind == "CHARGED" &&
                move.payload is ArchivedChargedMoveEnergySpent && hit.cryArticleId == null &&
                hit.landingAtNanos == hit.moveSourceAtNanos) {
                charges.singleOrNull {
                    it.completed && it.uniquelyOwned && !it.confirmedBlocked && it.side == hit.attackingSide &&
                        it.moveName.equals(hit.moveName, true) && move.articleId in it.articleIds
                }?.impactAtNanos?.takeIf {
                    it >= hit.landingAtNanos && appearanceAt(hit.damagedSide, it) == appearanceAt(hit.damagedSide, hit.landingAtNanos)
                } ?: return@mapNotNull null
            } else null
            val simultaneous = hit.basis == MatchEndSimultaneousFaint.BASIS
            val fit = joint.takeIf { simultaneous }
            val landingAt = fit?.landing ?: terminalImpact ?: hit.landingAtNanos
            // The count may have already cleared the active slot at the reception bound.
            // Read the recorded exchange on the audio clock, within that same appearance.
            val reviewedAudio = hit.basis == LiveFinishingHitResolver.CRY_AFTER_AUDIO &&
                move.sourceId == "MATCH_END_AUDIO_REVIEW" && move.payload is ArchivedDepartureFastMoveSoundMeasured
            val targetTime = if (reviewedAudio) hit.moveSourceAtNanos else landingAt
            val target = actorAt(hit.damagedSide, targetTime) ?: return@mapNotNull null
            if (reviewedAudio && (targetTime >= landingAt ||
                    landingAt != minOf(clipAt, faint.monotonicTimeNanos ?: return@mapNotNull null) ||
                    appearanceAt(hit.damagedSide, targetTime) != appearanceAt(hit.damagedSide, landingAt))) return@mapNotNull null
            if (!hit.attackerSpeciesName.equals(owner.speciesName, true) ||
                !hit.recipientSpeciesName.equals(target.speciesName, true)) return@mapNotNull null
            val ownerAt = appearanceAt(hit.attackingSide, hit.moveSourceAtNanos)
            val targetAt = appearanceAt(hit.damagedSide, landingAt)
            val ko = knockouts.singleOrNull { it.side == hit.damagedSide && it.appearanceAtNanos == targetAt &&
                it.speciesName.equals(target.speciesName, true) &&
                (hit.faintArticleId in it.sourceArticleIds || it.recordedAtNanos == faint.monotonicTimeNanos) } ?: return@mapNotNull null
            val faintIds = (ko.sourceArticleIds + hit.faintArticleId).distinct()
            val support = (refs + decision.articleId + fit?.sources.orEmpty()).distinct()
            val cry = hit.cryArticleId?.let { id ->
                val row = byId[id]?.takeIf { it.articleId in refs } ?: return@mapNotNull null
                val onset = row.monotonicTimeNanos ?: return@mapNotNull null
                if ((row.payload as? ArchivedBattleCryLocalized)?.speciesId != target.speciesId ||
                    appearanceAt(hit.damagedSide, onset) != targetAt) return@mapNotNull null
                ReplayTimeBound(onset, id)
            }
            if (simultaneous && (move.payload !is ArchivedDepartureFastMoveSoundMeasured ||
                    ko.basis != hit.basis || cry == null || (ko.timing as? ReplayFaintTiming.Cry)?.onset != cry ||
                    (hit.landingAtNanos != firstCry && hit.landingAtNanos != fit?.landing) ||
                    hit.moveSourceAtNanos >= landingAt)) return@mapNotNull null
            when (val source = move.payload) {
                is ArchivedAudioCaptured, is ArchivedFastMoveUseObserved, is ArchivedFastMoveSoundMeasured, is ArchivedDepartureFastMoveSoundMeasured -> {
                    if (source is ArchivedDepartureFastMoveSoundMeasured && (
                            !((move.sourceId == "DEPARTURE_FAST_MOVE_SOUND_WITNESS" && hit.basis == LiveFinishingHitResolver.CRY_AFTER_AUDIO) ||
                                reviewedAudio || (move.sourceId == "MATCH_END_AUDIO_REVIEW" && (hit.basis == MatchEndAttackCredit.BASIS || simultaneous))) ||
                            source.excerptAtNanos != hit.moveSourceAtNanos ||
                            source.moveName != hit.moveName || clipAt != cry?.atNanos || (!simultaneous && !reviewedAudio && clipAt != hit.landingAtNanos) ||
                            hit.faintArticleId !in move.evidenceReferences.orEmpty()
                        )) return@mapNotNull null
                    if (hit.moveKind != "FAST") return@mapNotNull null
                    if (source is ArchivedFastMoveSoundMeasured) {
                        if (hit.basis != LiveFinishingHitResolver.CRY_AFTER_AUDIO || move.sourceId != "FAST_MOVE_SOUND_WITNESS" ||
                            cry?.atNanos != hit.landingAtNanos) return@mapNotNull null
                        val sound = source.asScopedFastSound() ?: return@mapNotNull null
                        val side = ActivePokemonSide.valueOf(hit.damagedSide)
                        val actors = ActivePokemonSide.entries.mapNotNull { s -> actorAt(s.name, clipAt)?.let { s to it.speciesName } }.toMap()
                        val occurrence = FastMoveUseEvidence.sideMatchedSound(sound, clipAt, side, actors)
                            ?: return@mapNotNull null
                        if (occurrence.occurrenceAtNanos != hit.moveSourceAtNanos ||
                            !occurrence.moveName.equals(hit.moveName, true)) return@mapNotNull null
                    }
                    if (source is ArchivedAudioCaptured && (source.cueKind != "LOCALIZED_CRY" || cry?.atNanos != hit.landingAtNanos ||
                            hit.basis != LiveFinishingHitResolver.CRY_EFFECT)) return@mapNotNull null
                    if (source is ArchivedFastMoveUseObserved && (source.attackingSide != hit.attackingSide ||
                            source.damagedSide != hit.damagedSide)) return@mapNotNull null
                    val same = otherLinks.filterIsInstance<ReplayFinishingFastAssociation>().singleOrNull {
                        move.articleId in it.moveArticleIds && it.recipientAppearanceAtNanos == targetAt &&
                            it.attackerAppearanceAtNanos == ownerAt && it.attackingSide == hit.attackingSide }
                    ReplayFinishingFastAssociation(hit.attackingSide, owner.speciesName, hit.damagedSide, target.speciesName,
                        targetAt, hit.moveName, landingAt, same?.moveSourceAtNanos ?: hit.moveSourceAtNanos,
                        ko.recordedAtNanos, same?.moveArticleIds ?: listOf(move.articleId), support, faintIds, ownerAt,
                        reception = same?.reception, basis = hit.basis, departedBy = cry)
                }
                is ArchivedRawText, is ArchivedChargedMoveEnergySpent -> {
                    if (hit.moveKind != "CHARGED") return@mapNotNull null
                    if (source is ArchivedChargedMoveEnergySpent && (source.side != hit.attackingSide ||
                            !source.moveName.equals(hit.moveName, true))) return@mapNotNull null
                    if (source is ArchivedRawText && (cry == null || move.sourceId != "ANNOUNCEMENT_WITNESS" ||
                            hit.basis !in LiveFinishingHitResolver.BANNER_BASES)) return@mapNotNull null
                    // A charge assembled from its energy entry can cite the announcement
                    // through that entry. Require the exact banner ID and source clock.
                    val useIds = mutableSetOf(move.articleId)
                    if (source is ArchivedRawText) {
                        for (row in archive.articles) {
                            val spent = row.payload as? ArchivedChargedMoveEnergySpent ?: continue
                            if (row.matchId == archive.matchId && row.sourceId == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" &&
                                row.monotonicTimeNanos == clipAt && spent.side == hit.attackingSide &&
                                spent.speciesName.equals(owner.speciesName, true) && spent.moveName.equals(hit.moveName, true) &&
                                (move.articleId in row.predecessorIds || move.articleId in row.evidenceReferences.orEmpty())) {
                                useIds.add(row.articleId)
                            }
                        }
                    }
                    val eligible = charges.filter { it.completed && it.uniquelyOwned &&
                        it.side == hit.attackingSide && it.moveName.equals(hit.moveName, true) }
                    val exact = eligible.filter { it.articleIds.any(useIds::contains) }
                    // A validated credit can point to the repeat, while the existing
                    // throw is anchored to the typed opening. Require the opening's
                    // cited source and both appearances, and keep the repeat's own ID.
                    val candidates = if (exact.isEmpty() && source is ArchivedRawText) {
                        val openingIds = refs.mapNotNull(byId::get).filter { cue ->
                            val at = cue.monotonicTimeNanos
                            cue.payload == ArchivedChargeMoveUsedAnnounced && at != null && at < clipAt &&
                                sameAnnouncementEpisode(at, clipAt)
                        }.flatMap { cue ->
                            (cue.predecessorIds + cue.evidenceReferences.orEmpty()).mapNotNull(byId::get)
                                .filter { it.articleId in refs && it.payload is ArchivedRawText &&
                                    it.sourceId == "ANNOUNCEMENT_WITNESS" && it.monotonicTimeNanos == cue.monotonicTimeNanos }
                        }
                        eligible.filter { use ->
                            openingIds.any { it.monotonicTimeNanos == use.sourceAtNanos && it.articleId in use.articleIds } &&
                                appearanceAt(hit.attackingSide, use.sourceAtNanos) == ownerAt &&
                                appearanceAt(hit.damagedSide, use.sourceAtNanos) == targetAt &&
                                appearanceAt(hit.damagedSide, clipAt) == targetAt
                        }
                    } else exact
                    val charge = candidates.singleOrNull()?.takeUnless { it.confirmedBlocked } ?: return@mapNotNull null
                    ReplayFinishingChargeAssociation(hit.attackingSide, owner.speciesName, ownerAt, hit.damagedSide,
                        target.speciesName, targetAt, hit.moveName, charge.sourceAtNanos, ko.recordedAtNanos,
                        landingAt, ko.replacementAtNanos, (charge.articleIds + move.articleId).distinct(), faintIds, emptyList(),
                        basis = hit.basis, impactSupportArticleIds = (support +
                            matchEndChargeEvidenceByFaintId[hit.faintArticleId].orEmpty()).distinct(), departedBy = cry)
                }
                else -> null
            }
        }
    }
}

internal fun ArchivedFastMoveSoundMeasured.asScopedFastSound() = runCatching {
    FastMoveSoundMeasured(audible, onsetOffsetNanos, soundDurationNanos,
        spectralCentroidHz, peakAmplitude, attackingSide?.let(ActivePokemonSide::valueOf), soundOnsetMonotonicNanos,
        cueAttackingSide?.let(ActivePokemonSide::valueOf), analysisVersion,
        referenceCandidates = referenceCandidates.map {
            FastMoveSoundCandidate(it.moveName, it.referenceSha256, it.similarity, it.changingSimilarity,
                it.matchingOffsetNanos, it.referenceOffsetNanos, it.matchedDurationNanos)
        }, referenceMatchAccepted = referenceMatchAccepted,
        referenceSearchScopes = referenceSearchScopes.map {
            FastMoveSoundSearchScope(ActivePokemonSide.valueOf(it.side), it.speciesName,
                it.moveNames, it.contextArticleIds)
        })
}.getOrNull()
