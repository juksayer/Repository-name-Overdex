package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.TeamLossResolver
import kotlinx.serialization.Serializable

/** Native video brackets a nonfinal loss whose count reached the archive later. */
@Serializable
data class ReplayOpponentCountHandoffReview(
    val outgoingBadgeArticleId: String,
    val attackerBadgeArticleId: String,
    val incomingEntryArticleId: String,
    val incomingBadgeArticleId: String,
    val beforeBallCountArticleId: String,
    val afterBallCountArticleId: String,
    val countDropVideoNanos: Long,
    val cryVideoNanos: Long,
    val departureVideoNanos: Long,
    val lastVisibleVideoNanos: Long,
    val bodyHiddenVideoNanos: Long,
    val bodyClearVideoNanos: Long,
    val emptyHpVideoNanos: Long,
    val hpClearVideoNanos: Long,
    val badgeVideoNanos: Long,
    val bannerVideoNanos: Long,
    val ballVideoNanos: Long,
    val ballClearVideoNanos: Long,
    val spriteVideoNanos: Long,
    val hpReturnVideoNanos: Long,
    val settledVideoNanos: Long,
    val incomingHpFraction: Float,
    val motion: ReplayOpponentReplacementMotionReview? = null,
    val noOpponentDecisionTimer: Boolean = false,
    val materialization: ReplaySendInMaterializationReview? = null,
    val framing: ReplayReplacementFramingReview? = null,
) {
    internal fun resolve(archive: MatchArchive, review: ReplayVideoReview, start: Long, end: Long,
                         visualTime: (Long) -> Long?): ReplayReviewedCountHandoff? {
        if (countDropVideoNanos !in 0L..cryVideoNanos || cryVideoNanos >= departureVideoNanos ||
            lastVisibleVideoNanos !in departureVideoNanos until bodyHiddenVideoNanos || bodyHiddenVideoNanos > bodyClearVideoNanos ||
            emptyHpVideoNanos < departureVideoNanos ||
            hpClearVideoNanos <= emptyHpVideoNanos || maxOf(bodyClearVideoNanos, hpClearVideoNanos) > badgeVideoNanos ||
            badgeVideoNanos > bannerVideoNanos || bannerVideoNanos > ballVideoNanos || ballVideoNanos >= ballClearVideoNanos ||
            ballClearVideoNanos > spriteVideoNanos || hpReturnVideoNanos !in ballClearVideoNanos..settledVideoNanos ||
            spriteVideoNanos >= settledVideoNanos || settledVideoNanos - countDropVideoNanos > 12_000_000_000L ||
            incomingHpFraction !in .01f..1f) return null
        val frames = listOf(countDropVideoNanos, cryVideoNanos, departureVideoNanos, lastVisibleVideoNanos, bodyHiddenVideoNanos, bodyClearVideoNanos,
            emptyHpVideoNanos, hpClearVideoNanos, badgeVideoNanos, bannerVideoNanos, ballVideoNanos,
            ballClearVideoNanos, spriteVideoNanos, hpReturnVideoNanos, settledVideoNanos)
        val mapped = frames.distinct().sorted().associateWith { pts ->
            visualTime(pts)?.takeIf { it in start until end } ?: return null
        }
        val offset = mapped.getValue(countDropVideoNanos) - countDropVideoNanos
        if (mapped.any { (pts, at) -> at - pts != offset }) return null
        fun at(pts: Long) = mapped.getValue(pts)
        val drop = at(countDropVideoNanos)
        val cry = at(cryVideoNanos)
        val badge = at(badgeVideoNanos)
        val banner = at(bannerVideoNanos)
        val settled = at(settledVideoNanos)

        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val byId = rows.groupBy { it.articleId }
        fun row(id: String) = byId[id]?.singleOrNull()?.takeIf { it.monotonicTimeNanos in start until end }
        fun refs(row: ArchivedRealityArticle) = ReplayUncataloguedChargeBanner.linked(row).mapNotNull(::row)
        fun crop(row: ArchivedRealityArticle, name: String, source: String, badgeRequired: Boolean) = refs(row).singleOrNull {
            val image = it.payload as? ArchivedCropCaptured ?: return@singleOrNull false
            it.sourceId == source && it.monotonicTimeNanos == row.monotonicTimeNanos && image.cropName == name &&
                (!badgeRequired || image.nativeTeamBadgePresent == true) && image.overlayBounds == null &&
                ReplayUncataloguedChargeBanner.validNativeCrop(image)
        }
        fun observedBadge(row: ArchivedRealityArticle, side: String): NamedBadge? {
            val species = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
            val image = crop(row, if (side == "PLAYER") "PlayerActiveSpeciesTextCrop" else "OpponentActiveSpeciesTextCrop",
                "${side}_ACTIVE_SPECIES_TEXT_CAPTURE", badgeRequired = true) ?: return null
            if (row.sourceId != "${side}_SPECIES_OVERLAY_PIPELINE" || species.side != side ||
                species.speciesId?.let { it > 0 } != true || !species.ocrText?.trim().equals(species.speciesName, true) ||
                species.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") != true ||
                row.confidence?.let { it in .80f..1f } != true) return null
            return NamedBadge(row, image, species, requireNotNull(row.monotonicTimeNanos))
        }

        val before = row(beforeBallCountArticleId) ?: return null
        val after = row(afterBallCountArticleId) ?: return null
        val beforeCount = before.pokeBallCount() ?: return null
        val afterCount = after.pokeBallCount() ?: return null
        val beforeAt = requireNotNull(before.monotonicTimeNanos)
        val afterAt = requireNotNull(after.monotonicTimeNanos)
        if (beforeCount - afterCount != 1 || drop - beforeAt !in 1..MAX_COUNT_BRACKET ||
            afterAt - settled !in 0..MAX_COUNT_BRACKET) return null
        val beforeImage = crop(before, "OpponentPokeBallsCrop", "OPPONENT_POKE_BALLS_CAPTURE", badgeRequired = false) ?: return null
        val afterImage = crop(after, "OpponentPokeBallsCrop", "OPPONENT_POKE_BALLS_CAPTURE", badgeRequired = false) ?: return null

        val outgoing = observedBadge(row(outgoingBadgeArticleId) ?: return null, "OPPONENT") ?: return null
        val attacker = observedBadge(row(attackerBadgeArticleId) ?: return null, "PLAYER") ?: return null
        val incoming = observedBadge(row(incomingBadgeArticleId) ?: return null, "OPPONENT") ?: return null
        if (drop - outgoing.at !in 1..MAX_BADGE_DISTANCE || drop - attacker.at !in 1..MAX_BADGE_DISTANCE ||
            incoming.at - badge !in 0..MAX_BADGE_DISTANCE || listOf(outgoing, incoming, attacker).map { it.species.speciesId }.distinct().size != 3)
            return null
        val entry = row(incomingEntryArticleId) ?: return null
        val entrySpecies = entry.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
        val entryAt = requireNotNull(entry.monotonicTimeNanos)
        if (entry.sourceId != "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" || entrySpecies.side != "OPPONENT" ||
            entrySpecies.speciesId != incoming.species.speciesId || key(entrySpecies.speciesName) != key(incoming.species.speciesName) ||
            entrySpecies.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") != true ||
            entry.confidence?.let { it in .80f..1f } != true || entryAt - banner !in 0..2_000_000_000L) return null
        val announcement = refs(entry).singleOrNull { row ->
            row.sourceId == "ANNOUNCEMENT_WITNESS" && row.monotonicTimeNanos == entryAt &&
                (row.payload as? ArchivedRawText)?.value?.trim().equals("Go, ${incoming.species.speciesName}!", true)
        } ?: return null
        val entryImage = crop(announcement, "AnnouncementCrop", "ANNOUNCEMENT_CROP_CAPTURE", badgeRequired = false) ?: return null

        if (rows.any { row ->
                val at = row.monotonicTimeNanos ?: return@any false
                val species = row.payload as? ArchivedActivePokemonSpeciesWitnessed
                val faint = row.payload as? ArchivedActivePokemonFaintedWitnessed
                val count = row.pokeBallCount()
                when {
                    count != null -> at in beforeAt..afterAt && count != if (at < drop) beforeCount else afterCount
                    species?.side == "OPPONENT" && species.speciesId != null && at in outgoing.at..incoming.at ->
                        species.speciesId != if (at < badge) outgoing.species.speciesId else incoming.species.speciesId
                    species?.side == "PLAYER" && species.speciesId != null && at in attacker.at..cry ->
                        species.speciesId != attacker.species.speciesId
                    faint != null && at in drop..settled ->
                        faint.side == "OPPONENT" || faint.speciesId == attacker.species.speciesId
                    else -> at in outgoing.at..settled && (isReplayConnectionInterruption(row) ||
                        row.payload is ArchivedObservationRestartedByUser || row.payload is ArchivedObservationSessionStoppedByUser ||
                        row.payload is ArchivedScreenIgnoredByUser || row.payload is ArchivedMatchEnded)
                }
            }) return null

        val evidence = listOf(outgoing.row, outgoing.image, attacker.row, attacker.image, incoming.row, incoming.image,
            entry, announcement, entryImage, before, beforeImage, after, afterImage).map { it.articleId }
        val entryLight = materialization?.resolve(ballClearVideoNanos, spriteVideoNanos, settledVideoNanos) { pts ->
            visualTime(pts)?.takeIf { it in start until end && it - pts == offset }
        }
        val sendIn = ReplaySendInVisualInterval(requireNotNull(outgoing.species.speciesId), incoming.species.speciesName,
            requireNotNull(incoming.species.speciesId), at(departureVideoNanos), at(bodyClearVideoNanos), at(ballVideoNanos),
            at(ballClearVideoNanos), at(spriteVideoNanos), settled, review.recordingSha256, evidence, entryLight)
        val entryFraming = framing?.resolve(sendIn, end) { pts -> visualTime(pts)?.takeIf { it - pts == offset } }
        val clock = ReplayCalibratedVideoClock(start..start, countDropVideoNanos..settledVideoNanos, offset..offset)
        val faintId = "replay-team-loss:OPPONENT:$afterBallCountArticleId"
        val visual = ReplayReviewedOpponentFaintReplacement(outgoing.combatant(), incoming.combatant(), faintId, cry,
            sendIn, ReplayFaintVisualInterval(at(departureVideoNanos), at(bodyClearVideoNanos), contraction = false),
            beforeCount, afterCount, drop, at(lastVisibleVideoNanos), at(emptyHpVideoNanos), at(hpClearVideoNanos),
            badge, banner, at(hpReturnVideoNanos), incomingHpFraction,
            motion?.resolve(clock, sendIn, drop, at(departureVideoNanos), at(emptyHpVideoNanos), at(hpClearVideoNanos),
                at(hpReturnVideoNanos), incomingHpFraction), bodyHiddenAtNanos = at(bodyHiddenVideoNanos),
            hidesInferredTimer = noOpponentDecisionTimer)
        return ReplayReviewedCountHandoff(afterBallCountArticleId, attacker.combatant(), visual,
            ReplayIdentityObservation("OPPONENT", incoming.species.speciesName, incoming.species.speciesId, badge,
                "SOURCE-REVIEWED OPPONENT HANDOFF", sourceId = ReplayVideoReview.ENTRY_SOURCE,
                articleId = entry.articleId, evidenceArticleIds = evidence), evidence, entryFraming)
    }

    private fun ArchivedRealityArticle.pokeBallCount(): Int? = (payload as? ArchivedOpponentBattleResourceCountMeasured)
        ?.takeIf { sourceId == "OPPONENT_POKE_BALLS_WITNESS" && it.resource == "POKE_BALLS" &&
            it.maximumCount == 3 && it.visibleCount in 1..3 }?.visibleCount

    private data class NamedBadge(val row: ArchivedRealityArticle, val image: ArchivedRealityArticle,
                                  val species: ArchivedActivePokemonSpeciesWitnessed, val at: Long) {
        fun combatant() = ReplayCombatant(species.speciesName, species.speciesId, at, "NATIVE BADGE")
    }

    private companion object {
        const val MAX_COUNT_BRACKET = 45_000_000_000L
        const val MAX_BADGE_DISTANCE = 8_000_000_000L
        fun key(name: String) = TeamLossResolver.speciesKey(name)
    }
}

internal data class ReplayReviewedCountHandoff(
    val afterCountArticleId: String,
    val attacker: ReplayCombatant,
    val visual: ReplayReviewedOpponentFaintReplacement,
    val incomingIdentity: ReplayIdentityObservation,
    val sourceArticleIds: List<String>,
    val framing: ReplayReplacementFraming? = null,
)
