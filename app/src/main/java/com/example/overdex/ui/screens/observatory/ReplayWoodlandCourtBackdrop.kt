package com.example.overdex.ui.screens.observatory

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.overdex.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The scene is small enough to project on the existing Replay canvas. No frame atlas or video decode. */
@Composable
internal fun ReplayWoodlandCourtBackdrop(shot: WoodlandShot, modifier: Modifier) {
    val oak = ImageBitmap.imageResource(R.drawable.replay_woodland_oak)
    val birch = ImageBitmap.imageResource(R.drawable.replay_woodland_birch)
    val rocks = ImageBitmap.imageResource(R.drawable.replay_woodland_rocks)
    val wall = ImageBitmap.imageResource(R.drawable.replay_woodland_wall)
    Canvas(modifier.testTag("replay-arena-WOODLAND_COURT")
        .semantics { stateDescription = shot.phase.name }
        .drawWithCache {
            val view = WoodlandProjection(shot.camera, size.width, size.height)
            fun path(points: List<WoodlandPoint>): Path? = view.polygon(points).toPath()
            val ground = path(GROUND)
            val turf = path(TURF)
            val diamond = path(CENTER_MARK)
            val border = path(BORDER)
            val streamEdges = path(STREAM_BANK)
            val creek = path(STREAM_WATER)
            val markings = MARKINGS.mapNotNull(::path)
            val ridges = HORIZON.mapNotNull { ridge -> ridge.silhouette(view)?.toPath() }
            val blades = MEADOW_TEXTURE.mapIndexedNotNull { index, dot ->
                val ink = if (index % 3 == 0) Color(0x638B985E) else Color(0x5B334F38)
                view.project(dot)?.takeIf { it.x in 0f..size.width && it.y in 0f..size.height }?.let { it to ink }
            }
            val clouds = CLOUDS.mapNotNull { cloud ->
                val center = view.project(cloud) ?: return@mapNotNull null
                val radius = (center.unit * 7.3f).coerceAtMost(size.width * .45f)
                if (center.x !in -radius..(size.width + radius) ||
                    center.y !in -radius..(size.height + radius)) return@mapNotNull null
                val point = Offset(center.x, center.y)
                WoodlandCloud(point, radius,
                    Brush.radialGradient(listOf(Color(0x29FCF2D6), Color.Transparent), point, radius.coerceAtLeast(1f)))
            }
            val props = ReplayWoodlandCourt.props.mapNotNull { prop ->
                val feet = view.project(WoodlandPoint(prop.x, 0f, prop.z)) ?: return@mapNotNull null
                val head = view.project(WoodlandPoint(prop.x, prop.height, prop.z)) ?: return@mapNotNull null
                val art = when (prop.kind) {
                    WoodlandPropKind.OAK -> oak
                    WoodlandPropKind.BIRCH -> birch
                    WoodlandPropKind.ROCKS -> rocks
                    WoodlandPropKind.WALL -> wall
                }
                val height = feet.y - head.y
                val width = height * art.width / art.height.toFloat()
                if (height < 1f || height > size.height * 3f) return@mapNotNull null
                val x = feet.x - width / 2f
                if (x >= size.width || x + width <= 0f || head.y >= size.height || feet.y <= 0f) return@mapNotNull null
                val distance = view.position(WoodlandPoint(prop.x, 0f, prop.z)).z
                WoodlandSprite(art, distance, IntOffset(x.roundToInt(), head.y.roundToInt()),
                    IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)))
            }.sortedByDescending { it.depth }
            val sky = Brush.verticalGradient(0f to Color(0xFF477D9A), .46f to Color(0xFFDDB9A5), 1f to Color(0xFFF0D8AB))
            val meadow = Brush.verticalGradient(0f to Color(0xFF819470), .58f to Color(0xFF5A7148),
                1f to Color(0xFF2F4C34))
            val pitch = Brush.verticalGradient(0f to Color(0xFF7C9474), .47f to Color(0xFF4E705B),
                1f to Color(0xFF264A3D))
            onDrawBehind {
                drawRect(sky)
                for (cloud in clouds) drawCircle(cloud.brush, cloud.radius, cloud.center)
                ridges.forEachIndexed { index, ridge ->
                    val shade = if (index == 0) Color(0xFF748F90) else Color(0xFF53766F)
                    drawPath(ridge, shade)
                }
                ground?.let { drawPath(it, meadow) }
                streamEdges?.let { drawPath(it, Color(0xFF7C8763)) }
                creek?.let { drawPath(it, Color(0xFF769E94)) }
                blades.forEach { (dot, ink) ->
                    drawLine(ink, Offset(dot.x, dot.y), Offset(dot.x + dot.unit * .16f, dot.y - dot.unit * .035f),
                        (dot.unit * .018f).coerceIn(.55f, 2.3f))
                }
                border?.let { drawPath(it, Color(0xFF284A45)) }
                turf?.let { drawPath(it, pitch) }
                border?.let { drawPath(it, Color(0xFFC7AF7E), style = Stroke(size.width * .0026f)) }
                markings.forEach { drawPath(it, Color(0xE5E4CB96)) }
                diamond?.let { drawPath(it, Color(0xB9D7BD8A), style = Stroke(size.width * .0017f)) }
                for (prop in props) {
                    drawImage(prop.art, dstOffset = prop.position, dstSize = prop.size,
                        alpha = (1.18f - prop.depth / 130f).coerceIn(.74f, 1f), filterQuality = FilterQuality.Medium)
                }
            }
        }) {}
}

private data class WoodlandSprite(val art: ImageBitmap, val depth: Float, val position: IntOffset, val size: IntSize)
private data class WoodlandCloud(val center: Offset, val radius: Float, val brush: Brush)

private fun List<WoodlandScreenPoint>.toPath(): Path? {
    val first = firstOrNull() ?: return null
    return Path().apply {
        moveTo(first.x, first.y)
        for (index in 1 until size) lineTo(this@toPath[index].x, this@toPath[index].y)
        close()
    }
}

private fun List<WoodlandPoint>.silhouette(view: WoodlandProjection): List<WoodlandScreenPoint>? {
    val visible = map { view.position(it).z > .20f }
    val first = visible.indices.firstOrNull { visible[it] && !visible[(it + size - 1) % size] } ?: return null
    val arc = buildList {
        add(this@silhouette[(first + this@silhouette.size - 1) % this@silhouette.size])
        var index = first
        while (visible[index]) {
            add(this@silhouette[index])
            index = (index + 1) % this@silhouette.size
        }
        add(this@silhouette[index])
    }
    return view.polygon(arc + arc.asReversed().map { it.copy(y = -2f) })
}

private fun rectangle(x: Float, z: Float, lengthX: Float, lengthZ: Float) = listOf(
    WoodlandPoint(x - lengthX / 2, 0f, z - lengthZ / 2), WoodlandPoint(x + lengthX / 2, 0f, z - lengthZ / 2),
    WoodlandPoint(x + lengthX / 2, 0f, z + lengthZ / 2), WoodlandPoint(x - lengthX / 2, 0f, z + lengthZ / 2),
)

private fun arcMark(center: WoodlandPoint, fromDegrees: Int, toDegrees: Int): List<WoodlandPoint> {
    fun edge(radius: Float) = (0..16).map { step ->
        val angle = (fromDegrees + (toDegrees - fromDegrees) * step / 16f) * (PI / 180).toFloat()
        WoodlandPoint(center.x + radius * cos(angle), 0f, center.z + radius * sin(angle))
    }
    return edge(ReplayWoodlandCourt.markRadius) + edge(ReplayWoodlandCourt.markRadius - .04f).asReversed()
}

private val GROUND = rectangle(0f, 0f, 210f, 210f)
private val BORDER = rectangle(0f, 0f, ReplayWoodlandCourt.halfWidth * 2f, ReplayWoodlandCourt.halfLength * 2f)
private val TURF = rectangle(0f, 0f, ReplayWoodlandCourt.halfWidth * 2f - .25f, ReplayWoodlandCourt.halfLength * 2f - .25f)
private val STREAM_BANK = ReplayWoodlandCourt.stream(1.07f)
private val STREAM_WATER = ReplayWoodlandCourt.stream(.79f)
private val HORIZON = listOf(ReplayWoodlandCourt.ridge(0), ReplayWoodlandCourt.ridge(1))
private val MARKINGS = buildList {
    // Recorded outdoor fields show broken rails at either stance. Repeat the original
    // Woodland gold motif and the new short rails symmetrically around the court center.
    for (mark in listOf(ReplayWoodlandCourt.playerMark, ReplayWoodlandCourt.opponentMark)) {
        add(arcMark(mark, 9, 171))
        add(arcMark(mark, 189, 351))
        for (sign in listOf(-1f, 1f)) {
            add(rectangle(mark.x + sign * .95f, mark.z + sign * 1.31f, .65f, .046f))
            add(rectangle(mark.x + sign * 1.25f, mark.z + sign * 1.13f, .046f, .38f))
        }
    }
    for (sign in listOf(-1f, 1f)) {
        add(rectangle(sign * (ReplayWoodlandCourt.halfWidth - .31f), 0f, .044f, 2.9f))
        add(rectangle(0f, sign * (ReplayWoodlandCourt.halfLength - .30f), 3.7f, .044f))
    }
}
private val CENTER_MARK = listOf(WoodlandPoint(-.53f, 0f, 0f), WoodlandPoint(0f, 0f, -.31f),
    WoodlandPoint(.53f, 0f, 0f), WoodlandPoint(0f, 0f, .31f))
private val MEADOW_TEXTURE = List(205) { i ->
    WoodlandPoint(21f * sin(i * 37.65f), 0f, 21f * sin(i * 63.17f))
}
private val CLOUDS = List(23) { index ->
    val a = (2 * PI * index / 23).toFloat()
    WoodlandPoint(sin(a) * 92f, 19f + 4f * cos(a * 7f), cos(a) * 92f)
}
