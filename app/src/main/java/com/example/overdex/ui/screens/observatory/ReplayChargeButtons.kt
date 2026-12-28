package com.example.overdex.ui.screens.observatory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.overdex.battle.replay.ReplayChargeMeter
import com.example.overdex.battle.replay.ReplayChargedMoveSlot
import com.example.overdex.battle.replay.ReplayEnergyState
import com.example.overdex.ui.components.PokemonTypeIcon

/** Read-only GO-style charge buttons; fill uses the same approximate ledger as the badge. */
@Composable
internal fun ReplayChargeButtons(moves: List<ReplayChargedMoveSlot>, energy: ReplayEnergyState?, modifier: Modifier = Modifier) {
    val slots = if (moves.size == 1 && moves.single().slot == 1) listOf(1) else listOf(1, 2)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
        slots.forEach { slot ->
            val move = moves.firstOrNull { it.slot == slot }
            val meter = ReplayChargeMeter.from(move?.energyCost, energy)
            val ready = meter != null && meter.minimumReady > 0
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {
                contentDescription = "Player charged move $slot: ${move?.moveName ?: "not recorded"}"
                stateDescription = when {
                    move?.energyCost == null || move.energyCost <= 0 -> "Energy requirement unknown"
                    energy == null || meter == null -> "Energy unknown, cost ${move.energyCost}"
                    else -> "Estimated energy ${energy.balanceLabel}, cost ${move.energyCost}, ${meter.readyLabel}"
                }
            }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(52.dp).testTag("replay-charge-icon-$slot").clip(CircleShape)
                    .background(Color(0xB812211C))
                    .border(if (ready) 2.dp else 1.dp,
                        if (ready) Color.White else Color(0xFF8AA499), CircleShape),
                    contentAlignment = Alignment.Center) {
                    meter?.fillLayers?.forEachIndexed { index, fill ->
                        if (fill > 0f) {
                            val color = move?.type?.color ?: Color.LightGray
                            val layerColor = if (index == 0) color.copy(alpha = .45f)
                                else lerp(color, Color.Black, .38f + .09f * index.coerceAtMost(4)).copy(alpha = .82f)
                            Box(Modifier.fillMaxWidth().fillMaxHeight(fill).align(Alignment.BottomCenter)
                                .background(layerColor))
                        }
                    }
                    move?.type?.let { PokemonTypeIcon(it, Modifier.size(34.dp)) }
                        ?: Text("?", color = Color(0xFF8AA499), fontSize = 28.sp)
                }
                Text(move?.moveName ?: "—", color = Color(0xFFDBEDE4), fontSize = 11.sp,
                    textAlign = TextAlign.Center, minLines = 2, maxLines = 2, lineHeight = 13.sp,
                    modifier = Modifier.widthIn(max = 132.dp).padding(top = 4.dp))
                // Bottom-aligned controls must reserve the same height even before readiness is known.
                Text(
                    text = if (meter != null && meter.maximumReady > 0) meter.readyLabel else " ",
                    color = Color(0xFFDBEDE4), fontSize = 10.sp, minLines = 1, maxLines = 1,
                )
            }
        }
    }
}
