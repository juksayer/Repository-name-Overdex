package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.qualifiedHandoffCry
import kotlin.math.abs

/** Recover a returning bar's owner from archived evidence, not from an HP jump alone. */
internal object ReplayArchiveHpHandoff {
    private const val SECOND = 1_000_000_000L

    const val SOURCE = "REPLAY_ARCHIVED_HP_HANDOFF"

    data class PlayerReturn(val identity: ReplayIdentityObservation, val lossId: String, val empty: ReplayTimeBound)

    /**
     * The save can settle the outgoing owner later than both the empty bar and
     * the incoming cry. Only join those clocks when the survivor's native badge
     * cites the actual returning bar. A move button alone remains artwork only.
     */
    fun playerReturn(
        rows: List<ArchivedRealityArticle>,
        team: List<ArchivedPlayerTeamSlotConfigured>,
        otherIdentities: List<ReplayIdentityObservation>,
    ): PlayerReturn? {
        val loss = rows.singleOrNull {
            val p = it.payload as? ArchivedActivePokemonFaintedWitnessed
            it.sourceId == "MATCH_END_INTERPRETER" && p?.side == "PLAYER" &&
                p.basis == MatchEndSimultaneousFaint.PRIOR_EMPTY_BAR
        } ?: return null
        val outgoing = (loss.payload as ArchivedActivePokemonFaintedWitnessed).speciesId ?: return null
        val at = loss.monotonicTimeNanos ?: return null
        val timed = rows.filter { it.matchId == loss.matchId && it.monotonicTimeNanos != null }.sortedBy { it.monotonicTimeNanos }
        val byId = timed.groupBy { it.articleId }.mapValues { it.value.singleOrNull() }
        fun refs(row: ArchivedRealityArticle) = row.evidenceReferences.orEmpty().mapNotNull(byId::get)
        val cited = refs(loss)
        fun count(row: ArchivedRealityArticle) = MatchEndAttackCredit.nativeBallCount(row, "PLAYER")
            ?.takeIf { row.sourceId == "PLAYER_POKE_BALLS_WITNESS" }
        val one = cited.singleOrNull { it.monotonicTimeNanos == at && count(it) == 1 } ?: return null
        val two = timed.lastOrNull { it.monotonicTimeNanos!! < at && count(it) != null }
            ?.takeIf { count(it) == 2 && it in cited } ?: return null
        fun profile(row: ArchivedRealityArticle) = (row.payload as? ArchivedCompleteHpBarObserved)?.takeIf {
            row.sourceId == "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS" &&
                row.confidence?.let { score -> score in .8f..1f } == true && ReplaySliverExchange.whole(it, "PLAYER")
        }
        val empty = cited.singleOrNull { row ->
            val bar = profile(row)
            row.monotonicTimeNanos!! < at && bar?.status == "VISIBLE_EMPTY" &&
                bar.liveColumns == 0 && bar.damageColumns == 0
        } ?: return null
        val left = requireNotNull(empty.monotonicTimeNanos)
        val badge = cited.singleOrNull { row ->
            val seen = row.payload as? ArchivedActivePokemonSpeciesWitnessed
            row.sourceId == "PLAYER_SPECIES_OVERLAY_PIPELINE" && row.monotonicTimeNanos!! >= at &&
                seen?.side == "PLAYER" && seen.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") == true &&
                row.confidence?.let { it in .8f..1f } == true
        } ?: return null
        val seen = badge.payload as ArchivedActivePokemonSpeciesWitnessed
        val id = seen.speciesId ?: return null
        if (id == outgoing) return null
        val member = team.singleOrNull { it.speciesId == id }
            ?.takeIf { it.speciesName.equals(seen.speciesName, true) } ?: return null
        val confirmed = requireNotNull(badge.monotonicTimeNanos)
        val support = refs(badge)
        val crop = support.singleOrNull { row ->
            val p = row.payload as? ArchivedCropCaptured
            row.monotonicTimeNanos == confirmed && p?.cropName == "PlayerActiveSpeciesTextCrop" &&
                p.nativeTeamBadgePresent == true
        } ?: return null
        val live = support.singleOrNull { row ->
            val p = profile(row)
            row.monotonicTimeNanos == at && p?.status == "LIVE_COLOR" && p.liveColumns > 0 &&
                p.damageColumns == 0 && p.backgroundMaskedColumns == 0 && p.unmaskedUncertainColumns in 0..4 &&
                ReplaySliverExchange.inBattlePosition(p)
        } ?: return null

        if (timed.any { row ->
                row.articleId != live.articleId && row.monotonicTimeNanos == at && profile(row) != null
            }) return null
        val interval = timed.filter { it.monotonicTimeNanos!! in left..confirmed }
        val arrival = interval.singleOrNull { row ->
            val p = row.payload as? ArchivedBattleCryLocalized ?: return@singleOrNull false
            row.monotonicTimeNanos!! in (left + 1)..at && p.speciesId == id && p.correlation >= .85f &&
                qualifiedHandoffCry(row.sourceId, id, p.referenceSha256, p.durationNanos, p.correlation)
        } ?: return null
        val onset = requireNotNull(arrival.monotonicTimeNanos)
        val call = arrival.payload as ArchivedBattleCryLocalized
        val clip = refs(arrival).singleOrNull {
            val audio = it.payload as? ArchivedAudioCaptured
            audio?.captureSource == "PLAYBACK_POKEMON_GO" &&
                onset - it.monotonicTimeNanos!! in 0..(audio.durationNanos - call.durationNanos)
        } ?: return null
        // A mirror needs independent side evidence. An intervening change,
        // interruption or conflicting identity leaves the existing gap open.
        val opponent = timed.lastOrNull { it.monotonicTimeNanos!! <= at &&
            (it.payload as? ArchivedActivePokemonSpeciesWitnessed)?.side == "OPPONENT" } ?: return null
        val opposingId = (opponent.payload as ArchivedActivePokemonSpeciesWitnessed).speciesId ?: return null
        if (opposingId == id || byId[loss.articleId] == null || byId[arrival.articleId] == null ||
            otherIdentities.any { it.atNanos in left..confirmed && it.speciesId != id } ||
            interval.any { row ->
                isReplayConnectionInterruption(row) || when (val p = row.payload) {
                    is ArchivedActivePokemonSpeciesWitnessed -> if (p.side == "PLAYER") p.speciesId != id else p.speciesId == id
                    is ArchivedActivePokemonFaintedWitnessed -> row != loss && p.side == "PLAYER"
                    is ArchivedPlayerPokeBallCountMeasured -> row.monotonicTimeNanos!! >= at && (count(row) ?: 1) > 1
                    is ArchivedBattleCryLocalized -> row != arrival && p.speciesId !in setOf(outgoing, opposingId)
                    is ArchivedSpeciesCheckMeasured -> p.side == "PLAYER" && p.status == "OPENED" &&
                        p.triggerMonotonicNanos in (onset + 1)..confirmed && p.reason in setOf("SWITCH", "ENTRY", "DEPARTURE")
                    ArchivedObservationRestartedByUser, ArchivedObservationSessionStoppedByUser,
                    ArchivedScreenIgnoredByUser, ArchivedMatchStarted, is ArchivedMatchEnded -> true
                    else -> false
                }
            }) return null
        val evidence = listOf(two, one, loss, empty, arrival, clip, opponent, live, badge, crop).map { it.articleId }
        return PlayerReturn(ReplayIdentityObservation("PLAYER", seen.speciesName, id, onset,
            "LAST SURVIVOR · ENTRANCE CRY, FIELD HP AND LATER PLAYER BADGE", sourceId = SOURCE,
            articleId = arrival.articleId, evidenceArticleIds = evidence, playerTeamSlot = member.slot),
            loss.articleId, ReplayTimeBound(left, empty.articleId))
    }

    fun recover(
        rows: List<ArchivedRealityArticle>,
        previous: ReplayIdentityObservation,
        badge: ReplayIdentityObservation,
        playerSpecies: Set<Int>,
    ): ReplayIdentityObservation? {
        val entrant = badge.speciesId ?: return null
        val outgoing = previous.speciesId ?: return null
        if (entrant == outgoing || entrant in playerSpecies || outgoing in playerSpecies ||
            badge.sourceId != "OPPONENT_SPECIES_OVERLAY_PIPELINE") return null
        val byId = rows.associateBy { it.articleId }
        val badgeRow = byId[badge.articleId] ?: return null
        val identity = badgeRow.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
        if (identity.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") != true ||
            badgeRow.confidence?.let { it in .8f..1f } != true ||
            badgeRow.evidenceReferences.orEmpty().mapNotNull(byId::get).none { row ->
                val crop = row.payload as? ArchivedCropCaptured
                crop?.cropName == "OpponentActiveSpeciesTextCrop" && crop.nativeTeamBadgePresent == true &&
                    row.monotonicTimeNanos == badge.atNanos
            }) return null

        val local = rows.filter { it.monotonicTimeNanos in maxOf(previous.atNanos, badge.atNanos - 9 * SECOND)..badge.atNanos }
        val cries = local.mapNotNull { row ->
            val cry = row.payload as? ArchivedBattleCryLocalized ?: return@mapNotNull null
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            if (!qualifiedHandoffCry(row.sourceId, cry.speciesId, cry.referenceSha256, cry.durationNanos, cry.correlation)) return@mapNotNull null
            val clip = row.evidenceReferences.orEmpty().mapNotNull(byId::get).singleOrNull {
                val audio = it.payload as? ArchivedAudioCaptured
                val from = it.monotonicTimeNanos
                audio?.captureSource == "PLAYBACK_POKEMON_GO" && from != null &&
                    at >= from && at - from <= audio.durationNanos - cry.durationNanos
            } ?: return@mapNotNull null
            Triple(row, cry.speciesId, clip.articleId)
        }
        val arrival = cries.singleOrNull { it.second == entrant && (it.first.payload as ArchivedBattleCryLocalized).correlation >= .85f && badge.atNanos - requireNotNull(it.first.monotonicTimeNanos) <= 4 * SECOND }
            ?: return null
        val heardAt = requireNotNull(arrival.first.monotonicTimeNanos)
        val departure = cries.singleOrNull { it.second == outgoing && (it.first.payload as ArchivedBattleCryLocalized).correlation >= .90f &&
            heardAt - requireNotNull(it.first.monotonicTimeNanos) in 200_000_000L..5 * SECOND } ?: return null
        val leftAt = requireNotNull(departure.first.monotonicTimeNanos)
        if (cries.any { it !== departure && it !== arrival && it.second !in playerSpecies &&
                requireNotNull(it.first.monotonicTimeNanos) in leftAt..badge.atNanos }) return null
        if (local.any { row ->
                val at = row.monotonicTimeNanos ?: return@any false
                if (at !in leftAt until badge.atNanos) return@any false
                val species = row.payload as? ArchivedActivePokemonSpeciesWitnessed
                (species?.side == "OPPONENT" && species.speciesId != entrant) ||
                    row.payload is ArchivedObservationRestartedByUser || isReplayConnectionInterruption(row)
            }) return null

        val bars = local.filter { it.sourceId == "OPPONENT_ACTIVE_HP_BAR_WITNESS" &&
            it.confidence?.let { c -> c in .8f..1f } == true &&
            (it.payload as? ArchivedActiveHpBarMeasured)?.side == "OPPONENT" }
        val low = bars.lastOrNull {
            val at = requireNotNull(it.monotonicTimeNanos)
            at < leftAt && leftAt - at <= 2 * SECOND
        } ?: return null
        val lowBar = low.payload as ArchivedActiveHpBarMeasured
        if (lowBar.filledFraction !in 0.001f..0.20f || bars.none { row ->
                val bar = row.payload as ArchivedActiveHpBarMeasured
                val lowAt = requireNotNull(low.monotonicTimeNanos)
                row.monotonicTimeNanos in (lowAt - SECOND) until lowAt &&
                    replayHpBaselineContinues(lowBar, bar) && abs(bar.filledFraction - lowBar.filledFraction) <= .025f
            }) return null

        val profiles = local.filter { row ->
            val p = row.payload as? ArchivedCompleteHpBarObserved
            p != null && row.sourceId == "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS" &&
                row.confidence?.let { it in .8f..1f } == true && ReplaySliverExchange.whole(p) &&
                ReplaySliverExchange.inBattlePosition(p) && p.status == "LIVE_COLOR" && p.liveColumns > 0 &&
                p.unmaskedUncertainColumns?.let { it in 0..4 } == true
        }
        val settled = profiles.singleOrNull {
            it.articleId in badgeRow.evidenceReferences.orEmpty() &&
                (it.payload as ArchivedCompleteHpBarObserved).damageColumns == 0 &&
                requireNotNull(it.monotonicTimeNanos) in heardAt..badge.atNanos
        } ?: return null
        val endProfile = settled.payload as ArchivedCompleteHpBarObserved
        val first = profiles.firstNotNullOfOrNull { row ->
            val at = requireNotNull(row.monotonicTimeNanos)
            val p = row.payload as ArchivedCompleteHpBarObserved
            if (at - heardAt !in 0..2 * SECOND || at >= settled.monotonicTimeNanos!! ||
                p.sourceWidth != endProfile.sourceWidth || p.sourceHeight != endProfile.sourceHeight ||
                abs(p.barLeft - endProfile.barLeft) > 2 || abs(p.barRight - endProfile.barRight) > 2 ||
                abs(p.barTop - endProfile.barTop) > p.barBottom - p.barTop ||
                p.liveColumns.toFloat() / p.interiorColumns - lowBar.filledFraction < .40f) return@firstNotNullOfOrNull null
            val bar = bars.singleOrNull { it.monotonicTimeNanos == at } ?: return@firstNotNullOfOrNull null
            val hp = bar.payload as ArchivedActiveHpBarMeasured
            if (hp.barLeft != p.barLeft || hp.barRight != p.barRight || hp.barTop != p.barTop ||
                abs(hp.barBottom - p.barBottom) > 1 || hp.sourceWidth != p.sourceWidth || hp.sourceHeight != p.sourceHeight ||
                abs(hp.filledFraction * p.interiorColumns - p.liveColumns) > 3f) return@firstNotNullOfOrNull null
            row to bar
        } ?: return null
        val start = requireNotNull(first.first.monotonicTimeNanos)
        val startBar = first.second.payload as ArchivedActiveHpBarMeasured
        val series = bars.filter { it.monotonicTimeNanos in start..requireNotNull(settled.monotonicTimeNanos) }
        if (series.any { !replayHpBaselineContinues(startBar, it.payload as ArchivedActiveHpBarMeasured) } ||
            series.zipWithNext().any { (a, b) -> (b.payload as ArchivedActiveHpBarMeasured).filledFraction >
                (a.payload as ArchivedActiveHpBarMeasured).filledFraction + .025f }) return null
        return badge.copy(atNanos = start, basis = "ARCHIVED CRIES, FIELD HP AND LATER OPPONENT BADGE",
            sourceId = SOURCE, articleId = first.first.articleId,
            evidenceArticleIds = (badge.evidenceArticleIds + listOf(badgeRow.articleId, low.articleId,
                departure.first.articleId, departure.third, arrival.first.articleId, arrival.third,
                first.first.articleId, first.second.articleId, settled.articleId)).distinct())
    }
}
