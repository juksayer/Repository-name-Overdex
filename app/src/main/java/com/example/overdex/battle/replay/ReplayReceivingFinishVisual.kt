package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import kotlinx.serialization.Serializable

/** Original video timing for an independently resolved unshielded charged finish. */
@Serializable
data class ReplayReceivingFinishVisualReview(
    val bannerArticleId: String,
    val preparationArticleId: String,
    val aftermathCropArticleId: String,
    val species: String,
    val defender: String,
    val move: String,
    val preparationVideoNanos: Long,
    val releaseVideoNanos: Long,
    val projectileDepartureVideoNanos: Long,
    val contactVideoNanos: Long,
    val strikeClearVideoNanos: Long,
    val bannerClearVideoNanos: Long,
    val orangeAtVideoNanos: Long,
    val barClearVideoNanos: Long,
    val orangeColumns: Int,
    val barColumns: Int,
    val faintStartVideoNanos: Long,
    val faintClearVideoNanos: Long,
    val burstStartVideoNanos: Long,
    val burstClearVideoNanos: Long,
    val camera: ReplayChargeCameraReview,
    val playerBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val opponentBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val preparationClearVideoNanos: Long? = null,
) {
    internal fun resolve(
        clock: ReplayCalibratedVideoClock,
        start: Long,
        end: Long,
        row: (String) -> ArchivedRealityArticle?,
    ): ReplayReceivingChargeVisualInterval? {
        val strike = listOf(preparationVideoNanos, releaseVideoNanos, projectileDepartureVideoNanos,
            contactVideoNanos, strikeClearVideoNanos)
        val finish = listOf(strikeClearVideoNanos, faintStartVideoNanos, faintClearVideoNanos, burstClearVideoNanos)
        val promptClear = preparationClearVideoNanos ?: releaseVideoNanos
        if (strike.zipWithNext().any { (before, after) -> before >= after } ||
            finish.zipWithNext().any { (before, after) -> before >= after } ||
            releaseVideoNanos - preparationVideoNanos !in 1..12_000_000_000L ||
            promptClear !in (preparationVideoNanos + 1)..releaseVideoNanos ||
            burstClearVideoNanos - contactVideoNanos !in 1..6_000_000_000L ||
            bannerClearVideoNanos !in contactVideoNanos..faintStartVideoNanos ||
            orangeAtVideoNanos !in contactVideoNanos until barClearVideoNanos ||
            barClearVideoNanos > faintStartVideoNanos ||
            burstStartVideoNanos !in camera.wideVideoNanos..faintStartVideoNanos ||
            barColumns !in 20..2_160 || orangeColumns !in 1..barColumns ||
            species.isBlank() || defender.isBlank() || move.isBlank() || !camera.matches(this)) return null
        if (playerBodyOutOfFrame?.fits(camera.moveInVideoNanos, strikeClearVideoNanos) == false ||
            opponentBodyOutOfFrame?.fits(camera.panVideoNanos, camera.wideVideoNanos) == false) return null
        val facing = camera.playerFacing ?: return null
        val mapped = (strike + finish + listOf(promptClear, bannerClearVideoNanos, orangeAtVideoNanos, barClearVideoNanos,
            burstStartVideoNanos, camera.moveInVideoNanos, camera.attackerFramedVideoNanos, camera.panVideoNanos,
            camera.recipientFramedVideoNanos, camera.returnVideoNanos, camera.wideVideoNanos,
            facing.frontVideoNanos, facing.clearFrontVideoNanos) +
            listOfNotNull(playerBodyOutOfFrame, opponentBodyOutOfFrame).flatMap { listOf(it.firstAbsentVideoNanos, it.firstVisibleVideoNanos) })
            .associateWith { pts -> clock.nativeVideoToArchiveNanos(pts)?.takeIf { it in start..end } ?: return null }
        fun at(pts: Long) = mapped.getValue(pts)
        val prep = row(preparationArticleId) ?: return null
        val banner = row(bannerArticleId) ?: return null
        val aftermath = row(aftermathCropArticleId) ?: return null
        val prepTime = prep.monotonicTimeNanos ?: return null
        val bannerTime = banner.monotonicTimeNanos ?: return null
        val aftermathTime = aftermath.monotonicTimeNanos ?: return null
        val prepText = (prep.payload as? ArchivedRawText)?.value?.trim()
        val bannerText = (banner.payload as? ArchivedRawText)?.value?.trim().orEmpty()
        val named = "$species used $move!"
        val prepImage = prep.linkedCrop(row, "MATCH_OUTCOME_PROBE_CAPTURE", "MatchOutcomeCrop") ?: return null
        // Older saved banners include the HUD outside the native sentence.
        // The reviewed release names an already-resolved attack, using only its first complete sentence.
        val bannerImage = banner.linkedCrop(row, "ANNOUNCEMENT_CROP_CAPTURE", "AnnouncementCrop", allowOverlay = true) ?: return null
        val aftermathImage = aftermath.nativeCrop("CHARGED_IMPACT_HP_CAPTURE", "ChargedImpactHpCrop") ?: return null
        if (prep.sourceId != "MATCH_OUTCOME_TEXT_WITNESS" || !prepText.equals("No Protect Shields remaining!", true) ||
            banner.sourceId != "ANNOUNCEMENT_WITNESS" ||
            !named.equals(bannerText.substringBefore('!') + "!", true) || '!' !in bannerText ||
            prepTime !in at(preparationVideoNanos) until at(promptClear) ||
            bannerTime - at(releaseVideoNanos) !in 0..1_500_000_000L ||
            aftermathTime !in at(burstStartVideoNanos)..(at(burstClearVideoNanos) + 650_000_000L) ||
            listOf(prepImage, aftermathImage).any { it.sourceWidth != bannerImage.sourceWidth ||
                it.sourceHeight != bannerImage.sourceHeight }) return null

        return ReplayReceivingChargeVisualInterval(
            at(preparationVideoNanos), at(releaseVideoNanos), at(projectileDepartureVideoNanos), at(contactVideoNanos),
            at(strikeClearVideoNanos), end, camera.window("OPPONENT", ::at),
            playerBodyOutOfFrame?.interval(::at), opponentBodyOutOfFrame?.interval(::at),
            finish = ReplayReceivingFinishVisual(
                at(promptClear), at(bannerClearVideoNanos), at(orangeAtVideoNanos) until at(barClearVideoNanos),
                orangeColumns.toFloat() / barColumns,
                ReplayFaintVisualInterval(at(faintStartVideoNanos), at(faintClearVideoNanos), contraction = true),
                at(burstStartVideoNanos) until at(burstClearVideoNanos),
            ),
        )
    }

    private fun ReplayChargeCameraReview.matches(review: ReplayReceivingFinishVisualReview): Boolean {
        val facing = playerFacing ?: return false
        return moveInVideoNanos in review.preparationVideoNanos..review.releaseVideoNanos &&
            attackerFramedVideoNanos in (review.releaseVideoNanos + 1) until panVideoNanos &&
            panVideoNanos <= review.projectileDepartureVideoNanos &&
            recipientFramedVideoNanos in (panVideoNanos + 1)..review.strikeClearVideoNanos &&
            returnVideoNanos in review.strikeClearVideoNanos until wideVideoNanos &&
            wideVideoNanos <= review.faintStartVideoNanos &&
            facing.frontVideoNanos in panVideoNanos..review.strikeClearVideoNanos &&
            facing.clearFrontVideoNanos in returnVideoNanos..wideVideoNanos
    }

    private fun ArchivedRealityArticle.linkedCrop(
        row: (String) -> ArchivedRealityArticle?,
        source: String,
        cropName: String,
        allowOverlay: Boolean = false,
    ): ArchivedCropCaptured? =
        (evidenceReferences.orEmpty() + predecessorIds).distinct().mapNotNull { id ->
            row(id)?.takeIf { it.matchId == matchId && it.monotonicTimeNanos == monotonicTimeNanos }
                ?.nativeCrop(source, cropName, allowOverlay)
        }.singleOrNull()

    private fun ArchivedRealityArticle.nativeCrop(
        source: String,
        cropName: String,
        allowOverlay: Boolean = false,
    ): ArchivedCropCaptured? =
        (payload as? ArchivedCropCaptured)?.takeIf {
            sourceId == source && it.cropName == cropName && it.mediaType == "image/png" &&
                (allowOverlay || it.overlayBounds == null) && it.byteCount > 0 && it.sha256.matches(Regex("[a-f0-9]{64}")) &&
                it.artifactPath == "artifacts/crops/sha256/${it.sha256}.png" &&
                it.cropLeft in 0 until it.cropRight && it.cropRight <= it.sourceWidth &&
                it.cropTop in 0 until it.cropBottom && it.cropBottom <= it.sourceHeight
        }
}

internal data class ReplayReceivingFinishVisual(
    val promptClearAtNanos: Long,
    val bannerClearAtNanos: Long,
    val orangeFrames: LongRange,
    val orangeFraction: Float,
    val faint: ReplayFaintVisualInterval,
    val burstFrames: LongRange,
    val shieldChoiceFrames: LongRange? = null,
    val shieldChoiceCount: Int? = null,
    val emptyFrames: LongRange? = null,
    val hpAppearanceAtNanos: Long? = null,
    val faintSourceAtNanos: Long? = null,
    val replacementPickerAtNanos: Long? = null,
    val replacementPickerFrames: LongRange? = null,
    val orangeBorderFrames: LongRange? = null,
    val ballDropAtNanos: Long? = null,
    val attackerPeakAtNanos: Long? = null,
    private val playerHpTrack: ReplayReviewedHpTrack? = null,
    private val lastHpPlacementAtNanos: Long? = null,
) {
    fun playerHpPlacementAt(cursor: Long) = cursor.takeIf { it in orangeFrames || emptyFrames?.contains(it) == true }
        ?.let { playerHpTrack?.placementAt(minOf(it, lastHpPlacementAtNanos ?: it), maxAdjacentGapNanos = 200_000_000L) }
}
