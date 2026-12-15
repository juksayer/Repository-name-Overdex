package com.example.overdex.ui.screens.observatory

import com.example.overdex.battle.replay.ReplayChargeCameraWindow
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/** All cameras and both combatants share this court. Positive z is the player end. */
internal object ReplayWoodlandCourt {
    val playerMark = WoodlandPoint(-2.55f, 0f, 2.15f)
    val opponentMark = WoodlandPoint(2.55f, 0f, -2.15f)
    const val halfWidth = 4.95f
    const val halfLength = 5.45f
    const val markRadius = 1.06f

    // The oak, rocks, birches, slate wall, and stream are the landmarks in the top-down study.
    val props = listOf(
        WoodlandProp(WoodlandPropKind.OAK, -7.1f, -7.9f, 5.7f),
        WoodlandProp(WoodlandPropKind.OAK, -10.3f, -9.9f, 6.2f),
        WoodlandProp(WoodlandPropKind.OAK, -11.4f, -4.7f, 5.4f),
        WoodlandProp(WoodlandPropKind.OAK, -7.7f, -14.0f, 6.8f),
        WoodlandProp(WoodlandPropKind.OAK, -3.6f, -15.9f, 5.8f),
        WoodlandProp(WoodlandPropKind.OAK, 1.9f, -14.0f, 5.5f),
        WoodlandProp(WoodlandPropKind.OAK, 6.9f, -13.2f, 6.5f),
        WoodlandProp(WoodlandPropKind.OAK, 12.1f, -10.8f, 6.3f),
        WoodlandProp(WoodlandPropKind.OAK, 13.6f, -4.8f, 4.7f),
        WoodlandProp(WoodlandPropKind.OAK, 14.8f, 1.4f, 5.1f),
        WoodlandProp(WoodlandPropKind.OAK, 14.3f, 8.9f, 5.6f),
        WoodlandProp(WoodlandPropKind.OAK, -14.5f, 1.3f, 5.4f),
        WoodlandProp(WoodlandPropKind.OAK, -13.8f, 7.2f, 5.7f),
        WoodlandProp(WoodlandPropKind.BIRCH, -7.2f, 8.4f, 4.8f),
        WoodlandProp(WoodlandPropKind.BIRCH, -10.1f, 11.7f, 5.5f),
        WoodlandProp(WoodlandPropKind.BIRCH, 6.2f, 9.3f, 4.6f),
        WoodlandProp(WoodlandPropKind.BIRCH, 8.5f, 12.3f, 5.8f),
        WoodlandProp(WoodlandPropKind.BIRCH, 4.8f, 16.5f, 5.0f),
        WoodlandProp(WoodlandPropKind.ROCKS, -6.6f, -6.4f, 1.01f),
        WoodlandProp(WoodlandPropKind.ROCKS, 6.0f, -7.7f, 1.17f),
        WoodlandProp(WoodlandPropKind.ROCKS, -9.7f, 2.1f, .89f),
        WoodlandProp(WoodlandPropKind.WALL, -4.3f, 9.8f, .68f),
        WoodlandProp(WoodlandPropKind.WALL, 3.3f, 10.4f, .71f),
        WoodlandProp(WoodlandPropKind.WALL, 6.0f, 10.7f, .66f),
    )

    private val streamCenter = listOf(
        9.1f to -26f, 9.0f to -15f, 10.8f to -10f, 10.7f to -5f,
        9.1f to -1.6f, 8.8f to 2f, 10.0f to 6f, 10.7f to 11f, 9.4f to 16f, 10.1f to 27f,
    )

    fun stream(halfWidth: Float) = streamCenter.map { (x, z) -> WoodlandPoint(x - halfWidth, 0f, z) } +
        streamCenter.asReversed().map { (x, z) -> WoodlandPoint(x + halfWidth, 0f, z) }

    // One full ring. The two distant ridgelines and their lighting use world bearings.
    fun ridge(layer: Int): List<WoodlandPoint> = List(96) { index ->
        val a = (2 * PI * index / 96).toFloat()
        val radius = if (layer == 0) 100f else 69f
        val y = (if (layer == 0) 13.9f else 9.1f) +
            2.7f * sin(a * 3 + layer) + 1.8f * cos(a * 5 + .8f) + .72f * sin(a * 13)
        WoodlandPoint(radius * sin(a), y, radius * cos(a))
    }

    val wide = WoodlandCamera.lookAt(WoodlandPoint(-2f, 4.1f, 10.1f), WoodlandPoint(.05f, .88f, 0f), 65f)
    private const val qteDistance = 4.16f
    private val reverse = WoodlandCamera.lookAt(
        WoodlandPoint(playerMark.x + qteDistance * sin(wide.yaw), 1.70f,
            playerMark.z - qteDistance * cos(wide.yaw)),
        playerMark.copy(y = 1.29f), 68f,
    )
    private val impact = WoodlandCamera.lookAt(
        WoodlandPoint(.96f, 2.21f, 1.97f), opponentMark.copy(y = 1.08f), 57f,
    )

    fun shotAt(cursor: Long, window: ReplayChargeCameraWindow?): WoodlandShot {
        if (window == null || window.attackingSide != "PLAYER" ||
            cursor !in window.startedAtNanos until window.clearAtNanos) return WoodlandShot(wide)

        val strikeFrom = (if (window.sourceReviewed) window.panAtNanos else window.releaseAtNanos)
            .coerceIn(window.startedAtNanos, window.recipientFramedAtNanos)
        if (cursor < strikeFrom) {
            val framedAt = window.attackerFramedAtNanos.coerceIn(window.startedAtNanos, strikeFrom)
            val amount = ease(cursor, window.startedAtNanos, framedAt)
            return WoodlandShot(wide.toward(reverse, amount), WoodlandShotPhase.PREPARATION)
        }
        if (cursor < window.recipientFramedAtNanos) {
            val start = if (strikeFrom > window.startedAtNanos) reverse else wide
            return WoodlandShot(start.toward(impact, ease(cursor, strikeFrom, window.recipientFramedAtNanos)),
                WoodlandShotPhase.FLIGHT)
        }
        if (cursor < window.returnAtNanos) return WoodlandShot(impact, WoodlandShotPhase.IMPACT)
        return WoodlandShot(impact.toward(wide, ease(cursor, window.returnAtNanos, window.clearAtNanos)),
            WoodlandShotPhase.RETURN)
    }

    fun orbit(degrees: Float): WoodlandCamera {
        val angle = (degrees % 360f) * (PI / 180).toFloat()
        return WoodlandCamera.lookAt(WoodlandPoint(11.6f * sin(angle), 3.9f, 11.6f * cos(angle)),
            WoodlandPoint(0f, .75f, 0f), 68f)
    }

    private fun ease(cursor: Long, from: Long, to: Long): Float {
        val t = ((cursor - from).toDouble() / (to - from).coerceAtLeast(1L)).toFloat().coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

internal enum class WoodlandShotPhase { WIDE, PREPARATION, FLIGHT, IMPACT, RETURN }
internal data class WoodlandShot(val camera: WoodlandCamera, val phase: WoodlandShotPhase = WoodlandShotPhase.WIDE) {
    val movingCharge get() = phase != WoodlandShotPhase.WIDE
}
internal enum class WoodlandPropKind { OAK, BIRCH, ROCKS, WALL }
internal data class WoodlandProp(val kind: WoodlandPropKind, val x: Float, val z: Float, val height: Float)

internal data class WoodlandPoint(val x: Float, val y: Float, val z: Float) {
    fun toward(other: WoodlandPoint, t: Float) = WoodlandPoint(
        x + (other.x - x) * t, y + (other.y - y) * t, z + (other.z - z) * t,
    )
}

internal data class WoodlandCamera(val eye: WoodlandPoint, val yaw: Float, val pitch: Float, val fov: Float) {
    fun toward(other: WoodlandCamera, t: Float): WoodlandCamera {
        if (t <= 0f) return this
        if (t >= 1f) return other
        val turn = other.yaw - yaw
        return WoodlandCamera(eye.toward(other.eye, t), yaw + atan2(sin(turn), cos(turn)) * t,
            pitch + (other.pitch - pitch) * t, fov + (other.fov - fov) * t)
    }

    companion object {
        fun lookAt(eye: WoodlandPoint, aim: WoodlandPoint, fov: Float): WoodlandCamera {
            val x = aim.x - eye.x
            val z = aim.z - eye.z
            return WoodlandCamera(eye, atan2(x, -z), atan2(aim.y - eye.y, hypot(x, z)), fov)
        }
    }
}

internal data class WoodlandScreenPoint(val x: Float, val y: Float, val unit: Float)

internal class WoodlandProjection(val camera: WoodlandCamera, val width: Float, val height: Float) {
    private val yawSin = sin(camera.yaw)
    private val yawCos = cos(camera.yaw)
    private val pitchSin = sin(camera.pitch)
    private val pitchCos = cos(camera.pitch)
    private val focal = minOf(width, height * 1.9f) / (2f * tan(camera.fov * (PI / 360).toFloat()))

    fun position(point: WoodlandPoint): WoodlandPoint {
        val x = point.x - camera.eye.x
        val y = point.y - camera.eye.y
        val z = point.z - camera.eye.z
        val along = x * yawSin - z * yawCos
        return WoodlandPoint(x * yawCos + z * yawSin, y * pitchCos - along * pitchSin,
            along * pitchCos + y * pitchSin)
    }

    fun project(point: WoodlandPoint): WoodlandScreenPoint? =
        position(point).takeIf { it.z >= NEAR }?.let(::screen)

    /** Clip the court before drawing so a camera at its edge never submits enormous paths. */
    fun polygon(points: List<WoodlandPoint>): List<WoodlandScreenPoint> {
        if (points.isEmpty()) return emptyList()
        val cameraPoints = points.map(::position)
        val projected = buildList {
            var previous = cameraPoints.last()
            for (next in cameraPoints) {
                if ((previous.z >= NEAR) != (next.z >= NEAR)) {
                    val t = (NEAR - previous.z) / (next.z - previous.z)
                    add(screen(previous.toward(next, t).copy(z = NEAR)))
                }
                if (next.z >= NEAR) add(screen(next))
                previous = next
            }
        }
        // Keep the inserted edges outside the visible stroke.
        return projected.clipped { it.x + PAD }.clipped { width + PAD - it.x }
            .clipped { it.y + PAD }.clipped { height + PAD - it.y }
    }

    private inline fun List<WoodlandScreenPoint>.clipped(distance: (WoodlandScreenPoint) -> Float):
        List<WoodlandScreenPoint> {
        if (isEmpty()) return this
        return buildList {
            var previous = this@clipped.last()
            var previousDistance = distance(previous)
            for (next in this@clipped) {
                val nextDistance = distance(next)
                if ((previousDistance >= 0f) != (nextDistance >= 0f)) {
                    val t = previousDistance / (previousDistance - nextDistance)
                    add(WoodlandScreenPoint(previous.x + (next.x - previous.x) * t,
                        previous.y + (next.y - previous.y) * t, previous.unit))
                }
                if (nextDistance >= 0f) add(next)
                previous = next
                previousDistance = nextDistance
            }
        }
    }

    private fun screen(point: WoodlandPoint): WoodlandScreenPoint {
        val unit = focal / point.z
        return WoodlandScreenPoint(width / 2f + point.x * unit, height / 2f - point.y * unit, unit)
    }

    private companion object {
        const val NEAR = .20f
        const val PAD = 4f
    }
}
