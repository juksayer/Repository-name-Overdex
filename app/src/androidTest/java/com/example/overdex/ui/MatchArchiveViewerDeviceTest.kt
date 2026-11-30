package com.example.overdex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.unit.dp
import com.example.overdex.battle.archive.ArchivedMatchRecordStarted
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.diagnostics.DiagnosticLogger
import com.example.overdex.ui.ODXFi.ODXFiShell
import com.example.overdex.ui.components.FilterSettings
import com.example.overdex.ui.screens.observatory.MatchArchiveViewerScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MatchArchiveViewerDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun compactLcdFitsAllActionsAndControlsUpdateCrt() {
        val matchId = "66953e1b-7ee5-4130-b714-36a836c97c31"
        val archive = MatchArchive(matchId = matchId, articles = (1L..2L).map { index ->
            ArchivedRealityArticle(
                articleId = "article-$index",
                matchId = matchId,
                perceivedAt = index,
                recordedAt = index,
                sourceId = "DROIDBALL_SESSION",
                payload = ArchivedMatchRecordStarted,
                predecessorIds = emptyList(),
                confidence = null,
                sequenceNumber = index,
                evidenceReferences = null,
                monotonicTimeNanos = index,
            )
        })
        var lcd by mutableStateOf<(@Composable () -> Unit)?>(null)
        var down: () -> Unit = {}
        var right: () -> Unit = {}
        var a: () -> Unit = {}
        var b: () -> Unit = {}
        var editorOpens = 0
        compose.setContent {
            CompositionLocalProvider(DiagnosticLogger.LocalCurrentRoute provides "archive-viewer-test") {
                Box(Modifier.size(360.dp, 700.dp)) {
                    ODXFiShell(
                        showBattleOverlay = false,
                        filterSettings = FilterSettings(isEnabled = false),
                        lcdContent = lcd,
                        lcdEdgeToEdgeContent = true,
                        onDown = { down() },
                        onRight = { right() },
                        onA = { a() },
                        onB = { b() },
                    ) {
                        MatchArchiveViewerScreen(
                            archive = archive,
                            onBack = {},
                            onDown = { down = it },
                            onRight = { right = it },
                            onA = { a = it },
                            onB = { b = it },
                            onOpenEditor = { editorOpens++ },
                            onLcdContentUpdate = { lcd = it },
                        )
                    }
                }
            }
        }

        val lcdViewport = compose.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                hasAnyDescendant(hasText("Replay"))
        ).fetchSemanticsNode()
        assertEquals(0f, lcdViewport.config[SemanticsProperties.VerticalScrollAxisRange].maxValue(), 0f)
        listOf("Replay", "Mark Start", "Mark End + Save", "Clip Library", "Article Details", "Back")
            .forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onNodeWithText("ID: $matchId").assertIsDisplayed()
        compose.onNodeWithText("ARTICLES: 2    SELECTED: 1").assertIsDisplayed()
        compose.onNodeWithText("Mark End + Save").assertIsNotEnabled()

        compose.onNodeWithText("Replay").assertIsSelected()
        compose.onNodeWithTag("odxfi-button-A").performTouchInput { click() }
        compose.onNodeWithText("Marker Legend").assertIsDisplayed()
        compose.onNodeWithTag("odxfi-button-Down").performTouchInput { click() }
        compose.onNodeWithText("Open Replay").assertIsSelected()
        repeat(7) { compose.onNodeWithTag("odxfi-button-Down").performTouchInput { click() } }
        compose.onNodeWithText("Back").assertIsSelected().assertIsDisplayed()
        compose.onNodeWithTag("odxfi-button-B").performTouchInput { click() }
        compose.onNodeWithText("Marker Legend").assertDoesNotExist()
        compose.onNodeWithText("Replay").assertIsSelected()

        compose.onNodeWithTag("odxfi-button-Down").performTouchInput { click() }
        compose.onNodeWithText("Mark Start").assertIsSelected()
        compose.onNodeWithTag("odxfi-button-A").performTouchInput { click() }
        compose.onNodeWithText("START MARKED: #1").assertIsDisplayed()
        compose.onNodeWithTag("odxfi-button-Right").performTouchInput { click() }
        compose.onNodeWithText("ARTICLES: 2    SELECTED: 2").assertIsDisplayed()
        compose.onNodeWithText("Mark End + Save").performClick()
        compose.onNodeWithText("Save replay clip").assertIsDisplayed()

        compose.onNodeWithText("Cancel", ignoreCase = true).performClick()
        compose.onNodeWithText("Article Details").performClick()
        compose.onNodeWithText("Close Details").assertIsDisplayed()
        compose.onNodeWithTag("odxfi-button-B").performTouchInput { click() }
        compose.onNodeWithText("Article Details").assertIsDisplayed()
        compose.onNodeWithText("Clip Library").performClick()
        compose.runOnIdle { assertEquals(1, editorOpens) }

        compose.onNodeWithText("Replay").performClick()
        compose.onNodeWithText("Marker Legend").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Legend").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Legend").assertIsDisplayed()
        compose.onNodeWithText("Timeline").assertIsDisplayed()
    }
}
