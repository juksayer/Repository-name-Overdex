package com.example.overdex.battle.observation

import com.example.overdex.data.*
import com.example.overdex.model.*
import com.example.overdex.battle.archive.*
import com.example.overdex.battle.artifact.AudioArtifactReference
import com.example.overdex.battle.artifact.AudioArtifactStore
import com.example.overdex.battle.audio.LiveDepartureMoveSoundWitness
import com.example.overdex.battle.audio.LiveLocalizedCryWitness
import com.example.overdex.battle.audio.WavPcm16
import com.example.overdex.battle.audio.CryWaveformReference
import com.example.overdex.battle.audio.LivePcmChunk
import com.example.overdex.battle.audio.Pcm16Audio
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.InMemoryRealityTimeline
import com.example.overdex.battle.replay.MatchReplayModel
import com.example.overdex.battle.replay.ReplayEventMarkerKind
import com.example.overdex.battle.replay.ReplayAudioReference
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile

/** The source is a compact archive. Replay's recovered banners, audio and credit are never inputs. */
internal class RecordedLiveCradilyExchange {
    fun verify(source: File, knowledge: PokemonKnowledge, readAsset: (String) -> ByteArray,
               withholdCount: Boolean, earlyAudio: Boolean = false) = runBlocking<Unit> {
        assertEquals(ARCHIVE_HASH, digestFile(source))
        ZipFile(source).use { zip ->
            val timeline = InMemoryRealityTimeline()
            val archive = MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use { it.readText() })
            val start = archive.articles.single { it.payload is ArchivedMatchStarted }
            val go = requireNotNull(start.monotonicTimeNanos)
            val clip = archive.articles.single { (it.payload as? ArchivedAudioCaptured)?.sha256 == CLIP_HASH }
            val cry = archive.articles.single { it.payload is ArchivedBattleCryLocalized && clip.articleId in it.evidenceReferences.orEmpty() }
            val crySequence = requireNotNull(cry.sequenceNumber)
            val clipSequence = requireNotNull(clip.sequenceNumber)
            val nativeFaint = archive.articles.single { (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.speciesName == "Cradily" }
            assertTrue(nativeFaint.sequenceNumber!! < clipSequence && clipSequence < crySequence)
            // Only direct observations read by the live components in this exchange are replayed.
            // Custody sequence (not capture time) places the Cradily audio after Ludicolo and the lost ball.
            // Witness outputs for the repeat cry, faint, Fast Move identity/use and finishing credit are regenerated.
            val inputs = archive.articles.filter { row ->
                row.sequenceNumber != null && isSourceInput(row) && !(withholdCount &&
                    (row.payload as? ArchivedOpponentBattleResourceCountMeasured)?.let {
                        it.resource == "POKE_BALLS" && it.visibleCount < 3
                    } == true)
            }.sortedBy { it.sequenceNumber }
            assertEquals(inputs.size, inputs.distinctBy { it.sequenceNumber }.size)
            // Counterfactual arrival only. Restore exactly the same payload, artifact, source times and IDs.
            val windowEndWall = clip.perceivedAt + (clip.payload as ArchivedAudioCaptured).durationNanos / 1_000_000
            val simulatedArrival = if (earlyAudio) mapOf(clip.articleId to windowEndWall, cry.articleId to windowEndWall)
                else emptyMap()
            val inputBoundary = if (earlyAudio) requireNotNull(inputs.first {
                it.recordedAt >= windowEndWall
            }.sequenceNumber) else clipSequence
            val ledger = InMemoryTestimonyCustody()
            val custody = CapturedCoordinatorCustody(ledger)
            val originals = mutableMapOf<Long, ArchivedRealityArticle>()
            val wallClock = AtomicLong()
            val match = Match(archive.matchId, custody = custody, realityTimeline = timeline,
                pokemonKnowledge = knowledge, recordArticleId = { sequence ->
                    synchronized(originals) {
                        val original = originals[sequence]
                        if (original != null) wallClock.accumulateAndGet(
                            simulatedArrival[original.articleId] ?: original.recordedAt, ::maxOf)
                        ArticleId(original?.articleId ?: "regenerated-$sequence")
                    }
                }, publicationClockMillis = wallClock::get)
            val faintWitness = PokemonFaintWitness()
            // Regenerate the repeat from original localized sightings. Fresh PCM is never supplied here.
            val cryWitness = LiveLocalizedCryWitness(object : AudioArtifactStore {
                override fun preserveWav(bytes: ByteArray) = error("No new microphone input")
            }, { _, _ -> }, emptyFlow(), { emptyList() })
            val soundWitness = LiveDepartureMoveSoundWitness(
                readClip = { artifact -> zip.getEntry(artifact.relativePath)?.let { zip.getInputStream(it).use { input -> input.readBytes() } } },
                loadReferences = { _, _ -> references(readAsset) }
            )
            fun feed(rows: List<ArchivedRealityArticle>) {
                rows.forEach { row ->
                    val payload = ProcessingArchiveInput.restore(row)
                    synchronized(originals) {
                        val record = ledger.submitTestimony(SourceId(row.sourceId), payload, row.perceivedAt, row.confidence,
                            row.evidenceReferences.orEmpty(), requireNotNull(row.monotonicTimeNanos))
                        originals[record.sequenceNumber] = row
                    }
                }
            }
            fun faints() = timeline.getArticles().filter { (it.payload as? ActivePokemonFaintedWitnessed)?.speciesName == "Cradily" }
            fun credits() = timeline.getArticles().filter { (it.payload as? FinishingHitCredited)?.recipientSpeciesName == "Cradily" }
            suspend fun drain() {
                match.awaitAcceptedEvidencePublished()
                // A faint witness can itself submit a new row while the first snapshot drains.
                match.awaitAcceptedEvidencePublished()
            }

            try {
                withTimeout(120_000) {
                    faintWitness.start(match)
                    cryWitness.start(match)
                    soundWitness.start(match)
                    feed(inputs.filter { it.sequenceNumber!! < inputBoundary })
                    drain()
                    assertEquals(if (withholdCount || earlyAudio) 0 else 1, faints().size)
                    assertTrue("The original older Fast Moves cannot be recycled for the KO", credits().isEmpty())
                    feed(listOf(clip))
                    drain()
                    assertTrue("Receiving a file does not name its contents", credits().isEmpty())
                    feed(listOf(cry))
                    // Neither a later observation nor a MatchEnded event is delivered while awaiting the decision.
                    val effect = withTimeoutOrNull(20_000) { match.articles.first { it.payload is DepartureFastMoveSoundMeasured } }
                        ?: error("No fast effect after native cry. Delivered " + timeline.getArticles().mapNotNull { row ->
                            when (val p = row.payload) {
                                is ActivePokemonSpeciesWitnessed -> "${p.side}:${p.speciesName}"
                                is FastMoveIdentified -> "${p.side}:${p.moveName}"
                                is BattleCryLocalized -> "cry:${p.speciesId}"
                                is RepeatCryDepartureCandidateObserved -> "repeat:${p.speciesId}:${p.side}"
                                else -> null
                            }
                        }.distinct())
                    drain()
                    assertEquals("Confusion", (effect.payload as DepartureFastMoveSoundMeasured).moveName)
                    assertEquals(cry.monotonicTimeNanos, effect.monotonicTimeNanos)
                    if (earlyAudio) {
                        assertTrue("Audio arrived before the independent ball decrease", faints().isEmpty())
                        assertTrue("Cry and Confusion alone cannot award credit", credits().isEmpty())
                        // Deliver subsequent independent observations one at a time. Both the named
                        // loss and its inline credit must become available on the same input.
                        for (row in inputs.filter { it.sequenceNumber!! in inputBoundary until clipSequence }) {
                            val hadCredit = credits().isNotEmpty()
                            feed(listOf(row))
                            drain()
                            if (!hadCredit && credits().isNotEmpty()) {
                                val decision = credits().single()
                                assertTrue("Replacement HP is independent of the recovered sound", row.payload is ArchivedActiveHpBarMeasured)
                                assertTrue(row.articleId in nativeFaint.evidenceReferences.orEmpty())
                                assertTrue(row.articleId in faints().single().evidenceReferences.orEmpty())
                                assertEquals(row.recordedAt, decision.recordedAt)
                                println("Earlier audio: first credit after input ${row.sequenceNumber} " +
                                    "${row.sourceId}, simulated publication ${decision.recordedAt - start.perceivedAt} ms after GO")
                            }
                            assertEquals("After original custody ${row.sequenceNumber}", faints().size, credits().size)
                        }
                        if (!withholdCount) {
                            val faint = faints().single()
                            val credit = credits().single()
                            assertEquals("Credit published with independent faint", faint.recordedAt, credit.recordedAt)
                            assertTrue("Earlier than original cry", credit.recordedAt < cry.recordedAt)
                        }
                    }
                    val resolved = credits()
                    if (withholdCount) {
                        assertTrue(faints().isEmpty())
                        assertTrue("The same cry and acoustic effect alone cannot prove a loss", resolved.isEmpty())
                    } else {
                        val faint = faints().single()
                        assertEquals(nativeFaint.monotonicTimeNanos, faint.monotonicTimeNanos)
                        assertTrue(nativeFaint.articleId != faint.id.value)
                        val link = resolved.single().payload as FinishingHitCredited
                        assertEquals(faint.id.value, link.faintArticleId)
                        assertEquals("Gallade", link.attackerSpeciesName)
                        assertEquals("Confusion", link.moveName)
                        assertEquals("FAST", link.moveKind.toString())
                        assertEquals(clip.articleId, link.moveArticleId)
                        assertEquals(clip.monotonicTimeNanos, link.moveSourceAtNanos)
                        assertTrue(effect.id.value in resolved.single().evidenceReferences.orEmpty())
                        assertEquals(link, DroidballOverlayPresentation.finishingCredit.value?.decision)
                        assertEquals(cry.articleId, link.cryArticleId)
                        assertEquals(36.058, (link.landingAtNanos - go) / 1e9, .001)
                        assertTrue(link.valid)
                        assertTrue(DroidballOverlayPresentation.opponentSpecies.value.single { it.speciesName == "Cradily" }.isFainted)
                        // Later switches, HP observations and charges must not duplicate or retract this credit.
                        feed(inputs.filter { it.sequenceNumber!! > crySequence })
                        drain()
                        assertEquals(listOf(faint), faints())
                        assertEquals(resolved, credits())
                        // Render only what a new live archive would contain, without a saved Replay analysis.
                        val captured = archive.copy(articles = timeline.getArticles().map(RealityArticleArchiveMapper::map))
                        val saved = MatchArchiveSerializer.serialize(captured.forExport(MatchArchiveExportMode.COMPACT_CITED_EVIDENCE))
                        val replay = MatchReplayModel(MatchArchiveSerializer.deserialize(saved),
                            mapOf("Gallade" to 475, "Cradily" to 346))
                        val replayLink = replay.finishingFastMoveAssociations.single { it.recipientSpeciesName == "Cradily" }
                        assertEquals(link.attackerSpeciesName, replayLink.attackerSpeciesName)
                        assertEquals(link.moveName, replayLink.moveName)
                        assertEquals(link.landingAtNanos, replayLink.landingAtNanos)
                        assertNull(replayLink.reception)
                        val marker = replay.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && it.label.contains("Cradily") }
                        assertTrue(marker.label, marker.label.contains("Confusion by Gallade"))
                        val landing = replay.sceneAt(link.landingAtNanos).fastMoveActions.single { it.finishingAssociation == replayLink }
                        assertEquals(1f, landing.progress, .0001f)
                    }
                }
            } finally {
                soundWitness.stop()
                cryWitness.stop()
                faintWitness.stop()
                match.release()
                DroidballOverlayPresentation.reset()
            }
        }
        assertEquals(ARCHIVE_HASH, digestFile(source))
    }

    /** Full original PCM through the live acquisition, species matcher, storage and publication path. */
    fun verifyFreshWindow(source: File, knowledge: PokemonKnowledge, readAsset: (String) -> ByteArray) = runBlocking<Unit> {
        assertEquals(ARCHIVE_HASH, digestFile(source))
        ZipFile(source).use { zip ->
            val archive = zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use {
                MatchArchiveSerializer.deserialize(it.readText())
            }
            val clip = archive.articles.single { (it.payload as? ArchivedAudioCaptured)?.sha256 == CLIP_HASH }
            val captured = clip.payload as ArchivedAudioCaptured
            val cry = archive.articles.single { it.payload is ArchivedBattleCryLocalized && clip.articleId in it.evidenceReferences.orEmpty() }
            val expected = cry.payload as ArchivedBattleCryLocalized
            val bytes = zip.getInputStream(zip.getEntry(captured.artifactPath)).use { it.readBytes() }
            assertEquals(CLIP_HASH, sha256(bytes))
            val pcm = requireNotNull(WavPcm16.decode(bytes))
            val clipStart = requireNotNull(clip.monotonicTimeNanos)
            val ids = archive.articles.filter { it.payload is ArchivedActivePokemonSpeciesWitnessed &&
                isSideLocatedSpeciesSource(it.sourceId) && it.recordedAt < clip.perceivedAt }
            val liveIds = ids.mapNotNull { (it.payload as ArchivedActivePokemonSpeciesWitnessed).speciesId }.toSet()
            assertEquals(setOf(42, 62, 346, 475), liveIds)
            val catalog = Json.parseToJsonElement(readAsset("cry_references/manifest.json").decodeToString())
                .jsonObject.getValue("references").jsonArray
            val references = catalog.map { it.jsonObject }.mapNotNull { entry ->
                val id = entry.getValue("speciesId").jsonPrimitive.int
                if (id !in liveIds) return@mapNotNull null
                val bytes = readAsset(entry.getValue("assetPath").jsonPrimitive.content)
                val hash = entry.getValue("sha256").jsonPrimitive.content
                assertEquals(hash, sha256(bytes))
                assertEquals(entry.getValue("byteCount").jsonPrimitive.long, bytes.size.toLong())
                CryWaveformReference(id, hash, requireNotNull(WavPcm16.decodeBundledReference(bytes)))
            }
            val timeline = InMemoryRealityTimeline()
            val custody = InMemoryTestimonyCustody()
            val match = Match(archive.matchId, custody = custody, realityTimeline = timeline, pokemonKnowledge = knowledge)
            val input = Channel<LivePcmChunk>(Channel.RENDEZVOUS)
            val witness = LiveLocalizedCryWitness(object : AudioArtifactStore {
                override fun preserveWav(bytes: ByteArray): AudioArtifactReference {
                    assertEquals(CLIP_HASH, sha256(bytes))
                    return AudioArtifactReference(captured.artifactPath, CLIP_HASH, bytes.size.toLong())
                }
            }, { _, _ -> }, input.receiveAsFlow()) { pool ->
                assertEquals(liveIds, pool)
                references.filter { it.speciesId in pool }
            }
            try {
                // The real witness rejects old monotonic clock epochs. Shift GO, identities and PCM
                // together. Wall timestamps, samples, relative intervals and evidence remain exact.
                val restoredIds = ids.map { it to ProcessingArchiveInput.restore(it) }
                val offset = System.nanoTime() - clipStart - captured.durationNanos
                val go = archive.articles.single { it.payload is ArchivedMatchStarted }
                custody.submitTestimony(SourceId(go.sourceId), MatchStarted, go.perceivedAt, go.confidence,
                    go.evidenceReferences.orEmpty(), requireNotNull(go.monotonicTimeNanos) + offset)
                for ((row, identity) in restoredIds) custody.submitTestimony(SourceId(row.sourceId), identity,
                    row.perceivedAt, row.confidence, row.evidenceReferences.orEmpty(), requireNotNull(row.monotonicTimeNanos) + offset)
                match.awaitAcceptedEvidencePublished()
                witness.start(match)
                val chunkSamples = pcm.sampleRateHz * pcm.channelCount / 4
                assertEquals(16 * chunkSamples, pcm.samples.size)
                withTimeout(20_000) {
                    repeat(16) { i ->
                        val samples = pcm.samples.copyOfRange(i * chunkSamples, (i + 1) * chunkSamples)
                        input.send(LivePcmChunk(Pcm16Audio(pcm.sampleRateHz, pcm.channelCount, samples), i.toLong(),
                            clipStart + offset + (i + 1) * 250_000_000L, clip.perceivedAt + (i + 1) * 250L, captured.captureSource))
                    }
                    val result = match.articles.first { it.payload is BattleCryLocalized }
                    val fit = result.payload as BattleCryLocalized
                    assertEquals(expected.speciesId, fit.speciesId)
                    assertEquals(expected.referenceSha256, fit.referenceSha256)
                    assertEquals(expected.correlation, fit.correlation, 0.00001f)
                    assertEquals(expected.durationNanos, fit.durationNanos)
                    assertEquals(cry.monotonicTimeNanos, result.monotonicTimeNanos!! - offset)
                    assertEquals(cry.perceivedAt, result.perceivedAt)
                    val originalPcm = timeline.getArticles().single { it.payload is AudioCaptured }
                    assertEquals(originalPcm.id.value, result.evidenceReferences!!.single())
                    assertEquals(CLIP_HASH, (originalPcm.payload as AudioCaptured).artifact.sha256)
                }
            } finally {
                witness.stop()
                input.close()
                match.release()
                DroidballOverlayPresentation.reset()
            }
        }
        assertEquals(ARCHIVE_HASH, digestFile(source))
    }

    private fun isSourceInput(row: ArchivedRealityArticle): Boolean = when (row.payload) {
        is ArchivedCropCaptured, is ArchivedAudioCaptured, is ArchivedBattleCryLocalized,
        is ArchivedActivePokemonSpeciesWitnessed, is ArchivedOpponentBattleResourceCountMeasured,
        is ArchivedPlayerPokeBallCountMeasured, is ArchivedPlayerShieldCountMeasured,
        is ArchivedActiveHpBarMeasured, is ArchivedCompleteHpBarObserved, is ArchivedActiveHpBarDamageTickMeasured,
        is ArchivedActiveHpBarBorderCadenceMeasured, is ArchivedActiveHpBarMotionCadenceMeasured,
        is ArchivedHpBarBorderPulse, is ArchivedFastMoveRecipientVisualArtifactMeasured,
        is ArchivedFastMoveRecipientVisualCadenceMeasured, is ArchivedFastMoveSoundMeasured,
        is ArchivedPlayerChargeMoveEnergyFillIncreased, is ArchivedPlayerTeamSlotConfigured, is ArchivedSpeciesCheckMeasured,
        is ArchivedCountdownGlyphWitnessed, is ArchivedAttackIncoming, is ArchivedChargeMoveUsedAnnounced,
        is ArchivedGetReadyWitnessed, is ArchivedObservationRestartedByUser, is ArchivedObservationSessionStoppedByUser,
        is ArchivedVisualCaptureGapObserved -> true
        is ArchivedRawText -> row.sourceId == "ANNOUNCEMENT_WITNESS_OCR" || row.sourceId == "ANNOUNCEMENT_WITNESS"
        else -> false
    }

    // A historical run already has its coordinator's openings/closures in the original custody order.
    // Scheduling fresh checks with the test machine's clock would interleave duplicate scan windows.
    private class CapturedCoordinatorCustody(private val original: InMemoryTestimonyCustody) : TestimonyCustody by original {
        override fun submitTestimony(sourceId: SourceId, payload: TestimonyPayload, timestamp: Long, confidence: Float?,
                                     evidenceReferences: List<String>) = submitTestimony(sourceId, payload, timestamp,
            confidence, evidenceReferences, System.nanoTime())

        override fun submitTestimony(sourceId: SourceId, payload: TestimonyPayload, timestamp: Long, confidence: Float?,
                                     evidenceReferences: List<String>, monotonicTimeNanos: Long): TestimonyRecord {
            if (sourceId.id == "SPECIES_CHECK_COORDINATOR" && payload is SpeciesCheckMeasured) {
                return TestimonyRecord(-1, timestamp, sourceId, payload, confidence, evidenceReferences, monotonicTimeNanos)
            }
            return original.submitTestimony(sourceId, payload, timestamp, confidence, evidenceReferences, monotonicTimeNanos)
        }
    }

    private fun references(readAsset: (String) -> ByteArray): List<ReplayAudioReference> {
        fun reference(name: String, species: Int?, path: String): ReplayAudioReference {
            val bytes = readAsset(path)
            return ReplayAudioReference(name, false, species, sha256(bytes), requireNotNull(WavPcm16.decodeBundledReference(bytes)))
        }
        return listOf(reference("Confusion", null, "fast_move_sounds/recorded_20261101_confusion_excerpt.wav"),
            reference("Acid", null, "fast_move_sounds/051-0_acid.wav"),
            reference("Cry 346", 346, "cry_references/Addressable Assets/pm346.cry.wav"))
    }

    private fun digestFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        java.security.DigestInputStream(file.inputStream(), digest).use { input ->
            val buffer = ByteArray(65_536)
            while (input.read(buffer) >= 0) { /* hash the original incrementally */ }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        const val FILE_NAME = "2026-11-21_09-47-01_208903de-c46e-4455-81d5-db879de553b1.odxmatch.zip"
        const val ARCHIVE_HASH = "ea2d0c9bf64e2de087a89481afbe2663a8399a06d75676fd4c5ef0b81944ee32"
        const val CLIP_HASH = "b668b87b7bcddc37faad62d237dd68d4d423c958eb238697c58606bb9d935bfd"
    }
}

internal fun recordedBattleKnowledge(loader: GameMasterLoader): PokemonKnowledge {
    fun domain(p:GameMasterPokemon):Pokemon {
        fun move(id:String,fast:Boolean):Move?=loader.getMove(id)?.let { m ->Move(m.name,PokemonType.valueOf(m.type.uppercase()),m.power,
            if(fast)m.energyGain else kotlin.math.abs(m.energy),fast,if(fast)m.turns else null) }
        return Pokemon(p.dex,p.speciesName,p.types.filter { it.uppercase() != "NONE" }.map { PokemonType.valueOf(it.uppercase()) },"",
            fastMoves=p.fastMoves.mapNotNull {move(it,true)},chargedMoves=p.chargedMoves.mapNotNull {move(it,false)})
    }
    return object:PokemonKnowledge {
        override suspend fun getPokemonByName(name:String)=PokemonFormReference.byName(name,loader.allPokemon())?.let(::domain)
        override suspend fun getPokemonById(id:Int)=loader.getPokemonByDex(id)?.let(::domain)
        override suspend fun getAllSpeciesNames()=loader.allPokemonNames()
    }
}
