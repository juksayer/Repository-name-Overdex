package com.example.overdex.battle.replay

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchEndAttackCredit
import com.example.overdex.battle.archive.ReplayArchiveAccess
import com.example.overdex.battle.archive.ReplayArchiveIndexCache
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.data.PokemonRepository
import com.example.overdex.data.local.PokedexDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Use a clean emulator, the original Pixel archive and its separate saved reader observations.
 * The observations avoid rerunning OCR. They supply neither a draw nor either finishing credit.
 * Pass -e freshReview true on a device with OCR installed to exercise all saved-media readers. */
class RecordedSimultaneousReplayOpenDeviceTest {
    /** Isolate index cost from model construction, alternating order to limit warm-up bias. */
    @Test fun compareValidatedIndexWithFullLocalRecordScan() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("profileIndex") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "pixel-1255.zip")
        val directory = kotlin.io.path.createTempDirectory(context.cacheDir.toPath(), "index-profile-").toFile()
        try {
            val store = ReplayArchiveIndexCache(directory, android.os.Build.FINGERPRINT)
            fun measure(run: Int, reuse: Boolean): ByteArray {
                val start = SystemClock.elapsedRealtime()
                val access = ReplayArchiveAccess(file::inputStream, store.takeIf { reuse }) {}
                return access.use {
                    it.entries(emptySet()).close()
                    val elapsed = SystemClock.elapsedRealtime() - start
                    assertEquals(reuse && run >= 0, it.reusedIndex)
                    Log.i("ODX_TIE_OPEN", "indexRun=$run reused=${it.reusedIndex} elapsedMs=$elapsed")
                    requireNotNull(it.archiveDigest)
                }
            }
            val original = measure(-1, true)
            repeat(args.getString("timingRuns")?.toInt() ?: 4) { run ->
                assertArrayEquals(original, measure(run, run % 2 == 0))
                assertArrayEquals(original, measure(run, run % 2 != 0))
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    /** Opt-in timing control for a device without the text recognition download. Index a
     * fresh revision each run, then independently time badges, credit and uncached audio.
     * Use the original visual readings with the newly computed sound for the playback check. */
    @Test fun freshEndingAudioWithSavedVisualReadings() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("profileAudio") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "pixel-1255.zip")
        val observations = File(context.cacheDir, "pixel-1255-readings.json")
        val saved = Json { ignoreUnknownKeys = true }
            .decodeFromString<CachedReplayReview>(observations.readText().substringAfter('\n')).evidence
        val original = file.inputStream().use(MatchArchivePackageReader::read)
        assertEquals("1b24f040-1a4b-4306-9b5a-e73f64200780", original.matchId)
        val participants = setOf(979, 711, 171, 765, 823, 302)
        val repository = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repository::getPokemonByName, repository::getAllSpeciesNames)
        val moves = MatchReplayModel.audioParticipantNames(original, saved.identities).flatMap {
            lookup.fastMoves(it) + lookup.chargedMoves(it)
        }.distinct()
        var fresh: ReplayAudioRecovery? = null
        repeat(args.getString("timingRuns")?.toInt() ?: 1) { run ->
            var opens = 0
            ReplayArchiveAccess({ opens++; file.inputStream() }, {}).use { access ->
                val start = SystemClock.elapsedRealtime()
                access.entries(emptySet()).close()
                val indexed = SystemClock.elapsedRealtime()
                assertNotNull(access.archiveDigest)
                val badges = reviewSavedPlayerSwitchBalls(original, access)
                assertFalse(badges.blocked)
                val counted = SystemClock.elapsedRealtime()
                val credited = MatchEndAttackCredit.review(context, badges.archive, access)
                val reviewed = SystemClock.elapsedRealtime()
                val result = ArchivedEndingAudioRecognizer.recognize(credited, moves, participants, access, null,
                    { path -> context.assets.open(path).use { it.readBytes() } })
                val done = SystemClock.elapsedRealtime()
                val encoded = Json.encodeToString(ReplayAudioRecovery.serializer(), result)
                Log.i("ODX_TIE_OPEN", "run=$run indexMs=${indexed-start} badgeMs=${counted-indexed} " +
                    "creditMs=${reviewed-counted} freshAudioMs=${done-reviewed} mediaOpens=$opens " +
                    "audioSha=${ReplayRetainedAudioRecovery.sha(encoded.encodeToByteArray())}")
                assertEquals(1, opens)
                assertFalse(result.hasReaderFailure)
                // The order of unavailable reference names depends on the catalogue traversal.
                assertEquals(saved.audio.copy(unavailableReferences = saved.audio.unavailableReferences.sorted()),
                    result.copy(unavailableReferences = result.unavailableReferences.sorted()))
                fresh = result
            }
        }
        val state = prepareReplay(context, original, Uri.fromFile(file), lookup, {},
            openSavedRevision = { file.inputStream() }, sharedReadings = saved.copy(audio = requireNotNull(fresh)))
        assertDraw(state)
    }

    @Test fun originalTieOpensWithOneAudioPassAndTwoLandings() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "pixel-1255.zip")
        val observations = File(context.cacheDir, "pixel-1255-readings.json")
        val args = InstrumentationRegistry.getArguments()
        val fresh = args.getString("freshReview") == "true"
        assumeTrue(file.isFile && (fresh || observations.isFile))
        val repeats = args.getString("timingRuns")?.toInt() ?: 1
        val diskReview = args.getString("diskReview") == "true"
        require(!(fresh && diskReview))
        val saved = if (fresh) null else Json { ignoreUnknownKeys = true }
            .decodeFromString<CachedReplayReview>(observations.readText().substringAfter('\n'))
        if (diskReview && args.getString("seedDisk") != "false") {
            // Seed only the observations on the test device, outside the timed openings.
            // The original LOSS has no retained WIN-frame key or extra send-in IDs.
            val original = file.inputStream().use(MatchArchivePackageReader::read)
            assertEquals("1b24f040-1a4b-4306-9b5a-e73f64200780", original.matchId)
            ReplayArchiveAccess(file::inputStream) {}.use { access ->
                val badges = reviewSavedPlayerSwitchBalls(original, access)
                assertFalse(badges.blocked)
                val credited = MatchEndAttackCredit.review(context, badges.archive, access)
                val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
                val cache = requireNotNull(ReplayReviewCache.open(File(context.cacheDir, "replay-review"),
                    installed, credited, access))
                cache.writePreparedReview(cache.key(listOf("prepared-review-v29")), requireNotNull(saved), false)
            }
        }
        val repository = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repository::getPokemonByName, repository::getAllSpeciesNames)
        repeat(repeats) { run ->
            val start = SystemClock.elapsedRealtime()
            val original = file.inputStream().use(MatchArchivePackageReader::read)
            val loaded = SystemClock.elapsedRealtime()
            assertEquals("1b24f040-1a4b-4306-9b5a-e73f64200780", original.matchId)
            assertTrue(original.articles.any { it.payload == ArchivedMatchEnded("LOSS") })
            var mediaOpens = 0
            val state = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pinned ->
                prepareReplay(context, original, Uri.fromFile(file), lookup, { update ->
                    if (diskReview) assertNotEquals("CHECKING SAVED ANNOUNCEMENTS", update.progress.stage)
                }, openSavedRevision = {
                    mediaOpens++
                    Os.lseek(pinned.fileDescriptor, 0, OsConstants.SEEK_SET)
                    ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(pinned.fileDescriptor))
                }, sharedReadings = if (diskReview) null else saved?.evidence)
            }
            val ready = SystemClock.elapsedRealtime()
            if (fresh) Log.i("ODX_TIE_OPEN", "archive review mediaOpens=$mediaOpens elapsedMs=${ready - start} " +
                "playable=${state.playableReplay != null} error=${state.error}")
            if (args.getString("measureBaseline") != "true") assertEquals(1, mediaOpens)
            assertDraw(state)
            if (diskReview) assertEquals(saved?.evidence, state.playableReplay?.reviewEvidence)
            // An independent call controls for time spent in the audio matcher on the same input.
            var opens = 0
            val reviewStart = SystemClock.elapsedRealtime()
            val reviewed = MatchEndAttackCredit.review(context, original) { opens++; file.inputStream() }
            val reviewMs = SystemClock.elapsedRealtime() - reviewStart
            assertSame(reviewed, MatchEndAttackCredit.review(context, reviewed) { error("Repeated audio review") })
            Log.i("ODX_TIE_OPEN", "run=$run loadMs=${loaded - start} readyMs=${ready - start} " +
                "audioMs=$reviewMs audioOpens=$opens mediaOpens=$mediaOpens")
            assertEquals(args.getString("expectedAudioOpens")?.toInt() ?: 1, opens)
        }
    }

    private fun assertDraw(state: ReplayPreparationState) {
        val model = requireNotNull(state.playableReplay) { state.error ?: "Replay unavailable" }.model
        val hits = model.finishingAttributions
        val landing = hits.map { it.landingAtNanos }.distinct().single()
        val scene = model.sceneAt(landing)
        assertEquals(2, scene.fastMoveActions.count { it.finishingAssociation != null && it.progress == 1f })
        assertEquals(listOf("Faint · Annihilape · Incinerate by Gourgeist", "Faint · Gourgeist · Low Kick by Annihilape"),
            model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT }.takeLast(2).map { it.label })
        assertEquals("DRAW", model.sceneAt(requireNotNull(model.matchEndNanos)).outcome)
        model.sceneAt(landing - 5_000_000_000L)
        assertEquals(scene, model.sceneAt(landing))
    }
}
