package com.example.overdex.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedTestimonyPayload
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.ReplayCorrectionKind
import com.example.overdex.battle.replay.ReplayCorrectionSide
import com.example.overdex.battle.replay.ReplayTrainerCorrection
import com.example.overdex.battle.replay.ReplayTrainerCorrectionStore
import com.example.overdex.ui.ODXFi.ODXFiShell
import com.example.overdex.ui.screens.observatory.MatchReplayScreen
import com.example.overdex.ui.screens.observatory.ReplayLcdEventDetails
import com.example.overdex.ui.screens.observatory.formatReplayTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import java.util.UUID

/** Exercises the real LCD viewport and case buttons with an isolated Replay fixture. */
class ReplayLcdLayoutDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun reviewedGoReadoutKeepsTheArchiveCursorAndStepLength() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val recording = File(context.cacheDir, "charge-review/pixel.zip")
        assumeTrue("The calibrated Pixel recording is required", recording.isFile)
        val archive = recording.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }.copy(mediaIncluded = false)
        val start = requireNotNull(archive.articles.single { it.payload is ArchivedMatchStarted }.monotonicTimeNanos)
        val cursor = start + 42 * SECOND
        val fixture = mountReplay(360, 1f, archive, initialCursorNanos = cursor, readyTimeoutMillis = 90_000)
        compose.onNodeWithText("GO+00:42.7 /", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertEquals(cursor, fixture.cursor) }
        pressDirection("Down")
        compose.onNodeWithText("GO+00:43.7 /", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertEquals(cursor + SECOND, fixture.cursor) }
        pressDirection("Up")
        compose.onNodeWithText("GO+00:42.7 /", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertEquals(cursor, fixture.cursor) }
    }

    @Test fun reviewedOpeningStartsAtVisibleGoAndSeeksAcrossTheRecordedGap() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val recording = File(context.cacheDir, "charge-review/pixel.zip")
        assumeTrue("The original Pixel recording archive is required", recording.isFile)
        val archive = recording.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }.copy(mediaIncluded = false)
        val fixture = mountReplay(360, 1f, archive, readyTimeoutMillis = 90_000)
        val nativeGo = 935_186_524_125L
        fun assertGo() {
            compose.onNodeWithText("GO", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("GO+00:00.0 /", substring = true).assertIsDisplayed()
            compose.runOnIdle { assertEquals(nativeGo, fixture.cursor) }
        }
        assertGo()
        pressDirection("Up")
        compose.runOnIdle { assertEquals(nativeGo - SECOND, fixture.cursor) }
        compose.onNodeWithText("1", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("2", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("GO", useUnmergedTree = true).assertDoesNotExist()
        pressDirection("Up")
        compose.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
        pressDirection("Down")
        pressDirection("Down")
        assertGo()

        compose.mainClock.autoAdvance = false
        try {
            lcdText("Play").performClick()
            compose.mainClock.advanceTimeBy(850)
            compose.onNodeWithText("GO", useUnmergedTree = true).assertDoesNotExist()
            compose.runOnIdle { assertTrue(fixture.cursor > 935_950_146_347L) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun compactPixelLcdAtDefaultFontScale() = verifyMenuLabels(344, 1f)

    @Test fun compactPixelLcdAt130Percent() = verifyMenuLabels(344, 1.3f)

    @Test fun compactPixelLcdAt200Percent() = verifyMenuLabels(344, 2f)

    @Test fun compactMoondropLcdAtDefaultFontScale() = verifyMenuLabels(360, 1f)

    @Test fun compactMoondropLcdAt130Percent() = verifyMenuLabels(360, 1.3f)

    @Test fun compactMoondropLcdAt200Percent() = verifyMenuLabels(360, 2f)

    @Test fun battlefieldSettingChangesTheCrtWithoutSeeking() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "replay-arena-test-${UUID.randomUUID()}"
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(if (name == "match_replay") prefsName else name, mode)
        }
        val recording = File(context.cacheDir, "replay-theme-blanche.odxmatch.zip")
        // Exercise the renderer with the complete saved Timeline. This shell
        // mounts Replay directly and does not supply an archive media URI.
        val archive = if (recording.isFile) {
            recording.inputStream().use(MatchArchivePackageReader::read).copy(mediaIncluded = false)
        } else testArchive()
        val checkAt = if (recording.isFile) {
            requireNotNull(archive.articles.first { it.payload is ArchivedMatchStarted }.monotonicTimeNanos) + 8 * SECOND
        } else 2 * SECOND
        val auto = com.example.overdex.ui.screens.observatory.selectReplayArena(archive.matchId).name
        fun displayArena(name: String) =
            compose.onNodeWithTag("replay-arena-$name", useUnmergedTree = true).assertIsDisplayed()
        try {
            val fixture = mountReplay(360, 1f, archive, privateContext = isolated, initialCursorNanos = checkAt,
                readyTimeoutMillis = 45_000)
            displayArena(auto)
            openView("Menu")
            click("Playback settings")
            val saved = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            val key = com.example.overdex.ui.screens.observatory.replayArenaPreferenceKey(archive.matchId)
            click("Battlefield: Random")
            val theme = com.example.overdex.ui.screens.observatory.ReplayArenaPreference.MatchTheme
            val themedArena = com.example.overdex.ui.screens.observatory.resolveReplayArena(archive, theme).name
            if (recording.isFile) assertEquals("TEAM_MYSTIC", themedArena)
            displayArena(themedArena)
            assertEquals(theme.storedValue, saved.getString(key, null))
            var label = theme.label
            for (arena in com.example.overdex.ui.screens.observatory.ReplayArenaChoice.entries) {
                click("Battlefield: $label")
                displayArena(arena.name)
                assertEquals(arena.name, saved.getString(key, null))
                label = arena.label
            }
            compose.runOnIdle {
                assertEquals(checkAt, fixture.cursor)
                fixture.replayOpen = false
            }
            compose.onNodeWithTag("replay-arena-WOODLAND_COURT", useUnmergedTree = true).assertDoesNotExist()
            val another = testArchive()
            val anotherDefault = com.example.overdex.ui.screens.observatory.selectReplayArena(another.matchId)
            compose.runOnIdle {
                fixture.replayArchive = another
                fixture.replayOpen = true
            }
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("replay-arena-${anotherDefault.name}", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertEquals("WOODLAND_COURT", saved.getString(key, null))
            compose.runOnIdle {
                fixture.replayOpen = false
            }
            compose.onNodeWithTag("replay-arena-${anotherDefault.name}", useUnmergedTree = true).assertDoesNotExist()
            compose.runOnIdle {
                fixture.replayArchive = archive
                fixture.replayOpen = true
            }
            compose.waitUntil(45_000) { compose.onAllNodesWithTag("replay-arena-WOODLAND_COURT", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            if (recording.isFile) {
                File(context.cacheDir, "replay-woodland-court.png").outputStream().use {
                    compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
            openView("Menu")
            click("Playback settings")
            click("Battlefield: $label")
            displayArena(auto)
            assertFalse(saved.contains(key))
        } finally {
            context.deleteSharedPreferences(prefsName)
        }
    }

    @Test fun reviewedBattlefieldDefaultsToWoodlandAndSurvivesViewerOverride() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "replay-reviewed-arena-test-${UUID.randomUUID()}"
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(if (name == "match_replay") prefsName else name, mode)
        }
        val recording = File(context.cacheDir, "replay-reviewed-woodland.odxmatch.zip")
        val matchId = "ad0fe685-5a72-4034-b724-1e410b5c154b"
        val archive = if (recording.isFile) {
            recording.inputStream().use(MatchArchivePackageReader::read).copy(mediaIncluded = false)
        } else testArchive().copy(matchId = matchId)
        assertEquals(matchId, archive.matchId)
        val before = MatchArchiveSerializer.serialize(archive)
        val checkAt = requireNotNull(archive.articles.first { it.payload is ArchivedMatchStarted }.monotonicTimeNanos)
        val key = com.example.overdex.ui.screens.observatory.replayArenaPreferenceKey(archive.matchId)
        val saved = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        try {
            val fixture = mountReplay(360, 1f, archive, privateContext = isolated,
                initialCursorNanos = checkAt, readyTimeoutMillis = 60_000)
            compose.onNodeWithTag("replay-arena-WOODLAND_COURT", useUnmergedTree = true).assertIsDisplayed()
            assertFalse(saved.contains(key))
            openView("Menu")
            click("Playback settings")
            click("Battlefield: Match Battlefield")
            click("Battlefield: Match Theme")
            compose.onNodeWithTag("replay-arena-FINCH_OBSERVATORY", useUnmergedTree = true).assertIsDisplayed()
            assertEquals("FINCH_OBSERVATORY", saved.getString(key, null))
            pressCaseButton("B")
            click("Match details")
            assertReadableText("Recorded battlefield: Outdoor wooded court")
            compose.runOnIdle {
                assertEquals(checkAt, fixture.cursor)
                assertEquals(before, MatchArchiveSerializer.serialize(archive))
            }
        } finally {
            context.deleteSharedPreferences(prefsName)
        }
    }

    @Test fun fullMatchClockAndScrubberStartAtGoEvenWithLongSetup() {
        val fixtureArchive = testArchive()
        val leadIn = 197 * SECOND
        val matchStart = leadIn + SECOND
        val setup = fixtureArchive.articles.first().copy(
            articleId = "setup", monotonicTimeNanos = SECOND, payload = ArchivedRawText("Choose your party"),
        )
        val archive = fixtureArchive.copy(articles = listOf(setup) + fixtureArchive.articles.map {
            it.copy(monotonicTimeNanos = requireNotNull(it.monotonicTimeNanos) + leadIn)
        })
        val model = MatchReplayModel(archive)
        assertEquals(SECOND, model.recordingStartNanos)
        val duration = model.endNanos - matchStart
        val fixture = mountReplay(360, 1f, archive)
        lcdText("00:00.0 / ${formatReplayTime(duration)}").assertIsDisplayed()
        pressDirection("Up")
        compose.runOnIdle { assertEquals(matchStart, fixture.cursor) }

        lcdDescription("Replay timeline").performScrollTo().performTouchInput { click(center) }
        compose.runOnIdle {
            assertTrue(kotlin.math.abs(fixture.cursor - (matchStart + duration / 2)) < 250_000_000L)
        }
        openView("Menu")
        click("Playback settings")
        click("Restart Replay")
        compose.runOnIdle { assertEquals(matchStart, fixture.cursor) }
    }

    @Test fun timelineLegendIsReadableAndKeepsPlaybackPosition() {
        val fixture = mountReplay(344, 2f)
        pressDirection("Down")
        val at = compose.runOnIdle { fixture.cursor }
        openView("Menu")
        click("Legend")
        listOf("Match start (GO)", "Fast Move", "Charged Move", "Pokémon fainted",
            "Pokémon entered or switched in", "Protect Shield used", "Stat rose", "Stat fell",
            "Possible Pokémon cry", "Concession").forEach(::assertReadableText)
        pressCaseButton("B")
        assertReadableAction(lcdText("Legend"))
        openView("Playback")
        compose.runOnIdle { assertEquals(at, fixture.cursor) }
    }

    @Test fun savedGolbatFinishShowsOneConsistentCauseOnTheLcd() =
        checkGolbatFinishOnLcd("2026-11-27_11-17-30_ba9d7864-29a0-48b7-ac68-91866c46e2fd.odxmatch.zip")

    @Test fun clippedOpeningStillShowsCreditedFinishingAttackOnTheLcd() =
        checkGolbatFinishOnLcd("2026-11-27_11-41-19_0cd485a7-b0f5-4b5d-b86d-da5074d63927.odxmatch.zip")

    private fun checkGolbatFinishOnLcd(filename: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.filesDir, "match_archives/$filename")
        org.junit.Assume.assumeTrue("Requires the saved Moondrop match $filename", file.isFile)
        val archive = ZipFile(file).use { zip ->
            zip.getInputStream(zip.getEntry("timeline.json")).use { MatchArchiveSerializer.deserialize(it.bufferedReader().readText()) }
        }
        val model = MatchReplayModel(archive)
        val faint = model.eventMarkers.single { it.label.startsWith("Faint · Vaporeon") }
        val charges = model.eventMarkers.filter { it.label.startsWith("Charged move · Shadow Ball") }
        assertEquals(2, charges.size)
        assertTrue(charges.first().finishingAttribution == null)
        assertTrue(faint.finishingAttribution != null)
        assertEquals(faint.finishingAttribution, charges.last().finishingAttribution)
        compose.setContent {
            ReplayLcdEventDetails(model.eventMarkers, faint.atNanos, faint.id, model.startNanos,
                model.matchStartNanos, model.startNanos)
        }
        compose.onNode(hasText("Shadow Ball by Golbat") and hasAnyAncestor(hasTestTag("replay-events-player"))).assertIsDisplayed()
        compose.onNodeWithText("Vaporeon fainted").assertIsDisplayed()
        compose.onNodeWithText("Cause unconfirmed").assertDoesNotExist()
    }

    @Test fun latestPlaybackAndEventDetailsUseSeparateInitiatorColumns() {
        val archive = testArchive()
        val playerSwitch = archive.articles.first().copy(
            articleId = "player-switch", monotonicTimeNanos = 6 * SECOND,
            payload = ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Camerupt", 323),
        )
        mountReplay(360, 1f, archive.copy(articles = archive.articles + playerSwitch))
        compose.onNode(hasText("Match start") and hasAnyAncestor(hasTestTag("replay-events-shared"))).assertIsDisplayed()
        repeat(6) { pressDirection("Down") }

        val player = compose.onNode(hasText("Active change → Camerupt") and
            hasAnyAncestor(hasTestTag("replay-events-player")))
        val opponent = compose.onNode(hasText("Active change → Alolan Ninetales") and
            hasAnyAncestor(hasTestTag("replay-events-opponent")))
        fun checkColumns() {
            player.assertIsDisplayed().assertReplayTextFits()
            opponent.assertIsDisplayed().assertReplayTextFits()
            assertTrue(player.getUnclippedBoundsInRoot().right < opponent.getUnclippedBoundsInRoot().left)
        }

        checkColumns()
        openView("Events")
        checkColumns()
    }

    @Test fun caseButtonsNavigateViewsAndTouchTimelineScrubsWithoutChangingOtherViews() {
        val fixture = mountReplay(360, 1f)
        lcdText("Paused").assertIsDisplayed()
        pressDirection("Down")
        compose.runOnIdle { assertEquals(2 * SECOND, fixture.cursor) }
        pressDirection("Up")
        compose.runOnIdle { assertEquals(SECOND, fixture.cursor) }

        focusAndActivate(lcdText("Events"))
        assertReadableAction(lcdDescription("Next replay event"))
        pressDirection("Down")
        val eventCursor = compose.runOnIdle { fixture.cursor }
        assertTrue("Down should seek to the next event on Events", eventCursor > SECOND)
        ensureVisible(lcdText("Ninetales", substring = true)).performTouchInput {
            swipe(Offset(1f, centerY), Offset(right - 1f, centerY))
        }
        compose.runOnIdle { assertEquals("Event text must not scrub Replay", eventCursor, fixture.cursor) }
        pressCaseButton("B")
        lcdText("Paused").assertIsDisplayed()
        compose.runOnIdle { assertEquals(eventCursor, fixture.cursor) }
        focusAndActivate(lcdText("Menu"))
        focusAndActivate(lcdText("Playback settings"))
        assertReadableText("Playback speed 1.0×")
        pressCaseButton("B")
        assertReadableAction(lcdText("Playback settings"))
        pressCaseButton("B")
        lcdText("Paused").assertIsDisplayed()
        compose.runOnIdle { assertEquals(eventCursor, fixture.cursor) }

        val timeline = lcdDescription("Replay timeline")
        timeline.performScrollTo().performTouchInput {
            swipe(center, Offset(right - 1f, centerY))
        }
        compose.runOnIdle { assertTrue("Dragging the timeline should advance Replay", fixture.cursor > eventCursor) }

        compose.mainClock.autoAdvance = false
        lcdText("Play").performScrollTo().performClick()
        compose.mainClock.advanceTimeByFrame()
        lcdText("Events").performClick()
        compose.mainClock.advanceTimeByFrame()
        lcdText("Playback").performClick()
        compose.mainClock.advanceTimeByFrame()
        lcdText("Playing").assertIsDisplayed()
        lcdText("Pause").performClick()
        compose.mainClock.advanceTimeByFrame()
        pressCaseButton("B")
        assertEquals(1, fixture.exits)
    }

    @Test fun replayMenuActionsReachPlaybackSettingsCorrectionsFilesAndClipTools() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("match_replay", Context.MODE_PRIVATE)
        val savedPreferences = preferences.all
        val archive = testArchive()
        val correction = ReplayTrainerCorrection(UUID.randomUUID().toString(), archive.matchId, 2 * SECOND,
            ReplayCorrectionKind.FAINT, ReplayCorrectionSide.OPPONENT, "Vaporeon", authorName = "LCD test trainer",
            createdAtMillis = 0)
        val temporary = File(context.cacheDir, archive.matchId).apply { check(mkdir()) }
        val privateContext = object : ContextWrapper(context) {
            override fun getFilesDir(): File = temporary
        }
        try {
            ReplayTrainerCorrectionStore(temporary).add(correction)
            val fixture = mountReplay(360, 1f, archive, privateContext)
            openView("Menu")
            click("Playback settings")
            val speed = lcdDescription("Replay speed")
            speed.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { setSpeed ->
                assertTrue(setSpeed(2f))
            }
            compose.runOnIdle { assertEquals(2f, fixture.speed, 0f) }

            click("Reset speed to 1×")
            compose.runOnIdle { assertEquals(1f, fixture.speed, 0f) }
            val blips = preferences.getBoolean("event_blips_enabled", false)
            val sounds = preferences.getBoolean("attack_sfx_enabled", true)
            click("Event blips: ${if (blips) "On" else "Off"}")
            click("Attack sounds: ${if (sounds) "On" else "Off"}")
            compose.runOnIdle {
                assertEquals(!blips, preferences.getBoolean("event_blips_enabled", false))
                assertEquals(!sounds, preferences.getBoolean("attack_sfx_enabled", true))
            }

            pressCaseButton("B")
            click("Trainer corrections")
            click("Add event")
            compose.onNodeWithText("Add a missing event").assertIsDisplayed()
            compose.onNodeWithText("Cancel").performClick()
            click("Export corrections")
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, fixture.pickers.last().action)
            click("Import corrections")
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, fixture.pickers.last().action)
            assertTrue("application/json" in fixture.pickers.last().getStringArrayExtra(Intent.EXTRA_MIME_TYPES).orEmpty())
            click("Pair match")
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, fixture.pickers.last().action)
            assertTrue("application/zip" in fixture.pickers.last().getStringArrayExtra(Intent.EXTRA_MIME_TYPES).orEmpty())
            assertEquals(3, fixture.pickers.size)

            pressCaseButton("B")
            click("Clips")
            click("Mark start")
            pressCaseButton("B")
            openView("Playback")
            pressDirection("Down")
            openView("Menu")
            click("Clips")
            click("End and save")
            compose.onNodeWithText("Save replay clip").assertIsDisplayed()
            compose.onNodeWithText("CANCEL").performClick()
            click("Clip library")
            assertEquals(1, fixture.clipLibraries)
        } finally {
            val edits = preferences.edit()
            for (key in listOf("event_blips_enabled", "attack_sfx_enabled")) {
                val oldValue = savedPreferences[key] as? Boolean
                if (oldValue == null) edits.remove(key) else edits.putBoolean(key, oldValue)
            }
            edits.apply()
            temporary.deleteRecursively()
        }
    }

    private fun verifyMenuLabels(width: Int, fontScale: Float) {
        val fixture = mountReplay(width, fontScale)
        val saveScreenshots = width == 360 && fontScale == 1f
        assertReadableText("Paused")
        for (view in listOf("Playback", "Events", "Menu")) {
            if (lcdUsesViewPicker()) assertReadableAction(lcdText("Change view"))
            openView(view)
            when (view) {
                "Playback" -> listOf("−1 sec", "Play", "+1 sec").forEach { assertReadableAction(lcdText(it)) }
                "Events" -> {
                    val previous = lcdDescription("Previous replay event")
                    val next = lcdDescription("Next replay event")
                    assertReadableAction(previous)
                    assertReadableAction(next)
                    next.performClick()
                    assertEquals(5 * SECOND, compose.runOnIdle { fixture.cursor })
                    ensureVisible(lcdText("Ninetales", substring = true)).assertReplayTextFits()
                    if (saveScreenshots) {
                        captureLcd("events")
                        focusAction(previous)
                        focusAction(next)
                    }
                }
            }
            if (saveScreenshots && view != "Events") {
                captureLcd(view.lowercase())
                if (view == "Playback") {
                    val views = listOf("Playback", "Events", "Menu")
                    val transport = listOf("−1 sec", "Play", "+1 sec")
                    assertCompactPlaybackRows(views, transport)
                    (views + transport).forEach { focusAction(lcdText(it)) }
                }
            }
        }

        val sections = mapOf(
            "Playback settings" to listOf("Slower by 0.1×", "Faster by 0.1×", "Reset speed to 1×",
                "Event blips:", "Attack sounds:", "Restart Replay"),
            "Trainer corrections" to listOf("Add event", "Export corrections", "Import corrections", "Pair match"),
            "Clips" to listOf("Mark start", "End and save", "Clip library"),
            "Match details" to emptyList(),
        )
        for ((section, actions) in sections) {
            val group = lcdText(section)
            assertReadableAction(group)
            if (saveScreenshots) focusAndActivate(group) else group.performClick()
            val menuBack = lcdText("Back to Menu")
            assertReadableAction(menuBack)
            if (saveScreenshots) focusAction(menuBack)
            actions.forEach {
                val action = lcdText(it, substring = it.endsWith(":"))
                assertReadableAction(action)
                if (saveScreenshots) focusAction(action)
            }
            if (section == "Match details") assertReadableText("Estimated energy")
            pressCaseButton("B")
        }
        assertReadableAction(lcdText("Exit Replay"))
        if (saveScreenshots) focusAction(lcdText("Exit Replay"))
    }

    @Test fun addEventSavesAConcessionFromTheReplayMenu() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val archive = testArchive()
        val temporary = File(context.cacheDir, archive.matchId).apply { check(mkdir()) }
        val privateContext = object : ContextWrapper(context) {
            override fun getFilesDir(): File = temporary
        }
        try {
            mountReplay(360, 1f, archive, privateContext)
            pressDirection("Down")
            openView("Menu")
            click("Trainer corrections")
            click("Add event")
            compose.onNodeWithText("Loss by concession").performScrollTo().performClick()
            compose.onNodeWithText("✓ Loss by concession").assertIsDisplayed()
            compose.onNodeWithText("Win by concession").performScrollTo().performClick()
            compose.onNodeWithText("Pokémon").assertDoesNotExist()
            compose.onNodeWithText("Move").assertDoesNotExist()
            compose.onNode(hasText("Your trainer name") and hasSetTextAction()).performScrollTo()
                .performTextInput("LCD test trainer")
            compose.onNodeWithText("Save").performClick()
            val store = ReplayTrainerCorrectionStore(temporary)
            compose.waitUntil(5_000) { store.list(archive.matchId).isNotEmpty() }
            val entry = store.list(archive.matchId).single()
            assertEquals(ReplayCorrectionKind.CONCESSION, entry.kind)
            assertEquals(ReplayCorrectionSide.OPPONENT, entry.side)
            assertEquals(SECOND, entry.matchOffsetNanos)
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Win by concession")).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            temporary.deleteRecursively()
        }
    }

    @Test fun recordedBestGuessExposesEvidenceAndSavesCorrectionOnTheSelectedFaint() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(base.filesDir, "best-guess-ui-fixture.json.gz")
        org.junit.Assume.assumeTrue("Stage the shield-withheld Clefable fixture first", input.isFile)
        val archive = java.util.zip.GZIPInputStream(input.inputStream()).use {
            MatchArchiveSerializer.deserialize(it.bufferedReader().readText())
        }
        val model = MatchReplayModel(archive)
        val faint = model.eventMarkers.single { it.bestGuess?.moveName == "Rock Tomb" }
        val temporary = java.nio.file.Files.createTempDirectory(base.cacheDir.toPath(), "guess-ui").toFile()
        val privateContext = object : ContextWrapper(base) { override fun getFilesDir(): File = temporary }
        try {
            mountReplay(360, 1f, archive, privateContext, faint.atNanos)
            openView("Events")
            ensureVisible(lcdText("Best guess: Rock Tomb")).assertIsDisplayed()
            ensureVisible(lcdText("Shield readings missing for this exchange", substring = true)).assertIsDisplayed()
            click("Trainer Correction")
            compose.onNode(hasText("Move") and hasSetTextAction()).performScrollTo().performTextReplacement("Earth Power")
            compose.onNode(hasText("Your trainer name") and hasSetTextAction()).performScrollTo().performTextReplacement("Test Trainer")
            compose.onNodeWithText("Save trainer report").performClick()
            val store = ReplayTrainerCorrectionStore(temporary)
            compose.waitUntil(5_000) { store.list(archive.matchId).isNotEmpty() }
            assertEquals(faint.id, store.list(archive.matchId).single().reviewedFaintMarkerId)
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasText("Trainer-corrected: Earth Power")).fetchSemanticsNodes().isNotEmpty()
            }
            ensureVisible(lcdText("Trainer-corrected: Earth Power")).assertIsDisplayed()
            ensureVisible(lcdText("Overdex best guess: Rock Tomb · no KO credit")).assertIsDisplayed()
        } finally {
            temporary.deleteRecursively()
        }
    }

    @Test fun matchStartCanShowAndHideItsTimelineSource() {
        val archive = testArchive()
        val go = MatchReplayModel(archive).eventMarkers.single {
            it.kind == com.example.overdex.battle.replay.ReplayEventMarkerKind.MATCH_START
        }
        mountReplay(360, 1f, archive, initialCursorNanos = go.atNanos)
        openView("Events")
        lcdText("Event sources").assertDoesNotExist()
        click("Show sources")
        ensureVisible(lcdText("Event sources")).assertIsDisplayed()
        val articleId = archive.articles.single { it.payload is ArchivedMatchStarted }.articleId
        ensureVisible(lcdText(articleId)).assertIsDisplayed()
        click("Hide sources")
        lcdText(articleId).assertDoesNotExist()
    }

    private fun mountReplay(
        width: Int,
        scale: Float,
        archive: MatchArchive = testArchive(),
        privateContext: Context? = null,
        initialCursorNanos: Long? = null,
        readyTimeoutMillis: Long = 15_000,
    ): Fixture {
        val fixture = Fixture(InstrumentationRegistry.getInstrumentation().targetContext, archive)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = scale),
                LocalContext provides (privateContext ?: LocalContext.current),
                LocalActivityResultRegistryOwner provides fixture,
            ) {
                var lcd by remember { mutableStateOf<(@androidx.compose.runtime.Composable () -> Unit)?>(null) }
                var up: () -> Unit = {}
                var down: () -> Unit = {}
                var left: () -> Unit = {}
                var right: () -> Unit = {}
                var a: () -> Unit = {}
                var b: () -> Unit = {}
                Box(Modifier.size(width.dp, 690.dp)) {
                    ODXFiShell(showBattleOverlay = false, lcdContent = lcd, lcdEdgeToEdgeContent = true,
                        onUp = { up() }, onDown = { down() }, onLeft = { left() }, onRight = { right() },
                        onA = { a() }, onB = { b() },
                    ) {
                        if (fixture.replayOpen) androidx.compose.runtime.key(fixture.replayArchive.matchId) {
                            MatchReplayScreen(fixture.replayArchive,
                                initialCursorNanos = initialCursorNanos,
                                onBack = { fixture.exits++ }, onLcdContentUpdate = { lcd = it },
                                onUp = { up = it }, onDown = { down = it }, onLeft = { left = it }, onRight = { right = it },
                                onA = { a = it }, onB = { b = it },
                                onPlaybackSpeedChange = { fixture.speed = it }, onOpenEditor = { fixture.clipLibraries++ },
                                pairedReplayScene = { scene, at -> fixture.cursor = at; scene },
                            )
                        }
                    }
                }
            }
        }
        compose.waitUntil(readyTimeoutMillis) { compose.onAllNodes(hasText("Paused")).fetchSemanticsNodes().isNotEmpty() }
        return fixture
    }

    private fun focusAndActivate(action: SemanticsNodeInteraction) {
        focusAction(action)
        pressCaseButton("A")
    }

    private fun focusAction(action: SemanticsNodeInteraction) {
        repeat(12) {
            if (action.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true) {
                action.assertIsDisplayed()
                assertFullyVisibleAction(action)
                return
            }
            pressDirection("Right")
        }
        error("The case buttons could not focus the LCD action")
    }

    private fun lcdUsesViewPicker(): Boolean =
        compose.onAllNodes(hasText("Change view") and hasAnyAncestor(hasTestTag(LCD_SURFACE)))
            .fetchSemanticsNodes().isNotEmpty()

    private fun openView(name: String) {
        if (lcdUsesViewPicker()) click("Change view")
        val tab = lcdText(name)
        assertReadableAction(tab)
        tab.performClick()
    }

    private fun click(name: String) = ensureVisible(lcdText(name)).performClick()

    private fun pressCaseButton(label: String) = compose.onNodeWithText(label).performClick()

    private fun pressDirection(label: String) = compose.onNodeWithContentDescription(label).performClick()

    private fun lcdText(label: String, substring: Boolean = false) =
        compose.onNode(hasText(label, substring = substring) and hasAnyAncestor(hasTestTag(LCD_SURFACE)))

    private fun lcdDescription(label: String) =
        compose.onNode(hasContentDescription(label) and hasAnyAncestor(hasTestTag(LCD_SURFACE)))

    private fun assertReadableText(label: String) = ensureVisible(lcdText(label)).assertReplayTextFits()

    private fun assertReadableAction(action: SemanticsNodeInteraction) {
        ensureVisible(action).assertReplayTextFits()
        assertFullyVisibleAction(action)
    }

    private fun assertFullyVisibleAction(action: SemanticsNodeInteraction) {
        val bounds = action.getUnclippedBoundsInRoot()
        val visibleBounds = action.getBoundsInRoot()
        val height = bounds.bottom - bounds.top
        val width = bounds.right - bounds.left
        assertTrue("Focused control can be fully revealed", visibleBounds.bottom - visibleBounds.top >= height - 1.dp)
        assertTrue("Control must fit within the LCD width", visibleBounds.right - visibleBounds.left >= width - 1.dp)
    }

    private fun assertCompactPlaybackRows(views: List<String>, transport: List<String>) {
        fun rowHeight(labels: List<String>): Dp {
            val bounds = labels.map { label ->
                val control = lcdText(label)
                control.assertIsDisplayed()
                assertFullyVisibleAction(control)
                control.getUnclippedBoundsInRoot()
            }
            return bounds.maxOf { it.bottom } - bounds.minOf { it.top }
        }
        val panel = compose.onNodeWithTag(LCD_SURFACE).getUnclippedBoundsInRoot()
        val height = rowHeight(views) + rowHeight(transport)
        assertTrue("Navigation and transport should use at most one third of the LCD ($height)",
            height <= (panel.bottom - panel.top) / 3 + 1.dp)
    }

    private fun captureLcd(view: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        File(context.cacheDir, "replay-lcd-$view.png").outputStream().use {
            compose.onNodeWithTag(LCD_SURFACE).captureToImage()
                .asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun ensureVisible(node: SemanticsNodeInteraction) = node.performScrollTo().assertIsDisplayed()

    private fun testArchive(): MatchArchive {
        val id = "replay-lcd-${UUID.randomUUID()}"
        fun event(key: String, time: Long, payload: ArchivedTestimonyPayload) =
            ArchivedRealityArticle(key, id, 0, 0, "TEST", payload, emptyList(), null, null, emptyList(), time)
        return MatchArchive(matchId = id, mediaIncluded = false, articles = listOf(
            event("go", SECOND, ArchivedMatchStarted),
            event("player", 2 * SECOND, ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Turtonator", 776)),
            event("opponent", 2 * SECOND, ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Vaporeon", 134)),
            event("switch", 5 * SECOND, ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Alolan Ninetales", 38)),
            event("return", 11 * SECOND, ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Vaporeon", 134)),
            event("end", 41 * SECOND, ArchivedMatchEnded("WIN")),
        ))
    }

    private class Fixture(context: Context, initialArchive: MatchArchive) : ActivityResultRegistryOwner {
        var replayOpen by mutableStateOf(true)
        var replayArchive by mutableStateOf(initialArchive)
        val pickers = mutableListOf<Intent>()
        var cursor = -1L
        var speed = 1f
        var exits = 0
        var clipLibraries = 0
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                                         input: I, options: ActivityOptionsCompat?) {
                pickers += contract.createIntent(context, input)
                dispatchResult(requestCode, Activity.RESULT_CANCELED, null)
            }
        }
    }

    private companion object {
        const val LCD_SURFACE = "instrument-lcd-surface"
        const val SECOND = 1_000_000_000L
    }
}

internal fun SemanticsNodeInteraction.assertReplayTextFits(): SemanticsNodeInteraction {
    val layouts = mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
    assertTrue("Expected a rendered label to measure", layouts.isNotEmpty())
    for (layout in layouts) {
        val label = layout.layoutInput.text.text
        val measurement = "${layout.size} / ${layout.multiParagraph.width}×${layout.multiParagraph.height} · $label"
        for (line in 0 until layout.lineCount) {
            assertFalse("LCD text ellipsized: $measurement", layout.isLineEllipsized(line))
            // Compose's paragraph bounds are fractional while its allocated size is integral.
            assertTrue("LCD text cropped horizontally: $measurement",
                layout.getLineLeft(line) >= -1f && layout.getLineRight(line) <= layout.size.width + 1f)
            assertTrue("LCD text cropped vertically: $measurement", layout.getLineBottom(line) <= layout.size.height + 1f)
        }
        assertEquals(measurement, label.length, layout.getLineEnd(layout.lineCount - 1))
    }
    return this
}
