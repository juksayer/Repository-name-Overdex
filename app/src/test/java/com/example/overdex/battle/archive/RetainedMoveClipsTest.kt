package com.example.overdex.battle.archive

import com.example.overdex.battle.audio.statSoundSha256
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class RetainedMoveClipsTest {
    private val first = ByteArray(80) { 1 }
    private val second = ByteArray(96) { 2 }
    private val a = audio(first)
    private val b = audio(second)

    private fun audio(data: ByteArray): ArchivedAudioCaptured {
        val sha = statSoundSha256(data)
        return ArchivedAudioCaptured("artifacts/audio/sha256/$sha.wav", sha, data.size.toLong(),
            "audio/wav", 8000, 1, 1_000_000L, "LOCALIZED_CRY", "PLAYBACK_POKEMON_GO")
    }

    private fun archive(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    @Test fun oneScanMeasuresEachRequestedClipOnceEvenInReverseOrder() {
        val data = archive(b.artifactPath to second, "irrelevant" to first, a.artifactPath to first)
        var opens = 0
        val measured = mutableListOf<String>()
        val result = retainedFastMoveClips(listOf(a, b, a), { opens++; data.inputStream() }) { audio, bytes ->
            measured.add(audio.sha256)
            statSoundSha256(bytes)
        }
        assertEquals(1, opens)
        assertEquals(listOf(b.sha256, a.sha256), measured)
        assertEquals(mapOf(a to a.sha256, b to b.sha256), result)
        assertArrayEquals(first, retainedFastMoveClip(a) { data.inputStream() })
    }

    @Test fun lateDuplicateInvalidatesOnlyThatClip() {
        // ZipOutputStream rejects duplicate names. Replace the equal-length alias in both headers.
        val alias = a.artifactPath.dropLast(1) + "z"
        val data = archive(a.artifactPath to first, b.artifactPath to second, alias to first)
            .toString(Charsets.ISO_8859_1).replace(alias, a.artifactPath).toByteArray(Charsets.ISO_8859_1)
        val result = retainedFastMoveClips(listOf(a, b), { data.inputStream() }) { _, bytes -> statSoundSha256(bytes) }
        assertEquals(mapOf(b to b.sha256), result)
        assertNull(retainedFastMoveClip(a) { data.inputStream() })
    }

    @Test fun missingOrWrongLengthNeverBecomesEvidenceAndOtherClipsSurvive() {
        val absent = audio(ByteArray(88))
        for (delta in listOf(-1, 1)) {
            val data = archive(a.artifactPath to first.copyOf(first.size + delta), b.artifactPath to second)
            val result = retainedFastMoveClips(listOf(a, b, absent), { data.inputStream() }) { _, bytes -> bytes.size }
            assertEquals(mapOf(b to second.size), result)
        }
    }

    @Test fun invalidRequestsDoNotOpenAndIncompleteScansCannotCertifyUniqueness() {
        val bad = listOf(a.copy(artifactPath = "other.wav"), a.copy(byteCount = 43), b.copy(byteCount = 2_880_045))
        assertTrue(retainedFastMoveClips(bad, { error("Unexpected scan") }) { _, _ -> true }.isEmpty())
        assertNull(retainedFastMoveClip(a) { null })
        assertNull(retainedFastMoveClip(a) { throw SecurityException() })
        val data = archive(a.artifactPath to first)
        val broken = object : java.io.ByteArrayInputStream(data) {
            override fun close() = throw IOException("Archive failed to close")
        }
        assertTrue(retainedFastMoveClips(listOf(a), { broken }) { _, _ -> true }.isEmpty())
    }
}
