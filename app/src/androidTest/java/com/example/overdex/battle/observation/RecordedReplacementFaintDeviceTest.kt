package com.example.overdex.battle.observation

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.*
import com.example.overdex.battle.replay.*
import com.example.overdex.ui.ReplayBlanchePlaybackDeviceTest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Original Moondrop save staged in the disposable emulator's private files directory. */
class RecordedReplacementFaintDeviceTest {
    @Test fun golbatUsesNativePromptWithoutBallEvidenceAndKeepsCreditSeparate() = runBlocking {
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.filesDir, "recorded-replacement-fixture.zip")
        assumeTrue("Stage the original Nov 23 17:32 archive, not an annotated copy", file.isFile)
        ReplayBlanchePlaybackDeviceTest().ensureTextRecognitionModule(context, true, "replacement-mlkit-preflight.txt")
        val original = file.inputStream().use { MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY) }
        assertEquals("959a2df1-cf0b-4d89-88f8-71a9230e10d3", original.matchId)
        val prepared = ReplaySavedReplacementReader.review(original) { file.inputStream() }
        val prompts = prepared.articles.drop(original.articles.size)
        val first = prompts.single { "e3d027ca-66b0-4048-8a7d-f0b3901fa124" in it.evidenceReferences.orEmpty() }
        assertTrue((first.payload as ArchivedForcedReplacementPromptWitnessed).rawText.contains("Switch in a new", true))

        fun strip(input: MatchArchive, keepPrompt: Boolean): MatchArchive {
            val excluded = input.articles.filter { row ->
                when (val p = row.payload) {
                    is ArchivedPlayerPokeBallCountMeasured, is ArchivedActivePokemonFaintedWitnessed,
                    is ArchivedFinishingHitCredited -> true
                    is ArchivedOpponentBattleResourceCountMeasured -> p.resource == "POKE_BALLS"
                    is ArchivedCropCaptured -> p.cropName.contains("PokeBalls", true)
                    is ArchivedForcedReplacementPromptWitnessed -> !keepPrompt
                    else -> row.sourceId.startsWith("PLAYER_SWITCH_BALL_RESERVATION")
                }
            }.mapTo(mutableSetOf()) { it.articleId }
            do {
                val n = excluded.size
                input.articles.filter { r -> (r.predecessorIds + r.evidenceReferences.orEmpty()).any { it in excluded } }
                    .forEach { excluded += it.articleId }
            } while (excluded.size != n)
            return input.copy(articles = input.articles.filterNot { it.articleId in excluded })
        }
        val ids = mapOf("Golbat" to 42, "Gallade" to 475, "Dusknoir" to 477, "Jumpluff" to 189, "Abomasnow" to 460)
        fun faints(archive: MatchArchive): List<ReplayEventMarker> {
            val model = MatchReplayModel(archive, ids)
            val go = model.matchStartNanos!!
            return model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT && it.side == "PLAYER" &&
                it.atNanos - go in 24_000_000_000L..35_000_000_000L }
        }
        assertTrue(faints(strip(prepared, false)).isEmpty())
        val faint = faints(strip(prepared, true)).single()
        assertTrue(faint.label.contains("Golbat"))
        assertTrue(first.articleId in faint.sourceArticleIds)
        assertTrue(faint.faintTiming is ReplayFaintTiming.Window)
        assertNull(faint.finishingAttribution)
        assertEquals(1, faints(prepared).size)
        val noBalls = strip(prepared, true)
        val prompt = first.payload as ArchivedForcedReplacementPromptWitnessed
        val shieldText = "Use a Protect Shield?"
        val shieldInstead = first.copy(payload = prompt.copy(rawText = shieldText,
            ocr = prompt.ocr.copy(rawText = shieldText, acceptedText = shieldText)))
        assertTrue(faints(noBalls.copy(articles = noBalls.articles.map {
            if (it.articleId == first.articleId) shieldInstead else it
        })).isEmpty())

        val boundary = first.copy(articleId = "test-only-observation-reset", payload = ArchivedObservationRestartedByUser,
            monotonicTimeNanos = first.monotonicTimeNanos!! - 100_000_000L)
        assertTrue(faints(noBalls.copy(articles = noBalls.articles + boundary)).isEmpty())

        val model = MatchReplayModel(noBalls, ids)
        val go = model.matchStartNanos!!
        val livingSwitch = model.eventMarkers.filter { it.side == "PLAYER" &&
            it.atNanos - go in 63_000_000_000L..66_000_000_000L }
        assertTrue(livingSwitch.any { it.kind == ReplayEventMarkerKind.ACTIVE_CHANGE && it.label.contains("Jumpluff") })
        assertTrue(livingSwitch.none { it.kind == ReplayEventMarkerKind.FAINT })
    }
}
