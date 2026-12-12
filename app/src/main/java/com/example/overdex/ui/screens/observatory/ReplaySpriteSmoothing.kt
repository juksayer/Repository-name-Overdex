package com.example.overdex.ui.screens.observatory

import android.graphics.Bitmap
import coil.size.Size
import coil.transform.Transformation
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Cached, sprite-only resampling. Keep the original alpha rectangle for arena anchors. */
internal object ReplaySpriteSmoothing : Transformation {
    override val cacheKey = "replay-sprite-mitchell-3x-v1"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        if (maxOf(w, h) > 128) return input
        val src = IntArray(w * h)
        input.getPixels(src, 0, w, 0, 0, w, h)
        val scale = 3
        val outputWidth = w * scale
        val outputHeight = h * scale
        val out = IntArray(outputWidth * outputHeight)
        var left = w
        var top = h
        var right = 0
        var bottom = 0
        src.forEachIndexed { i, pixel ->
            if (pixel ushr 24 != 0) {
                left = minOf(left, i % w)
                right = maxOf(right, i % w + 1)
                top = minOf(top, i / w)
                bottom = maxOf(bottom, i / w + 1)
            }
        }
        if (right == 0) return input
        val xs = Array(outputWidth) { taps(it, scale) }
        val ys = Array(outputHeight) { taps(it, scale) }
        for (y in top * scale until bottom * scale) for (x in left * scale until right * scale) {
            val (row, yw) = ys[y]
            val (col, xw) = xs[x]
            var alpha = 0f
            var red = 0f
            var green = 0f
            var blue = 0f
            for (dy in 0..3) for (dx in 0..3) {
                val color = src[(row + dy).coerceIn(0, h - 1) * w + (col + dx).coerceIn(0, w - 1)]
                val covered = (color ushr 24) * yw[dy] * xw[dx]
                alpha += covered
                red += ((color ushr 16) and 255) * covered
                green += ((color ushr 8) and 255) * covered
                blue += (color and 255) * covered
            }
            if (alpha >= .5f) {
                fun channel(value: Float) = (value / alpha).roundToInt().coerceIn(0, 255)
                out[y * outputWidth + x] = (alpha.roundToInt().coerceIn(0, 255) shl 24) or
                    (channel(red) shl 16) or (channel(green) shl 8) or channel(blue)
            }
        }
        return Bitmap.createBitmap(out, outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
    }

    private fun taps(index: Int, scale: Int): Pair<Int, FloatArray> {
        val source = (index + .5f) / scale - .5f
        val start = floor(source).toInt() - 1
        return start to FloatArray(4) { tap ->
            val x = abs(source - start - tap)
            // Mitchell–Netravali with B = C = 1/3.
            if (x < 1f) ((21f * x - 36f) * x * x + 16f) / 18f
            else (((-7f * x + 36f) * x - 60f) * x + 32f) / 18f
        }
    }
}
