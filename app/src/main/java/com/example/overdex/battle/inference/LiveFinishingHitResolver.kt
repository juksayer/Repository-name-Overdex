package com.example.overdex.battle.inference

import com.example.overdex.battle.custody.*
import com.example.overdex.battle.observation.isAttackOwnerIdentity
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.battle.audio.LiveDepartureMoveSoundWitness
import com.example.overdex.model.BattleResult
import com.example.overdex.battle.observation.isConnectionInterruptionText
import java.util.TreeMap
import kotlin.math.abs

internal data class LiveFinishingHitDecision(
    val payload: FinishingHitCredited,
    val evidenceReferences: List<String>,
    val sourceArticle: RealityArticle,
)

/** One instance per live Match. Evaluate an already named faint using only evidence delivered so far.
 * New evidence can withdraw its link; this observer never emits a use, loss, or HP reading. */
internal class LiveFinishingHitResolver(private val diagnostic: FinishingReviewDiagnostics? = null) {
    private val byId = HashMap<String, RealityArticle>()
    private val byTime = TreeMap<Long, MutableList<RealityArticle>>()
    private val identities = ActivePokemonSide.entries.associateWith { TreeMap<Long, MutableList<RealityArticle>>() }
    private val faints = mutableListOf<RealityArticle>()
    private val credits = mutableMapOf<String, LiveFinishingHitDecision>()

    fun index(article: RealityArticle): Boolean {
        val at = article.monotonicTimeNanos?.takeIf { it >= 0 } ?: return false
        val p = article.payload
        if (!relevant(article) || byId.putIfAbsent(article.id.value, article) != null) return false
        byTime.getOrPut(at, ::mutableListOf).add(article)
        if (p is ActivePokemonSpeciesWitnessed) {
            identities.getValue(p.side).getOrPut(at, ::mutableListOf).add(article)
        }
        if (p is ActivePokemonFaintedWitnessed) faints += article
        return true
    }

    /** Used when the result and the publication barrier have already completed. */
    fun resolveCompleted(): List<LiveFinishingHitDecision> = faints.mapNotNull { faint ->
        diagnostic?.begin(faint.id.value, faint.id.value)
        resolve(faint, completed = true) ?: terminalHpOwner(faint, faint.payload as ActivePokemonFaintedWitnessed)
    }

    fun accept(article: RealityArticle): List<LiveFinishingHitDecision> {
        if (!index(article)) return emptyList()
        val at = article.time
        val p = article.payload
        return faints.mapNotNull { faint ->
            val loss = faint.payload as ActivePokemonFaintedWitnessed
            // Most subsequent frames belong to another exchange. A late positive frame
            // of the original owner (including a living return) is an exception.
            val previous = credits[faint.id.value]
            val ownerBoundary = previous?.payload?.basis == FINAL_HP_OWNER &&
                (p is MatchEnded || p == ObservationRestartedByUser || p == ScreenIgnoredByUser ||
                    p == ObservationSessionStoppedByUser || p is ActivePokemonSpeciesWitnessed && p.side == loss.side)
            if (at > faint.time + MAX_COUNTER_DELAY && !ownerBoundary) {
                if (previous == null || !(survivalOf(article, loss) ||
                        p is ActivePokemonSpeciesWitnessed && p.side == loss.side &&
                            p.speciesId == loss.speciesId)) return@mapNotNull null
            }
            diagnostic?.begin(faint.id.value, article.id.value)
            val next = resolve(faint) ?: terminalHpOwner(faint, loss)
            if (next?.payload == previous?.payload) return@mapNotNull null
            if (next != null) {
                credits[faint.id.value] = next
                next
            } else {
                credits.remove(faint.id.value)
                previous?.copy(payload = previous.payload.copy(valid = false),
                    evidenceReferences = (previous.evidenceReferences + article.id.value).distinct())
            }
        }
    }

    private fun relevant(row: RealityArticle): Boolean = when (val p = row.payload) {
        is ActivePokemonSpeciesWitnessed -> isAttackOwnerIdentity(row)
        is ActivePokemonFaintedWitnessed -> p.speciesId != null && !p.speciesName.isNullOrBlank() &&
            row.sourceId.id == "${p.side.name}_POKEMON_FAINT_WITNESS"
        is PlayerTeamSlotConfigured -> row.sourceId.id == "CURRENT_TEAM_CONFIGURATION"
        is CropCaptured -> when (p.cropProvenance.cropName) {
            "AnnouncementCrop" -> row.sourceId.id == "ANNOUNCEMENT_CROP_CAPTURE" ||
                row.sourceId.id == "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE"
            "PlayerActiveSpeciesTextCrop" -> row.sourceId.id == "PLAYER_ACTIVE_SPECIES_TEXT_CAPTURE" && p.nativeTeamBadgePresent == true
            else -> false
        }
        ChargeMoveUsedAnnounced -> row.sourceId.id == "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS"
        is RawTestimony -> isConnectionInterruptionText(row.sourceId.id, p.data as? String) || row.sourceId.id == "PLAYER_SPECIES_OVERLAY_PIPELINE_OCR_RAW" ||
            row.sourceId.id.endsWith("_HP_EFFECTIVENESS_TEXT_WITNESS") && isBlockedText(p) ||
            row.sourceId.id == "ANNOUNCEMENT_WITNESS" && (equippedBanner(p) != null || ownershipBanner(p) != null ||
                DepartureCryFaint.entryName(p) != null || isBlockedText(p))
        is AudioCaptured -> p.cueKind == "LOCALIZED_CRY" || LiveDepartureMoveSoundWitness.retainedMoveClip(row, p)
        is ActiveHpBarMeasured -> p.fillColor in LIVE_COLORS || p.fillColor == "EMPTY"
        is CompleteHpBarObserved -> p.status in setOf("LIVE_COLOR", "VISIBLE_EMPTY") || p.chargeTransition
        is FastMoveUseObserved -> FastMoveUseEvidence.establishesUse(p.evidenceKinds)
        is FastMoveSoundMeasured -> p.audible && p.referenceMatchAccepted
        is OpponentBattleResourceCountMeasured -> p.resource == OpponentBattleResource.SHIELDS || ballReading(row, ActivePokemonSide.OPPONENT) != null
        is PlayerPokeBallCountMeasured -> ballReading(row, ActivePokemonSide.PLAYER) != null
        is SpeciesCheckMeasured -> p.reason == "SWITCH" && p.status == "OPENED"
        is ChargedMoveEnergySpent, is BattleCryLocalized, is RepeatCryDepartureCandidateObserved,
        is DepartureFastMoveSoundMeasured, is ActiveHpBarDamageTickMeasured, is FastMoveIdentified,
        is FastMoveRecipientVisualArtifactMeasured, is ActiveHpBarBorderPulseObserved,
        is PlayerShieldCountMeasured, is MatchEnded, MatchStarted, ScreenIgnoredByUser,
        ObservationRestartedByUser, ObservationSessionStoppedByUser, GetReadyWitnessed, AttackIncoming -> true
        else -> false
    }

    private val RealityArticle.time: Long get() = requireNotNull(monotonicTimeNanos)
    private fun rows(from: Long, until: Long): Sequence<RealityArticle> =
        byTime.subMap(from, true, until, true).values.asSequence().flatten()
    private fun sources(article: RealityArticle) =
        (article.evidenceReferences.orEmpty() + article.predecessorIds.map { it.value }).distinct()
    private fun active(side: ActivePokemonSide, at: Long): RealityArticle? {
        val readings = identities.getValue(side).floorEntry(at)?.value ?: return null
        return readings.distinctBy { (it.payload as ActivePokemonSpeciesWitnessed).speciesId }.singleOrNull()
    }

    private fun resolve(faint: RealityArticle, completed: Boolean = false): LiveFinishingHitDecision? {
        val loss = faint.payload as ActivePokemonFaintedWitnessed
        val window = rows(faint.time - MAX_FAINT_DELAY, faint.time + CRY_TOLERANCE).toList()
        val measured = window.mapNotNull { row ->
            val candidate = when (val move = row.payload) {
                is DepartureFastMoveSoundMeasured -> cryHit(faint, row, move)
                is FastMoveUseObserved -> measuredHit(faint, row, move) ?: audibleHit(faint, row, move)
                is ChargedMoveEnergySpent -> chargedHit(faint, row, move, completed)
                else -> return@mapNotNull null
            }
            diagnostic?.candidate(faint.id.value, row.id.value, when {
                candidate != null -> "Supported " + candidate.payload.basis
                row.payload is FastMoveUseObserved -> "No qualified terminal tick or directed audio and receipt"
                row.payload is ChargedMoveEnergySpent -> "No qualified charge completion and terminal impact"
                else -> "Departure sound did not establish this exchange"
            })
            candidate
        }
        val overlap = overlappingPlayerBanner(faint, loss)
        val options = (measured + listOfNotNull(overlap?.takeUnless { banner ->
            measured.any { it.payload.moveKind == "CHARGED" && it.payload.moveName == banner.payload.moveName &&
                it.payload.attackerSpeciesName == banner.payload.attackerSpeciesName &&
                it.payload.moveSourceAtNanos == banner.payload.moveSourceAtNanos }
        })).filterNot { option ->
            contradictedBySurvival(option.payload, faint, loss).also { rejected ->
                if (rejected) diagnostic?.candidate(faint.id.value, option.payload.moveArticleId, "Subsequent living HP")
            }
        }
        // When the admitted same-side hit also owns a directly measured terminal tick,
        // retain both sources and use the departure cry for presentation timing.
        val named = options.distinctBy { it.payload.moveArticleId }.filterNot { candidate ->
            // A subsequently received, independently supported attack on this same
            // appearance supersedes an earlier ordinary hit. Two near-simultaneous
            // candidate attacks cannot be ordered this way.
            candidate.payload.basis == AUDIBLE_FAST && options.any { later ->
                later.payload.landingAtNanos - candidate.payload.landingAtNanos > CRY_COMPETITION
            }
        }
        if (named.all { competingEvent(it, faint) })
            return precedingFastSound(faint, loss, window) ?: finalCryOwner(faint, loss)
        val cry = named.singleOrNull { it.payload.basis == CRY_EFFECT }
        val direct = named.singleOrNull { it.payload.basis == DIRECT_FAST || it.payload.basis == COUNTED_FAST || it.payload.basis == AUDIBLE_FAST }
        val confirmed = if (cry != null && direct != null && named.size == 2 &&
            cry.payload.attackerSpeciesName == direct.payload.attackerSpeciesName &&
            cry.payload.moveName == direct.payload.moveName &&
            abs(cry.payload.landingAtNanos - direct.payload.landingAtNanos) <= CRY_TOLERANCE) {
            cry.copy(evidenceReferences = (cry.evidenceReferences + direct.evidenceReferences).distinct())
        } else named.singleOrNull() ?: return finalCryOwner(faint, loss)
        return confirmed.takeUnless { competingEvent(it, faint) } ?: finalCryOwner(faint, loss)
    }

    private fun nativeBalls(row: RealityArticle, side: ActivePokemonSide): Int? =
        if (row.confident) ballReading(row, side) else null

    private fun ballReading(row: RealityArticle, side: ActivePokemonSide): Int? {
        if (row.sourceId.id != "${side.name}_POKE_BALLS_WITNESS" || row.confidence != null && !row.confident) return null
        return when (val p = row.payload) {
            is OpponentBattleResourceCountMeasured -> p.visibleCount.takeIf { side == ActivePokemonSide.OPPONENT &&
                p.resource == OpponentBattleResource.POKE_BALLS && p.maximumCount == 3 }
            is PlayerPokeBallCountMeasured -> p.visibleCount.takeIf { side == ActivePokemonSide.PLAYER && p.maximumCount == 3 }
            else -> null
        }?.takeIf { it in 1..3 }
    }

    /** Only ownership is resolved. The verified empty frame bounds the faint, not a move or its impact. */
    private fun terminalHpOwner(faint: RealityArticle, loss: ActivePokemonFaintedWitnessed): LiveFinishingHitDecision? {
        if (loss.basis != VerifiedHpFaintResolver.BASIS) return null
        val proof = sources(faint).mapNotNull(byId::get)
        val red = proof.singleOrNull { survivalOf(it, loss) } ?: return null
        val empty = proof.singleOrNull { row ->
            val hp = row.payload as? ActiveHpBarMeasured
            hp?.side == loss.side && hp.fillColor == "EMPTY" && hp.filledFraction == 0f && row.time == faint.time
        } ?: return null
        val owner = active(loss.side.other, red.time) ?: return null
        val actor = owner.payload as ActivePokemonSpeciesWitnessed
        if (!owner.confident || actor.speciesId == null || changedActor(loss.side.other, actor.speciesId, red.time, empty.time)) return null
        val count = rows(0, faint.time).lastOrNull { nativeBalls(it, loss.side) != null } ?: return null
        if (byTime[count.time].orEmpty().mapNotNull { nativeBalls(it, loss.side) }.distinct().size != 1) return null
        if (nativeBalls(count, loss.side) != 1) return null
        val expectedResult = if (loss.side == ActivePokemonSide.OPPONENT) BattleResult.WIN else BattleResult.LOSS
        if (rows(minOf(count.time, owner.time, red.time), byTime.lastKey()).any { row ->
                when (val p = row.payload) {
                    is MatchEnded -> row.time < faint.time || p.result != expectedResult
                    is RawTestimony -> row.time in red.time..empty.time && isConnectionInterruptionText(row.sourceId.id, p.data as? String)
                    is SpeciesCheckMeasured -> p.triggerMonotonicNanos in red.time..empty.time
                    is ActivePokemonSpeciesWitnessed -> p.side == loss.side && row.time >= faint.time && p.speciesId != loss.speciesId
                    is ActivePokemonFaintedWitnessed -> p.side == actor.side && p.speciesId == actor.speciesId &&
                        row.time in owner.time..empty.time
                    MatchStarted, ScreenIgnoredByUser, ObservationRestartedByUser, ObservationSessionStoppedByUser -> row.time <= empty.time
                    else -> false
                }
            }) return null
        val credit = decision(faint, empty, empty, actor.speciesName, "Unknown move", "UNKNOWN", FINAL_HP_OWNER,
            listOf(count.id.value, owner.id.value, red.id.value)) ?: return null
        return credit.takeUnless { contradictedBySurvival(it.payload, faint, loss) }
    }

    /** A confirmed terminal departure identifies the recipient. The opposing
     * active appearance owns the KO even when its exact move is unresolved. */
    private fun finalCryOwner(faint: RealityArticle, loss: ActivePokemonFaintedWitnessed): LiveFinishingHitDecision? {
        if (loss.basis != DepartureCryFaint.LAST) return null
        val cry = terminalCry(faint) ?: return null
        val owner = active(loss.side.other, cry.time) ?: return null
        val actor = owner.payload as ActivePokemonSpeciesWitnessed
        if (rows(owner.time, byTime.lastKey()).any { row ->
                when (val p = row.payload) {
                    is ActivePokemonFaintedWitnessed -> p.side == loss.side.other && p.speciesId == actor.speciesId && row.time <= cry.time
                    is ActivePokemonSpeciesWitnessed -> p.side == loss.side &&
                        p.speciesId != loss.speciesId && row.time > cry.time
                    ScreenIgnoredByUser, ObservationRestartedByUser, ObservationSessionStoppedByUser -> row.time <= cry.time
                    else -> false
                }
            }) return null
        val credit = decision(faint, cry, cry, actor.speciesName, "Unknown move", "UNKNOWN", FINAL_CRY_OWNER,
            listOf(cry.id.value), cry.id.value) ?: return null
        return credit.takeUnless { contradictedBySurvival(it.payload, faint, loss) }
    }

    /** The cry bounds the inferred landing when the last heard attack has no impact frame. */
    private fun precedingFastSound(faint: RealityArticle, loss: ActivePokemonFaintedWitnessed,
                                   window: List<RealityArticle>): LiveFinishingHitDecision? {
        val cry = terminalCry(faint) ?: return null
        val sounds = window.mapNotNull { row ->
            val sound = row.payload as? FastMoveSoundMeasured ?: return@mapNotNull null
            if (row.sourceId.id != "FAST_MOVE_SOUND_WITNESS" || row.time > cry.time) return@mapNotNull null
            val pair = ActivePokemonSide.entries.mapNotNull { side ->
                (active(side, row.time)?.payload as? ActivePokemonSpeciesWitnessed)?.speciesName?.let { side to it }
            }.toMap()
            val heard = FastMoveUseEvidence.sideMatchedSound(sound, row.time, loss.side, pair) ?: return@mapNotNull null
            val owner = pair[heard.attackingSide] ?: return@mapNotNull null
            if (heard.occurrenceAtNanos < 0 || window.any { it.payload is FastMoveUseObserved &&
                    row.id.value in sources(it) }) return@mapNotNull null
            val move = rows(0, heard.occurrenceAtNanos).lastOrNull { (it.payload as? FastMoveIdentified)?.side == heard.attackingSide }
                ?: return@mapNotNull null
            val known = move.payload as FastMoveIdentified
            if (!known.moveName.equals(heard.moveName, true) || !known.speciesName.equals(owner, true) ||
                known.moveDurationNanos !in 1..MAX_PENDING_FAST || heard.segmentAtNanos > cry.time ||
                cry.time - heard.occurrenceAtNanos !in 0..2 * known.moveDurationNanos) return@mapNotNull null
            if (ActivePokemonSide.entries.any { side ->
                    val species = (active(side, heard.occurrenceAtNanos)?.payload as? ActivePokemonSpeciesWitnessed)?.speciesId
                    species == null || changedActor(side, species, heard.occurrenceAtNanos, cry.time)
                }) return@mapNotNull null
            val interval = rows(heard.occurrenceAtNanos, cry.time)
            if (interval.any { it.payload == ChargeMoveUsedAnnounced || it.payload == AttackIncoming ||
                    it.payload == GetReadyWitnessed ||
                    (it.time >= heard.occurrenceAtNanos + known.moveDurationNanos && survivalOf(it, loss)) }) return@mapNotNull null
            val candidate = decision(faint, row, cry, owner, known.moveName, "FAST", CRY_AFTER_AUDIO,
                listOf(move.id.value) + heard.contextArticleIds, cry.id.value) ?: return@mapNotNull null
            candidate.copy(payload = candidate.payload.copy(moveSourceAtNanos = heard.occurrenceAtNanos))
        }.filterNot { contradictedBySurvival(it.payload, faint, loss) || competingEvent(it, faint) }
        val latest = sounds.maxWithOrNull(compareBy({ it.payload.moveSourceAtNanos }, { it.payload.moveArticleId })) ?: return null
        val sameAttack = sounds.filter { it.payload.moveName == latest.payload.moveName &&
            latest.payload.moveSourceAtNanos - it.payload.moveSourceAtNanos <= CRY_TOLERANCE }
        if (sameAttack.size != sounds.size) return null
        return latest.copy(evidenceReferences = sameAttack.flatMap { it.evidenceReferences }.distinct())
    }

    private fun contradictedBySurvival(link: FinishingHitCredited, faint: RealityArticle,
                                       loss: ActivePokemonFaintedWitnessed): Boolean {
        val nextOccupant = identities.getValue(loss.side).tailMap(link.landingAtNanos, false).values
            .asSequence().flatten().firstOrNull { (it.payload as ActivePokemonSpeciesWitnessed).speciesId != loss.speciesId }
        val provenEntry = if (loss.basis == DepartureCryFaint.REPLACED)
            sources(faint).mapNotNull(byId::get).firstOrNull { it.time > faint.time && DepartureCryFaint.entryName(it.payload) != null }
            else null
        val until = listOfNotNull(nextOccupant?.time, provenEntry?.time).minOrNull()?.minus(1) ?: byTime.lastKey()
        if (rows(link.landingAtNanos, until).any { survivalOf(it, loss) }) return true
        // A living return before the loss is resolved is incompatible with
        // crediting that earlier appearance, even when the later count is genuine.
        return nextOccupant != null && nextOccupant.time <= faint.time &&
            rows(nextOccupant.time, faint.time).any { survivalOf(it, loss) }
    }

    private fun cryHit(faint: RealityArticle, row: RealityArticle, move: DepartureFastMoveSoundMeasured): LiveFinishingHitDecision? {
        val loss = faint.payload as ActivePokemonFaintedWitnessed
        if (row.sourceId.id != "DEPARTURE_FAST_MOVE_SOUND_WITNESS" || !row.confident) return null
        if (loss.basis == DepartureCryFaint.LAST && faint.id.value in sources(row)) {
            val cry = terminalCry(faint) ?: return null
            val support = sources(row).mapNotNull(byId::get)
            if (cry.id.value !in sources(row) || row.time != cry.time) return null
            val clip = support.singleOrNull { it.payload is AudioCaptured && (it.id.value in sources(cry) ||
                LiveDepartureMoveSoundWitness.retainedMoveClip(it, it.payload)) } ?: return null
            if (move.fragments.size < 2 || move.fragments.sortedBy { it.queryOffsetNanos }.zipWithNext().any { (a, b) ->
                    a.queryOffsetNanos + a.durationNanos > b.queryOffsetNanos
                }) return null
            if (move.fragments.any { part ->
                    part.durationNanos < 200_000_000L || part.referenceOffsetNanos < 0 || part.queryOffsetNanos < 0 ||
                        part.queryOffsetNanos + part.durationNanos > (clip.payload as AudioCaptured).durationNanos ||
                        abs(clip.time + part.queryOffsetNanos - part.referenceOffsetNanos - move.excerptAtNanos) > 5_000_000L
                }) return null
            val known = support.mapNotNull { it.payload as? FastMoveIdentified }
            val attack = known.singleOrNull { it.side == loss.side.other && it.moveName == move.moveName } ?: return null
            if (known.none { it.side == loss.side && it.speciesName == loss.speciesName && it.moveName != attack.moveName } ||
                attack.moveDurationNanos !in 1..MAX_PENDING_FAST || move.excerptAtNanos < clip.time ||
                cry.time - move.excerptAtNanos !in 0..2 * attack.moveDurationNanos ||
                rows(move.excerptAtNanos, cry.time).any { survivalOf(it, loss) || it.payload == ChargeMoveUsedAnnounced } ||
                move.fragments.any { it.correlation !in .80f..1f }) return null
            val result = decision(faint, row, cry, attack.speciesName, move.moveName, "FAST", CRY_AFTER_AUDIO,
                sources(row), cry.id.value) ?: return null
            for (side in ActivePokemonSide.entries) {
                val id = (active(side, move.excerptAtNanos)?.payload as? ActivePokemonSpeciesWitnessed)?.speciesId ?: return null
                if (changedActor(side, id, move.excerptAtNanos, cry.time)) return null
            }
            return result.copy(payload = result.payload.copy(moveSourceAtNanos = move.excerptAtNanos))
        }
        if (!loss.basis.contains("POKE_BALL_COUNT_DECREASE") || loss.basis.endsWith("_AGGREGATE") ||
            abs(move.excerptAtNanos - row.time) > CRY_TOLERANCE) return null
        val support = sources(row).mapNotNull(byId::get)
        val repeat = support.singleOrNull { (it.payload as? RepeatCryDepartureCandidateObserved)?.side == loss.side &&
            it.time == row.time } ?: return null
        val occurrence = repeat.payload as RepeatCryDepartureCandidateObserved
        val appearance = occurrence.possibleAppearanceIds.singleOrNull() ?: return null
        if (occurrence.speciesId != loss.speciesId || appearance !in sources(faint)) return null
        val cry = support.singleOrNull { (it.payload as? BattleCryLocalized)?.speciesId == loss.speciesId &&
            it.id.value in occurrence.cryOccurrenceIds && it.time == repeat.time } ?: return null
        val clip = support.singleOrNull { it.payload is AudioCaptured && it.id.value in sources(cry) } ?: return null
        if (clip.time > cry.time) return null
        val attacked = loss.side.other
        val known = support.mapNotNull { it.payload as? FastMoveIdentified }
        val named = known.singleOrNull { it.side == attacked && it.moveName == move.moveName } ?: return null
        val other = known.singleOrNull { it.side == loss.side && it.moveName != move.moveName } ?: return null
        if (!other.speciesName.equals(loss.speciesName, true)) return null
        // Incoming-charge context does not certify that a shield was consumed.
        // Ordinary HP movement and an independently heard attack and cry establish resumed play.
        val resumed = rows(clip.time, cry.time).lastOrNull {
            val tick = it.payload as? ActiveHpBarDamageTickMeasured
            tick?.damagedSide == attacked && tick.afterFraction > 0f &&
                it.sourceId.id == "${attacked.name}_ACTIVE_HP_BAR_DAMAGE_TICK_WITNESS"
        } ?: return null
        return decision(faint, clip, cry, named.speciesName, move.moveName, "FAST", CRY_EFFECT,
            sources(row) + listOf(row.id.value, resumed.id.value, appearance), cry.id.value)
    }

    private fun measuredHit(faint: RealityArticle, row: RealityArticle, use: FastMoveUseObserved): LiveFinishingHitDecision? {
        val loss = faint.payload as ActivePokemonFaintedWitnessed
        if (use.damagedSide != loss.side || use.attackingSide == loss.side || "HP_DAMAGE_TICK" !in use.evidenceKinds) return null
        val owner = use.attackerSpeciesName ?: return null
        val tick = sources(row).mapNotNull(byId::get).singleOrNull { source ->
            val hit = source.payload as? ActiveHpBarDamageTickMeasured
            hit?.damagedSide == loss.side && hit.afterFraction == 0f && source.confident &&
                source.sourceId.id == "${loss.side.name}_ACTIVE_HP_BAR_DAMAGE_TICK_WITNESS"
        } ?: return null
        if (abs(row.time - tick.time) > 350_000_000L) return null
        val named = rows(0, row.time).lastOrNull { a ->
            val m = a.payload as? FastMoveIdentified
            m?.side == use.attackingSide && m.speciesName.equals(owner, true)
        } ?: return null
        val orange = cryImpact(faint)?.takeIf { it.time == tick.time }
        if (orange != null) return decision(faint, row, orange, owner, (named.payload as FastMoveIdentified).moveName,
            "FAST", DepartureCryFaint.IMPACT, listOf(tick.id.value, orange.id.value, named.id.value), crySource(faint))
        val outline = emptyFrame(loss.side, tick.time, "${loss.side.name}_ACTIVE_HP_BAR_WITNESS")
        if (outline == null) {
            // A named loss independently citing a single native count decrease can
            // confirm the zero tick even when the complete empty outline is missing.
            // No tick, no cited drop, or any live column on that frame keeps it open.
            val drop = countedLoss(faint, loss, tick.time) ?: return null
            if (rows(tick.time, faint.time).any { survivalOf(it, loss) }) return null
            return decision(faint, row, tick, owner, (named.payload as FastMoveIdentified).moveName, "FAST",
                COUNTED_FAST, drop + listOf(tick.id.value, named.id.value))
        }
        val (profile, counter) = outline
        return decision(faint, row, tick, owner, (named.payload as FastMoveIdentified).moveName, "FAST", DIRECT_FAST,
            listOf(tick.id.value, profile.id.value, counter.id.value, named.id.value))
    }

    private fun countedLoss(faint: RealityArticle, loss: ActivePokemonFaintedWitnessed, impact: Long,
                            requireCitedPair: Boolean = false): List<String>? {
        if (impact > faint.time) return null
        val counts = rows(0, faint.time).mapNotNull { row ->
            // Older native counters carry no individual score. Use those readings only as a pair
            // explicitly cited by a confident count-based loss, never as independent final-ball proof.
            (if (requireCitedPair) ballReading(row, loss.side) else nativeBalls(row, loss.side))?.let { it to row }
        }.toList()
        val after = counts.lastOrNull() ?: return null
        if (after.second.time < impact || after.second.id.value !in sources(faint)) return null
        val before = counts.lastOrNull { it.second.time < impact } ?: return null
        if (requireCitedPair && (before.second.id.value !in sources(faint) || after.second.time != faint.time)) return null
        if (before.first != after.first + 1 || counts.any { (n, row) ->
                row.time in impact..after.second.time && n != after.first ||
                    row.time <= before.second.time && n < before.first
            }) return null
        return listOf(before.second.id.value, after.second.id.value)
    }

    /** A directed, actually received hit can survive a missing empty outline. A
     * request for audio, a legal move, or an unsided sound does not identify it. */
    private fun audibleHit(faint: RealityArticle, row: RealityArticle, use: FastMoveUseObserved): LiveFinishingHitDecision? {
        val loss = faint.payload as ActivePokemonFaintedWitnessed
        if (use.damagedSide != loss.side || FastMoveUseEvidence.MATCHED_AUDIO !in use.evidenceKinds ||
            row.time > faint.time || row.sourceId.id != "FAST_MOVE_USE_INTERPRETER") return null
        val owner = use.attackerSpeciesName ?: return null
        val evidence = sources(row).mapNotNull(byId::get)
        val receipt = evidence.firstOrNull { a ->
            abs(a.time - row.time) <= CRY_TOLERANCE && when (val p = a.payload) {
                is ActiveHpBarBorderPulseObserved -> p.damagedBarSide == loss.side
                is ActiveHpBarDamageTickMeasured -> p.damagedSide == loss.side
                is FastMoveRecipientVisualArtifactMeasured -> p.damagedSide == loss.side &&
                    p.changedPixelFraction >= .08f && p.meanColorDistance >= .16f && p.changedSampleCount > 0
                else -> false
            }
        } ?: return null
        if (evidence.any { it.payload is ActiveHpBarDamageTickMeasured && it.payload.damagedSide == loss.side &&
                it.payload.afterFraction > 0 && it.confident }) return null
        val pair = ActivePokemonSide.entries.mapNotNull { side ->
            (active(side, receipt.time)?.payload as? ActivePokemonSpeciesWitnessed)?.speciesName?.let { side to it }
        }.toMap()
        val sounds = evidence.mapNotNull { a ->
            val sound = a.payload as? FastMoveSoundMeasured ?: return@mapNotNull null
            FastMoveUseEvidence.recipientAudioSupport(sound, a.time, loss.side, receipt.time, pair)?.let { a to it }
        }
        val (sound, match) = sounds.singleOrNull() ?: return null
        if (use.appearanceId != null && evidenceOwnerChanged(use.appearanceId, use.attackingSide, owner, receipt.time)) return null
        val from = minOf(match.occurrenceAtNanos, receipt.time)
        if (from < 0 || ActivePokemonSide.entries.any { side ->
                val id = (active(side, receipt.time)?.payload as? ActivePokemonSpeciesWitnessed)?.speciesId
                changedActor(side, id, from, maxOf(match.occurrenceAtNanos, receipt.time)) ||
                    (active(side, from)?.payload as? ActivePokemonSpeciesWitnessed)?.speciesId != id
            }) return null
        // For a delayed count, a source-timed sided cry can still place the departure
        // immediately after receipt, even when its custody record arrives much later.
        val cry = rows(receipt.time - CRY_TOLERANCE, minOf(faint.time, receipt.time + MAX_RECEIPT_TO_LOSS))
            .firstOrNull { a ->
                val p = a.payload as? RepeatCryDepartureCandidateObserved
                p?.side == loss.side && p.speciesId == loss.speciesId &&
                    p.possibleAppearanceIds.singleOrNull() in sources(faint)
            }
        if (cry == null && faint.time - receipt.time > MAX_RECEIPT_TO_LOSS) return null
        val cryId = (cry?.payload as? RepeatCryDepartureCandidateObserved)?.cryOccurrenceIds
            ?.singleOrNull { id -> (byId[id]?.payload as? BattleCryLocalized)?.speciesId == loss.speciesId &&
                byId[id]?.monotonicTimeNanos == cry?.monotonicTimeNanos }
        return decision(faint, row, receipt, owner, match.moveName, "FAST", AUDIBLE_FAST,
            (sources(row) + listOfNotNull(cry?.id?.value, cryId, sound.id.value)).distinct(), cryId)
    }

    private fun evidenceOwnerChanged(identityId: String, side: ActivePokemonSide, owner: String, at: Long): Boolean {
        val appearance = byId[identityId] ?: return true
        val identity = appearance.payload as? ActivePokemonSpeciesWitnessed ?: return true
        return identity.side != side || !identity.speciesName.equals(owner, true) ||
            appearance.time > at || changedActor(side, identity.speciesId, appearance.time, at)
    }

    private fun emptyFrame(side: ActivePokemonSide, time: Long, source: String): Pair<RealityArticle, RealityArticle>? {
        val frame = byTime[time].orEmpty()
        val profile = frame.singleOrNull { it.payload is CompleteHpBarObserved && it.payload.side == side &&
            it.payload.status == "VISIBLE_EMPTY" && it.payload.liveColumns == 0 && it.payload.damageColumns == 0 &&
            (it.payload.unmaskedUncertainColumns ?: 0) == 0 && it.payload.complete && it.confident } ?: return null
        val bar = profile.payload as CompleteHpBarObserved
        val counter = frame.singleOrNull { it.payload is ActiveHpBarMeasured && it.payload.side == side &&
            it.sourceId.id == source && it.payload.filledFraction == 0f &&
            it.payload.fillColor == "EMPTY" && it.confident && it.payload.barLeft == bar.barLeft &&
            it.payload.barRight == bar.barRight && it.payload.barTop == bar.barTop && it.payload.barBottom == bar.barBottom &&
            it.payload.sourceWidth == bar.sourceWidth && it.payload.sourceHeight == bar.sourceHeight } ?: return null
        return profile to counter
    }

    private fun chargedHit(faint: RealityArticle, row: RealityArticle, move: ChargedMoveEnergySpent,
                           completed: Boolean): LiveFinishingHitDecision? {
        val loss = faint.payload as ActivePokemonFaintedWitnessed
        if (move.side == loss.side || row.sourceId.id != "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" ||
            move.basis !in NAMED_CHARGE_BASES || row.time > faint.time) return null
        // A count drop in the receiver's shield strip independently contradicts an unblocked finish.
        val phase = rows(row.time - MAX_FAINT_DELAY, row.time).lastOrNull { a ->
            a.payload == GetReadyWitnessed || a.payload == AttackIncoming || a.payload is ChargedMoveEnergySpent && a.id != row.id
        }?.takeIf { (move.side == ActivePokemonSide.PLAYER && it.payload == GetReadyWitnessed) ||
            (move.side == ActivePokemonSide.OPPONENT && it.payload == AttackIncoming) }
        if (rows(row.time, faint.time).any { it.payload is RawTestimony &&
                isBlockedText(it.payload) }) return null
        val phaseAt = phase?.time ?: row.time
        val counts = rows(phaseAt - MAX_FAINT_DELAY, faint.time + MAX_COUNTER_DELAY)
            .mapNotNull { a -> shieldCount(a, loss.side)?.let { it to a.time } }.toList()
        val during = counts.dropWhile { it.second < phaseAt }.map { it.first }
        val baseline = counts.lastOrNull { it.second < phaseAt }?.first
        if ((listOfNotNull(baseline) + during).zipWithNext().any { (before, after) -> after < before }) return null
        val before = counts.lastOrNull { it.second <= row.time }?.first ?: if (cryImpact(faint) != null)
            rows(0, row.time).mapNotNull { shieldCount(it, loss.side) }.lastOrNull()?.takeIf { it == 0 } else null
        if (loss.basis == TerminalChargedFaintResolver.BASIS && row.id.value in sources(faint)) {
            return decision(faint, row, faint, move.speciesName, move.moveName, "CHARGED", TERMINAL_CHARGE, sources(faint))
        }
        val countBasis = "${loss.side.name}_POKE_BALL_COUNT_DECREASE"
        if (completed && faint.confident && (loss.basis == countBasis || loss.basis == "${countBasis}_WITH_BATTLE_CRY")) {
            if (phase != null && loss.basis == countBasis) countedCharge(faint, row, move, phase)?.let { return it }
            countedDeparture(faint, row, move, phase)?.let { return it }
        }
        if (before == null || (before > 0 && counts.none { (n, at) -> n == before && at > row.time })) return null
        val orange = cryImpact(faint)
        if (orange != null && orange.time - row.time in 0..MAX_CHARGE_IMPACT) {
            return decision(faint, row, orange, move.speciesName, move.moveName, "CHARGED",
                DepartureCryFaint.IMPACT, sources(faint), crySource(faint))
        }
        val source = "CHARGED_IMPACT_${loss.side.name}_HP_BAR_FRAME_WITNESS"
        val chargeRefs = (sources(row) + row.id.value).toSet()
        val impact = rows(row.time, minOf(faint.time, row.time + MAX_CHARGE_IMPACT)).firstOrNull {
            it.sourceId.id == source && it.payload is ActiveHpBarMeasured && it.payload.side == loss.side &&
                sources(it).any(chargeRefs::contains) && emptyFrame(loss.side, it.time, source) != null
        }
        if (impact == null) {
            val cry = terminalCry(faint) ?: return null
            if (cry.time - row.time !in 0..MAX_CHARGE_IMPACT || rows(row.time, cry.time).any {
                    (it.payload == ChargeMoveUsedAnnounced && it.id.value !in sources(row) && it.time != row.time) ||
                        (it.sourceId.id == source && sources(it).any(chargeRefs::contains) && survivalOf(it, loss))
                }) return null
            return decision(faint, row, cry, move.speciesName, move.moveName, "CHARGED",
                CRY_AFTER_CHARGE, sources(row) + rows(phaseAt - MAX_FAINT_DELAY, cry.time + MAX_COUNTER_DELAY)
                    .filter { shieldCount(it, loss.side) != null }.map { it.id.value }.toList(), cry.id.value)
        }
        val (profile, bar) = emptyFrame(loss.side, impact.time, source) ?: return null
        val shieldIds = rows(phaseAt - MAX_FAINT_DELAY, faint.time + MAX_COUNTER_DELAY)
            .filter { shieldCount(it, loss.side) != null }.map { it.id.value }.toList()
        return decision(faint, row, impact, move.speciesName, move.moveName, "CHARGED", PHASE_CHARGE,
            listOfNotNull(profile.id.value, bar.id.value, phase?.id?.value) + shieldIds)

    }

    private val CompleteHpBarObserved.chargeTransition get() = DepartureCryFaint.orange(this) ||
        (status == "UNRESOLVED_COLOR" && coherentDamageColor == true && liveColumns == 0 &&
            damageColumns in 1..interiorColumns)

    private fun exactBanner(article: RealityArticle, move: ChargedMoveEnergySpent) =
        article.sourceId.id == "ANNOUNCEMENT_WITNESS" && article.payload is RawTestimony &&
            article.payload.data.toString().substringBefore('!').trim().equals("${move.speciesName} used ${move.moveName}", true)

    /** The count establishes the loss. A coherent orange transition times the receipt, even
     * when the depleted part of the bar is unreadable. Never promote that frame to empty HP. */
    private fun countedCharge(faint: RealityArticle, row: RealityArticle, move: ChargedMoveEnergySpent,
                              phase: RealityArticle): LiveFinishingHitDecision? {
        val loss = faint.payload as ActivePokemonFaintedWitnessed
        val banner = sources(row).mapNotNull(byId::get).singleOrNull {
            it.time == row.time && exactBanner(it, move)
        } ?: return null
        val frames = rows(phase.time, minOf(faint.time, row.time + MAX_CHARGE_IMPACT)).filter {
            it.sourceId.id == "COMPLETE_${loss.side.name}_HP_BAR_FRAME_WITNESS" && it.confident &&
                it.payload is CompleteHpBarObserved && it.payload.side == loss.side && it.payload.complete
        }.toList()
        val impact = frames.firstOrNull { it.time >= row.time && (it.payload as CompleteHpBarObserved).chargeTransition }
            ?: return null
        val live = frames.lastOrNull { it.time < impact.time && survivalOf(it, loss) } ?: return null
        val prior = live.payload as CompleteHpBarObserved
        val damage = impact.payload as CompleteHpBarObserved
        val start = prior.appearanceStartedAtNanos ?: return null
        val entry = active(loss.side, start) ?: return null
        if (entry.time != start || entry.id.value !in sources(faint) || start > live.time ||
            damage.appearanceStartedAtNanos != start || damage.coherentDamageColor == false ||
            !qualifiedCenteredDamage(damage.barLeft, damage.barTop, damage.barRight, damage.barBottom,
                damage.sourceWidth, damage.sourceHeight, damage.interiorColumns, damage.liveColumns,
                damage.damageColumns, damage.status, impact.confidence) ||
            changedActor(loss.side, loss.speciesId, start, impact.time) ||
            prior.sourceWidth != damage.sourceWidth || prior.sourceHeight != damage.sourceHeight ||
            abs(prior.interiorColumns - damage.interiorColumns) > 1 ||
            impact.time - live.time > MAX_CHARGE_IMPACT || faint.time - impact.time > MAX_CHARGE_IMPACT ||
            sources(live).none { it in sources(impact) }) return null
        // A later frame may show only part of the orange run. If its extent no longer
        // accounts for the old live edge, require a distinct departure on this appearance.
        val departure = rows(impact.time, impact.time + MAX_RECEIPT_TO_LOSS).mapNotNull { repeat ->
            val p = repeat.payload as? RepeatCryDepartureCandidateObserved ?: return@mapNotNull null
            if (p.side != loss.side || p.speciesId != loss.speciesId ||
                p.possibleAppearanceIds.singleOrNull() != entry.id.value ||
                changedActor(loss.side, loss.speciesId, impact.time, repeat.time)) return@mapNotNull null
            val cry = p.cryOccurrenceIds.mapNotNull(byId::get).singleOrNull {
                val sound = it.payload as? BattleCryLocalized ?: return@singleOrNull false
                it.time == repeat.time && sound.speciesId == loss.speciesId &&
                    qualifiedHandoffCry(it.sourceId.id, sound.speciesId, sound.referenceSha256,
                        sound.durationNanos, sound.correlation)
            } ?: return@mapNotNull null
            repeat.id.value to cry.id.value
        }.distinct().singleOrNull()
        if (damage.damageColumns > prior.liveColumns + 2 ||
            departure == null && prior.liveColumns - damage.damageColumns > 2) return null
        val counts = countedLoss(faint, loss, impact.time, requireCitedPair = true) ?: return null

        val shields = unblockedCharge(faint, row, move, phase, impact) ?: return null
        return decision(faint, row, impact, move.speciesName, move.moveName, "CHARGED", COUNTED_CHARGE,
            counts + shields + listOf(phase, banner, live, impact).map { it.id.value } +
                listOfNotNull(departure?.first, departure?.second), departure?.second)
    }

    /** A badge can return only after a replacement. In that case the native count proves
     * the loss, while a separately localized cry bounds receipt. A ranked cry candidate or
     * a switch alone cannot do that. Keep the count, release and cry clocks distinct. */
    private fun countedDeparture(faint: RealityArticle, row: RealityArticle, move: ChargedMoveEnergySpent,
                                 phase: RealityArticle?): LiveFinishingHitDecision? {
        val loss = faint.payload as ActivePokemonFaintedWitnessed
        val exchange = rows(row.time, minOf(faint.time, row.time + MAX_CHARGE_IMPACT)).toList()
        val cry = exchange.singleOrNull {
            val sound = it.payload as? BattleCryLocalized ?: return@singleOrNull false
            sound.speciesId == loss.speciesId && sound.correlation >= DepartureCryFaint.MIN_IMPACT_CORRELATION &&
                qualifiedHandoffCry(it.sourceId.id, sound.speciesId, sound.referenceSha256, sound.durationNanos, sound.correlation)
        } ?: return null
        val clip = sources(cry).mapNotNull(byId::get).singleOrNull {
            val audio = it.payload as? AudioCaptured ?: return@singleOrNull false
            audio.cueKind == "LOCALIZED_CRY" && cry.time - it.time in 0 until audio.durationNanos
        } ?: return null
        val replacement = rows(cry.time, faint.time).firstOrNull {
            val identity = it.payload as? ActivePokemonSpeciesWitnessed
            identity?.side == loss.side && identity.speciesId != loss.speciesId
        } ?: return null
        if (replacement.time <= cry.time || !replacement.confident || replacement.id.value !in sources(faint) ||
            (replacement.payload as ActivePokemonSpeciesWitnessed).speciesId == null ||
            (active(move.side, cry.time)?.payload as? ActivePokemonSpeciesWitnessed)?.speciesId == loss.speciesId) return null
        val counts = countedLoss(faint, loss, cry.time, requireCitedPair = true) ?: return null

        // The used-move cue and typed debit can share the same OCR input. Require a
        // second distinct capture, even if the incoming warning was never recorded.
        val banner = sources(row).mapNotNull(byId::get).singleOrNull { it.time == row.time && exactBanner(it, move) } ?: return null
        val cue = exchange.singleOrNull { it.payload == ChargeMoveUsedAnnounced && it.time == row.time &&
            banner.id.value in sources(it) } ?: return null
        val crop = linkedCrop(banner, "AnnouncementCrop") ?: return null
        val repeat = exchange.firstOrNull { it.time - row.time in 1..BANNER_REPEAT_WINDOW &&
            it.time < cry.time && exactBanner(it, move) } ?: return null
        val second = linkedCrop(repeat, "AnnouncementCrop") ?: return null
        if ((crop.payload as CropCaptured).artifact.sha256 == (second.payload as CropCaptured).artifact.sha256 ||
            crop.payload.overlayBounds != null || second.payload.overlayBounds != null) return null

        // A living bar during the banner is pre-impact support only if it agrees
        // with that same appearance before release. A new damage step needs its own cause.
        fun live(r: RealityArticle) = r.sourceId.id == "COMPLETE_${loss.side.name}_HP_BAR_FRAME_WITNESS" &&
            r.payload is CompleteHpBarObserved && survivalOf(r, loss)
        val before = rows(row.time - MAX_FAINT_DELAY, row.time - 1).lastOrNull(::live) ?: return null
        val prior = before.payload as CompleteHpBarObserved
        val start = prior.appearanceStartedAtNanos ?: return null
        val entry = active(loss.side, start) ?: return null
        if (entry.time != start || !entry.confident || entry.id.value !in sources(faint) || start > before.time ||
            changedActor(loss.side, loss.speciesId, start, cry.time)) return null
        val bars = exchange.filter { it.time < cry.time && live(it) }
        if (bars.isEmpty() || bars.any {
                val hp = it.payload as CompleteHpBarObserved
                hp.appearanceStartedAtNanos != start || hp.damageColumns != 0 ||
                    hp.sourceWidth != prior.sourceWidth || hp.sourceHeight != prior.sourceHeight ||
                    abs(hp.interiorColumns - prior.interiorColumns) > 1 ||
                    abs(hp.liveColumns - prior.liveColumns) > maxOf(2, prior.interiorColumns / 20)
            }) return null
        if (rows(row.time, replacement.time - 1).any {
                when (val p = it.payload) {
                    is ActiveHpBarDamageTickMeasured -> p.damagedSide == loss.side
                    is CompleteHpBarObserved -> p.side == loss.side && p.damageColumns > 0
                    is FastMoveUseObserved -> p.attackingSide == loss.side
                    is ActivePokemonSpeciesWitnessed -> it.sourceId.id == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS"
                    ChargeMoveUsedAnnounced -> it.id != cue.id
                    else -> false
                }
            }) return null
        val shields = unblockedCharge(faint, row, move, phase, cry) ?: return null
        val evidence = listOfNotNull(phase, banner, cue, crop, repeat, second, before, cry, clip, replacement) + bars
        return decision(faint, row, cry, move.speciesName, move.moveName, "CHARGED", CRY_AFTER_CHARGE,
            counts + shields + evidence.map { it.id.value }, cry.id.value)
    }

    private fun unblockedCharge(faint: RealityArticle, row: RealityArticle, move: ChargedMoveEnergySpent,
                                phase: RealityArticle?, impact: RealityArticle): List<String>? {
        val loss = faint.payload as ActivePokemonFaintedWitnessed
        // The team badge can be hidden until after the replacement. A subsequent equal count
        // is useful only before the next charge. Already spent shields cannot block a hit.
        val before = rows(0, row.time).lastOrNull { shieldCount(it, loss.side) != null } ?: return null
        val remaining = shieldCount(before, loss.side) ?: return null
        val check = if (remaining == 0) rows(row.time, faint.time) else
            rows(impact.time, impact.time + MAX_FAINT_DELAY)
        val after = check.firstOrNull { shieldCount(it, loss.side) != null } ?: return null
        if (remaining !in 0..2 || shieldCount(after, loss.side) != remaining ||
            before.confidence != null && !before.confident || after.confidence != null && !after.confident) return null
        if (rows(phase?.time ?: row.time, maxOf(faint.time, after.time)).any { other ->
            when (val p = other.payload) {
                is RawTestimony -> isBlockedText(p) || isConnectionInterruptionText(other.sourceId.id, p.data as? String) ||
                    (other.sourceId.id == "ANNOUNCEMENT_WITNESS" && bannerStart(p)?.let {
                        val (actor, name) = it.destructured
                        // The tail of a twice-confirmed banner can clip the leading glyphs.
                        // A second cue, another combatant or a different move still vetoes.
                        val clippedRepeat = impact.payload is BattleCryLocalized && other.time in row.time..impact.time &&
                            !actor.equals(loss.speciesName, true) && move.speciesName.endsWith(actor, true)
                        !name.equals(move.moveName, true) || !actor.equals(move.speciesName, true) && !clippedRepeat
                    } == true)
                is ChargedMoveEnergySpent -> other.id != row.id
                GetReadyWitnessed, AttackIncoming -> other.id != phase?.id
                MatchStarted, is MatchEnded, ObservationRestartedByUser, ObservationSessionStoppedByUser, ScreenIgnoredByUser -> true
                else -> shieldCount(other, loss.side)?.let { it != remaining } == true
            }
        }) return null
        return listOf(before.id.value, after.id.value)
    }

    /** A banner photographed during the final cry can name its charge after the independent faint.
     * Keep the banner's capture clock; the cry bounds the inferred landing. */
    private fun overlappingPlayerBanner(faint: RealityArticle, loss: ActivePokemonFaintedWitnessed): LiveFinishingHitDecision? {
        if (loss.side != ActivePokemonSide.OPPONENT || loss.basis != DepartureCryFaint.LAST) return null
        val proofs = sources(faint).mapNotNull(byId::get)
        val cry = proofs.singleOrNull { it.time == faint.time && it.payload is BattleCryLocalized &&
            it.payload.speciesId == loss.speciesId } ?: return null
        val roster = proofs.filter { it.payload is PlayerTeamSlotConfigured }
        if (roster.size != 3) return null
        val exchange = rows(cry.time - MAX_CHARGE_IMPACT, cry.time + MAX_COUNTER_DELAY).toList()
        val cues = exchange.filter { it.payload == ChargeMoveUsedAnnounced }
        val cue = cues.distinctBy { sources(it) }.singleOrNull() ?: return null
        val opening = sources(cue).mapNotNull(byId::get).singleOrNull { it.time == cue.time &&
            it.sourceId.id == "ANNOUNCEMENT_WITNESS" && it.payload is RawTestimony } ?: return null
        diagnostic?.candidate(faint.id.value, opening.id.value, "Checking banner crop, performer and repeated move evidence")
        fun rejected(condition: String): Nothing? {
            diagnostic?.candidate(faint.id.value, opening.id.value, condition)
            return null
        }
        val openingCrop = linkedCrop(opening, "AnnouncementCrop") ?: return rejected("Missing native announcement crop")
        val raw = opening.payload as RawTestimony
        val repaired = repeatedEquippedCharge(opening, exchange, roster, cry)
        val initial = (if (repaired != null) equippedBanner(raw) else bannerStart(raw)) ?: return null
        val cardOwner = com.example.overdex.battle.team.selectedNicknameOwner(initial.groupValues[1], roster)
        val exactCardMove = (cardOwner?.payload as? PlayerTeamSlotConfigured)?.chargedMoveNames
            ?.any { it.equals(initial.groupValues[2], true) } == true
        val earlierUse = if (!exactCardMove && cry.time - cue.time in (MAX_COUNTER_DELAY + 1)..MAX_CHARGE_IMPACT)
            corroboratingUse(initial, roster, cue) else null
        val exactOpening = roster.any { member -> (member.payload as PlayerTeamSlotConfigured).chargedMoveNames
            .any { it.equals(initial.groupValues[2], true) } }
        val cleanOpening = initial.value == opening.payload.data.toString().trim()
        // The announcement can precede impact. A confirmed last opponent, a
        // complete orange-only impact bar, and its subsequent departure cry
        // delimit the exchange even when there is only one clean banner image.
        val terminalBar = if (cue.time >= cry.time) null else rows(cue.time, cry.time).firstOrNull { row ->
            val bar = row.payload as? CompleteHpBarObserved
            bar?.side == loss.side && bar.complete && DepartureCryFaint.orange(bar) && row.confident &&
                row.sourceId.id == "COMPLETE_${loss.side.name}_HP_BAR_FRAME_WITNESS"
        }
        if (terminalBar != null && rows(terminalBar.time, cry.time).any { survivalOf(it, loss) }) return null
        val impact = terminalBar?.takeIf { exactOpening && cleanOpening }
        val repeatNeeded = repaired == null && ((abs(cue.time - cry.time) > MAX_COUNTER_DELAY && earlierUse == null && !exactCardMove && impact == null) ||
            (!cleanOpening && !exactOpening))
        val openingMove = initial.groupValues[2]
        val hasFullDoubledEnding = cleanOpening && exactOpening && openingMove.endsWith("ll", ignoreCase = true)
        fun corroboratesFullBanner(read: MatchResult): Boolean {
            val (performer, label) = read.destructured
            val owner = key(initial.groupValues[1])
            return hasFullDoubledEnding &&
                openingMove.dropLast(1).equals(label, ignoreCase = true) &&
                (matchesBadge(owner, key(performer)) || matchesBadge(key(performer), owner))
        }
        val line = if (repeatNeeded) {
            val reads = exchange.filter { it.time > cue.time && (it.time - cue.time <= BANNER_REPEAT_WINDOW ||
                    cue.time < cry.time && (it.time > cry.time || hasFullDoubledEnding)) && it.sourceId.id == "ANNOUNCEMENT_WITNESS" &&
                it.payload is RawTestimony && bannerStart(it.payload) != null &&
                linkedCrop(it, "AnnouncementCrop") != null }
            val fields = reads.associateWith { bannerStart(it.payload as RawTestimony)!! }
            if (fields.values.map { key(it.value) }.distinct().size == 1) reads.first()
            else {
                // An independent frame can corroborate a complete name with a merged final stroke.
                // Every intervening reading still has to fit the same performer and move.
                val (alias, openingLabel) = initial.destructured
                val equipped = roster.flatMap { (it.payload as PlayerTeamSlotConfigured).chargedMoveNames }
                val move = equipped.singleOrNull { LegalChargedMoveTextResolver.matchesConfiguredBanner(openingLabel, it) }
                    ?: return rejected("Opening does not identify one equipped move")
                // The first frame can lose a doubled final letter. Require a complete
                // independent read before the cry and validate the other repeats too.
                val restoredOpening = !exactOpening && move.endsWith("ll", true) &&
                    move.dropLast(1).equals(openingLabel, true)
                if (!cleanOpening || (!exactOpening && !restoredOpening) || fields.values.any { reading ->
                        val (performer, label) = reading.destructured
                        !(matchesBadge(key(alias), key(performer)) || matchesBadge(key(performer), key(alias))) ||
                            equipped.filter { LegalChargedMoveTextResolver.matchesConfiguredBanner(label, it) }
                                .singleOrNull()?.equals(move, true) != true
                    }) return rejected("Conflicting repeated announcement or incomplete spelling")
                if (restoredOpening) fields.entries.firstOrNull { (row, reading) ->
                    row.time <= cry.time && linkedCrop(row, "AnnouncementCrop")?.id != openingCrop.id &&
                        reading.groupValues[2].equals(move, true) && reading.value == (row.payload as RawTestimony).data.toString().trim()
                }?.key ?: return rejected("Clipped opening lacks independent complete banner before cry")
                else (fields.entries.firstOrNull { key(it.value.value) == key(initial.value) }
                    ?: fields.entries.firstOrNull { corroboratesFullBanner(it.value) })?.key ?: return rejected("No independent repeat confirms the opening")
            }
        } else opening
        val banner = (if (repaired != null) initial else bannerStart(line.payload as RawTestimony)) ?: return null
        val crop = linkedCrop(line, "AnnouncementCrop") ?: return null
        val clippedRepeat = repeatNeeded && corroboratesFullBanner(banner) && crop.id != openingCrop.id
        val alias = banner.groupValues[1]
        val stem = repaired?.move ?: if (clippedRepeat) openingMove else banner.groupValues[2]
        val (configuration, name) = ((repaired?.configuration ?: cardOwner)?.let(::listOf) ?: roster).flatMap { member ->
            (member.payload as PlayerTeamSlotConfigured).chargedMoveNames.filter {
                (repaired != null && repaired.move == it) || LegalChargedMoveTextResolver.matchesConfiguredBanner(stem, it)
            }.map { member to it }
        }.singleOrNull() ?: return rejected("No unique equipped move and owner")
        if (clippedRepeat && roster.flatMap { (it.payload as PlayerTeamSlotConfigured).chargedMoveNames }
                .singleOrNull { LegalChargedMoveTextResolver.matchesConfiguredBanner(banner.groupValues[2], it) }
                ?.equals(name, true) != true) return rejected("Clipped repeat matches more than one equipped move")
        val actor = configuration.payload as PlayerTeamSlotConfigured
        val from = minOf(line.time, cry.time) - BANNER_BADGE_WINDOW
        val openingAlias = key(initial.groupValues[1])
        val repeatedAlias = key(alias)
        val aliasVaries = openingAlias != repeatedAlias
        val prep = if (repeatNeeded) {
            if (!stem.equals(name, true) ||
                (aliasVaries && !(matchesBadge(openingAlias, repeatedAlias) || matchesBadge(repeatedAlias, openingAlias))) ||
                !LegalChargedMoveTextResolver.matchesConfiguredBanner(initial.groupValues[2], name)) return null
            rows(cue.time - BANNER_BADGE_WINDOW, cue.time).lastOrNull { it.payload == GetReadyWitnessed }
        } else null
        // A native badge just before the clipped banner and a second, complete read
        // from another frame can establish the charged exchange even if Get Ready was missed.
        val recentBadgeRequired = repeatNeeded && prep == null
        val badgeFrom = prep?.let { it.time - 2 * BANNER_BADGE_WINDOW } ?: if (recentBadgeRequired) cue.time - MAX_CHARGE_IMPACT else from
        val badgeNames = setOfNotNull(openingAlias, repeatedAlias, earlierUse?.badgeName)
        val badgeUntil = if (recentBadgeRequired) minOf(cue.time, line.time, cry.time) else minOf(line.time, cry.time)
        // The badge may be hidden or partially legible during the QTE. An identified,
        // uninterrupted lead with its own entrance cry can carry the last exact
        // badge across this single charge, even when Get Ready OCR missed it.
        val entryProof = if (recentBadgeRequired && aliasVaries && exactOpening && stem.equals(name, true)) {
            uninterruptedLead(configuration, roster, alias, cue, cry)?.takeIf { proof ->
                proof.any { byId[it]?.payload is BattleCryLocalized }
            }
        } else null
        val badgeEvidence = rows(if (entryProof != null) from else badgeFrom, badgeUntil).mapNotNull { reading ->
            if (reading.sourceId.id != "PLAYER_SPECIES_OVERLAY_PIPELINE_OCR_RAW" ||
                key((reading.payload as RawTestimony).data.toString()) !in badgeNames) return@mapNotNull null
            linkedCrop(reading, "PlayerActiveSpeciesTextCrop")?.let { reading to it }
        }.lastOrNull()
        // A decorative glyph may blink out. The native badge or independently identified
        // uninterrupted lead must own the complete move repeated on both frames.
        if (aliasVaries && ((badgeEvidence == null && entryProof == null) || !initial.groupValues[2].equals(name, true) ||
                roster.any { member ->
                    val p = member.payload as PlayerTeamSlotConfigured
                    member.id != configuration.id && listOfNotNull(p.speciesName, p.ownedPokemon?.nickname)
                        .any { key(it) in badgeNames }
                })) return null
        val leadEvidence = entryProof ?: if (badgeEvidence == null && !exactCardMove && stem.equals(name, ignoreCase = true))
            uninterruptedLead(configuration, roster, alias, cue, cry) else null
        // A repeated terminated reading may lose the last doubled glyph on both frames.
        // Require separate native crops, a recent player badge, and an independently named
        // charge unique to this card before using that configuration to repair the word.
        val clippedProof = if (!exactOpening && !aliasVaries && !repeatNeeded &&
            abs(cue.time - cry.time) <= MAX_COUNTER_DELAY && stem.equals(initial.groupValues[2], true))
            confirmRepeatedClippedUse(opening, cue, cry, configuration, roster, repeatedAlias, stem) else null
        val corroboratedAlias = repaired != null || earlierUse?.confirmedClippedUse == true || clippedProof != null
        if (!exactCardMove && badgeEvidence == null && leadEvidence == null && !corroboratedAlias) return rejected("Performer lacks independent confirmation")
        val actorAt = badgeEvidence?.first?.time ?: cue.time
        val corroboration = mutableListOf(opening.id.value, openingCrop.id.value, configuration.id.value)
        impact?.let { corroboration += it.id.value }
        repaired?.let { corroboration += it.sources }
        clippedProof?.let(corroboration::addAll)
        leadEvidence?.let(corroboration::addAll)
        badgeEvidence?.let { (badge, crop) -> corroboration += listOf(badge.id.value, crop.id.value) }
        // A banner can precede reception. Only a qualified terminal bar or the
        // departure cry bounds the landing; a living sliver before it is earlier HP.
        if (cue.time < cry.time) {
            if (rows(cue.time, maxOf(line.time, cry.time)).any {
                    it.payload == GetReadyWitnessed || it.payload == AttackIncoming || it.payload is FastMoveUseObserved
                }) return null
        }
        fun announcedSpendFor(frame: RealityArticle) = byTime[frame.time].orEmpty().any { row ->
            val spent = row.payload as? ChargedMoveEnergySpent
            spent != null && spent.side == loss.side.other && spent.speciesName.equals(actor.speciesName, true) &&
                spent.moveName.equals(name, true) && row.sourceId.id == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" &&
                frame.id.value in sources(row)
        }
        if (earlierUse != null || repeatNeeded) {
            earlierUse?.let { corroboration += it.references }
            prep?.let { corroboration += it.id.value }
            // An exact native read establishes the alias. Later native reads must remain compatible.
            val badges = rows(actorAt, line.time).mapNotNull { row ->
                if (row.sourceId.id != "PLAYER_SPECIES_OVERLAY_PIPELINE_OCR_RAW") return@mapNotNull null
                linkedCrop(row, "PlayerActiveSpeciesTextCrop")?.let { row to it }
            }.toList()
            val latest = badges.lastOrNull()
            if (latest == null && leadEvidence == null && !exactCardMove && !corroboratedAlias) return rejected("Performer lacks independent confirmation")
            if (latest != null && prep != null && latest.first.time < prep.time - BANNER_BADGE_WINDOW) {
                // A later complete banner can have its own identified energy spend while
                // the native badge is hidden. Keep the switch, shield and survival checks.
                if (line == opening || crop.id == openingCrop.id || line.time > cry.time ||
                    !banner.groupValues[2].equals(name, true) || !announcedSpendFor(line)) return null
            }
            if (badges.any { (row, _) ->
                    val read = key((row.payload as RawTestimony).data.toString())
                    badgeNames.none { matchesBadge(it, read) }
                }) return null
            latest?.let { corroboration += listOf(it.first.id.value, it.second.id.value) }
        }
        val end = maxOf(line.time, cry.time)
        if (roster.any { it.id != configuration.id &&
                key((it.payload as PlayerTeamSlotConfigured).speciesName) == key(alias) }) return null
        if (faints.any { it.time <= end && (it.payload as ActivePokemonFaintedWitnessed).let { lost ->
                lost.side == loss.side.other && lost.speciesId == actor.speciesId } }) return null
        val target = active(loss.side, cry.time) ?: return null
        if ((target.payload as ActivePokemonSpeciesWitnessed).speciesId != loss.speciesId ||
            actor.speciesId == loss.speciesId || alias.equals(loss.speciesName, true) ||
            changedActor(loss.side.other, actor.speciesId, actorAt, end) ||
            changedActor(loss.side, loss.speciesId, actorAt, end)) return null
        val knownPlayer = active(loss.side.other, end)?.payload as? ActivePokemonSpeciesWitnessed
        if (knownPlayer != null && knownPlayer.speciesId != actor.speciesId) return null
        val hp = rows(from, cry.time).lastOrNull { survivalOf(it, loss) && it.payload is ActiveHpBarMeasured &&
            it.payload.filledFraction < 1f } ?: return null
        val interval = rows(minOf(hp.time, actorAt), cry.time + MAX_COUNTER_DELAY).toList()
        if (interval.any { it.payload is SpeciesCheckMeasured || it.payload == AttackIncoming ||
                (it.payload is RawTestimony && it.sourceId.id == "ANNOUNCEMENT_WITNESS" &&
                    isBlockedText(it.payload)) }) return null
        val counts = rows(0, cry.time + MAX_COUNTER_DELAY).mapNotNull { row -> shieldCount(row, loss.side)?.let { row.time to it } }
            .toList()
        if (counts.zipWithNext().any { (a, b) -> b.first >= interval.first().time && b.second < a.second }) return null
        val basis = when {
            repaired != null -> REPEATED_EQUIPPED_BANNER
            leadEvidence != null -> LEAD_BANNER
            else -> OVERLAPPING_BANNER
        }
        diagnostic?.candidate(faint.id.value, opening.id.value, "Charge and recipient departure supported")
        // An independently repeated full announcement corroborates the original performance.
        // Its energy testimony cites the opening frame, even if the repeat precedes the cry.
        val spentOnOpening = cleanOpening && exactOpening && announcedSpendFor(opening)
        val moveSource = if (clippedRepeat || spentOnOpening || line.time > cry.time && opening.time < cry.time) opening else line
        val link = FinishingHitCredited(faint.id.value, loss.side.other, actor.speciesName, loss.side,
            target.payload.speciesName, name, "CHARGED", moveSource.id.value, basis, moveSource.time, cry.time, cry.id.value)
        return LiveFinishingHitDecision(link, (sources(faint) + corroboration + cues.map { it.id.value } + listOf(faint.id.value, line.id.value,
            crop.id.value,
            hp.id.value, target.id.value)).distinct(), cry)
    }

    private data class EquippedCharge(val configuration: RealityArticle, val move: String, val sources: List<String>)

    private fun equippedBanner(raw: RawTestimony) = EQUIPPED_USE.matchEntire(raw.data.toString().trim())

    /** Name a damaged banner only inside this performance and active appearance. */
    private fun repeatedEquippedCharge(opening: RealityArticle, exchange: List<RealityArticle>,
        roster: List<RealityArticle>, cry: RealityArticle): EquippedCharge? {
        if (opening.time > cry.time) return null
        val text = equippedBanner(opening.payload as RawTestimony) ?: return null
        val performer = key(text.groupValues[1])
        val player = active(ActivePokemonSide.PLAYER, opening.time) ?: return null
        val identity = player.payload as ActivePokemonSpeciesWitnessed
        val configuration = roster.singleOrNull { (it.payload as PlayerTeamSlotConfigured).speciesId == identity.speciesId }
            ?: return null
        if (configuration.time >= opening.time) return null
        val card = configuration.payload as PlayerTeamSlotConfigured
        val name = LegalChargedMoveTextResolver.equippedGlyphCandidate(text.groupValues[2], card.chargedMoveNames) ?: return null
        if (text.groupValues[2].trimEnd('!').equals(name, true)) return null
        val reads = exchange.filter { it.sourceId.id == "ANNOUNCEMENT_WITNESS" && it.time >= opening.time &&
            (it.payload as? RawTestimony)?.let(::equippedBanner) != null }
        val refs = mutableListOf(player.id.value)
        var repeatedBeforeCry = false
        for (row in reads) {
            val read = equippedBanner(row.payload as RawTestimony) ?: return null
            // Full spellings use the existing exact-banner route and its source clock.
            if (key(read.groupValues[1]) != performer ||
                (row.time <= cry.time && read.groupValues[2].trimEnd('!').equals(name, true)) ||
                LegalChargedMoveTextResolver.equippedGlyphCandidate(read.groupValues[2], card.chargedMoveNames) != name) return null
            val frame = linkedCrop(row, "AnnouncementCrop") ?: return null
            if (row.time in (opening.time + 1)..cry.time && frame.id.value !in refs) repeatedBeforeCry = true
            refs += listOf(row.id.value, frame.id.value)
        }
        if (!repeatedBeforeCry) return null
        val knownOwner = com.example.overdex.battle.team.selectedNicknameOwner(text.groupValues[1], roster)
        if (knownOwner != null && knownOwner != configuration) return null
        if (knownOwner == null && !card.speciesName.equals(text.groupValues[1], true)) {
            // An earlier named move ties this native banner nickname to a sided,
            // independently identified player. It contributes ownership only.
            val prior = rows(configuration.time, opening.time - 1).filter {
                val spent = it.payload as? ChargedMoveEnergySpent
                spent?.side == ActivePokemonSide.PLAYER && spent.speciesName.equals(card.speciesName, true) &&
                    it.sourceId.id == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER"
            }.lastOrNull { spend -> sources(spend).mapNotNull(byId::get).any { source ->
                val read = (source.payload as? RawTestimony)?.let(::equippedBanner)
                source.sourceId.id == "ANNOUNCEMENT_WITNESS" && source.time == spend.time && read != null &&
                    key(read.groupValues[1]) == performer && read.groupValues[2].trimEnd('!').equals(
                        (spend.payload as ChargedMoveEnergySpent).moveName, true) && linkedCrop(source, "AnnouncementCrop") != null
            } } ?: return null
            if (changedActor(ActivePokemonSide.PLAYER, card.speciesId, prior.time, cry.time) ||
                rows(prior.time, cry.time).any { row -> when (val p = row.payload) {
                    is ActivePokemonFaintedWitnessed -> p.side == ActivePokemonSide.PLAYER
                    is SpeciesCheckMeasured -> p.side == ActivePokemonSide.PLAYER
                    is PlayerTeamSlotConfigured, ScreenIgnoredByUser, ObservationRestartedByUser, ObservationSessionStoppedByUser -> true
                    else -> false
                } }) return null
            refs += prior.id.value
            refs += sources(prior)
        }
        return EquippedCharge(configuration, name, refs)
    }

    private fun confirmRepeatedClippedUse(opening: RealityArticle, cue: RealityArticle, cry: RealityArticle,
        member: RealityArticle, roster: List<RealityArticle>, alias: String, stem: String): List<String>? {
        val card = member.payload as PlayerTeamSlotConfigured
        val rows = rows(cue.time - BANNER_BADGE_WINDOW, cry.time + MAX_COUNTER_DELAY).toList()
        val repeat = rows.firstOrNull { row ->
            val text = (row.payload as? RawTestimony)?.let(::bannerStart)
            row.sourceId.id == "ANNOUNCEMENT_WITNESS" && row.time != opening.time &&
                abs(row.time - opening.time) <= BANNER_REPEAT_WINDOW && text != null &&
                key(text.groupValues[1]) == alias && text.groupValues[2].equals(stem, true) &&
                linkedCrop(row, "AnnouncementCrop") != null
        } ?: return null
        val badge = rows.lastOrNull { it.time <= cry.time && it.sourceId.id == "PLAYER_SPECIES_OVERLAY_PIPELINE_OCR_RAW" &&
            linkedCrop(it, "PlayerActiveSpeciesTextCrop") != null } ?: return null
        if (!matchesBadge(alias, key((badge.payload as RawTestimony).data.toString()))) return null
        val stop = maxOf(opening.time, repeat.time, cry.time)
        if (member.time >= cue.time - BANNER_BADGE_WINDOW) return null
        val earlier = byTime.subMap(member.time, true, cue.time - BANNER_BADGE_WINDOW, false)
            .descendingMap().values.asSequence().flatten()
            .firstOrNull { row ->
                if (row.sourceId.id != "ANNOUNCEMENT_WITNESS" || row.payload !is RawTestimony) return@firstOrNull false
                val (owner, move) = (bannerStart(row.payload) ?: return@firstOrNull false).destructured
                key(owner) == alias && !LegalChargedMoveTextResolver.matchesConfiguredBanner(stem, move) &&
                    roster.singleOrNull { record ->
                    (record.payload as PlayerTeamSlotConfigured).chargedMoveNames.any { it.equals(move, true) }
                } == member && linkedCrop(row, "AnnouncementCrop") != null
            } ?: return null
        if (changedActor(ActivePokemonSide.PLAYER, card.speciesId, earlier.time, stop) ||
            this.rows(earlier.time, stop).any { row ->
                val p = row.payload
                p is SpeciesCheckMeasured && p.side == ActivePokemonSide.PLAYER && p.reason == "SWITCH" ||
                    p is ActivePokemonFaintedWitnessed && p.side == ActivePokemonSide.PLAYER ||
                    p is PlayerTeamSlotConfigured || p == ScreenIgnoredByUser || p == ObservationRestartedByUser ||
                    p == ObservationSessionStoppedByUser
            }) return null
        return listOf(repeat, badge, earlier).flatMap { row ->
            listOf(row.id.value) + sources(row).filter { byId[it]?.payload is CropCaptured }
        }
    }

    /** Tie an opening nickname to the selected lead, then carry that appearance up to this use. */
    private fun uninterruptedLead(configuration: RealityArticle, roster: List<RealityArticle>, alias: String,
                                  cue: RealityArticle, cry: RealityArticle): List<String>? {
        val lead = configuration.payload as PlayerTeamSlotConfigured
        if (lead.slot != 1 || configuration.time >= cue.time) return null
        fun sameAlias(text: String) = matchesBadge(key(text), key(alias)) || matchesBadge(key(alias), key(text))
        val before = rows(configuration.time, cue.time)
        val entry = before.firstOrNull { row ->
            row.sourceId.id == "ANNOUNCEMENT_WITNESS" && DepartureCryFaint.entryName(row.payload)?.let(::sameAlias) == true &&
                linkedCrop(row, "AnnouncementCrop") != null
        } ?: return null
        val through = maxOf(cue.time, cry.time)
        if (changedActor(ActivePokemonSide.PLAYER, lead.speciesId, entry.time, through)) return null
        if (rows(entry.time, through).any { row ->
            when (val p = row.payload) {
                is SpeciesCheckMeasured -> p.side == ActivePokemonSide.PLAYER && p.reason == "SWITCH"
                is ActivePokemonFaintedWitnessed -> p.side == ActivePokemonSide.PLAYER
                is PlayerTeamSlotConfigured -> row.time > entry.time
                ObservationRestartedByUser, ScreenIgnoredByUser, ObservationSessionStoppedByUser -> true
                is RawTestimony -> {
                    val next = DepartureCryFaint.entryName(p)
                    next != null && row.id != entry.id && !sameAlias(next) &&
                        identities.getValue(ActivePokemonSide.OPPONENT).subMap(row.time - MAX_CHARGE_IMPACT, true,
                            row.time + MAX_CHARGE_IMPACT, true).values.flatten().none {
                                (it.payload as ActivePokemonSpeciesWitnessed).speciesName.equals(next, true)
                            }
                }
                else -> false
            }
        }) return null
        val ownCry = rows(entry.time - MAX_CHARGE_IMPACT, entry.time + MAX_CHARGE_IMPACT).firstOrNull { row ->
            val p = row.payload as? BattleCryLocalized
            p?.speciesId == lead.speciesId && p.durationNanos > 0 && p.referenceSha256.isNotBlank() &&
                p.correlation in com.example.overdex.battle.audio.CryWaveformAcceptance.MIN_CORRELATION..1f &&
                row.sourceId.id == "LOCALIZED_BATTLE_CRY_WITNESS" &&
                identities.getValue(ActivePokemonSide.OPPONENT).values.flatten().none {
                    (it.payload as ActivePokemonSpeciesWitnessed).speciesId == lead.speciesId
                }
        }
        val proof = if (ownCry != null) listOf(ownCry.id.value) else {
            // An earlier, separate player QTE and its named move can confirm the opening
            // nickname even where this recording missed the lead's cry.
            if (cue.time - MAX_CHARGE_IMPACT < entry.time) return null
            val earlierRows = rows(entry.time, cue.time - MAX_CHARGE_IMPACT).toList()
            // A banner may be read across several frames. Use its announcement occurrence
            // for phase timing so its later OCR reads cannot obscure the preceding QTE.
            val announcedAt = earlierRows.filter { it.payload == ChargeMoveUsedAnnounced }.mapTo(hashSetOf()) { it.time }
            val previous = earlierRows.lastOrNull { row ->
                if (row.time !in announcedAt) return@lastOrNull false
                val named = (row.payload as? RawTestimony)?.let(::bannerStart) ?: return@lastOrNull false
                val (user, move) = named.destructured
                row.sourceId.id == "ANNOUNCEMENT_WITNESS" && sameAlias(user) &&
                    roster.singleOrNull { member -> (member.payload as PlayerTeamSlotConfigured).chargedMoveNames.any {
                        it.equals(move, true)
                    } } == configuration && linkedCrop(row, "AnnouncementCrop") != null
            } ?: return null
            val phase = rows(previous.time - MAX_FAINT_DELAY, previous.time).lastOrNull {
                it.payload == GetReadyWitnessed || it.payload == AttackIncoming || it.payload == ChargeMoveUsedAnnounced &&
                    it.time < previous.time
            }?.takeIf { it.payload == GetReadyWitnessed } ?: return null
            listOf(previous.id.value, linkedCrop(previous, "AnnouncementCrop")!!.id.value, phase.id.value)
        }
        return listOf(entry.id.value, linkedCrop(entry, "AnnouncementCrop")!!.id.value) + proof
    }

    private fun key(text: String) = text.filterNot(Char::isWhitespace).lowercase()
    private fun bannerStart(raw: RawTestimony) = BANNER.find(raw.data.toString().trim())

    // Only an earlier, separately announced use may corroborate ownership without its final !.
    // The caller checks the entire move field against a unique equipped move.
    private fun ownershipBanner(raw: RawTestimony) = bannerStart(raw) ?: UNPUNCTUATED_USE.matchEntire(raw.data.toString().trim())

    private data class PriorBanner(val badgeName: String, val references: List<String>, val confirmedClippedUse: Boolean)

    /** A separate charge can corroborate a nickname when both moves uniquely identify the same team member.
     * Its source is ownership evidence only. The current banner remains the credited attack. */
    private fun corroboratingUse(current: MatchResult, roster: List<RealityArticle>, cue: RealityArticle): PriorBanner? {
        fun owner(move: String) = roster.singleOrNull { member ->
            (member.payload as PlayerTeamSlotConfigured).chargedMoveNames.any { it.equals(move, true) }
        }
        val (alias, move) = current.destructured
        val candidates = roster.flatMap { card ->
            (card.payload as PlayerTeamSlotConfigured).chargedMoveNames.filter {
                it.equals(move, true) || (it.endsWith("ll", true) && it.equals(move + "l", true))
            }.map { card to it }
        }
        val (member, moveName) = candidates.singleOrNull() ?: return null
        val clipped = !moveName.equals(move, true)
        val currentKey = key(alias)
        val previous = byTime.headMap(cue.time - MAX_CHARGE_IMPACT, true).descendingMap().values
            .asSequence().flatten().firstOrNull { it.payload == ChargeMoveUsedAnnounced } ?: return null
        val read = sources(previous).mapNotNull(byId::get).singleOrNull { it.time == previous.time &&
            it.sourceId.id == "ANNOUNCEMENT_WITNESS" && it.payload is RawTestimony } ?: return null
        val crop = linkedCrop(read, "AnnouncementCrop") ?: return null
        val (oldAlias, otherMove) = (ownershipBanner(read.payload as RawTestimony) ?: return null).destructured
        if (owner(otherMove) != member) return null
        val sameMove = otherMove.equals(moveName, true)
        if (sameMove && !clipped) return null
        val badgeName = key(oldAlias)
        if (!matchesBadge(currentKey, badgeName)) return null
        val references = mutableListOf(previous.id.value, read.id.value, crop.id.value)
        if (clipped) {
            // A single missing doubled L needs the very same performer on a
            // separate, fully named player charge. Require a new performance cue.
            if (currentKey != badgeName || changedActor(ActivePokemonSide.PLAYER,
                    (member.payload as PlayerTeamSlotConfigured).speciesId, previous.time, cue.time)) return null
            if (rows(previous.time, cue.time).any { row ->
                    when (val p = row.payload) {
                        is SpeciesCheckMeasured -> p.side == ActivePokemonSide.PLAYER && p.reason == "SWITCH"
                        is ActivePokemonFaintedWitnessed -> p.side == ActivePokemonSide.PLAYER
                        ObservationRestartedByUser, ScreenIgnoredByUser, ObservationSessionStoppedByUser -> true
                        else -> false
                    }
                }) return null
            if (sameMove) {
                // The prior exact banner identifies the performer. A second frame of the
                // new announcement identifies a separate performance even if Get Ready was missed.
                val seen = rows(cue.time + 1, cue.time + BANNER_REPEAT_WINDOW).mapNotNull { row ->
                    if (row.sourceId.id != "ANNOUNCEMENT_WITNESS") return@mapNotNull null
                    val text = (row.payload as? RawTestimony)?.let(::bannerStart) ?: return@mapNotNull null
                    val frame = linkedCrop(row, "AnnouncementCrop") ?: return@mapNotNull null
                    Triple(row, text, frame)
                }.toList()
                val openingFrames = sources(cue).mapNotNull(byId::get).mapNotNull { linkedCrop(it, "AnnouncementCrop")?.id }
                if (seen.any { (_, text, _) ->
                        val performer = key(text.groupValues[1])
                        !(matchesBadge(currentKey, performer) || matchesBadge(performer, currentKey)) ||
                            !LegalChargedMoveTextResolver.matchesConfiguredBanner(text.groupValues[2], moveName)
                    }) return null
                val repeat = seen.firstOrNull { (_, text, frame) ->
                    key(text.groupValues[1]) == currentKey && text.groupValues[2].equals(move, true) && frame.id !in openingFrames
                }?.first ?: return null
                references += listOf(repeat.id.value, linkedCrop(repeat, "AnnouncementCrop")!!.id.value)
            }
            for (charge in if (sameMove) listOf(previous) else listOf(previous, cue)) {
                val preparation = rows(charge.time - MAX_FAINT_DELAY, charge.time - 1).lastOrNull {
                    it.payload == GetReadyWitnessed || it.payload == AttackIncoming || it.payload == ChargeMoveUsedAnnounced
                }?.takeIf { it.payload == GetReadyWitnessed } ?: return null
                references += preparation.id.value
            }
        }
        return PriorBanner(badgeName, references, clipped)
    }

    private fun matchesBadge(alias: String, read: String): Boolean = alias == read ||
        alias.indices.any { i -> !alias[i].isLetterOrDigit() && alias.removeRange(i, i + 1) == read }

    private fun isBlockedText(p: RawTestimony) = p.data.toString().trim().trimEnd('!', '.').equals("Blocked", true)

    private fun linkedCrop(row: RealityArticle, name: String): RealityArticle? =
        sources(row).mapNotNull(byId::get).singleOrNull { it.time == row.time &&
            (it.payload as? CropCaptured)?.cropProvenance?.cropName == name }

    private fun terminalCry(faint: RealityArticle): RealityArticle? {
        val loss = faint.payload as ActivePokemonFaintedWitnessed
        if (!DepartureCryFaint.isBasis(loss.basis)) return null
        return sources(faint).mapNotNull(byId::get).singleOrNull {
            it.time == faint.time && it.sourceId.id == "LOCALIZED_BATTLE_CRY_WITNESS" &&
                (it.payload as? BattleCryLocalized)?.speciesId == loss.speciesId
        }
    }
    private fun crySource(faint: RealityArticle) = terminalCry(faint)?.id?.value
    private fun cryImpact(faint: RealityArticle): RealityArticle? {
        if (!DepartureCryFaint.isBasis((faint.payload as ActivePokemonFaintedWitnessed).basis)) return null
        return sources(faint).mapNotNull(byId::get).singleOrNull { it.payload is CompleteHpBarObserved && DepartureCryFaint.orange(it.payload) }
    }

    private fun shieldCount(row: RealityArticle, side: ActivePokemonSide): Int? {
        if (row.sourceId.id != "${side.name}_SHIELDS_WITNESS") return null
        return when (val p = row.payload) {
            is PlayerShieldCountMeasured -> p.visibleCount.takeIf { side == ActivePokemonSide.PLAYER && p.maximumCount == 2 }
            is OpponentBattleResourceCountMeasured -> p.visibleCount.takeIf { side == ActivePokemonSide.OPPONENT &&
                p.resource == OpponentBattleResource.SHIELDS && p.maximumCount == 2 }
            else -> null
        }
    }

    private fun decision(faint: RealityArticle, move: RealityArticle, landed: RealityArticle, owner: String,
                         name: String, kind: String, basis: String, evidence: List<String>,
                         cryId: String? = null): LiveFinishingHitDecision? {
        val loss = faint.payload as ActivePokemonFaintedWitnessed
        val attacker = active(loss.side.other, landed.time) ?: return null
        val target = active(loss.side, landed.time) ?: return null
        val targetIdentity = target.payload as ActivePokemonSpeciesWitnessed
        val attackerIdentity = attacker.payload as ActivePokemonSpeciesWitnessed
        if (attackerIdentity.speciesId == null || !attackerIdentity.speciesName.equals(owner, true) ||
            targetIdentity.speciesId != loss.speciesId || !targetIdentity.speciesName.equals(loss.speciesName, true)) return null
        val originalTarget = sources(faint).mapNotNull(byId::get).filter { source ->
            val identity = source.payload as? ActivePokemonSpeciesWitnessed
            identity?.side == loss.side && identity.speciesId == loss.speciesId && source.time <= landed.time
        }.maxByOrNull { it.time } ?: return null
        if (changedActor(loss.side, targetIdentity.speciesId, originalTarget.time, landed.time) ||
            changedActor(loss.side.other, attackerIdentity.speciesId, minOf(move.time, landed.time), maxOf(move.time, landed.time)) ||
            changedActor(loss.side, targetIdentity.speciesId, minOf(move.time, landed.time), maxOf(move.time, landed.time))) return null

        val payload = FinishingHitCredited(faint.id.value, loss.side.other, owner, loss.side, targetIdentity.speciesName,
            name, kind, move.id.value, basis, move.time, landed.time, cryId)
        return LiveFinishingHitDecision(payload, (listOf(faint.id.value, move.id.value, attacker.id.value, target.id.value) +
            evidence + sources(faint)).distinct(), landed)
    }

    private fun changedActor(side: ActivePokemonSide, speciesId: Int?, from: Long, until: Long): Boolean =
        identities.getValue(side).subMap(from, true, until, true).values.any { frame ->
            frame.any { (it.payload as ActivePokemonSpeciesWitnessed).speciesId != speciesId }
        }

    private fun competingEvent(credit: LiveFinishingHitDecision, faint: RealityArticle): Boolean {
        val link = credit.payload
        val from = when (link.basis) {
            CRY_EFFECT -> link.landingAtNanos - CRY_COMPETITION
            in BANNER_BASES -> minOf(link.landingAtNanos, link.moveSourceAtNanos) - MAX_PENDING_FAST
            TERMINAL_CHARGE, PHASE_CHARGE, COUNTED_CHARGE, CRY_AFTER_CHARGE -> link.moveSourceAtNanos - MAX_PENDING_FAST
            DepartureCryFaint.IMPACT -> if (link.moveKind == "CHARGED") link.moveSourceAtNanos - MAX_PENDING_FAST else link.moveSourceAtNanos
            else -> minOf(link.moveSourceAtNanos, link.landingAtNanos)
        }
        val replacement = identities.getValue(link.damagedSide).tailMap(link.landingAtNanos, false)
            .values.asSequence().flatten().firstOrNull { row ->
                !(row.payload as ActivePokemonSpeciesWitnessed).speciesName.equals(link.recipientSpeciesName, true)
            }
        val through = if (link.basis in BANNER_BASES) maxOf(faint.time, link.moveSourceAtNanos) else faint.time
        val end = minOf(through, replacement?.time?.minus(1) ?: Long.MAX_VALUE)
        if (from > end) return true
        return rows(from, end).any { row ->
            if (row.id.value == link.moveArticleId ||
                row.payload is FastMoveSoundMeasured && row.id.value in credit.evidenceReferences ||
                (row.payload is FastMoveUseObserved && row.id.value in credit.evidenceReferences &&
                    link.basis == CRY_EFFECT)) return@any false
            when (val p = row.payload) {
                is FastMoveUseObserved -> p.attackingSide == link.attackingSide &&
                    !(link.moveKind == "CHARGED" && row.time < link.moveSourceAtNanos &&
                        rows(row.time, link.moveSourceAtNanos).any { survivalOf(it, faint.payload as ActivePokemonFaintedWitnessed) })
                is ChargedMoveEnergySpent -> p.side == link.attackingSide && row.time >= from &&
                    !(link.moveKind == "CHARGED" && row.time == link.moveSourceAtNanos &&
                        row.sourceId.id == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" &&
                        link.moveArticleId in sources(row) && p.speciesName.equals(link.attackerSpeciesName, true) &&
                        p.moveName.equals(link.moveName, true))
                is FastMoveSoundMeasured -> {
                    val pair = if (link.basis in BANNER_BASES) mapOf(link.attackingSide to link.attackerSpeciesName,
                        link.damagedSide to link.recipientSpeciesName) else ActivePokemonSide.entries.mapNotNull { side ->
                        (active(side, row.time)?.payload as? ActivePokemonSpeciesWitnessed)?.speciesName?.let { side to it }
                    }.toMap()
                    val heard = FastMoveUseEvidence.sideMatchedSound(p, row.time, link.damagedSide, pair)
                    if (link.basis in BANNER_BASES) return@any heard != null && heard.occurrenceAtNanos in from..faint.time
                    heard != null && (heard.occurrenceAtNanos in link.moveSourceAtNanos..end ||
                        link.moveKind == "CHARGED" && heard.segmentAtNanos in link.moveSourceAtNanos..end &&
                            heard.occurrenceAtNanos in from..link.moveSourceAtNanos) &&
                        // Repeated windows can independently hear the credited use.
                        !(link.moveKind == "FAST" && heard.moveName.equals(link.moveName, true) &&
                            (if (link.basis == CRY_AFTER_AUDIO) abs(heard.occurrenceAtNanos - link.moveSourceAtNanos)
                            else abs(heard.segmentAtNanos - link.landingAtNanos)) <= CRY_TOLERANCE)
                }
                is DepartureFastMoveSoundMeasured -> !p.moveName.equals(link.moveName, true) || row.time != link.landingAtNanos
                is ActivePokemonFaintedWitnessed -> p.side == link.attackingSide &&
                    p.speciesName.equals(link.attackerSpeciesName, true) && row.time <= link.landingAtNanos
                is SpeciesCheckMeasured -> p.triggerMonotonicNanos in from..link.landingAtNanos
                is MatchEnded, MatchStarted, ScreenIgnoredByUser, ObservationRestartedByUser,
                ObservationSessionStoppedByUser -> row.time < link.landingAtNanos
                GetReadyWitnessed, AttackIncoming -> row.time > link.moveSourceAtNanos
                else -> false
            }
        }
    }

    private fun survivalOf(row: RealityArticle, loss: ActivePokemonFaintedWitnessed): Boolean {
        val live = when (val p = row.payload) {
            is ActiveHpBarMeasured -> p.side == loss.side && (row.sourceId.id == "${loss.side.name}_ACTIVE_HP_BAR_WITNESS" ||
                row.sourceId.id == "CHARGED_IMPACT_${loss.side.name}_HP_BAR_FRAME_WITNESS" && sources(row).isNotEmpty()) &&
                p.fillColor in LIVE_COLORS && p.filledFraction > 0 && p.sourceWidth != null && p.sourceHeight != null &&
                p.barRight - p.barLeft >= 6 * (p.barBottom - p.barTop)
            is CompleteHpBarObserved -> p.side == loss.side && p.status == "LIVE_COLOR" &&
                p.liveColumns in 1..p.interiorColumns && p.complete
            else -> false
        }
        return live && row.confident && (active(loss.side, row.time)?.payload as? ActivePokemonSpeciesWitnessed)?.speciesId == loss.speciesId
    }

    private val RealityArticle.confident get() = confidence?.let { it in .80f..1f } == true
    private val CompleteHpBarObserved.complete get() = barLeft >= 0 && barTop >= 0 && barRight <= sourceWidth &&
        barBottom < sourceHeight && barBottom > barTop && barRight - barLeft >= 6 * (barBottom - barTop) &&
        interiorColumns in 1..(barRight - barLeft)
    private val ActivePokemonSide.other get() = if (this == ActivePokemonSide.PLAYER) ActivePokemonSide.OPPONENT else ActivePokemonSide.PLAYER

    companion object {
        private val EQUIPPED_USE = Regex("""^([^\r\n]{1,40}?)\s+used\s+([^\r\n]{1,40})$""", RegexOption.IGNORE_CASE)
        private val UNPUNCTUATED_USE = Regex("""^([^\r\n]{3,40}?)\s+used\s+([\p{L}][\p{L} '’()-]{1,39})$""", RegexOption.IGNORE_CASE)
        private val BANNER = Regex("""^(.{3,40}?)\s+used\s+([^!\r\n]{7,40})!""", RegexOption.IGNORE_CASE)
        private const val BANNER_REPEAT_WINDOW = 1_000_000_000L
        private const val BANNER_BADGE_WINDOW = 10_000_000_000L
        const val LEAD_BANNER = "CONFIGURED_LEAD_ENTRY_AND_LAST_DEPARTURE_CRY"
        const val OVERLAPPING_BANNER = "CONFIGURED_CHARGE_NATIVE_BADGE_AND_LAST_DEPARTURE_CRY"
        const val REPEATED_EQUIPPED_BANNER = "REPEATED_EQUIPPED_MOVE_GLYPHS_AND_LAST_DEPARTURE_CRY"
        val BANNER_BASES = setOf(LEAD_BANNER, OVERLAPPING_BANNER, REPEATED_EQUIPPED_BANNER)
        private val NAMED_CHARGE_BASES = setOf("ANNOUNCED_MOVE_AND_CONFIRMED_PLAYER_CARD_NICKNAME", "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST",
            "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST_VISIBLE_MOVE_NAME_ALIAS")
        const val FINAL_HP_OWNER = "OPPOSING_APPEARANCE_THROUGH_VERIFIED_FINAL_HP_LOSS"
        const val FINAL_CRY_OWNER = "OPPOSING_APPEARANCE_AT_CONFIRMED_FINAL_CRY"
        const val CRY_AFTER_AUDIO = "LAST_SIDED_FAST_MOVE_AUDIO_BEFORE_FAINT_CRY"
        const val CRY_AFTER_CHARGE = "LAST_UNBLOCKED_NAMED_CHARGE_BEFORE_FAINT_CRY"
        const val CRY_EFFECT = "LIVE_FAST_EFFECT_AT_SIDED_DEPARTURE_CRY"
        const val AUDIBLE_FAST = "LAST_RECIPIENT_HIT_WITH_SIDE_ATTRIBUTED_AUDIO"
        private const val MAX_RECEIPT_TO_LOSS = 1_500_000_000L
        const val COUNTED_FAST = "SOURCE_LINKED_FAST_MOVE_ZERO_TICK_AND_BALL_LOSS"
        const val DIRECT_FAST = "SOURCE_LINKED_FAST_MOVE_DAMAGE_TO_ZERO"
        const val TERMINAL_CHARGE = "FINAL_CHARGE_CITED_BY_CONFIRMED_FAINT"
        const val COUNTED_CHARGE = "NAMED_CHARGE_COHERENT_DAMAGE_AND_BALL_LOSS"
        const val PHASE_CHARGE = "PHASE_LINKED_CHARGED_IMPACT_TO_ZERO"
        private const val MAX_CHARGE_IMPACT = 3_500_000_000L
        private const val MAX_FAINT_DELAY = 12_000_000_000L
        private const val MAX_COUNTER_DELAY = 500_000_000L
        private const val CRY_TOLERANCE = 100_000_000L
        private const val CRY_COMPETITION = 350_000_000L
        private const val MAX_PENDING_FAST = 2_500_000_000L
        private val LIVE_COLORS = setOf("GREEN", "YELLOW", "RED")
    }
}
