package com.example.overdex.ui.screens.observatory

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.overdex.battle.archive.ArchiveDirectoryManager
import com.example.overdex.battle.archive.summarize
import com.example.overdex.battle.history.BattleRecordStore
import com.example.overdex.battle.replay.MatchHistoryFinish
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.model.OwnedPokemon
import com.example.overdex.model.Pokemon
import com.example.overdex.ui.components.TerminalHeader
import com.example.overdex.ui.components.TerminalPathIndicator
import com.example.overdex.ui.components.TerminalScreen
import com.example.overdex.ui.components.TerminalText
import com.example.overdex.ui.theme.TerminalDimGreen
import com.example.overdex.ui.theme.TerminalGreen
import com.example.overdex.ui.theme.TerminalPurple
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MatchArchiveDirectoryScreen(
    archiveDirectoryManager: ArchiveDirectoryManager,
    onBack: () -> Unit,
    onOpenArchive: (Uri) -> Unit,
    isLoading: Boolean = false,
    onUp: (() -> Unit) -> Unit = {},
    onDown: (() -> Unit) -> Unit = {},
    onA: (() -> Unit) -> Unit = {},
    onB: (() -> Unit) -> Unit = {},
    onLcdUpdate: (String?, String?) -> Unit = { _, _ -> },
    onLcdContentUpdate: ((@Composable () -> Unit)?) -> Unit = {},
    replaySelection: Boolean = false,
    onLeft: (() -> Unit) -> Unit = {},
    onRight: (() -> Unit) -> Unit = {},
    ownedPokemon: List<OwnedPokemon> = emptyList(),
    speciesByName: suspend (String) -> Pokemon? = { null },
    speciesById: suspend (Int) -> Pokemon? = { null },
) {
    val title = if (replaySelection) "MATCH REPLAY" else "MATCH HISTORY"
    val context = LocalContext.current
    val reader = remember(context) { BattleRecordStore(context.applicationContext) }
    var selectedUri by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedMatchId by rememberSaveable { mutableStateOf<String?>(null) }
    var userSelected by rememberSaveable { mutableStateOf(selectedUri != null || selectedMatchId != null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var initialLoading by remember { mutableStateOf(true) }
    var matches by remember { mutableStateOf(emptyList<MatchHistoryItem>()) }
    val listState = rememberLazyListState()
    var action by rememberSaveable { mutableStateOf("open") }
    var showTrends by rememberSaveable { mutableStateOf(false) }
    var trendLimit by rememberSaveable { mutableIntStateOf(10) }
    val trendScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val trendScrollStep = with(LocalDensity.current) { 80.dp.toPx() }
    val finishes = remember { mutableStateMapOf<MatchHistoryItem, MatchHistoryFinish?>() }
    val latestBack by rememberUpdatedState(onBack)
    val latestOpen by rememberUpdatedState(onOpenArchive)

    // Internal publication/recovery may finish while History remains open. Cache
    // unchanged metadata, read only references on I/O, and never decode a crop.
    LaunchedEffect(archiveDirectoryManager, reader) {
        val failures = mutableMapOf<String, Pair<ArchiveDirectoryManager.ArchiveEntry, MatchHistoryItem>>()
        while (isActive) {
            try {
                val entries = withContext(Dispatchers.IO) {
                    archiveDirectoryManager.listArchives().filter { isSavedMatchHistoryArchive(it.name) }
                }
                val items = linkedMapOf<String, MatchHistoryItem>()
                fun publish() {
                    val current = items.values.toList().distinctRecordedMatches().newestMatchFirst()
                    matches = current
                    selectedUri = if (userSelected) selectedMatchHistoryUri(current, selectedUri, selectedMatchId)
                        else current.firstOrNull()?.sourceUri
                    selectedMatchId = current.firstOrNull { it.sourceUri == selectedUri }?.summary?.matchId
                    initialLoading = false
                }
                // Show matching in-memory summaries immediately, then add uncached
                // archives one at a time; a slow archive cannot hide earlier rows.
                entries.forEach { entry ->
                    val uri = entry.uri.toString()
                    val cached = MatchHistorySummaryCache.get(uri, entry.byteCount, entry.lastModified)
                        ?: failures[uri]?.takeIf { it.first == entry }?.second
                    cached?.let { items[uri] = it }
                }
                failures.keys.retainAll(entries.mapTo(hashSetOf()) { it.uri.toString() })
                if (items.isNotEmpty() || entries.isEmpty()) publish()
                for (entry in entries) {
                    ensureActive()
                    val uri = entry.uri.toString()
                    if (uri in items) continue
                    val item = withContext(Dispatchers.IO) {
                        try {
                            MatchHistoryItem(uri, entry.name, reader.readArchive(entry.uri).summarize(), revision = entry.lastModified to entry.byteCount)
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            MatchHistoryItem(uri, entry.name, null, error.message ?: "This recording could not be read.")
                        }
                    }
                    MatchHistorySummaryCache.put(uri, entry.byteCount, entry.lastModified, item)
                    if (item.readError != null) failures[uri] = entry to item else failures.remove(uri)
                    items[uri] = item
                    publish()
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                errorMessage = "Unable to read saved matches: ${error.message ?: "storage unavailable"}"
            } finally {
                initialLoading = false
            }
            delay(1_000L)
        }
    }

    val selectedIndex = matches.indexOfFirst { it.sourceUri == selectedUri }
    val selectedEntry = matches.getOrNull(selectedIndex)
    val busy = isLoading || initialLoading
    val canOpen = !busy && selectedEntry != null && (!replaySelection || selectedEntry.readError == null)
    val samples = remember(matches, trendLimit) { matches.filter { it.summary != null }.take(trendLimit).asReversed() }
    val targets = if (showTrends) samples else listOfNotNull(selectedEntry)
    if (!replaySelection) LaunchedEffect(targets) {
        if (!showTrends) delay(120L)
        for (entry in targets) {
            if (entry in finishes || entry.summary?.result == null) continue
            finishes[entry] = withContext(Dispatchers.IO) {
                try { MatchReplayModel(reader.readArchive(Uri.parse(entry.sourceUri))).historyFinish() }
                catch (error: CancellationException) { throw error }
                catch (_: Exception) { null }
            }
        }
        if (finishes.size > 80) finishes.keys.toList().filterNot(targets::contains).take(finishes.size - 80)
            .forEach { finishes.remove(it) }
    }
    val observedOpponent = remember(matches, showTrends) {
        if (showTrends) mostSeenOpponent(matches.mapNotNull { it.summary }) else null
    }
    val latestTeam = samples.lastOrNull()?.summary
    var pivot by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(observedOpponent, latestTeam, ownedPokemon) {
        pivot = null
        if (observedOpponent != null && latestTeam != null && ownedPokemon.isNotEmpty()) {
            pivot = withContext(Dispatchers.IO) {
                historyPivot(observedOpponent.name, latestTeam.observedLeague, latestTeam.player.species,
                    ownedPokemon, speciesByName, speciesById)
            }
        }
    }
    fun toggleTrends() {
        showTrends = !showTrends
        action = "open"
    }
    fun closeOrBack() { if (showTrends) toggleTrends() else latestBack() }
    fun changeWindow(by: Int) { trendLimit = (trendLimit + by).coerceIn(5, 25) }
    fun dateLabel(entry: MatchHistoryItem): String = entry.summary?.recordedAt?.let {
        SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.getDefault()).format(Date(it))
    } ?: "Date unavailable"
    fun teamLabel(species: List<String>?): String = species?.takeIf { it.isNotEmpty() }?.joinToString(" · ") ?: "Not observed"
    fun openSelected() {
        if (busy) return
        userSelected = true
        errorMessage = null
        val entry = selectedEntry ?: return
        if (entry.readError != null) {
            errorMessage = "Cannot open ${entry.archiveName}: ${entry.readError}"
        } else {
            try { latestOpen(Uri.parse(entry.sourceUri)) }
            catch (error: Exception) {
                errorMessage = "Cannot open this match: ${error.message ?: "recording unavailable"}"
            }
        }
    }

    LaunchedEffect(selectedUri, matches) {
        if (selectedIndex >= 0) {
            val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }
            if (selectedIndex !in visible) listState.scrollToItem(selectedIndex)
        }
    }
    LaunchedEffect(selectedEntry, busy, errorMessage) {
        onLcdUpdate(selectedEntry?.let(::dateLabel) ?: title,
            errorMessage ?: if (busy) "READING SAVED MATCHES…" else selectedEntry?.resultLabel ?: "NO SAVED MATCHES")
    }
    BackHandler { closeOrBack() }
    fun moveMatch(delta: Int) {
        if (busy || matches.isEmpty()) return
        val next = matches.getOrNull((selectedIndex + delta).coerceIn(0, matches.lastIndex)) ?: return
        userSelected = true
        selectedUri = next.sourceUri
        selectedMatchId = next.summary?.matchId
        errorMessage = null
        action = "open"
    }

    SideEffect {
        onUp { if (showTrends) scope.launch { trendScroll.animateScrollBy(-trendScrollStep) } else moveMatch(-1) }
        onDown { if (showTrends) scope.launch { trendScroll.animateScrollBy(trendScrollStep) } else moveMatch(1) }
        onLeft {
            if (showTrends) changeWindow(-5)
            else if (action == "back") action = "open"
            else if (!replaySelection && matches.isNotEmpty()) action = "trends"
        }
        onRight {
            if (showTrends) changeWindow(5)
            else action = if (action == "trends") "open" else "back"
        }
        onA {
            when {
                showTrends -> toggleTrends()
                action == "back" -> latestBack()
                action == "trends" -> toggleTrends()
                else -> openSelected()
            }
        }
        onB { closeOrBack() }
    }

    PublishMatchLcd(onLcdContentUpdate) {
        if (showTrends) {
            EventRail(entries = listOf(
                EventRailEntry("fewer", "−5 matches", EventRailMarker.Article, enabled = trendLimit > 5, activate = { changeWindow(-5) }),
                EventRailEntry("open", "MATCH LIST", EventRailMarker.Article, activate = ::toggleTrends),
                EventRailEntry("more", "+5 matches", EventRailMarker.Article, enabled = trendLimit < 25, activate = { changeWindow(5) }),
            ), selection = "open")
        } else {
            EventRail(
                entries = buildList {
                    if (!replaySelection && matches.isNotEmpty()) add(
                        EventRailEntry("trends", "TRENDS", EventRailMarker.Article, activate = ::toggleTrends))
                    add(EventRailEntry("open", if (replaySelection) "Play match" else "OPEN SUMMARY",
                        EventRailMarker.Replay, enabled = canOpen, activate = ::openSelected))
                    add(EventRailEntry("back", if (replaySelection) "Back" else "BACK",
                        EventRailMarker.Article, activate = { latestBack() }))
                },
                selection = action.takeIf { it != "open" || canOpen },
            )
        }
    }

    TerminalScreen {
        TerminalPathIndicator(path = if (replaySelection) "/battle/match_replay/" else "/battle/match_history/")
        Column(Modifier.fillMaxSize()) {
            TerminalHeader(text = title)
            TerminalText("SAVED MATCHES · NEWEST FIRST", color = TerminalPurple, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            if (showTrends) {
                MatchHistoryTrends(samples.map { finishes[it] }, samples.mapNotNull { it.summary }, observedOpponent, pivot,
                    samples.any { it.summary?.result != null && it !in finishes }, trendScroll, Modifier.weight(1f).fillMaxWidth())
            } else if (matches.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (initialLoading) CircularProgressIndicator(color = TerminalGreen)
                    else TerminalText("No saved matches yet.", color = Color.Gray)
                }
            } else {
                LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    itemsIndexed(matches, key = { _, entry -> entry.sourceUri }) { index, entry ->
                        val isSelected = index == selectedIndex
                        Column(Modifier.fillMaxWidth()
                            .testTag("match-history-row-${entry.summary?.matchId ?: entry.sourceUri}")
                            .semantics { selected = isSelected }
                            .background(if (isSelected) TerminalGreen.copy(alpha = 0.16f) else Color.Transparent)
                            .border(1.dp, if (isSelected) TerminalGreen else Color.Transparent, RoundedCornerShape(2.dp))
                            .padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            TerminalText("${if (isSelected) "> " else ""}${dateLabel(entry)}", fontSize = 13.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
                            TerminalText(entry.resultLabel, color = TerminalPurple, fontSize = 12.sp)
                            TerminalText("YOU: ${teamLabel(entry.summary?.player?.species)}", fontSize = 12.sp)
                            TerminalText("OPPONENT: ${teamLabel(entry.summary?.opponent?.species)}", fontSize = 12.sp)
                            if (isSelected && !replaySelection && entry.summary != null) {
                                val finish = finishes[entry]
                                TerminalText("ENERGY LEFT · ESTIMATE", color = TerminalPurple, fontSize = 10.sp)
                                if (finish != null) HistoryEnergyRow(finish)
                                else TerminalText(if (entry.summary.result != null && entry !in finishes)
                                    "Reading saved evidence…" else "Not observed", fontSize = 10.sp)
                            }
                            if (entry.summary == null) TerminalText(entry.archiveName, color = TerminalDimGreen, fontSize = 10.sp)
                        }
                    }
                }
            }
            if (isLoading) {
                Spacer(Modifier.height(4.dp))
                TerminalText("READING MATCH…", color = TerminalGreen, fontSize = 11.sp)
            }
            selectedEntry?.readError?.let { TerminalText(it, color = Color.Red, fontSize = 11.sp) }
            errorMessage?.takeIf { it != selectedEntry?.readError }
                ?.let { TerminalText(it, color = Color.Red, fontSize = 11.sp) }
            Spacer(Modifier.height(6.dp))
            TerminalText(if (busy) "READING SAVED MATCHES…" else if (showTrends) "↑/↓ SCROLL   ←/→ WINDOW   A/B MATCH LIST" else "↑/↓ MATCH   ←/→ ACTION   A SELECT   B BACK",
                color = TerminalDimGreen, fontSize = 11.sp)
        }
    }
}

@Composable
internal fun ReplayOpeningLcd(error: String?, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 4.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ReplayLcdText(if (error == null) "Reading saved match…" else "Unable to open match", heading = true)
        if (error == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = TerminalGreen)
        }
        ReplayLcdButton("Back", onBack, Modifier.fillMaxWidth(), compact = true)
        error?.let { ReplayLcdText(it) }
    }
}
