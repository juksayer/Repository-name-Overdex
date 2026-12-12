package com.example.overdex.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.overdex.ui.ODXFi.ODXFiShell
import com.example.overdex.ui.PokedexViewModel
import com.example.overdex.ui.components.FilterSettings
import com.example.overdex.ui.screens.observatory.EventRail
import com.example.overdex.ui.screens.observatory.EventRailEntry
import com.example.overdex.ui.screens.observatory.EventRailMarker
import com.example.overdex.ui.theme.TerminalGreen
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class GuideChapter(val title: String, val body: String)
private val chapterHeading = Regex("^## ", RegexOption.MULTILINE)
private val guideLink = Regex("""\s*\[[^\]]+]\([^)]+\)""")
private val boldText = Regex("""\*\*(.+?)\*\*""")

@Composable
internal fun GettingStartedScreen(
    viewModel: PokedexViewModel,
    filterSettings: FilterSettings,
    onBack: () -> Unit,
) {
    val assets = LocalContext.current.assets
    val guide by produceState<Result<List<GuideChapter>>?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            try {
                val source = assets.open("player-guide.md").bufferedReader().use { it.readText() }
                val chapters = source.split(chapterHeading).drop(1).map { section ->
                    GuideChapter(section.substringBefore('\n').trim(), section.substringAfter('\n').trim())
                }
                if (chapters.isEmpty()) Result.failure(IOException("Guide contains no topics"))
                else Result.success(chapters)
            } catch (error: IOException) {
                Result.failure(error)
            }
        }
    }
    val chapters = guide?.getOrNull().orEmpty()
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var reading by rememberSaveable { mutableStateOf(false) }
    val chapter = chapters.getOrNull(selected).takeIf { reading }
    val scroll = key(chapter) { rememberScrollState() }
    val scope = rememberCoroutineScope()
    fun scrollPage(direction: Int) {
        scope.launch {
            val offset = (scroll.viewportSize * 0.75f).toInt().coerceAtLeast(1)
            scroll.animateScrollTo((scroll.value + direction * offset).coerceIn(0, scroll.maxValue))
        }
    }
    val back = {
        if (reading) reading = false else onBack()
    }

    BackHandler(onBack = back)
    ODXFiShell(
        viewModel = viewModel,
        filterSettings = filterSettings,
        showBattleOverlay = false,
        onUp = { if (chapter != null) scrollPage(-1) else selected = (selected - 1).coerceAtLeast(0) },
        onDown = {
            if (chapter != null) scrollPage(1)
            else if (chapters.isNotEmpty()) selected = (selected + 1).coerceAtMost(chapters.lastIndex)
        },
        onA = { if (chapter != null) scrollPage(1) else if (chapters.isNotEmpty()) reading = true },
        onB = back,
        lcdEdgeToEdgeContent = true,
        lcdContent = {
            val entries = if (chapter == null) {
                chapters.mapIndexed { index, topic ->
                    EventRailEntry(index, topic.title, EventRailMarker.Article) {
                        selected = index
                        reading = true
                    }
                }
            } else {
                listOf(
                    EventRailEntry(0, "Scroll up", EventRailMarker.Article, enabled = scroll.canScrollBackward) { scrollPage(-1) },
                    EventRailEntry(1, "Scroll down", EventRailMarker.Article, enabled = scroll.canScrollForward) { scrollPage(1) },
                    EventRailEntry(2, "All topics", EventRailMarker.Article, activate = back),
                )
            }
            EventRail(entries, selected.takeIf { chapter == null })
        },
    ) { _ ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text(chapter?.title ?: "Getting Started", color = TerminalGreen, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            if (chapter == null) {
                val prompt = when {
                    guide == null -> "Loading guide…"
                    chapters.isEmpty() -> "The player guide couldn’t be opened."
                    else -> "Choose a topic on the LCD."
                }
                Text(prompt, color = Color.White, fontSize = 16.sp, modifier = Modifier.padding(top = 10.dp))
            } else {
                chapter.body.lineSequence()
                    .map { it.trim() }
                    // The opening table repeats the import routes explained below it.
                    .filter { it.isNotEmpty() && !it.startsWith("|") }
                    .forEach { line ->
                        val heading = line.startsWith("### ")
                        val copy = guideLink.replace(line.removePrefix("### "), "").replace(Regex("^- "), "• ")
                        Text(
                            text = formatGuideLine(copy),
                            color = if (heading) TerminalGreen else Color.White,
                            fontSize = if (heading) 18.sp else 16.sp,
                            fontWeight = if (heading) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(top = if (heading) 16.dp else 8.dp),
                        )
                    }
            }
        }
    }
}

private fun formatGuideLine(line: String) = buildAnnotatedString {
    var start = 0
    for (match in boldText.findAll(line)) {
        append(line.substring(start, match.range.first))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(match.groupValues[1]) }
        start = match.range.last + 1
    }
    append(line.substring(start))
}
