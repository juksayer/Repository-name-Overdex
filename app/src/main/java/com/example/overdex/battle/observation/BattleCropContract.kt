package com.example.overdex.battle.observation

import android.graphics.Bitmap
import android.graphics.Rect
import com.example.overdex.model.AnchorRegion
import com.example.overdex.model.observation.OcrBox
import kotlin.math.floor
import kotlin.math.roundToInt

data class BattleCropBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    fun asRect() = Rect(left, top, right, bottom)
}

data class BattleCropProvenance(
    val cropName: String,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val bounds: BattleCropBounds,
    /** Number of top rows occupied by Android chrome when captured. The saved PNG is always raw. */
    val statusBarRows: Int = 0,
    val hudBounds: OcrBox? = null,
)
data class ResolvedBattleCrop(val provenance: BattleCropProvenance, val bitmap: Bitmap)

/** Keep the presentation's capture-time footprint without changing the source crop. */
fun BattleCropProvenance.overlayBounds(region: AnchorRegion?): OcrBox? {
    if (region == null) return null
    val box = OcrBox(region.x * sourceWidth - bounds.left, region.y * sourceHeight - bounds.top,
        (region.x + region.width) * sourceWidth - bounds.left,
        (region.y + region.height) * sourceHeight - bounds.top)
    val crop = OcrBox(0f, 0f, (bounds.right - bounds.left).toFloat(), (bounds.bottom - bounds.top).toFloat())
    return box.takeIf { crop.overlapFraction(it) > 0f }
}

internal fun ResolvedBattleCrop.withHudRegion(region: AnchorRegion?): ResolvedBattleCrop {
    val overlap = provenance.overlayBounds(region) ?: return this
    return copy(provenance = provenance.copy(hudBounds = overlap))
}

/** A crop may inspect a measured subsection of its calibrated Battle Region. */
data class CropAreaInRegion(
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 1f,
    val height: Float = 1f
) {
    init {
        require(x >= 0f && y >= 0f && width > 0f && height > 0f && x + width <= 1f && y + height <= 1f)
    }
}

/** The sole normalized battle-region to pixel-crop resolver. */
object BattleCropResolver {
    fun resolve(
        cropName: String,
        region: AnchorRegion,
        frame: com.example.overdex.model.observation.CapturedVisualFrame,
        minimumSize: Int = 1,
        area: CropAreaInRegion = CropAreaInRegion()
    ): ResolvedBattleCrop? = resolve(cropName, region, frame.bitmap, minimumSize, area, frame.statusBarBottomPx)
        ?.withHudRegion(frame.overlayRegion)

    fun resolveRect(
        region: AnchorRegion,
        sourceWidth: Int,
        sourceHeight: Int,
        minimumSize: Int = 1,
        area: CropAreaInRegion = CropAreaInRegion()
    ): Rect? = resolveBounds(region, sourceWidth, sourceHeight, minimumSize, area)?.asRect()

    /** Same rounding on acquired RGBA rows, published bitmaps and buffered evidence. */
    fun resolveBounds(
        region: AnchorRegion,
        sourceWidth: Int,
        sourceHeight: Int,
        minimumSize: Int = 1,
        area: CropAreaInRegion = CropAreaInRegion()
    ): BattleCropBounds? {
        if (sourceWidth <= 0 || sourceHeight <= 0 || region.x < 0f || region.y < 0f ||
            region.width <= 0f || region.height <= 0f || region.x + region.width > 1.000001f || region.y + region.height > 1.000001f) return null
        val left = region.x + region.width * area.x
        val top = region.y + region.height * area.y
        val right = left + region.width * area.width
        val bottom = top + region.height * area.height
        val rect = BattleCropBounds(
            floor(left * sourceWidth).toInt(), floor(top * sourceHeight).toInt(),
            (right * sourceWidth).roundToInt(), (bottom * sourceHeight).roundToInt()
        )
        return rect.takeIf { it.right - it.left >= minimumSize && it.bottom - it.top >= minimumSize }
    }

    fun resolve(
        cropName: String,
        region: AnchorRegion,
        source: Bitmap,
        minimumSize: Int = 1,
        area: CropAreaInRegion = CropAreaInRegion(),
        statusBarBottomPx: Int = 0,
    ): ResolvedBattleCrop? {
        val rect = resolveBounds(region, source.width, source.height, minimumSize, area) ?: return null
        val width = rect.right - rect.left
        val height = rect.bottom - rect.top
        return try {
            ResolvedBattleCrop(
                BattleCropProvenance(
                    cropName,
                    source.width,
                    source.height,
                    rect,
                    (statusBarBottomPx - rect.top).coerceIn(0, height),
                ),
                Bitmap.createBitmap(source, rect.left, rect.top, width, height)
            )
        }
        catch (_: IllegalArgumentException) { null }
    }
}
