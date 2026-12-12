package com.example.overdex.ui.screens.observatory

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.overdex.R
import com.example.overdex.battle.replay.ReplayProtectShield
import com.example.overdex.battle.replay.ReplayReviewedShieldPlane
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The projectile and the center cell use the same point on the defender's forward edge. */
internal fun shieldCenterX(playerDefends: Boolean, halfWidth: Dp, playerSize: Dp, opponentFront: Dp): Dp =
    if (playerDefends) -halfWidth + playerSize * .32f else opponentFront - playerSize * .08f

// About 30% larger than the old .69 scale, with a ceiling for shallow CRTs.
internal fun replayProtectShieldSize(spriteSize: Dp, stageHeight: Dp): Dp =
    minOf(spriteSize * .90f, stageHeight * .76f)

@Composable
internal fun ProtectShieldGraphic(shield: ReplayProtectShield, modifier: Modifier = Modifier) {
    val elapsed = shield.nanosSinceImpact
    val fade = 1f - ((elapsed - shield.fadeDelayNanos).toFloat() / shield.fadeNanos).coerceIn(0f, 1f)
    val vertices = remember { List(6) { i ->
        val angle = PI * i / 3
        Offset(cos(angle).toFloat(), sin(angle).toFloat())
    } }
    val fill = if (shield.reviewedSpentColor) Color(0xFFF45139) else Color(0xFFAC63DC)
    val outline = if (shield.reviewedSpentColor) Color(0xFFFFB985) else Color(0xFFF4CBFF)
    val label = if (shield.defendingSide == "PLAYER") "Player Protect Shield" else "Opponent Protect Shield"
    Box(modifier.alpha(fade).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 5.7f
            val radiusX = if (shield.reviewedBounds == null) radius else size.width / 5f
            val radiusY = if (shield.reviewedBounds == null) radius else size.height / 5f
            for (cell in -1..5) {
                val angle = PI * (cell + .5) / 3
                val origin = if (cell < 0) center else center +
                    Offset(cos(angle).toFloat() * radiusX, sin(angle).toFloat() * radiusY) * 1.732f
                val path = Path()
                vertices.forEachIndexed { i, point ->
                    val p = origin + Offset(point.x * radiusX, point.y * radiusY) * .95f
                    if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                }
                path.close()
                val peak = if (cell < 0) 0L else 65_000_000L
                val flash = if (elapsed < 0) 0f else (1f - abs(elapsed - peak) / 120_000_000f).coerceIn(0f, 1f)
                val plane = shield.reviewedPlane
                if (plane == null) {
                    if (!shield.reviewedWireframe) drawPath(path, fill.copy(alpha = .30f + .42f * flash))
                    drawPath(path, outline, style = Stroke(1.4.dp.toPx()))
                    if (flash > 0 && !shield.reviewedWireframe) drawPath(path, Color.White.copy(alpha = flash * .75f))
                } else {
                    val cyanShare = if (plane == ReplayReviewedShieldPlane.WIDE)
                        ((origin.y / size.height - .42f) / .40f).coerceIn(0f, 1f) else 0f
                    val color = lerp(Color(0xFFF15AD9), Color(0xFF23CFF2), cyanShare)
                    if (!shield.reviewedWireframe) drawPath(path, color.copy(alpha = .53f))
                    drawPath(path, lerp(color, Color.White, .48f).copy(alpha = if (shield.reviewedWireframe) .60f else .88f),
                        style = Stroke((if (shield.reviewedWireframe) .8f else 1.4f).dp.toPx()))
                }
            }
        }
        if (shield.reviewedPlane == null || !shield.reviewedWireframe) {
            val centerSize = if (shield.reviewedPlane == null) .34f else .18f
            Image(painterResource(R.drawable.droidball), contentDescription = null,
                Modifier.fillMaxSize(centerSize).alpha(if (shield.reviewedWireframe) .25f else 1f))
        }
    }
}
