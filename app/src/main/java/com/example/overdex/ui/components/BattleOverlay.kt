package com.example.overdex.ui.components

import com.example.overdex.data.BattleCalibration
import com.example.overdex.data.HudMoveAppearance
import com.example.overdex.data.ODXFiAppearancePreferences
import com.example.overdex.battle.BattleSpeciesDisplay
import com.example.overdex.battle.forecast.opponentEnergySpeciesKey

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.overdex.battle.observation.BattleHudLayout
import com.example.overdex.battle.observation.DroidballOverlayMode
import com.example.overdex.battle.observation.DroidballOverlayPresentation
import com.example.overdex.battle.observation.OpponentMovePossibilities
import com.example.overdex.battle.observation.ObservedOpponentSpecies
import com.example.overdex.data.LocalSpriteProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.overdex.battle.observation.OverlayMovePossibility
import com.example.overdex.battle.observation.DroidballService
import com.example.overdex.presentation.DroidballJourney
import com.example.overdex.presentation.DroidballJourneyPhase
import com.example.overdex.presentation.rememberDroidballPose
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Geometry shared by the floating window and its Compose content. */
internal object BattleHudOverlayGeometry {
    private const val REFERENCE_WIDTH = 1080f
    private const val OPPONENT_BADGE_WIDTH = 415f
    private const val DOCK_LIFT_PX = 5

    // The vector's equatorial band begins at 10.5/24 of its 48dp field body.
    // Splitting here keeps the band and center button entirely on the lower jaw.
    const val DROIDBALL_TOP_HALF_DP = 21f
    const val DROIDBALL_BOTTOM_BODY_DP = 27f
    const val DROIDBALL_BUTTON_UNDERBITE_DP = 3f
    const val DROIDBALL_BOTTOM_HALF_DP = DROIDBALL_BOTTOM_BODY_DP + DROIDBALL_BUTTON_UNDERBITE_DP

    /**
     * The editor may move the HUD above its default badge seam. Only the actual
     * screen edge is a hard stop; the badge anchor is a starting position, not
     * a movement restriction.
     */
    fun minimumEditableWindowTopPx(windowScreenOffsetY: Int): Int =
        (-windowScreenOffsetY).coerceAtLeast(0)

    fun panelWidthPx(displayWidth: Int): Int =
        (displayWidth * OPPONENT_BADGE_WIDTH / REFERENCE_WIDTH).roundToInt()

    data class PanelBox(val left: Int, val top: Int, val width: Int, val height: Int,
                        val badgeJointPx: Int = 0, val dockLiftPx: Int = 0)

    /** Position-only pixel trim, applied after anchoring so it cannot change the saved geometry. */
    fun fieldWindowBox(box: PanelBox, screenOffsetY: Int): PanelBox {
        val topLimit = minOf(box.top, screenOffsetY.coerceAtLeast(0))
        return box.copy(left = (box.left - 1).coerceAtLeast(0),
            top = (box.top - 1 - box.dockLiftPx).coerceAtLeast(topLimit))
    }

    private fun protectedRegions(calibration: BattleCalibration, docked: Boolean = false) = with(calibration) {
        listOf(playerTeamInfoRegion, playerPokeBallsRegion, playerShieldsRegion,
            if (docked) opponentSpeciesNameRegion else opponentTeamInfoRegion,
            opponentPokeBallsRegion, opponentShieldsRegion,
            announcementRegion, qteProgressTextRegion)
    }

    internal fun upperRosterBox(displayWidth: Int, displayHeight: Int, dock: PanelBox,
                                calibration: BattleCalibration, density: Float,
                                statusBottom: Int, measuredBadge: com.example.overdex.model.AnchorRegion? = null): PanelBox? =
        BattleHudUpperRosterGeometry.resolve(displayWidth, displayHeight, dock, calibration, density, statusBottom, measuredBadge)

    fun defaultPanelBox(displayWidth: Int, displayHeight: Int, height: Int,
                        calibration: BattleCalibration, density: Float): PanelBox {
        val badge = calibration.opponentTeamInfoRegion
        val left = (badge.x * displayWidth).roundToInt()
        val right = ((badge.x + badge.width) * displayWidth).roundToInt()
        val badgeSeam = ((badge.y + badge.height) * displayHeight).roundToInt()
        // Independently measured count crops can protrude a few pixels past the
        // badge. Preserve the joint at the nearest safe seam rather than reject
        // the entire dock and relocate the HUD. Large differences still fall back.
        val edgeTolerance = (5f * displayWidth / REFERENCE_WIDTH).roundToInt().coerceAtLeast(1)
        val countSeam = listOf(calibration.opponentPokeBallsRegion, calibration.opponentShieldsRegion)
            .filter { row ->
                row.x * displayWidth < right && (row.x + row.width) * displayWidth > left &&
                    row.y * displayHeight < badgeSeam &&
                    (row.y + row.height) * displayHeight > badgeSeam + 1
            }.map { row -> kotlin.math.ceil((row.y + row.height) * displayHeight).toInt() }
            .filter { it > badgeSeam && it <= badgeSeam + edgeTolerance }
            .maxOrNull()?.plus(1) ?: badgeSeam
        val top = maxOf(badgeSeam, countSeam) + 1
        val clearance = protectedRegions(calibration).filter { region ->
            (region.x + region.width) * displayWidth > left && region.x * displayWidth < right &&
                (region.y + region.height) * displayHeight > top
        }.minOfOrNull { region -> kotlin.math.floor(region.y * displayHeight).toInt() - top - 1 }
            ?: (displayHeight - top)
        if (left >= 0 && right in (left + 1)..displayWidth && clearance >= (40f * displayHeight / 2400f).roundToInt()) {
            val width = right - left
            val seam = top - 1
            val joint = (BattleHudBadgeStyle.cornerPx(width.toFloat()) +
                BattleHudBadgeStyle.centerDipPx(width.toFloat())).roundToInt()
            if (seam >= joint) return PanelBox(left, seam - joint, width, minOf(height, clearance) + joint + 1, joint)
            return PanelBox(left, top, width, minOf(height, clearance))
        }
        // A customized text or counter crop may leave no usable dock.
        return panelBox(displayWidth, displayHeight, left, top, right - left, height, calibration, density)
    }

    /**
     * Automatic live placement is a measured native dock. The transparent
     * panel has its full requested body height, regardless of HP travel.
     * Do not fall back into a different field band.
     */
    internal fun measuredDefaultDockBox(
        displayWidth: Int, displayHeight: Int, height: Int,
        badge: com.example.overdex.model.AnchorRegion,
        badgeResources: List<com.example.overdex.model.AnchorRegion>,
    ): PanelBox? {
        if (badgeResources.size != 2 || height <= 0 || displayWidth <= 0 || displayHeight <= 0) return null
        // Dock the transparent roster exactly below the verified badge. Let
        // the requested height stand even when HP travels behind the text.
        // Keep the native resource rows clear and stay inside the display.
        val left = kotlin.math.ceil(badge.x * displayWidth).toInt() + 2
        val right = kotlin.math.floor((badge.x + badge.width) * displayWidth).toInt() - 1
        val seam = kotlin.math.ceil((badge.y + badge.height) * displayHeight).toInt()
        if (left < 0 || right > displayWidth || right <= left || seam !in 1 until displayHeight) return null
        val width = right - left
        val joint = (BattleHudBadgeStyle.cornerPx(width.toFloat()) +
            BattleHudBadgeStyle.centerDipPx(width.toFloat())).roundToInt()
        val edgeClearance = kotlin.math.ceil(displayWidth / 336f).toInt() + 2
        val rowBottom = badgeResources.maxOf { kotlin.math.ceil((it.y + it.height) * displayHeight).toInt() }
        val top = maxOf(seam + edgeClearance + 1 - joint, rowBottom + edgeClearance)
        val bodyTop = top - 1 + joint
        if (joint <= 0 || top < 1 || bodyTop >= displayHeight) return null
        return PanelBox(left, top, width, minOf(height + joint, displayHeight - top), joint)
    }

    /** Use an equally wide clear band if the current dock would shrink the move list. */
    fun defaultFullListBox(displayWidth: Int, displayHeight: Int, height: Int,
                           calibration: BattleCalibration, density: Float): PanelBox {
        val dock = defaultPanelBox(displayWidth, displayHeight, height, calibration, density)
        return clearBandForFullList(displayWidth, displayHeight, height, calibration, density,
            dock, dock.left, dock.top, dock.width)
    }

    /**
     * An explicitly placed HUD may be shorter, but restoring it should not move it
     * to a distant band just to preserve the requested height. Leave at least a
     * roster-sized panel, and retain the clearance for the final one-pixel trim.
     */
    internal fun explicitHudBox(displayWidth: Int, displayHeight: Int, left: Int, top: Int, width: Int, height: Int,
                                calibration: BattleCalibration, density: Float): PanelBox? {
        val w = width.coerceIn(1, displayWidth)
        val x = left.coerceIn(0, displayWidth - w)
        if (top !in 0 until displayHeight) return null
        var bottom = displayHeight
        for (region in protectedRegions(calibration)) {
            if (x + w <= kotlin.math.floor(region.x * displayWidth) ||
                (x - 1).coerceAtLeast(0) >= kotlin.math.ceil((region.x + region.width) * displayWidth)) continue
            val first = kotlin.math.floor(region.y * displayHeight).toInt()
            val end = kotlin.math.ceil((region.y + region.height) * displayHeight).toInt()
            if (top >= end + 1) continue
            if (top >= first) return null
            bottom = minOf(bottom, first - 1)
        }
        val visibleHeight = minOf(height, bottom - top)
        return if (visibleHeight >= minOf(height, (45 * density).roundToInt()))
            PanelBox(x, top, w, visibleHeight) else null
    }

    /** Same policy during a drag, on release, and when rebuilding the overlay. */
    fun livePanelBox(displayWidth: Int, displayHeight: Int, anchor: PanelBox?,
                     calibration: BattleCalibration, density: Float): PanelBox {
        val height = anchor?.height ?: (calibration.battleHudRegion.height * displayHeight).roundToInt()
        val manual = anchor?.let {
            explicitHudBox(displayWidth, displayHeight, it.left, it.top, it.width, height, calibration, density)
        }
        // An old anchor may now be inside an announcement or native badge. Try
        // the compact badge dock before falling back to a distant clear band.
        val box = manual ?: run {
            val dock = defaultPanelBox(displayWidth, displayHeight, height, calibration, density)
            if (dock.height - dock.badgeJointPx >= (45 * density).roundToInt()) dock
            else if (anchor != null) savedFullListBox(displayWidth, displayHeight, anchor.left,
                anchor.top, anchor.width, height, calibration, density)
            else readableRightPanelBox(displayWidth, displayHeight, dock, calibration, density)
        }

        // Cap extension from outside a search territory. Stock HP search areas
        // can cover nearly the entire field, so an intentional anchor within
        // one isn't evidence that an actual bar is under the roster.
        val rosterTop = box.top + box.badgeJointPx
        val maxBottom = with(calibration) {
            listOf(trainerHpRegion, opponentHpRegion, chargedImpactHpRegion)
        }.filter {
            (it.x + it.width) * displayWidth > box.left - 1 && it.x * displayWidth < box.left + box.width &&
                it.y * displayHeight > rosterTop
        }.minOfOrNull { kotlin.math.floor(it.y * displayHeight).toInt() - 1 } ?: displayHeight
        val roster = minOf(box.height, box.badgeJointPx + (45 * density).roundToInt())
        // The compact dock can use the empty strip below the native counts.
        // Keep the original anchor for drag/save and reserve the existing 1 px trim.
        val lift = if (box.badgeJointPx > 0) {
            val firstClearRow = protectedRegions(calibration, docked = true).filter {
                (it.x + it.width) * displayWidth > box.left - 1 && it.x * displayWidth < box.left + box.width &&
                    it.y * displayHeight < rosterTop
            }.maxOfOrNull { kotlin.math.ceil((it.y + it.height) * displayHeight).toInt() } ?: 0
            (rosterTop - 1 - firstClearRow).coerceIn(0, DOCK_LIFT_PX)
        } else 0
        return box.copy(height = (maxBottom - box.top).coerceIn(roster, box.height), dockLiftPx = lift)
    }

    fun savedFullListBox(displayWidth: Int, displayHeight: Int, left: Int, top: Int, width: Int, height: Int,
                         calibration: BattleCalibration, density: Float): PanelBox {
        val preferred = panelBox(displayWidth, displayHeight, left, top, width, height, calibration, density)
        val badge = calibration.opponentTeamInfoRegion
        val badgeLeft = (badge.x * displayWidth).roundToInt()
        val badgeWidth = ((badge.x + badge.width) * displayWidth).roundToInt() - badgeLeft
        val badgeBottom = ((badge.y + badge.height) * displayHeight).roundToInt()
        val jointReach = BattleHudBadgeStyle.cornerPx(badgeWidth.toFloat()).roundToInt()
        // A saved position only becomes a dock when it already matches the badge.
        // Intentional custom placements elsewhere keep their own coordinates.
        val dock = if (badgeWidth > 0 && kotlin.math.abs(left - badgeLeft) <= jointReach &&
            kotlin.math.abs(left + width - badgeLeft - badgeWidth) <= jointReach &&
            top in (badge.y * displayHeight).roundToInt()..badgeBottom + 2) {
            defaultPanelBox(displayWidth, displayHeight, height, calibration, density)
                .takeIf { it.badgeJointPx > 0 } ?: preferred
        } else return explicitHudBox(displayWidth, displayHeight, left, top, width, height,
            calibration, density) ?: clearBandForFullList(displayWidth, displayHeight, height, calibration,
            density, preferred, left, top, width)
        return clearBandForFullList(displayWidth, displayHeight, height, calibration, density, dock, left, top, width)
    }

    private fun clearBandForFullList(displayWidth: Int, displayHeight: Int, height: Int,
                                     calibration: BattleCalibration, density: Float, dock: PanelBox,
                                     left: Int, top: Int, width: Int): PanelBox {
        // Budget for the roster, resource row, and four to five two-column move rows.
        // Do this at window placement, not when observations arrive: capture exclusions
        // must stay fixed through charge phases and count updates.
        val readableHeight = (78 * density).roundToInt().coerceAtMost(height)
        if (dock.height - dock.badgeJointPx >= readableHeight) return dock
        val clear = panelBox(displayWidth, displayHeight, left, top, width, height,
            calibration, density, preferFullHeight = true)
        return if (clear.height >= readableHeight && clear.height > dock.height) clear else dock
    }

    /**
     * Keep a roomy dock when there is one; otherwise reserve a right-hand lane
     * for the complete list. A fallback is presentation-only, never a saved drag.
     */
    fun readableRightPanelBox(displayWidth: Int, displayHeight: Int, preferred: PanelBox,
                              calibration: BattleCalibration, density: Float): PanelBox {
        // Tall enough for the roster, a full-size list, and a wrapped switch hint.
        val wanted = (304 * density).roundToInt()
        if (preferred.left >= displayWidth / 2 && preferred.height - preferred.badgeJointPx >= wanted) {
            return preferred
        }
        val end = ((calibration.opponentTeamInfoRegion.x + calibration.opponentTeamInfoRegion.width) *
            displayWidth).roundToInt().coerceIn(displayWidth / 2 + 1, displayWidth)
        val middle = displayWidth / 2 + 1 // allow the final one-pixel left trim
        val wide = (184 * density).roundToInt().coerceIn(1, end - middle + 1)
        val bench = calibration.trainerInactivePokemonRegion
        val beforeBench = kotlin.math.floor(bench.x * displayWidth).toInt() - 1
        val additional = with(calibration) {
            listOf(trainerInactivePokemonRegion, trainerChargeMoveControlsRegion,
                forcedReplacementMessageRegion, decisionTimerRegion)
        }
        val choices = listOf(end, beforeBench, displayWidth).distinct().filter { it > middle }.mapNotNull { right ->
            val left = (right - wide).coerceAtLeast(middle)
            val width = right - left
            // A rail needs enough width for labels plus icons.
            if (width < (96 * density).roundToInt()) return@mapNotNull null
            panelBox(displayWidth, displayHeight, left, preferred.top, width, wanted,
                calibration, density, preferFullHeight = true, additionalProtected = additional)
        }
        return choices.maxWithOrNull(compareBy<PanelBox> { it.height - it.badgeJointPx }
            .thenBy { it.width }.thenBy { it.left })
            ?.takeIf { it.height >= (82 * density).roundToInt() } ?: preferred
    }

    /** Fit the entire calibrated box in a clear band, independently of which rows are showing. */
    fun panelBox(displayWidth: Int, displayHeight: Int, left: Int, top: Int, width: Int, height: Int,
                 calibration: BattleCalibration, density: Float, preferFullHeight: Boolean = false,
                 additionalProtected: List<com.example.overdex.model.AnchorRegion> = emptyList()): PanelBox {
        // Team badges and their resource crops can be calibrated separately. Protect
        // both sides so a saved window or a manual drag cannot cover the native counts.
        val protected = protectedRegions(calibration) + additionalProtected
        val w = width.coerceIn(1, displayWidth)
        val x = left.coerceIn(0, displayWidth - w)
        // A box placed at the opponent seam can interlock with its lower corners.
        // Align both edges before allowing the decorative tips to enter the badge crop.
        val badge = calibration.opponentTeamInfoRegion
        val badgeLeft = (badge.x * displayWidth).roundToInt()
        val badgeRight = ((badge.x + badge.width) * displayWidth).roundToInt().coerceAtMost(displayWidth)
        val badgeWidth = badgeRight - badgeLeft
        val radius = BattleHudBadgeStyle.cornerPx(badgeWidth.toFloat())
        val seam = kotlin.math.ceil((badge.y + badge.height) * displayHeight).toInt() + 1
        val lift = (35f * badgeWidth / 415f).roundToInt()
        if (badgeWidth > 0 && kotlin.math.abs(x - badgeLeft) <= radius &&
            kotlin.math.abs(x + w - badgeRight) <= radius && top in seam - lift * 2..seam + 2) {
            var dockTop = seam - lift
            for (row in listOf(calibration.opponentPokeBallsRegion, calibration.opponentShieldsRegion)) {
                val l = row.x * displayWidth
                val r = (row.x + row.width) * displayWidth
                if (r <= badgeLeft || l >= badgeRight || row.y * displayHeight >= seam) continue
                val inset = minOf(l - badgeLeft, badgeRight - r).coerceIn(0f, radius)
                val curveDepth = kotlin.math.sqrt(inset * (2f * radius - inset))
                val rowBottom = (row.y + row.height) * displayHeight
                dockTop = maxOf(dockTop, kotlin.math.ceil(rowBottom - curveDepth).toInt() + 1)
            }
            var limit = displayHeight
            for (region in protected) {
                if (region == badge || (region == calibration.opponentPokeBallsRegion ||
                    region == calibration.opponentShieldsRegion) && region.y * displayHeight < seam) continue
                if ((region.x + region.width) * displayWidth <= badgeLeft || region.x * displayWidth >= badgeRight ||
                    (region.y + region.height) * displayHeight <= dockTop) continue
                limit = minOf(limit, kotlin.math.floor(region.y * displayHeight).toInt() - 1)
            }
            val header = radius + BattleHudBadgeStyle.centerDipPx(badgeWidth.toFloat()) + 37f * density
            if (dockTop in 0 until seam && limit - dockTop >= (if (preferFullHeight) height else minOf(height, kotlin.math.ceil(header).toInt())))
                return PanelBox(badgeLeft, dockTop, badgeWidth, minOf(height, limit - dockTop))
        }
        var clear = listOf(0 until displayHeight)
        for (region in protected) {
            if (x + w <= kotlin.math.floor(region.x * displayWidth) ||
                (x - 1).coerceAtLeast(0) >= kotlin.math.ceil((region.x + region.width) * displayWidth)) continue
            val above = kotlin.math.floor(region.y * displayHeight).toInt() - 2
            val below = kotlin.math.ceil((region.y + region.height) * displayHeight).toInt() + 1
            clear = clear.flatMap { band ->
                listOf(band.first..minOf(band.last, above), maxOf(band.first, below)..band.last)
            }.filterNot { it.isEmpty() }
        }
        // At the badge seam, prefer the protected band immediately below the badge.
        val (topPadding, bottomPadding) = BattleHudBadgeStyle.rosterPadding(w.toFloat(), density)
        val headerHeight = topPadding.roundToInt() + (36 * density).roundToInt() + bottomPadding.roundToInt()
        for (badge in listOf(calibration.playerTeamInfoRegion, calibration.opponentTeamInfoRegion)) {
            if (x + w <= badge.x * displayWidth || x >= (badge.x + badge.width) * displayWidth) continue
            val badgeBottom = kotlin.math.ceil((badge.y + badge.height) * displayHeight).toInt()
            val band = clear.firstOrNull { it.first == badgeBottom + 1 } ?: continue
            if (top >= badge.y * displayHeight && top <= band.last &&
                band.last - band.first + 1 >= (if (preferFullHeight) height else minOf(height, headerHeight))) {
                val h = height.coerceIn(1, band.last - band.first + 1)
                return PanelBox(x, top.coerceIn(band.first, band.last - h + 1), w, h)
            }
        }
        return clear.map { band ->
            val h = height.coerceIn(1, band.last - band.first + 1)
            PanelBox(x, top.coerceIn(band.first, band.last - h + 1), w, h)
        }.minWithOrNull(compareBy<PanelBox> { height - it.height }.thenBy { kotlin.math.abs(it.top - top) })
            ?: PanelBox(x, 0, w, 0)
    }

    fun jointDepthPx(displayWidth: Int): Int =
        BattleHudBadgeStyle.cornerPx(panelWidthPx(displayWidth).toFloat()).roundToInt()

    /** Existing saved Y is the flat seam; only the new corner tips extend above it. */
    fun windowTopForSavedSeam(savedSeamY: Int, displayWidth: Int): Int = savedSeamY - jointDepthPx(displayWidth)
    fun savedSeamForWindowTop(windowTopY: Int, displayWidth: Int): Int = windowTopY + jointDepthPx(displayWidth)
}

internal fun battleOverlayPanelAvailable(mode: DroidballOverlayMode, setupHidden: Boolean): Boolean =
    mode == DroidballOverlayMode.RESULT || mode == DroidballOverlayMode.BATTLE_HUD ||
        mode == DroidballOverlayMode.BATTLE_LIVE || !setupHidden

/** Travel changes a small native window's location, never its touch footprint. */
internal object DroidballFieldGeometry {
    private const val REFERENCE_WIDTH_PX = 1080f
    // User-measured Pokeball Plus backing circle: X=935..1040 on a 1080px display.
    private const val REFERENCE_BODY_DIAMETER_PX = 105f
    private const val REFERENCE_EDGE_INSET_PX = 40f

    fun bodyCanvasWidthPx(displayWidth: Int): Int =
        (displayWidth * REFERENCE_BODY_DIAMETER_PX / REFERENCE_WIDTH_PX /
            DROIDBALL_OUTER_BODY_DIAMETER_FRACTION).roundToInt().coerceAtLeast(1)

    // Preserve the former 16dp margin around a 48dp canvas at every body size.
    fun travelPaddingPx(bodyCanvasWidth: Int): Int = (bodyCanvasWidth / 3f).roundToInt().coerceAtLeast(1)

    /** Anchor the visible circle, rather than the transparent canvas boundary. */
    fun dockedWindowLeftPx(displayWidth: Int, bodyCanvasWidth: Int, rightDock: Boolean = true): Int {
        val edgeInset = displayWidth * REFERENCE_EDGE_INSET_PX / REFERENCE_WIDTH_PX
        val outerRadius = bodyCanvasWidth * DROIDBALL_OUTER_BODY_DIAMETER_FRACTION / 2f
        val bodyCenter = if (rightDock) displayWidth - edgeInset - outerRadius else edgeInset + outerRadius
        return (bodyCenter - bodyCanvasWidth / 2f).roundToInt()
    }

    fun windowLeftPx(displayWidth: Int, bodyCanvasWidth: Int, offsetBodyDiameters: Float, travelPadding: Int = 0): Int =
        (dockedWindowLeftPx(displayWidth, bodyCanvasWidth) - travelPadding +
            bodyCanvasWidth * DROIDBALL_BODY_DIAMETER_FRACTION * offsetBodyDiameters).roundToInt()
}

/**
 * Droidball's field body. Before battle it is a movable control; opening it
 * exposes the instrument panel. One renderer owns the body throughout travel;
 * the anchored battle panel keeps its existing badge layout.
 */
@Composable
fun BattleOverlay(
    bodyCanvasWidthPx: Int = DroidballFieldGeometry.bodyCanvasWidthPx(1080),
    panelWidthPx: Int = 415,
    fieldMenuWidthPx: Int = 930,
    fieldMenuHeightPx: Int = 484,
    initialLayout: BattleHudLayout = BattleHudLayout(),
    maxBattlePanelHeightPx: Int? = null,
    overlapsNativeBadge: Boolean = true,
    badgeJointPx: Int = 0,
    rosterAboveBadge: Boolean = false,
    onDrag: (Float, Float) -> Unit = { _, _ -> },
    onDragFinished: () -> Unit = {},
    onHalfPositionsChanged: (Float, Float, Float, Float) -> Unit = { _, _, _, _ -> },
    onLayoutStateChanged: (anchoredToBattleHud: Boolean, panelVisible: Boolean) -> Unit = { _, _ -> },
    onJourneyOffsetChanged: (bodyWidths: Float) -> Unit = {},
    recentRecordText: String? = null,
    battleDockAvailable: Boolean = true,
    chargeStemActive: Boolean = false,
) {
    val requestedMode by DroidballOverlayPresentation.mode.collectAsState()
    val expanded by DroidballOverlayPresentation.expanded.collectAsState()
    val opponentSpecies by DroidballOverlayPresentation.opponentSpecies.collectAsState()
    val opponentMoves by DroidballOverlayPresentation.activeOpponentMovePossibilities.collectAsState()
    val inferredPlayerTeam by DroidballOverlayPresentation.inferredPlayerTeam.collectAsState()
    val playerTeamConfirmed by DroidballOverlayPresentation.playerTeamConfirmed.collectAsState()
    val configuredPlayerTeam by DroidballOverlayPresentation.configuredPlayerTeam.collectAsState()
    val panelAllowed by DroidballOverlayPresentation.panelAllowed.collectAsState()
    val journey by DroidballJourney.state.collectAsState()
    val pose = rememberDroidballPose(journey)
    val traveling = journey.phase == DroidballJourneyPhase.ARRIVING || journey.phase == DroidballJourneyPhase.RETURNING
    val badgeSeen by DroidballOverlayPresentation.battleBadgeSeen.collectAsState()
    val mode = com.example.overdex.battle.observation.battleOverlayDisplayMode(requestedMode, badgeSeen)
    // Team Select and an explicit tap make information immediately available;
    // neither waits for a decorative entrance to finish.
    LaunchedEffect(journey.generation, panelAllowed) {
        if (journey.phase == DroidballJourneyPhase.ARRIVING && panelAllowed) {
            DroidballJourney.arrivalFinished(journey.generation)
        }
    }
    SideEffect { if (traveling) onJourneyOffsetChanged(pose.xBodies) }

    val battleMode = mode == DroidballOverlayMode.BATTLE_HUD || mode == DroidballOverlayMode.BATTLE_LIVE
    val setupHidden by DroidballOverlayPresentation.setupHidden.collectAsState()
    val showPanel = battleOverlayPanelAvailable(mode, setupHidden)
    val panelIsVisible = panelAllowed && !traveling && expanded && showPanel &&
        (!battleMode || battleDockAvailable)
    val anchoredToBattleHud = battleMode && panelIsVisible
    val mayMove = !traveling && !panelIsVisible && mode != DroidballOverlayMode.RESULT
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragFinished by rememberUpdatedState(onDragFinished)
    val overlayView = LocalView.current
    val bodyCanvasSize = with(LocalDensity.current) { bodyCanvasWidthPx.toDp() }
    val travelPaddingSize = with(LocalDensity.current) { DroidballFieldGeometry.travelPaddingPx(bodyCanvasWidthPx).toDp() }
    LaunchedEffect(anchoredToBattleHud, panelIsVisible, mode) {
        onLayoutStateChanged(anchoredToBattleHud, panelIsVisible)
    }
    val interactionModifier = if (anchoredToBattleHud && badgeSeen) {
        // The whole panel is the handle. Require a deliberate hold so a battle
        // tap or short swipe cannot shift it, and keep the gesture alive while
        // species, moves and energy update underneath the user's finger.
        Modifier.pointerInput(anchoredToBattleHud, badgeSeen) {
            val location = IntArray(2)
            fun screenPosition(position: Offset): Offset {
                overlayView.getLocationOnScreen(location)
                return position + Offset(location[0].toFloat(), location[1].toFloat())
            }
            var lastScreenPosition = Offset.Zero
            detectDragGesturesAfterLongPress(
                onDragStart = { lastScreenPosition = screenPosition(it) },
                onDragEnd = { currentOnDragFinished() },
                onDragCancel = { currentOnDragFinished() },
                onDrag = { change, _ ->
                    change.consume()
                    // Moving the WindowManager window changes local pointer
                    // coordinates. Screen deltas avoid subtracting that move
                    // again and making the HUD follow at half finger speed.
                    val position = screenPosition(change.position)
                    val amount = position - lastScreenPosition
                    lastScreenPosition = position
                    currentOnDrag(amount.x, amount.y)
                },
            )
        }
    } else if (mayMove) {
        Modifier.pointerInput(anchoredToBattleHud) {
            detectDragGestures(
                onDragEnd = { currentOnDragFinished() },
                onDrag = { change, amount ->
                    change.consume()
                    currentOnDrag(amount.x, amount.y)
                }
            )
        }
    } else Modifier
    val fieldBody: @Composable () -> Unit = {
        DroidballBody(
            modifier = Modifier.size(bodyCanvasSize).clickable {
                when (journey.phase) {
                    DroidballJourneyPhase.ARRIVING -> {
                        DroidballJourney.arrivalFinished(journey.generation)
                        DroidballOverlayPresentation.showBattleHud(userRequested = true)
                    }
                    DroidballJourneyPhase.RETURNING -> DroidballJourney.fieldExitFinished(journey.generation)
                    else -> DroidballOverlayPresentation.toggleExpanded()
                }
            },
            pose = pose.copy(xBodies = 0f),
            contentDescription = "Droidball. Tap to open assistance.",
        )
    }
    Column(
        modifier = interactionModifier
            .alpha(if (anchoredToBattleHud && !badgeSeen) 0f else 1f),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (showPanel && !anchoredToBattleHud && journey.fieldOwnsBody && !panelIsVisible) {
            // The rotating antennae and short scan beam extend beyond the
            // body canvas. Only travel gets this small safety margin.
            Box(
                modifier = Modifier.size(bodyCanvasSize +
                    if (traveling) travelPaddingSize * 2 else 0.dp),
                contentAlignment = Alignment.Center,
            ) {
                // Move the compact window, never an empty travel path.
                fieldBody()
            }
        }
        if (panelIsVisible) {
            OverlayPanel(
                mode,
                opponentSpecies,
                opponentMoves,
                inferredPlayerTeam,
                playerTeamConfirmed,
                configuredPlayerTeam,
                panelWidthPx,
                maxBattlePanelHeightPx,
                overlapsNativeBadge,
                badgeJointPx,
                rosterAboveBadge,
                chargeStemActive,
                fieldMenuWidthPx,
                fieldMenuHeightPx,
                fieldBody.takeIf { journey.fieldOwnsBody },
                recentRecordText,
            )
        }
    }
}

@Composable
private fun OverlayPanel(
    mode: DroidballOverlayMode,
    opponentSpecies: List<ObservedOpponentSpecies>,
    opponentMoves: OpponentMovePossibilities?,
    inferredPlayerTeam: List<String?>,
    playerTeamConfirmed: Boolean,
    configuredPlayerTeam: List<String>,
    panelWidthPx: Int,
    maxBattlePanelHeightPx: Int?,
    overlapsNativeBadge: Boolean,
    badgeJointPx: Int,
    rosterAboveBadge: Boolean,
    chargeStemActive: Boolean,
    fieldMenuWidthPx: Int,
    fieldMenuHeightPx: Int,
    fieldBody: (@Composable () -> Unit)?,
    recentRecordText: String?,
) {
    val teamEditingAllowed by DroidballOverlayPresentation.teamEditingAllowed.collectAsState()
    val chargeTextProtected by DroidballOverlayPresentation.chargeTextProtected.collectAsState()
    val handBoxRequested by DroidballService.opponentHandBoxRequested.collectAsState()
    val isBattleHud = mode == DroidballOverlayMode.BATTLE_HUD || mode == DroidballOverlayMode.BATTLE_LIVE
    val trainerFaints by DroidballOverlayPresentation.trainerReportedFaints.collectAsState()
    if (!isBattleHud) {
        FieldBattleMenu(mode, inferredPlayerTeam, playerTeamConfirmed, configuredPlayerTeam,
            teamEditingAllowed, fieldMenuWidthPx, fieldMenuHeightPx,
            fieldBody, recentRecordText)
        return
    }
    // Match the calibrated opponent badge exactly at every display width.
    val teamInfoWidth = with(LocalDensity.current) { panelWidthPx.toDp() }
    val density = LocalDensity.current
    val (naturalTop, rosterBottom) = BattleHudBadgeStyle.rosterPadding(panelWidthPx.toFloat(), density.density)
    val available = with(density) { maxBattlePanelHeightPx?.toDp() }
    val attachedBelowBadge = available != null && !overlapsNativeBadge
    val topPadding = if (attachedBelowBadge) badgeJointPx.toFloat() else naturalTop
    val dockBody = available?.minus(with(density) { topPadding.toDp() })
    val tightDock = dockBody != null && dockBody < 72.dp
    val rosterTop = if (tightDock && !attachedBelowBadge) 0f else topPadding
    val rosterHeight = hudRosterHeightDp(dockBody?.value).dp
    Column(
        modifier = Modifier.width(teamInfoWidth).then(
            if (available == null) Modifier else Modifier.heightIn(max = available)
        ),
        horizontalAlignment = Alignment.End,
    ) {
        if (isBattleHud) {
            val forecast by DroidballOverlayPresentation.opponentEnergyHud.collectAsState()
            val namedFaint by DroidballOverlayPresentation.namedFaint.collectAsState()
            var visibleFaint by remember { mutableStateOf(namedFaint) }
            LaunchedEffect(namedFaint) {
                visibleFaint = namedFaint?.takeIf { System.nanoTime() - it.shownAtNanos < 5_000_000_000L }
                visibleFaint?.let {
                    delay(((it.shownAtNanos + 5_000_000_000L - System.nanoTime()) / 1_000_000L).coerceAtLeast(0L))
                    visibleFaint = null
                }
            }
            val estimate = forecast.active?.takeIf { it.speciesName.equals(opponentMoves?.speciesName, ignoreCase = true) }
            val moves = remember(opponentMoves) {
                opponentMoves?.let { pool -> hudMoveRows(pool.fastMoves, pool.chargedMoves) }.orEmpty()
            }
            val panelMoves = if (chargeStemActive) moves.filter { it.isFast } else moves
            val moveLabels = remember(moves) { BattleHudMoveLabels.forPool(moves.map { it.move.name }) }
            val status: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth()) {
                    visibleFaint?.let { faint ->
                        Text(faint.speciesName?.let { "${BattleSpeciesDisplay.name(it)} fainted" }
                            ?: if (faint.side == com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT)
                                "Opponent Pokémon fainted" else "Your Pokémon fainted",
                            color = Color.White, fontSize = 10.sp, lineHeight = 11.sp,
                            modifier = Modifier.testTag("battle-hud-named-faint").drawWithContent {
                                drawContent()
                                DroidballOverlayPresentation.noteNamedFaintDrawn(faint)
                            })
                    }
                    OpponentHudStatus(estimate)
                }
            }
            // Preserve only the panel's outside padding. The three stock-like
            // inactive cards share their edges so every available pixel can
            // belong to the sprites.
            Column(Modifier.fillMaxWidth()
                // No rectangular or badge-shaped backing in the live HUD.
                // The battlefield remains visible between its sprites and text.
                .padding(start = 8.dp, end = 8.dp, top = with(density) { rosterTop.toDp() }, bottom = if (tightDock) 0.dp else with(density) { rosterBottom.toDp() })) {
                if (!rosterAboveBadge) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                    repeat(3) { index ->
                        val observed = opponentSpecies.getOrNull(index)
                        val reported = observed != null && com.example.overdex.battle.inference.TeamLossResolver.speciesKey(observed.speciesName) in trainerFaints
                        val benchReady = observed != null && !observed.isProvisional &&
                            opponentEnergySpeciesKey(observed.speciesName) in forecast.readyBench
                        OpponentSpeciesCell(observed, reported, benchReady, rosterHeight) {
                            if (observed != null && !observed.isFainted)
                                DroidballOverlayPresentation.toggleTrainerFaintReminder(observed.speciesName)
                        }
                    }
                }

            }
            // Keep the transparent move list at the measured native dock
            // through charge sequences. Non-live diagnostics still protect QTEs.
            if (maxBattlePanelHeightPx != null || !chargeTextProtected) {
                val context = LocalContext.current
                val prefs = remember(context) { ODXFiAppearancePreferences(context.applicationContext) }
                var appearance by remember(prefs) { mutableStateOf(prefs.read().hud) }
                DisposableEffect(prefs) {
                    val unsubscribe = prefs.observeHud { appearance = it }
                    onDispose { unsubscribe() }
                }
                val readableAppearance = appearance.copy(fontSp = appearance.fontSp.coerceAtLeast(11))
                val fastGain = opponentMoves?.fastMoves?.firstOrNull {
                    it.name.equals(estimate?.assumedMoveName, ignoreCase = true)
                }?.energy
                val moveColumn: @Composable (List<HudMoveRow>) -> Unit = { rows ->
                    Column(Modifier.fillMaxWidth()) {
                        rows.forEach { (move, isFast, possibleTypes) ->
                            MovePossibilityLine(listOf(move), moveLabels, readableAppearance,
                                assumedMove = estimate?.takeUnless { !isFast || it.moveIdentified }?.assumedMoveName,
                                energy = estimate?.energy?.takeUnless { isFast },
                                fastGain = fastGain.takeUnless { isFast }, compactIcons = true,
                                possibleTypes = possibleTypes)
                        }
                    }
                }
                val moveModifier = Modifier.fillMaxWidth()
                    .then(if (available != null) Modifier.weight(1f, fill = false) else Modifier)
                    .testTag("battle-hud-moves")
                if (available == null) {
                    Column(moveModifier.padding(start = 8.dp, bottom = 2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.weight(.43f)) { moveColumn(moves.filter { it.isFast }) }
                            Box(Modifier.weight(.57f)) { moveColumn(moves.filterNot { it.isFast }) }
                        }
                        Box(Modifier.padding(end = 2.dp)) { status() }
                    }
                } else {
                    FitBattleHudMoves(moveModifier, panelMoves, moveColumn, status, fullWidthColumn = chargeStemActive, fastCrossbar = chargeStemActive)
                }
            }
            // Once explicitly selected, keep the experiment reachable after
            // Save & Close without adding controls to ordinary battle sessions.
            if (handBoxRequested) Text("OPPONENT BOX", color = BattleHudBadgeStyle.moveInk, fontSize = 10.sp,
                modifier = Modifier.clickable(role = Role.Button) { DroidballService.openOpponentHandBox() }
                    .padding(horizontal = 8.dp, vertical = 8.dp))
        }
    }
}

/** Only place whole rows that fit the stationary window, even at large font scales. */
@Composable
private fun FitBattleHudMoves(
    modifier: Modifier,
    rows: List<HudMoveRow>,
    moves: @Composable (List<HudMoveRow>) -> Unit,
    status: @Composable () -> Unit,
    fullWidthColumn: Boolean = false,
    fastCrossbar: Boolean = false,
    gutterDp: Dp = 4.dp,
    onOccupiedHeight: ((Int) -> Unit)? = null,
) {
    SubcomposeLayout(modifier) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val gutter = gutterDp.roundToPx()
        val start = gutter
        val bottom = 2.dp.roundToPx()
        val grid = fastCrossbar && rows.size > 2
        val (fastWidth, chargedWidth) = if (grid) {
            val usable = ((width - 3 * gutter) / 2).coerceAtLeast(1)
            usable to usable
        } else if (fullWidthColumn) {
            val usable = (width - start - gutter).coerceAtLeast(1)
            usable to usable
        } else hudSplitColumnWidths(width - start - gutter)
        val items = rows.mapIndexed { i, row ->
            subcompose(i) { moves(listOf(row)) }.single().measure(Constraints.fixedWidth(if (row.isFast) fastWidth else chargedWidth))
        }
        val placements = if (grid) fitHudMoves(rows, items.map { it.height }, height - bottom, twoColumns = true)
            else fitSplitHudMoves(rows, items.map { it.height }, height - bottom)
        val contentHeight = placements.maxOfOrNull { it.top + items[it.index].height + bottom } ?: 0
        val unplaced = rows.size - placements.size
        // If a protected crop really prevents all rows from fitting, don't let a
        // small energy status masquerade as an empty move pool. Tell the trainer.
        val overflow = if (unplaced > 0 && height > contentHeight) {
            subcompose("overflow") {
                Text(if (placements.isEmpty()) "Moves · no room" else "+$unplaced moves",
                    color = Color.White, fontSize = 10.sp, lineHeight = 11.sp,
                    modifier = Modifier.testTag(if (placements.isEmpty()) "battle-hud-moves-no-room" else "battle-hud-moves-overflow"))
            }.single().measure(Constraints.fixedWidth(width)).takeIf { it.height <= height - contentHeight }
        } else null
        val statusTop = contentHeight + (overflow?.height ?: 0)
        val statusRow = if (height > statusTop) {
            subcompose("status") {
                Box(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 2.dp)) { status() }
            }.single().measure(Constraints.fixedWidth(width)).takeIf { it.height <= height - statusTop }
        } else null
        val usedHeight = statusTop + (statusRow?.height ?: 0)
        onOccupiedHeight?.invoke(usedHeight)
        layout(width, usedHeight.coerceAtLeast(constraints.minHeight)) {
            for ((index, column, top) in placements) {
                items[index].placeRelative(start + if ((!fullWidthColumn || grid) && column == 1) fastWidth + gutter else 0, top)
            }
            overflow?.placeRelative(0, contentHeight)
            statusRow?.placeRelative(0, statusTop)
        }
    }
}

/** Right-hand, independently attached charge column. No native announcement,
 * QTE grade, or inactive-card pixels lie inside its WindowManager rectangle. */
@Composable
internal fun BattleHudChargeStem(onOccupiedHeight: (Int) -> Unit) {
    val pool by DroidballOverlayPresentation.activeOpponentMovePossibilities.collectAsState()
    val forecast by DroidballOverlayPresentation.opponentEnergyHud.collectAsState()
    val estimate = forecast.active?.takeIf { it.speciesName.equals(pool?.speciesName, ignoreCase = true) }
    val rows = remember(pool) { pool?.let { hudMoveRows(emptyList(), it.chargedMoves) }.orEmpty() }
    val labels = remember(rows) { BattleHudMoveLabels.forPool(rows.map { it.move.name }) }
    val context = LocalContext.current
    val prefs = remember(context) { ODXFiAppearancePreferences(context.applicationContext) }
    var appearance by remember(prefs) { mutableStateOf(prefs.read().hud) }
    DisposableEffect(prefs) {
        val unsubscribe = prefs.observeHud { appearance = it }
        onDispose { unsubscribe() }
    }
    val readable = appearance.copy(fontSp = appearance.fontSp.coerceAtLeast(11))
    val gain = pool?.fastMoves?.firstOrNull { it.name.equals(estimate?.assumedMoveName, true) }?.energy
    FitBattleHudMoves(
        Modifier.fillMaxWidth().testTag("battle-hud-charge-stem"), rows,
        moves = { selected ->
            Column(Modifier.fillMaxWidth()) {
                selected.forEach { row ->
                    MovePossibilityLine(listOf(row.move), labels, readable,
                        energy = estimate?.energy, fastGain = gain, compactIcons = true,
                        possibleTypes = row.possibleTypes)
                }
            }
        },
        status = {},
        fullWidthColumn = true,
        // Reclaim narrow side padding without reducing the readable font.
        gutterDp = 1.dp,
        onOccupiedHeight = onOccupiedHeight,
    )
}

/** The compact, separately attached top strip shares the same roster state and taps. */
@Composable
internal fun BattleHudUpperRoster(height: Dp) {
    val species by DroidballOverlayPresentation.opponentSpecies.collectAsState()
    val faint by DroidballOverlayPresentation.trainerReportedFaints.collectAsState()
    val forecast by DroidballOverlayPresentation.opponentEnergyHud.collectAsState()
    Row(Modifier.fillMaxWidth().height(height),
        horizontalArrangement = Arrangement.spacedBy(0.dp)) {
        repeat(3) { index ->
            val observed = species.getOrNull(index)
            val reported = observed != null && com.example.overdex.battle.inference.TeamLossResolver.speciesKey(observed.speciesName) in faint
            val ready = observed != null && !observed.isProvisional &&
                opponentEnergySpeciesKey(observed.speciesName) in forecast.readyBench
            OpponentSpeciesCell(observed, reported, ready, height) {
                if (observed != null && !observed.isFainted)
                    DroidballOverlayPresentation.toggleTrainerFaintReminder(observed.speciesName)
            }
        }
    }
}

@Composable
private fun RowScope.OpponentSpeciesCell(
    species: ObservedOpponentSpecies?, trainerReminder: Boolean, benchReady: Boolean,
    height: Dp, onClick: () -> Unit,
) {
    val context = LocalContext.current
    val assets = context.assets
    // A badge can establish the regional form after this dex number is already on screen.
    val spriteUrl = remember(assets, species?.speciesId, species?.referenceName) {
        species?.speciesId?.let { LocalSpriteProvider(assets).getReplaySpriteUrl(it, species.referenceName, back = false) }
            ?.takeIf(String::isNotBlank)
    }
    val spriteRequest = remember(context, spriteUrl) {
        spriteUrl?.let {
            ImageRequest.Builder(context).data(it).allowHardware(false)
                .transformations(HudSpriteTrimTransformation).build()
        }
    }
    Box(
        modifier = Modifier.weight(1f).height(height).testTag("opponent-hud-card")
            .clickable(enabled = species != null && !species.isFainted, role = Role.Button, onClick = onClick)
            .border(1.dp, Color(0x55005E5B), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (species == null || spriteUrl == null) {
            Text("?", color = Color(0xFF397D77), fontSize = 14.sp, fontWeight = FontWeight.Bold)
        } else {
            // The game badge names the active Pokémon. Retain the sprite name for accessibility.
            AsyncImage(
                model = spriteRequest,
                contentDescription = "${BattleSpeciesDisplay.name(species.referenceName)} sprite",
                modifier = Modifier.size(minOf(40.dp, height)).alpha(if (species.isFainted || trainerReminder) 0.35f else 1f)
                    .semantics { stateDescription = when { species.isFainted -> "Fainted"; trainerReminder -> "Trainer marked fainted; tap to undo"; else -> "Not fainted; tap to mark" } },
                contentScale = ContentScale.Fit,
                colorFilter = if (species.isFainted || trainerReminder) {
                    ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
                } else null
            )
        }
        if (!trainerReminder && species?.isFainted == false) {
            if (benchReady) {
                Text("≈⚡", color = Color(0xFFFFDC73), fontSize = 9.sp, lineHeight = 10.sp,
                    modifier = Modifier.align(Alignment.TopStart)
                        .padding(horizontal = 2.dp)
                        .clearAndSetSemantics { contentDescription = "Estimated Charged Move ready on the bench" })
            }
            species.lastHpPercent?.let { percent ->
                Text("~$percent%", color = Color.White, fontSize = 9.sp, lineHeight = 10.sp,
                    style = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color.Black, Offset(1f, 1f), 2f)),
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .padding(horizontal = 2.dp)
                        .semantics { stateDescription = "Last measured HP approximately $percent percent" })
            }
        }
        if (species?.isFainted == true || trainerReminder) {
            Text(
                "×",
                color = Color(0xFFD32F2F),
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.offset(y = if (height <= 20.dp) (-2).dp else (-3).dp),
            )
        }
    }
}

internal enum class HudHazardTier(val spoken: String) {
    NONE(""), SINGLE("single-weakness hazard"), DOUBLE("double-weakness hazard");

    companion object {
        fun forMultiplier(value: Double) = when {
            value >= 2 -> DOUBLE
            value > 1 -> SINGLE
            else -> NONE
        }
    }
}

@Composable
internal fun MovePossibilityLine(
    moves: List<OverlayMovePossibility>, labels: Map<String, String>, appearance: HudMoveAppearance, assumedMove: String? = null,
    energy: Int? = null, fastGain: Int? = null, compactIcons: Boolean = false,
    possibleTypes: Set<com.example.overdex.model.PokemonType> = emptySet(),
) {
    moves.forEach { move ->
        val readiness = com.example.overdex.battle.observation.hudChargeReadiness(move.energy, energy, fastGain)
        val tier = HudHazardTier.forMultiplier(move.effectivenessMultiplier)
        Row(Modifier.fillMaxWidth().padding(bottom = appearance.rowPaddingDp.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Top) {
            BattleHudMoveText(
                appearance = appearance,
                text = buildAnnotatedString {
                    if (!move.isConfirmed && !move.isAudioFavored && move.name.equals(assumedMove, ignoreCase = true)) append("≈ ")
                    if (move.isAnnouncementPreview) append("› ") else if (move.isConfirmed) append("✓ ")
                    append(labels[move.name] ?: move.name)
                    if (move.isAudioFavored && !move.isConfirmed) append("\nFavored · low confidence")
                },
                modifier = Modifier.weight(1f).testTag("move-text:${move.name}").semantics {
                    contentDescription = if (possibleTypes.isNotEmpty()) "${move.name}, type not confirmed: ${possibleTypes.joinToString { it.name.lowercase() }}"
                    else "${move.name}, ${move.type.name.lowercase()} type"
                    stateDescription = buildString {
                        append(when {
                            move.isAnnouncementPreview -> "Announcement read, awaiting confirmation"
                            move.isConfirmed -> "Confirmed move"
                            move.isAudioFavored -> "Audio favors this move; low confidence, not confirmed"
                            else -> "Possible move"
                        })
                        if (tier != HudHazardTier.NONE) append(if (possibleTypes.isNotEmpty()) "; possible weakness" else "; ${tier.spoken}; ${move.damageIncreasePercent} percent more damage than neutral")
                        when (readiness) {
                            com.example.overdex.battle.observation.HudChargeReadiness.READY -> append("; estimated ready")
                            com.example.overdex.battle.observation.HudChargeReadiness.ONE_FAST_MOVE_AWAY -> append("; estimated one Fast Move away")
                            else -> Unit
                        }
                    }
                },
                fontWeight = if (move.hazardous || move.isConfirmed || move.isAnnouncementPreview ||
                    energy != null && readiness != com.example.overdex.battle.observation.HudChargeReadiness.BUILDING
                ) FontWeight.Bold else FontWeight.Normal,
            )
            Box(Modifier.width((if (compactIcons) 12 else 15).dp).testTag("move-type:${move.name}"), contentAlignment = Alignment.TopCenter) {
                if (possibleTypes.isNotEmpty()) Text("+", color = Color.White, fontSize = 11.sp,
                    modifier = Modifier.testTag("move-type-uncertain:${move.name}").clearAndSetSemantics {})
                else PokemonTypeIcon(move.type, Modifier.size((if (compactIcons) 10 else 13).dp).clearAndSetSemantics {}, TypeIconStyle.OVERDEX)
            }
            if (tier != HudHazardTier.NONE) {
                Text(
                    "!",
                    modifier = Modifier.testTag("move-hazard:${move.name}").clearAndSetSemantics {},
                    color = Color(0xFFFF1744),
                    fontSize = if (compactIcons) 10.sp else 12.sp,
                    lineHeight = if (compactIcons) 11.sp else 13.sp,
                    fontWeight = FontWeight.Black,
                )
            }
        }
    }
}
