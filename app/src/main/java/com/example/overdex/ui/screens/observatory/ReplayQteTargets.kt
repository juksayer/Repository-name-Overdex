package com.example.overdex.ui.screens.observatory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import com.example.overdex.battle.replay.ReplayReviewedQteFrame
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.components.getOverdexIconForType
import java.util.Locale

/** The reviewed targets are positioned in the clipped viewport, above the moving battle camera. */
@Composable
internal fun ReplayQteTargets(frame: ReplayReviewedQteFrame, width: Dp, height: Dp, modifier: Modifier) {
    val typeName = frame.type.name.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
    val disc = if (frame.type == PokemonType.DRAGON) Color(0xFF176BB0)
        else lerp(frame.type.color, Color(0xFF101D2A), .45f)
    val rim = if (frame.type == PokemonType.DRAGON) Color(0xFFB7E5FC) else Color.White.copy(alpha = .8f)
    val glyph = getOverdexIconForType(frame.type)
    Box(
        modifier.testTag("replay-reviewed-qte").semantics {
            contentDescription = "$typeName charged-move targets"
            stateDescription = "${frame.bubbles.size} visible targets"
        },
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        frame.bubbles.forEachIndexed { index, bubble ->
            val diameter = width * bubble.diameter
            val radius = diameter / 2
            Box(
                Modifier.absoluteOffset(x = width * bubble.x - radius, y = height * bubble.y - radius)
                    .size(diameter)
                    .testTag("replay-reviewed-qte-bubble-$index")
                    .graphicsLayer { alpha = bubble.opacity }
                    .background(disc, CircleShape)
                    .border(diameter * .045f, rim, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(glyph, contentDescription = null, tint = Color.White, modifier = Modifier.size(diameter * .59f))
            }
        }
    }
}
