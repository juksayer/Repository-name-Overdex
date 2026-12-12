package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Reviewed timing for a named opposing charge received by a surviving player Pokémon. */
@Serializable
data class ReplayReceivingHitVisualReview(
    val bannerArticleId: String,
    val species: String,
    val defender: String,
    val move: String,
    val beforeHpArticleId: String,
    val beforeOutlineArticleId: String,
    val afterHpArticleId: String,
    val afterOutlineArticleId: String,
    val incomingVideoNanos: Long,
    val incomingClearVideoNanos: Long,
    val shieldChoiceVideoNanos: Long,
    val shieldChoiceClearVideoNanos: Long,
    val releaseVideoNanos: Long,
    val attackerPeakVideoNanos: Long,
    val projectileDepartureVideoNanos: Long,
    val contactVideoNanos: Long,
    val trailClearVideoNanos: Long,
    val strikeClearVideoNanos: Long,
    val bannerClearVideoNanos: Long,
    val controlsReturnVideoNanos: Long,
    val camera: ReplayChargeCameraReview,
    val playerBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val opponentBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val playerHpOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val recipientEffectVideoNanos: Long? = null,
    val trailSamples: List<TrailSample> = emptyList(),
    val playerHpPositions: List<ReplayHpPlacementReview.Sample> = emptyList(),
) {
    @Serializable
    data class TrailSample(val videoNanos: Long, val fraction: Float)

    internal fun resolve(
        matchId: String,
        start: Long,
        end: Long,
        row: (String) -> ArchivedRealityArticle?,
        videoToArchive: (Long) -> Long?,
    ): ReplayReceivingChargeVisualInterval? {
        val phases = listOf(incomingVideoNanos, shieldChoiceVideoNanos, shieldChoiceClearVideoNanos,
            releaseVideoNanos, projectileDepartureVideoNanos, contactVideoNanos, strikeClearVideoNanos,
            controlsReturnVideoNanos)
        val cameraTimes = listOf(camera.moveInVideoNanos, camera.attackerFramedVideoNanos, camera.panVideoNanos,
            camera.recipientFramedVideoNanos, camera.returnVideoNanos, camera.wideVideoNanos)
        val visibility = listOfNotNull(playerBodyOutOfFrame, opponentBodyOutOfFrame, playerHpOutOfFrame)
        val facing = camera.playerFacing
        val effect = recipientEffectVideoNanos ?: contactVideoNanos
        if (phases.zipWithNext().any { (before, after) -> before >= after } ||
            cameraTimes.zipWithNext().any { (before, after) -> before >= after } ||
            releaseVideoNanos - incomingVideoNanos !in 1..12_000_000_000L ||
            incomingClearVideoNanos !in (incomingVideoNanos + 1)..shieldChoiceClearVideoNanos ||
            attackerPeakVideoNanos !in (releaseVideoNanos + 1) until projectileDepartureVideoNanos ||
            effect !in projectileDepartureVideoNanos..contactVideoNanos ||
            bannerClearVideoNanos !in projectileDepartureVideoNanos..controlsReturnVideoNanos ||
            trailClearVideoNanos !in (contactVideoNanos + 1)..controlsReturnVideoNanos ||
            controlsReturnVideoNanos - contactVideoNanos !in 1..4_000_000_000L ||
            camera.moveInVideoNanos !in incomingVideoNanos..releaseVideoNanos ||
            camera.attackerFramedVideoNanos < releaseVideoNanos ||
            camera.panVideoNanos !in projectileDepartureVideoNanos..contactVideoNanos ||
            camera.recipientFramedVideoNanos > strikeClearVideoNanos ||
            camera.returnVideoNanos < contactVideoNanos || camera.wideVideoNanos > controlsReturnVideoNanos ||
            visibility.any { !it.fits(releaseVideoNanos, controlsReturnVideoNanos) } ||
            facing?.let { it.frontVideoNanos !in camera.panVideoNanos..camera.returnVideoNanos ||
                it.clearFrontVideoNanos !in camera.returnVideoNanos..camera.wideVideoNanos } == true ||
            species.isBlank() || defender.isBlank() || move.isBlank()) return null
        val mapped = (phases + cameraTimes +
            listOf(incomingClearVideoNanos, attackerPeakVideoNanos, effect, trailClearVideoNanos, bannerClearVideoNanos) +
            listOfNotNull(facing?.frontVideoNanos, facing?.clearFrontVideoNanos) +
            visibility.flatMap { listOf(it.firstAbsentVideoNanos, it.firstVisibleVideoNanos) }).associateWith { pts ->
            videoToArchive(pts)?.takeIf { it in start until end } ?: return null
        }
        fun at(pts: Long) = mapped.getValue(pts)
        fun local(id: String) = row(id)?.takeIf { it.matchId == matchId }
        val banner = local(bannerArticleId) ?: return null
        val bannerAt = banner.monotonicTimeNanos ?: return null
        val text = (banner.payload as? ArchivedRawText)?.value?.trim()?.removeSuffix("!") ?: return null
        if (banner.sourceId != "ANNOUNCEMENT_WITNESS" || !text.equals("$species used $move", true) ||
            bannerAt - at(releaseVideoNanos) !in -75_000_000L..1_000_000_000L ||
            (banner.predecessorIds + banner.evidenceReferences.orEmpty()).distinct().none { id ->
                local(id)?.let { cropRow ->
                    val crop = cropRow.payload as? ArchivedCropCaptured
                    cropRow.monotonicTimeNanos == bannerAt &&
                        cropRow.sourceId in setOf("ANNOUNCEMENT_CROP_CAPTURE", "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE") &&
                        crop?.cropName == "AnnouncementCrop" && crop.mediaType == "image/png" &&
                        crop.byteCount > 0 && crop.sha256.matches(SHA) &&
                        crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png"
                } == true
            }) return null
        val beforeHp = local(beforeHpArticleId) ?: return null
        val afterHp = local(afterHpArticleId) ?: return null
        val beforeOutline = local(beforeOutlineArticleId) ?: return null
        val afterOutline = local(afterOutlineArticleId) ?: return null
        val before = beforeHp.playerHp() ?: return null
        val after = afterHp.playerHp() ?: return null
        val prior = beforeOutline.livingPlayerOutline() ?: return null
        val settled = afterOutline.livingPlayerOutline() ?: return null
        val contact = at(contactVideoNanos)
        val beforeAt = beforeHp.monotonicTimeNanos ?: return null
        val afterAt = afterHp.monotonicTimeNanos ?: return null
        val priorAt = beforeOutline.monotonicTimeNanos ?: return null
        if (priorAt !in at(incomingVideoNanos)..beforeAt ||
            beforeAt !in (contact - 2_000_000_000L) until contact ||
            afterAt !in contact..minOf(at(controlsReturnVideoNanos), contact + 1_500_000_000L) ||
            afterOutline.monotonicTimeNanos != afterAt || prior.appearanceStartedAtNanos == null ||
            prior.appearanceStartedAtNanos != settled.appearanceStartedAtNanos ||
            before.sourceWidth != prior.sourceWidth || before.sourceHeight != prior.sourceHeight ||
            after.sourceWidth != settled.sourceWidth || after.sourceHeight != settled.sourceHeight ||
            after.barLeft != settled.barLeft || after.barRight != settled.barRight ||
            abs(after.barTop - settled.barTop) > 1 || abs(after.barBottom - settled.barBottom) > 1 ||
            abs(before.filledFraction * prior.interiorColumns - prior.liveColumns) > 3 ||
            abs(after.filledFraction * settled.interiorColumns - settled.liveColumns) > 3 ||
            before.filledFraction - after.filledFraction < 3f / settled.interiorColumns) return null
        val drop = before.filledFraction - after.filledFraction
        val measuredTrail = trailSamples.takeIf { samples ->
            samples.size in 1..64 && samples.zipWithNext().all { (a, b) ->
                a.videoNanos < b.videoNanos && a.fraction >= b.fraction
            } && samples.all { it.videoNanos in (contactVideoNanos + 1) until trailClearVideoNanos &&
                it.fraction in 0f..drop }
        }?.map { sample ->
            (videoToArchive(sample.videoNanos) ?: return null) to sample.fraction
        }.orEmpty()
        val positions = playerHpPositions.takeIf { samples ->
            samples.size in 2..100 && samples.zipWithNext().all { (a, b) -> a.videoNanos < b.videoNanos } &&
                samples.all { it.videoNanos in contactVideoNanos..controlsReturnVideoNanos && it.placement.isComplete() }
        }?.map { sample ->
            ReplayReviewedHpTrack.Sample(videoToArchive(sample.videoNanos) ?: return null, sample.placement)
        }.orEmpty()

        return ReplayReceivingChargeVisualInterval(
            at(incomingVideoNanos), at(releaseVideoNanos), at(projectileDepartureVideoNanos), contact,
            at(strikeClearVideoNanos), at(controlsReturnVideoNanos), camera.window("OPPONENT", ::at),
            playerBodyOutOfFrame?.interval(::at), opponentBodyOutOfFrame?.interval(::at),
            hit = ReplayReceivingHitVisual(
                at(incomingVideoNanos) until at(incomingClearVideoNanos),
                at(shieldChoiceVideoNanos) until at(shieldChoiceClearVideoNanos),
                at(releaseVideoNanos) until at(bannerClearVideoNanos),
                at(attackerPeakVideoNanos),
                at(effect),
                contact until at(trailClearVideoNanos),
                before.filledFraction, after.filledFraction, afterAt, prior.appearanceStartedAtNanos,
                playerHpOutOfFrame?.interval(::at),
                measuredTrail,
                positions.takeIf { it.isNotEmpty() }?.let { ReplayReviewedHpTrack(it, emptyList()) },
            ),
        )
    }

    private fun ArchivedRealityArticle.playerHp() = (payload as? ArchivedActiveHpBarMeasured)?.takeIf {
        sourceId in setOf("PLAYER_ACTIVE_HP_BAR_WITNESS", "CHARGED_IMPACT_PLAYER_HP_BAR_FRAME_WITNESS") &&
            it.side == "PLAYER" && it.filledFraction in Float.MIN_VALUE..1f &&
            confidence?.let { score -> score in .85f..1f } == true
    }

    private fun ArchivedRealityArticle.livingPlayerOutline() = (payload as? ArchivedCompleteHpBarObserved)?.takeIf {
        sourceId == "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS" && ReplaySliverExchange.whole(it, "PLAYER") &&
            it.status == "LIVE_COLOR" && it.liveColumns > 0 && it.damageColumns == 0 &&
            it.unmaskedUncertainColumns?.let { uncertain -> uncertain in 0..3 } == true &&
            confidence?.let { score -> score in .85f..1f } == true
    }

    private companion object {
        val SHA = Regex("[a-f0-9]{64}")
    }
}

internal data class ReplayReceivingHitVisual(
    val incomingFrames: LongRange,
    val shieldChoiceFrames: LongRange,
    val bannerFrames: LongRange,
    val attackerPeakAtNanos: Long,
    val effectAtNanos: Long,
    val trailFrames: LongRange,
    val beforeHp: Float,
    val afterHp: Float,
    val afterHpAtNanos: Long,
    val hpAppearanceAtNanos: Long,
    val playerHpOutOfFrame: LongRange?,
    private val measuredTrail: List<Pair<Long, Float>>,
    private val playerHpTrack: ReplayReviewedHpTrack?,
) {
    private val trailKeys = listOf(trailFrames.first to (beforeHp - afterHp)) + measuredTrail +
        listOf((trailFrames.last + 1) to 0f)
    fun hpAt(cursor: Long): ReplayHpState? {
        if (cursor < trailFrames.first || cursor >= afterHpAtNanos && cursor !in trailFrames) return null
        val trail = trailFractionAt(cursor)
        return ReplayHpState(afterHp, damageTrailFraction = trail,
            damageTimingReconstructed = true, estimatedBetweenMeasurements = cursor < afterHpAtNanos)
    }

    fun placementAt(cursor: Long) = playerHpTrack?.placementAt(cursor)

    private fun trailFractionAt(cursor: Long): Float? {
        if (cursor !in trailFrames) return null
        if (measuredTrail.isEmpty()) return beforeHp - afterHp
        val endIndex = trailKeys.indexOfFirst { it.first > cursor }
        val (earlierAt, earlierWidth) = trailKeys[endIndex - 1]
        val (laterAt, laterWidth) = trailKeys[endIndex]
        val progress = (cursor - earlierAt).toFloat() / (laterAt - earlierAt)
        return earlierWidth + (laterWidth - earlierWidth) * progress
    }
}
