package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.DepartureCryFaint
import com.example.overdex.battle.inference.FastMoveUseEvidence
import com.example.overdex.battle.inference.LiveFinishingHitResolver
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import com.example.overdex.battle.inference.TerminalChargedFaintResolver
import com.example.overdex.battle.inference.qualifiedCenteredDamage

/** Reads original evidence. Projected uses and resolved faints supply identities, never new pixels. */
internal class ReplayFinishingEvidence(
    source: List<ArchivedRealityArticle>,
    private val hp: ReplayHpEvidence,
    private val charges: List<ReplayFinishingChargeCandidate>,
    private val fast: List<ReplayFastMoveCycle>,
    private val actorAt: (String, Long) -> ReplayCombatant?,
    private val appearanceAt: (String, Long) -> Long,
    private val nextAppearance: (String, Long) -> Long?,
    private val recoveredCries: List<ReplayRecoveredCry> = emptyList(),
) {
    private val articles = source.filter { it.monotonicTimeNanos != null }
        .groupBy { it.articleId }.values.mapNotNull { it.distinct().singleOrNull() }
        .sortedWith(compareBy<ArchivedRealityArticle> { it.monotonicTimeNanos }.thenBy { it.articleId })
    private val byId = articles.associateBy { it.articleId }
    private val claims = ReplayPossibleDamageClaims.collect(articles)
    private val chargeEvidence by lazy { charges.associateWith(::findCompletionEvidence) }
    private val profiles = articles.filter { it.payload is ArchivedCompleteHpBarObserved }
        .groupBy { (it.payload as ArchivedCompleteHpBarObserved).side to it.monotonicTimeNanos }
    private val hpByFrame = articles.filter { it.payload is ArchivedActiveHpBarMeasured }
        .groupBy { (it.payload as ArchivedActiveHpBarMeasured).side to it.monotonicTimeNanos }

    /** Project uncertainty only after the appearance's faint has been resolved. */
    fun faintTiming(
        knockout: ReplayKnockout?, link: ReplayFinishingAttribution?,
    ): ReplayFaintTiming {
        val confirmed = knockout?.timing as? ReplayFaintTiming.Cry
        if (confirmed != null) return confirmed
        if (link != null && (link.basis == MatchEndAttackCredit.BASIS || link.basis == ReplayShieldCounter.BASIS || link.basis == LiveFinishingHitResolver.CRY_EFFECT ||
                link.basis == LiveFinishingHitResolver.AUDIBLE_FAST || link.basis == INCOMING_WHOLE_CRY)) {
            link.departedBy?.let { return ReplayFaintTiming.Cry(it) }
        }
        val side = knockout?.side ?: link?.recipientSide ?: return ReplayFaintTiming.Unknown
        val appearance = knockout?.appearanceAtNanos ?: link?.recipientAppearanceAtNanos ?: return ReplayFaintTiming.Unknown
        val countWindow = knockout?.timing as? ReplayFaintTiming.Window
        val reception = link?.reception
        val zero = reception?.articleIds?.firstOrNull { byId[it]?.monotonicTimeNanos == reception.atNanos }
            ?.let { ReplayTimeBound(reception.atNanos, it) } ?: (knockout?.timing as? ReplayFaintTiming.ZeroHp)?.frame
        val by = listOfNotNull(zero, countWindow?.by, link?.departedBy).minByOrNull { it.atNanos }
            ?: return ReplayFaintTiming.Unknown
        val live = lastLiveBar(side, appearance, knockout?.replacementHpArticleIds.orEmpty(), by.atNanos)
        val after = listOfNotNull(countWindow?.after, live).maxByOrNull { it.atNanos }

        // A partial reference match gives a by-time. Promote it to an onset only
        // when an independent localization identifies the same departure.
        if (knockout?.basis == ReplayForcedReplacementFaint.BASIS && countWindow != null)
            return ReplayFaintTiming.window(after, by)
        val departure = localizedCries.filter { row ->
            val at = row.monotonicTimeNanos!!
            val cry = row.payload as ArchivedBattleCryLocalized
            val other = if (side == "PLAYER") "OPPONENT" else "PLAYER"
            val otherId = actorAt(other, at)?.speciesId
            if (actorAt(side, at)?.speciesId != cry.speciesId || otherId == null || otherId == cry.speciesId ||
                appearanceAt(side, at) != appearance || (after != null && at <= after.atNanos)) return@filter false
            val cited = row.articleId == link?.departedBy?.articleId || row.articleId in knockout?.sourceArticleIds.orEmpty()
            val upper = if (zero != null) by.atNanos + 2_000_000_000L else by.atNanos
            val bounded = live != null && at in (by.atNanos - 2_000_000_000L)..upper
            (cited || bounded) && articles.none { a ->
                a.monotonicTimeNanos!! in minOf(at, by.atNanos)..maxOf(at, by.atNanos) &&
                    (a.payload is ArchivedObservationSessionStoppedByUser || a.payload is ArchivedScreenIgnoredByUser ||
                        a.payload is ArchivedObservationRestartedByUser)
            }
        }.singleOrNull()
        if (departure != null) return ReplayFaintTiming.Cry(ReplayTimeBound(departure.monotonicTimeNanos!!, departure.articleId))
        if (link != null && link.basis in setOf(ReplayTerminalAudioAssociation.BASIS, ReplayTerminalAudioAssociation.ANNOUNCED)) {
            // When the archive retained the start of the reference waveform, the
            // first sample of that match gives an audible onset on the clip clock.
            val first = recoveredCries.filter { it.estimatedOnsetNanos == link.landingAtNanos &&
                it.speciesId == actorAt(side, it.estimatedOnsetNanos)?.speciesId }.flatMap { it.fragments }
                .filter { it.referenceOffsetNanos == 0L && it.articleId in link.faintArticleIds }
                .minByOrNull { it.captureAtNanos + it.queryOffsetNanos }
            if (first != null) return ReplayFaintTiming.Cry(ReplayTimeBound(first.captureAtNanos + first.queryOffsetNanos, first.articleId))
        }
        return ReplayFaintTiming.window(after, by)
    }

    private val localizedCries = articles.filter {
        val cry = it.payload as? ArchivedBattleCryLocalized
        cry != null && cry.correlation in .95f..1f && cry.durationNanos > 0 && cry.referenceSha256.isNotBlank()
    }

    private fun lastLiveBar(side: String, appearance: Long, replacementHpIds: Set<String>, by: Long): ReplayTimeBound? {
        val matchEnd = articles.firstOrNull { it.monotonicTimeNanos!! >= appearance &&
            it.payload is ArchivedMatchEnded }?.monotonicTimeNanos ?: Long.MAX_VALUE
        for (article in articles.asReversed()) {
            val at = article.monotonicTimeNanos!!
            if (at < appearance) break
            if (at > matchEnd || (replacementHpIds.isNotEmpty() && at >= by) || reassignedHp(article, side, replacementHpIds)) continue
            val live = when (val p = article.payload) {
                is ArchivedActiveHpBarMeasured -> p.side == side
                is ArchivedCompleteHpBarObserved -> p.side == side && p.status == "LIVE_COLOR" &&
                    p.liveColumns in 1..p.interiorColumns && reliable(article) && complete(p)
                else -> false
            }
            if (!live || appearanceAt(side, at) != appearance) continue
            val key = side to at
            if (profiles[key].orEmpty().any { row ->
                    val p = row.payload as ArchivedCompleteHpBarObserved
                    p.status != "LIVE_COLOR" || p.liveColumns !in 1..p.interiorColumns ||
                        !complete(p) || !belongsToAppearance(p, at, appearance)
                } || hpByFrame[key].orEmpty().any { !hp.confirmsLiveHp(it) }) continue
            return ReplayTimeBound(at, article.articleId)
        }
        return null
    }

    // A phase can suppress decorative scheduling while a canonical incoming hit still
    // has an original recipient tick. Promote only the selected direct finish into Replay.
    val pendingFastCycles: List<ReplayFastMoveCycle> by lazy {
        val scheduledIds = fast.flatMap { it.witness.articleIds }.toSet()
        articles.filter { it.payload is ArchivedFastMoveUseObserved && it.articleId !in scheduledIds }
            .mapNotNull { a ->
                val use = a.payload as ArchivedFastMoveUseObserved
                val at = a.monotonicTimeNanos!!
                if (!opposes(use.attackingSide, use.damagedSide) || "HP_DAMAGE_TICK" !in use.evidenceKinds) return@mapNotNull null
                val sources = (a.predecessorIds + a.evidenceReferences.orEmpty()).toSet()
                val damage = sources.mapNotNull(byId::get).singleOrNull {
                    val tick = it.payload as? ArchivedActiveHpBarDamageTickMeasured
                    tick?.damagedSide == use.damagedSide && tick.afterFraction == 0f
                } ?: return@mapNotNull null
                val hitAt = damage.monotonicTimeNanos!!
                val start = maxOf(hitAt - 300_000_000L,
                    appearanceAt(use.attackingSide, at), appearanceAt(use.damagedSide, hitAt))
                val end = minOf(nextAppearance(use.attackingSide, hitAt) ?: Long.MAX_VALUE,
                    nextAppearance(use.damagedSide, hitAt) ?: Long.MAX_VALUE, hitAt + 120_000_000L)
                val actor = actorAt(use.attackingSide, at) ?: return@mapNotNull null
                val appearance = appearanceAt(use.attackingSide, at)
                val name = articles.asSequence().filter { it.monotonicTimeNanos!! in appearance..at }
                    .mapNotNull { it.payload as? ArchivedFastMoveIdentified }
                    .filter { it.side == use.attackingSide && speciesKey(it.speciesName) == speciesKey(actor.speciesName) &&
                        !it.basis.startsWith("CONFIGURED_PLAYER_TEAM") }
                    .map { it.moveName }.distinct().singleOrNull()
                ReplayFastMoveCycle(ReplayFastMoveWitness(use.attackingSide, at, name, null, null,
                    start, end, use.evidenceKinds.toSet(), sources + a.articleId, setOf(at, hitAt)), start, hitAt)
            }
    }

    fun observed(knockouts: List<ReplayKnockout>): List<ReplayFinishingAttribution> =
        knockouts.filter { it.sourceArticleIds.isNotEmpty() }.flatMap { faint ->
            val direct = (fast + pendingFastCycles).mapNotNull { directFast(faint, it) } +
                charges.mapNotNull { phaseLinkedDepletion(faint, it) ?: directCharge(faint, it) ?: chargeBeforeLastCry(faint, it) }
            if (direct.isNotEmpty()) direct else lastRecipient(faint)
        }

    data class TerminalCharge(val faint: ReplayKnockout, val candidate: ReplayFinishingChargeAssociation)

    /** Departure uses the same appearance as Replay, even if the old badge name lingers. */
    fun returnedOpponentDeparture(identity: ReplayIdentityObservation): ReplayReturnedOpponentDeparture? {
        val finish = ReplayReturnedOpponentDeparture.find(articles, identity) ?: return null
        val cry = finish.cry.atNanos
        val side = identity.side
        if (actorAt(side, cry)?.speciesId != identity.speciesId ||
            appearanceAt(side, cry) != identity.atNanos ||
            nextAppearance(side, identity.atNanos)?.let { it <= finish.end } == true ||
            hasLivingHpAfter(side, identity.atNanos, cry, finish.end) ||
            claims.any { it.kind == "FAST_USE" && it.attackingSide == side && it.atNanos in cry..finish.end }) return null
        return finish
    }

    /** The faint does not need a move. A move needs separate release, impact and shield evidence. */
    fun chargeForReturnedOpponent(finish: ReplayReturnedOpponentDeparture): ReplayFinishingChargeAssociation? {
        val target = finish.identity
        val cry = finish.cry.atNanos
        val cast = charges.singleOrNull { it.completed && it.uniquelyOwned && it.side == "PLAYER" &&
            it.moveName != null && cry - it.sourceAtNanos in 1..3 * S } ?: return null
        val from = cast.sourceAtNanos
        val owner = actorAt(cast.side, from)?.takeUnless { it.isFainted } ?: return null
        val ownerSince = appearanceAt(cast.side, from)
        if (ownerSince == Long.MIN_VALUE || actorAt(target.side, from)?.speciesId != target.speciesId ||
            appearanceAt(target.side, from) != target.atNanos || appearanceAt(cast.side, cry) != ownerSince ||
            nextAppearance(cast.side, from)?.let { it <= finish.clear.atNanos } == true ||
            blocked(cast, target.side, finish.clear.atNanos)) return null
        val proof = chargeEvidence.getValue(cast)
        val banner = "${owner.speciesName} used ${cast.moveName}"
        if (proof.mapNotNull(byId::get).none { row ->
                row.sourceId == "ANNOUNCEMENT_WITNESS" && row.monotonicTimeNanos == from &&
                    (row.payload as? ArchivedRawText)?.value?.trim()?.trimEnd('!', '.')?.equals(banner, true) == true
            }) return null
        val shield = shieldReadings(target.side, maxOf(target.atNanos, from - 8 * S), finish.clear.atNanos)
        val zero = shield.lastOrNull { it.first <= from && byId[it.third]?.sourceId == "OPPONENT_SHIELDS_WITNESS" }
            ?.takeIf { it.second == 0 } ?: return null
        if (shield.any { it.first >= zero.first && it.second != 0 }) return null

        val impact = articles.singleOrNull { row ->
            val p = row.payload as? ArchivedCompleteHpBarObserved
            p != null && p.side == target.side && row.sourceId == "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS" &&
                row.monotonicTimeNanos!! in from..cry &&
                p.unmaskedUncertainColumns?.let { it in 0..p.interiorColumns / 4 } == true &&
                qualifiedCenteredDamage(p.barLeft, p.barTop, p.barRight, p.barBottom, p.sourceWidth, p.sourceHeight,
                    p.interiorColumns, p.liveColumns, p.damageColumns, p.status, row.confidence)
        } ?: return null
        val p = impact.payload as ArchivedCompleteHpBarObserved
        val impactAt = impact.monotonicTimeNanos!!
        val image = articles.firstOrNull { row ->
            val crop = row.payload as? ArchivedCropCaptured
            row.sourceId == "CHARGED_IMPACT_HP_CAPTURE" && crop?.cropName == "ChargedImpactHpCrop" &&
                row.monotonicTimeNanos!! - impactAt in 0..150_000_000L && crop.sourceWidth == p.sourceWidth &&
                crop.sourceHeight == p.sourceHeight && crop.cropLeft <= p.barLeft && crop.cropRight >= p.barRight &&
                crop.cropTop <= p.barTop && crop.cropBottom > p.barBottom
        } ?: return null
        if (hasLivingHpAfter(target.side, target.atNanos, impactAt, finish.end) ||
            claims.any { it.kind == "FAST_USE" && it.damagedSide == target.side &&
                it.atNanos in from..finish.clear.atNanos } ||
            charges.any { it !== cast && it.completed && it.sourceAtNanos in from..finish.clear.atNanos }) return null
        return ReplayFinishingChargeAssociation(cast.side, owner.speciesName, ownerSince, target.side,
            target.speciesName, target.atNanos, cast.moveName, from, cry, cry, null,
            (cast.articleIds + proof).sorted(), finish.references, listOf(zero.third),
            ReplayReturnedOpponentDeparture.BASIS, impactSupportArticleIds = listOf(impact.articleId, image.articleId),
            departedBy = finish.clear)
    }

    /**
     * An archived charged impact can show all of a formerly living fill as orange,
     * while the subsequent departure is sampled too sparsely for the live rule.
     * This bounds the faint without promoting an orange profile to measured zero HP.
     */
    fun terminalCharge(): TerminalCharge? {
        val outcomes = articles.filter { it.payload is ArchivedMatchEnded }
        val result = outcomes.firstOrNull() ?: return null
        val outcome = (result.payload as ArchivedMatchEnded).result
        if (outcomes.any { (it.payload as ArchivedMatchEnded).result != outcome }) return null
        val side = when (outcome) {
            "WIN" -> "OPPONENT"
            "LOSS" -> "PLAYER"
            else -> return null
        }
        val end = result.monotonicTimeNanos!!
        val candidates = charges.filter {
            opposes(it.side, side) && it.completed && it.uniquelyOwned && it.moveName != null &&
                end - it.sourceAtNanos in 0..20_000_000_000L
        }
        val bars = articles.filter {
            it.sourceId == "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" &&
                (it.payload as? ArchivedCompleteHpBarObserved)?.side == side
        }
        return candidates.mapNotNull { charge ->
            val from = charge.sourceAtNanos
            val owner = appearanceAt(charge.side, from)
            val appearance = appearanceAt(side, from)
            val user = actorAt(charge.side, from) ?: return@mapNotNull null
            val target = actorAt(side, from) ?: return@mapNotNull null
            if (listOf(side, charge.side).any { nextAppearance(it, from)?.let { next -> next <= end } == true })
                return@mapNotNull null
            val proof = chargeEvidence.getValue(charge)
            val banner = "${com.example.overdex.battle.BattleSpeciesDisplay.name(user.speciesName)} used ${charge.moveName}"
            if (proof.mapNotNull(byId::get).none { row ->
                    row.sourceId == "ANNOUNCEMENT_WITNESS" &&
                        (row.payload as? ArchivedRawText)?.value?.trim()?.trimEnd('!', '.')?.equals(banner, true) == true
                } || blocked(charge, side, end)) return@mapNotNull null
            val badge = lastTerminalBall(side, appearance, from, end) ?: return@mapNotNull null
            val impact = bars.zipWithNext().singleOrNull { (a, b) ->
                val at = b.monotonicTimeNanos!!
                val before = a.payload as ArchivedCompleteHpBarObserved
                val after = b.payload as ArchivedCompleteHpBarObserved
                at in from..(from + 2_000_000_000L) &&
                    at - a.monotonicTimeNanos!! in 1..600_000_000L &&
                    appearanceAt(charge.side, a.monotonicTimeNanos) == owner &&
                    appearanceAt(side, at) == appearance && witnessedDamagedBar(a, side, appearance) &&
                    reliable(b) && complete(after) && belongsToAppearance(after, at, appearance) &&
                    before.sourceWidth == after.sourceWidth && before.sourceHeight == after.sourceHeight &&
                    kotlin.math.abs(before.barLeft - after.barLeft) <= 2 &&
                    kotlin.math.abs(before.barRight - after.barRight) <= 2 &&
                    kotlin.math.abs(before.barTop - after.barTop) <= after.barBottom - after.barTop &&
                    kotlin.math.abs(after.barLeft + after.barRight - after.sourceWidth) <= after.sourceWidth / 12 &&
                    after.status in CHARGE_DAMAGE_PROFILES && after.liveColumns == 0 &&
                    after.damageColumns in maxOf(3, before.liveColumns)..after.interiorColumns &&
                    after.unmaskedUncertainColumns?.let { it in 0..after.interiorColumns / 50 } == true
            } ?: return@mapNotNull null
            val (before, orange) = impact
            val at = orange.monotonicTimeNanos!!
            val bar = orange.payload as ArchivedCompleteHpBarObserved
            if (bars.groupBy { it.monotonicTimeNanos }.let { grouped ->
                    listOf(before, orange).any { frame -> grouped.getValue(frame.monotonicTimeNanos).any { it.payload != frame.payload } }
                }) return@mapNotNull null
            val crop = articles.singleOrNull { row ->
                val p = row.payload as? ArchivedCropCaptured
                row.monotonicTimeNanos == at && row.sourceId == "CHARGED_IMPACT_HP_CAPTURE" &&
                    p?.cropName == "ChargedImpactHpCrop" && p.sourceWidth == bar.sourceWidth &&
                    p.sourceHeight == bar.sourceHeight && p.cropLeft <= bar.barLeft && p.cropRight >= bar.barRight &&
                    p.cropTop <= bar.barTop && p.cropBottom > bar.barBottom
            } ?: return@mapNotNull null
            val departure = ReplayChargeDeparture.find(articles, side, at, end, bar) ?: return@mapNotNull null
            val clear = departure.by.atNanos
            if (hasLivingHpAfter(side, appearance, at, end) ||
                articles.any { row ->
                    val time = row.monotonicTimeNanos!!
                    time in from..end && when (val p = row.payload) {
                        is ArchivedObservationRestartedByUser, is ArchivedScreenIgnoredByUser,
                        is ArchivedObservationSessionStoppedByUser -> true
                        is ArchivedSpeciesCheckMeasured -> p.reason == "SWITCH" && p.status == "OPENED" &&
                            p.triggerMonotonicNanos in from..end
                        is ArchivedFastMoveUseObserved -> p.attackingSide == side && time >= clear &&
                            FastMoveUseEvidence.establishesUse(p.evidenceKinds)
                        is ArchivedActivePokemonFaintedWitnessed -> p.side != side
                        else -> isReplayConnectionInterruption(row) ||
                            (time > from && (isReplayGetReadyCue(row) || isReplayAttackIncomingCue(row)))
                    }
                }) return@mapNotNull null
            val refs = (listOf(before.articleId, orange.articleId, crop.articleId, badge.articleId, result.articleId) +
                departure.sourceArticleIds).distinct()
            val faint = ReplayKnockout(side, target.speciesName, appearance, clear, clear, null, refs,
                basis = ReplayChargeDeparture.BASIS, timing = ReplayFaintTiming.window(
                    ReplayTimeBound(before.monotonicTimeNanos!!, before.articleId), departure.by))
            TerminalCharge(faint, ReplayFinishingChargeAssociation(charge.side, user.speciesName, owner, side,
                target.speciesName, appearance, charge.moveName, from, clear, at, null,
                (charge.articleIds + proof).sorted(), refs, emptyList(), ReplayChargeDeparture.BASIS,
                departedBy = departure.by))
        }.singleOrNull()
    }

    /** A cry on the last active appearance can establish a faint while the result reader is still waiting. */
    fun repeatCryCharge(banners: List<ReplayEndingAnnouncement>): TerminalCharge? {
        if (banners.isEmpty()) return null
        val names = banners.groupBy { it.cropArticleId }
        return articles.mapNotNull { row ->
            val repeat = row.payload as? ArchivedRepeatCryDepartureCandidate ?: return@mapNotNull null
            val side = repeat.side ?: return@mapNotNull null
            if (side !in SIDES || repeat.cryOccurrenceIds.distinct().size != 2) return@mapNotNull null
            val cryAt = row.monotonicTimeNanos!!
            val cries = repeat.cryOccurrenceIds.distinct().mapNotNull(byId::get).sortedBy { it.monotonicTimeNanos }
            if (cries.size != 2 || cries.last().monotonicTimeNanos != cryAt) return@mapNotNull null
            val sounds = cries.map { it.payload as? ArchivedBattleCryLocalized ?: return@mapNotNull null }
            if (sounds.any { it.speciesId != repeat.speciesId || it.referenceSha256.isBlank() || it.durationNanos <= 0 } ||
                sounds.first().referenceSha256 != sounds.last().referenceSha256 ||
                cries.first().monotonicTimeNanos!! + sounds.first().durationNanos >= cryAt) return@mapNotNull null
            val target = actorAt(side, cryAt)?.takeIf { it.speciesId == repeat.speciesId } ?: return@mapNotNull null
            val appearance = appearanceAt(side, cryAt)
            val cast = charges.singleOrNull { it.completed && it.uniquelyOwned && opposes(it.side, side) &&
                it.moveName != null && cryAt - it.sourceAtNanos in 0..2_500_000_000L } ?: return@mapNotNull null
            val owner = actorAt(cast.side, cast.sourceAtNanos) ?: return@mapNotNull null
            if (owner.speciesId == null || owner.speciesId == target.speciesId || owner.isFainted) return@mapNotNull null
            val text = "${owner.speciesName} used ${cast.moveName}!"
            val banner = cast.articleIds.mapNotNull(byId::get).singleOrNull {
                it.sourceId in setOf("CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE", "ANNOUNCEMENT_CROP_CAPTURE") &&
                    it.monotonicTimeNanos == cast.sourceAtNanos &&
                    names[it.articleId]?.distinct()?.singleOrNull()?.text.equals(text, true)
            } ?: return@mapNotNull null
            val ordinaryBanner = banner.sourceId == "ANNOUNCEMENT_CROP_CAPTURE"
            val corroboratingBanner = if (ordinaryBanner) {
                if (side != "OPPONENT" || sounds.any { it.correlation !in .90f..1f } || articles.none { (it.payload as? ArchivedMatchEnded)?.result == "WIN" &&
                        it.monotonicTimeNanos!! - cryAt in 0..10_000_000_000L }) return@mapNotNull null
                val image = banner.payload as? ArchivedCropCaptured ?: return@mapNotNull null
                articles.firstOrNull { other ->
                    val second = other.payload as? ArchivedCropCaptured ?: return@firstOrNull false
                    other.sourceId == banner.sourceId && other.matchId == banner.matchId &&
                        second.cropName == image.cropName && second.sha256 != image.sha256 &&
                        other.monotonicTimeNanos != banner.monotonicTimeNanos &&
                        other.monotonicTimeNanos!! in (cryAt - 2_500_000_000L)..cryAt &&
                        names[other.articleId]?.distinct()?.singleOrNull()?.text.equals(text, true)
                } ?: return@mapNotNull null
            } else null
            val impact = articles.firstOrNull {
                val bar = it.payload as? ArchivedCompleteHpBarObserved ?: return@firstOrNull false
                it.sourceId == "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" && bar.side == side &&
                    it.monotonicTimeNanos!! in (cast.sourceAtNanos - 1_000_000_000L)..cryAt &&
                    reliable(it) && complete(bar) && belongsToAppearance(bar, it.monotonicTimeNanos, appearance) &&
                    bar.status in CHARGE_DAMAGE_PROFILES && bar.liveColumns == 0 && bar.damageColumns >= 3 &&
                    bar.unmaskedUncertainColumns == 0 &&
                    kotlin.math.abs(bar.barLeft + bar.barRight - bar.sourceWidth) <= bar.sourceWidth / 12
            }
            if (impact == null && corroboratingBanner == null) return@mapNotNull null
            // Without a measured impact the cry anchors the pose only. Any
            // surviving HP after the last named banner keeps this route closed.
            if (impact == null && hasLivingHpAfter(side, appearance,
                    maxOf(cast.sourceAtNanos, corroboratingBanner!!.monotonicTimeNanos!!) + 1, cryAt)) return@mapNotNull null
            val hit = impact?.monotonicTimeNanos ?: cryAt
            val badge = lastTerminalBall(side, appearance, hit, cryAt) ?: return@mapNotNull null
            val live = articles.lastOrNull { it.monotonicTimeNanos!! in badge.monotonicTimeNanos!! until hit &&
                witnessedDamagedBar(it, side, appearance) } ?: return@mapNotNull null
            val ownerSince = appearanceAt(cast.side, cast.sourceAtNanos)
            if (appearanceAt(side, hit) != appearance || appearanceAt(cast.side, hit) != ownerSince ||
                appearanceAt(cast.side, cryAt) != ownerSince || nextAppearance(side, hit) != null ||
                blocked(cast, side, cryAt) || hasLivingHpAfter(side, appearance, hit, Long.MAX_VALUE)) return@mapNotNull null
            val from = minOf(hit, cast.sourceAtNanos)
            if (impact != null && profiles[side to hit].orEmpty().any { it.payload != impact.payload }) return@mapNotNull null
            if (articles.any { a ->
                    val time = a.monotonicTimeNanos!!
                    when (val p = a.payload) {
                        is ArchivedFastMoveUseObserved -> (time in from..cryAt && p.attackingSide == cast.side) ||
                            (time >= cryAt && p.attackingSide == side && FastMoveUseEvidence.establishesUse(p.evidenceKinds))
                        is ArchivedRawText -> time in from..cryAt && (isReplayConnectionInterruption(a) ||
                            (a.sourceId == "ANNOUNCEMENT_WITNESS" && p.value.trim().trimEnd('!').equals("Blocked", true)))
                        is ArchivedObservationSessionStoppedByUser, is ArchivedObservationRestartedByUser,
                        is ArchivedScreenIgnoredByUser -> time in from..cryAt
                        is ArchivedMatchEnded -> time < cryAt || p.result != (if (side == "OPPONENT") "WIN" else "LOSS")
                        else -> false
                    }
                }) return@mapNotNull null
            val references = listOf(row.articleId, cries.first().articleId, cries.last().articleId, badge.articleId, live.articleId)
            val onset = ReplayTimeBound(cryAt, cries.last().articleId)
            val faint = ReplayKnockout(side, target.speciesName, appearance, cryAt, cryAt, null, references,
                basis = REPEAT_CHARGE, timing = ReplayFaintTiming.Cry(onset))
            TerminalCharge(faint, ReplayFinishingChargeAssociation(cast.side, owner.speciesName, ownerSince, side,
                target.speciesName, appearance, cast.moveName, cast.sourceAtNanos, cryAt, hit, null,
                (cast.articleIds + banner.articleId + listOfNotNull(corroboratingBanner?.articleId)).sorted(), references, emptyList(), REPEAT_CHARGE,
                impactSupportArticleIds = listOfNotNull(live.articleId, impact?.articleId), departedBy = onset))
        }.singleOrNull()
    }

    /** A loss may follow a concession. Require the recipient's own two cries,
     * exact native identity, unshielded attack, and timed recipient evidence. */
    fun incomingCryFinish(audio: ReplayAudioRecovery, lights: List<ReplayImpactLight>): ReplayFinishingChargeAssociation? {
        val result = articles.filter { it.payload is ArchivedMatchEnded }.firstOrNull() ?: return null
        if (articles.any { it.payload is ArchivedMatchEnded && it.payload.result != "LOSS" }) return null
        val end = result.monotonicTimeNanos!!
        val finalCharges = charges.filter { it.completed && end - it.sourceAtNanos in 0..20*S }
        val cast = finalCharges.maxByOrNull { it.sourceAtNanos } ?: return null
        if (finalCharges.count { it.sourceAtNanos == cast.sourceAtNanos } != 1) return null
        val start = cast.sourceAtNanos
        if (cast.side != "OPPONENT" || !cast.uniquelyOwned || cast.moveName == null || blocked(cast, "PLAYER", end)) return null
        val actor = actorAt("OPPONENT", start) ?: return null
        val target = actorAt("PLAYER", start) ?: return null
        val appearance = appearanceAt("PLAYER", start)
        if (target.isFainted || actor.isFainted || target.speciesId == null || actor.speciesId == null ||
            actor.speciesId == target.speciesId || SIDES.any { nextAppearance(it, start)?.let { next -> next <= end } == true }) return null
        val expected = "${actor.speciesName} used ${cast.moveName}!"
        val banner = articles.firstOrNull { it.monotonicTimeNanos == start && it.sourceId == "ANNOUNCEMENT_WITNESS" &&
            (it.payload as? ArchivedRawText)?.value?.lineSequence()?.any { line ->
                line.trim().substringBefore('!').plus("!").equals(expected, true) && '!' in line
            } == true } ?: return null
        val shield = articles.lastOrNull { it.monotonicTimeNanos!! <= start && it.payload is ArchivedPlayerShieldCountMeasured }
            ?.takeIf { (it.payload as ArchivedPlayerShieldCountMeasured).let { count -> count.visibleCount == 0 && count.maximumCount == 2 } } ?: return null
        val badge = articles.firstOrNull { row ->
            val name = row.payload as? ArchivedActivePokemonSpeciesWitnessed
            name?.side == "PLAYER" && name.speciesId == target.speciesId && row.monotonicTimeNanos!! <= start &&
                appearanceAt("PLAYER", row.monotonicTimeNanos) == appearance &&
                name.ocrText?.trim()?.equals(name.speciesName, true) == true &&
                row.evidenceReferences.orEmpty().mapNotNull(byId::get).any { crop ->
                    crop.sourceId == "PLAYER_ACTIVE_SPECIES_TEXT_CAPTURE" && crop.monotonicTimeNanos == row.monotonicTimeNanos &&
                        (crop.payload as? ArchivedCropCaptured)?.cropName == "PlayerActiveSpeciesTextCrop"
                }
        } ?: return null
        val cry = audio.cries.singleOrNull { it.estimatedOnsetNanos in start..end } ?: return null
        if (cry.speciesId != target.speciesId) return null
        val entry = audio.cries.singleOrNull { it.speciesId == target.speciesId &&
            badge.monotonicTimeNanos!! - it.estimatedOnsetNanos in 0..3*S } ?: return null
        val incoming = supportedFragment(entry) ?: return null
        val outgoing = supportedFragment(cry) ?: return null
        if (incoming.referenceSha256 != outgoing.referenceSha256 || incoming.audioSha256 == outgoing.audioSha256 ||
            entry.estimatedOnsetNanos + entry.referenceDurationNanos >= cast.preparationAtNanos) return null
        val audible = outgoing.captureAtNanos + outgoing.queryOffsetNanos
        if (audio.fastEffects.any { it.estimatedOnsetNanos in start..end } || hasLivingHpAfter("PLAYER", appearance, audible, end) ||
            articles.any { row -> row.monotonicTimeNanos!! in start..end && when (val p = row.payload) {
                is ArchivedFastMoveUseObserved, is ArchivedObservationRestartedByUser, is ArchivedScreenIgnoredByUser,
                is ArchivedObservationSessionStoppedByUser, is ArchivedAttackIncoming, is ArchivedGetReadyWitnessed -> true
                is ArchivedSpeciesCheckMeasured -> p.reason == "SWITCH" && p.status == "OPENED"
                is ArchivedRawText -> isReplayConnectionInterruption(row) || p.value.contains(ENDING_CONFLICT)
                else -> false
            } }) return null
        // A complete, independently matched cry supplies its own onset. A sampled
        // impact phase corroborates the recipient even when the flash fell between frames.
        val whole = audio.terminalWholeCries.singleOrNull { it.estimatedOnsetNanos in start..end }
            ?.takeIf { it.speciesId == target.speciesId && it.estimatedOnsetNanos - start in 0..5*S &&
                kotlin.math.abs(it.estimatedOnsetNanos - cry.estimatedOnsetNanos) <= 10_000_000L }
        val full = whole?.let(::supportedFragment)?.takeIf { f ->
            f.referenceOffsetNanos == 0L && f.durationNanos == whole.referenceDurationNanos &&
                f.referenceSha256 == outgoing.referenceSha256 && f.articleId != incoming.articleId &&
                !hasLivingHpAfter("PLAYER", appearance, whole.estimatedOnsetNanos, end)
        }
        if (whole != null && full != null) {
            val at = whole.estimatedOnsetNanos
            val sampled = articles.firstOrNull { row ->
                val batch = row.payload as? ArchivedTerminalParticleObservations
                batch?.requestedRecipient == "PLAYER" && start in batch.phaseAtNanos..batch.sourceDeadlineNanos &&
                    batch.samples.any { it.sourceAtNanos in at..minOf(at + 2*S, end) }
            }
            val priorHp = articles.lastOrNull { row ->
                start - row.monotonicTimeNanos!! in 0..20*S && witnessedDamagedBar(row, "PLAYER", appearance)
            }
            if (sampled != null && priorHp != null) {
                return ReplayFinishingChargeAssociation("OPPONENT", actor.speciesName, appearanceAt("OPPONENT", start),
                    "PLAYER", target.speciesName, appearance, cast.moveName, start, at, at, null,
                    (cast.articleIds + banner.articleId).sorted(), listOf(badge.articleId, incoming.articleId,
                        outgoing.articleId, full.articleId, sampled.articleId, priorHp.articleId, result.articleId).distinct(),
                    listOf(shield.articleId), INCOMING_WHOLE_CRY, departedBy = ReplayTimeBound(at, full.articleId))
            }
        }
        if (end - start > 8*S || finalCharges.count { end - it.sourceAtNanos in 0..8*S } != 1) return null
        val live = articles.lastOrNull { row ->
            val bar = row.payload as? ArchivedActiveHpBarMeasured
            start - row.monotonicTimeNanos!! in 0..3*S && bar?.side == "PLAYER" && bar.fillColor == "RED" &&
                appearanceAt("PLAYER", row.monotonicTimeNanos) == appearance && hp.confirmsLiveHp(row)
        } ?: return null
        val flash = lights.filter { it.hasCore }.mapNotNull { byId[it.cropId] }.singleOrNull {
            it.monotonicTimeNanos!! - audible in 0..2*S } ?: return null
        val frame = flash.payload as? ArchivedCropCaptured ?: return null
        val clear = lights.filterNot { it.hasCore }.mapNotNull { byId[it.cropId] }.firstOrNull {
            val p = it.payload as? ArchivedCropCaptured
            it.monotonicTimeNanos!! in (flash.monotonicTimeNanos!! + 1)..minOf(end, flash.monotonicTimeNanos + 2*S) &&
                p != null && p.copy(artifactPath = frame.artifactPath, sha256 = frame.sha256, byteCount = frame.byteCount) == frame
        } ?: return null
        val phase = articles.firstOrNull { row ->
            val batch = row.payload as? ArchivedTerminalParticleObservations
            batch?.requestedRecipient == "PLAYER" && start in batch.phaseAtNanos..batch.sourceDeadlineNanos &&
                batch.samples.any { it.sourceAtNanos == flash.monotonicTimeNanos && it.sourceWidth == frame.sourceWidth &&
                    it.sourceHeight == frame.sourceHeight }
        } ?: return null
        val refs = listOf(badge.articleId, incoming.articleId, outgoing.articleId, live.articleId, phase.articleId,
            flash.articleId, clear.articleId, result.articleId) + badge.evidenceReferences.orEmpty().filter {
                byId[it]?.sourceId == "PLAYER_ACTIVE_SPECIES_TEXT_CAPTURE"
            }
        return ReplayFinishingChargeAssociation("OPPONENT", actor.speciesName, appearanceAt("OPPONENT", start),
            "PLAYER", target.speciesName, appearance, cast.moveName, start, audible, audible, null,
            (cast.articleIds + banner.articleId).sorted(), refs.distinct(), listOf(shield.articleId), INCOMING_CRY,
            departedBy = ReplayTimeBound(flash.monotonicTimeNanos!!, flash.articleId))
    }

    private fun supportedFragment(cry: ReplayRecoveredCry) = cry.supportedFragment(byId)

    private fun lastTerminalBall(side: String, appearance: Long, hit: Long, end: Long): ArchivedRealityArticle? {
        val counts = articles.mapNotNull { row ->
            if (row.sourceId != "${side}_POKE_BALLS_WITNESS") return@mapNotNull null
            val count = when (val p = row.payload) {
                is ArchivedPlayerPokeBallCountMeasured -> p.visibleCount.takeIf { side == "PLAYER" && p.maximumCount == 3 }
                is ArchivedOpponentBattleResourceCountMeasured -> p.visibleCount.takeIf {
                    side == "OPPONENT" && p.resource == "POKE_BALLS" && p.maximumCount == 3
                }
                else -> null
            }
            count?.takeIf { it in 0..3 && (row.confidence == null || reliable(row)) }?.let { row to it }
        }
        val (badge, count) = counts.lastOrNull { it.first.monotonicTimeNanos!! in appearance..hit } ?: return null
        if (count != 1 || counts.any { (row, n) ->
                row.monotonicTimeNanos!! in badge.monotonicTimeNanos!!..end &&
                    (n > 1 || (row.monotonicTimeNanos <= hit && n == 0))
            }) return null
        return badge
    }

    /** A confirmed loss plus a one-ball badge can identify the only recipient even if
     * there is no terminal damage frame. The landing remains a presentation estimate. */
    private fun lastRecipient(faint: ReplayKnockout): List<ReplayFinishingAttribution> {
        if (faint.side !in SIDES || faint.replacementAtNanos != null) return emptyList()
        val side = if (faint.side == "PLAYER") "OPPONENT" else "PLAYER"
        val end = faint.recordedAtNanos
        val knownResult = articles.mapNotNull { (it.payload as? ArchivedMatchEnded)?.result }.distinct()
        if ((if (faint.side == "PLAYER") "WIN" else "LOSS") in knownResult) return emptyList()
        val counts = articles.mapNotNull { a ->
            val count = when (val p = a.payload) {
                is ArchivedPlayerPokeBallCountMeasured -> p.visibleCount.takeIf { faint.side == "PLAYER" && p.maximumCount == 3 }
                is ArchivedOpponentBattleResourceCountMeasured -> p.visibleCount.takeIf {
                    faint.side == "OPPONENT" && p.resource == "POKE_BALLS" && p.maximumCount == 3 }
                else -> null
            }
            count?.takeIf { it in 0..3 && reliable(a) }?.let { a to it }
        }
        fun badgeFor(start: Long, landing: Long, ids: Set<String>): String? {
            if (end - landing !in 0..LAST_RECIPIENT_CONFIRMATION || start > landing ||
                appearanceAt(faint.side, start) != faint.appearanceAtNanos) return null
            val badge = counts.lastOrNull { it.first.monotonicTimeNanos!! <= start } ?: return null
            val at = badge.first.monotonicTimeNanos!!
            if (badge.second != 1 || counts.any { (a, n) ->
                    val t = a.monotonicTimeNanos!!
                    (t in at..landing && n != 1 && !(t == landing && n == 0)) ||
                        (t in landing..end && n > 1) || (t < at && n == 0)
                }) return null
            // An uncited later hit (including one from the supposed victim) or an
            // observation break makes the sequence incomplete. Publication order is irrelevant.
            if (claims.any { it.atNanos > landing && it.atNanos <= end && it.articleId !in ids } ||
                articles.any { it.monotonicTimeNanos!! in start until end &&
                    (it.payload is ArchivedMatchEnded || it.payload is ArchivedScreenIgnoredByUser ||
                        it.payload is ArchivedObservationRestartedByUser || it.payload is ArchivedObservationSessionStoppedByUser) })
                return null
            return badge.first.articleId
        }

        val fastLinks = fast.mapNotNull { cycle ->
            val use = cycle.witness
            if (use.side != side || !FastMoveUseEvidence.establishesUse(use.evidenceKinds)) return@mapNotNull null
            val sources = use.articleIds.mapNotNull(byId::get).filter { it.fastOccurrenceId() != null }
            if (sources.map { it.fastOccurrenceId() }.distinct().size != 1) return@mapNotNull null
            val source = sources.first()
            val at = source.monotonicTimeNanos!!
            val actor = actorAt(side, at) ?: return@mapNotNull null
            val owner = appearanceAt(side, at)
            if (sources.any { a ->
                    val p = a.payload as ArchivedFastMoveUseObserved
                    return@any !reliable(a) || p.attackingSide != side || (p.damagedSide in SIDES && p.damagedSide != faint.side) ||
                        p.attackerSpeciesName?.let { speciesKey(it) != speciesKey(actor.speciesName) } == true ||
                        p.appearanceId?.let { byId[it]?.monotonicTimeNanos?.let { t -> appearanceAt(side, t) != owner } } == true
                } || !sameExchange(side, owner, faint, cycle.startedAtNanos, cycle.impactAtNanos)) return@mapNotNull null
            val badge = badgeFor(at, cycle.impactAtNanos, use.articleIds) ?: return@mapNotNull null
            ReplayFinishingFastAssociation(side, actor.speciesName, faint.side, faint.speciesName, faint.appearanceAtNanos,
                use.moveName, cycle.impactAtNanos, at, end, use.articleIds.sorted(), emptyList(),
                (faint.sourceArticleIds + badge).distinct(), owner, basis = LAST_RECIPIENT_BASIS)
        }
        val chargeLinks = charges.mapNotNull { charge ->
            if (charge.side != side || !charge.completed || !charge.uniquelyOwned) return@mapNotNull null
            val proof = chargeEvidence.getValue(charge)
            if (proof.isEmpty()) return@mapNotNull null
            val owner = appearanceAt(side, charge.sourceAtNanos)
            val actor = actorAt(side, charge.sourceAtNanos) ?: return@mapNotNull null
            if (!sameExchange(side, owner, faint, charge.preparationAtNanos, charge.impactAtNanos)) return@mapNotNull null
            val ids = proof + charge.articleIds
            val badge = badgeFor(charge.sourceAtNanos, charge.impactAtNanos, ids) ?: return@mapNotNull null
            val shields = unshielded(charge, faint) ?: return@mapNotNull null
            ReplayFinishingChargeAssociation(side, actor.speciesName, owner, faint.side, faint.speciesName,
                faint.appearanceAtNanos, charge.moveName, charge.sourceAtNanos, end, charge.impactAtNanos, null,
                ids.sorted(), (faint.sourceArticleIds + badge).distinct(), shields, LAST_RECIPIENT_BASIS)
        }
        return fastLinks + chargeLinks
    }

    /** A named charge can finish an independently resolved non-final faint without an EMPTY reading.
     * The damage-color frame corroborates the exchange; the sided repeat cry estimates departure,
     * not an exact damage frame. This path never creates a faint or a measured reception. */
    fun countChargeWithDeparture(knockouts: List<ReplayKnockout>): List<ReplayFinishingChargeAssociation> =
        knockouts.mapNotNull { countChargeWithDeparture(it) }

    // The same positive evidence is required. Only missing shield testimony can
    // downgrade this path to a display-only suggestion; contradictions still veto it.
    fun countChargeGuess(ko: ReplayKnockout): ReplayFinishingGuess? {
        var guess: ReplayFinishingGuess? = null
        countChargeWithDeparture(ko) { guess = it }
        return guess
    }

    private fun countChargeWithDeparture(ko: ReplayKnockout,
        onGuess: ((ReplayFinishingGuess) -> Unit)? = null): ReplayFinishingChargeAssociation? = run {
            val replacement = ko.replacementAtNanos ?: return@run null
            val remaining = ko.verifiedPokeBallsAfter ?: return@run null
            if (ko.side != "OPPONENT" || ko.basis != ReplayTeamLossProjection.BASIS ||
                remaining !in 1..2) return@run null
            val boundary = minOf(replacement, ko.recordedAtNanos)
            val faintIds = ko.sourceArticleIds.mapNotNull(byId::get)
            val count = faintIds.singleOrNull {
                val p = it.payload as? ArchivedOpponentBattleResourceCountMeasured
                it.sourceId == "OPPONENT_POKE_BALLS_WITNESS" && it.monotonicTimeNanos == ko.recordedAtNanos &&
                    p?.resource == "POKE_BALLS" && p.visibleCount == remaining && p.maximumCount == 3
            } ?: return@run null
            val priorCount = faintIds.lastOrNull {
                val p = it.payload as? ArchivedOpponentBattleResourceCountMeasured
                it.sourceId == "OPPONENT_POKE_BALLS_WITNESS" && it.monotonicTimeNanos!! < ko.recordedAtNanos &&
                    p?.resource == "POKE_BALLS" && p.visibleCount == remaining + 1 && p.maximumCount == 3
            } ?: return@run null
            val cast = charges.singleOrNull {
                it.side == "PLAYER" && it.completed && it.uniquelyOwned && it.moveName != null &&
                    boundary - it.sourceAtNanos in 1..5 * S
            } ?: return@run null
            val user = actorAt(cast.side, cast.sourceAtNanos)?.takeUnless { it.isFainted } ?: return@run null
            val owner = appearanceAt(cast.side, cast.sourceAtNanos)
            val target = actorAt(ko.side, cast.sourceAtNanos) ?: return@run null
            if (target.speciesId == null || user.speciesId == null || target.speciesId == user.speciesId ||
                !sameExchange(cast.side, owner, ko, cast.preparationAtNanos, cast.sourceAtNanos) ||
                nextAppearance(ko.side, cast.sourceAtNanos) != replacement) return@run null
            val completion = articles.singleOrNull {
                val p = it.payload as? ArchivedRawText
                it.sourceId == "ANNOUNCEMENT_WITNESS" && it.monotonicTimeNanos == cast.sourceAtNanos &&
                    it.articleId in chargeEvidence.getValue(cast) &&
                    p?.value?.trim()?.trimEnd('!', '.', ',')?.equals("${user.speciesName} used ${cast.moveName}", true) == true
            } ?: return@run null
            val repeat = articles.singleOrNull {
                val p = it.payload as? ArchivedRepeatCryDepartureCandidate
                it.sourceId == "REPEAT_CRY_DEPARTURE_WITNESS" &&
                    it.monotonicTimeNanos!! in (cast.sourceAtNanos + 1)..minOf(boundary - 1, cast.sourceAtNanos + 2_500_000_000L) &&
                    p?.side == ko.side && p.speciesId == target.speciesId &&
                    p.possibleAppearanceIds.distinct().singleOrNull() in ko.sourceArticleIds
            } ?: return@run null
            val repeatPayload = repeat.payload as ArchivedRepeatCryDepartureCandidate
            val cries = repeatPayload.cryOccurrenceIds.distinct().mapNotNull(byId::get).sortedBy { it.monotonicTimeNanos }
            if (cries.size != 2 || cries.last().monotonicTimeNanos != repeat.monotonicTimeNanos ||
                cries.any { it.sourceId != "LOCALIZED_BATTLE_CRY_WITNESS" }) return@run null
            val sounds = cries.map { it.payload as? ArchivedBattleCryLocalized ?: return@run null }
            val cryAt = repeat.monotonicTimeNanos!!
            val initialCry = cries.first().monotonicTimeNanos!!
            val firstAppearance = repeatPayload.possibleAppearanceIds.singleOrNull()?.let(byId::get)
            val firstName = firstAppearance?.payload as? ArchivedActivePokemonSpeciesWitnessed
            // During a count transition the presentation track can temporarily
            // hide a name. The exact earlier entry can still locate its first cry.
            val openingCryOwned = recipientPresent(ko, initialCry, cryAt) ||
                (firstName?.side == ko.side && firstName.speciesId == target.speciesId &&
                    firstAppearance.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" &&
                    firstName.ocrMatchBasis?.startsWith("EXACT") == true && reliable(firstAppearance) &&
                    initialCry - firstAppearance.monotonicTimeNanos!! in 0..2 * S &&
                    articles.none { row ->
                        val other = row.payload as? ArchivedActivePokemonSpeciesWitnessed
                        row.monotonicTimeNanos!! in firstAppearance.monotonicTimeNanos..initialCry &&
                            other?.side == ko.side && other.speciesId != firstName.speciesId
                    })
            if (sounds.any { it.speciesId != target.speciesId || it.durationNanos <= 0 || it.referenceSha256.isBlank() ||
                    it.correlation !in .50f..1f } || sounds.last().correlation < .75f ||
                sounds.first().referenceSha256 != sounds.last().referenceSha256 ||
                cries.first().monotonicTimeNanos!! + sounds.first().durationNanos >= cast.sourceAtNanos ||
                !openingCryOwned) return@run null
            if (replacement - cryAt > 12 * S ||
                !sameExchange(cast.side, owner, ko, cast.sourceAtNanos, cryAt)) return@run null

            // The count and distinct replacement already establish a faint.
            // Use either a verified empty frame or centered physical damage as
            // the impact corroborator, without retiming the reader's Articles.
            val damage = articles.firstOrNull {
                val p = it.payload as? ArchivedCompleteHpBarObserved ?: return@firstOrNull false
                val at = it.monotonicTimeNanos!!
                it.sourceId == "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS" && p.side == ko.side &&
                    at in maxOf(cast.sourceAtNanos, cryAt - 800_000_000L)..minOf(boundary - 1, cryAt + 800_000_000L) &&
                    belongsToAppearance(p, at, ko.appearanceAtNanos) &&
                    qualifiedCenteredDamage(p.barLeft, p.barTop, p.barRight, p.barBottom, p.sourceWidth, p.sourceHeight,
                        p.interiorColumns, p.liveColumns, p.damageColumns, p.status, it.confidence) &&
                    profiles[p.side to at].orEmpty().singleOrNull() == it
            }
            val empty = articles.asSequence().filter {
                val p = it.payload as? ArchivedCompleteHpBarObserved
                it.monotonicTimeNanos!! in cryAt until minOf(boundary, cryAt + S) &&
                    p?.side == ko.side && p.status == "VISIBLE_EMPTY"
            }.map { qualifiedEmpty(ko.side, it.monotonicTimeNanos!!, ko.appearanceAtNanos) }
                .firstOrNull { it.isNotEmpty() }.orEmpty()
            if (damage == null && empty.isEmpty()) return@run null
            val end = articles.firstOrNull { it.payload is ArchivedMatchEnded && it.monotonicTimeNanos!! > ko.recordedAtNanos }
                ?.monotonicTimeNanos ?: return@run null
            if (hasLivingHpAfter(ko.side, ko.appearanceAtNanos, cryAt, end, ko.replacementHpArticleIds) ||
                blocked(cast, ko.side, replacement - 1) ||
                articles.any {
                    val at = it.monotonicTimeNanos!!
                    at in cast.preparationAtNanos until boundary &&
                        (isReplayConnectionInterruption(it) ||
                            (it.payload as? ArchivedFastMoveUseObserved)?.attackingSide?.let { side -> side != ko.side } == true ||
                            it.payload is ArchivedObservationRestartedByUser || it.payload is ArchivedScreenIgnoredByUser ||
                            it.payload is ArchivedObservationSessionStoppedByUser)
                }) return@run null

            // If the next shield count comes back late, it must precede any other
            // completed charge. Shield counts cannot replenish in this battle.
            val nextCharge = charges.filter { it.completed && it.sourceAtNanos > cast.sourceAtNanos }
                .minOfOrNull { it.sourceAtNanos } ?: end
            if (nextCharge <= boundary) return@run null
            val shieldLimit = minOf(end, boundary + 12 * S, nextCharge - 1)
            val shields = shieldReadings(ko.side, maxOf(ko.appearanceAtNanos, cast.sourceAtNanos - 24 * S), shieldLimit)
            val before = shields.lastOrNull { it.first < cast.sourceAtNanos }
            val after = shields.firstOrNull { it.first >= cryAt }
            if (shields.map { it.second }.distinct().size > 1) return@run null
            if (before == null || (before.second != 0 && after == null)) {
                if (onGuess != null &&
                    charges.none { it != cast && it.completed && it.side == cast.side &&
                        (it.sourceAtNanos in cast.preparationAtNanos..cryAt || it.impactAtNanos in cast.sourceAtNanos..cryAt) } &&
                    fast.none { it.witness.side == cast.side && it.impactAtNanos in cast.sourceAtNanos..cryAt &&
                        FastMoveUseEvidence.establishesUse(it.witness.evidenceKinds) }) {
                    val entries = buildList {
                        add(ReplayDecisionEntry(cast.sourceAtNanos, "${user.speciesName} used ${cast.moveName} · announcement",
                            listOf(completion.articleId)))
                        damage?.let {
                            val p = it.payload as ArchivedCompleteHpBarObserved
                            add(ReplayDecisionEntry(it.monotonicTimeNanos!!,
                                "${p.damageColumns}/${p.interiorColumns} orange damage columns · exact impact not measured",
                                listOf(it.articleId)))
                        }
                        if (empty.isNotEmpty()) {
                            val sample = byId.getValue(empty.first())
                            add(ReplayDecisionEntry(sample.monotonicTimeNanos!!, "Verified empty HP bar", empty))
                        }
                        add(ReplayDecisionEntry(cryAt, "${ko.speciesName} departure cry", listOf(repeat.articleId, cries.last().articleId)))
                        add(ReplayDecisionEntry(count.monotonicTimeNanos!!, "Opponent team count ${remaining + 1} → $remaining",
                            listOf(priorCount.articleId, count.articleId)))
                        for ((at, n, id) in shields) {
                            add(ReplayDecisionEntry(at, "$n opponent shields read", listOf(id)))
                        }
                        add(ReplayDecisionEntry(cryAt, if (before == null && after == null)
                            "Shield readings missing for this exchange" else if (before == null)
                            "Shield reading missing before the move" else "Shield reading missing after the move", emptyList()))
                    }
                    onGuess(ReplayFinishingGuess(requireNotNull(cast.moveName), user.speciesName, cast.side, entries))
                }
                return@run null
            }

            val onset = ReplayTimeBound(cryAt, cries.last().articleId)
            ReplayFinishingChargeAssociation(cast.side, user.speciesName, owner, ko.side, ko.speciesName,
                ko.appearanceAtNanos, cast.moveName, cast.sourceAtNanos, ko.recordedAtNanos,
                cryAt, replacement, (cast.articleIds + completion.articleId).sorted(), ko.sourceArticleIds,
                listOfNotNull(before.third, after?.third).distinct(), COUNT_CHARGE_DEPARTURE,
                impactSupportArticleIds = listOf(count.articleId, priorCount.articleId, repeat.articleId,
                    cries.first().articleId, cries.last().articleId) + listOfNotNull(damage?.articleId) + empty,
                departedBy = onset)
        }

    /** Preparation custody and an empty-looking outline corroborate a count-resolved loss.
     * An uncertain interior cannot supply a measured reception through this path.
     */
    fun countImpactSupport(charge: ReplayFinishingChargeCandidate, faint: ReplayKnockout): List<String> {
        if (charge.side != "PLAYER") return emptyList()
        val gradeCrops = charge.articleIds.mapNotNull(byId::get).filter { cue ->
            replayQteProgressGrade(cue) != null && cue.monotonicTimeNanos!! in
                charge.preparationAtNanos..charge.sourceAtNanos
        }.flatMap { cue ->
            (cue.predecessorIds + cue.evidenceReferences.orEmpty()).mapNotNull(byId::get).filter { crop ->
                (crop.payload as? ArchivedCropCaptured)?.cropName == "QteProgressTextCrop" &&
                    crop.monotonicTimeNanos == cue.monotonicTimeNanos
            }.map { it.articleId }
        }.toSet()
        if (gradeCrops.isEmpty()) return emptyList()
        val owner = appearanceAt(charge.side, charge.sourceAtNanos)
        for (sample in articles) {
            val at = sample.monotonicTimeNanos!!
            if (sample.sourceId != "CHARGED_IMPACT_${faint.side}_HP_BAR_FRAME_WITNESS" ||
                at !in charge.sourceAtNanos..minOf(charge.impactAtNanos, charge.sourceAtNanos + MAX_CHARGE_IMPACT) ||
                !sameExchange(charge.side, owner, faint, at, at)) continue
            val cropIds = (sample.predecessorIds + sample.evidenceReferences.orEmpty()).filter { it in gradeCrops }
            if (cropIds.isEmpty()) continue
            val outline = matchingEmptyFrame(faint.side, at, faint.appearanceAtNanos, requireResolvedInterior = false)
            if (sample.articleId !in outline) continue
            val replacement = faint.replacementAtNanos ?: return emptyList()
            if (articles.any { later ->
                    val time = later.monotonicTimeNanos!!
                    time in at until replacement && when (val p = later.payload) {
                        is ArchivedActiveHpBarMeasured -> p.side == faint.side && hp.confirmsLiveHp(later)
                        is ArchivedCompleteHpBarObserved -> p.side == faint.side && p.liveColumns > 0 &&
                            p.status == "LIVE_COLOR" && reliable(later) && complete(p) &&
                            belongsToAppearance(p, time, faint.appearanceAtNanos)
                        else -> false
                    }
                }) return emptyList()
            return (outline + cropIds).distinct().sorted()
        }
        return emptyList()
    }

    private fun cryImpact(faint: ReplayKnockout): ArchivedRealityArticle? {
        if (!DepartureCryFaint.isBasis(faint.basis)) return null
        return faint.sourceArticleIds.mapNotNull(byId::get).singleOrNull { row ->
            val bar = row.payload as? ArchivedCompleteHpBarObserved
            bar?.side == faint.side && bar.status in setOf("DAMAGE_COLOR", "SUSTAINED_DAMAGE_COLOR")
        }
    }

    private fun directFast(faint: ReplayKnockout, cycle: ReplayFastMoveCycle): ReplayFinishingFastAssociation? {
        val use = cycle.witness
        if (!opposes(use.side, faint.side) || "HP_DAMAGE_TICK" !in use.evidenceKinds ||
            !FastMoveUseEvidence.establishesUse(use.evidenceKinds)) return null
        val occurrences = use.articleIds.mapNotNull(byId::get).filter { it.fastOccurrenceId() != null }
            .sortedWith(compareBy<ArchivedRealityArticle> { it.monotonicTimeNanos }.thenBy { it.articleId })
        if (occurrences.mapNotNull { it.fastOccurrenceId() }.distinct().size != 1) return null
        val occurrence = occurrences.first()
        val at = occurrence.monotonicTimeNanos!!
        val attacker = actorAt(use.side, at) ?: return null
        val owner = appearanceAt(use.side, at)
        if (occurrences.any {
                val p = it.payload as ArchivedFastMoveUseObserved
                p.attackingSide != use.side || p.damagedSide != faint.side ||
                    p.attackerSpeciesName?.let { name -> speciesKey(name) != speciesKey(attacker.speciesName) } == true ||
                    p.appearanceId?.let { id -> byId[id]?.let { identity ->
                        val witness = identity.payload as? ArchivedActivePokemonSpeciesWitnessed
                        identity.monotonicTimeNanos!! > at || appearanceAt(use.side, identity.monotonicTimeNanos) != owner ||
                            (witness != null && witness.side != use.side)
                    } } == true
            }) return null
        val orange = cryImpact(faint)
        val receipt = occurrences.flatMap { it.predecessorIds + it.evidenceReferences.orEmpty() }
            .distinct().mapNotNull(byId::get).filter { a ->
                val p = a.payload as? ArchivedActiveHpBarDamageTickMeasured ?: return@filter false
                val time = a.monotonicTimeNanos!!
                p.damagedSide == faint.side && p.beforeFraction in Float.MIN_VALUE..1f &&
                    p.afterFraction == 0f && p.lostFraction in Float.MIN_VALUE..1f &&
                    time in (at - HP_CONFIRMATION_TAIL)..(at + HP_CONFIRMATION_TAIL) &&
                    faint.recordedAtNanos - time in 0..MAX_FAINT_CONFIRMATION &&
                    recipientPresent(faint, at, time) && reliable(a) &&
                    hp.acceptsSingleHit(a) && (orange?.monotonicTimeNanos == time || qualifiedEmpty(faint.side, time, faint.appearanceAtNanos).isNotEmpty())
            }.singleOrNull() ?: return null
        val time = receipt.monotonicTimeNanos!!
        if (cycle.impactAtNanos > faint.recordedAtNanos ||
            owner == Long.MIN_VALUE || appearanceAt(use.side, cycle.startedAtNanos) != owner ||
            !recipientPresent(faint, cycle.startedAtNanos, cycle.impactAtNanos)) return null
        return ReplayFinishingFastAssociation(use.side, attacker.speciesName, faint.side, faint.speciesName,
            faint.appearanceAtNanos, use.moveName, time, at, faint.recordedAtNanos,
            use.articleIds.sorted(), emptyList(), faint.sourceArticleIds.sorted(), owner,
            ReplayFinishingReception(time, listOfNotNull(receipt.articleId, orange?.articleId) + qualifiedEmpty(faint.side, time, faint.appearanceAtNanos)),
            if (orange?.monotonicTimeNanos == time && appearanceAt(use.side, time) == owner)
                DepartureCryFaint.IMPACT else LiveFinishingHitResolver.DIRECT_FAST)
    }

    /** Once the departure cry has independently established a last-active faint, a
     * centered damage trail can connect it to a completed charge. The bar may still
     * contain live pixels. Only the cry bounds the estimated landing. */
    private fun chargeBeforeLastCry(faint: ReplayKnockout, charge: ReplayFinishingChargeCandidate): ReplayFinishingChargeAssociation? {
        val start = charge.sourceAtNanos
        val end = faint.recordedAtNanos
        if (faint.basis != DepartureCryFaint.LAST || faint.replacementAtNanos != null ||
            !charge.completed || !charge.uniquelyOwned || charge.moveName == null ||
            !opposes(charge.side, faint.side) || end - start !in -ANNOUNCEMENT_OVERLAP..LAST_RECIPIENT_CONFIRMATION ||
            charge.preparationAtNanos > end ||
            blocked(charge, faint.side, end)) return null
        val proof = chargeEvidence.getValue(charge)
        if (proof.isEmpty()) return null
        val owner = appearanceAt(charge.side, start)
        val actor = actorAt(charge.side, start) ?: return null
        if (!sameExchange(charge.side, owner, faint, start, end)) return null
        val badge = lastTerminalBall(faint.side, faint.appearanceAtNanos, start, end) ?: return null
        // The live tracker can retain the old appearance ID across a replacement.
        // Re-establish the recipient from its last-ball badge and a fresh ordinary bar
        // before accepting a centered orange impact inside the same charge and cry.
        val liveBefore = articles.lastOrNull { row ->
            val at = row.monotonicTimeNanos!!
            val ordinary = row.payload as? ArchivedActiveHpBarMeasured
            at in maxOf(badge.monotonicTimeNanos!!, start - 10 * S) until start &&
                appearanceAt(faint.side, at) == faint.appearanceAtNanos &&
                (((row.payload as? ArchivedCompleteHpBarObserved)?.side == faint.side && hp.corroboratedLiveProfile(row)) ||
                    (ordinary?.side == faint.side && ordinary.filledFraction > 0f && hp.confirmsLiveHp(row)))
        }
        fun centeredImpact(row: ArchivedRealityArticle): Boolean {
            val bar = row.payload as? ArchivedCompleteHpBarObserved ?: return false
            return row.monotonicTimeNanos!! in start until end &&
                row.sourceId == "COMPLETE_${faint.side}_HP_BAR_FRAME_WITNESS" && bar.side == faint.side &&
                bar.damageColumns >= 3 && kotlin.math.abs(bar.barLeft + bar.barRight - bar.sourceWidth) <= bar.sourceWidth / 12
        }
        val orangeOnly = articles.firstOrNull { row ->
            val bar = row.payload as? ArchivedCompleteHpBarObserved
            (liveBefore != null || row.articleId in faint.sourceArticleIds) &&
                bar != null && centeredImpact(row) && reliable(row) && ReplaySliverExchange.whole(bar, faint.side) &&
                bar.liveColumns == 0 && bar.unmaskedUncertainColumns == 0 &&
                bar.status in setOf("DAMAGE_COLOR", "SUSTAINED_DAMAGE_COLOR")
        }
        val trail = orangeOnly ?: articles.lastOrNull { row ->
            centeredImpact(row) && witnessedDamagedBar(row, faint.side, faint.appearanceAtNanos)
        }
        val support = trail?.let { listOfNotNull(it.articleId, liveBefore?.articleId?.takeIf { orangeOnly != null }) } ?: run {
            // The impact sampler can miss the camera transition. Require an earlier
            // ordinary damaged bar and an independent re-match to the saved audio.
            val prior = articles.lastOrNull { row ->
                val time = row.monotonicTimeNanos!!
                if (time !in (start - 10 * S) until minOf(start, end)) return@lastOrNull false
                val bar = row.payload as? ArchivedActiveHpBarMeasured
                witnessedDamagedBar(row, faint.side, faint.appearanceAtNanos) ||
                    (bar?.side == faint.side && bar.filledFraction < 1f &&
                        appearanceAt(faint.side, time) == faint.appearanceAtNanos && hp.confirmsLiveHp(row))
            } ?: return null
            val target = actorAt(faint.side, start) ?: return null
            val cry = recoveredCries.filter { it.speciesId == target.speciesId &&
                kotlin.math.abs(it.estimatedOnsetNanos - end) <= 100_000_000L }.distinct().singleOrNull() ?: return null
            val fragment = supportedFragment(cry) ?: return null
            listOf(prior.articleId, fragment.articleId)
        }
        val after = trail?.monotonicTimeNanos ?: start
        if (hasLivingHpAfter(faint.side, faint.appearanceAtNanos, after + 1, end)) return null
        return ReplayFinishingChargeAssociation(charge.side, actor.speciesName, owner, faint.side,
            faint.speciesName, faint.appearanceAtNanos, charge.moveName, start, end, end, null,
            (charge.articleIds + proof).sorted(), (faint.sourceArticleIds + badge.articleId).distinct(),
            emptyList(), if (trail != null) "CHARGED_DAMAGE_TRAIL_AND_LAST_DEPARTURE_CRY"
            else CHARGE_AND_REVIEWED_CRY, impactSupportArticleIds = support)
    }

    /** An uncatalogued name proves a release. A separate, source-tagged HP sequence can prove its outcome. */
    private fun phaseLinkedDepletion(
        faint: ReplayKnockout, charge: ReplayFinishingChargeCandidate,
    ): ReplayFinishingChargeAssociation? {
        val releaseAt = charge.sourceAtNanos
        val faintAt = faint.recordedAtNanos
        if (!charge.phaseLinkedDamageRequired || !charge.completed || charge.moveName == null ||
            charge.side != "OPPONENT" || faint.side != "PLAYER" ||
            faintAt - releaseAt !in 1..MAX_FAINT_CONFIRMATION || blocked(charge, faint.side, faintAt)) return null
        val release = charge.articleIds.mapNotNull(byId::get).singleOrNull {
            it.monotonicTimeNanos == releaseAt && it.sourceId == "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS" &&
                it.payload == ArchivedChargeMoveUsedAnnounced
        } ?: return null
        val countFaint = articles.singleOrNull {
            val evidence = it.payload as? ArchivedActivePokemonFaintedWitnessed
            it.monotonicTimeNanos == faintAt && it.sourceId == "PLAYER_POKEMON_FAINT_WITNESS" && reliable(it) &&
                evidence?.side == faint.side && evidence.basis == "PLAYER_POKE_BALL_COUNT_DECREASE" &&
                evidence.speciesName?.let(::speciesKey) == speciesKey(faint.speciesName)
        } ?: return null
        val ballCounts = ReplayUncataloguedChargeBanner.linked(countFaint).mapNotNull(byId::get).filter {
            it.sourceId == "PLAYER_POKE_BALLS_WITNESS" && (it.payload as? ArchivedPlayerPokeBallCountMeasured)?.let { count ->
                count.maximumCount == 3 && count.visibleCount in 1..3
            } == true
        }.sortedBy { it.monotonicTimeNanos }
        val beforeBalls = ballCounts.lastOrNull { it.monotonicTimeNanos!! < releaseAt } ?: return null
        val afterBalls = ballCounts.singleOrNull { it.monotonicTimeNanos == faintAt } ?: return null
        if (beforeBalls.articleId !in faint.sourceArticleIds || afterBalls.articleId !in faint.sourceArticleIds ||
            (afterBalls.payload as ArchivedPlayerPokeBallCountMeasured).visibleCount !=
            (beforeBalls.payload as ArchivedPlayerPokeBallCountMeasured).visibleCount - 1) return null

        val phase = articles.mapNotNull { row ->
            val batch = row.payload as? ArchivedTerminalParticleObservations ?: return@mapNotNull null
            val ids = ReplayUncataloguedChargeBanner.linked(row)
            if (row.sourceId != "TERMINAL_PARTICLE_WITNESS" || batch.requestedRecipient != faint.side ||
                releaseAt - batch.phaseAtNanos !in 0..12 * S || batch.sourceDeadlineNanos < faintAt ||
                release.articleId !in ids || row.monotonicTimeNanos!! !in releaseAt..batch.sourceDeadlineNanos) return@mapNotNull null
            ids.mapNotNull(byId::get).singleOrNull { it.monotonicTimeNanos == batch.phaseAtNanos &&
                it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" && (it.payload as? ArchivedCropCaptured)?.cropName == "AnnouncementCrop"
            }?.let { it to row }
        }.groupBy { it.first.articleId }.values.singleOrNull()?.firstOrNull() ?: return null
        val phaseAt = requireNotNull(phase.first.monotonicTimeNanos)
        val owner = appearanceAt(charge.side, releaseAt)
        val attacker = actorAt(charge.side, releaseAt)?.takeUnless { it.isFainted } ?: return null
        val impactWindow = releaseAt..minOf(faintAt, releaseAt + MAX_CHARGE_IMPACT)
        fun frames(window: LongRange) = articles.asSequence().filter { row ->
            row.monotonicTimeNanos!! in window && row.sourceId == "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS" && reliable(row) &&
                (row.payload as? ArchivedCompleteHpBarObserved)?.let {
                    it.side == faint.side && it.appearanceStartedAtNanos != null && complete(it) &&
                        belongsToAppearance(it, row.monotonicTimeNanos, faint.appearanceAtNanos)
                } == true
        }
        val live = frames(phaseAt until releaseAt).lastOrNull {
            val hp = it.payload as ArchivedCompleteHpBarObserved
            hp.status == "LIVE_COLOR" && hp.liveColumns in 1 until hp.interiorColumns && hp.damageColumns == 0 &&
                hp.unmaskedUncertainColumns?.let { pixels -> pixels in 0..2 } == true
        } ?: return null
        val liveBar = live.payload as ArchivedCompleteHpBarObserved
        val orange = frames(impactWindow).firstOrNull {
            val hp = it.payload as ArchivedCompleteHpBarObserved
            phase.first.articleId in ReplayUncataloguedChargeBanner.linked(it) && hp.status == "DAMAGE_COLOR" &&
                hp.liveColumns == 0 && hp.damageColumns > 0 && hp.unmaskedUncertainColumns == 0 &&
                kotlin.math.abs(hp.damageColumns.toFloat() / hp.interiorColumns - liveBar.liveColumns.toFloat() / liveBar.interiorColumns) <=
                    3f / hp.interiorColumns
        } ?: return null
        val orangeAt = requireNotNull(orange.monotonicTimeNanos)
        val empty = frames((orangeAt + 1)..impactWindow.last).firstNotNullOfOrNull { row ->
            val hp = row.payload as ArchivedCompleteHpBarObserved
            val time = requireNotNull(row.monotonicTimeNanos)
            if (hp.unmaskedUncertainColumns?.let { it in 0..2 } != true) return@firstNotNullOfOrNull null
            val evidence = matchingEmptyFrame(faint.side, time, faint.appearanceAtNanos, requireResolvedInterior = false)
            evidence.takeIf { row.articleId in it && it.all { id ->
                byId[id]?.let { phase.first.articleId in ReplayUncataloguedChargeBanner.linked(it) } == true
            } }
        } ?: return null
        if (!sameExchange(charge.side, owner, faint, phaseAt, orangeAt) ||
            hasLivingHpAfter(faint.side, faint.appearanceAtNanos, orangeAt, faintAt, faint.replacementHpArticleIds) ||
            articles.any { row -> row.monotonicTimeNanos!! in (releaseAt + 1)..faintAt &&
                (isReplayAttackIncomingCue(row) || isReplayPlayerChargeCue(row) || isReplayConnectionInterruption(row)) }) return null
        val shields = shieldReadings(faint.side, faint.appearanceAtNanos, faintAt)
        val before = shields.lastOrNull { it.first <= releaseAt } ?: return null
        val after = shields.filter { it.first > releaseAt }
        if (after.isEmpty() || after.any { it.second != before.second }) return null

        val support = listOf(live.articleId, orange.articleId, phase.first.articleId, phase.second.articleId,
            beforeBalls.articleId, afterBalls.articleId) + empty
        return ReplayFinishingChargeAssociation(charge.side, attacker.speciesName, owner,
            faint.side, faint.speciesName, faint.appearanceAtNanos, charge.moveName, releaseAt, faintAt,
            orangeAt, faint.replacementAtNanos, charge.articleIds.sorted(), (faint.sourceArticleIds + countFaint.articleId).distinct().sorted(),
            (listOf(before) + after).map { it.third }, PHASE_LINKED_DEPLETION, impactSupportArticleIds = support)
    }

    private fun directCharge(faint: ReplayKnockout, charge: ReplayFinishingChargeCandidate): ReplayFinishingChargeAssociation? {
        if (!charge.completed || !charge.uniquelyOwned || !opposes(charge.side, faint.side) ||
            faint.recordedAtNanos - charge.sourceAtNanos !in 0..MAX_FAINT_CONFIRMATION) return null
        val attacker = actorAt(charge.side, charge.sourceAtNanos) ?: return null
        val owner = appearanceAt(charge.side, charge.sourceAtNanos)
        if (!sameExchange(charge.side, owner, faint, charge.preparationAtNanos, charge.sourceAtNanos)) return null
        val ids = chargeEvidence.getValue(charge)
        val completionIds = ids.mapNotNull(byId::get)
        if (completionIds.isEmpty() || completionIds.any { a ->
                when (val p = a.payload) {
                    is ArchivedChargedMoveEnergySpent -> p.side != charge.side ||
                        speciesKey(p.speciesName) != speciesKey(attacker.speciesName) ||
                        (charge.moveName != null && p.moveName != charge.moveName)
                    is ArchivedRawText -> USED_MOVE.matchEntire(p.value.trim())?.groupValues?.get(1)?.let {
                        speciesKey(it) != speciesKey(attacker.speciesName)
                    } == true
                    else -> false
                }
            }) return null
        val terminal = faint.basis in setOf(TerminalChargedFaintResolver.BASIS, ReplayTerminalEmptyCharge.BASIS) &&
            faint.sourceArticleIds.any { it in ids }
        val settledEmpty = faint.basis == ReplayTerminalEmptyCharge.BASIS
        if (settledEmpty && blocked(charge, faint.side, faint.recordedAtNanos)) return null
        val orange = cryImpact(faint)?.takeIf { it.monotonicTimeNanos!! - charge.sourceAtNanos in 0..MAX_CHARGE_IMPACT }
        val shieldProof = unshielded(charge, faint) ?: orange?.let {
            shieldReadings(faint.side, Long.MIN_VALUE, charge.sourceAtNanos).lastOrNull()
                ?.takeIf { count -> count.second == 0 }?.let { count -> listOf(count.third) }
        }
        if (!terminal && shieldProof == null) return null
        val measurements = articles.filter { a ->
            val time = a.monotonicTimeNanos!!
            a.sourceId == "CHARGED_IMPACT_${faint.side}_HP_BAR_FRAME_WITNESS" &&
                time in charge.sourceAtNanos..(charge.sourceAtNanos + MAX_CHARGE_IMPACT) &&
                faint.recordedAtNanos - time in 0..MAX_FAINT_CONFIRMATION &&
                recipientPresent(faint, charge.sourceAtNanos, time) &&
                // A preparation cue can span multiple phases; match the completed use itself.
                (a.evidenceReferences.orEmpty() + a.predecessorIds).any { it in ids } &&
                a.articleId in qualifiedEmpty(faint.side, time, faint.appearanceAtNanos)
        }
        val measured = measurements.firstOrNull()
        val linkedOrange = orange?.takeIf { sameExchange(charge.side, owner, faint, charge.sourceAtNanos, it.monotonicTimeNanos!!) }
        if (measured == null && !terminal && linkedOrange == null) return null
        val receipt = linkedOrange?.let { ReplayFinishingReception(it.monotonicTimeNanos!!, listOf(it.articleId)) } ?: measured?.let {
            val time = it.monotonicTimeNanos!!
            ReplayFinishingReception(time, qualifiedEmpty(faint.side, time, faint.appearanceAtNanos))
        }
        val orangeSupport = if (settledEmpty) faint.sourceArticleIds.mapNotNull(byId::get).singleOrNull {
            val hp = it.payload as? ArchivedCompleteHpBarObserved
            hp?.side == faint.side && hp.damageColumns > 0 && it.monotonicTimeNanos!! in charge.sourceAtNanos..faint.recordedAtNanos
        } ?: return null else null
        val landing = receipt?.atNanos ?: orangeSupport?.monotonicTimeNanos ?: faint.presentationAtNanos
        if (landing < charge.preparationAtNanos ||
            !recipientPresent(faint, charge.preparationAtNanos, landing) ||
            (measured == null && appearanceAt(charge.side, landing) != owner)) return null
        return ReplayFinishingChargeAssociation(charge.side, attacker.speciesName, owner,
            faint.side, faint.speciesName, faint.appearanceAtNanos, charge.moveName, charge.sourceAtNanos,
            faint.recordedAtNanos, landing, faint.replacementAtNanos, (charge.articleIds + ids).sorted(),
            faint.sourceArticleIds.sorted(), shieldProof.orEmpty(),
            if (settledEmpty) ReplayTerminalEmptyCharge.BASIS else if (linkedOrange != null) DepartureCryFaint.IMPACT
            else if (receipt == null) TerminalChargedFaintResolver.BASIS else LiveFinishingHitResolver.PHASE_CHARGE,
            receipt, impactSupportArticleIds = listOfNotNull(orangeSupport?.articleId))
    }

    fun witnessedDamagedBar(row: ArchivedRealityArticle, side: String, appearance: Long): Boolean {
        val at = row.monotonicTimeNanos ?: return false
        if (appearanceAt(side, at) != appearance) return false
        val p = row.payload as? ArchivedCompleteHpBarObserved ?: return false
        return p.side == side && p.status == "LIVE_COLOR" && p.liveColumns in 1 until p.interiorColumns &&
            reliable(row) && complete(p) && belongsToAppearance(p, at, appearance)
    }

    private fun reassignedHp(a: ArchivedRealityArticle, side: String, replacementHpIds: Set<String>): Boolean {
        if (replacementHpIds.isEmpty()) return false
        if (a.articleId in replacementHpIds) return true
        val whole = a.payload as? ArchivedCompleteHpBarObserved ?: return false
        if (whole.side != side || a.sourceId != "COMPLETE_${side}_HP_BAR_FRAME_WITNESS") return false
        val at = a.monotonicTimeNanos ?: return false
        val tagged = replacementHpIds.mapNotNull(byId::get)
        val coincident = hpByFrame[side to at].orEmpty()
        val nearby = if (tagged.any { it.monotonicTimeNanos!! in (at - 120_000_000L) until at })
            tagged.filter { it.monotonicTimeNanos!! in at..(at + 120_000_000L) } else emptyList()
        return (coincident + nearby).any { row ->
            val sample = row.payload as? ArchivedActiveHpBarMeasured ?: return@any false
            row.articleId in replacementHpIds &&
                sample.sourceWidth == whole.sourceWidth && sample.sourceHeight == whole.sourceHeight &&
                kotlin.math.abs(sample.barLeft - whole.barLeft) <= 1 &&
                kotlin.math.abs(sample.barRight - whole.barRight) <= 1 &&
                kotlin.math.abs(sample.barTop - whole.barTop) <= 1 &&
                kotlin.math.abs(sample.barBottom - whole.barBottom) <= 1 &&
                kotlin.math.abs(sample.filledFraction * whole.interiorColumns - whole.liveColumns) <= 3f
        }
    }

    fun hasLivingHpAfter(side: String, ownerAppearance: Long, receipt: Long, end: Long, replacementHpIds: Set<String> = emptySet()): Boolean {
        val recipient = actorAt(side, receipt) ?: return true
        return articles.any { a ->
            val time = a.monotonicTimeNanos!!
            if (time !in receipt..end || reassignedHp(a, side, replacementHpIds)) return@any false
            if (a.payload !is ArchivedActiveHpBarMeasured && a.payload !is ArchivedCompleteHpBarObserved) return@any false
            val appearance = appearanceAt(side, time)
            // A later known living return also contradicts this owner. HP from
            // the incoming replacement or a distinct configured slot does not.
            if (appearance != ownerAppearance) {
                val later = actorAt(side, time) ?: return@any false
                if (later.speciesName != recipient.speciesName ||
                    (later.playerTeamSlot != null && recipient.playerTeamSlot != null &&
                        later.playerTeamSlot != recipient.playerTeamSlot)) return@any false
            }
            when (val p = a.payload) {
                is ArchivedActiveHpBarMeasured -> p.side == side && hp.confirmsLiveHp(a)
                is ArchivedCompleteHpBarObserved -> p.side == side && p.status == "LIVE_COLOR" &&
                    p.liveColumns > 0 && complete(p) && reliable(a) &&
                    (belongsToAppearance(p, time, appearance) || hp.corroboratedLiveProfile(a))
                else -> false
            }
        }
    }

    private fun finalDeparture(ko: ReplayKnockout): ReplayTimeBound? {
        if (ko.replacementAtNanos != null) return null
        return when (ko.basis) {
            DepartureCryFaint.LAST -> (ko.timing as? ReplayFaintTiming.Cry)?.onset
            ReplayBurstFaint.LAST_BURST, ReplayRetainedDeparture.BASIS ->
                (ko.timing as? ReplayFaintTiming.Window)?.by
            else -> null
        }
    }

    private fun finalCharges(ko: ReplayKnockout, departure: Long) = charges.filter { cast ->
        cast.completed && cast.uniquelyOwned && cast.articleIds.isNotEmpty() && opposes(cast.side, ko.side) &&
            cast.impactAtNanos in (departure - ReplayFinalKoWindow.NANOS)..departure &&
            cast.sourceAtNanos <= cast.impactAtNanos &&
            sameExchange(cast.side, appearanceAt(cast.side, cast.sourceAtNanos), ko,
                cast.sourceAtNanos, cast.impactAtNanos) && !blocked(cast, ko.side, departure)
    }

    private fun finalFast(ko: ReplayKnockout, departure: Long) = fast.filter { move ->
        val w = move.witness
        opposes(w.side, ko.side) && w.articleIds.isNotEmpty() && FastMoveUseEvidence.establishesUse(w.evidenceKinds) &&
            move.impactAtNanos in (departure - ReplayFinalKoWindow.NANOS)..departure &&
            sameExchange(w.side, appearanceAt(w.side, move.impactAtNanos), ko, move.startedAtNanos, move.impactAtNanos)
    }

    fun finalLookback(ko: ReplayKnockout): ReplayFinishingAttribution? {
        val departure = finalDeparture(ko) ?: return null
        val at = departure.atNanos
        val end = articles.firstOrNull { it.payload is ArchivedMatchEnded && it.monotonicTimeNanos!! >= at }
            ?.monotonicTimeNanos ?: return null
        val cast = finalCharges(ko, at).filter { chargeEvidence.getValue(it).isNotEmpty() &&
            !hasLivingHpAfter(ko.side, ko.appearanceAtNanos, it.impactAtNanos + 1, end) }
        val hits = finalFast(ko, at).filter {
            !hasLivingHpAfter(ko.side, ko.appearanceAtNanos, it.impactAtNanos + 1, end)
        }
        if (cast.size + hits.size != 1) return null
        val charge = cast.singleOrNull()
        if (charge != null) {
            val user = actorAt(charge.side, charge.sourceAtNanos)?.takeUnless { it.isFainted } ?: return null
            // Do not claim that an unmeasured scheduled charge actually landed
            // from its announcement alone. Require recipient phase damage.
            val trail = articles.firstOrNull { row ->
                val p = row.payload as? ArchivedCompleteHpBarObserved ?: return@firstOrNull false
                val clock = row.monotonicTimeNanos!!
                row.sourceId == "COMPLETE_${ko.side}_HP_BAR_FRAME_WITNESS" && p.side == ko.side &&
                    clock in maxOf(charge.sourceAtNanos, at - ReplayFinalKoWindow.NANOS)..at &&
                    belongsToAppearance(p, clock, ko.appearanceAtNanos) &&
                    qualifiedCenteredDamage(p.barLeft, p.barTop, p.barRight, p.barBottom, p.sourceWidth, p.sourceHeight,
                        p.interiorColumns, p.liveColumns, p.damageColumns, p.status, row.confidence)
            } ?: return null
            return ReplayFinishingChargeAssociation(charge.side, user.speciesName, appearanceAt(charge.side, charge.sourceAtNanos),
                ko.side, ko.speciesName, ko.appearanceAtNanos, charge.moveName, charge.sourceAtNanos, at,
                trail.monotonicTimeNanos!!, null, (charge.articleIds + chargeEvidence.getValue(charge)).sorted(),
                ko.sourceArticleIds, emptyList(), ReplayFinalKoWindow.BASIS,
                impactSupportArticleIds = listOf(trail.articleId), departedBy = departure)
        }
        val move = hits.single()
        val w = move.witness
        val user = actorAt(w.side, move.impactAtNanos)?.takeUnless { it.isFainted } ?: return null
        return ReplayFinishingFastAssociation(w.side, user.speciesName, ko.side, ko.speciesName, ko.appearanceAtNanos,
            w.moveName, move.impactAtNanos, w.observedAtNanos, at, w.articleIds.sorted(), emptyList(),
            ko.sourceArticleIds, appearanceAt(w.side, move.impactAtNanos), basis = ReplayFinalKoWindow.BASIS, departedBy = departure)
    }

    fun finalInterveningReason(link: ReplayFinishingAttribution, ko: ReplayKnockout?,
        duration: (String, String?, String?, Long) -> Long?): String? {
        ko ?: return null
        val departure = finalDeparture(ko) ?: return null
        val at = departure.atNanos
        val chosenAt = link.reception?.atNanos ?: link.landingAtNanos
        val chosen = ReplayFinalKoWindow.Hit(link is ReplayFinishingChargeAssociation, chosenAt,
            link.moveArticleIds.toSet(), link.attackingSide, link.attackerAppearanceAtNanos, link.recipientAppearanceAtNanos)
        val possible = if (chosen.charged) {
            val hits = finalFast(ko, at).map { move ->
                ReplayFinalKoWindow.Hit(false, move.impactAtNanos, move.witness.articleIds, move.witness.side,
                    appearanceAt(move.witness.side, move.impactAtNanos), ko.appearanceAtNanos)
            }
            val audio = articles.mapNotNull { row ->
                val p = row.payload as? ArchivedFastMoveSoundMeasured ?: return@mapNotNull null
                val clip = row.monotonicTimeNanos!!
                if (row.sourceId != "FAST_MOVE_SOUND_WITNESS" || clip !in (at - 7 * S)..at) return@mapNotNull null
                val active = com.example.overdex.battle.custody.ActivePokemonSide.entries.associateWith {
                    actorAt(it.name, clip)?.speciesName ?: return@mapNotNull null
                }
                val damaged = com.example.overdex.battle.custody.ActivePokemonSide.valueOf(ko.side)
                val sound = p.asScopedFastSound() ?: return@mapNotNull null
                val match = FastMoveUseEvidence.sideMatchedSound(sound, clip, damaged, active) ?: return@mapNotNull null
                val side = match.attackingSide.name
                val name = active.getValue(match.attackingSide)
                val length = duration(side, name, match.moveName, match.occurrenceAtNanos) ?: return@mapNotNull null
                val impact = match.occurrenceAtNanos + length
                if (match.occurrenceAtNanos <= link.moveSourceAtNanos || impact > at ||
                    !sameExchange(side, appearanceAt(side, impact), ko, match.occurrenceAtNanos, impact) ||
                    charges.any { cast -> cast.completed && match.occurrenceAtNanos in cast.preparationAtNanos..cast.impactAtNanos })
                    return@mapNotNull null
                ReplayFinalKoWindow.Hit(false, impact, setOf(row.articleId), side, appearanceAt(side, impact), ko.appearanceAtNanos)
            }
            hits + audio
        } else {
            finalCharges(ko, at).map { cast ->
                ReplayFinalKoWindow.Hit(true, cast.impactAtNanos, cast.articleIds, cast.side,
                    appearanceAt(cast.side, cast.sourceAtNanos), ko.appearanceAtNanos)
            }
        }
        return if (ReplayFinalKoWindow.interrupted(chosen, at, possible))
            ReplayFinalKoWindow.CONFLICT else null
    }

    fun allows(link: ReplayFinishingAttribution, knockouts: List<ReplayKnockout>): Boolean =
        rejectionReason(link, knockouts) == null

    fun rejectionReason(link: ReplayFinishingAttribution, knockouts: List<ReplayKnockout>): String? {
        val receipt = link.reception?.atNanos ?: link.landingAtNanos
        val owner = link.attackerAppearanceAtNanos
        val switchedInFlight = appearanceAt(link.attackingSide, receipt) != owner
        val directReception = link.reception != null && receipt > link.moveSourceAtNanos &&
            (link.basis == LiveFinishingHitResolver.DIRECT_FAST || link.basis == LiveFinishingHitResolver.PHASE_CHARGE)
        if (knockouts.any { it.side == link.attackingSide && it.appearanceAtNanos == owner &&
                it.presentationAtNanos <= receipt } ||
            appearanceAt(link.attackingSide, link.moveSourceAtNanos) != owner ||
            (switchedInFlight && !directReception) ||
            appearanceAt(link.recipientSide, link.moveSourceAtNanos) != link.recipientAppearanceAtNanos ||
            appearanceAt(link.recipientSide, receipt) != link.recipientAppearanceAtNanos) return "The active appearances changed or the attacker had already fainted."
        val next = nextAppearance(link.recipientSide, receipt)
        // Later count publication can follow a replacement. Never inspect the replacement's HP.
        val battleEnd = articles.firstOrNull { it.payload is ArchivedMatchEnded && it.monotonicTimeNanos!! >= receipt }
            ?.monotonicTimeNanos
        val through = minOf(next?.minus(1) ?: Long.MAX_VALUE, battleEnd ?: Long.MAX_VALUE)
        if (articles.any {
                it.monotonicTimeNanos!! in link.moveSourceAtNanos until receipt &&
                    (it.payload is ArchivedObservationRestartedByUser ||
                        it.payload is ArchivedObservationSessionStoppedByUser ||
                        it.payload is ArchivedScreenIgnoredByUser || it.payload is ArchivedMatchEnded)
            }) return "Observation was interrupted during the exchange."
        val replacementHp = knockouts.singleOrNull { it.side == link.recipientSide &&
            it.appearanceAtNanos == link.recipientAppearanceAtNanos }?.replacementHpArticleIds.orEmpty()
        // A native loss can clear the recipient at the receipt bound. Check the
        // entire measured audio interval for survival using its original appearance.
        val checkFrom = if (link.basis == LiveFinishingHitResolver.CRY_AFTER_AUDIO &&
            link.moveArticleIds.any { byId[it]?.sourceId == "MATCH_END_AUDIO_REVIEW" })
            link.moveSourceAtNanos else receipt
        if (hasLivingHpAfter(link.recipientSide, link.recipientAppearanceAtNanos, checkFrom, battleEnd ?: Long.MAX_VALUE, replacementHp)) return "The recipient had living HP after the proposed impact."
        val charge = charges.singleOrNull { it.side == link.attackingSide && it.sourceAtNanos == link.moveSourceAtNanos &&
            it.articleIds.any(link.moveArticleIds::contains) }
        val selectedCharge = charge.takeIf { link is ReplayFinishingChargeAssociation }
        if (selectedCharge != null && blocked(selectedCharge, link.recipientSide, through)) return "The charged hit was shielded."

        // A raw use remains a conflicting claim even when no decorative cycle was scheduled.
        val cycle = fast.singleOrNull { it.witness.side == link.attackingSide &&
            it.witness.articleIds.any(link.moveArticleIds::contains) }.takeIf { link is ReplayFinishingFastAssociation }
        val from = if (selectedCharge != null) selectedCharge.preparationAtNanos - MAX_PENDING_FAST
            else minOf(cycle?.startedAtNanos ?: receipt, link.moveSourceAtNanos)
        val ownIds = selectedCharge?.let { chargeEvidence.getValue(it) }.orEmpty() + link.moveArticleIds + link.reception?.articleIds.orEmpty()
        val fastOccurrences = ownIds.mapNotNull { byId[it]?.fastOccurrenceId() }.toSet()
        // A last-opponent cry can cite a living whole bar just before Get Ready.
        // In the pending-move window it can settle only an earlier, damage-linked use.
        val canSettlePending = link.basis in setOf(REPEAT_CHARGE, CHARGE_AND_REVIEWED_CRY, "CHARGED_DAMAGE_TRAIL_AND_LAST_DEPARTURE_CRY")
        val preChargeLiveAt = selectedCharge?.let { cast ->
            val earliest = if (canSettlePending) from else cast.preparationAtNanos
            (link.faintArticleIds + (link as? ReplayFinishingChargeAssociation)?.impactSupportArticleIds.orEmpty()).mapNotNull(byId::get)
                .filter { it.monotonicTimeNanos!! in earliest until cast.sourceAtNanos &&
                    (witnessedDamagedBar(it, link.recipientSide, link.recipientAppearanceAtNanos) ||
                        ((it.payload as? ArchivedCompleteHpBarObserved)?.side == link.recipientSide &&
                            appearanceAt(link.recipientSide, it.monotonicTimeNanos) == link.recipientAppearanceAtNanos &&
                            hp.corroboratedLiveProfile(it)) ||
                        (link.basis == CHARGE_AND_REVIEWED_CRY && (it.payload as? ArchivedActiveHpBarMeasured)?.side == link.recipientSide &&
                            appearanceAt(link.recipientSide, it.monotonicTimeNanos) == link.recipientAppearanceAtNanos && hp.confirmsLiveHp(it))) }
                .maxOfOrNull { it.monotonicTimeNanos!! }
        }
        val competingFrom = minOf(link.moveSourceAtNanos, receipt)
        val competingUntil = minOf(through, maxOf(receipt, link.faintSourceAtNanos))
        val otherCharges = charges.filter { it !== selectedCharge && it.completed }
        val knownChargeClaims = otherCharges.flatMap { other ->
            chargeEvidence.getValue(other).map { it to other }
        }.groupBy({ it.first }, { it.second })
        // A replacement may have performed a competing move before the measured hit landed.
        fun competingAppearance(at: Long) = appearanceAt(link.attackingSide, at) == owner ||
            (switchedInFlight && at in link.moveSourceAtNanos..receipt)
        val uncontested = claims.none { claim ->
            claim.articleId !in ownIds && claim.atNanos in from..competingUntil &&
                (claim.attackingSide !in SIDES || claim.attackingSide == link.attackingSide) &&
                (claim.damagedSide !in SIDES || claim.damagedSide == link.recipientSide) &&
                competingAppearance(claim.atNanos) &&
                appearanceAt(link.recipientSide, claim.atNanos) == link.recipientAppearanceAtNanos &&
                when (claim.kind) {
                    "FAST_USE" -> byId[claim.articleId]?.fastOccurrenceId() !in fastOccurrences &&
                        !(preChargeLiveAt != null && claim.atNanos < preChargeLiveAt &&
                            receivedNonlethalFast(claim.articleId, link.recipientSide, claim.atNanos,
                                preChargeLiveAt.takeIf { canSettlePending })) &&
                        (claim.atNanos >= competingFrom || (selectedCharge != null && fast.none {
                            claim.articleId in it.witness.articleIds && it.impactAtNanos < selectedCharge.preparationAtNanos
                        }))
                    "CHARGE_USE", "CHARGE_ANNOUNCEMENT" -> claim.atNanos >= competingFrom &&
                        knownChargeClaims[claim.articleId].isNullOrEmpty()
                    else -> false
                }
        } && fast.none {
            it !== cycle && it.witness.side == link.attackingSide && it.impactAtNanos in competingFrom..competingUntil &&
                competingAppearance(it.impactAtNanos) &&
                appearanceAt(link.recipientSide, it.impactAtNanos) == link.recipientAppearanceAtNanos &&
                it.witness.articleIds.none(ownIds::contains)
        } && otherCharges.none { other ->
            val overlaps = (other.side == link.attackingSide || other.side !in SIDES || !other.uniquelyOwned) &&
                other.sourceAtNanos <= competingUntil && other.impactAtNanos >= competingFrom &&
                competingAppearance(other.sourceAtNanos) &&
                appearanceAt(link.recipientSide, other.sourceAtNanos) == link.recipientAppearanceAtNanos
            if (!overlaps) return@none false
            // A living bar between this charge's impact and the independently
            // supported Fast Move impact rules out the charge as the finisher.
            val earlierCharge = link.basis == ReplaySliverExchange.BASIS && other.uniquelyOwned &&
                other.side == link.attackingSide && other.sourceAtNanos < link.moveSourceAtNanos &&
                other.impactAtNanos < receipt
            val survived = earlierCharge && (articles.any { row ->
                    val bar = row.payload as? ArchivedActiveHpBarMeasured
                    row.sourceId == "CHARGED_IMPACT_${link.recipientSide}_HP_BAR_FRAME_WITNESS" &&
                        bar?.side == link.recipientSide && row.monotonicTimeNanos!! in other.sourceAtNanos until link.moveSourceAtNanos &&
                        appearanceAt(link.recipientSide, row.monotonicTimeNanos) == link.recipientAppearanceAtNanos &&
                        hp.confirmsLiveHp(row)
                } && hasLivingHpAfter(link.recipientSide, link.recipientAppearanceAtNanos,
                    other.impactAtNanos + 1, receipt - 1) || neutralSurvivalBeforeRetainedImpact(link, receipt, other))
            !survived && (other.side !in SIDES || !other.uniquelyOwned || !blocked(other, link.recipientSide, through))
        }
        return if (uncontested) null else "Another attack could account for this hit."
    }

    /** A supported Fast Move in neutral play can separate the previous charge from this later impact. */
    private fun neutralSurvivalBeforeRetainedImpact(
        link: ReplayFinishingAttribution,
        receipt: Long,
        priorCharge: ReplayFinishingChargeCandidate,
    ): Boolean {
        val evidence = link.moveArticleIds.mapNotNull(byId::get)
        if (evidence.none { it.monotonicTimeNanos == receipt && ReplayRetainedSliverReader.crop(it) != null }) return false
        return evidence.any { row ->
            val bar = row.payload as? ArchivedCompleteHpBarObserved ?: return@any false
            row.monotonicTimeNanos!! in maxOf(priorCharge.impactAtNanos + 1, link.moveSourceAtNanos) until receipt &&
                ReplaySliverExchange.inBattlePosition(bar) &&
                witnessedDamagedBar(row, link.recipientSide, link.recipientAppearanceAtNanos)
        }
    }

    private fun receivedNonlethalFast(id: String, side: String, sourceAt: Long, laterLiveAt: Long? = null): Boolean {
        val row = byId[id] ?: return false
        val use = row.payload as? ArchivedFastMoveUseObserved ?: return false
        if (use.damagedSide != side) return false
        // A pulse on the recipient's border is an impact cue. A later complete,
        // settled living bar on this appearance rules it out as the finishing hit.
        if (use.evidenceKinds.toSet() == setOf("HP_BORDER_PULSE") && laterLiveAt != null && laterLiveAt > sourceAt) {
            val pulse = (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct().mapNotNull(byId::get)
                .singleOrNull { it.sourceId == "${side}_ACTIVE_HP_BAR_BORDER_PULSE_WITNESS" &&
                    it.monotonicTimeNanos == sourceAt && (it.payload as? ArchivedHpBarBorderPulse)?.let { p ->
                        p.barSide == side && p.status == "PRESENT"
                    } == true } ?: return false
            return reliable(pulse) && appearanceAt(side, sourceAt) == appearanceAt(side, laterLiveAt) &&
                profiles[side to laterLiveAt].orEmpty().singleOrNull()?.let {
                    val p = it.payload as ArchivedCompleteHpBarObserved
                    it.sourceId == "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" && p.damageColumns == 0 &&
                        ReplaySliverExchange.inBattlePosition(p) && witnessedDamagedBar(it, side, appearanceAt(side, sourceAt))
                } == true
        }
        if ("HP_DAMAGE_TICK" !in use.evidenceKinds) return false
        val tickRow = (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct().mapNotNull(byId::get)
            .singleOrNull { it.payload is ArchivedActiveHpBarDamageTickMeasured } ?: return false
        val tick = tickRow.payload as ArchivedActiveHpBarDamageTickMeasured
        if (tickRow.monotonicTimeNanos != sourceAt || tick.damagedSide != side ||
            !(tick.beforeFraction <= 1f && tick.afterFraction > 0f && tick.afterFraction < tick.beforeFraction)) return false
        // A source-linked received tick followed by a living whole bar of the same
        // appearance is already settled, even when the co-timed profile was missed.
        if (laterLiveAt != null && laterLiveAt > sourceAt &&
            hpByFrame[side to sourceAt].orEmpty().any {
                (it.payload as ArchivedActiveHpBarMeasured).filledFraction == tick.afterFraction
            } && appearanceAt(side, sourceAt) == appearanceAt(side, laterLiveAt)) return true
        // The exact damage amount may be uncertain. Verify what survived that
        // specific tick using the original whole bar and its co-timed measurement.
        val key = side to sourceAt
        val profile = profiles[key].orEmpty().singleOrNull() ?: return false
        if (!witnessedDamagedBar(profile, side, appearanceAt(side, sourceAt))) return false
        val p = profile.payload as ArchivedCompleteHpBarObserved
        return hpByFrame[key].orEmpty().any { sample ->
            val bar = sample.payload as ArchivedActiveHpBarMeasured
            reliable(sample) && bar.filledFraction == tick.afterFraction && bar.barLeft == p.barLeft &&
                bar.barRight == p.barRight && bar.barTop == p.barTop && bar.barBottom == p.barBottom &&
                bar.sourceWidth == p.sourceWidth && bar.sourceHeight == p.sourceHeight
        }
    }

    /** A typed banner with custody back to the named completion is the same occurrence. */
    private fun findCompletionEvidence(charge: ReplayFinishingChargeCandidate): Set<String> {
        val direct = charge.articleIds.mapNotNull(byId::get).filter(::isChargeCompletion)
        val named = direct.flatMap { a ->
            (a.predecessorIds + a.evidenceReferences.orEmpty()).mapNotNull(byId::get)
                .filter { isChargeCompletion(it) && it.monotonicTimeNanos == a.monotonicTimeNanos }
        }
        val supported = (direct + named).map { it.articleId }.toSet()
        return supported + articles.filter { a ->
            a.payload is ArchivedChargeMoveUsedAnnounced &&
                (a.predecessorIds + a.evidenceReferences.orEmpty()).any(supported::contains)
        }.map { it.articleId }
    }

    private fun isChargeCompletion(a: ArchivedRealityArticle): Boolean =
        a.payload is ArchivedChargedMoveEnergySpent || a.payload is ArchivedChargeMoveUsedAnnounced ||
            (a.sourceId == "ANNOUNCEMENT_WITNESS" && a.payload is ArchivedRawText &&
                USED_MOVE.matches(a.payload.value.trim()))

    private fun unshielded(charge: ReplayFinishingChargeCandidate, faint: ReplayKnockout): List<String>? {
        val shields = shieldReadings(faint.side, charge.preparationAtNanos, faint.recordedAtNanos)
        val prior = shields.lastOrNull { it.first <= charge.sourceAtNanos } ?: return null
        val later = shields.filter { it.first in charge.sourceAtNanos..faint.recordedAtNanos }
        if (later.any { it.second != prior.second } || (prior.second != 0 && later.none { it.first > charge.sourceAtNanos })) return null
        return (listOf(prior) + later).map { it.third }.distinct()
    }

    private fun blocked(charge: ReplayFinishingChargeCandidate, side: String, through: Long): Boolean {
        if (charge.confirmedBlocked && charge.side != side) return true
        val shields = shieldReadings(side, charge.preparationAtNanos, minOf(through, charge.sourceAtNanos + MAX_CHARGE_IMPACT))
        val before = shields.filter { it.first <= charge.sourceAtNanos }
        val after = shields.filter { it.first >= charge.sourceAtNanos }
        return (before.isNotEmpty() && after.any { it.second != before.last().second }) ||
            after.zipWithNext().any { (a, b) -> b.second < a.second } ||
            articles.any {
                it.monotonicTimeNanos!! in charge.sourceAtNanos..minOf(through, charge.sourceAtNanos + MAX_CHARGE_IMPACT) &&
                    it.sourceId == "ANNOUNCEMENT_WITNESS" &&
                    (it.payload as? ArchivedRawText)?.value?.trim()?.trimEnd('!', '.')?.equals("Blocked", ignoreCase = true) == true
            }
    }

    private fun shieldReadings(side: String, from: Long, to: Long) = articles.mapNotNull { a ->
        val time = a.monotonicTimeNanos!!
        if (time !in from..to) return@mapNotNull null
        val count = when (val p = a.payload) {
            is ArchivedPlayerShieldCountMeasured -> p.visibleCount.takeIf { side == "PLAYER" && p.maximumCount == 2 }
            is ArchivedOpponentBattleResourceCountMeasured -> p.visibleCount.takeIf {
                side == "OPPONENT" && p.resource == "SHIELDS" && p.maximumCount == 2
            }
            else -> null
        }
        count?.takeIf { it in 0..2 }?.let { Triple(time, it, a.articleId) }
    }

    private fun sameExchange(side: String, owner: Long, faint: ReplayKnockout, from: Long, at: Long): Boolean =
        owner != Long.MIN_VALUE && appearanceAt(side, from) == owner && appearanceAt(side, at) == owner &&
            recipientPresent(faint, from, at)

    private fun recipientPresent(faint: ReplayKnockout, from: Long, at: Long): Boolean =
        appearanceAt(faint.side, from) == faint.appearanceAtNanos &&
            appearanceAt(faint.side, at) == faint.appearanceAtNanos &&
            actorAt(faint.side, at)?.let { speciesKey(it.speciesName) == speciesKey(faint.speciesName) } == true

    private fun qualifiedEmpty(side: String, time: Long, appearance: Long): List<String> =
        matchingEmptyFrame(side, time, appearance, requireResolvedInterior = true)

    private fun matchingEmptyFrame(
        side: String, time: Long, appearance: Long, requireResolvedInterior: Boolean,
    ): List<String> {
        val profile = profiles[side to time].orEmpty().singleOrNull() ?: return emptyList()
        val p = profile.payload as ArchivedCompleteHpBarObserved
        if (p.status != "VISIBLE_EMPTY" || p.liveColumns != 0 || p.damageColumns != 0 ||
            (requireResolvedInterior && (p.unmaskedUncertainColumns ?: 0) != 0) || !complete(p) || !reliable(profile) ||
            !belongsToAppearance(p, time, appearance)) return emptyList()
        val bars = hpByFrame[side to time].orEmpty()
        if (bars.isEmpty() || bars.any { a ->
                val bar = a.payload as ArchivedActiveHpBarMeasured
                bar.fillColor != "EMPTY" || bar.filledFraction != 0f || !reliable(a) || !hp.accepts(a) ||
                    bar.sourceWidth != p.sourceWidth || bar.sourceHeight != p.sourceHeight ||
                    bar.barLeft != p.barLeft || bar.barRight != p.barRight ||
                    bar.barTop != p.barTop || bar.barBottom != p.barBottom
            }) return emptyList()
        return bars.map { it.articleId } + profile.articleId
    }

    private fun belongsToAppearance(p: ArchivedCompleteHpBarObserved, frameAt: Long, appearance: Long): Boolean =
        p.appearanceStartedAtNanos?.let { it <= frameAt && appearanceAt(p.side, it) == appearance } ?: true

    private fun complete(p: ArchivedCompleteHpBarObserved) =
        p.barLeft >= 0 && p.barTop >= 0 && p.barRight <= p.sourceWidth && p.barBottom < p.sourceHeight &&
            p.barRight - p.barLeft >= 40 && p.barBottom > p.barTop &&
            p.barRight - p.barLeft >= 6 * (p.barBottom - p.barTop) &&
            p.interiorColumns in 1..(p.barRight - p.barLeft)

    private fun reliable(a: ArchivedRealityArticle) = a.confidence?.let { it in .80f..1f } == true
    private fun speciesKey(name: String) = TeamRosterSpeciesAttributor.speciesKey(name)
    private fun opposes(side: String, recipient: String) = side in SIDES && recipient in SIDES && side != recipient

    companion object {
        private const val S = 1_000_000_000L
        private val ENDING_CONFLICT = Regex("""\b(blocked|surrender|concede|switch in|go,)""", RegexOption.IGNORE_CASE)
        internal const val INCOMING_WHOLE_CRY = "UNSHIELDED_INCOMING_CHARGE_AND_WHOLE_RECIPIENT_CRY"
        internal const val INCOMING_CRY = "UNSHIELDED_INCOMING_CHARGE_AND_RECIPIENT_DEPARTURE"
        internal const val COUNT_CHARGE_DEPARTURE = "CHARGED_DAMAGE_AND_SIDED_CRY_BEFORE_COUNT_LOSS"
        internal const val PHASE_LINKED_DEPLETION = "SOURCE_LINKED_CHARGE_DEPLETION_AND_COUNT_FAINT"
        internal const val REPEAT_CHARGE = "NAMED_CHARGED_IMPACT_AND_SIDED_REPEAT_CRY"
        internal const val LAST_RECIPIENT_BASIS = "UNCONTESTED_ATTACK_ON_LAST_RECIPIENT"
        private val CHARGE_DAMAGE_PROFILES = setOf("DAMAGE_COLOR", "SUSTAINED_DAMAGE_COLOR", "UNRESOLVED_COLOR")
        private const val CHARGE_AND_REVIEWED_CRY = "NAMED_CHARGE_AND_AUDIO_CONFIRMED_LAST_DEPARTURE_CRY"
        private const val LAST_RECIPIENT_CONFIRMATION = 2_500_000_000L
        private val SIDES = setOf("PLAYER", "OPPONENT")
        private val USED_MOVE = Regex("(.+?) used .+[!.]?", RegexOption.IGNORE_CASE)
        // A captured banner can still be visible when the departure cry begins.
        private const val ANNOUNCEMENT_OVERLAP = 500_000_000L
        private const val HP_CONFIRMATION_TAIL = 350_000_000L
        private const val MAX_CHARGE_IMPACT = 3_500_000_000L
        private const val MAX_FAINT_CONFIRMATION = 8_000_000_000L
        private const val MAX_PENDING_FAST = 2_500_000_000L
    }
}

internal fun ReplayRecoveredCry.supportedFragment(
    byId: Map<String, ArchivedRealityArticle>,
    onsetToleranceNanos: Long = 0,
) = fragments.firstOrNull { f ->
    val row = byId[f.articleId]
    val clip = row?.payload as? ArchivedAudioCaptured
    clip?.captureSource == "PLAYBACK_POKEMON_GO" && row.monotonicTimeNanos == f.captureAtNanos && clip.sha256 == f.audioSha256 &&
        kotlin.math.abs(f.estimatedOnsetNanos - estimatedOnsetNanos) <= onsetToleranceNanos && f.referenceSha256.isNotBlank() &&
        f.durationNanos >= 500_000_000L && f.queryOffsetNanos in 0..(clip.durationNanos - f.durationNanos) &&
        f.referenceOffsetNanos in 0..(referenceDurationNanos - f.durationNanos) &&
        f.correlation in .93f..1f && f.correlation - (f.runnerUpCorrelation ?: 1f) >= .35f
}
