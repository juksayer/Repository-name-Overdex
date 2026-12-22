package com.example.overdex.battle.audio

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.replay.ReplayAudioReference
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import kotlin.random.Random
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test

internal fun measureSavedMoveAudio(
    zip: ZipFile, rows: List<ArchivedRealityArticle>, player: String, opponent: String,
    fromNanos: Long, cryAtNanos: Long,
    openArchive: (() -> InputStream?)? = null,
    read: (ArchivedAudioCaptured) -> ByteArray? = { audio ->
        zip.getInputStream(zip.getEntry(audio.artifactPath)).use { it.readBytes() }
    },
): Map<String, MatchEndFastSound> {
    val assets = File("src/main/assets/fast_move_sounds")
    val manifest = Json.parseToJsonElement(assets.resolve("manifest.json").readText())
        .jsonObject.getValue("references").jsonArray.map { it.jsonObject }
    return SimultaneousMoveAudio.measure(rows, player, opponent, fromNanos, cryAtNanos, load = { name, hash ->
        val entry = manifest.first { it.getValue("moveName").jsonPrimitive.content.equals(name, true) &&
            it.getValue("sha256").jsonPrimitive.content == hash }
        val bytes = assets.resolve(entry.getValue("file").jsonPrimitive.content).readBytes()
        assertEquals(hash, statSoundSha256(bytes))
        ReplayAudioReference(name, false, null, hash, requireNotNull(WavPcm16.decodeBundledReference(bytes)))
    }, openArchive = openArchive, read = read)
}

class SimultaneousMoveAudioTest {
    @Test fun savedPixelUsesTheLastDistinctSoundOnEachSide() {
        val path = System.getenv("ODX_1255_ARCHIVE")
        assumeNotNull(path)
        ZipFile(requireNotNull(path)).use { zip ->
            val rows = MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json"))
                .bufferedReader().use { it.readText() }).articles
            val start = rows.first { it.payload == ArchivedMatchStarted }.monotonicTimeNanos!!
            val result = measureSavedMoveAudio(zip, rows, "Annihilape", "Gourgeist",
                start + 194_024_000_000L, start + 199_290_183_023L)
            assertEquals(setOf("PLAYER", "OPPONENT"), result.keys)
            // If one WAV is still loose, recover only the rest from the saved package.
            val looseId = result.getValue("PLAYER").sources.first()
            val loose = rows.single { it.articleId == looseId }.payload as ArchivedAudioCaptured
            var opens = 0
            var localReads = 0
            val mixed = measureSavedMoveAudio(zip, rows, "Annihilape", "Gourgeist",
                start + 194_024_000_000L, start + 199_290_183_023L,
                openArchive = { opens++; File(zip.name).inputStream() },
                read = { audio ->
                    if (audio != loose) null else {
                        localReads++
                        zip.getInputStream(zip.getEntry(audio.artifactPath)).use { it.readBytes() }
                    }
                })
            assertEquals(1, opens)
            assertEquals(1, localReads)
            assertEquals(result, mixed)
            for ((side, hit) in result) {
                val sound = hit.measured
                val player = side == "PLAYER"
                assertEquals(if (player) "Low Kick" else "Incinerate", sound.moveName)
                assertEquals(if (player) 198.032 else 197.029, (sound.excerptAtNanos - start) / 1e9, .002)
                val clip = rows.single { it.articleId == hit.sources.first() }
                assertTrue(clip.payload is ArchivedAudioCaptured)
                assertEquals(2, sound.fragments.size)
                sound.fragments.forEach {
                    assertEquals(sound.excerptAtNanos.toDouble(),
                        (clip.monotonicTimeNanos!! + it.queryOffsetNanos - it.referenceOffsetNanos).toDouble(), 5e6)
                }
                println("$side $sound captured by ${hit.sources}")
            }
        }
    }

    private fun row(id: String, at: Long, payload: ArchivedTestimonyPayload) =
        ArchivedRealityArticle(id, "m", at, at, "TEST", payload, emptyList(), null, at, emptyList(), at)

    private fun checkAudio(
        times: List<Int>, cry: Long = 3_000_000_000L, from: Long = 0L, shared: Boolean = false,
        duration: Long = 1_000_000_000L, corrupt: Boolean = false, conflict: Boolean = false,
        duplicateAt: Long = 0L,
    ): Map<String, MatchEndFastSound> {
        val random = Random(42)
        val references = listOf("A", "B", "C").associateWith {
            ReplayAudioReference(it, false, null, it, Pcm16Audio(8000, 1,
                ShortArray(3200) { random.nextInt(-4000, 4000).toShort() }))
        }
        val scopes = listOf(ArchivedFastMoveSoundSearchScope("PLAYER", "Alpha", listOf("A", "C")),
            ArchivedFastMoveSoundSearchScope("OPPONENT", "Beta", if (shared) listOf("A", "B") else listOf("B")))
        val measurement = ArchivedFastMoveSoundMeasured(false, peakAmplitude = 0f,
            referenceCandidates = references.keys.map { ArchivedFastMoveSoundCandidate(it, it, 0f, 0f, 0, 0, 0) },
            referenceSearchScopes = scopes)
        val pcm = ShortArray(32_000)
        for (t in times) references.getValue("A").audio.samples.copyInto(pcm, t * 8)
        if (conflict) references.getValue("C").audio.samples.copyInto(pcm, 1_500 * 8)
        val raw = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        raw.asShortBuffer().put(pcm)
        val bytes = Pcm16WavEncoder.encode(raw.array(), 8000, 1)
        val wav = ArchivedAudioCaptured("clip", statSoundSha256(bytes), bytes.size.toLong(), "audio/wav",
            8000, 1, 4_000_000_000L, "LOCALIZED_CRY", "PLAYBACK_POKEMON_GO")
        val rows = listOf(row("scope", 0, measurement), row("id", 0,
            ArchivedFastMoveIdentified("PLAYER", "Alpha", "A", duration, null, 0, "CONFIGURED")),
            row("clip", 0, wav), row("duplicate", duplicateAt, wav))
        if (corrupt) bytes[55]++
        return SimultaneousMoveAudio.measure(rows, "Alpha", "Beta", from, cry, { name, _ -> references[name] },
            openArchive = { error("A loose clip is already available") }) { bytes }
    }

    @Test fun repeatedSoundMustBelongToOneParticipantAndOneAppearance() {
        val times = listOf(1000, 2000)
        assertEquals(2_000_000_000L, checkAudio(times).getValue("PLAYER").measured.excerptAtNanos)
        assertTrue(checkAudio(listOf(2000)).isEmpty())
        assertTrue(checkAudio(listOf(1000), duplicateAt = 1_000_000_000L).isEmpty())
        assertTrue(checkAudio(times, shared = true).isEmpty())
        assertTrue(checkAudio(times, conflict = true).isEmpty())
        assertTrue(checkAudio(times, corrupt = true).isEmpty())
        assertTrue(checkAudio(times, from = 1_500_000_000L).isEmpty())
        assertTrue(checkAudio(times, duration = 500_000_000L).isEmpty())
        assertTrue(checkAudio(times, cry = 1_999_999_999L).isEmpty())
        assertTrue(checkAudio(times, cry = 4_000_000_000L).isNotEmpty())
        assertTrue(checkAudio(times, cry = 4_000_000_001L).isEmpty())
    }
}
