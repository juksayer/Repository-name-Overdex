package com.example.overdex.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.*
import com.example.overdex.battle.replay.ReplayPreparationCoordinator
import com.example.overdex.ui.components.glassShield
import com.example.overdex.ui.screens.observatory.MatchSummaryScreen
import com.example.overdex.ui.screens.observatory.MatchSummaryRoute
import com.example.overdex.ui.screens.observatory.MatchArchiveViewerScreen
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.flow.flowOf

class MatchSummaryNavigationDeviceTest {
    @get:Rule val compose = createComposeRule()
    private fun fixture(): MatchArchive {
        fun article(i: Int, payload: ArchivedTestimonyPayload) = ArchivedRealityArticle("$i", "summary-test",
            i * 1_000L, i * 1_000L, "TEST", payload, emptyList(), null, i.toLong(), emptyList(), i * 1_000_000_000L)
        return MatchArchive(matchId = "summary-test", articles = listOf(
            article(0, ArchivedMatchStarted),
            article(1, ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Galvantula", 596)),
            article(2, ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Sneasel", 215)),
            article(3, ArchivedFastMoveIdentified("OPPONENT", "Sneasel", "Feint Attack", 1_000_000_000, null, 2, "TEST")),
            article(4, ArchivedChargedMoveEnergySpent("OPPONENT", "Sneasel", "Foul Play", 40, "TEST")),
            article(5, ArchivedMatchEnded("WIN"))))
    }

    @Test fun summaryScrollsBehindGlassAndEveryLcdActionIsButtonAccessible() {
        var up: () -> Unit = {}; var down: () -> Unit = {}; var left: () -> Unit = {}; var right: () -> Unit = {}
        var a: () -> Unit = {}; var b: () -> Unit = {}
        val actions = mutableListOf<String>()
        compose.setContent {
            var lcd by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
            Column {
                Box(Modifier.size(320.dp, 260.dp).glassShield()) {
                    MatchSummaryScreen(fixture(), fullExportAvailable = true,
                        onOpenMatches = { actions += "open" }, onInspect = { actions += "inspect" },
                        onExportReplayOnly = { actions += "replay-only" },
                        onOpenExportedMatch = { actions += "open-exported" },
                        onExportCompact = { actions += "compact" }, onExportFull = { actions += "full" },
                        onBack = { actions += "back" }, onUp = { up = it }, onDown = { down = it },
                        onLeft = { left = it }, onRight = { right = it }, onA = { a = it }, onB = { b = it },
                        onLcdContentUpdate = { lcd = it })
                }
                Box(Modifier.size(220.dp, 150.dp)) { lcd?.invoke() }
            }
        }
        compose.onNodeWithText("YOU WIN").assertIsDisplayed()
        // A CRT drag must stay blocked, while the registered physical handler scrolls it.
        val before = compose.onNodeWithText("YOU WIN").fetchSemanticsNode().positionInRoot
        compose.onNodeWithTag("match-summary-content").performTouchInput { swipeUp() }
        assertEquals(before, compose.onNodeWithText("YOU WIN").fetchSemanticsNode().positionInRoot)
        repeat(8) { compose.runOnIdle { down() }; compose.waitForIdle() }
        compose.onNodeWithText("RECORDING").assertIsDisplayed()
        repeat(8) { compose.runOnIdle { up() }; compose.waitForIdle() }
        compose.onNodeWithText("YOU WIN").assertIsDisplayed()
        val labels = listOf("OPEN MATCH HISTORY", "INSPECT TIMELINE / REPLAY", "EXPORT REPLAY ONLY",
            "EXPORT COMPACT", "EXPORT FULL", "OPEN EXPORTED MATCH", "BACK")
        compose.runOnIdle { left() }
        compose.onNodeWithText(labels.first()).assertIsSelected()
        labels.forEachIndexed { i, label ->
            if (i > 0) { compose.runOnIdle { right() }; compose.waitForIdle() }
            compose.onNodeWithText(label).assertIsDisplayed().assertIsSelected()
            compose.runOnIdle { a() }
        }
        compose.runOnIdle { assertEquals(listOf("open", "inspect", "replay-only", "compact", "full", "open-exported", "back"), actions); b() }
        assertEquals("back", actions.last())
        compose.runOnIdle { right() }
        compose.onNodeWithText(labels.last()).assertIsSelected()
        compose.runOnIdle { left() }; compose.waitForIdle()
        compose.onNodeWithText("OPEN EXPORTED MATCH").assertIsDisplayed().assertIsSelected()
    }

    @Test fun summaryRefreshesWhenCanonicalArchiveArrives() {
        val current = mutableStateOf<MatchArchive?>(null)
        compose.setContent { Box(Modifier.size(300.dp, 300.dp).glassShield()) { MatchSummaryScreen(current.value) } }
        compose.onNodeWithText("No recorded matches yet. Open Match History to browse saved matches.").assertIsDisplayed()
        compose.runOnIdle { current.value = fixture() }
        compose.onNodeWithText("YOU WIN").assertIsDisplayed()
    }

    @Test fun batchSelectionWaitsForItsOwnRecordAndNeverSubstitutesTheLatestMatch() {
        val timeline = com.example.overdex.battle.reality.InMemoryRealityTimeline()
        val latestId = com.example.overdex.battle.observation.MatchId("latest-win")
        timeline.append(com.example.overdex.battle.reality.RealityArticle(
            com.example.overdex.battle.reality.ArticleId("latest-result"), 1_000, 1_000,
            com.example.overdex.battle.custody.SourceId("TEST"),
            com.example.overdex.battle.custody.MatchEnded(com.example.overdex.model.BattleResult.WIN),
            matchId = latestId))
        val selected = java.util.concurrent.atomic.AtomicReference<MatchArchive?>(null)
        var right: () -> Unit = {}; var a: () -> Unit = {}; var b: () -> Unit = {}
        var inspected: String? = null
        var returned = false
        compose.setContent {
            val context = androidx.compose.ui.platform.LocalContext.current
            val directory = remember { ArchiveDirectoryManager(context) }
            var lcd by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
            Column {
                Box(Modifier.size(320.dp, 300.dp).glassShield()) {
                    MatchSummaryRoute(MatchArchiveSource(latestId, timeline), directory, {},
                        { archive, _ -> inspected = archive.matchId }, { returned = true },
                        {}, {}, {}, { right = it }, { a = it }, { b = it }, { lcd = it },
                        selectedMatchId = "older-loss", loadSelectedMatch = { id ->
                            assertEquals("older-loss", id)
                            selected.get()
                        })
                }
                Box(Modifier.size(220.dp, 150.dp)) { lcd?.invoke() }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("The selected match is not available yet.").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("YOU WIN").assertDoesNotExist()
        val older = fixture().let { archive -> archive.copy(matchId = "older-loss", articles = archive.articles.map {
            it.copy(matchId = "older-loss", payload = if (it.payload is ArchivedMatchEnded) ArchivedMatchEnded("LOSS") else it.payload)
        }) }
        selected.set(older)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("GOOD EFFORT").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("YOU WIN").assertDoesNotExist()
        compose.runOnIdle { right() }; compose.waitForIdle()
        compose.runOnIdle { a(); assertEquals("older-loss", inspected); b(); assertTrue(returned) }
    }

    @Test fun liveSummaryIgnoresUnassignedSessionArticles() {
        val timeline = com.example.overdex.battle.reality.InMemoryRealityTimeline()
        val id = com.example.overdex.battle.observation.MatchId("live-summary")
        fun append(key: String, match: com.example.overdex.battle.observation.MatchId?, payload: com.example.overdex.battle.custody.TestimonyPayload) {
            timeline.append(com.example.overdex.battle.reality.RealityArticle(
                com.example.overdex.battle.reality.ArticleId(key), 1_000, 1_000,
                com.example.overdex.battle.custody.SourceId("TEST"), payload, matchId = match))
        }
        append("session", null, com.example.overdex.battle.custody.RawTestimony("stopped"))
        append("result", id, com.example.overdex.battle.custody.MatchEnded(com.example.overdex.model.BattleResult.WIN))
        compose.setContent {
            val context = androidx.compose.ui.platform.LocalContext.current
            val directory = remember { ArchiveDirectoryManager(context) }
            Box(Modifier.size(320.dp, 350.dp).glassShield()) {
                MatchSummaryRoute(MatchArchiveSource(id, timeline), directory, {}, { _, _ -> }, {},
                    {}, {}, {}, {}, {}, {}, {})
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("YOU WIN").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("YOU WIN").assertIsDisplayed()
        assertEquals(2, timeline.getArticles().size)
    }

    @Test fun inspectTimelineOpensTheMatchingMediaPackageWhenSaveFinishes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val matchId = UUID.randomUUID().toString()
        val directory = ArchiveDirectoryManager(context)
        val requestedIds = CopyOnWriteArraySet<String>()
        val root = File(context.cacheDir, "replay-test-$matchId").apply { mkdirs() }
        val archiveDir = File(context.filesDir, "match_archives").apply { mkdirs() }
        val staged = File(archiveDir, "$matchId.tmp")
        val saved = File(archiveDir, "2026-12-07_00-00-00_$matchId.odxmatch.zip")
        try {
            val png = android.util.Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAACklEQVR4nGNgAAAAAgABSK+kcQAAAABJRU5ErkJggg==",
                android.util.Base64.DEFAULT)
            val hash = MessageDigest.getInstance("SHA-256").digest(png).joinToString("") { "%02x".format(it) }
            val path = "artifacts/crops/sha256/$hash.png"
            File(root, path).apply { parentFile!!.mkdirs(); writeBytes(png) }
            val articles = fixture().articles.map { it.copy(matchId = matchId) }
            val crop = articles.first().copy(articleId = "crop", sourceId = "CROP_CAPTURE",
                payload = ArchivedCropCaptured(path, hash, png.size.toLong(), "image/png", "test crop", 1, 1, 0, 0, 1, 1))
            val complete = MatchArchive(matchId = matchId, articles = articles + crop)
            // Only the published package contains the opponent identity.
            val snapshot = complete.copy(articles = listOf(articles.first(), crop))
            staged.outputStream().use { MatchArchivePackageWriter.write(complete, it, root) }
            compose.setContent {
                val scope = rememberCoroutineScope()
                val preparation = remember { ReplayPreparationCoordinator(context, scope, flowOf(true), { null }, { emptySet() }) }
                var lcd by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
                Column {
                    Box(Modifier.size(320.dp, 300.dp)) {
                        MatchArchiveViewerScreen(snapshot, onBack = {}, onLcdContentUpdate = { lcd = it },
                            replayPreparation = preparation, initialCursorNanos = 3_000_000_000L,
                            findSavedReplayUri = { id -> requestedIds.add(id); directory.savedReplayUri(id) })
                    }
                    Box(Modifier.size(220.dp, 170.dp)) { lcd?.invoke() }
                }
            }
            compose.onNodeWithText("Replay").performClick()
            compose.onNodeWithText("Open Replay").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("WAITING FOR MATCH TO SAVE").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(setOf(matchId), requestedIds.toSet())
            compose.onNodeWithText("Play").assertDoesNotExist()
            assertTrue("Publish the complete package", staged.renameTo(saved))
            compose.waitUntil(30_000) { compose.onAllNodesWithContentDescription("Sneasel").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Sneasel").assertIsDisplayed()
            compose.onNodeWithText("Play").assertIsDisplayed()
            compose.onNodeWithText("Replay unavailable").assertDoesNotExist()
        } finally {
            staged.delete()
            saved.delete()
            root.deleteRecursively()
        }
    }

    @Test fun archiveDetailsAreReachableThroughThePhysicalActionCycle() {
        var down: () -> Unit = {}; var a: () -> Unit = {}; var b: () -> Unit = {}
        compose.setContent {
            var lcd by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
            Column {
                Box(Modifier.size(320.dp, 300.dp).glassShield()) {
                    MatchArchiveViewerScreen(fixture(), onBack = {}, onOpenEditor = {}, onDown = { down = it }, onA = { a = it },
                        onB = { b = it }, onLcdContentUpdate = { lcd = it })
                }
                Box(Modifier.size(220.dp, 170.dp)) { lcd?.invoke() }
            }
        }
        repeat(4) { compose.runOnIdle { down() }; compose.waitForIdle() }
        compose.onNodeWithText("Article Details").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { a() }; compose.waitForIdle()
        compose.onNodeWithText("Close Details").assertIsDisplayed()
        compose.runOnIdle { a() }; compose.waitForIdle()
        compose.onNodeWithText("Article Details").assertIsDisplayed()
        compose.runOnIdle { a() }; compose.waitForIdle()
        compose.runOnIdle { b() }; compose.waitForIdle()
        compose.onNodeWithText("Article Details").assertIsDisplayed()
    }
}
