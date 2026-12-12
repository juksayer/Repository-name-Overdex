package com.example.overdex.ui.screens.observatory

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.overdex.battle.archive.MatchSummary
import com.example.overdex.battle.replay.MatchHistoryFinish
import com.example.overdex.battle.replay.MatchHistoryFinishSide
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.model.BinderLeague
import com.example.overdex.model.BinderRules
import com.example.overdex.model.OwnedPokemon
import com.example.overdex.model.Pokemon
import com.example.overdex.ui.components.TerminalText
import com.example.overdex.ui.theme.TerminalDimGreen
import com.example.overdex.ui.theme.TerminalGreen
import com.example.overdex.ui.theme.TerminalPurple

internal data class HistoryOpponent(val name: String, val teams: Int, val observedTeams: Int)

internal fun mostSeenOpponent(matches: List<MatchSummary>): HistoryOpponent? {
    val observed = matches.distinctBy { it.matchId }.filter { it.opponent.species.isNotEmpty() }
    return observed.flatMap { match ->
        match.opponent.species.filter(String::isNotBlank).distinctBy(::historyNameKey)
    }.groupBy(::historyNameKey).values.sortedWith(compareByDescending<List<String>> { it.size }
        .thenBy { it.first().lowercase() }).firstOrNull()?.let { HistoryOpponent(it.first(), it.size, observed.size) }
}

internal fun historyNameKey(value: String): String = value.lowercase(java.util.Locale.ROOT).filter(Char::isLetterOrDigit)

internal suspend fun historyPivot(
    opponentName: String,
    league: String?,
    currentTeam: List<String>,
    owned: List<OwnedPokemon>,
    byName: suspend (String) -> Pokemon?,
    byId: suspend (Int) -> Pokemon?,
): String? {
    val bracket = when (league) {
        "GREAT_LEAGUE" -> BinderLeague.GREAT
        "ULTRA_LEAGUE" -> BinderLeague.ULTRA
        "MASTER_LEAGUE" -> BinderLeague.MASTER
        else -> return null
    }
    val opponent = byName(opponentName)?.takeIf { historyNameKey(it.name) == historyNameKey(opponentName) } ?: return null
    if (opponent.types.isEmpty() || currentTeam.size != 3) return null
    val onTeam = currentTeam.mapTo(hashSetOf(), ::historyNameKey)
    val rules = BinderRules(league = bracket, minCp = 10)
    fun key(move: String?) = move?.let(::historyNameKey)
    val known = mutableMapOf<Int, Pokemon?>()
    for (card in owned) {
        if ((card.cp ?: 0) !in 10..(bracket.maxCp ?: Int.MAX_VALUE) || card.fastMove.isNullOrBlank()) continue
        // Use the exact form whenever the card supplies one; don't fall back to a different typing.
        val form = card.speciesName
        val species = if (form.isNullOrBlank()) known.getOrPut(card.speciesId) { byId(card.speciesId) }
            else byName(form)?.takeIf { historyNameKey(it.name) == historyNameKey(form) }
        species ?: continue
        if (!rules.accepts(card, species) || species.types.isEmpty() || historyNameKey(species.name) in onTeam) continue
        val moves = species.fastMoves.filter { key(it.name) == key(card.fastMove) } +
            species.chargedMoves.filter { key(it.name) in listOf(key(card.chargedMove1), key(card.chargedMove2)) }
        val best = moves.maxByOrNull { it.type.damageMultiplierAgainst(opponent.types) } ?: continue
        if (best.type.damageMultiplierAgainst(opponent.types) <= 1.0) continue
        // Conservative type screen, not a simulated matchup.
        if (opponent.types.any { it.damageMultiplierAgainst(species.types) > 1.0 }) continue
        return "${species.name} (${card.cp} CP): ${best.name} hits ${opponent.name} super effectively."
    }
    return null
}

internal fun shieldReview(summary: MatchSummary?, finish: MatchHistoryFinish?): String? {
    val result = summary?.result?.uppercase()?.replace('_', ' ') ?: return null
    if (result !in setOf("LOSS", "LOSE", "LOST", "DEFEAT", "GOOD EFFORT", "GOOD EFFORT!")) return null
    return when (finish?.player?.shields) {
        1, 2 -> "Shield review: last count was ${finish.player.shields}. Check whether spending one earlier would have helped."
        0 -> if (finish.spentEarlyAndFacedLaterCharge)
            "Shield review: both were gone by halfway and a later charge was recorded. Check whether holding one longer would have helped." else null
        else -> null
    }
}

@Composable
internal fun HistoryEnergyRow(finish: MatchHistoryFinish) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HistoryEnergySide("You", finish.player, Modifier.weight(1f))
        HistoryEnergySide("Opponent", finish.opponent, Modifier.weight(1f), right = true)
    }
}

@Composable
private fun HistoryEnergySide(label: String, side: MatchHistoryFinishSide, modifier: Modifier, right: Boolean = false) {
    val context = LocalContext.current
    val provider = remember(context) { LocalSpriteProvider(context.assets) }
    Column(modifier, horizontalAlignment = if (right) Alignment.End else Alignment.Start) {
        TerminalText("$label · ${side.energy?.let(::rangeLabel) ?: "Not observed"}", fontSize = 10.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            side.survivors.forEach { member ->
                Column(Modifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val url = remember(member.speciesId, member.speciesName) {
                        member.speciesId?.let { provider.getReplaySpriteUrl(it, member.speciesName, false) }
                    }
                    val energy = member.energy?.balanceLabel ?: "Not observed"
                    if (!url.isNullOrBlank()) AsyncImage(url, "${member.speciesName}, energy $energy", Modifier.size(26.dp))
                    else TerminalText("?", fontSize = 11.sp, modifier = Modifier.semantics { contentDescription = "${member.speciesName}: sprite unavailable" })
                    TerminalText(member.energy?.balanceLabel ?: "?", color = TerminalDimGreen, fontSize = 9.sp)
                }
            }
        }
    }
}
private fun rangeLabel(range: IntRange): String =
    if (range.first == range.last) "${range.first}" else "${range.first}–${range.last}"

@Composable
internal fun MatchHistoryTrends(
    finishes: List<MatchHistoryFinish?>,
    summaries: List<MatchSummary>,
    opponent: HistoryOpponent?,
    pivot: String?,
    preparing: Boolean,
    scroll: ScrollState,
    modifier: Modifier = Modifier,
) {
    Column(modifier.verticalScroll(scroll).padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TerminalText("${summaries.size} RECENT MATCHES · OLD → NEW", color = TerminalPurple, fontSize = 11.sp)
        TerminalText(if (preparing) "Reading saved evidence…" else "Last supported counts. HP and energy are estimates; gaps are unknown.",
            color = TerminalDimGreen, fontSize = 10.sp)
        HistoryTrend("Pokémon remaining", 3f, finishes.map { it?.player?.remaining?.toFloat()?.let(::singlePoint) },
            finishes.map { it?.opponent?.remaining?.toFloat()?.let(::singlePoint) })
        HistoryTrend("Your HP · full-bar equivalents", 3f, finishes.map { it?.player?.hpInFullBars?.let(::singlePoint) })
        HistoryTrend("Your shields remaining", 2f, finishes.map { it?.player?.shields?.toFloat()?.let(::singlePoint) })
        HistoryTrend("Energy left · units", 300f, finishes.map { it?.player?.energy?.let(::energyPoint) },
            finishes.map { it?.opponent?.energy?.let(::energyPoint) })
        TerminalText("Green: you · purple: opponent", color = TerminalDimGreen, fontSize = 10.sp)
        opponent?.let {
            TerminalText("Most seen: ${it.name} · ${it.teams}/${it.observedTeams} observed teams", fontSize = 11.sp)
        }
        pivot?.let { TerminalText("Binder pivot idea: $it Check cup eligibility and other coverage.", fontSize = 11.sp) }
        summaries.asReversed().zip(finishes.asReversed()).firstNotNullOfOrNull { (summary, finish) ->
            shieldReview(summary, finish)
        }?.let { TerminalText(it, fontSize = 11.sp) }
    }
}

private data class HistoryPoint(val low: Float, val high: Float)
private fun singlePoint(value: Float) = HistoryPoint(value, value)
private fun energyPoint(range: IntRange) = HistoryPoint(range.first.toFloat(), range.last.toFloat())

@Composable
private fun HistoryTrend(title: String, max: Float, player: List<HistoryPoint?>, opponent: List<HistoryPoint?> = emptyList()) {
    TerminalText("$title · 0–${max.toInt()}", fontSize = 11.sp)
    fun describe(series: List<HistoryPoint?>) = series.joinToString(", ") {
        if (it == null) "not observed" else if (it.low == it.high) "${it.low}" else "${it.low} to ${it.high}"
    }
    Canvas(Modifier.fillMaxWidth().height(28.dp).semantics {
        contentDescription = "$title. You: ${describe(player)}." +
            if (opponent.isEmpty()) "" else " Opponent: ${describe(opponent)}."
    }) {
        val bottom = size.height - 2.dp.toPx()
        val inset = 4.dp.toPx()
        val width = (size.width - inset * 2).coerceAtLeast(1f)
        val count = player.size.coerceAtLeast(1)
        drawLine(TerminalDimGreen, Offset(0f, bottom), Offset(size.width, bottom), 1.dp.toPx())
        fun drawSeries(values: List<HistoryPoint?>, color: Color, offset: Float) {
            values.forEachIndexed { i, point ->
                if (point == null) return@forEachIndexed
                val x = inset + (i + .5f) * width / count + offset
                fun y(n: Float) = bottom - n.coerceIn(0f, max) / max * (bottom - 2.dp.toPx())
                if (point.low != point.high) drawLine(color, Offset(x, y(point.low)), Offset(x, y(point.high)), 2.dp.toPx())
                drawCircle(color, 1.6.dp.toPx(), Offset(x, y(point.low)))
            }
        }
        drawSeries(player, TerminalGreen, if (opponent.isEmpty()) 0f else -1.5.dp.toPx())
        drawSeries(opponent, TerminalPurple, 1.5.dp.toPx())
    }
}
