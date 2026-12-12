package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import kotlinx.serialization.Serializable

/** Native video review of one living opponent handoff, with archive anchors at both ends. */
@Serializable
data class ReplayOpponentSwitchVideoReview(
    val outgoingBadgeArticleId: String,
    val outgoingBadgeCropArticleId: String,
    val incomingBadgeArticleId: String,
    val incomingBadgeCropArticleId: String,
    val priorBallCountArticleId: String,
    val subsequentBallCountArticleId: String,
    val entryVideoNanos: Long,
    val ballVideoNanos: Long,
    val ballClearVideoNanos: Long,
    val spriteVideoNanos: Long,
    val settledVideoNanos: Long,
    val withdrawalVideoNanos: Long? = null,
    val materialization: ReplaySendInMaterializationReview? = null,
)

/** Non-null artwork can show an empty field. No presentation changes the combatant ledger. */
data class ReplayOpponentSwitchArtwork(val combatant: ReplayCombatant?, val pose: ReplaySendInPose?)

internal data class ReplayReviewedOpponentSwitch(
    val source: ReplayOpponentSwitchVideoReview,
    val outgoing: ReplayCombatant,
    val incoming: ReplayCombatant,
    val interval: ReplaySendInVisualInterval,
) {
    fun at(cursor: Long): ReplayOpponentSwitchArtwork? {
        if (cursor !in interval.departureAtNanos until incoming.identityEstablishedAtNanos) return null
        val combatant = when {
            cursor < interval.clearAtNanos -> outgoing
            cursor >= interval.spriteAtNanos -> incoming
            else -> null
        }
        return ReplayOpponentSwitchArtwork(combatant, ReplaySendInPose.at(interval, cursor))
    }
}

internal fun resolveReviewedOpponentSwitches(
    archive: MatchArchive,
    review: ReplayVideoReview,
    handoffs: List<ReplayOpponentSwitchVideoReview>,
    clock: ReplayCalibratedVideoClock?,
): List<ReplayReviewedOpponentSwitch> {
    if (handoffs.isEmpty() || archive.matchId != review.matchId || !OPPONENT_REVIEW_SHA.matches(review.recordingSha256) ||
        review.videoAtGoNanos !in 0..OPPONENT_REVIEW_MAX_VIDEO_NANOS || handoffs.size > 32) return emptyList()
    val rows = archive.articles.filter { it.matchId == archive.matchId }
    val byId = rows.groupBy { it.articleId }
    fun row(id: String) = byId[id]?.singleOrNull()
    val go = rows.singleOrNull { it.payload == ArchivedMatchStarted }?.takeIf { it.articleId == review.startArticleId }
        ?.monotonicTimeNanos?.takeIf { it in 0..Long.MAX_VALUE - OPPONENT_REVIEW_MAX_VIDEO_NANOS } ?: return emptyList()
    val end = rows.filter { it.payload is ArchivedMatchEnded }.mapNotNull { it.monotonicTimeNanos }.minOrNull()
        ?: return emptyList()
    val visualAt = review.visualTime(go, clock)
    val playerRoster = ArchivedPlayerTeamConfiguration(rows).rosterSlotsAt(go, includeConfigured = false)
    val speciesKey = TeamRosterSpeciesAttributor::speciesKey
    val playerSpecies = playerRoster.values.map(speciesKey).toSet()
    if (playerRoster.keys != setOf(1, 2, 3) || playerSpecies.size != 3) return emptyList()

    fun nativeBadge(articleId: String, cropId: String): ReplayCombatant? {
        val badge = row(articleId) ?: return null
        val at = badge.monotonicTimeNanos?.takeIf { it in go until end } ?: return null
        val identity = badge.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
        if (badge.sourceId != "OPPONENT_SPECIES_OVERLAY_PIPELINE" || identity.side != "OPPONENT" ||
            identity.speciesId?.let { it > 0 } != true || identity.speciesName.isBlank() ||
            identity.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") != true ||
            !identity.ocrText?.trim().equals(identity.speciesName, true) || badge.confidence?.let { it in .8f..1f } != true ||
            cropId !in badge.evidenceReferences.orEmpty()) return null
        val capture = row(cropId) ?: return null
        val crop = capture.payload as? ArchivedCropCaptured ?: return null
        if (capture.sourceId != "OPPONENT_ACTIVE_SPECIES_TEXT_CAPTURE" || capture.monotonicTimeNanos != at ||
            crop.cropName != "OpponentActiveSpeciesTextCrop" || crop.nativeTeamBadgePresent != true ||
            crop.mediaType != "image/png" || crop.byteCount <= 0 || crop.overlayBounds != null ||
            !OPPONENT_REVIEW_SHA.matches(crop.sha256) || crop.artifactPath != "artifacts/crops/sha256/${crop.sha256}.png" ||
            crop.cropLeft !in 0 until crop.cropRight || crop.cropRight > crop.sourceWidth ||
            crop.cropTop !in 0 until crop.cropBottom || crop.cropBottom > crop.sourceHeight) return null
        return ReplayCombatant(identity.speciesName, identity.speciesId, at)
    }

    fun nativeBallCount(id: String): Pair<Long, Int>? {
        val article = row(id) ?: return null
        val count = article.payload as? ArchivedOpponentBattleResourceCountMeasured ?: return null
        val at = article.monotonicTimeNanos?.takeIf { it in go until end } ?: return null
        if (article.sourceId != "OPPONENT_POKE_BALLS_WITNESS" || count.resource != "POKE_BALLS" ||
            count.maximumCount != 3 || count.visibleCount !in 2..3) return null
        return at to count.visibleCount
    }

    val eligible = handoffs.distinct().mapNotNull { handoff ->
        val videoTimes = listOfNotNull(handoff.withdrawalVideoNanos, handoff.entryVideoNanos, handoff.ballVideoNanos,
            handoff.ballClearVideoNanos, handoff.spriteVideoNanos, handoff.settledVideoNanos)
        if (videoTimes.any { it !in review.videoAtGoNanos..OPPONENT_REVIEW_MAX_VIDEO_NANOS } ||
            videoTimes.zipWithNext().any { (earlier, later) -> earlier >= later }) return@mapNotNull null
        val times = videoTimes.associateWith { visualAt(it) ?: return@mapNotNull null }
        val departure = times.getValue(handoff.withdrawalVideoNanos ?: handoff.entryVideoNanos)
        val clear = times.getValue(handoff.entryVideoNanos)
        val settled = times.getValue(handoff.settledVideoNanos)
        val old = nativeBadge(handoff.outgoingBadgeArticleId, handoff.outgoingBadgeCropArticleId) ?: return@mapNotNull null
        val next = nativeBadge(handoff.incomingBadgeArticleId, handoff.incomingBadgeCropArticleId) ?: return@mapNotNull null
        val oldId = old.speciesId ?: return@mapNotNull null
        val nextId = next.speciesId ?: return@mapNotNull null
        val priorCount = nativeBallCount(handoff.priorBallCountArticleId) ?: return@mapNotNull null
        val subsequentCount = nativeBallCount(handoff.subsequentBallCountArticleId) ?: return@mapNotNull null

        if (oldId == nextId || speciesKey(old.speciesName) == speciesKey(next.speciesName) ||
            speciesKey(old.speciesName) in playerSpecies || speciesKey(next.speciesName) in playerSpecies ||
            old.identityEstablishedAtNanos >= departure || settled >= next.identityEstablishedAtNanos ||
            priorCount.first >= departure || subsequentCount.first <= next.identityEstablishedAtNanos ||
            priorCount.second != subsequentCount.second) return@mapNotNull null

        // Check the entire bridge between native badges, including the archive's delayed identity interval.
        val badgeBridge = old.identityEstablishedAtNanos..next.identityEstablishedAtNanos
        val countBridge = priorCount.first..subsequentCount.first
        val reviewedIdentity = clear..next.identityEstablishedAtNanos
        if (rows.any { article ->
                val at = article.monotonicTimeNanos ?: return@any false
                when (val payload = article.payload) {
                    is ArchivedActivePokemonSpeciesWitnessed -> {
                        val validId = if (at in reviewedIdentity) nextId else oldId
                        at in badgeBridge && when (payload.side) {
                            "OPPONENT" -> payload.speciesId != validId
                            "PLAYER" -> payload.speciesId == oldId || payload.speciesId == nextId
                            else -> false
                        }
                    }
                    is ArchivedActivePokemonFaintedWitnessed -> at in countBridge && payload.side == "OPPONENT"
                    is ArchivedOpponentBattleResourceCountMeasured -> at in countBridge &&
                        payload.resource == "POKE_BALLS" && payload.visibleCount in 1..3 && payload.visibleCount != priorCount.second
                    ArchivedObservationRestartedByUser, ArchivedScreenIgnoredByUser, ArchivedObservationSessionStoppedByUser,
                    is ArchivedMatchEnded ->
                        at in badgeBridge || at in countBridge
                    else -> (at in badgeBridge || at in countBridge) && isReplayConnectionInterruption(article)
                }
            }) return@mapNotNull null

        ReplayReviewedOpponentSwitch(handoff, old, next, ReplaySendInVisualInterval(
            previousSpeciesId = oldId,
            species = next.speciesName,
            speciesId = nextId,
            departureAtNanos = departure,
            clearAtNanos = clear,
            ballAtNanos = times.getValue(handoff.ballVideoNanos),
            ballClearAtNanos = times.getValue(handoff.ballClearVideoNanos),
            spriteAtNanos = times.getValue(handoff.spriteVideoNanos),
            settledAtNanos = settled,
            recordingSha256 = review.recordingSha256,
            evidenceArticleIds = listOf(review.startArticleId, handoff.outgoingBadgeArticleId,
                handoff.outgoingBadgeCropArticleId, handoff.incomingBadgeArticleId, handoff.incomingBadgeCropArticleId,
                handoff.priorBallCountArticleId, handoff.subsequentBallCountArticleId),
            materialization = handoff.materialization?.resolve(
                handoff.ballClearVideoNanos, handoff.spriteVideoNanos, handoff.settledVideoNanos,
                visualAt,
            ),
        ))
    }
    return eligible.filter { candidate ->
        eligible.none { other -> candidate != other &&
            candidate.interval.departureAtNanos < other.incoming.identityEstablishedAtNanos &&
            other.interval.departureAtNanos < candidate.incoming.identityEstablishedAtNanos }
    }.sortedBy { it.interval.departureAtNanos }
}

private val OPPONENT_REVIEW_SHA = Regex("[a-f0-9]{64}")
private const val OPPONENT_REVIEW_MAX_VIDEO_NANOS = 3_600_000_000_000L
