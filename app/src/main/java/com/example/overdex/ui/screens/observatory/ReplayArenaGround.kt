package com.example.overdex.ui.screens.observatory

import android.graphics.Bitmap
import android.graphics.Canvas as RasterCanvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.example.overdex.battle.replay.ReplayCourtProjection
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val FieldWidth = 240
private const val FieldHeight = 160

/** Original low-angle court plate. The CRT HUD, sprites and move effects are separate layers. */
@Composable
internal fun ReplayArenaGround(
    modifier: Modifier,
    width: Dp,
    height: Dp,
    halfSpacing: Dp,
    playerSprite: Dp,
    opponentSprite: Dp,
    projection: ReplayCourtProjection? = null,
) {
    val pitch = with(LocalDensity.current) {
        (height / 2 + 24.dp + playerSprite * .23f + (25f.toDp()))
            .coerceAtMost(height * .81f)
    }
    val scale = height.value.coerceAtLeast(1f)
    val nearY = ((pitch.value / scale) * FieldHeight).roundToInt()
    val farY = (((height / 2 + opponentSprite * .24f).coerceAtMost(height * .69f).value / scale) *
        FieldHeight).roundToInt().coerceAtMost(nearY - 2)
    val halfX = (halfSpacing.value / width.value.coerceAtLeast(1f) * FieldWidth).roundToInt()
    val plate = remember(halfX, farY, nearY) { rasterCourt(halfX, farY, nearY).asImageBitmap() }
    Canvas(modifier) {
        if (size.width < 1 || size.height < 1) return@Canvas
        if (projection != null) drawProjectedCourt(plate, projection, 0f, 0f, size.width, size.height)
        else drawImage(plate, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            filterQuality = FilterQuality.None)
    }
}

private fun rasterCourt(halfX: Int, farY: Int, nearY: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(FieldWidth, FieldHeight, Bitmap.Config.ARGB_8888)
    val canvas = RasterCanvas(bitmap)
    val brush = Paint()
    fun ink(color: Long) { brush.color = color.toInt() }
    fun rect(x: Int, y: Int, w: Int, h: Int, color: Long) {
        ink(color)
        canvas.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), brush)
    }
    rect(0, 0, FieldWidth, 43, 0xFF526262)
    rect(0, 43, FieldWidth, FieldHeight - 43, 0xFF475144)
    // Chunky distant silhouettes and sparse grass breaks. No per-frame randomness.
    for (i in 0..60) {
        val canopy = 3 + (i * 29 % 13)
        rect(i * 4, 43 - canopy, 4, canopy, 0xFF465750)
    }
    for (i in 0..63) {
        val x = i * 89 % 239
        val y = 46 + i * 31 % 112
        rect(x, y, 2 + (i * 17 % 14), 1 + y / 70,
            if (i % 3 == 0) 0xFF505A4C else 0xFF424C40)
    }

    // One plane: u is cross-court, d is along the longitudinal axis (far to near).
    // Projective depth makes near chalk wider; u=0 is exactly the line through both fighter slots.
    fun depth(d: Float) = d / (1.23f - .43f * d)
    val farZ = depth(.24f)
    val nearZ = depth(.76f)
    fun point(u: Float, d: Float): Pair<Int, Int> {
        val z = depth(d)
        val f = (z - farZ) / (nearZ - farZ)
        val centerX = FieldWidth / 2f + halfX * (1f - 2f * f)
        val perspectiveWidth = 91f / (1.23f - .43f * d)
        return ((centerX + u * perspectiveWidth).roundToInt()) to
            ((farY + (nearY - farY) * f).roundToInt())
    }
    fun poly(points: List<Pair<Float, Float>>, color: Long, closed: Boolean = false, fill: Boolean = false) {
        val path = Path()
        points.forEachIndexed { i, (u, d) ->
            val (x, y) = point(u, d)
            val snappedX = x + .5f
            val snappedY = y + .5f
            if (i == 0) path.moveTo(snappedX, snappedY) else path.lineTo(snappedX, snappedY)
        }
        if (closed) path.close()
        ink(color)
        brush.style = if (fill) Paint.Style.FILL else Paint.Style.STROKE
        brush.strokeWidth = 1f
        canvas.drawPath(path, brush)
        brush.style = Paint.Style.FILL
    }
    fun patch(d: Float, radius: Float, depthRadius: Float) {
        fun shape(r: Float, v: Float, color: Long) = poly(List(28) { i ->
            val a = i * Math.PI * 2 / 28
            val rough = .92f + (i * 17 % 9) * .018f
            (cos(a).toFloat() * r * rough) to (d + sin(a).toFloat() * v * rough)
        }, color, closed = true, fill = true)
        shape(radius, depthRadius, 0xFF686054)
        shape(radius * .77f, depthRadius * .68f, 0xFF766C5F)
    }
    patch(.24f, .23f, .105f)
    patch(.76f, .27f, .107f)

    val chalk = 0xFF929082
    poly(listOf(-.49f to 0f, .49f to 0f, 1.02f to .5f, .49f to 1f,
        -.49f to 1f, -1.02f to .5f), chalk, closed = true)
    poly(listOf(-.43f to -.045f, .43f to -.045f), chalk)
    poly(listOf(-.43f to 1.045f, .43f to 1.045f), chalk)
    for (near in listOf(false, true)) {
        fun at(d: Float) = if (near) 1f - d else d
        poly(listOf(-.42f to at(.09f), -.36f to at(.13f), .36f to at(.13f), .42f to at(.09f)), chalk)
        poly(listOf(-.28f to at(.33f), -.28f to at(.37f), .28f to at(.37f), .28f to at(.33f)), chalk)
    }
    for (side in listOf(-1f, 1f)) {
        for (d in listOf(.475f, .525f))
            poly(listOf(side * .36f to d, side * .77f to d), chalk)
    }
    return bitmap
}

/** Artwork is square; the crop uses the same uniform projection as the fighter slots. */
@Composable
internal fun ReplayArenaBackdrop(arena: ReplayArenaChoice, modifier: Modifier,
                                 projection: ReplayCourtProjection? = null) {
    val art = androidx.compose.ui.graphics.ImageBitmap.imageResource(arena.drawable)
    Canvas(modifier.testTag("replay-arena-${arena.name}")) {
        if (size.width < 1f || size.height < 1f) return@Canvas
        val view = ReplayArenaViewport(size.width, size.height, arena)
        val side = view.artSize.roundToInt().coerceAtLeast(1)
        clipRect {
            drawRect(androidx.compose.ui.graphics.Color(0xFF19272D))
            if (projection != null) drawProjectedCourt(art, projection, view.left, view.top, view.artSize, view.artSize)
            else drawImage(art, dstOffset = androidx.compose.ui.unit.IntOffset(
                view.left.roundToInt(), view.top.roundToInt()),
                dstSize = IntSize(side, side), filterQuality = FilterQuality.None)
        }
    }
}


/** Bend the original pixels as one surface; no per-shot replacement or regenerated markings. */
private fun DrawScope.drawProjectedCourt(
    art: ImageBitmap, projection: ReplayCourtProjection, left: Float, top: Float, width: Float, height: Float,
) {
    val cols = 1
    val rows = 48
    val vertices = FloatArray((cols + 1) * (rows + 1) * 2)
    for (row in 0..rows) {
        val y = (top + height * row / rows) / size.height
        val projectedY = projection.projectY(y) * size.height
        for (col in 0..cols) {
            val x = (left + width * col / cols) / size.width
            val i = 2 * (row * (cols + 1) + col)
            vertices[i] = projection.projectX(x, y) * size.width
            vertices[i + 1] = projectedY
        }
    }
    drawIntoCanvas { it.nativeCanvas.drawBitmapMesh(art.asAndroidBitmap(), cols, rows, vertices, 0, null, 0, null) }
}
