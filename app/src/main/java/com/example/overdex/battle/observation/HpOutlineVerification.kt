package com.example.overdex.battle.observation

import com.example.overdex.model.AnchorRegion
import com.example.overdex.model.observation.CapturedVisualFrame
import kotlin.math.abs

/** All pixels in the verification margin must belong to the game. */
internal fun CapturedVisualFrame.clearForHpOutline(box: BattleCropBounds): Boolean {
    if (box.top < statusBarBottomPx || !canObserve(box)) return false
    val overlay = overlayRegion ?: return true
    val w = bitmap.width.toFloat()
    val h = bitmap.height.toFloat()
    return SpeciesCaptureVisibility.canRead(AnchorRegion(box.left / w, box.top / h,
        (box.right - box.left) / w, (box.bottom - box.top) / h), overlay)
}

/**
 * Source-frame check for an otherwise ambiguous assignment. The caller keeps the
 * original measurements. An outline can be complete even during an orange trail
 * when its HP amount is unavailable. No sample or bitmap escapes this pass.
 */
internal class HpOutlineVerification(
    private val width: Int,
    private val height: Int,
    private val territory: BattleCropBounds? = null,
    private val visible: (BattleCropBounds) -> Boolean = { true },
    private val read: (ActiveHpBarMeasurement) -> CompleteHpBarSample?,
) {
    constructor(frame: CapturedVisualFrame) : this(
        frame.bitmap.width, frame.bitmap.height, visible = frame::clearForHpOutline,
        read = { TrackedTerminalHpBarMeasurer.measureComplete(frame.bitmap, it) },
    )

    fun verifiedOutlines(shapes: List<ActiveHpBarMeasurement>,
        sameOutline: (ActiveHpBarMeasurement, ActiveHpBarMeasurement) -> Boolean): List<ActiveHpBarMeasurement> {
        // Bound failed follow-up reads on busy frames. Never truncate the list to force a pair.
        if (shapes.size > MAX_CHECKS) return emptyList()
        val pair = ArrayList<ActiveHpBarMeasurement>(2)
        val outlines = ArrayList<ActiveHpBarMeasurement>(2)
        for (bar in shapes) {
            val search = TrackedTerminalHpBarMeasurer.searchBounds(width, height, bar, territory)
                ?: return emptyList()
            // Hidden pixels cannot disqualify a competitor.
            if (!visible(search)) return emptyList()
            val outline = read(bar)?.bounds ?: continue
            // The follow-up reader can follow a moving bar. Here the image is identical.
            // Do not let an adjacent shape borrow the actual bar's rails or caps.
            if (abs(outline.left - bar.left) > 3 || abs(outline.right - bar.right) > 3 ||
                abs(outline.top - bar.top) > 4 || abs(outline.bottom - bar.bottom) > 4) continue
            // Two raw runs can disagree at a cap and resolve to the same complete bar.
            // Merge using only the remeasured edges. Preserve the strongest original fill.
            val shape = bar.copy(left = outline.left, top = outline.top, right = outline.right, bottom = outline.bottom)
            if (outlines.any { sameOutline(it, shape) }) continue
            if (pair.size == 2) return emptyList()
            outlines.add(shape)
            pair.add(bar)
        }
        // A contradictory opening pair may leave one independently visible
        // side. Surplus shapes still require two verified, owned bars.
        return if (shapes.size == 2 || pair.size == 2) pair else emptyList()
    }

    private companion object { const val MAX_CHECKS = 9 }
}
