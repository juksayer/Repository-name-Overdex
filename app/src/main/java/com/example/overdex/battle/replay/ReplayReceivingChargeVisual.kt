package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import kotlinx.serialization.Serializable

/** A source-aligned view of one shielded attack from the receiving phone. */
@Serializable
data class ReplayReceivingChargeVisualReview(
    val bannerArticleId: String,
    val shieldCropArticleId: String,
    val preparationCropArticleId: String,
    val species: String,
    val defender: String,
    val move: String,
    val preparationVideoNanos: Long,
    val shieldSelectedVideoNanos: Long,
    val releaseVideoNanos: Long,
    val shieldOffscreenVideoNanos: Long,
    val projectileDepartureVideoNanos: Long,
    val shieldReturnVideoNanos: Long,
    val contactVideoNanos: Long,
    val blockedVideoNanos: Long,
    val shieldFadeVideoNanos: Long,
    val shieldClearVideoNanos: Long,
    val controlsReturnVideoNanos: Long,
    val camera: ReplayChargeCameraReview,
    val blockedClearVideoNanos: Long? = null,
    val playerBodyOutOfFrame: OutOfFrame? = null,
    val opponentBodyOutOfFrame: OutOfFrame? = null,
) {
    @Serializable
    data class OutOfFrame(val firstAbsentVideoNanos: Long, val firstVisibleVideoNanos: Long) {
        internal fun fits(after: Long, through: Long) =
            firstAbsentVideoNanos >= after && firstVisibleVideoNanos <= through && firstAbsentVideoNanos < firstVisibleVideoNanos

        internal fun interval(at: (Long) -> Long) = at(firstAbsentVideoNanos) until at(firstVisibleVideoNanos)
    }

    internal fun resolve(
        clock: ReplayCalibratedVideoClock,
        start: Long,
        end: Long,
        support: ReplayVisibleShield.OutcomeShieldEvidence,
        preparation: ArchivedRealityArticle?,
    ): ReplayReceivingChargeVisualInterval? {
        val times = listOf(preparationVideoNanos, shieldSelectedVideoNanos, releaseVideoNanos,
            shieldOffscreenVideoNanos, projectileDepartureVideoNanos, shieldReturnVideoNanos,
            contactVideoNanos, blockedVideoNanos, shieldFadeVideoNanos, shieldClearVideoNanos,
            controlsReturnVideoNanos)
        if (times.zipWithNext().any { (before, after) -> before >= after } ||
            releaseVideoNanos - preparationVideoNanos !in 1..12_000_000_000L ||
            controlsReturnVideoNanos - releaseVideoNanos !in 1..5_000_000_000L ||
            !camera.checkedReceiving(this)) return null
        val blockClear = blockedClearVideoNanos ?: controlsReturnVideoNanos
        if (blockClear <= blockedVideoNanos || blockClear - controlsReturnVideoNanos !in -2_000_000_000L..3_000_000_000L)
            return null
        if (playerBodyOutOfFrame?.fits(camera.moveInVideoNanos, contactVideoNanos) == false ||
            opponentBodyOutOfFrame?.fits(camera.panVideoNanos, camera.wideVideoNanos) == false) return null
        val facing = camera.playerFacing ?: return null
        val cameraTimes = listOf(camera.moveInVideoNanos, camera.attackerFramedVideoNanos, camera.panVideoNanos,
            camera.recipientFramedVideoNanos, camera.returnVideoNanos, camera.wideVideoNanos,
            facing.frontVideoNanos, facing.clearFrontVideoNanos)
        val outOfFrameTimes = listOfNotNull(playerBodyOutOfFrame, opponentBodyOutOfFrame)
            .flatMap { listOf(it.firstAbsentVideoNanos, it.firstVisibleVideoNanos) }
        val mapped = (times + cameraTimes + outOfFrameTimes + blockClear).associateWith { pts ->
            clock.nativeVideoToArchiveNanos(pts)?.takeIf { it in start..end } ?: return null
        }
        val preparationImage = preparation?.payload as? ArchivedCropCaptured ?: return null
        val preparationAt = preparation.monotonicTimeNanos ?: return null
        val bannerAt = support.banner.monotonicTimeNanos ?: return null
        val blockAt = support.block.monotonicTimeNanos ?: return null
        val announcement = support.announcementCrop.payload as ArchivedCropCaptured
        val text = (support.banner.payload as? ArchivedRawText)?.value?.trim()
        val promptWindow = mapped.getValue(preparationVideoNanos)..mapped.getValue(shieldSelectedVideoNanos)
        if (support.banner.articleId != bannerArticleId || !"$species used $move!".equals(text, ignoreCase = true) ||
            species.isBlank() || defender.isBlank() || move.isBlank() || preparation.matchId != support.banner.matchId ||
            preparation.sourceId != "OPPONENT_TERMINAL_VISUAL_CAPTURE" ||
            preparationImage.cropName != "OpponentTerminalVisualCrop" ||
            preparationImage.mediaType != "image/png" || preparationImage.overlayBounds != null ||
            preparationImage.byteCount <= 0L || preparationImage.sha256.length != 64 ||
            preparationImage.artifactPath != "artifacts/crops/sha256/${preparationImage.sha256}.png" ||
            preparationImage.sourceWidth != announcement.sourceWidth ||
            preparationImage.sourceHeight != announcement.sourceHeight ||
            preparationAt !in promptWindow ||
            bannerAt - mapped.getValue(releaseVideoNanos) !in 0..1_250_000_000L ||
            blockAt !in mapped.getValue(blockedVideoNanos)..mapped.getValue(shieldClearVideoNanos)) return null
        fun at(pts: Long) = mapped.getValue(pts)
        return ReplayReceivingChargeVisualInterval(
            at(preparationVideoNanos), at(releaseVideoNanos), at(projectileDepartureVideoNanos),
            at(contactVideoNanos), at(shieldClearVideoNanos), at(controlsReturnVideoNanos),
            camera.window("OPPONENT", ::at), playerBodyOutOfFrame?.interval(::at), opponentBodyOutOfFrame?.interval(::at),
            shield = ReplayReceivingShieldVisual(
                at(shieldSelectedVideoNanos), at(shieldOffscreenVideoNanos), at(shieldReturnVideoNanos),
                at(blockedVideoNanos) until at(blockClear), at(shieldFadeVideoNanos), at(shieldClearVideoNanos),
            ),
        )
    }
}

internal data class ReplayReceivingChargeVisualInterval(
    val preparationAtNanos: Long,
    val releaseAtNanos: Long,
    val projectileDepartureAtNanos: Long,
    val contactAtNanos: Long,
    val strikeClearAtNanos: Long,
    val activeUntilNanos: Long,
    val camera: ReplayChargeCameraWindow,
    val playerBodyOutOfFrame: LongRange?,
    val opponentBodyOutOfFrame: LongRange?,
    val shield: ReplayReceivingShieldVisual? = null,
    val finish: ReplayReceivingFinishVisual? = null,
    val hit: ReplayReceivingHitVisual? = null,
) {
    val activeFrames = preparationAtNanos until activeUntilNanos
    val strikeFrames = releaseAtNanos until strikeClearAtNanos

    fun strikeProgressAt(cursor: Long) = if (shield?.projectileInFrame == false) {
        if (cursor < contactAtNanos) 0f else 1f
    } else ReplayChargePose.reviewedStrikeProgress(cursor, releaseAtNanos, projectileDepartureAtNanos, contactAtNanos)

    fun bodyRiseAt(cursor: Long): Float? {
        if (shield?.projectileInFrame == false) return 0f
        val peak = hit?.attackerPeakAtNanos ?: finish?.attackerPeakAtNanos ?: shield?.attackerPeakAtNanos ?: return null
        return when {
            cursor < releaseAtNanos || cursor >= projectileDepartureAtNanos -> 0f
            cursor < peak -> (cursor - releaseAtNanos).toFloat() / (peak - releaseAtNanos)
            else -> (projectileDepartureAtNanos - cursor).toFloat() / (projectileDepartureAtNanos - peak)
        }
    }
}

internal data class ReplayReceivingShieldVisual(
    val shieldSelectedAtNanos: Long,
    val shieldOffscreenAtNanos: Long,
    val shieldReturnAtNanos: Long,
    val blockFrames: LongRange,
    val shieldFadeAtNanos: Long,
    val shieldClearAtNanos: Long,
    val choiceFrames: LongRange? = null,
    val availableShields: Int? = null,
    val bannerFrames: LongRange? = null,
    val controlsHoldAtNanos: Long? = null,
    val controlsReturnAtNanos: Long? = null,
    val attackerPeakAtNanos: Long? = null,
    val projectileInFrame: Boolean = true,
    val effectFrames: LongRange? = null,
    val spendAtNanos: Long? = null,
    val spentColorAtNanos: Long? = null,
    val showOutlineWhileReframing: Boolean = false,
    private val outlineClearAtNanos: Long? = null,
    private val shieldPlacement: ReplayReviewedShieldTrack? = null,
    val playerHpOutOfFrame: LongRange? = null,
    val opponentHpOutOfFrame: LongRange? = null,
    private val playerHpTrack: ReplayReviewedHpTrack? = null,
) {
    fun playerHpPlacementAt(cursor: Long) = playerHpTrack?.placementAt(cursor, maxAdjacentGapNanos = 200_000_000L)

    fun shieldAt(cursor: Long, contactAtNanos: Long): ReplayProtectShield? {
        val outline = showOutlineWhileReframing &&
            cursor in shieldOffscreenAtNanos until (outlineClearAtNanos ?: shieldReturnAtNanos)
        return if (outline || cursor in shieldSelectedAtNanos until shieldOffscreenAtNanos ||
            cursor in shieldReturnAtNanos until shieldClearAtNanos)
            ReplayProtectShield("PLAYER", cursor - contactAtNanos, (shieldClearAtNanos - shieldFadeAtNanos).coerceAtLeast(1L),
                fadeDelayNanos = shieldFadeAtNanos - contactAtNanos,
                reviewedBounds = shieldPlacement?.at(cursor),
                reviewedWireframe = outline, reviewedSpentColor = spentColorAtNanos?.let { cursor >= it } == true)
        else null
    }
}
