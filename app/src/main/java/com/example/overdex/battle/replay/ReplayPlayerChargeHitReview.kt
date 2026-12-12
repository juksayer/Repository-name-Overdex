package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.abs

/** Native video timing for the presentation of an existing player charge against a living recipient. */
@Serializable
data class ReplayPlayerChargeHitReview(
    val chargeArticleId: String,
    val impactCropArticleId: String,
    val beforeHpArticleId: String,
    val afterHpArticleId: String,
    val defender: String,
    val preparationVideoNanos: Long,
    val releaseVideoNanos: Long,
    val bannerClearVideoNanos: Long,
    val damageTrailVideoNanos: Long,
    val effectStartVideoNanos: Long,
    val effectContactVideoNanos: Long,
    val effectClearVideoNanos: Long,
    val controlsReturnVideoNanos: Long,
    val controlsBeforeVideoNanos: Long? = null,
    val previousChargeArticleId: String? = null,
    val readyVideoNanos: Long? = null,
    val readyClearVideoNanos: Long? = null,
    val grade: String? = null,
    val gradeOnVideoNanos: Long? = null,
    val gradeClearVideoNanos: Long? = null,
    val camera: ReplayChargeCameraReview? = null,
    val orangeTrail: OrangeTrail? = null,
    val playerBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val opponentBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val windupZoom: WindupZoom? = null,
    val qteBubbles: ReplayQteBubbleReview? = null,
    val playerHpOutOfFrame: List<ReplayReceivingChargeVisualReview.OutOfFrame>? = null,
    val opponentHpOutOfFrame: List<ReplayReceivingChargeVisualReview.OutOfFrame>? = null,
    val playerHpPlacement: List<ReplayHpPlacementReview.Sample>? = null,
    val opponentHpPlacement: List<ReplayHpPlacementReview.Sample>? = null,
) {
    @Serializable
    data class WindupZoom(val startsVideoNanos: Long, val framedVideoNanos: Long)

    /** Widths reviewed in the retained impact crop, in columns of the same complete bar. */
    @Serializable
    data class OrangeTrail(
        val liveColumns: Int,
        val damageColumns: Int,
        val interiorColumns: Int,
        val clearVideoNanos: Long,
        val liveColor: String? = null,
        val taperStartVideoNanos: Long? = null,
    )

    internal fun resolve(
        clock: ReplayCalibratedVideoClock,
        start: Long,
        end: Long,
        row: (String) -> ArchivedRealityArticle?,
    ): ReplayPlayerChargeHitVisual? {
        val gradeLabel = grade?.trim()?.uppercase(Locale.ROOT)
        if (defender.isBlank() || (previousChargeArticleId == null) != (controlsBeforeVideoNanos == null) ||
            !optionalInterval(readyVideoNanos, readyClearVideoNanos, preparationVideoNanos, releaseVideoNanos) ||
            (gradeLabel == null) != (gradeOnVideoNanos == null) ||
            (gradeLabel != null && gradeLabel !in setOf("NICE", "GREAT", "EXCELLENT")) ||
            !optionalInterval(gradeOnVideoNanos, gradeClearVideoNanos,
                readyClearVideoNanos ?: preparationVideoNanos, releaseVideoNanos)) return null

        val strike = listOf(preparationVideoNanos, releaseVideoNanos, effectStartVideoNanos,
            effectContactVideoNanos, effectClearVideoNanos, controlsReturnVideoNanos)
        val cameraTimes = camera?.let {
            listOfNotNull(it.moveInVideoNanos, it.attackerFramedVideoNanos, it.panVideoNanos, it.recipientFramedVideoNanos,
                it.returnVideoNanos, it.wideVideoNanos, it.playerFacing?.frontVideoNanos, it.playerFacing?.clearFrontVideoNanos)
        }.orEmpty()
        val bodyTimes = listOfNotNull(playerBodyOutOfFrame, opponentBodyOutOfFrame)
            .flatMap { listOf(it.firstAbsentVideoNanos, it.firstVisibleVideoNanos) }
        val times = strike + cameraTimes + bodyTimes + listOfNotNull(bannerClearVideoNanos, damageTrailVideoNanos,
            controlsBeforeVideoNanos, readyVideoNanos, readyClearVideoNanos, gradeOnVideoNanos, gradeClearVideoNanos,
            orangeTrail?.clearVideoNanos, orangeTrail?.taperStartVideoNanos,
            windupZoom?.startsVideoNanos, windupZoom?.framedVideoNanos)
        val mapped = times.associateWith { clock.nativeVideoToArchiveNanos(it)?.takeIf { at -> at in start..end } ?: return null }
        fun at(pts: Long) = mapped.getValue(pts)
        if (!strike.zipWithNext().all { (before, after) -> before < after } ||
            releaseVideoNanos - preparationVideoNanos !in 1..MAX_PREPARATION_NANOS ||
            controlsReturnVideoNanos - releaseVideoNanos !in 1..MAX_RECOVERY_NANOS ||
            controlsBeforeVideoNanos?.let { preparationVideoNanos - it !in 1..MAX_CONTROL_GAP_NANOS } == true ||
            bannerClearVideoNanos !in effectContactVideoNanos..controlsReturnVideoNanos ||
            damageTrailVideoNanos !in releaseVideoNanos..effectClearVideoNanos ||
            camera?.fitsPlayerCharge() == false ||
            windupZoom?.let { zoom -> camera == null || zoom.startsVideoNanos !in camera.attackerFramedVideoNanos..releaseVideoNanos ||
                zoom.framedVideoNanos !in (zoom.startsVideoNanos + 1)..camera.panVideoNanos } == true ||
            playerBodyOutOfFrame?.let { camera == null || !it.fits(camera.panVideoNanos, camera.wideVideoNanos) } == true ||
            opponentBodyOutOfFrame?.let { camera == null || !it.fits(camera.moveInVideoNanos, camera.recipientFramedVideoNanos) } == true)
            return null

        val charge = namedSpend(chargeArticleId, "PLAYER", row) ?: return null
        val impactRow = row(impactCropArticleId) ?: return null
        val impactAt = impactRow.monotonicTimeNanos ?: return null
        val impact = impactRow.nativeCrop(IMPACT_SOURCES) ?: return null
        val beforeRow = row(beforeHpArticleId) ?: return null
        val afterRow = row(afterHpArticleId) ?: return null
        val beforeAt = beforeRow.monotonicTimeNanos ?: return null
        val afterAt = afterRow.monotonicTimeNanos ?: return null
        val before = beforeRow.completeOpponentHp() ?: return null
        val after = afterRow.completeOpponentHp() ?: return null
        if (listOf(impactRow, beforeRow, afterRow).any { it.matchId != charge.matchId } ||
            listOf(beforeAt, afterAt, impactAt, charge.at).any { it !in start..end } ||
            charge.at - at(releaseVideoNanos) !in 0..MAX_BANNER_CAPTURE_DELAY_NANOS || charge.at >= at(bannerClearVideoNanos) ||
            impactAt !in at(damageTrailVideoNanos) until at(controlsReturnVideoNanos) ||
            impactAt - at(effectClearVideoNanos) > IMPACT_RESIDUE_NANOS ||
            at(damageTrailVideoNanos) - beforeAt !in 1..MAX_HP_BRACKET_NANOS ||
            afterAt - at(damageTrailVideoNanos) !in 1..MAX_HP_BRACKET_NANOS || afterAt <= impactAt ||
            beforeAt < at(controlsBeforeVideoNanos ?: preparationVideoNanos) || afterAt > at(controlsReturnVideoNanos) ||
            !before.hasCompatibleGeometry(after, impact, charge.crop) ||
            !before.hasLivingDecreaseTo(after, beforeAt)) return null

        val previous = previousChargeArticleId?.let { id ->
            val earlier = namedSpend(id, "OPPONENT", row, allowOverlay = true) ?: return null
            if (earlier.matchId != charge.matchId || !earlier.species.equals(defender, ignoreCase = true) ||
                at(requireNotNull(controlsBeforeVideoNanos)) - earlier.at !in 1..MAX_RECOVERY_NANOS) return null
            earlier
        }
        val trail = orangeTrail?.let {
            val liveColor = it.liveColor?.trim()?.uppercase(Locale.ROOT)
            val taperAt = it.taperStartVideoNanos?.let(::at) ?: impactAt
            if (it.clearVideoNanos !in damageTrailVideoNanos..controlsReturnVideoNanos || taperAt !in impactAt until at(it.clearVideoNanos) ||
                (liveColor != null && liveColor !in LIVE_COLORS) || !it.matches(before, after, impact)) return null
            ReplayPlayerChargeHpTrail(it.liveColumns.toFloat() / it.interiorColumns,
                it.damageColumns.toFloat() / it.interiorColumns, taperAt, at(it.clearVideoNanos), afterAt, liveColor)
        }
        val playerHpHidden = resolveHpVisibility(playerHpOutOfFrame, clock)
        val opponentHpHidden = resolveHpVisibility(opponentHpOutOfFrame, clock)
        val preparationAt = at(preparationVideoNanos)
        val controlsReturnAt = at(controlsReturnVideoNanos)
        return ReplayPlayerChargeHitVisual(
            attacker = charge.species,
            defender = defender,
            move = charge.move,
            sourceAtNanos = charge.at,
            evidenceArticleIds = charge.articleIds + listOf(impactCropArticleId, beforeHpArticleId, afterHpArticleId) +
                previous?.articleIds.orEmpty(),
            previousChargeArticleId = previousChargeArticleId,
            controlsBeforeAtNanos = controlsBeforeVideoNanos?.let(::at),
            preparationAtNanos = preparationAt,
            releaseAtNanos = at(releaseVideoNanos),
            bannerClearAtNanos = at(bannerClearVideoNanos),
            damageTrailAtNanos = at(damageTrailVideoNanos),
            effectStartAtNanos = at(effectStartVideoNanos),
            effectContactAtNanos = at(effectContactVideoNanos),
            effectClearAtNanos = at(effectClearVideoNanos),
            controlsReturnAtNanos = controlsReturnAt,
            readyFrames = readyVideoNanos?.let { at(it) until at(requireNotNull(readyClearVideoNanos)) },
            gradeFrames = gradeOnVideoNanos?.let { at(it) until at(requireNotNull(gradeClearVideoNanos)) },
            grade = gradeLabel,
            camera = camera?.let { reviewed ->
                val facing = reviewed.playerFacing?.let { at(it.frontVideoNanos) until at(it.clearFrontVideoNanos) }
                reviewed.window("PLAYER", ::at).copy(reviewedPlayerFront = facing ?: LongRange.EMPTY,
                    reviewedWindupZoom = windupZoom?.let { at(it.startsVideoNanos)..at(it.framedVideoNanos) })
            },
            orangeTrail = trail,
            playerBodyOutOfFrame = playerBodyOutOfFrame?.interval(::at),
            opponentBodyOutOfFrame = opponentBodyOutOfFrame?.interval(::at),
            qteBubbles = qteBubbles?.resolve(
                clock, at(readyClearVideoNanos ?: preparationVideoNanos), at(releaseVideoNanos),
            ),
            playerHpOutOfFrame = playerHpHidden,
            opponentHpOutOfFrame = opponentHpHidden,
            playerHpPlacement = ReplayHpPlacementReview.resolve(
                playerHpPlacement, clock, preparationAt, controlsReturnAt, playerHpHidden,
            ),
            opponentHpPlacement = ReplayHpPlacementReview.resolve(
                opponentHpPlacement, clock, preparationAt, controlsReturnAt, opponentHpHidden,
            ),
        )
    }

    private fun resolveHpVisibility(
        hidden: List<ReplayReceivingChargeVisualReview.OutOfFrame>?,
        clock: ReplayCalibratedVideoClock,
    ): List<LongRange>? {
        if (hidden == null || hidden.size > 6 ||
            hidden.zipWithNext().any { (before, after) -> before.firstVisibleVideoNanos > after.firstAbsentVideoNanos }) return null
        return hidden.map { interval ->
            if (!interval.fits(preparationVideoNanos, controlsReturnVideoNanos)) return null
            val from = clock.nativeVideoToArchiveNanos(interval.firstAbsentVideoNanos) ?: return null
            val until = clock.nativeVideoToArchiveNanos(interval.firstVisibleVideoNanos) ?: return null
            from until until
        }
    }

    private fun ReplayChargeCameraReview.fitsPlayerCharge(): Boolean {
        val phases = listOf(moveInVideoNanos, attackerFramedVideoNanos, panVideoNanos, recipientFramedVideoNanos,
            returnVideoNanos, wideVideoNanos)
        return phases.zipWithNext().all { (before, after) -> before < after } &&
            moveInVideoNanos in preparationVideoNanos..releaseVideoNanos && attackerFramedVideoNanos <= releaseVideoNanos &&
            panVideoNanos in releaseVideoNanos..effectStartVideoNanos && recipientFramedVideoNanos <= effectContactVideoNanos &&
            returnVideoNanos >= effectContactVideoNanos && wideVideoNanos <= controlsReturnVideoNanos &&
            (playerFacing?.let { it.frontVideoNanos in moveInVideoNanos until panVideoNanos &&
                it.clearFrontVideoNanos in panVideoNanos..recipientFramedVideoNanos } != false)
    }

    private fun optionalInterval(first: Long?, last: Long?, from: Long, through: Long) =
        if (first == null || last == null) first == null && last == null
        else first in from until last && last <= through

    private data class NamedSpend(
        val matchId: String, val at: Long, val species: String, val move: String,
        val crop: ArchivedCropCaptured, val articleIds: Set<String>,
    )

    private fun namedSpend(
        id: String, side: String, row: (String) -> ArchivedRealityArticle?, allowOverlay: Boolean = false,
    ): NamedSpend? {
        val charge = row(id) ?: return null
        val at = charge.monotonicTimeNanos ?: return null
        val spend = charge.payload as? ArchivedChargedMoveEnergySpent ?: return null
        if (charge.sourceId != "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" || spend.side != side ||
            spend.basis != "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST" ||
            spend.speciesName.isBlank() || spend.moveName.isBlank() || spend.energyCost !in 1..100) return null
        val named = "${spend.speciesName} used ${spend.moveName}"
        val banner = charge.citedRows(row).singleOrNull { source ->
            val text = (source.payload as? ArchivedRawText)?.value?.trim()?.trimEnd('!', '.')
            source.sourceId == "ANNOUNCEMENT_WITNESS" && source.monotonicTimeNanos == at && named.equals(text, true)
        } ?: return null
        val image = banner.citedRows(row).mapNotNull { candidate ->
            val capture = candidate.nativeCrop(ANNOUNCEMENT_SOURCES, allowOverlay) ?: return@mapNotNull null
            if (candidate.monotonicTimeNanos != at) return@mapNotNull null
            candidate.articleId to capture
        }.singleOrNull() ?: return null
        return NamedSpend(charge.matchId, at, spend.speciesName, spend.moveName, image.second,
            setOf(charge.articleId, banner.articleId, image.first))
    }

    private fun ArchivedRealityArticle.citedRows(row: (String) -> ArchivedRealityArticle?) =
        (predecessorIds + evidenceReferences.orEmpty()).distinct().mapNotNull(row).filter { it.matchId == matchId }

    private fun ArchivedRealityArticle.nativeCrop(sources: Map<String, String>, allowOverlay: Boolean = false) =
        (payload as? ArchivedCropCaptured)?.takeIf {
            sources[sourceId] == it.cropName && it.mediaType == "image/png" && (allowOverlay || it.overlayBounds == null) &&
                it.byteCount > 0 && it.sha256.matches(SHA256) && it.artifactPath == "artifacts/crops/sha256/${it.sha256}.png" &&
                it.cropLeft in 0 until it.cropRight && it.cropRight <= it.sourceWidth &&
                it.cropTop in 0 until it.cropBottom && it.cropBottom <= it.sourceHeight
        }

    private fun ArchivedRealityArticle.completeOpponentHp() = (payload as? ArchivedCompleteHpBarObserved)?.takeIf { hp ->
        sourceId == "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS" && confidence?.let { it in .80f..1f } == true &&
            hp.side == "OPPONENT" && hp.status == "LIVE_COLOR" && hp.damageColumns == 0 &&
            hp.barLeft in 0 until hp.barRight && hp.barRight <= hp.sourceWidth &&
            hp.barTop in 0 until hp.barBottom && hp.barBottom <= hp.sourceHeight &&
            hp.barBottom - hp.barTop >= 3 && (hp.barRight - hp.barLeft) / (hp.barBottom - hp.barTop) >= 6 &&
            hp.interiorColumns in 32..(hp.barRight - hp.barLeft) && hp.liveColumns in 1..hp.interiorColumns
    }

    private fun ArchivedCompleteHpBarObserved.hasCompatibleGeometry(
        after: ArchivedCompleteHpBarObserved, impact: ArchivedCropCaptured, banner: ArchivedCropCaptured,
    ) = sourceWidth == after.sourceWidth && sourceHeight == after.sourceHeight &&
        sourceWidth == impact.sourceWidth && sourceHeight == impact.sourceHeight &&
        sourceWidth == banner.sourceWidth && sourceHeight == banner.sourceHeight

    private fun ArchivedCompleteHpBarObserved.hasLivingDecreaseTo(after: ArchivedCompleteHpBarObserved, beforeAt: Long): Boolean {
        if (appearanceStartedAtNanos?.let { it > beforeAt } == true ||
            after.appearanceStartedAtNanos?.let { it > beforeAt || appearanceStartedAtNanos != null && it != appearanceStartedAtNanos } == true)
            return false
        val drop = liveColumns.toLong() * after.interiorColumns - after.liveColumns.toLong() * interiorColumns
        return drop >= maxOf(interiorColumns, after.interiorColumns)
    }

    private fun OrangeTrail.matches(before: ArchivedCompleteHpBarObserved, after: ArchivedCompleteHpBarObserved,
                                    impact: ArchivedCropCaptured): Boolean {
        val observedMinimum = minOf(before.interiorColumns, after.interiorColumns)
        val observedMaximum = maxOf(before.interiorColumns, after.interiorColumns)
        val widthMargin = maxOf(3, observedMaximum / 10)
        if (interiorColumns !in 32..(impact.cropRight - impact.cropLeft) || liveColumns !in 1 until interiorColumns ||
            damageColumns !in 1..(interiorColumns - liveColumns) ||
            interiorColumns !in (observedMinimum - widthMargin)..(observedMaximum + widthMargin)) return false
        val live = liveColumns.toDouble() / interiorColumns
        val previous = (liveColumns + damageColumns).toDouble() / interiorColumns
        val tolerance = 3.0 / minOf(interiorColumns, observedMinimum)
        return abs(live - after.liveColumns.toDouble() / after.interiorColumns) <= tolerance &&
            abs(previous - before.liveColumns.toDouble() / before.interiorColumns) <= tolerance
    }

    private companion object {
        val SHA256 = Regex("[a-f0-9]{64}")
        val LIVE_COLORS = setOf("RED", "YELLOW", "GREEN")
        val ANNOUNCEMENT_SOURCES = mapOf("ANNOUNCEMENT_CROP_CAPTURE" to "AnnouncementCrop",
            "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE" to "AnnouncementCrop")
        val IMPACT_SOURCES = mapOf("MATCH_OUTCOME_PROBE_CAPTURE" to "MatchOutcomeCrop",
            "CHARGED_IMPACT_HP_CAPTURE" to "ChargedImpactHpCrop",
            "OPPONENT_TERMINAL_VISUAL_CAPTURE" to "OpponentTerminalVisualCrop")
        const val MAX_PREPARATION_NANOS = 12_000_000_000L
        const val MAX_RECOVERY_NANOS = 5_000_000_000L
        const val MAX_CONTROL_GAP_NANOS = 1_000_000_000L
        const val MAX_BANNER_CAPTURE_DELAY_NANOS = 1_500_000_000L
        const val MAX_HP_BRACKET_NANOS = 2_500_000_000L
        const val IMPACT_RESIDUE_NANOS = 250_000_000L
    }
}

internal data class ReplayPlayerChargeHitVisual(
    val attacker: String,
    val defender: String,
    val move: String,
    val sourceAtNanos: Long,
    val evidenceArticleIds: Set<String>,
    val previousChargeArticleId: String?,
    val controlsBeforeAtNanos: Long?,
    val preparationAtNanos: Long,
    val releaseAtNanos: Long,
    val bannerClearAtNanos: Long,
    val damageTrailAtNanos: Long,
    val effectStartAtNanos: Long,
    val effectContactAtNanos: Long,
    val effectClearAtNanos: Long,
    val controlsReturnAtNanos: Long,
    val readyFrames: LongRange?,
    val gradeFrames: LongRange?,
    val grade: String?,
    val camera: ReplayChargeCameraWindow?,
    val orangeTrail: ReplayPlayerChargeHpTrail?,
    val playerBodyOutOfFrame: LongRange?,
    val opponentBodyOutOfFrame: LongRange?,
    val qteBubbles: ReplayReviewedQte?,
    val playerHpOutOfFrame: List<LongRange>?,
    val opponentHpOutOfFrame: List<LongRange>?,
    val playerHpPlacement: ReplayReviewedHpTrack?,
    val opponentHpPlacement: ReplayReviewedHpTrack?,
) {
    fun strikeProgressAt(cursor: Long) =
        ReplayChargePose.reviewedStrikeProgress(cursor, releaseAtNanos, effectStartAtNanos, effectContactAtNanos)
}

internal data class ReplayPlayerChargeHpTrail(
    val filledFraction: Float,
    val orangeFraction: Float,
    val taperAtNanos: Long,
    val clearAtNanos: Long,
    val settledAtNanos: Long,
    val liveColor: String?,
) {
    fun displayAt(cursor: Long, ordinary: ReplayHpState?): ReplayHpState? = when {
        cursor < settledAtNanos -> ReplayHpState(
            filledFraction,
            damageTrailFraction = endFractionAt(cursor).takeIf { cursor < clearAtNanos },
            borderPulse = ordinary?.borderPulse == true,
            damageTimingReconstructed = true,
            reviewedFillColor = liveColor,
        )
        // The late sample confirms this charge's HP loss. A border pulse has its own clock.
        ordinary?.lastDamageSourceAtNanos == settledAtNanos -> ordinary.copy(
            damageTrailFraction = null,
            reviewedFillColor = liveColor,
        )
        else -> null
    }

    /** Approximate the visible taper between the retained full strip and the first clear frame. */
    private fun endFractionAt(cursor: Long): Float {
        val remaining = ((clearAtNanos - cursor).toDouble() /
            (clearAtNanos - taperAtNanos)).coerceIn(0.0, 1.0).toFloat()
        return filledFraction + orangeFraction * remaining
    }
}
