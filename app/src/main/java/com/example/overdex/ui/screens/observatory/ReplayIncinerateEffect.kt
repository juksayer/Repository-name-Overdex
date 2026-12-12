package com.example.overdex.ui.screens.observatory

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** An original flame drawn in the same camera plane as the receiving sprite. */
@Composable
internal fun ReplayIncinerateEffect(
    side: String,
    travel: Float,
    fade: Float,
    originX: Dp,
    originY: Dp,
    targetX: Dp,
    targetY: Dp,
    targetSize: Dp,
) {
    Canvas(Modifier.fillMaxSize().semantics {
        contentDescription = "$side Incinerate projectile"
        stateDescription = if (travel < 1f) "In flight" else "Fire at recipient"
    }) {
        val origin = center + Offset(originX.toPx(), originY.toPx())
        val target = center + Offset(targetX.toPx(), targetY.toPx())
        val position = origin + (target - origin) * travel - Offset(0f, 8.dp.toPx() * sin(travel * Math.PI).toFloat())
        val size = targetSize.toPx()
        val opacity = 1f - fade * fade
        val spread = size * (.14f + .13f * travel - .09f * fade)
        val radius = size * (.12f + .07f * travel - .11f * fade)
        for (index in 0 until 9) {
            val angle = index * 2.4f + fade * 1.2f
            val distance = spread * (.38f + .16f * (index % 5))
            val ember = position + Offset(
                cos(angle) * distance,
                sin(angle) * distance * .60f - fade * size * (.11f + .03f * (index % 4)),
            )
            val emberRadius = radius * (.65f + .12f * (index % 4))
            drawCircle(Brush.radialGradient(
                0f to Color(0xFFFFEDAD).copy(alpha = .92f * opacity),
                .37f to Color(0xFFFFB629).copy(alpha = .91f * opacity),
                .72f to Color(0xFFE94A14).copy(alpha = .77f * opacity),
                1f to Color(0xFFE94A14).copy(alpha = 0f),
                center = ember, radius = emberRadius,
            ), emberRadius, ember)
        }
    }
}
