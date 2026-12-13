package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

/** The camera frames an existing attack. It does not supply new combat events. */
@ConsistentCopyVisibility
data class ReplayChargeCameraWindow internal constructor(
    val startedAtNanos: Long,
    val attackerFramedAtNanos: Long,
    val panAtNanos: Long,
    val recipientFramedAtNanos: Long,
    val returnAtNanos: Long,
    val clearAtNanos: Long,
    val attackingSide: String,
    val sourceReviewed: Boolean = false,
    private val reviewedPlayerFront: LongRange? = null,
    private val reviewedWindupZoom: LongRange? = null,
    private val directToRecipient: Boolean = false,
) {
    internal val playerFrontFrames: LongRange =
        reviewedPlayerFront ?: when {
            // A pan or crop alone cannot put the camera across the battlefield.
            !sourceReviewed -> LongRange.EMPTY
            attackingSide == "PLAYER" -> attackerFramedAtNanos until recipientFramedAtNanos
            else -> recipientFramedAtNanos until clearAtNanos
        }

    fun poseAt(cursor: Long): ReplayChargeCameraPose {
        if (cursor !in startedAtNanos until clearAtNanos) return WIDE
        val playerAttacks = attackingSide == "PLAYER"
        val attacker = framing(if (playerAttacks) PLAYER_CHARGE else OPPONENT_CHARGE)
        val windup = reviewedWindupZoom?.let { attacker.copy(scale = attacker.scale * 1.12f) } ?: attacker
        val recipient = framing(if (playerAttacks) OPPONENT_IMPACT else PLAYER_IMPACT)
        if (directToRecipient) return when {
            cursor < recipientFramedAtNanos -> WIDE.toward(recipient, cursor, startedAtNanos, recipientFramedAtNanos)
            cursor < returnAtNanos -> recipient
            else -> recipient.toward(WIDE, cursor, returnAtNanos, clearAtNanos)
        }
        return when {
            cursor < attackerFramedAtNanos -> WIDE.toward(attacker, cursor, startedAtNanos, attackerFramedAtNanos)
            cursor < panAtNanos -> reviewedWindupZoom?.let { attacker.toward(windup, cursor, it.first, it.last) } ?: attacker
            cursor < recipientFramedAtNanos -> windup.toward(recipient, cursor, panAtNanos, recipientFramedAtNanos)
            cursor < returnAtNanos -> recipient
            else -> recipient.toward(WIDE, cursor, returnAtNanos, clearAtNanos)
        }
    }

    /** A single over-the-shoulder composition for a reconstructed exchange.
     * Reviewed shots keep their separate viewport and evidence-driven timing.
     */
    internal fun shoulderAmountAt(cursor: Long): Float {
        if (sourceReviewed || cursor !in startedAtNanos until clearAtNanos) return 0f
        fun ease(from: Long, until: Long): Float {
            val t = ((cursor - from).toDouble() / (until - from).coerceAtLeast(1)).coerceIn(0.0, 1.0).toFloat()
            return t * t * (3f - 2f * t)
        }
        return when {
            cursor >= returnAtNanos -> 1f - ease(returnAtNanos, clearAtNanos)
            attackerFramedAtNanos == startedAtNanos -> 1f
            else -> ease(startedAtNanos, attackerFramedAtNanos)
        }
    }

    // Keep source-reviewed frames intact; reduce only the added magnification
    // above 1x for an automatically estimated shot.
    private fun framing(pose: ReplayChargeCameraPose) =
        if (sourceReviewed) pose else pose.copy(scale = 1f + (pose.scale - 1f) * .7f)

    internal companion object {
        private val WIDE = ReplayChargeCameraPose(1f, .5f, .5f)
        // Composition of the 2D stage, with extra space for the shield in front of the defender.
        private val PLAYER_CHARGE = ReplayChargeCameraPose(1.54f, .37f, .55f)
        private val OPPONENT_CHARGE = ReplayChargeCameraPose(1.48f, .62f, .50f)
        private val PLAYER_IMPACT = ReplayChargeCameraPose(1.48f, .39f, .54f)
        private val OPPONENT_IMPACT = ReplayChargeCameraPose(1.44f, .61f, .50f)

        fun estimated(side: String, preparation: Long, release: Long, contact: Long, clear: Long): ReplayChargeCameraWindow {
            val rest = minOf(preparation + SHOULDER_PAN_NANOS, maxOf(preparation, release - 1))
            return ReplayChargeCameraWindow(preparation, rest, release, contact,
                contact + (clear - contact) / 2, clear, side)
        }

        fun open(side: String, preparation: Long, clear: Long): ReplayChargeCameraWindow {
            val rest = minOf(preparation + SHOULDER_PAN_NANOS, preparation + (clear - preparation) / 2)
            val recover = maxOf(rest, clear - 220_000_000L)
            return ReplayChargeCameraWindow(preparation, rest, recover, recover, recover, clear, side)
        }

        private const val SHOULDER_PAN_NANOS = 380_000_000L
    }
}

data class ReplayChargeCameraPose(val scale: Float, val centerX: Float, val centerY: Float) {
    internal fun horizontalTranslation(width: Float) = translation(width, centerX)
    internal fun verticalTranslation(height: Float) = translation(height, centerY)

    private fun translation(extent: Float, center: Float): Float {
        val margin = extent * (scale - 1f) * .5f
        return ((.5f - center) * extent * scale).coerceIn(-margin, margin)
    }

    internal fun toward(other: ReplayChargeCameraPose, cursor: Long, from: Long, until: Long): ReplayChargeCameraPose {
        val t = ((cursor - from).toDouble() / (until - from)).coerceIn(0.0, 1.0).toFloat()
        val eased = t * t * (3f - 2f * t)
        return ReplayChargeCameraPose(scale + (other.scale - scale) * eased,
            centerX + (other.centerX - centerX) * eased, centerY + (other.centerY - centerY) * eased)
    }
}

/** First visible frame of each reviewed framing change in the original video clock. */
@Serializable
data class ReplayChargeCameraReview(
    val moveInVideoNanos: Long,
    val attackerFramedVideoNanos: Long,
    val panVideoNanos: Long,
    val recipientFramedVideoNanos: Long,
    val returnVideoNanos: Long,
    val wideVideoNanos: Long,
    val playerFacing: PlayerFacing? = null,
    val directToRecipient: Boolean = false,
) {
    /** First frame with the near Pokémon's face and first frame clear of that view. */
    @Serializable
    data class PlayerFacing(val frontVideoNanos: Long, val clearFrontVideoNanos: Long)

    internal fun checked(charge: ReplayChargedMoveVisualReview, videoTime: (Long) -> Boolean): Boolean {
        val cues = listOf(moveInVideoNanos, attackerFramedVideoNanos, panVideoNanos, recipientFramedVideoNanos,
            returnVideoNanos, wideVideoNanos)
        return cues.all(videoTime) && cues.zipWithNext().all { (first, second) -> first < second } &&
            moveInVideoNanos in (charge.preparation.beforeVideoNanos - 500_000_000L)..charge.preparation.visibleVideoNanos &&
            attackerFramedVideoNanos <= charge.release.visibleVideoNanos &&
            panVideoNanos in charge.release.visibleVideoNanos..charge.projectileDeparture.visibleVideoNanos &&
            recipientFramedVideoNanos <= charge.blocked.visibleVideoNanos &&
            returnVideoNanos >= charge.blocked.visibleVideoNanos && wideVideoNanos <= charge.controlsReturn.visibleVideoNanos
    }

    internal fun checkedReceiving(charge: ReplayReceivingChargeVisualReview): Boolean {
        val facing = playerFacing ?: return false
        return moveInVideoNanos in charge.shieldSelectedVideoNanos..charge.releaseVideoNanos &&
            attackerFramedVideoNanos in (charge.releaseVideoNanos + 1) until panVideoNanos &&
            panVideoNanos in (charge.shieldOffscreenVideoNanos + 1)..charge.projectileDepartureVideoNanos &&
            recipientFramedVideoNanos in charge.shieldReturnVideoNanos..charge.contactVideoNanos &&
            returnVideoNanos in charge.shieldClearVideoNanos until wideVideoNanos &&
            wideVideoNanos <= charge.controlsReturnVideoNanos &&
            facing.frontVideoNanos in charge.shieldReturnVideoNanos..charge.contactVideoNanos &&
            facing.clearFrontVideoNanos in returnVideoNanos..wideVideoNanos
    }

    internal fun window(side: String, at: (Long) -> Long): ReplayChargeCameraWindow {
        val facing = playerFacing?.takeIf {
            if (side == "PLAYER") it.frontVideoNanos in moveInVideoNanos..attackerFramedVideoNanos &&
                it.clearFrontVideoNanos in panVideoNanos..recipientFramedVideoNanos
            else it.frontVideoNanos in panVideoNanos..returnVideoNanos &&
                it.clearFrontVideoNanos in returnVideoNanos..wideVideoNanos
        }
        return ReplayChargeCameraWindow(
            at(moveInVideoNanos), at(attackerFramedVideoNanos), at(panVideoNanos), at(recipientFramedVideoNanos),
            at(returnVideoNanos), at(wideVideoNanos), side, sourceReviewed = true,
            reviewedPlayerFront = facing?.let { at(it.frontVideoNanos) until at(it.clearFrontVideoNanos) },
            directToRecipient = directToRecipient && side == "OPPONENT",
        )
    }
}

/** Presentation geometry in a centered viewport. Never feeds capture or combat state. */
internal data class ReplayShoulderStaging(
    val width: Float,
    val height: Float,
    val amount: Float,
) {
    fun playerX(neutral: Float) = blend(neutral, -width * .25f)
    fun opponentX(neutral: Float) = blend(neutral, width * .25f)
    fun opponentY(neutral: Float) = blend(neutral, 0f)
    fun playerSize(neutral: Float) = neutral * (1f + .42f * amount)

    fun playerCenterY(neutralY: Float, drawnSize: Float, alphaTop: Float, alphaBottom: Float): Float {
        val top = alphaTop.coerceIn(0f, .99f)
        val bottom = alphaBottom.coerceIn(top + .01f, 1f)
        val visible = minOf(drawnSize * (bottom - top) * .76f, height * .44f)
        // Keep the upper silhouette inside the CRT. If transparent padding
        // makes a center below the frame impossible, visible artwork wins.
        val croppedCenter = height * .5f + drawnSize * (.5f - top) - visible
        return blend(neutralY, croppedCenter)
    }

    fun playerGroundY(centerY: Float, size: Float, alphaBottom: Float) =
        centerY + size * (alphaBottom.coerceIn(0f, 1f) - .5f)

    fun playerActionY(neutralY: Float) = blend(neutralY, height * .34f)
    private fun blend(from: Float, to: Float) = from + (to - from) * amount
}


/** Screen-space projection of the existing court raster. Depth, not the sprite layer,
 * owns the plate and its markings. Both feet are fixed points in this mapping. */
internal data class ReplayCourtProjection(
    val nearX: Float, val nearY: Float, val farX: Float, val farY: Float,
    val stagedNearX: Float, val stagedNearY: Float, val stagedFarX: Float, val stagedFarY: Float,
    val amount: Float,
) {
    // Positions are normalized to the full CRT, independent of sprite padding and density.
    private val horizon = farY - .18f

    private fun parameters(y: Float): Triple<Float, Float, Float> {
        val depth = ((y - farY) / (nearY - farY).coerceAtLeast(.01f)).coerceIn(0f, 1f)
        val visibility = ((y - horizon) / (farY - horizon)).coerceIn(0f, 1f)
        val oldX = farX + (nearX - farX) * depth
        val newX = stagedFarX + (stagedNearX - stagedFarX) * depth
        val widthScale = 1f + visibility * maxOf(
            amount * (.12f + .30f * depth),
            (newX - oldX) / oldX.coerceAtLeast(.05f),
            (oldX - newX) / (1f - oldX).coerceAtLeast(.05f),
        )
        return Triple(oldX, oldX + (newX - oldX) * visibility, widthScale)
    }

    fun projectX(x: Float, y: Float): Float {
        val (oldX, newX, widthScale) = parameters(y)
        return newX + (x - oldX) * widthScale
    }

    fun projectY(y: Float): Float {
        val depth = ((y - farY) / (nearY - farY).coerceAtLeast(.01f)).coerceIn(0f, 1f)
        val visibility = ((y - horizon) / (farY - horizon)).coerceIn(0f, 1f)
        val farShift = stagedFarY - farY
        val nearShift = stagedNearY - nearY
        return y + (farShift + (nearShift - farShift) * depth) * visibility
    }
}
