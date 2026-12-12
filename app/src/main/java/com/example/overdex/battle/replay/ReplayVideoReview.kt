package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs

/** Optional local frame review. It never adds a machine observation to the source ZIP. */
@Serializable
data class ReplayVideoReview(
    val matchId: String,
    val startArticleId: String,
    val recordingSha256: String,
    val videoAtGoNanos: Long,
    val entry: Entry? = null,
    val charges: List<Charge> = emptyList(),
    val departure: Departure? = null,
    val cameraHpArticleIds: List<String> = emptyList(),
    val interruptedQte: InterruptedQte? = null,
    val qteBlackout: QteBlackout? = null,
    val sendIns: List<SendIn> = emptyList(),
    val opponentSwitches: List<ReplayOpponentSwitchVideoReview> = emptyList(),
    val fastMoveMotion: List<ReplayFastMoveVisualReview> = emptyList(),
    val fastMoveEffects: List<ReplayFastMoveEffectReview> = emptyList(),
    val faintMotion: List<ReplayFaintMotionReview> = emptyList(),
    val clockCalibration: ReplayVideoClockCalibration? = null,
    val chargedMoveMotion: List<ReplayChargedMoveVisualReview> = emptyList(),
    val pendingHpTrails: List<ReplayPendingHpTrailReview> = emptyList(),
    val receivingCharges: List<ReplayReceivingChargeVisualReview> = emptyList(),
    val receivingFinishes: List<ReplayReceivingFinishVisualReview> = emptyList(),
    val resultTransition: ReplayResultTransitionReview? = null,
    val countdown: ReplayCountdownVideoReview? = null,
    val playerChargeHits: List<ReplayPlayerChargeHitReview> = emptyList(),
    val shieldedPlayerCharges: List<ReplayPlayerShieldedChargeReview> = emptyList(),
    val opponentFaintReplacements: List<ReplayOpponentFaintReplacementReview> = emptyList(),
    val fastMoveReceptions: List<ReplayFastMoveReceptionReview> = emptyList(),
    val receivingHits: List<ReplayReceivingHitVisualReview> = emptyList(),
    val receivingFaints: List<ReplayReceivingFaintVisualReview> = emptyList(),
    val receivingPanelShields: List<ReplayReceivingPanelShieldVisualReview> = emptyList(),
    val opponentCountHandoffs: List<ReplayOpponentCountHandoffReview> = emptyList(),
    val sourceReviewedFastMoveUses: List<ReplaySourceReviewedFastMoveUse> = emptyList(),
    val stalledReceivingCharges: List<ReplayStalledReceivingChargeReview> = emptyList(),
    val localResultTransition: ReplayReviewedLocalResult? = null,
    @Transient internal val verifiedRecordingSha256: String? = null,
) {
    @Serializable data class Entry(val species: String, val speciesId: Int, val cropArticleId: String, val videoNanos: Long)
    @Serializable data class Charge(val species: String, val move: String, val bannerArticleId: String, val blockVideoNanos: Long)
    @Serializable data class Departure(val species: String, val speciesId: Int, val lastBallArticleId: String, val videoNanos: Long)

    /** Source frames from one player handoff, linked to an archived crop in the empty interval. */
    @Serializable data class SendIn(
        val previousSpecies: String,
        val previousSpeciesId: Int,
        val previousRosterArticleId: String,
        val species: String,
        val speciesId: Int,
        val rosterArticleId: String,
        val emptyTerritoryCropArticleId: String? = null,
        val departureVideoNanos: Long,
        val clearVideoNanos: Long,
        val ballVideoNanos: Long,
        val ballClearVideoNanos: Long,
        val spriteVideoNanos: Long,
        val settledVideoNanos: Long,
        val materialization: ReplaySendInMaterializationReview? = null,
        /** Matched crop during arrival. Full video supplies the earlier empty-field interval. */
        val arrivalFrame: ReplayVideoClockCalibration.Anchor? = null,
    )

    /** Reviewed source-frame order, not something inferred from a missing archive frame. */
    @Serializable data class InterruptedQte(
        val opponent: String,
        val lastBallArticleId: String,
        val livingHpArticleId: String,
        val qteArticleId: String,
        val playerBeforeVideoNanos: Long,
        val opponentDuringVideoNanos: Long,
        val playerReturnedVideoNanos: Long,
        val blackoutVideoNanos: Long,
    )

    /** The live QTE fades to black with its targets still visible; no defender cut is necessary. */
    @Serializable data class QteBlackout(
        val opponent: String,
        val lastBallArticleId: String,
        val livingHpArticleId: String,
        val qteArticleId: String,
        val getReadyArticleId: String,
        val activeQteVideoNanos: Long,
        val blackoutVideoNanos: Long,
        val targetsOverBlackVideoNanos: Long,
        val winVideoNanos: Long,
    )

    /** Approximate GO-based mapping for older reviews without a calibrated frame clock. */
    internal fun at(videoNanos: Long, start: Long) = start + videoNanos - videoAtGoNanos

    internal fun visualTime(start: Long, clock: ReplayCalibratedVideoClock?): (Long) -> Long? =
        if (clock != null) clock::nativeVideoToArchiveNanos else { video -> at(video, start) }

    internal fun calibratedClock(archive: MatchArchive): ReplayCalibratedVideoClock? {
        val calibration = clockCalibration ?: return null
        if (matchId != archive.matchId || !recordingSha256.matches(Regex("[a-f0-9]{64}"))) return null
        return calibration.resolve(archive, startArticleId, videoAtGoNanos)
    }

    internal fun resolveResult(
        archive: MatchArchive,
        clock: ReplayCalibratedVideoClock,
        start: Long,
    ): ReplayResultVisualInterval? {
        val transition = resultTransition ?: return null
        val rows = archive.articles.filter { it.matchId == matchId && it.monotonicTimeNanos != null }
        val results = rows.filter { it.payload is ArchivedMatchEnded }
        if (results.map { it.payload }.distinct().size != 1) return null
        val accepted = results.minBy { requireNotNull(it.monotonicTimeNanos) }
        val anchor = clockCalibration?.anchors?.maxByOrNull(ReplayVideoClockCalibration.Anchor::videoFrameNanos)
            ?: return null
        return transition.resolve(clock, start, accepted, anchor) { id -> rows.singleOrNull { it.articleId == id } }
    }

    internal fun resolveLocalResult(
        archive: MatchArchive,
        start: Long,
        clock: ReplayCalibratedVideoClock?,
    ): ReplayResultVisualInterval? {
        val local = localResultTransition ?: return null
        val visualAt = visualTime(start, clock)
        val rows = archive.articles.filter { it.matchId == matchId && it.monotonicTimeNanos != null }
        val results = rows.filter { it.payload is ArchivedMatchEnded }
        if (results.map { it.payload }.distinct().size != 1) return null
        val accepted = results.minBy { requireNotNull(it.monotonicTimeNanos) }
        val end = requireNotNull(accepted.monotonicTimeNanos)
        val exchange = stalledReceivingCharges.singleOrNull()
            ?.resolve(archive, start, end, verifiedRecordingSha256, visualAt) ?: return null
        return local.resolve(verifiedRecordingSha256, exchange, accepted, start, visualAt) { id ->
            rows.singleOrNull { it.articleId == id }
        }
    }

    internal fun sendInInterval(sendIn: SendIn, start: Long, clock: ReplayCalibratedVideoClock? = null): ReplaySendInVisualInterval? {
        val mapTime = visualTime(start, clock)
        return ReplaySendInVisualInterval(
            previousSpeciesId = sendIn.previousSpeciesId,
            species = sendIn.species,
            speciesId = sendIn.speciesId,
            departureAtNanos = mapTime(sendIn.departureVideoNanos) ?: return null,
            clearAtNanos = mapTime(sendIn.clearVideoNanos) ?: return null,
            ballAtNanos = mapTime(sendIn.ballVideoNanos) ?: return null,
            ballClearAtNanos = mapTime(sendIn.ballClearVideoNanos) ?: return null,
            spriteAtNanos = mapTime(sendIn.spriteVideoNanos) ?: return null,
            settledAtNanos = mapTime(sendIn.settledVideoNanos) ?: return null,
            recordingSha256 = recordingSha256,
            evidenceArticleIds = listOfNotNull(startArticleId, sendIn.previousRosterArticleId, sendIn.rosterArticleId,
                sendIn.arrivalFrame?.cropArticleId ?: sendIn.emptyTerritoryCropArticleId),
            materialization = sendIn.materialization?.resolve(
                sendIn.ballClearVideoNanos, sendIn.spriteVideoNanos, sendIn.settledVideoNanos, mapTime,
            ),
        )
    }

    internal fun checked(archive: MatchArchive): ReplayVideoReview? {
        if (matchId != archive.matchId || !recordingSha256.matches(Regex("[a-f0-9]{64}")) ||
            videoAtGoNanos !in 0..MAX_TIME || charges.size > 16 || cameraHpArticleIds.size > 32) return null
        val rows = archive.articles.filter { it.matchId == matchId }.groupBy { it.articleId }
        fun row(id: String) = rows[id]?.singleOrNull()
        val start = row(startArticleId)?.takeIf { it.payload is ArchivedMatchStarted }?.monotonicTimeNanos ?: return null
        val end = archive.articles.filter { it.matchId == matchId && it.payload is ArchivedMatchEnded }
            .mapNotNull { it.monotonicTimeNanos }.minOrNull() ?: return null
        fun videoTime(time: Long) = time in 0..MAX_TIME && at(time, start) in start..end
        val clock = calibratedClock(archive)
        val visualAt = visualTime(start, clock)
        fun supportedVisualTime(time: Long) = time in videoAtGoNanos..MAX_TIME && visualAt(time)?.let { it <= end } == true
        val checkedEntry = entry?.takeIf {
            val crop = row(it.cropArticleId)
            val at = crop?.monotonicTimeNanos ?: return@takeIf false
            val p = crop.payload as? ArchivedCropCaptured
            videoTime(it.videoNanos) && p?.cropName in setOf("PlayerTerminalVisualCrop", "OpponentTerminalVisualCrop") &&
                at - at(it.videoNanos, start) in 0..1_250_000_000L &&
                archive.articles.any { r -> (r.payload as? ArchivedPlayerTeamRosterSlotWitnessed)?.let { slot ->
                    slot.speciesId == it.speciesId && slot.speciesName.equals(it.species, true)
                } == true && r.matchId == matchId && r.monotonicTimeNanos?.let { t -> t <= start } == true }
        }
        val checkedCharges = charges.distinctBy { it.bannerArticleId }.filter {
            val banner = row(it.bannerArticleId) ?: return@filter false
            val at = banner.monotonicTimeNanos ?: return@filter false
            val text = (banner.payload as? ArchivedRawText)?.value?.trim()?.trimEnd('!', '.') ?: return@filter false
            val full = "${it.species} used ${it.move}"
            val crop = banner.evidenceReferences.orEmpty().mapNotNull(::row).singleOrNull { r ->
                r.monotonicTimeNanos == at && (r.payload as? ArchivedCropCaptured)?.cropName == "AnnouncementCrop"
            } ?: return@filter false
            banner.sourceId == "ANNOUNCEMENT_WITNESS" && crop.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" &&
                it.move.isNotBlank() && text.length >= "${it.species} used X".length &&
                (full.equals(text, true) || full.startsWith("$text ", true)) &&
                videoTime(it.blockVideoNanos) && abs(at(it.blockVideoNanos, start) - at) <= 3_000_000_000L
        }
        val checkedDeparture = departure?.takeIf {
            val count = row(it.lastBallArticleId)
            val p = count?.payload as? ArchivedOpponentBattleResourceCountMeasured
            videoTime(it.videoNanos) && count?.sourceId == "OPPONENT_POKE_BALLS_WITNESS" &&
                p?.resource == "POKE_BALLS" && p.maximumCount == 3 && p.visibleCount == 1 &&
                count.monotonicTimeNanos?.let { t -> t in start until at(it.videoNanos, start) } == true &&
                archive.articles.any { r -> r.matchId == matchId && r.monotonicTimeNanos == end &&
                    (r.payload as? ArchivedMatchEnded)?.result == "WIN" } &&
                end - at(it.videoNanos, start) in 0..10_000_000_000L
        }
        val checkedCamera = cameraHpArticleIds.distinct().filter {
            val hp = row(it)
            val p = hp?.payload as? ArchivedCompleteHpBarObserved
            p?.side == "PLAYER" && p.liveColumns > 0 && hp.sourceId == "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS" &&
                hp.monotonicTimeNanos?.let { t -> checkedCharges.any { c ->
                    t - at(c.blockVideoNanos, start) in -8_000_000_000L..1_000_000_000L
                } } == true
        }
        val checkedQte = ReviewedQteConcession.resolve(archive, this) != null
        val checkedMotion = fastMoveMotion.takeIf { it.size <= 32 }.orEmpty().distinct()
            .groupBy { it.useArticleId }.values.mapNotNull { versions ->
                versions.singleOrNull()?.takeIf { motion ->
                    listOf(motion.onsetVideoNanos, motion.peakVideoNanos, motion.settledVideoNanos,
                        motion.effectVideoNanos).all(::supportedVisualTime) && motion.hasSource(archive)
                }
            }
        val checkedEffects = fastMoveEffects.takeIf { it.size <= 32 }.orEmpty().distinct()
            .groupBy { it.useArticleId }.values.mapNotNull { versions ->
                val effect = versions.map { it.copy(recipientHp = null) }.distinct().singleOrNull()?.takeIf { effect ->
                    effect.attacker.isNotBlank() && effect.recipient.isNotBlank() &&
                        listOf(effect.firstFireVideoNanos, effect.reachesRecipientVideoNanos,
                            effect.firstClearVideoNanos).all(::supportedVisualTime)
                } ?: return@mapNotNull null
                val visualHp = versions.map { it.recipientHp }.distinct().singleOrNull()
                    ?.takeIf { proof -> clock != null && (effect.peerMatchId != null || proof.resolve(effect, clock, ::row) != null) }
                effect.copy(recipientHp = visualHp).takeIf { it.hasSource(archive) }
            }
        val checkedReceptions = if (clock == null) emptyList() else fastMoveReceptions.takeIf { it.size <= 32 }.orEmpty()
            .distinct().groupBy { it.useArticleId }.values.mapNotNull { versions ->
                versions.singleOrNull()?.takeIf { reception ->
                    checkedEffects.none { it.useArticleId == reception.useArticleId } &&
                        supportedVisualTime(reception.lastBeforeLossVideoNanos) &&
                        supportedVisualTime(reception.firstLossVideoNanos) &&
                        reception.hasSource(::row, archive.matchId)
                }
            }
        val checkedFaintMotion = faintMotion.takeIf { it.size <= 6 }.orEmpty().distinct()
            .groupBy { it.faintArticleId }.values.mapNotNull { versions ->
                versions.singleOrNull()?.takeIf { it.checked(::row, ::supportedVisualTime) { video -> requireNotNull(visualAt(video)) } }
            }
        val checkedChargedMotion = chargedMoveMotion.takeIf { it.size <= 16 }.orEmpty().distinct()
            .groupBy { it.chargeArticleId }.values.mapNotNull { versions ->
                val motion = versions.singleOrNull()
                    ?.takeIf { it.checked(::row, ::supportedVisualTime) { video -> requireNotNull(visualAt(video)) } } ?: return@mapNotNull null
                motion.withCheckedDetails(::supportedVisualTime)
            }
        val checkedHpTrails = pendingHpTrails.takeIf { it.size <= 16 }.orEmpty().distinct()
            .groupBy { it.useArticleId }.values.mapNotNull { versions ->
                versions.singleOrNull()?.takeIf { it.hasSource(archive) &&
                    supportedVisualTime(it.firstOrangeVideoNanos) && supportedVisualTime(it.lastOrangeVideoNanos) }
            }
        val checkedReceiving = if (clock == null || receivingCharges.isEmpty()) emptyList() else {
            val supports = ReplayVisibleShield.outcomeShieldEvidence(archive.articles.filter { it.matchId == matchId })
            receivingCharges.takeIf { it.size <= 16 }.orEmpty().distinct()
                .groupBy { it.bannerArticleId }.values.mapNotNull { versions ->
                    val charge = versions.singleOrNull() ?: return@mapNotNull null
                    val support = supports[charge.shieldCropArticleId] ?: return@mapNotNull null
                    charge.takeIf { it.resolve(clock, start, end, support, row(charge.preparationCropArticleId)) != null }
                }
        }
        val checkedFinishes = if (clock == null) emptyList() else receivingFinishes.takeIf { it.size <= 2 }.orEmpty()
            .distinct().groupBy { it.bannerArticleId }.values.mapNotNull { versions ->
                versions.singleOrNull()?.takeIf { it.resolve(clock, start, end, ::row) != null }
            }
        val checkedReceivingHits = receivingHits.takeIf { it.size <= 16 }.orEmpty().distinct()
            .groupBy { it.bannerArticleId }.values.mapNotNull { versions ->
                versions.singleOrNull()?.takeIf { it.resolve(matchId, start, end, ::row, visualAt) != null }
            }
        val checkedReceivingFaints = receivingFaints.takeIf { it.size <= 2 }.orEmpty().distinct()
            .groupBy { it.faintArticleId }.values.mapNotNull { versions ->
                versions.singleOrNull()?.takeIf { it.resolve(matchId, start, end, ::row, visualAt) != null }
            }
        val checkedPanelShields = receivingPanelShields.takeIf { it.size <= 16 }.orEmpty().distinct()
            .groupBy { it.bannerArticleId }.values.mapNotNull { versions ->
                versions.singleOrNull()?.takeIf { it.resolve(matchId, start, end, ::row, visualAt) != null }
            }
        val checkedCountHandoffs = opponentCountHandoffs.takeIf { it.size <= 3 }.orEmpty().distinct()
            .groupBy { it.afterBallCountArticleId }.values.mapNotNull { versions ->
                versions.singleOrNull()?.takeIf { it.resolve(archive, this, start, end, visualAt) != null }
            }
        val checkedSourceFastMoves = sourceReviewedFastMoveUses.takeIf { it.size <= 16 }.orEmpty().distinct()
            .filter { it.resolve(archive, start, end, verifiedRecordingSha256, visualAt) != null }
        val checkedStalledCharges = stalledReceivingCharges.takeIf { it.size == 1 }.orEmpty()
            .filter { it.resolve(archive, start, end, verifiedRecordingSha256, visualAt) != null }
        val checkedPlayerHits = if (clock == null) emptyList() else playerChargeHits.takeIf { it.size <= 16 }.orEmpty()
            .distinct().groupBy { it.chargeArticleId }.values.mapNotNull { versions ->
                val review = versions.singleOrNull() ?: return@mapNotNull null
                val resolved = review.resolve(clock, start, end, ::row) ?: return@mapNotNull null
                review.copy(
                    qteBubbles = review.qteBubbles.takeIf { resolved.qteBubbles != null },
                    playerHpOutOfFrame = review.playerHpOutOfFrame.takeIf { resolved.playerHpOutOfFrame != null },
                    opponentHpOutOfFrame = review.opponentHpOutOfFrame.takeIf { resolved.opponentHpOutOfFrame != null },
                    playerHpPlacement = review.playerHpPlacement.takeIf { resolved.playerHpPlacement != null },
                    opponentHpPlacement = review.opponentHpPlacement.takeIf { resolved.opponentHpPlacement != null },
                )
            }
        val checkedShieldedPlayer = if (clock == null) emptyList() else shieldedPlayerCharges
            .takeIf { it.size <= 16 }.orEmpty().distinct().groupBy { it.chargeArticleId }.values.mapNotNull { versions ->
                val review = versions.singleOrNull() ?: return@mapNotNull null
                val visual = review.resolve(clock, start, end, ::row) ?: return@mapNotNull null
                review.copy(qteBubbles = review.qteBubbles.takeIf { visual.qteBubbles != null },
                    orb = review.orb.takeIf { visual.orb != null },
                    shieldPlacement = review.shieldPlacement.takeIf { visual.shieldPlacement != null },
                    playerHpReturns = review.resolveHpReturns("PLAYER", clock, ::row).map { it.first },
                    opponentHpReturns = review.resolveHpReturns("OPPONENT", clock, ::row).map { it.first })
            }
        val checkedFaintReplacements = if (clock == null) emptyList() else opponentFaintReplacements
            .takeIf { it.size <= 6 }.orEmpty().distinct().groupBy { it.faintArticleId }.values.mapNotNull { versions ->
                versions.singleOrNull()?.takeIf { it.resolve(archive, clock, start, end, recordingSha256) != null }
            }
        val checkedResult = clock?.let { resolveResult(archive, it, start) }?.let { visual ->
            resultTransition?.let { review -> review.copy(interlude = review.interlude.takeIf { visual.hasVerifiedInterlude }) }
        }
        return copy(entry = checkedEntry, charges = checkedCharges, departure = checkedDeparture, cameraHpArticleIds = checkedCamera,
            interruptedQte = interruptedQte?.takeIf { checkedQte },
            qteBlackout = qteBlackout?.takeIf { checkedQte },
            opponentSwitches = resolveReviewedOpponentSwitches(archive, this, opponentSwitches, clock).map { it.source },
            sendIns = checkedSendIns(start, ::row, ::supportedVisualTime, clock), fastMoveMotion = checkedMotion, fastMoveEffects = checkedEffects,
            fastMoveReceptions = checkedReceptions,
            faintMotion = checkedFaintMotion,
            clockCalibration = clockCalibration?.takeIf { clock != null },
            chargedMoveMotion = checkedChargedMotion, pendingHpTrails = checkedHpTrails,
            receivingCharges = checkedReceiving, receivingFinishes = checkedFinishes, receivingHits = checkedReceivingHits,
            receivingFaints = checkedReceivingFaints, receivingPanelShields = checkedPanelShields,
            opponentCountHandoffs = checkedCountHandoffs,
            sourceReviewedFastMoveUses = checkedSourceFastMoves,
            stalledReceivingCharges = checkedStalledCharges,
            resultTransition = checkedResult,
            localResultTransition = localResultTransition?.takeIf { resolveLocalResult(archive, start, clock) != null },
            countdown = countdown?.takeIf { clock != null && it.resolve(archive, this, clock) != null },
            playerChargeHits = checkedPlayerHits, shieldedPlayerCharges = checkedShieldedPlayer,
            opponentFaintReplacements = checkedFaintReplacements)
    }

    private fun checkedSendIns(
        start: Long,
        row: (String) -> ArchivedRealityArticle?,
        videoTime: (Long) -> Boolean,
        clock: ReplayCalibratedVideoClock?,
    ): List<SendIn> {
        if (sendIns.size > 32) return emptyList()

        fun rosterSlot(id: String, species: String, speciesId: Int): Int? {
            val article = row(id) ?: return null
            if (article.monotonicTimeNanos?.let { it <= start } != true || speciesId <= 0 || species.isBlank()) return null
            return when (val p = article.payload) {
                is ArchivedPlayerTeamRosterSlotWitnessed -> p.slot.takeIf {
                    p.speciesId == speciesId && p.speciesName.equals(species, true)
                }
                is ArchivedPlayerTeamSlotConfigured -> p.slot.takeIf {
                    article.sourceId == "CURRENT_TEAM_CONFIGURATION" &&
                        p.speciesId == speciesId && p.speciesName.equals(species, true)
                }
                else -> null
            }?.takeIf { it in 1..3 }
        }

        val eligible = sendIns.distinct().filter { sendIn ->
            if (!listOf(sendIn.departureVideoNanos, sendIn.clearVideoNanos, sendIn.ballVideoNanos,
                    sendIn.ballClearVideoNanos, sendIn.spriteVideoNanos, sendIn.settledVideoNanos).all(videoTime) ||
                sendIn.departureVideoNanos >= sendIn.clearVideoNanos || sendIn.clearVideoNanos >= sendIn.ballVideoNanos ||
                sendIn.ballVideoNanos >= sendIn.ballClearVideoNanos || sendIn.ballClearVideoNanos > sendIn.spriteVideoNanos ||
                sendIn.spriteVideoNanos >= sendIn.settledVideoNanos || sendIn.previousSpeciesId == sendIn.speciesId) {
                return@filter false
            }
            val outgoing = rosterSlot(sendIn.previousRosterArticleId, sendIn.previousSpecies, sendIn.previousSpeciesId)
                ?: return@filter false
            val incoming = rosterSlot(sendIn.rosterArticleId, sendIn.species, sendIn.speciesId)
                ?: return@filter false
            if (outgoing == incoming) return@filter false

            val arrival = sendIn.arrivalFrame
            val captureId = arrival?.cropArticleId ?: sendIn.emptyTerritoryCropArticleId ?: return@filter false
            val capture = row(captureId) ?: return@filter false
            val t = capture.monotonicTimeNanos ?: return@filter false
            val crop = capture.payload as? ArchivedCropCaptured ?: return@filter false
            if (!(capture.sourceId == "MATCH_OUTCOME_PROBE_CAPTURE" && crop.cropName == "MatchOutcomeCrop" &&
                crop.overlayBounds == null && crop.mediaType == "image/png" && crop.byteCount > 0 &&
                crop.sha256.matches(Regex("[a-f0-9]{64}")) && crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png" &&
                crop.cropLeft in 0 until crop.cropRight && crop.cropRight <= crop.sourceWidth &&
                crop.cropTop in 0 until crop.cropBottom && crop.cropBottom <= crop.sourceHeight)) return@filter false

            if (arrival == null) {
                val mapTime = visualTime(start, clock)
                t in requireNotNull(mapTime(sendIn.clearVideoNanos)) until requireNotNull(mapTime(sendIn.ballVideoNanos))
            } else {
                val mapped = clock?.nativeVideoToArchiveRangeNanos(arrival.videoFrameNanos) ?: return@filter false
                val midpoint = mapped.first + (mapped.last - mapped.first) / 2
                sendIn.emptyTerritoryCropArticleId == null && arrival.cropSha256 == crop.sha256 &&
                    arrival.videoFrameNanos in sendIn.spriteVideoNanos..sendIn.settledVideoNanos &&
                    arrival.uncertaintyNanos in 0..75_000_000L && t in mapped &&
                    abs(t - midpoint) <= arrival.uncertaintyNanos
            }
        }
        // One side cannot go through two different handoffs at the same time.
        return eligible.filter { candidate ->
            eligible.none { other -> other != candidate &&
                other.departureVideoNanos < candidate.settledVideoNanos && candidate.departureVideoNanos < other.settledVideoNanos }
        }.sortedBy { it.departureVideoNanos }
    }

    companion object {
        const val ENTRY_SOURCE = "REPLAY_VIDEO_REVIEW_ENTRY"
        const val DEPARTURE_BASIS = "REVIEWED VIDEO DEPARTURE"
        const val CHARGE_BASIS = "REVIEWED_VIDEO_BANNER_AND_BLOCK"
        private const val MAX_TIME = 3_600_000_000_000L
        // A review may include a bounded series of screen-space QTE samples.
        private const val MAX_REVIEW_BYTES = 256 * 1024L

        internal fun read(root: File, archive: MatchArchive): ReplayVideoReview? = runCatching {
            require(UUID.fromString(archive.matchId).toString() == archive.matchId)
            val directory = File(root, "replay_video_reviews")
            val file = File(directory, "${archive.matchId}.json")
            if (file.length() !in 1..MAX_REVIEW_BYTES) return null
            val review = Json.decodeFromString<ReplayVideoReview>(file.readText())
            if (review.matchId != archive.matchId) return null
            val verified = if (review.sourceReviewedFastMoveUses.any { it.videoOnlyOnset != null } ||
                review.stalledReceivingCharges.isNotEmpty()) {
                val recording = File(directory, "${archive.matchId}.mp4")
                runCatching { verifiedRecordingHash(recording, review.recordingSha256) }.getOrNull()
            } else null
            review.copy(verifiedRecordingSha256 = verified).checked(archive)
        }.getOrNull()

        private fun verifiedRecordingHash(file: File, expected: String): String? {
            if (!file.isFile || file.length() <= 0 || !expected.matches(Regex("[a-f0-9]{64}"))) return null
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(128 * 1024)
                var count = input.read(buffer)
                while (count >= 0) {
                    digest.update(buffer, 0, count)
                    count = input.read(buffer)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }.takeIf { it == expected }
        }
    }
}
