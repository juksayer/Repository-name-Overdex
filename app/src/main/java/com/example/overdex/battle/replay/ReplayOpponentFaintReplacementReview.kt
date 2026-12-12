package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedAudioCaptured
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import kotlinx.serialization.Serializable

/** Native artwork boundaries for an opponent replacement with an independently archived faint. */
@Serializable
data class ReplayOpponentFaintReplacementReview(
    val outgoingIdentityArticleId: String,
    val outgoingBadgeTextArticleId: String,
    val outgoingBadgeCropArticleId: String,
    val beforeHpArticleId: String,
    val incomingIdentityArticleId: String,
    val incomingAnnouncementArticleId: String,
    val incomingAnnouncementCropArticleId: String,
    val afterHpArticleId: String,
    val faintArticleId: String,
    val beforeBallCountArticleId: String,
    val afterBallCountArticleId: String,
    val ballCountBefore: Int,
    val ballCountAfter: Int,
    val ballCountDropVideoNanos: Long,
    val lastVisibleVideoNanos: Long,
    val departureVideoNanos: Long,
    val emptyHpVideoNanos: Long,
    val fieldClearVideoNanos: Long,
    val hpClearVideoNanos: Long,
    val badgeVideoNanos: Long,
    val bannerVideoNanos: Long,
    val ballVideoNanos: Long,
    val ballClearVideoNanos: Long,
    val spriteVideoNanos: Long,
    val hpReturnVideoNanos: Long,
    val settledVideoNanos: Long,
    val departureAudioArticleId: String? = null,
    val entranceAudioArticleId: String? = null,
    val materialization: ReplaySendInMaterializationReview? = null,
    val motion: ReplayOpponentReplacementMotionReview? = null,
) {
    internal fun resolve(
        archive: MatchArchive,
        clock: ReplayCalibratedVideoClock,
        start: Long,
        end: Long,
        recordingSha256: String,
    ): ReplayReviewedOpponentFaintReplacement? {
        if (!SHA256.matches(recordingSha256) || start < 0L || end <= start || end > Long.MAX_VALUE - MAX_SUPPORT_NANOS ||
            ballCountBefore !in 2..3 || ballCountAfter != ballCountBefore - 1 || !orderedFrames()) return null
        val pts = listOf(ballCountDropVideoNanos, lastVisibleVideoNanos, departureVideoNanos, emptyHpVideoNanos,
            fieldClearVideoNanos, hpClearVideoNanos, badgeVideoNanos, bannerVideoNanos, ballVideoNanos,
            ballClearVideoNanos, spriteVideoNanos, hpReturnVideoNanos, settledVideoNanos)
        fun calibrated(pts: Long) = clock.nativeVideoToArchiveNanos(pts)?.takeIf { it in start until end }
        val mapped = pts.associateWith { calibrated(it) ?: return null }
        fun at(pts: Long) = mapped.getValue(pts)
        val drop = at(ballCountDropVideoNanos)
        val fieldClear = at(fieldClearVideoNanos)
        val settled = at(settledVideoNanos)
        val hpReturn = at(hpReturnVideoNanos)
        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val byId = rows.groupBy { it.articleId }
        fun row(id: String) = byId[id]?.singleOrNull()?.takeIf { it.monotonicTimeNanos in start until end }

        val outgoingArticle = row(outgoingIdentityArticleId) ?: return null
        val outgoing = outgoingArticle.exactOpponentIdentity() ?: return null
        val incomingArticle = row(incomingIdentityArticleId) ?: return null
        val incoming = incomingArticle.exactOpponentIdentity() ?: return null
        if (outgoing.speciesId == incoming.speciesId || key(outgoing.speciesName) == key(incoming.speciesName) ||
            outgoing.identityEstablishedAtNanos !in (drop - MAX_SUPPORT_NANOS) until drop ||
            incoming.identityEstablishedAtNanos !in at(badgeVideoNanos)..(settled + MAX_SUPPORT_NANOS)) return null

        val outgoingLabel = row(outgoingBadgeTextArticleId) ?: return null
        val outgoingCrop = row(outgoingBadgeCropArticleId) ?: return null
        if (!outgoingLabel.sourceId.startsWith("OPPONENT_SPECIES_OVERLAY_PIPELINE_OCR_") ||
            (outgoingLabel.payload as? ArchivedRawText)?.value?.trim()?.equals(outgoing.speciesName, true) != true ||
            outgoingLabel.monotonicTimeNanos != outgoingCrop.monotonicTimeNanos ||
            outgoingBadgeCropArticleId !in outgoingLabel.references() || !outgoingCrop.isSpeciesBadge() ||
            outgoingLabel.monotonicTimeNanos !in maxOf(outgoing.identityEstablishedAtNanos, drop - MAX_OLD_BADGE_NANOS) until drop)
            return null

        val incomingBanner = row(incomingAnnouncementArticleId) ?: return null
        val incomingCrop = row(incomingAnnouncementCropArticleId) ?: return null
        val announcedName = (incomingBanner.payload as? ArchivedRawText)?.value?.trim()
            ?.let(NAMED_MOVE::matchEntire)?.groupValues?.get(1)
        if (incomingBanner.sourceId != "ANNOUNCEMENT_WITNESS" || announcedName == null ||
            key(announcedName) != key(incoming.speciesName) ||
            incomingAnnouncementCropArticleId !in incomingBanner.references() ||
            incomingBanner.monotonicTimeNanos != incomingCrop.monotonicTimeNanos ||
            incomingCrop.nativeCrop("ANNOUNCEMENT_CROP_CAPTURE", "AnnouncementCrop") == null ||
            incomingBanner.monotonicTimeNanos !in at(bannerVideoNanos)..(settled + MAX_SUPPORT_NANOS)) return null
        val incomingWitnesses = incomingArticle.references().mapNotNull(::row)
        val incomingBadge = incomingWitnesses.singleOrNull {
            it.monotonicTimeNanos == incoming.identityEstablishedAtNanos && it.isSpeciesBadge()
        } ?: return null
        val incomingUse = incomingWitnesses.singleOrNull {
            it.sourceId == "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS" && it.payload == ArchivedChargeMoveUsedAnnounced &&
                it.monotonicTimeNanos == incomingBanner.monotonicTimeNanos && incomingAnnouncementArticleId in it.references()
        } ?: return null

        val beforeCount = row(beforeBallCountArticleId)?.takeIf { it.hasBallCount(ballCountBefore) } ?: return null
        val afterCount = row(afterBallCountArticleId)?.takeIf { it.hasBallCount(ballCountAfter) } ?: return null
        val faintArticle = row(faintArticleId) ?: return null
        val witnessedFaint = faintArticle.payload as? ArchivedActivePokemonFaintedWitnessed ?: return null
        val faintSourceAt = faintArticle.monotonicTimeNanos ?: return null
        val faintSpecies = witnessedFaint.speciesName ?: return null
        val faintReferences = faintArticle.references()
        if (faintArticle.sourceId != "OPPONENT_POKEMON_FAINT_WITNESS" ||
            faintArticle.confidence?.let { it in .8f..1f } != true ||
            witnessedFaint.side != "OPPONENT" || witnessedFaint.speciesId != outgoing.speciesId ||
            key(faintSpecies) != key(outgoing.speciesName) ||
            witnessedFaint.basis != "OPPONENT_POKE_BALL_COUNT_DECREASE" ||
            !faintReferences.containsAll(listOf(outgoingIdentityArticleId, incomingIdentityArticleId, beforeBallCountArticleId,
                afterBallCountArticleId)) || beforeCount.monotonicTimeNanos !in (drop - MAX_SUPPORT_NANOS) until drop ||
            afterCount.monotonicTimeNanos !in drop..(settled + MAX_SUPPORT_NANOS) ||
            faintSourceAt != afterCount.monotonicTimeNanos) return null

        val before = row(beforeHpArticleId) ?: return null
        val after = row(afterHpArticleId) ?: return null
        val beforeHp = before.completeOpponentHp() ?: return null
        val afterHp = after.completeOpponentHp() ?: return null
        if (before.monotonicTimeNanos !in (drop - MAX_NEAR_HP_NANOS) until drop ||
            after.monotonicTimeNanos !in hpReturn..(settled + MAX_NEAR_HP_NANOS) ||
            beforeHp.appearanceStartedAtNanos?.let { it > before.monotonicTimeNanos!! } == true ||
            afterHp.appearanceStartedAtNanos?.let { it < fieldClear || it > after.monotonicTimeNanos!! } == true ||
            beforeHp.sourceWidth != afterHp.sourceWidth || beforeHp.sourceHeight != afterHp.sourceHeight ||
            beforeHp.upperLivingFraction() >= afterHp.lowerLivingFraction()) return null

        val beforeAudio = departureAudioArticleId?.let { row(it) ?: return null }
        val afterAudio = entranceAudioArticleId?.let { row(it) ?: return null }
        if ((beforeAudio == null) != (afterAudio == null)) return null
        if (beforeAudio != null && afterAudio != null) {
            val first = beforeAudio.playbackAudio() ?: return null
            val second = afterAudio.playbackAudio() ?: return null
            if (first.sha256 == second.sha256 ||
                beforeAudio.monotonicTimeNanos !in (drop - MAX_NEAR_AUDIO_NANOS)..fieldClear ||
                afterAudio.monotonicTimeNanos !in at(ballClearVideoNanos)..(settled + MAX_NEAR_AUDIO_NANOS)) return null
        }

        val identityBridge = outgoingLabel.monotonicTimeNanos!!..incoming.identityEstablishedAtNanos
        if (rows.any { article ->
                val time = article.monotonicTimeNanos ?: return@any false
                when (val payload = article.payload) {
                    is ArchivedActivePokemonSpeciesWitnessed -> time in identityBridge && when (payload.side) {
                        "OPPONENT" -> payload.speciesId?.let { id ->
                            id != if (time < at(badgeVideoNanos)) outgoing.speciesId else incoming.speciesId
                        } == true
                        "PLAYER" -> payload.speciesId == outgoing.speciesId || payload.speciesId == incoming.speciesId
                        else -> false
                    }
                    is ArchivedActivePokemonFaintedWitnessed ->
                        time in drop..settled && payload.side == "OPPONENT" && payload.speciesId != outgoing.speciesId
                    is ArchivedOpponentBattleResourceCountMeasured -> time in drop..settled &&
                        payload.resource == "POKE_BALLS" && payload.maximumCount == 3 &&
                        payload.visibleCount in 1..3 && payload.visibleCount != ballCountAfter
                    else -> time in drop..settled && (payload is ArchivedMatchEnded ||
                        payload == ArchivedObservationRestartedByUser || payload == ArchivedObservationSessionStoppedByUser ||
                        payload == ArchivedScreenIgnoredByUser || isReplayConnectionInterruption(article))
                }
            }) return null

        val evidence = listOfNotNull(outgoingIdentityArticleId, outgoingBadgeTextArticleId, outgoingBadgeCropArticleId,
            beforeHpArticleId, incomingIdentityArticleId, incomingAnnouncementArticleId, incomingAnnouncementCropArticleId,
            incomingBadge.articleId, incomingUse.articleId, afterHpArticleId, faintArticleId, beforeBallCountArticleId,
            afterBallCountArticleId, departureAudioArticleId, entranceAudioArticleId)
        // The body, ball and light are drawn from native frames. Performed attacks,
        // the archived HP samples, and the resolution of the faint have separate clocks.
        val sendIn = ReplaySendInVisualInterval(requireNotNull(outgoing.speciesId), incoming.speciesName,
            requireNotNull(incoming.speciesId), at(departureVideoNanos), fieldClear, at(ballVideoNanos),
            at(ballClearVideoNanos), at(spriteVideoNanos), settled, recordingSha256, evidence,
            materialization?.resolve(ballClearVideoNanos, spriteVideoNanos, settledVideoNanos, ::calibrated))
        val departure = at(departureVideoNanos)
        val emptyHp = at(emptyHpVideoNanos)
        val hpClear = at(hpClearVideoNanos)
        val afterHpFraction = afterHp.liveColumns.toFloat() / afterHp.interiorColumns
        return ReplayReviewedOpponentFaintReplacement(
            outgoing = outgoing,
            incoming = incoming,
            faintArticleId = faintArticleId,
            faintSourceAtNanos = faintSourceAt,
            sendIn = sendIn,
            faint = ReplayFaintVisualInterval(departure, fieldClear, contraction = true),
            ballCountBefore = ballCountBefore,
            ballCountAfter = ballCountAfter,
            ballCountDropAtNanos = drop,
            lastVisibleAtNanos = at(lastVisibleVideoNanos),
            emptyHpAtNanos = emptyHp,
            hpClearAtNanos = hpClear,
            badgeAtNanos = at(badgeVideoNanos),
            bannerAtNanos = at(bannerVideoNanos),
            hpReturnAtNanos = hpReturn,
            afterHpFraction = afterHpFraction,
            motion = motion?.resolve(clock, sendIn, drop, departure, emptyHp, hpClear, hpReturn, afterHpFraction),
        )
    }

    private fun orderedFrames() = ballCountDropVideoNanos in 0L..lastVisibleVideoNanos &&
        lastVisibleVideoNanos < departureVideoNanos && departureVideoNanos < fieldClearVideoNanos &&
        emptyHpVideoNanos in departureVideoNanos..fieldClearVideoNanos &&
        hpClearVideoNanos in fieldClearVideoNanos..ballVideoNanos &&
        badgeVideoNanos in fieldClearVideoNanos..bannerVideoNanos &&
        bannerVideoNanos <= ballVideoNanos && ballVideoNanos < ballClearVideoNanos &&
        ballClearVideoNanos < spriteVideoNanos && hpReturnVideoNanos in spriteVideoNanos..settledVideoNanos &&
        spriteVideoNanos < settledVideoNanos && settledVideoNanos - ballCountDropVideoNanos <= MAX_VISUAL_NANOS

    private companion object {
        const val MAX_VISUAL_NANOS = 6_000_000_000L
        const val MAX_SUPPORT_NANOS = 42_000_000_000L
        const val MAX_OLD_BADGE_NANOS = 12_000_000_000L
        const val MAX_NEAR_HP_NANOS = 2_000_000_000L
        const val MAX_NEAR_AUDIO_NANOS = 1_000_000_000L
        val SHA256 = Regex("[a-fA-F0-9]{64}")
        val NAMED_MOVE = Regex("^([^!\\n]+?) used ([^!\\n]+)!$", RegexOption.IGNORE_CASE)

        fun key(species: String) = TeamRosterSpeciesAttributor.speciesKey(species)
        fun ArchivedRealityArticle.references() = predecessorIds + evidenceReferences.orEmpty()

        fun ArchivedRealityArticle.exactOpponentIdentity(): ReplayCombatant? {
            val identity = payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
            val at = monotonicTimeNanos ?: return null
            if (sourceId !in setOf("ANNOUNCEMENT_SPECIES_ROSTER_ATTRIBUTION_WITNESS", "OPPONENT_SPECIES_OVERLAY_PIPELINE") ||
                identity.side != "OPPONENT" || identity.speciesId?.let { it > 0 } != true || identity.speciesName.isBlank() ||
                identity.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") != true ||
                confidence?.let { it in .8f..1f } != true) return null
            val name = identity.ocrText?.trim()?.let { text ->
                if (sourceId == "OPPONENT_SPECIES_OVERLAY_PIPELINE") text else NAMED_MOVE.matchEntire(text)?.groupValues?.get(1)
            } ?: return null
            if (key(name) != key(identity.speciesName)) return null
            return ReplayCombatant(identity.speciesName, identity.speciesId, at)
        }

        fun ArchivedRealityArticle.isSpeciesBadge() =
            nativeCrop("OPPONENT_ACTIVE_SPECIES_TEXT_CAPTURE", "OpponentActiveSpeciesTextCrop")
                ?.let { it.nativeTeamBadgePresent != false } == true

        fun ArchivedRealityArticle.nativeCrop(source: String, name: String) = (payload as? ArchivedCropCaptured)?.takeIf {
            sourceId == source && it.cropName == name && it.mediaType == "image/png" && it.overlayBounds == null &&
                it.byteCount > 0 && SHA256.matches(it.sha256) && it.artifactPath == "artifacts/crops/sha256/${it.sha256}.png" &&
                it.cropLeft in 0 until it.cropRight && it.cropRight <= it.sourceWidth &&
                it.cropTop in 0 until it.cropBottom && it.cropBottom <= it.sourceHeight
        }

        fun ArchivedRealityArticle.hasBallCount(expected: Int) = (payload as? ArchivedOpponentBattleResourceCountMeasured)
            ?.let { sourceId == "OPPONENT_POKE_BALLS_WITNESS" && it.resource == "POKE_BALLS" &&
                it.maximumCount == 3 && it.visibleCount == expected } == true

        fun ArchivedRealityArticle.completeOpponentHp() = (payload as? ArchivedCompleteHpBarObserved)?.takeIf {
            sourceId == "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS" && it.side == "OPPONENT" && it.status == "LIVE_COLOR" &&
                it.barLeft in 0 until it.barRight && it.barRight <= it.sourceWidth &&
                it.barTop in 0 until it.barBottom && it.barBottom <= it.sourceHeight &&
                it.interiorColumns in 1..(it.barRight - it.barLeft) && it.liveColumns in 1..it.interiorColumns &&
                it.damageColumns == 0 && confidence?.let { score -> score in .8f..1f } == true &&
                it.unmaskedUncertainColumns?.let { columns -> columns in 0..(it.interiorColumns / 3) } == true
        }

        fun ArchivedCompleteHpBarObserved.lowerLivingFraction() =
            (liveColumns - requireNotNull(unmaskedUncertainColumns)).coerceAtLeast(0).toFloat() / interiorColumns

        fun ArchivedCompleteHpBarObserved.upperLivingFraction() =
            (liveColumns + requireNotNull(unmaskedUncertainColumns)).coerceAtMost(interiorColumns).toFloat() / interiorColumns

        fun ArchivedRealityArticle.playbackAudio() = (payload as? ArchivedAudioCaptured)?.takeIf {
            sourceId == "FAST_MOVE_STREAM_AUDIO_CAPTURE" && it.captureSource == "PLAYBACK_POKEMON_GO" &&
                it.cueKind == "FAST_MOVE_AUDIO_STREAM" && it.mediaType == "audio/wav" && it.byteCount > 0 &&
                it.durationNanos in 1..2_000_000_000L && SHA256.matches(it.sha256) &&
                it.artifactPath == "artifacts/audio/sha256/${it.sha256}.wav"
        }
    }
}

internal data class ReplayReviewedOpponentFaintReplacement(
    val outgoing: ReplayCombatant,
    val incoming: ReplayCombatant,
    val faintArticleId: String,
    val faintSourceAtNanos: Long,
    val sendIn: ReplaySendInVisualInterval,
    val faint: ReplayFaintVisualInterval,
    val ballCountBefore: Int,
    val ballCountAfter: Int,
    val ballCountDropAtNanos: Long,
    val lastVisibleAtNanos: Long,
    val emptyHpAtNanos: Long,
    val hpClearAtNanos: Long,
    val badgeAtNanos: Long,
    val bannerAtNanos: Long,
    val hpReturnAtNanos: Long,
    val afterHpFraction: Float,
    val motion: ReplayOpponentReplacementMotion?,
    val bodyHiddenAtNanos: Long = faint.startedAtNanos,
    val hidesInferredTimer: Boolean = false,
)
