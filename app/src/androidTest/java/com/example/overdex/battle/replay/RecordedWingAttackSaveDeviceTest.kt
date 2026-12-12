package com.example.overdex.battle.replay

import android.content.ContextWrapper
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.*
import com.example.overdex.battle.audio.LiveDepartureMoveSoundWitness
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.observation.*
import com.example.overdex.battle.reality.*
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.data.PokemonRepository
import com.example.overdex.data.local.PokedexDatabase
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedWingAttackSaveDeviceTest {
    @Test fun savedAudioCreditsTheFirstPlayableFrameBeforeEndingReview() = checkSave(openAtResult = false)

    @Test fun firstOpenAtResultFollowsTheLaterFaintWithoutReopening() = checkSave(openAtResult = true)

    private fun checkSave(openAtResult: Boolean) = runBlocking<Unit> {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(base.cacheDir, "wing-attack-0312-original.zip")
        assumeTrue("Requires the original November 26 Moondrop 3:12 archive", input.isFile)
        val hash = "5e0abcf836cc8c3b1c63b11a0bc9a30f90c4e612e0a3b6c0223ad90ead5249b3"
        assertEquals(hash, ReplayRetainedAudioRecovery.sha(input.readBytes()))
        val archiveRoot = File(base.filesDir, "match_archives").apply { mkdirs() }
        // FileProvider caches one root per authority for the whole test process.
        FileProvider.getUriForFile(base, "${base.packageName}.archive-files", File(archiveRoot, "completed.odxmatch.zip"))
        val scratch = java.nio.file.Files.createTempDirectory(archiveRoot.toPath(), "wing-save-").toFile()
        val context = object : ContextWrapper(base) {
            override fun getFilesDir() = scratch
            override fun getCacheDir() = File(scratch, "cache").apply { mkdirs() }
        }
        val repo = PokemonRepository(PokedexDatabase.getDatabase(base).pokemonDao(),
            LocalSpriteProvider(base.assets), GameMasterLoader(base))
        val original = input.inputStream().use { MatchArchivePackageReader.read(it, scratch,
            MatchArchivePackageReader.ArtifactPolicy.IMPORT_AND_VERIFY) }
        val ledger = InMemoryRealityTimeline()
        val id = MatchId(original.matchId)
        val match = Match(original.matchId, custody = InMemoryTestimonyCustody(), realityTimeline = ledger, pokemonKnowledge = repo)
        val directory = ArchiveDirectoryManager(context)
        suspend fun save(): Uri {
            match.awaitArchiveEvidencePublished()
            return requireNotNull(directory.exportMatch(id, ledger, requestedFileName = "completed.odxmatch.zip"))
        }
        fun read(uri: Uri) = requireNotNull(base.contentResolver.openInputStream(uri)).use(MatchArchivePackageReader::read)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = ReplayPreparationCoordinator(context, scope, MutableStateFlow(true),
            repo::getPokemonByName, repo::getAllSpeciesNames)
        val firstRevisionReady = CompletableDeferred<Unit>()
        var openReplay: Deferred<ReplayPreparationState>? = null
        try {
            assertTrue(original.articles.none { it.payload is ArchivedFinishingHitCredited || it.payload is ArchivedDepartureFastMoveSoundMeasured })
            assertTrue(original.articles.zipWithNext().all { (a, b) -> a.recordedAt <= b.recordedAt })
            LiveDepartureMoveSoundWitness(context).start(match)
            var resultSave: Uri? = null
            var refreshRequested = false
            for (inputRow in original.articles) {
                val payload = runCatching { ProcessingArchiveInput.restore(inputRow) }
                    .getOrElse { inputRow.terminalFinishRecord()?.payload ?: throw it }
                val row = RealityArticle(ArticleId(inputRow.articleId), inputRow.perceivedAt, inputRow.recordedAt,
                    SourceId(inputRow.sourceId), payload, inputRow.predecessorIds.map(::ArticleId), inputRow.confidence,
                    inputRow.sequenceNumber, inputRow.evidenceReferences, id, inputRow.monotonicTimeNanos)
                ledger.append(row)
                match.publishToArticleStreams(row)
                if (payload is MatchEnded) {
                    resultSave = save()
                    assertTrue(read(resultSave).articles.none { (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.speciesName == "Vaporeon" })
                    if (openAtResult) {
                        val openedUri = resultSave
                        coordinator.warm(openedUri)
                        openReplay = scope.async {
                            coordinator.observe(openedUri).first { state ->
                                if (state.complete) {
                                    val replay = requireNotNull(state.replay) { state.error.orEmpty() }
                                    val credited = replay.archive.articles.any { article ->
                                        val credit = article.payload as? ArchivedFinishingHitCredited
                                        credit?.valid == true && credit.recipientSpeciesName == "Vaporeon" && credit.moveKind == "FAST"
                                    }
                                    if (!credited) firstRevisionReady.complete(Unit)
                                    credited
                                } else false
                            }
                        }
                        withTimeout(240_000) { firstRevisionReady.await() }
                    }
                } else if (resultSave != null && shouldRefreshCompletedMatchArchive(row, id)) {
                    refreshRequested = true
                }
            }
            assertTrue("Late evidence must trigger refresh of the same archive", refreshRequested)
            val uri = save()
            assertEquals(resultSave, uri)
            val saved = read(uri)
            val faint = saved.articles.single { (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.speciesName == "Vaporeon" }
            val sound = saved.articles.single { it.payload is ArchivedDepartureFastMoveSoundMeasured }
            val decisions = saved.articles.filter { (it.payload as? ArchivedFinishingHitCredited)?.faintArticleId == faint.articleId }
            val decision = decisions.single { (it.payload as ArchivedFinishingHitCredited).moveKind == "FAST" }
            assertEquals(decision, decisions.last())
            val credit = decision.payload as ArchivedFinishingHitCredited
            assertTrue(credit.valid)
            assertEquals("Golbat", credit.attackerSpeciesName)
            assertEquals("Wing Attack", credit.moveName)
            assertEquals(sound.articleId, credit.moveArticleId)
            val go = saved.articles.single { it.payload is ArchivedMatchStarted }.monotonicTimeNanos!!
            assertEquals(71.327, (credit.moveSourceAtNanos - go) / 1e9, .001)
            assertEquals(72.244, (credit.landingAtNanos - go) / 1e9, .001)

            fun checkLanding(model: MatchReplayModel) {
                val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }
                assertEquals("Faint · Vaporeon · Wing Attack by Golbat", marker.label)
                val link = requireNotNull(marker.finishingAttribution)
                assertTrue(decision.articleId in link.corroboratingArticleIds)
                assertEquals(credit.landingAtNanos, link.landingAtNanos)
                assertEquals(1, model.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAST_MOVE && it.finishingAttribution == link })
                val scene = model.sceneAt(link.landingAtNanos)
                assertEquals("Golbat", scene.player?.speciesName)
                assertEquals("Vaporeon", scene.opponent?.speciesName)
                assertTrue(scene.opponent!!.isFainted)
                val landed = scene.fastMoveActions.single { it.side == "PLAYER" }
                assertEquals(link, landed.finishingAssociation)
                assertEquals(1f, landed.progress, 0f)
            }
            if (openAtResult) {
                coordinator.warm(uri)
                checkLanding(requireNotNull(withTimeout(240_000) { requireNotNull(openReplay).await() }.replay).model)
                return@runBlocking
            }
            assertFalse(File(context.cacheDir, "replay-review").exists())
            var checkedPreview = false
            val final = prepareReplay(context, saved, uri,
                ReplayReferenceLookup.fromRepository(repo::getPokemonByName, repo::getAllSpeciesNames), { update ->
                    if (!checkedPreview && update.replay != null) {
                        assertFalse(update.complete)
                        checkLanding(update.replay.model)
                        checkedPreview = true
                    }
                }, openSavedRevision = { requireNotNull(base.contentResolver.openInputStream(uri)) })
            assertTrue("Expected a cold first playable preview", checkedPreview)
            checkLanding(requireNotNull(final.replay).model)
            assertEquals(hash, ReplayRetainedAudioRecovery.sha(input.readBytes()))
        } finally {
            scope.cancel()
            match.release()
            scratch.deleteRecursively()
        }
    }
}
