package com.example.overdex.battle.replay

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onNodeWithContentDescription
import com.example.overdex.ui.screens.observatory.formatReplayTime
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.*
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.screens.observatory.MatchReplayScreen
import com.example.overdex.ui.screens.observatory.ReplayEntryPoint
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ReplayEvidenceRecheckDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fixture(name: String): File = File(context.filesDir, "recheck-fixtures/$name.odxmatch.zip").also {
        assumeTrue("Load the saved $name fixture into the isolated test device", it.isFile)
    }

    @Test fun golbatReadsOriginalMediaAndLeavesTheSavedMatchAlone() = runBlocking<Unit> {
        val file = fixture("golbat")
        val original = ReplayRetainedAudioRecovery.sha(file.readBytes())
        val archive = MatchArchivePackageReader.read(file.inputStream())
        val model = MatchReplayModel(archive)
        val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Golbat" in it.label }
        val window = ReplayEvidenceRecheck.window(faint, model.matchStartNanos!!, model.matchEndNanos)
        val moves = listOf(Move("Rock Tomb", PokemonType.ROCK, 70, 60, false),
            Move("Incinerate", PokemonType.FIRE, 20, 20, true, 5), Move("Wing Attack", PokemonType.FLYING, 5, 7, true, 2))
        val report = ReplayEvidenceRecheck.read(context, Uri.fromFile(file), archive, faint, window,
            moves, mapOf(42 to "Golbat", 323 to "Camerupt"))
        android.util.Log.i("REPLAY_RECHECK_TEST", "Golbat " + report)
        assertTrue("No captured audio opened", report.audio.inspected > 0)
        assertTrue("No captured frame decoded", report.frames.inspected > 0)
        assertTrue(report.findings.any { "recorded particle measurements" in it.description })
        assertEquals("Rock Tomb", model.faintDecision(faint)?.credit?.moveName)
        assertEquals(original, ReplayRetainedAudioRecovery.sha(file.readBytes()))
    }

    @Test fun linkedBlockedTextCannotBecomeFinishingCredit() = runBlocking<Unit> {
        val file = fixture("shield")
        val archive = MatchArchivePackageReader.read(file.inputStream())
        val model = MatchReplayModel(archive)
        val go = requireNotNull(model.matchStartNanos)
        val marker = ReplayEventMarker("fixture-faint", ReplayEventMarkerKind.FAINT, go + 36_058_000_000L, "OPPONENT", "Cradily")
        val window = ReplayEvidenceRecheck.window(marker, go, model.matchEndNanos)
        val report = ReplayEvidenceRecheck.read(context, Uri.fromFile(file), archive, marker, window, emptyList(), emptyMap())
        val blocked = report.findings.singleOrNull { "Shielded charge" in it.description && "Grass Knot" in it.description }
        if (report.frameTextUnavailable) {
            assertTrue("Unavailable OCR cannot be presented as a complete scan", report.frames.partial)
            assertNull("Unavailable OCR cannot invent a linked shield block", blocked)
        } else {
            assertNotNull("Expected a named banner and its linked BLOCKED crop: $report", blocked)
            assertEquals(2, blocked!!.sourceArticleIds.size)
        }
        assertNull(marker.finishingAttribution)
    }

    @Test fun eventsButtonReportsTimelineOnlyWithoutChangingRockTombCredit() {
        val file = fixture("golbat")
        val archive = MatchArchivePackageReader.read(file.inputStream()).forExport(MatchArchiveExportMode.TIMELINE_ONLY)
        val model = MatchReplayModel(archive)
        val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Golbat" in it.label }
        compose.setContent {
            var lcd by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
            Column {
                Box(Modifier.height(230.dp).fillMaxWidth()) {
                    MatchReplayScreen(archive, onBack = {}, onLcdContentUpdate = { lcd = it },
                        initialCursorNanos = faint.atNanos, entryPoint = ReplayEntryPoint.Events)
                }
                Box(Modifier.height(380.dp).fillMaxWidth()) { lcd?.invoke() }
            }
        }
        compose.waitUntil(60_000) { compose.onAllNodesWithText("Recheck evidence").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Recheck evidence").performScrollTo().performClick()
        val unavailable = "Timeline only · no audio or frames were saved in this copy"
        compose.waitUntil(15_000) { compose.onAllNodesWithText(unavailable).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Overdex attribution · Rock Tomb").assertExists()
        compose.onNodeWithText(unavailable).performScrollTo().assertExists()
    }

    @Test fun sourceLinkPausesPlaybackAtTheOriginalWitnessTime() {
        val file = fixture("golbat")
        val archive = MatchArchivePackageReader.read(file.inputStream()).forExport(MatchArchiveExportMode.TIMELINE_ONLY)
        val model = MatchReplayModel(archive)
        val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Golbat" in it.label }
        val start = requireNotNull(model.matchStartNanos)
        val source = model.eventSources(faint).first { it.witnessTimeIn(start..model.endNanos)?.let { at ->
            at < faint.atNanos - 100_000_000L
        } == true }
        val at = requireNotNull(source.atNanos)
        compose.setContent {
            var lcd by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
            Column {
                Box(Modifier.height(230.dp).fillMaxWidth()) {
                    MatchReplayScreen(archive, onBack = {}, onLcdContentUpdate = { lcd = it },
                        initialCursorNanos = faint.atNanos, entryPoint = ReplayEntryPoint.Events)
                }
                Box(Modifier.height(380.dp).fillMaxWidth()) { lcd?.invoke() }
            }
        }
        compose.waitUntil(60_000) { compose.onAllNodesWithText("Show sources").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Show sources").performScrollTo().performClick()
        val label = "Jump to ${formatReplayTime(at - start)}"
        val description = listOfNotNull(label, source.description, source.id).joinToString(" · ")
        compose.onNodeWithContentDescription(description).performScrollTo().performClick()
        val timeline = compose.onNodeWithContentDescription("Replay timeline").fetchSemanticsNode()
        assertEquals(((at - start).toDouble() / (model.endNanos - start)).toFloat(),
            timeline.config[SemanticsProperties.ProgressBarRangeInfo].current, 0.000001f)
        compose.onNodeWithText("Paused").assertExists()
        compose.onNodeWithText("Show sources").assertDoesNotExist()
        assertEquals("Rock Tomb", model.faintDecision(faint)?.credit?.moveName)
    }
}
