package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.qualifiedHandoffCry
import kotlin.math.abs

/** Recover an opponent bar's owner from archived evidence, not from an HP jump alone. */
internal object ReplayArchiveHpHandoff {
    private const val SECOND = 1_000_000_000L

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
            sourceId = "REPLAY_ARCHIVED_HP_HANDOFF", articleId = first.first.articleId,
            evidenceArticleIds = (badge.evidenceArticleIds + listOf(badgeRow.articleId, low.articleId,
                departure.first.articleId, departure.third, arrival.first.articleId, arrival.third,
                first.first.articleId, first.second.articleId, settled.articleId)).distinct())
    }
}
