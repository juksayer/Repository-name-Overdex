package com.example.overdex.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import coil.compose.AsyncImage
import com.example.overdex.data.LocalSpriteProvider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.overdex.battle.forecast.OpponentEnergyEstimate
import com.example.overdex.battle.BattleSpeciesDisplay
import com.example.overdex.battle.observation.DroidballOverlayPresentation
import kotlinx.coroutines.delay

/** Speculative energy stays labeled; resources remain in the native badge location. */
@Composable
internal fun OpponentHudStatus(estimate: OpponentEnergyEstimate?) {
    val credit by DroidballOverlayPresentation.finishingCredit.collectAsState()
    val switch by DroidballOverlayPresentation.saferSwitchHint.collectAsState()
    val pool by DroidballOverlayPresentation.activeOpponentMovePossibilities.collectAsState()
    val chargeProtected by DroidballOverlayPresentation.chargeTextProtected.collectAsState()
    val safer = switch?.takeIf { !chargeProtected && it.against == pool?.speciesName }
    val current = credit
    var showCredit by remember(current) { mutableStateOf(current != null && System.nanoTime() < current.showUntilNanos) }
    LaunchedEffect(current) {
        if (current != null) {
            delay(((current.showUntilNanos - System.nanoTime()) / 1_000_000L).coerceAtLeast(0L))
            showCredit = false
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically) {
        if (current != null && showCredit) {
            val hit = current.decision
            Text("${BattleSpeciesDisplay.name(hit.attackerSpeciesName)} · ${hit.moveName} KO’d ${BattleSpeciesDisplay.name(hit.recipientSpeciesName)}",
                color = Color.White, fontSize = 11.sp, lineHeight = 13.sp,
                modifier = Modifier.background(Color(0xDC141918)).padding(horizontal = 3.dp))
        } else {
            if (safer != null && safer.cells.isEmpty()) {
                val name = BattleSpeciesDisplay.name(safer.speciesName)
                val note = if (safer.cardConflict) " · check cards" else ""
                Text("Safer switch: $name$note",
                    color = Color(0xFFD9FFBB), fontSize = 9.sp, lineHeight = 11.sp,
                    modifier = Modifier.weight(1f, fill = false).testTag("safer-switch-name"))
            } else if (safer != null) {
                Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    safer.cells.forEachIndexed { index, cell ->
                        val position = if (safer.cells.size == 2) {
                            if (index == 0) "Top" else "Bottom"
                        } else null
                        val name = BattleSpeciesDisplay.name(cell.speciesName)
                        val recommended = cell.speciesName == safer.speciesName
                        val assets = LocalContext.current.assets
                        val sprite = remember(assets, cell.speciesId) {
                            cell.speciesId?.let { LocalSpriteProvider(assets).getSpriteUrl(it) }
                        }
                        val shape = RoundedCornerShape(4.dp)
                        Row(Modifier.weight(1f, fill = false)
                            .testTag(if (recommended) "recommended-player-bench" else "player-bench")
                            .background(if (recommended) Color(0xE0233B2A) else Color(0xB0232F34), shape)
                            .border(1.dp, if (recommended) Color(0xFFBDFF91) else Color(0x773D5660), shape)
                            .padding(horizontal = 3.dp, vertical = 2.dp)
                            .semantics {
                                contentDescription = if (recommended)
                                    "${position?.let { "$it bench card. " }.orEmpty()}Safer defensive typing: $name. Switch availability estimated from the battle."
                                else "${position?.let { "$it bench card. " }.orEmpty()}Inactive player Pokémon: $name"
                            },
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (!sprite.isNullOrBlank()) AsyncImage(sprite, null, Modifier.size(13.dp), contentScale = ContentScale.Fit)
                            val label = if (recommended) "Safer switch: $name" else name
                            Text(position?.let { "$it · $label" } ?: label,
                                color = if (recommended) Color(0xFFD9FFBB) else Color.White,
                                fontSize = 9.sp, lineHeight = 11.sp)
                        }
                    }
                }
            }
            if (estimate != null) Text("≈${estimate.energy} E", fontSize = 8.sp, lineHeight = 10.sp,
                style = TextStyle(shadow = BattleHudBadgeStyle.textShadow(LocalDensity.current)),
                fontFamily = FontFamily.Monospace, color = Color(0xFF275F6D),
                modifier = Modifier.padding(end = 4.dp).semantics {
                    contentDescription = "Estimated energy ${estimate.energy}, assuming ${estimate.assumedMoveName}; " +
                        "${estimate.expectedUses} expected uses, ${estimate.observedUses} observed; " +
                        "${if (estimate.paused) "clock paused" else "perfect active play"}" +
                        if (estimate.unexplainedSpend > 0) "; ${estimate.unexplainedSpend} energy unaccounted for" else ""
                })
        }
    }
}
