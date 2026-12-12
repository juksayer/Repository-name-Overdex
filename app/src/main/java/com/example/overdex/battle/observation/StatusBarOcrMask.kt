package com.example.overdex.battle.observation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.example.overdex.model.observation.OcrBox
import kotlin.math.ceil
import kotlin.math.floor

/** Round outward so the last partially resampled row of status icons cannot reach OCR. */
internal fun capturedStatusBarBottom(displayInset: Int, displayHeight: Int, captureHeight: Int): Int {
    if (displayHeight <= 0 || captureHeight <= 0 || displayInset <= 0) return 0
    val numerator = displayInset.coerceAtMost(displayHeight).toLong() * captureHeight
    return ((numerator + displayHeight - 1) / displayHeight).toInt()
}

/** Mask only the recognition copy. Bounds use the original crop's pixel coordinates. */
internal fun Bitmap.forOcr(statusBarRows: Int, hud: OcrBox? = null): Bitmap {
    val cover = hud?.takeIf { it.width > 0 && it.height > 0 && it.right > 0 && it.bottom > 0 &&
        it.left < width && it.top < height }
    if (statusBarRows <= 0 && cover == null) return this
    val masked = copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(masked)
    val black = Paint().apply { color = Color.BLACK; isAntiAlias = false }
    if (statusBarRows > 0) canvas.drawRect(0f, 0f, width.toFloat(), statusBarRows.toFloat(), black)
    if (cover != null) canvas.drawRect(floor(cover.left), floor(cover.top), ceil(cover.right), ceil(cover.bottom), black)
    return masked
}

internal inline fun <T> Bitmap.withOcrPixels(statusBarRows: Int, hud: OcrBox? = null, read: (Bitmap) -> T): T {
    val pixels = forOcr(statusBarRows, hud)
    return try { read(pixels) } finally { if (pixels !== this) pixels.recycle() }
}

/** The caller transfers ownership of its decoded input to the reader. */
internal fun Bitmap.ownedOcrPixels(statusBarRows: Int, hud: OcrBox? = null): Bitmap =
    forOcr(statusBarRows, hud).also { if (it !== this) recycle() }

internal inline fun <T> ResolvedBattleCrop.withOcrPixels(read: (Bitmap) -> T): T =
    bitmap.withOcrPixels(provenance.statusBarRows, provenance.hudBounds, read)
