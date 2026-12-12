package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import kotlinx.serialization.Serializable

/** Source timing for a receiving exchange whose retained shield panel was independently confirmed. */
@Serializable
data class ReplayReceivingPanelShieldVisualReview(
    val bannerArticleId: String,
    val shieldCropArticleId: String,
    val species: String,
    val defender: String,
    val move: String,
    val shieldChoiceVideoNanos: Long,
    val shieldChoiceClearVideoNanos: Long,
    val availableShields: Int,
    val shieldSelectedVideoNanos: Long,
    val shieldOffscreenVideoNanos: Long,
    val shieldReturnVideoNanos: Long,
    val releaseVideoNanos: Long,
    val projectileDepartureVideoNanos: Long? = null,
    val contactVideoNanos: Long,
    val strikeClearVideoNanos: Long,
    val blockedVideoNanos: Long,
    val blockedClearVideoNanos: Long,
    val shieldFadeVideoNanos: Long? = null,
    val shieldClearVideoNanos: Long,
    val bannerClearVideoNanos: Long,
    val controlsReturnVideoNanos: Long,
    val camera: ReplayChargeCameraReview,
    val controlsHoldVideoNanos: Long? = null,
    val attackerPeakVideoNanos: Long? = null,
    val waterEffectVideoNanos: Long? = null,
    val shieldSpendVideoNanos: Long? = null,
    val spentColorVideoNanos: Long? = null,
    val showOutlineWhileReframing: Boolean = false,
    val shieldOutlineClearVideoNanos: Long? = null,
    val shieldPlacement: List<ReplayShieldPlacementReview> = emptyList(),
    val playerBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val opponentBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val hideOpponentBodyAtVideoNanos: Long? = null,
    val hideOpponentHpAtVideoNanos: Long? = null,
    val playerHpOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val playerHpPositions: List<ReplayHpPlacementReview.Sample> = emptyList(),
) {
    internal fun resolve(
        matchId: String,
        start: Long,
        end: Long,
        row: (String) -> ArchivedRealityArticle?,
        videoToArchive: (Long) -> Long?,
    ): ReplayReceivingChargeVisualInterval? {
        val attack = listOfNotNull(shieldChoiceVideoNanos, releaseVideoNanos, projectileDepartureVideoNanos,
            contactVideoNanos, strikeClearVideoNanos)
        val shield = listOfNotNull(shieldSelectedVideoNanos, shieldOffscreenVideoNanos, shieldReturnVideoNanos,
            shieldFadeVideoNanos, shieldClearVideoNanos)
        val cameraTimes = listOf(camera.moveInVideoNanos, camera.attackerFramedVideoNanos, camera.panVideoNanos,
            camera.recipientFramedVideoNanos, camera.returnVideoNanos, camera.wideVideoNanos)
        val visibility = listOfNotNull(playerBodyOutOfFrame, opponentBodyOutOfFrame, playerHpOutOfFrame)
        val facing = camera.playerFacing
        val placements = playerHpPositions.map { it.videoNanos }
        val visualEnd = maxOf(strikeClearVideoNanos, shieldClearVideoNanos, blockedClearVideoNanos,
            bannerClearVideoNanos, camera.wideVideoNanos)
        val shieldPositions = shieldPlacement.takeIf { samples ->
            samples.size in 1..48 && samples.map { it.videoNanos }.strictlyIncreasing() &&
                samples.all { it.videoNanos in shieldSelectedVideoNanos until shieldClearVideoNanos && it.bounds.isValid() }
        }.orEmpty()
        val fallbackDeparture = projectileDepartureVideoNanos ?: contactVideoNanos
        val cameraValid = if (camera.directToRecipient) camera.attackerFramedVideoNanos == camera.moveInVideoNanos &&
            camera.panVideoNanos == camera.moveInVideoNanos &&
            listOf(camera.moveInVideoNanos, camera.recipientFramedVideoNanos, camera.returnVideoNanos,
                camera.wideVideoNanos).strictlyIncreasing()
        else cameraTimes.strictlyIncreasing() && camera.attackerFramedVideoNanos <= fallbackDeparture &&
            camera.panVideoNanos in fallbackDeparture..contactVideoNanos
        if (!attack.strictlyIncreasing() || !shield.strictlyIncreasing() || !cameraValid ||
            availableShields !in 1..2 || species.isBlank() || defender.isBlank() || move.isBlank() ||
            releaseVideoNanos - shieldChoiceVideoNanos !in 1..12_000_000_000L ||
            visualEnd - releaseVideoNanos !in 1..6_000_000_000L ||
            controlsReturnVideoNanos - visualEnd !in 0..12_000_000_000L ||
            controlsHoldVideoNanos?.let { shieldChoiceVideoNanos - it !in 0..2_000_000_000L } == true ||
            shieldSelectedVideoNanos !in (shieldChoiceVideoNanos + 1) until releaseVideoNanos ||
            shieldChoiceClearVideoNanos !in shieldSelectedVideoNanos until releaseVideoNanos ||
            shieldOffscreenVideoNanos !in shieldSelectedVideoNanos..fallbackDeparture ||
            shieldReturnVideoNanos > contactVideoNanos ||
            blockedVideoNanos !in contactVideoNanos until shieldClearVideoNanos ||
            shieldFadeVideoNanos?.let { it !in blockedVideoNanos until shieldClearVideoNanos } == true ||
            waterEffectVideoNanos?.let { it !in contactVideoNanos until strikeClearVideoNanos } == true ||
            shieldSpendVideoNanos?.let { it !in blockedVideoNanos until shieldClearVideoNanos } == true ||
            spentColorVideoNanos?.let { it !in blockedVideoNanos until shieldClearVideoNanos } == true ||
            shieldOutlineClearVideoNanos?.let { !showOutlineWhileReframing ||
                it !in (shieldOffscreenVideoNanos + 1)..shieldReturnVideoNanos } == true ||
            hideOpponentBodyAtVideoNanos?.let { opponentBodyOutOfFrame != null ||
                it !in camera.moveInVideoNanos until contactVideoNanos } == true ||
            hideOpponentHpAtVideoNanos?.let { it !in camera.moveInVideoNanos until visualEnd } == true ||
            blockedClearVideoNanos <= blockedVideoNanos || bannerClearVideoNanos <= contactVideoNanos ||
            controlsReturnVideoNanos < maxOf(strikeClearVideoNanos, shieldClearVideoNanos) ||
            camera.moveInVideoNanos !in shieldSelectedVideoNanos until fallbackDeparture ||
            camera.recipientFramedVideoNanos !in shieldReturnVideoNanos..strikeClearVideoNanos ||
            camera.returnVideoNanos < contactVideoNanos ||
            attackerPeakVideoNanos?.let { projectileDepartureVideoNanos == null ||
                it !in (releaseVideoNanos + 1) until projectileDepartureVideoNanos } == true ||
            facing?.let { it.frontVideoNanos !in camera.panVideoNanos..camera.returnVideoNanos ||
                it.clearFrontVideoNanos !in camera.returnVideoNanos..camera.wideVideoNanos } == true ||
            visibility.any { !it.fits(camera.moveInVideoNanos, visualEnd) } ||
            placements.size > 120 || !placements.strictlyIncreasing() || playerHpPositions.any {
                it.videoNanos !in releaseVideoNanos..visualEnd || !it.placement.isComplete() ||
                    playerHpOutOfFrame?.let { absent -> it.videoNanos in absent.firstAbsentVideoNanos until absent.firstVisibleVideoNanos } == true
            }) return null

        val mapped = (attack + shield + cameraTimes + placements + shieldPositions.map { it.videoNanos } +
            listOf(shieldChoiceClearVideoNanos, blockedVideoNanos,
            blockedClearVideoNanos, bannerClearVideoNanos, controlsReturnVideoNanos) +
            listOfNotNull(facing?.frontVideoNanos, facing?.clearFrontVideoNanos, attackerPeakVideoNanos,
                waterEffectVideoNanos, shieldSpendVideoNanos, spentColorVideoNanos, hideOpponentBodyAtVideoNanos,
                controlsHoldVideoNanos, hideOpponentHpAtVideoNanos, shieldOutlineClearVideoNanos) +
            visibility.flatMap { listOf(it.firstAbsentVideoNanos, it.firstVisibleVideoNanos) })
            .distinct().sorted().map { pts -> pts to (videoToArchive(pts)?.takeIf { it in start until end } ?: return null) }
        if (!mapped.map { it.second }.strictlyIncreasing()) return null
        val mappedByPts = mapped.toMap()
        fun at(pts: Long) = mappedByPts.getValue(pts)
        fun local(id: String) = row(id)?.takeIf { it.matchId == matchId }
        val banner = local(bannerArticleId) ?: return null
        val bannerAt = banner.monotonicTimeNanos ?: return null
        val panel = local(shieldCropArticleId) ?: return null
        val panelAt = panel.monotonicTimeNanos ?: return null
        val panelCrop = panel.nativeCrop("OpponentTerminalVisualCrop") ?: return null
        val bannerCrop = ReplayUncataloguedChargeBanner.linked(banner).mapNotNull { id ->
            val article = local(id) ?: return@mapNotNull null
            article.nativeCrop("AnnouncementCrop")?.takeIf {
                article.monotonicTimeNanos == bannerAt && article.sourceId in BANNER_SOURCES
            }
        }.singleOrNull() ?: return null
        if (banner.sourceId != "ANNOUNCEMENT_WITNESS" ||
            !"$species used $move!".equals((banner.payload as? ArchivedRawText)?.value?.trim(), true) ||
            panel.sourceId != "OPPONENT_TERMINAL_VISUAL_CAPTURE" || panelAt >= bannerAt ||
            panelCrop.sourceWidth != bannerCrop.sourceWidth || panelCrop.sourceHeight != bannerCrop.sourceHeight ||
            panelAt !in (at(shieldReturnVideoNanos) - 150_000_000L)..(at(shieldClearVideoNanos) + 150_000_000L) ||
            bannerAt !in at(releaseVideoNanos)..(at(bannerClearVideoNanos) + 350_000_000L)) return null

        val hiddenHp = playerHpOutOfFrame?.interval(::at)
        val hpTrack = playerHpPositions.takeIf { it.size >= 2 }?.let { positions ->
            ReplayReviewedHpTrack(positions.map { ReplayReviewedHpTrack.Sample(at(it.videoNanos), it.placement) },
                listOfNotNull(hiddenHp))
        }
        val shieldTrack = shieldPositions.takeIf { it.isNotEmpty() }?.let { positions ->
            ReplayReviewedShieldTrack(positions.map { at(it.videoNanos) to it.bounds })
        }
        val contactAt = at(contactVideoNanos)
        return ReplayReceivingChargeVisualInterval(
            at(shieldChoiceVideoNanos), at(releaseVideoNanos), at(fallbackDeparture), contactAt,
            at(strikeClearVideoNanos), at(visualEnd), camera.window("OPPONENT", ::at),
            playerBodyOutOfFrame?.interval(::at), opponentBodyOutOfFrame?.interval(::at)
                ?: hideOpponentBodyAtVideoNanos?.let { at(it) until at(visualEnd) },
            shield = ReplayReceivingShieldVisual(
                at(shieldSelectedVideoNanos), at(shieldOffscreenVideoNanos), at(shieldReturnVideoNanos),
                at(blockedVideoNanos) until at(blockedClearVideoNanos),
                at(shieldFadeVideoNanos ?: shieldClearVideoNanos), at(shieldClearVideoNanos),
                choiceFrames = at(shieldChoiceVideoNanos) until at(shieldChoiceClearVideoNanos),
                availableShields = availableShields,
                bannerFrames = at(releaseVideoNanos) until at(bannerClearVideoNanos),
                controlsHoldAtNanos = at(controlsHoldVideoNanos ?: shieldChoiceVideoNanos),
                controlsReturnAtNanos = at(controlsReturnVideoNanos),
                attackerPeakAtNanos = attackerPeakVideoNanos?.let(::at),
                projectileInFrame = projectileDepartureVideoNanos != null,
                effectFrames = waterEffectVideoNanos?.let { at(it) until at(strikeClearVideoNanos) },
                spendAtNanos = shieldSpendVideoNanos?.let(::at),
                spentColorAtNanos = spentColorVideoNanos?.let(::at),
                showOutlineWhileReframing = showOutlineWhileReframing,
                outlineClearAtNanos = shieldOutlineClearVideoNanos?.let(::at),
                shieldPlacement = shieldTrack,
                playerHpOutOfFrame = hiddenHp,
                opponentHpOutOfFrame = hideOpponentHpAtVideoNanos?.let { at(it) until at(visualEnd) },
                playerHpTrack = hpTrack,
            ),
        )
    }

    private fun ArchivedRealityArticle.nativeCrop(name: String) = (payload as? ArchivedCropCaptured)?.takeIf {
        it.cropName == name && it.overlayBounds == null && ReplayUncataloguedChargeBanner.validNativeCrop(it)
    }

    private fun List<Long>.strictlyIncreasing() = zipWithNext().all { (left, right) -> left < right }

    private companion object {
        val BANNER_SOURCES = setOf("ANNOUNCEMENT_CROP_CAPTURE", "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE")
    }
}
