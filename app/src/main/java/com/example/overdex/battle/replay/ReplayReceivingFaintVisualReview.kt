package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Timing for an opposing charge that already has a player faint and finishing credit in the archive. */
@Serializable
data class ReplayReceivingFaintVisualReview(
    val bannerArticleId: String,
    val repeatBannerArticleId: String,
    val incomingArticleId: String,
    val livingOutlineArticleId: String,
    val beforeHpArticleId: String,
    val orangeOutlineArticleId: String,
    val emptyOutlineArticleId: String,
    val emptyHpArticleId: String,
    val faintArticleId: String,
    val species: String,
    val defender: String,
    val move: String,
    val incomingVideoNanos: Long,
    val shieldChoiceVideoNanos: Long,
    val shieldChoiceClearVideoNanos: Long,
    val availableShields: Int,
    val releaseVideoNanos: Long,
    val projectileDepartureVideoNanos: Long,
    val contactVideoNanos: Long,
    val orangeAtVideoNanos: Long,
    val strikeClearVideoNanos: Long,
    val bannerClearVideoNanos: Long,
    val faintStartVideoNanos: Long,
    val emptyAtVideoNanos: Long,
    val faintClearVideoNanos: Long,
    val burstStartVideoNanos: Long,
    val burstClearVideoNanos: Long,
    val railClearVideoNanos: Long,
    val replacementPickerVideoNanos: Long,
    val replacementPickerClearVideoNanos: Long,
    val camera: ReplayChargeCameraReview,
    val orangeBorderVideoNanos: Long,
    val orangeBorderClearVideoNanos: Long,
    val playerHpPositions: List<ReplayHpPlacementReview.Sample>,
    val ballDropVideoNanos: Long? = null,
    val attackerPeakVideoNanos: Long? = null,
    val playerBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val opponentBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
) {
    internal fun resolve(
        matchId: String,
        start: Long,
        end: Long,
        row: (String) -> ArchivedRealityArticle?,
        videoToArchive: (Long) -> Long?,
    ): ReplayReceivingChargeVisualInterval? {
        val phases = listOf(incomingVideoNanos, shieldChoiceVideoNanos, shieldChoiceClearVideoNanos,
            releaseVideoNanos, projectileDepartureVideoNanos, contactVideoNanos, orangeAtVideoNanos,
            strikeClearVideoNanos, faintStartVideoNanos, emptyAtVideoNanos, burstStartVideoNanos,
            faintClearVideoNanos, burstClearVideoNanos, railClearVideoNanos, replacementPickerVideoNanos,
            replacementPickerClearVideoNanos)
        val cameraTimes = listOf(camera.moveInVideoNanos, camera.attackerFramedVideoNanos, camera.panVideoNanos,
            camera.recipientFramedVideoNanos, camera.returnVideoNanos, camera.wideVideoNanos)
        val bodyVisibility = listOfNotNull(playerBodyOutOfFrame, opponentBodyOutOfFrame)
        val facing = camera.playerFacing
        if (!phases.strictlyIncreasing() || !cameraTimes.strictlyIncreasing() || availableShields !in 1..2 ||
            species.isBlank() || defender.isBlank() || move.length < 3 ||
            releaseVideoNanos - incomingVideoNanos !in 1..12_000_000_000L ||
            replacementPickerClearVideoNanos - contactVideoNanos !in 1..6_000_000_000L ||
            bannerClearVideoNanos !in strikeClearVideoNanos..emptyAtVideoNanos ||
            orangeBorderVideoNanos !in orangeAtVideoNanos until orangeBorderClearVideoNanos ||
            orangeBorderClearVideoNanos !in faintStartVideoNanos..emptyAtVideoNanos ||
            camera.moveInVideoNanos !in releaseVideoNanos until projectileDepartureVideoNanos ||
            camera.attackerFramedVideoNanos >= projectileDepartureVideoNanos ||
            camera.panVideoNanos !in projectileDepartureVideoNanos..contactVideoNanos ||
            camera.recipientFramedVideoNanos !in contactVideoNanos..strikeClearVideoNanos ||
            camera.returnVideoNanos !in faintClearVideoNanos..replacementPickerVideoNanos ||
            camera.wideVideoNanos !in replacementPickerVideoNanos..replacementPickerClearVideoNanos ||
            ballDropVideoNanos?.let { it !in strikeClearVideoNanos..faintStartVideoNanos } == true ||
            attackerPeakVideoNanos?.let { it !in (releaseVideoNanos + 1) until projectileDepartureVideoNanos } == true ||
            playerBodyOutOfFrame?.fits(camera.moveInVideoNanos, contactVideoNanos) == false ||
            opponentBodyOutOfFrame?.fits(projectileDepartureVideoNanos, camera.wideVideoNanos) == false ||
            facing?.let { it.frontVideoNanos !in camera.panVideoNanos..contactVideoNanos ||
                it.clearFrontVideoNanos !in camera.returnVideoNanos..camera.wideVideoNanos } == true) return null
        val placementTimes = playerHpPositions.map { it.videoNanos }
        if (placementTimes.size !in 2..120 || !placementTimes.strictlyIncreasing() ||
            placementTimes.first() != orangeAtVideoNanos ||
            placementTimes.last() !in (railClearVideoNanos - 150_000_000L) until railClearVideoNanos ||
            !playerHpPositions.all { it.placement.isComplete() }) return null
        val mapped = (phases + cameraTimes + placementTimes +
            listOf(bannerClearVideoNanos, orangeBorderVideoNanos, orangeBorderClearVideoNanos) +
            listOfNotNull(facing?.frontVideoNanos, facing?.clearFrontVideoNanos, ballDropVideoNanos, attackerPeakVideoNanos) +
            bodyVisibility.flatMap { listOf(it.firstAbsentVideoNanos, it.firstVisibleVideoNanos) }).distinct().sorted().map { pts ->
            pts to (videoToArchive(pts)?.takeIf { it in start until end } ?: return null)
        }
        if (!mapped.map { it.second }.strictlyIncreasing()) return null
        val mappedByPts = mapped.toMap()
        fun at(pts: Long) = mappedByPts.getValue(pts)
        fun local(id: String) = row(id)?.takeIf { it.matchId == matchId }
        val incoming = local(incomingArticleId) ?: return null
        val banner = local(bannerArticleId) ?: return null
        val repeat = local(repeatBannerArticleId) ?: return null
        val incomingAt = incoming.monotonicTimeNanos ?: return null
        val bannerAt = banner.monotonicTimeNanos ?: return null
        val repeatAt = repeat.monotonicTimeNanos ?: return null
        val incomingCrop = incoming.announcementCrop(::local) ?: return null
        val bannerCrop = banner.announcementCrop(::local) ?: return null
        val repeatCrop = repeat.announcementCrop(::local) ?: return null
        val completeName = "$species used $move"
        val originalText = banner.rawText()?.removeSuffix("!")
        if (!"Attack incoming!".equals(incoming.rawText(), true) ||
            !"$completeName!".equals(repeat.rawText(), true) ||
            !(completeName.equals(originalText, true) || completeName.dropLast(1).equals(originalText, true)) ||
            incomingAt !in at(incomingVideoNanos) until at(shieldChoiceClearVideoNanos) ||
            bannerAt !in at(releaseVideoNanos)..at(contactVideoNanos) ||
            repeatAt !in (bannerAt + 1) until at(bannerClearVideoNanos) ||
            bannerCrop.sha256 == repeatCrop.sha256 || listOf(incomingCrop, repeatCrop).any {
                it.sourceWidth != bannerCrop.sourceWidth || it.sourceHeight != bannerCrop.sourceHeight
            }) return null

        val living = local(livingOutlineArticleId) ?: return null
        val beforeHp = local(beforeHpArticleId) ?: return null
        val orange = local(orangeOutlineArticleId) ?: return null
        val empty = local(emptyOutlineArticleId) ?: return null
        val emptyHp = local(emptyHpArticleId) ?: return null
        val faint = local(faintArticleId) ?: return null
        val life = living.completePlayerRail("LIVE_COLOR") ?: return null
        val trail = orange.completePlayerRail("DAMAGE_COLOR") ?: return null
        val zero = empty.completePlayerRail("VISIBLE_EMPTY") ?: return null
        val settledBefore = beforeHp.playerHp("PLAYER_ACTIVE_HP_BAR_WITNESS") ?: return null
        val settledEmpty = emptyHp.playerHp("CHARGED_IMPACT_PLAYER_HP_BAR_FRAME_WITNESS") ?: return null
        val lifeAt = living.monotonicTimeNanos ?: return null
        val beforeAt = beforeHp.monotonicTimeNanos ?: return null
        val orangeAt = orange.monotonicTimeNanos ?: return null
        val emptyAt = empty.monotonicTimeNanos ?: return null
        val faintAt = faint.monotonicTimeNanos ?: return null
        val appearanceAt = life.appearanceStartedAtNanos ?: return null
        val faintProof = faint.payload as? ArchivedActivePokemonFaintedWitnessed ?: return null
        if (faint.sourceId != "PLAYER_POKEMON_FAINT_WITNESS" || faintProof.side != "PLAYER" ||
            !defender.equals(faintProof.speciesName, true) ||
            life.liveColumns <= 0 || life.damageColumns != 0 ||
            trail.liveColumns != 0 || trail.damageColumns <= 0 || trail.unmaskedUncertainColumns != 0 ||
            zero.liveColumns != 0 || zero.damageColumns != 0 || settledEmpty.filledFraction != 0f ||
            settledBefore.filledFraction !in Float.MIN_VALUE..1f ||
            abs(settledBefore.filledFraction * life.interiorColumns - life.liveColumns) > 3f ||
            abs(settledBefore.filledFraction * trail.interiorColumns - trail.damageColumns) > 3f ||
            !settledEmpty.hasSameGeometry(zero) ||
            listOf(trail, zero).any { it.appearanceStartedAtNanos != appearanceAt ||
                it.sourceWidth != life.sourceWidth || it.sourceHeight != life.sourceHeight } ||
            lifeAt !in at(incomingVideoNanos)..beforeAt ||
            beforeAt !in (at(releaseVideoNanos) - 1_000_000_000L) until at(contactVideoNanos) ||
            orangeAt !in at(orangeAtVideoNanos) until at(emptyAtVideoNanos) ||
            emptyAt !in at(emptyAtVideoNanos) until at(railClearVideoNanos) ||
            emptyHp.monotonicTimeNanos != emptyAt ||
            faintAt !in emptyAt..at(replacementPickerClearVideoNanos)) return null

        val pickerAt = at(replacementPickerVideoNanos)
        val pickerClear = at(replacementPickerClearVideoNanos)
        val hpTrack = ReplayReviewedHpTrack(playerHpPositions.map {
            ReplayReviewedHpTrack.Sample(at(it.videoNanos), it.placement)
        }, emptyList())
        return ReplayReceivingChargeVisualInterval(
            at(incomingVideoNanos), at(releaseVideoNanos), at(projectileDepartureVideoNanos), at(contactVideoNanos),
            at(strikeClearVideoNanos), pickerClear, camera.window("OPPONENT", ::at),
            playerBodyOutOfFrame?.interval(::at), opponentBodyOutOfFrame?.interval(::at),
            finish = ReplayReceivingFinishVisual(
                at(shieldChoiceVideoNanos), at(bannerClearVideoNanos), at(orangeAtVideoNanos) until at(emptyAtVideoNanos),
                trail.damageColumns.toFloat() / trail.interiorColumns,
                ReplayFaintVisualInterval(at(faintStartVideoNanos), at(faintClearVideoNanos), contraction = true),
                at(burstStartVideoNanos) until at(burstClearVideoNanos),
                shieldChoiceFrames = at(shieldChoiceVideoNanos) until at(shieldChoiceClearVideoNanos),
                shieldChoiceCount = availableShields,
                emptyFrames = at(emptyAtVideoNanos) until at(railClearVideoNanos),
                hpAppearanceAtNanos = appearanceAt,
                faintSourceAtNanos = faintAt,
                replacementPickerAtNanos = pickerAt,
                replacementPickerFrames = pickerAt until pickerClear,
                orangeBorderFrames = at(orangeBorderVideoNanos) until at(orangeBorderClearVideoNanos),
                ballDropAtNanos = ballDropVideoNanos?.let(::at),
                attackerPeakAtNanos = attackerPeakVideoNanos?.let(::at),
                playerHpTrack = hpTrack,
                lastHpPlacementAtNanos = at(placementTimes.last()),
            ),
        )
    }

    private fun ArchivedRealityArticle.rawText() =
        (payload as? ArchivedRawText)?.value?.trim()?.takeIf { sourceId == "ANNOUNCEMENT_WITNESS" }

    private fun ArchivedRealityArticle.announcementCrop(row: (String) -> ArchivedRealityArticle?) =
        ReplayUncataloguedChargeBanner.linked(this).mapNotNull { id ->
            val frame = row(id) ?: return@mapNotNull null
            val crop = frame.payload as? ArchivedCropCaptured ?: return@mapNotNull null
            crop.takeIf { frame.monotonicTimeNanos == monotonicTimeNanos && frame.sourceId in ANNOUNCEMENT_CAPTURES &&
                it.cropName == "AnnouncementCrop" && it.overlayBounds == null && ReplayUncataloguedChargeBanner.validNativeCrop(it) }
        }.singleOrNull()

    private fun ArchivedRealityArticle.completePlayerRail(status: String) =
        (payload as? ArchivedCompleteHpBarObserved)?.takeIf {
            sourceId == "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS" && confidence?.let { it in .85f..1f } == true &&
                ReplaySliverExchange.whole(it, "PLAYER") && it.status == status &&
                it.unmaskedUncertainColumns?.let { count -> count in 0..1 } == true
        }

    private fun ArchivedRealityArticle.playerHp(source: String) = (payload as? ArchivedActiveHpBarMeasured)?.takeIf {
        sourceId == source && it.side == "PLAYER" && confidence?.let { it in .85f..1f } == true
    }

    private fun ArchivedActiveHpBarMeasured.hasSameGeometry(rail: ArchivedCompleteHpBarObserved) =
        sourceWidth == rail.sourceWidth && sourceHeight == rail.sourceHeight && barLeft == rail.barLeft &&
            barRight == rail.barRight && abs(barTop - rail.barTop) <= 1 && abs(barBottom - rail.barBottom) <= 1

    private fun List<Long>.strictlyIncreasing() = zipWithNext().all { (first, second) -> first < second }

    private companion object {
        val ANNOUNCEMENT_CAPTURES = setOf("ANNOUNCEMENT_CROP_CAPTURE", "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE")
    }
}
