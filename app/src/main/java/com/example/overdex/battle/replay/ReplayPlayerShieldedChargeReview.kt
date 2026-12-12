package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import kotlinx.serialization.Serializable

/** Frames for one existing blocked player charge and its direct handoff to an opposing charge. */
@Serializable
data class ReplayPlayerShieldedChargeReview(
    val chargeArticleId: String,
    val gradeArticleId: String,
    val blockArticleId: String,
    val nextChargeArticleId: String,
    val nextPromptCropArticleId: String,
    val defender: String,
    val preparationVideoNanos: Long,
    val readyVideoNanos: Long,
    val readyClearVideoNanos: Long,
    val gradeOnVideoNanos: Long,
    val gradeClearVideoNanos: Long,
    val releaseVideoNanos: Long,
    val bannerClearVideoNanos: Long,
    val projectileDepartureVideoNanos: Long,
    val shieldAppearanceVideoNanos: Long,
    val contactVideoNanos: Long,
    val shieldClearVideoNanos: Long,
    val blockedVideoNanos: Long,
    val blockedClearVideoNanos: Long,
    val handoffVideoNanos: Long,
    val nextPromptVideoNanos: Long,
    val shieldFadeVideoNanos: Long? = null,
    val camera: ReplayChargeCameraReview? = null,
    val qteBubbles: ReplayQteBubbleReview? = null,
    val orb: ReplayShieldedOrbReview? = null,
    val shieldPlacement: List<ReplayShieldPlacementReview>? = null,
    val playerBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val opponentBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val opponentHpOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val playerHpOutOfFrame: List<ReplayReceivingChargeVisualReview.OutOfFrame> = emptyList(),
    val playerHpReturns: List<ReplayChargeHpReturnReview> = emptyList(),
    val opponentHpReturns: List<ReplayChargeHpReturnReview> = emptyList(),
) {
    internal fun resolveHpReturns(
        side: String,
        clock: ReplayCalibratedVideoClock,
        row: (String) -> ArchivedRealityArticle?,
    ): List<Pair<ReplayChargeHpReturnReview, ReplayChargeHpReturn>> {
        val (reviews, absences) = when (side) {
            "PLAYER" -> playerHpReturns to playerHpOutOfFrame
            "OPPONENT" -> opponentHpReturns to listOfNotNull(opponentHpOutOfFrame)
            else -> return emptyList()
        }
        if (reviews.size !in 1..4 || absences.isEmpty()) return emptyList()
        val start = clock.nativeVideoToArchiveNanos(gradeClearVideoNanos) ?: return emptyList()
        // The opponent's block label can stay over its bar into the next charge prompt.
        val endVideoNanos = if (side == "OPPONENT") maxOf(nextPromptVideoNanos, blockedClearVideoNanos) else nextPromptVideoNanos
        val end = clock.nativeVideoToArchiveNanos(endVideoNanos) ?: return emptyList()
        val hidden = absences.map {
            val absent = clock.nativeVideoToArchiveNanos(it.firstAbsentVideoNanos) ?: return emptyList()
            val visible = clock.nativeVideoToArchiveNanos(it.firstVisibleVideoNanos) ?: return emptyList()
            absent until visible
        }
        return reviews.distinct().groupBy { it.placements.firstOrNull()?.videoNanos }.values.mapNotNull { versions ->
            val source = versions.singleOrNull() ?: return@mapNotNull null
            source.resolve(side, clock, start, end, hidden, row)?.let { source to it }
        }
    }

    internal fun resolve(
        clock: ReplayCalibratedVideoClock,
        start: Long,
        end: Long,
        row: (String) -> ArchivedRealityArticle?,
    ): ReplayPlayerShieldedChargeVisual? {
        val stages = listOf(preparationVideoNanos, readyVideoNanos, readyClearVideoNanos, gradeOnVideoNanos,
            gradeClearVideoNanos, releaseVideoNanos, projectileDepartureVideoNanos, contactVideoNanos,
            shieldClearVideoNanos, handoffVideoNanos, nextPromptVideoNanos)
        val cameraStages = camera?.let {
            listOfNotNull(it.moveInVideoNanos, it.attackerFramedVideoNanos, it.panVideoNanos, it.recipientFramedVideoNanos,
                it.returnVideoNanos, it.wideVideoNanos, it.playerFacing?.frontVideoNanos, it.playerFacing?.clearFrontVideoNanos)
        }.orEmpty()
        if (playerHpOutOfFrame.size > 4 || playerHpOutOfFrame.zipWithNext().any { (previous, next) ->
                previous.firstVisibleVideoNanos > next.firstAbsentVideoNanos
            }) return null
        val visibilityStages = (listOfNotNull(playerBodyOutOfFrame, opponentBodyOutOfFrame, opponentHpOutOfFrame) + playerHpOutOfFrame)
            .flatMap { listOf(it.firstAbsentVideoNanos, it.firstVisibleVideoNanos) }
        val times = stages + cameraStages + visibilityStages + listOfNotNull(bannerClearVideoNanos, shieldAppearanceVideoNanos,
            blockedVideoNanos, blockedClearVideoNanos, shieldFadeVideoNanos)
        val mapped = times.associateWith { pts -> clock.nativeVideoToArchiveNanos(pts)?.takeIf { it in start..end } ?: return null }
        fun at(pts: Long) = mapped.getValue(pts)
        if (defender.isBlank() || !stages.zipWithNext().all { (first, second) -> first < second } ||
            releaseVideoNanos - preparationVideoNanos !in 1..MAX_CHARGE_PREPARATION_NANOS ||
            handoffVideoNanos - releaseVideoNanos !in 1..MAX_CHARGE_RECOVERY_NANOS ||
            nextPromptVideoNanos - handoffVideoNanos !in 1..MAX_PROMPT_DELAY_NANOS ||
            bannerClearVideoNanos !in (releaseVideoNanos + 1)..handoffVideoNanos ||
            shieldAppearanceVideoNanos !in releaseVideoNanos until contactVideoNanos ||
            shieldFadeVideoNanos?.let { it !in contactVideoNanos until shieldClearVideoNanos } == true ||
            blockedVideoNanos !in shieldAppearanceVideoNanos until handoffVideoNanos ||
            blockedClearVideoNanos <= blockedVideoNanos || blockedClearVideoNanos - nextPromptVideoNanos > MAX_BLOCK_AFTER_PROMPT_NANOS ||
            playerBodyOutOfFrame?.fits(preparationVideoNanos, nextPromptVideoNanos) == false ||
            opponentBodyOutOfFrame?.fits(preparationVideoNanos, nextPromptVideoNanos) == false ||
            opponentHpOutOfFrame?.fits(preparationVideoNanos, nextPromptVideoNanos) == false ||
            playerHpOutOfFrame.any { !it.fits(preparationVideoNanos, nextPromptVideoNanos) } ||
            camera?.fits() == false) return null

        val charge = row(chargeArticleId) ?: return null
        val spend = charge.payload as? ArchivedChargedMoveEnergySpent ?: return null
        val sourceAt = charge.monotonicTimeNanos ?: return null
        if (charge.sourceId != "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" || spend.side != "PLAYER" ||
            spend.basis != "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST" || spend.energyCost !in 1..100) return null
        val banner = charge.exactBanner(row) ?: return null
        if (!sameSpecies(banner.species, spend.speciesName) || !banner.move.equals(spend.moveName, ignoreCase = true) ||
            sourceAt !in at(releaseVideoNanos) until at(bannerClearVideoNanos) ||
            sourceAt - at(releaseVideoNanos) > MAX_BANNER_DELAY_NANOS) return null

        val gradeRow = row(gradeArticleId) ?: return null
        val grade = replayQteProgressGrade(gradeRow) ?: return null
        val gradeAt = gradeRow.monotonicTimeNanos ?: return null
        val gradeCrop = gradeRow.sameTimeCrop(row, GRADE_CROP_SOURCES) ?: return null
        val block = row(blockArticleId) ?: return null
        val blockAt = block.monotonicTimeNanos ?: return null
        val blockCrop = block.sameTimeCrop(row, OUTCOME_CROP_SOURCES) ?: return null
        val blockImage = blockCrop.payload as ArchivedCropCaptured
        if (gradeRow.matchId != charge.matchId || block.matchId != charge.matchId ||
            gradeAt !in at(gradeOnVideoNanos) until at(gradeClearVideoNanos) ||
            blockAt <= sourceAt || blockAt !in at(blockedVideoNanos) until at(blockedClearVideoNanos) ||
            !block.isExactBlocked(blockImage)) return null

        val nextCharge = row(nextChargeArticleId) ?: return null
        val nextAt = nextCharge.monotonicTimeNanos ?: return null
        val nextBanner = nextCharge.exactBanner(row) ?: return null
        val nextPrompt = row(nextPromptCropArticleId) ?: return null
        val nextPromptAt = nextPrompt.monotonicTimeNanos ?: return null
        val nextPromptImage = nextPrompt.nativeCrop(PROMPT_CROP_SOURCES) ?: return null
        if (nextCharge.matchId != charge.matchId || nextPrompt.matchId != charge.matchId ||
            nextCharge.sourceId != "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS" || nextCharge.payload != ArchivedChargeMoveUsedAnnounced ||
            !sameSpecies(nextBanner.species, defender) || nextAt <= maxOf(blockAt, nextPromptAt, at(blockedClearVideoNanos)) ||
            nextAt - at(nextPromptVideoNanos) !in 1..MAX_CHARGE_PREPARATION_NANOS ||
            nextPromptAt - at(nextPromptVideoNanos) !in 0..MAX_BANNER_DELAY_NANOS || nextAt !in start..end) return null
        val bannerImage = banner.crop.payload as ArchivedCropCaptured
        val images = listOf(gradeCrop.payload as ArchivedCropCaptured, blockImage,
            nextBanner.crop.payload as ArchivedCropCaptured, nextPromptImage)
        if (images.any { it.sourceWidth != bannerImage.sourceWidth || it.sourceHeight != bannerImage.sourceHeight }) return null

        val releaseAt = at(releaseVideoNanos)
        val shieldClearAt = at(shieldClearVideoNanos)
        val handoffAt = at(handoffVideoNanos)
        return ReplayPlayerShieldedChargeVisual(
            attacker = spend.speciesName,
            defender = defender,
            move = spend.moveName,
            nextMove = nextBanner.move,
            sourceAtNanos = sourceAt,
            blockSourceAtNanos = blockAt,
            nextSourceAtNanos = nextAt,
            nextBannerArticleId = nextBanner.article.articleId,
            evidenceArticleIds = setOf(charge.articleId, banner.article.articleId, banner.crop.articleId,
                gradeRow.articleId, gradeCrop.articleId, block.articleId, blockCrop.articleId,
                nextCharge.articleId, nextBanner.article.articleId, nextBanner.crop.articleId, nextPrompt.articleId),
            preparationAtNanos = at(preparationVideoNanos),
            readyFrames = at(readyVideoNanos) until at(readyClearVideoNanos),
            grade = grade,
            gradeFrames = at(gradeOnVideoNanos) until at(gradeClearVideoNanos),
            releaseAtNanos = releaseAt,
            bannerClearAtNanos = at(bannerClearVideoNanos),
            projectileDepartureAtNanos = at(projectileDepartureVideoNanos),
            shieldAppearanceAtNanos = at(shieldAppearanceVideoNanos),
            contactAtNanos = at(contactVideoNanos),
            shieldFadeAtNanos = shieldFadeVideoNanos?.let(::at),
            shieldClearAtNanos = shieldClearAt,
            blockFrames = at(blockedVideoNanos) until at(blockedClearVideoNanos),
            handoffAtNanos = handoffAt,
            nextPromptAtNanos = at(nextPromptVideoNanos),
            camera = camera?.let { reviewed ->
                val playerFront = reviewed.playerFacing?.let { at(it.frontVideoNanos) until at(it.clearFrontVideoNanos) }
                reviewed.window("PLAYER", ::at).copy(reviewedPlayerFront = playerFront ?: LongRange.EMPTY)
            },
            qteBubbles = qteBubbles?.resolve(clock, at(preparationVideoNanos), releaseAt),
            orb = orb?.resolve(clock, releaseAt, shieldClearAt, handoffAt),
            shieldPlacement = ReplayReviewedShieldTrack.resolve(
                shieldPlacement, clock, at(shieldAppearanceVideoNanos), shieldClearAt,
            ),
            playerBodyOutOfFrame = playerBodyOutOfFrame?.interval(::at),
            opponentBodyOutOfFrame = opponentBodyOutOfFrame?.interval(::at),
            opponentHpOutOfFrame = opponentHpOutOfFrame?.interval(::at),
        )
    }

    private fun ReplayChargeCameraReview.fits(): Boolean {
        val stages = listOf(moveInVideoNanos, attackerFramedVideoNanos, panVideoNanos, recipientFramedVideoNanos,
            returnVideoNanos, wideVideoNanos)
        return stages.zipWithNext().all { (first, second) -> first < second } &&
            moveInVideoNanos in preparationVideoNanos..releaseVideoNanos && attackerFramedVideoNanos <= releaseVideoNanos &&
            panVideoNanos in releaseVideoNanos..shieldAppearanceVideoNanos && recipientFramedVideoNanos <= contactVideoNanos &&
            returnVideoNanos >= shieldClearVideoNanos && wideVideoNanos <= nextPromptVideoNanos &&
            (playerFacing?.let { it.frontVideoNanos in moveInVideoNanos until panVideoNanos &&
                it.clearFrontVideoNanos in panVideoNanos..recipientFramedVideoNanos } != false)
    }

    private data class NamedBanner(
        val article: ArchivedRealityArticle,
        val crop: ArchivedRealityArticle,
        val species: String,
        val move: String,
    )

    private fun ArchivedRealityArticle.exactBanner(row: (String) -> ArchivedRealityArticle?): NamedBanner? {
        val text = linkedRows(row).singleOrNull { it.sourceId == "ANNOUNCEMENT_WITNESS" && it.monotonicTimeNanos == monotonicTimeNanos }
            ?: return null
        val value = (text.payload as? ArchivedRawText)?.value?.trim() ?: return null
        val named = NAMED_RELEASE.matchEntire(value) ?: return null
        val crop = text.sameTimeCrop(row, ANNOUNCEMENT_CROP_SOURCES) ?: return null
        return NamedBanner(text, crop, named.groupValues[1].trim(), named.groupValues[2].trim().replace(WHITESPACE, " "))
    }

    private fun ArchivedRealityArticle.isExactBlocked(image: ArchivedCropCaptured): Boolean {
        val text = payload as? ArchivedRawText ?: return false
        val ocr = text.ocr ?: return false
        val word = ocr.words.singleOrNull() ?: return false
        val bounds = word.bounds ?: return false
        // A retained, in-bounds word corroborates the existing block. The crop
        // may follow shield clearance and is not evidence of visible panel pixels.
        return sourceId == "MATCH_OUTCOME_TEXT_WITNESS" && text.value.equals("BLOCKED!", ignoreCase = true) &&
            ocr.treatment in BLOCK_TREATMENTS && ocr.rawText == text.value && ocr.acceptedText == text.value &&
            word.text == text.value && word.decision == "RETAINED" &&
            bounds.left >= 0f && bounds.top >= 0f && bounds.right > bounds.left && bounds.bottom > bounds.top &&
            bounds.right <= image.cropRight - image.cropLeft && bounds.bottom <= image.cropBottom - image.cropTop
    }

    private fun ArchivedRealityArticle.sameTimeCrop(row: (String) -> ArchivedRealityArticle?, sources: Map<String, String>) =
        linkedRows(row).singleOrNull { it.monotonicTimeNanos == monotonicTimeNanos && it.nativeCrop(sources) != null }

    private fun ArchivedRealityArticle.linkedRows(row: (String) -> ArchivedRealityArticle?) =
        (predecessorIds + evidenceReferences.orEmpty()).distinct().mapNotNull(row).filter { it.matchId == matchId }

    private fun ArchivedRealityArticle.nativeCrop(sources: Map<String, String>) = (payload as? ArchivedCropCaptured)?.takeIf {
        sources[sourceId] == it.cropName && it.mediaType == "image/png" && it.overlayBounds == null &&
            it.byteCount in 1..640_000 && it.sha256.matches(SHA256) && it.artifactPath == "artifacts/crops/sha256/${it.sha256}.png" &&
            it.cropLeft in 0 until it.cropRight && it.cropRight <= it.sourceWidth &&
            it.cropTop in 0 until it.cropBottom && it.cropBottom <= it.sourceHeight
    }

    private fun sameSpecies(first: String, second: String): Boolean {
        val key = TeamRosterSpeciesAttributor.speciesKey(first)
        return key.isNotEmpty() && key == TeamRosterSpeciesAttributor.speciesKey(second)
    }

    private companion object {
        val NAMED_RELEASE = Regex("^(.+?)\\s+used\\s+([^.!]+)!$", RegexOption.IGNORE_CASE)
        val WHITESPACE = Regex("\\s+")
        val SHA256 = Regex("[a-f0-9]{64}")
        val ANNOUNCEMENT_CROP_SOURCES = mapOf("ANNOUNCEMENT_CROP_CAPTURE" to "AnnouncementCrop",
            "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE" to "AnnouncementCrop")
        val OUTCOME_CROP_SOURCES = mapOf("MATCH_OUTCOME_PROBE_CAPTURE" to "MatchOutcomeCrop")
        val GRADE_CROP_SOURCES = mapOf("QTE_PROGRESS_TEXT_CAPTURE" to "QteProgressTextCrop")
        val PROMPT_CROP_SOURCES = mapOf("OPPONENT_TERMINAL_VISUAL_CAPTURE" to "OpponentTerminalVisualCrop")
        val BLOCK_TREATMENTS = setOf("RAW", "WHITE_TEXT_210_PADDED")
        const val MAX_CHARGE_PREPARATION_NANOS = 12_000_000_000L
        const val MAX_CHARGE_RECOVERY_NANOS = 5_000_000_000L
        const val MAX_PROMPT_DELAY_NANOS = 2_000_000_000L
        const val MAX_BANNER_DELAY_NANOS = 1_500_000_000L
        const val MAX_BLOCK_AFTER_PROMPT_NANOS = 3_000_000_000L
    }
}

internal data class ReplayPlayerShieldedChargeVisual(
    val attacker: String,
    val defender: String,
    val move: String,
    val nextMove: String,
    val sourceAtNanos: Long,
    val blockSourceAtNanos: Long,
    val nextSourceAtNanos: Long,
    val nextBannerArticleId: String,
    val evidenceArticleIds: Set<String>,
    val preparationAtNanos: Long,
    val readyFrames: LongRange,
    val grade: String,
    val gradeFrames: LongRange,
    val releaseAtNanos: Long,
    val bannerClearAtNanos: Long,
    val projectileDepartureAtNanos: Long,
    val shieldAppearanceAtNanos: Long,
    val contactAtNanos: Long,
    val shieldFadeAtNanos: Long?,
    val shieldClearAtNanos: Long,
    val blockFrames: LongRange,
    val handoffAtNanos: Long,
    val nextPromptAtNanos: Long,
    val camera: ReplayChargeCameraWindow?,
    val qteBubbles: ReplayReviewedQte?,
    val orb: ReplayReviewedChargeOrbTrack?,
    val shieldPlacement: ReplayReviewedShieldTrack?,
    val playerBodyOutOfFrame: LongRange?,
    val opponentBodyOutOfFrame: LongRange?,
    val opponentHpOutOfFrame: LongRange?,
) {
    val activeFrames = preparationAtNanos until handoffAtNanos
    val strikeFrames = releaseAtNanos until shieldClearAtNanos
    val incomingHandoffFrames = handoffAtNanos until nextPromptAtNanos

    fun strikeProgressAt(cursor: Long) =
        ReplayChargePose.reviewedStrikeProgress(cursor, releaseAtNanos, projectileDepartureAtNanos, contactAtNanos)

    fun shieldAt(cursor: Long): ReplayProtectShield? {
        if (cursor !in shieldAppearanceAtNanos until shieldClearAtNanos) return null
        val fade = shieldFadeAtNanos ?: shieldClearAtNanos
        return ReplayProtectShield("OPPONENT", cursor - contactAtNanos,
            fadeNanos = (shieldClearAtNanos - fade).coerceAtLeast(1), fadeDelayNanos = fade - contactAtNanos,
            reviewedBounds = shieldPlacement?.at(cursor))
    }
}
