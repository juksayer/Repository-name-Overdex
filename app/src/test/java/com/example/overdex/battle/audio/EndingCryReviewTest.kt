package com.example.overdex.battle.audio

import com.example.overdex.battle.archive.MatchArchiveExporter
import com.example.overdex.battle.artifact.FileAudioArtifactStore
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.observation.FakePokemonKnowledge
import com.example.overdex.battle.observation.Match
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.battle.reality.InMemoryRealityTimeline
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EndingCryReviewTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun archiveRetainsResultAudioEvenWithoutACryOrFaint() = save(withCall = false)
    @Test fun crySpanningTheResultRetainsItsSourceTimeAndIsPublishedOnce() = save(withCall = true)

    private fun save(withCall: Boolean) = runBlocking {
        val root = folder.newFolder()
        val timeline = InMemoryRealityTimeline()
        val custody = InMemoryTestimonyCustody()
        val id = MatchId("ending-audio")
        val match = Match(id.value, custody = custody, realityTimeline = timeline, pokemonKnowledge = FakePokemonKnowledge())
        val format = Pcm16CaptureFormat(8_000, 1)
        val base = match.observationAttemptStartedAtNanos
        val end = base + 2_000_000_000L
        val random = Random(823)
        val call = ShortArray(8000) { random.nextInt(-10_000, 10_000).toShort() }
        val pcm = ByteArray(format.bytesForMillis(3500))
        if (withCall) ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(14_000, call)
        val ref = CryWaveformReference(823, "a".repeat(64), Pcm16Audio(8_000, 1, call))
        var requests = 0
        match.endingCryReview = EndingCryReview(FileAudioArtifactStore(root), { ids ->
            assertEquals(setOf(823), ids)
            listOf(ref)
        }, { at, attempt ->
            requests++
            assertEquals(end, at)
            assertEquals(base, attempt)
            val ring = format.cueCollector(endingCries = true)
            val ticket = ring.requestEndingCries(at, attempt)
            ring.ingest(pcm, end + ENDING_CRY_TAIL, 13_500L)
            FinalExchangeAudio(format, "PLAYBACK_POKEMON_GO") { through -> ring.finishFinalExchange(ticket, through) }
        }, { _, _, _ -> true })
        try {
            custody.submitTestimony(SourceId("PLAYER_SPECIES_OVERLAY_PIPELINE"),
                ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, "Corviknight", 823),
                10_020L, .99f, emptyList(), base + 20_000_000L)
            custody.submitTestimony(SourceId("YOU_WIN_WITNESS"), RawTestimony("YOU WIN!"),
                12_000L, .99f, emptyList(), end)
            withTimeout(8_000L) { repeat(2) { match.awaitArchiveEvidencePublished() } }
            val rows = timeline.getArticles()
            assertEquals(1, requests)
            val result = rows.single { it.payload is MatchEnded }
            assertEquals(end, result.monotonicTimeNanos)
            val audio = rows.single { it.payload is AudioCaptured }
            val captured = audio.payload as AudioCaptured
            assertEquals(LOCALIZED_CRY_CUE, captured.cueKind)
            assertEquals(listOf(result.id.value), audio.evidenceReferences)
            assertEquals(base, audio.monotonicTimeNanos)
            val calls = rows.filter { it.payload is BattleCryLocalized }
            assertEquals(if (withCall) 1 else 0, calls.size)
            if (withCall) {
                assertEquals(base + 1_750_000_000L, calls.single().monotonicTimeNanos)
                assertEquals(11_750L, calls.single().perceivedAt)
                assertEquals(listOf(audio.id.value), calls.single().evidenceReferences)
            }
            assertFalse(rows.any { it.payload is ActivePokemonFaintedWitnessed })
            val saved = folder.newFile()
            saved.outputStream().use { MatchArchiveExporter.export(timeline, id, it, root) }
            ZipFile(saved).use { zip ->
                val wav = zip.getInputStream(zip.getEntry(captured.artifact.relativePath)).use { it.readBytes() }
                assertArrayEquals(Pcm16WavEncoder.encode(pcm, 8000, 1), wav)
            }
        } finally {
            match.release()
        }
    }
}
