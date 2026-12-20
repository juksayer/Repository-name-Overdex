package com.example.overdex.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.overdex.battle.history.HpTravelLookup
import com.example.overdex.battle.history.HpTravelPoint
import com.example.overdex.ui.screens.PokemonDetailNavItem.HpBarTravelEndpoint
import com.example.overdex.ui.theme.TerminalGreen

@Composable
internal fun PokemonHpTravelSection(
    lookup: HpTravelLookup?,
    failed: Boolean,
    selectedEndpoint: HpBarTravelEndpoint?,
    focus: (HpBarTravelEndpoint) -> Modifier,
    onOpen: (HpBarTravelEndpoint) -> Unit,
) {
    if (lookup == null) {
        TravelText(if (failed) "Could not read saved match evidence." else "Reading saved match evidence…")
        return
    }
    TravelText("Centers in captured pixels (x, y from top left). Each maximum measures travel during a single appearance. These observations do not limit live tracking.")
    if (lookup.unreadableArchives > 0) TravelText("${lookup.unreadableArchives} saved match file(s) could not be read.")
    listOf("PLAYER" to "Player side", "OPPONENT" to "Opponent side").forEach { (side, label) ->
        Text(label, color = TerminalGreen, style = MaterialTheme.typography.titleSmall)
        val profiles = lookup.profiles.filter { it.key.side == side }
        if (profiles.isEmpty()) TravelText("Not observed")
        profiles.forEach { profile ->
            val key = profile.key
            Column(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 8.dp)) {
                Text(key.variant, color = TerminalGreen, style = MaterialTheme.typography.labelLarge)
                val phase = if (key.chargedImpact) "Charge impact" else "Other reads · phase not verified"
                TravelText("${key.width} × ${key.height} · $phase")
                val setup = key.crop?.let { (left, top, right, bottom) ->
                    "HP region ($left, $top)–($right, $bottom)"
                } ?: "Setup not verified · match ${key.unverifiedSetupMatch.orEmpty().take(8)}"
                TravelText(setup)
                val highest = HpBarTravelEndpoint(key, true, profile.high)
                val lowest = HpBarTravelEndpoint(key, false, profile.low)
                for (endpoint in listOf(highest, lowest)) {
                    val label = if (endpoint.highest) "Highest" else "Lowest"
                    BiographyRow("$label ${position(endpoint.point)} · Replay", selectedEndpoint == endpoint,
                        onClick = { onOpen(endpoint) }, modifier = focus(endpoint))
                }
                val travel = profile.greatestTravel?.let { "${pixels(it.distance2)} px" } ?: "Not observed"
                TravelText("Max vertical travel · $travel · ${profile.samples} reads in ${profile.matches} match(es)")
                profile.horizontal?.let { x ->
                    val span = x.greatestSpan2?.let { "${pixels(it)} px" } ?: "Not observed"
                    TravelText("Max horizontal travel · $span · ${x.samples} reads")
                    TravelText("Center X ${pixels(x.minCenterX2)}–${pixels(x.maxCenterX2)} · Full bar X ${x.minBarLeft}–${x.maxBarRight}")
                }
            }
        }
    }
}

@Composable
private fun TravelText(text: String) {
    Text(text, color = TerminalGreen.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
}

private fun position(point: HpTravelPoint) = "(${pixels(point.centerX2)}, ${pixels(point.centerY2)})"
private fun pixels(doubled: Int) = if (doubled % 2 == 0) "${doubled / 2}" else "${doubled / 2}.5"
