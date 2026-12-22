package com.example.overdex.battle.audio

import kotlinx.serialization.json.*
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class EndingCryMatcherTest {
    private fun noise(id: Int) = Random(id).let { r -> ShortArray(8_000) { r.nextInt(-8_000, 8_000).toShort() } }
    private fun ref(id: Int, data: ShortArray) = CryWaveformReference(id, "ref-$id", Pcm16Audio(8000, 1, data))

    @Test fun overlapRequiresTwoIndependentSignalsAndNoCompetingSpecies() = runBlocking {
        val a = noise(1)
        val b = noise(2)
        val refs = listOf(ref(1, a), ref(2, b))
        val mix = ShortArray(8_000) { (2 * a[it] + b[it]).toShort() }
        val capture = ShortArray(76_000)
        mix.copyInto(capture, 23_000)
        val found = EndingCryMatcher.measure(capture, refs)
        assertEquals(listOf(1, 2), found.map { it.fit.speciesId })
        assertTrue(found.all { it.fit.offsetNanos == 2_875_000_000L })
        assertTrue(found.single { it.mixed }.fit.correlation < CryWaveformAcceptance.MIN_CORRELATION)
        assertEquals(listOf(1), EndingCryMatcher.measure(a, refs).map { it.fit.speciesId })
        assertEquals(listOf(1), EndingCryMatcher.measure(mix, refs + ref(3, b)).map { it.fit.speciesId })
        assertFalse(EndingCryMatcher.independentOnsets(mix, 0, a, a))
        assertFalse(EndingCryMatcher.independentOnsets(mix, 0, a, noise(3)))
        assertFalse(EndingCryMatcher.independentOnsets(mix.copyOf(3000), 0, a, b))
        assertTrue(EndingCryMatcher.measure(mix.copyOf(5000), refs).isEmpty())
    }

    @Test fun pixelFinalCallsAndBothSeparateEntries() = runBlocking {
        val root = System.getenv("OVERDEX_BRICK8_PIXEL")
        assumeTrue("Set OVERDEX_BRICK8_PIXEL to the read-only Pixel evidence directory", !root.isNullOrBlank())
        fun wav(file: String, hash: String): ShortArray {
            val bytes = File(root, "audio/$file.wav").readBytes()
            assertEquals(hash, statSoundSha256(bytes))
            return StatChangeSoundMatcher.mono8k(requireNotNull(WavPcm16.decode(bytes)))
        }
        val assets = File("src/main/assets")
        val manifest = Json.parseToJsonElement(File(assets, CryReferenceCatalog.MANIFEST_PATH).readText())
            .jsonObject.getValue("references").jsonArray.map { it.jsonObject }
        val refs = listOf(254, 668, 765, 823, 877, 979).flatMap { id ->
            manifest.filter { it.getValue("speciesId").jsonPrimitive.int == id }.also { assertTrue(it.isNotEmpty()) }.map {
                val bytes = File(assets, it.getValue("assetPath").jsonPrimitive.content).readBytes()
                val hash = it.getValue("sha256").jsonPrimitive.content
                assertEquals(hash, statSoundSha256(bytes))
                CryWaveformReference(id, hash, requireNotNull(WavPcm16.decodeBundledReference(bytes)))
            }
        }
        val finish = wav("finish", "d3a54edada4dc2b5f07cb196feddb91e710f9b603201ab66749abc086617b3f7")
        val found = EndingCryMatcher.measure(finish, refs)
        assertEquals(listOf(823, 877), found.map { it.fit.speciesId })
        assertEquals(listOf(false, true), found.map { it.mixed })
        assertTrue(found.all { it.fit.offsetNanos == 1_140_000_000L }) // 145.400 + 1.140 in the recording
        // Exercise the full result window too, so calls across scan boundaries are not counted twice.
        // The phone result is GO +119.421 s. The aligned recording clock is about 32.04 s ahead.
        val whole = wav("main", "1109fac4b3ce3c8cbab0061dc63ced3f5fdea22d3ecc68d6fbb98a5b8331fe95")
        val resultSample = 151_460 * 8
        val from = resultSample - 8 * 8000
        val ending = EndingCryMatcher.measure(whole.copyOfRange(from, resultSample + 12_000), refs)
        assertEquals(listOf(823, 877), ending.map { it.fit.speciesId })
        assertTrue(ending.all { it.fit.offsetNanos + from * 125_000L == 146_540_000_000L })
        val phoneHash = "f68fb5a7d4af9a50f413a7edcfeca05c81c418f03188da5af469a2e7182b492d"
        val phone = wav("loose/$phoneHash", phoneHash)
        val samples = found.map { call ->
            StatChangeSoundMatcher.mono8k(refs.single { it.sha256 == call.fit.referenceSha256 }.audio)
        }
        // This loose phone clip has only 540 ms of the mixed sound. Verify both onsets,
        // but do not report either incomplete waveform as a full call.
        assertTrue(EndingCryMatcher.independentOnsets(phone, 5280, samples[0], samples[1]))
        assertTrue(EndingCryMatcher.measure(phone, refs).isEmpty())
        val corviknight = wav("entry-c", "128ffdac1a2e90220b7839f3574db35540abf2508a138220f34a7f99478bf7ce")
        val morpeko = wav("entry-m", "2a76d7d06332b479d461f4381f7867d48b40ed21444b642f03b8fd0363872ca7")
        assertEquals(823, EndingCryMatcher.measure(corviknight, refs).single().fit.speciesId)
        assertEquals(877, EndingCryMatcher.measure(morpeko, refs).single().fit.speciesId)
    }
}
