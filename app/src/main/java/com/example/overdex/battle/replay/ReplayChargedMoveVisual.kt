package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedGetReadyWitnessed
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import kotlinx.serialization.Serializable

/** Native video cues for the presentation of an independently supported shielded charge. */
@Serializable
data class ReplayChargedMoveVisualReview(
    val preparationArticleId: String,
    val chargeArticleId: String,
    val shieldCropArticleId: String,
    val followingChargeArticleId: String,
    val defender: String,
    val preparation: Cue,
    val release: Cue,
    val projectileDeparture: Cue,
    val shieldAppearance: Cue,
    val blocked: Cue,
    val shieldClear: Cue,
    val controlsReturn: Cue,
    val followingPreparation: Cue,
    val camera: ReplayChargeCameraReview? = null,
    val playerBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val playerHpOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val blockedAppearance: Cue? = null,
    val blockedClear: Cue? = null,
    val playerHpPositions: List<ReplayHpPlacementReview.Sample> = emptyList(),
    val opponentHpPositions: List<ReplayHpPlacementReview.Sample> = emptyList(),
) {
    /** Last negative or unclear frame, followed by the first positive frame. */
    @Serializable
    data class Cue(val beforeVideoNanos: Long, val visibleVideoNanos: Long)

    internal fun checked(row: (String) -> ArchivedRealityArticle?, videoTime: (Long) -> Boolean,
                         at: (Long) -> Long): Boolean {
        val cues = listOf(preparation, release, projectileDeparture, shieldAppearance, blocked, shieldClear,
            controlsReturn, followingPreparation)
        if (defender.isBlank() || cues.any { it.beforeVideoNanos >= it.visibleVideoNanos ||
                !videoTime(it.beforeVideoNanos) || !videoTime(it.visibleVideoNanos) } ||
            cues.zipWithNext().any { (a, b) -> a.visibleVideoNanos > b.beforeVideoNanos }) return false

        val prepRow = row(preparationArticleId) ?: return false
        val chargeRow = row(chargeArticleId) ?: return false
        val shieldRow = row(shieldCropArticleId) ?: return false
        val followingRow = row(followingChargeArticleId) ?: return false
        val prepAt = prepRow.monotonicTimeNanos ?: return false
        val chargeAt = chargeRow.monotonicTimeNanos ?: return false
        val shieldAt = shieldRow.monotonicTimeNanos ?: return false
        val followingAt = followingRow.monotonicTimeNanos ?: return false
        val charge = chargeRow.payload as? ArchivedChargedMoveEnergySpent ?: return false
        val prepText = witnessedBanner(prepRow, row) ?: return false
        val chargeText = witnessedBanner(chargeRow, row) ?: return false
        val followingText = witnessedBanner(followingRow, row) ?: return false
        if (prepRow.payload != ArchivedGetReadyWitnessed || prepRow.sourceId != "GET_READY_WITNESS" ||
            !prepText.equals("Get Ready", true) || chargeRow.sourceId != "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" ||
            charge.side != "PLAYER" || !chargeText.equals("${charge.speciesName} used ${charge.moveName}", true) ||
            followingRow.payload != ArchivedChargeMoveUsedAnnounced ||
            followingRow.sourceId != "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS" ||
            !followingText.startsWith("$defender used ", ignoreCase = true) || !ReplayVisibleShield.eligible(shieldRow)) return false

        // Link each reviewed phase to its original exchange. A positive shield
        // reading is checked again when an actual Replay charge is selected.
        return prepAt < chargeAt && chargeAt < shieldAt && shieldAt < followingAt &&
            prepAt - at(preparation.visibleVideoNanos) in 0..MAX_CUE_CAPTURE_DELAY_NANOS &&
            chargeAt - at(release.visibleVideoNanos) in 0..MAX_CUE_CAPTURE_DELAY_NANOS &&
            shieldAt in at(shieldAppearance.beforeVideoNanos)..at(shieldClear.visibleVideoNanos) &&
            followingAt - at(followingPreparation.visibleVideoNanos) in 0..MAX_FOLLOWUP_PREPARATION_NANOS
    }

    internal fun withCheckedDetails(videoTime: (Long) -> Boolean): ReplayChargedMoveVisualReview {
        val checkedCamera = camera?.takeIf { it.checked(this, videoTime) }
        fun withinRecipientShot(window: ReplayReceivingChargeVisualReview.OutOfFrame) =
            checkedCamera != null && window.fits(checkedCamera.panVideoNanos, checkedCamera.wideVideoNanos) &&
                window.firstAbsentVideoNanos <= shieldAppearance.visibleVideoNanos &&
                window.firstVisibleVideoNanos >= shieldClear.visibleVideoNanos &&
                videoTime(window.firstAbsentVideoNanos) && videoTime(window.firstVisibleVideoNanos)

        val localBlock = blockedAppearance?.takeIf {
            it.beforeVideoNanos >= shieldAppearance.visibleVideoNanos &&
                it.visibleVideoNanos > it.beforeVideoNanos && it.visibleVideoNanos < shieldClear.visibleVideoNanos &&
                videoTime(it.beforeVideoNanos) && videoTime(it.visibleVideoNanos)
        }
        val firstBlock = localBlock?.visibleVideoNanos ?: blocked.visibleVideoNanos
        val clearBlock = blockedClear?.takeIf { clear ->
            clear.beforeVideoNanos >= firstBlock && clear.visibleVideoNanos > clear.beforeVideoNanos &&
                clear.visibleVideoNanos - firstBlock in 1L until MAX_BLOCKED_LABEL_NANOS &&
                videoTime(clear.beforeVideoNanos) && videoTime(clear.visibleVideoNanos)
        }
        val nearHpHidden = playerHpOutOfFrame?.takeIf(::withinRecipientShot)
        fun checkedPositions(samples: List<ReplayHpPlacementReview.Sample>, first: Long, last: Long) =
            samples.takeIf {
                it.size in 2..100 && it.zipWithNext().all { (a, b) -> a.videoNanos < b.videoNanos } &&
                    it.all { sample -> sample.videoNanos in first..last && videoTime(sample.videoNanos) &&
                        sample.placement.isComplete() }
            }.orEmpty()

        return copy(
            camera = checkedCamera,
            playerBodyOutOfFrame = playerBodyOutOfFrame?.takeIf(::withinRecipientShot),
            playerHpOutOfFrame = nearHpHidden,
            blockedAppearance = localBlock,
            blockedClear = clearBlock,
            playerHpPositions = nearHpHidden?.let {
                checkedPositions(playerHpPositions, it.firstVisibleVideoNanos, checkedCamera!!.wideVideoNanos)
            }.orEmpty(),
            opponentHpPositions = clearBlock?.let {
                checkedPositions(opponentHpPositions, shieldAppearance.beforeVideoNanos, it.visibleVideoNanos)
            }.orEmpty(),
        )
    }

    internal fun interval(at: (Long) -> Long) = ReplayChargedMoveVisualInterval(
        at(preparation.visibleVideoNanos), at(release.visibleVideoNanos), at(projectileDeparture.visibleVideoNanos),
        at(shieldAppearance.visibleVideoNanos), at(blocked.visibleVideoNanos), at(shieldClear.beforeVideoNanos),
        at(shieldClear.visibleVideoNanos),
        at(controlsReturn.visibleVideoNanos), at(followingPreparation.visibleVideoNanos),
        playerBodyOutOfFrame?.interval(at), playerHpOutOfFrame?.interval(at),
        blockedClear?.let { at(blockedAppearance?.visibleVideoNanos ?: blocked.visibleVideoNanos) until at(it.visibleVideoNanos) },
        hpPositions(playerHpPositions, at), hpPositions(opponentHpPositions, at),
    )

    private fun hpPositions(samples: List<ReplayHpPlacementReview.Sample>, at: (Long) -> Long): ReplayReviewedHpTrack? =
        samples.takeIf { it.isNotEmpty() }?.let { keys ->
            ReplayReviewedHpTrack(keys.map { ReplayReviewedHpTrack.Sample(at(it.videoNanos), it.placement) }, emptyList())
        }

    private fun witnessedBanner(article: ArchivedRealityArticle, row: (String) -> ArchivedRealityArticle?): String? {
        val at = article.monotonicTimeNanos ?: return null
        val banner = (article.predecessorIds + article.evidenceReferences.orEmpty()).distinct().mapNotNull(row).singleOrNull {
            it.monotonicTimeNanos == at && it.sourceId == "ANNOUNCEMENT_WITNESS" && it.payload is ArchivedRawText
        } ?: return null
        if (banner.evidenceReferences.orEmpty().mapNotNull(row).none {
                val crop = it.payload as? ArchivedCropCaptured
                it.monotonicTimeNanos == at && crop?.cropName == "AnnouncementCrop" &&
                    it.sourceId in ANNOUNCEMENT_CAPTURE_SOURCES && crop.mediaType == "image/png" &&
                    crop.byteCount > 0 && crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png"
            }) return null
        return (banner.payload as ArchivedRawText).value.trim().trimEnd('!', '.')
    }

    private companion object {
        val ANNOUNCEMENT_CAPTURE_SOURCES = setOf("ANNOUNCEMENT_CROP_CAPTURE", "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE")
        const val MAX_CUE_CAPTURE_DELAY_NANOS = 1_250_000_000L
        const val MAX_FOLLOWUP_PREPARATION_NANOS = 10_000_000_000L
        const val MAX_BLOCKED_LABEL_NANOS = 4_000_000_000L
    }
}

internal data class ReplayChargedMoveVisualInterval(
    val preparationAtNanos: Long,
    val releaseAtNanos: Long,
    val projectileDepartureAtNanos: Long,
    val shieldAtNanos: Long,
    val contactAtNanos: Long,
    val shieldFadeAtNanos: Long,
    val shieldClearAtNanos: Long,
    val controlsReturnAtNanos: Long,
    val followingPreparationAtNanos: Long,
    val playerBodyOutOfFrame: LongRange?,
    val playerHpOutOfFrame: LongRange?,
    val blockFrames: LongRange?,
    val playerHpPositions: ReplayReviewedHpTrack?,
    val opponentHpPositions: ReplayReviewedHpTrack?,
) {
    fun strikeProgressAt(cursor: Long): Float = ReplayChargePose.reviewedStrikeProgress(
        cursor, releaseAtNanos, projectileDepartureAtNanos, contactAtNanos,
    )

    fun shieldAt(cursor: Long, defender: String): ReplayProtectShield? =
        if (cursor in shieldAtNanos until shieldClearAtNanos)
            ReplayProtectShield(defender, cursor - contactAtNanos, shieldClearAtNanos - shieldFadeAtNanos,
                fadeDelayNanos = shieldFadeAtNanos - contactAtNanos)
        else null
}
