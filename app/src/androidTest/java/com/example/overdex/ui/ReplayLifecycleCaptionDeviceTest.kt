package com.example.overdex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.*
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.ui.screens.observatory.ReplayBattlefield
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReplayLifecycleCaptionDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun nativeReplaySurfaceShowsHandoffFaintAndReplacementThenRewinds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val second = 1_000_000_000L
        fun row(id: String, seconds: Long, payload: ArchivedTestimonyPayload, source: String = "TEST") =
            ArchivedRealityArticle(id, "test", seconds * 1000, seconds * 1000, source,
                payload, emptyList(), null, null, emptyList(), seconds * second)
        fun seen(id: String, seconds: Long, name: String, dex: Int) =
            row(id, seconds, ArchivedActivePokemonSpeciesWitnessed("PLAYER", name, dex), "PLAYER_SPECIES_OVERLAY_PIPELINE")
        val synthetic = MatchReplayModel(MatchArchive(matchId = "test", articles = listOf(
            row("start", 0, ArchivedMatchStarted),
            seen("lead", 1, "Turtonator", 776),
            seen("switch", 5, "Camerupt", 323),
            row("faint", 10, ArchivedActivePokemonFaintedWitnessed("PLAYER", "Camerupt", 323, "POKE_BALLS")),
            seen("replace", 14, "Gourgeist", 711),
        )))
        val recorded = File(context.cacheDir, "replay-lifecycle-real.odxmatch.zip").takeIf(File::isFile)?.let {
            MatchReplayModel(it.inputStream().use(MatchArchivePackageReader::read))
        }
        var model by androidx.compose.runtime.mutableStateOf(synthetic)
        var cursor by mutableLongStateOf(5 * second)
        compose.setContent {
            Box(Modifier.size(330.dp, 360.dp)) { ReplayBattlefield(model.sceneAt(cursor), cursor, context) }
        }
        fun displayed(text: String) = compose.onNodeWithText(text, substring = true).assertIsDisplayed()
        displayed("Camerupt is now active!")
        compose.runOnIdle { cursor = 10 * second }
        displayed("Camerupt fainted!")
        compose.runOnIdle { cursor = 14 * second }
        displayed("Go, Gourgeist!")
        compose.runOnIdle { cursor = 5 * second }
        displayed("Camerupt is now active!")
        if (recorded != null) {
            val marker = recorded.eventMarkers.first { it.lifecycleAnnouncement?.contains("Gourgeist") == true }
            val label = requireNotNull(marker.lifecycleAnnouncement)
            compose.runOnIdle { model = recorded; cursor = marker.atNanos }
            assertTrue(model.sceneAt(cursor).lifecycleAnnouncement.orEmpty().contains(label))
            displayed(label)
        }
    }
}
