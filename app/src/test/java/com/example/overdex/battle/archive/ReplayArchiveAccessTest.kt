package com.example.overdex.battle.archive

import com.example.overdex.battle.replay.ReplayReviewCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplayArchiveAccessTest {
    @get:Rule val temp = TemporaryFolder()

    private val indexDirectory get() = File(temp.root, "indexes")
    private fun cached(file: File, platform: String = "device", checkActive: () -> Unit = {}) =
        ReplayArchiveAccess(file::inputStream, ReplayArchiveIndexCache(indexDirectory, platform), checkActive)

    private fun packed(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                val entry = ZipEntry(name)
                if (name.endsWith("stored")) {
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
            zip.setComment("the recording key covers this too")
        }
        return out.toByteArray()
    }

    private fun read(input: InputStream): List<Pair<String, List<Byte>>> =
        ZipInputStream(input).use { zip ->
            buildList {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    add(entry.name to zip.readBytes().toList())
                }
            }
        }

    @Test fun laterRequestsReuseOneScanInFileOrderWithUnchangedCacheIdentity() = runBlocking {
        val bytes = packed("sound" to Random(42).nextBytes(70_123), "gap" to ByteArray(200_000),
            "empty" to byteArrayOf(), "徽章-stored" to Random(31).nextBytes(515), "end" to byteArrayOf(4)) +
            Random(2).nextBytes(75_000)
        val file = temp.newFile().apply { writeBytes(bytes) }
        val timeline = MatchArchive(matchId = "same", articles = emptyList())
        val expected = read(file.inputStream())
        val full = requireNotNull(ReplayReviewCache.open(temp.root, 7, timeline, file::inputStream))
        var opens = 0
        val access = ReplayArchiveAccess({ opens++; file.inputStream() }) {}
        access.use {
            for (paths in listOf(setOf("徽章-stored"), setOf("end", "sound", "empty"), setOf("missing"))) {
                assertEquals(expected.filter { it.first in paths }, read(access.entries(paths)))
            }
            val shared = requireNotNull(ReplayReviewCache.open(temp.root, 7, timeline, access))
            assertEquals(full.key(listOf("review")), shared.key(listOf("review")))
            val revised = requireNotNull(ReplayReviewCache.open(temp.root, 7, timeline.copy(matchId = "new"), access))
            assertNotEquals(shared.key(emptyList()), revised.key(emptyList()))
            assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(bytes), access.archiveDigest)
            assertEquals(1, opens)
        }
        assertThrows(IllegalStateException::class.java) { access.entries(setOf("sound")) }
        Unit
    }

    @Test fun replacingTheFilenameDoesNotChangeThePinnedEvidence() {
        val file = temp.newFile().apply { writeBytes(packed("badge" to byteArrayOf(1), "audio" to byteArrayOf(2))) }
        val replacement = temp.newFile().apply { writeBytes(packed("audio" to byteArrayOf(8))) }
        ReplayArchiveAccess(file::inputStream) {}.use { access ->
            assertEquals(listOf(1.toByte()), read(access.entries(setOf("badge"))).single().second)
            Files.move(replacement.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            assertEquals(listOf(2.toByte()), read(access.entries(setOf("audio"))).single().second)
        }
    }

    @Test fun sameSizeAndRestoredTimestampCannotReuseAnotherRecordingsOffsetsOrReviewKey() = runBlocking {
        val file = temp.newFile()
        val a = packed("a-stored" to byteArrayOf(1), "b-stored" to byteArrayOf(2, 3))
        val b = packed("a-stored" to byteArrayOf(1, 2), "b-stored" to byteArrayOf(3))
        val timeline = MatchArchive(matchId = "same", articles = emptyList())
        file.writeBytes(a)
        val stamp = Files.getLastModifiedTime(file.toPath())
        suspend fun key(bytes: ByteArray, hit: Boolean): String {
            var opens = 0
            val store = ReplayArchiveIndexCache(indexDirectory, "device")
            return ReplayArchiveAccess({ opens++; file.inputStream() }, store) {}.use { access ->
                assertEquals(read(bytes.inputStream()).takeLast(1), read(access.entries(setOf("b-stored"))))
                assertEquals(hit, access.reusedIndex)
                assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(bytes), access.archiveDigest)
                val result = requireNotNull(ReplayReviewCache.open(temp.root, 7, timeline, access))
                assertEquals(1, opens)
                result.key(emptyList())
            }
        }
        val before = key(a, false)
        assertEquals(before, key(a, true))
        assertEquals(a.size, b.size)
        file.writeBytes(b)
        Files.setLastModifiedTime(file.toPath(), stamp)
        val revised = key(b, false)
        assertNotEquals(before, revised)
        assertEquals(revised, key(b, true))
        val changedTail = b.copyOf().apply { this[lastIndex] = 0 }
        Files.move(temp.newFile().apply { writeBytes(changedTail) }.toPath(), file.toPath(),
            StandardCopyOption.REPLACE_EXISTING)
        assertNotEquals(revised, key(changedTail, false))
    }

    @Test fun damagedUnrequestedMemberCannotReuseGoodDirectoryOrPoisonNextOpen() {
        val bytes = packed("a-stored" to byteArrayOf(1), "b-stored" to byteArrayOf(2))
        val file = temp.newFile().apply { writeBytes(bytes) }
        val paths = setOf("a-stored")
        cached(file).use { read(it.entries(paths)) }
        val bad = bytes.copyOf()
        val payload = bad.toString(Charsets.ISO_8859_1).indexOf("b-stored") + "b-stored".length
        assertEquals(2, bad[payload].toInt())
        bad[payload] = 7
        file.writeBytes(bad)
        cached(file).use { access ->
            // A failed scan falls back to the standard ZIP stream, never to the prior offsets.
            assertThrows(IOException::class.java) { read(access.entries(paths)) }
            assertFalse(access.reusedIndex)
            assertNull(access.archiveDigest)
        }
        file.writeBytes(bytes)
        cached(file).use {
            assertEquals(read(file.inputStream()).take(1), read(it.entries(paths)))
            assertTrue(it.reusedIndex)
        }
    }

    @Test fun damagedEvictedOrIncompatibleIndexRebuildsWithoutChangingEvidence() {
        val file = temp.newFile().apply { writeBytes(packed("audio" to byteArrayOf(1))) }
        fun check(hit: Boolean, platform: String = "device") {
            cached(file, platform).use {
                assertEquals(read(file.inputStream()), read(it.entries(setOf("audio"))))
                assertEquals(hit, it.reusedIndex)
                assertNotNull(it.archiveDigest)
            }
        }
        check(false)
        val slot = indexDirectory.listFiles()!!.single()
        val bytes = slot.readBytes()
        slot.writeBytes(bytes.copyOf().apply { this[lastIndex] = (last() + 1).toByte() })
        check(false)
        check(true)
        slot.writeBytes(bytes.copyOf(18))
        check(false)
        check(false, "another decoder")
        check(true, "another decoder")
        assertTrue(slot.delete())
        check(false)
        assertTrue(slot.delete())
        assertTrue(indexDirectory.delete())
        assertTrue(indexDirectory.createNewFile())
        check(false)
    }

    @Test fun cancelledPublicationLeavesNoIndexAndRetryScansAgain() {
        val file = temp.newFile().apply { writeBytes(packed("badge" to byteArrayOf(1))) }
        cached(file) {
            if (indexDirectory.listFiles()?.any { it.extension == "tmp" } == true) throw CancellationException()
        }.use { access ->
            assertThrows(CancellationException::class.java) { access.entries(emptySet()) }
            assertNull(access.archiveDigest)
        }
        assertTrue(indexDirectory.listFiles()!!.isEmpty())
        cached(file).use {
            assertEquals(read(file.inputStream()), read(it.entries(setOf("badge"))))
            assertFalse(it.reusedIndex)
        }
    }

    @Test fun cancellationDuringRevalidationClosesThePinnedStreamAndLeavesNoOffsets() {
        val file = temp.newFile().apply { writeBytes(packed("audio" to Random(31).nextBytes(155_000))) }
        cached(file).use { it.entries(emptySet()).close() }
        lateinit var handle: FileInputStream
        var checks = 0
        ReplayArchiveAccess({ file.inputStream().also { handle = it } }, ReplayArchiveIndexCache(indexDirectory, "device")) {
            if (++checks == 3) throw CancellationException()
        }.use {
            assertThrows(CancellationException::class.java) { it.entries(setOf("audio")) }
            assertNull(it.archiveDigest)
            assertFalse(it.reusedIndex)
            assertFalse(handle.channel.isOpen)
        }
        cached(file).use {
            assertEquals(read(file.inputStream()), read(it.entries(setOf("audio"))))
            assertTrue(it.reusedIndex)
        }
    }

    @Test fun duplicatesStillReachTheReaderEvenIfTheyAreFarApart() {
        val bytes = packed("audio1" to byteArrayOf(5), "other" to Random(2).nextBytes(102_400), "audio2" to byteArrayOf(6))
            .toString(Charsets.ISO_8859_1).replace("audio2", "audio1").toByteArray(Charsets.ISO_8859_1)
        val file = temp.newFile().apply { writeBytes(bytes) }
        for (hit in listOf(false, true)) {
            cached(file).use { access ->
                assertEquals(read(file.inputStream()).filter { it.first == "audio1" }, read(access.entries(setOf("audio1"))))
                assertNotNull(access.archiveDigest)
                assertEquals(hit, access.reusedIndex)
            }
        }
    }

    @Test fun lastSelectedEntryCanHaveASignaturelessDescriptor() {
        val archive = packed("sound" to byteArrayOf(42))
        val data = ByteBuffer.wrap(archive).order(ByteOrder.LITTLE_ENDIAN)
        val descriptor = (0..archive.size - 4).first { data.getInt(it) == 0x08074b50 }
        val end = (0..archive.size - 4).last { data.getInt(it) == 0x06054b50 }
        data.putInt(end + 16, data.getInt(end + 16) - 4)
        val file = temp.newFile().apply {
            writeBytes(archive.copyOfRange(0, descriptor) + archive.copyOfRange(descriptor + 4, archive.size))
        }
        for (hit in listOf(false, true)) {
            cached(file).use { access ->
                assertEquals(read(file.inputStream()), read(access.entries(setOf("sound"))))
                assertNotNull(access.archiveDigest)
                assertEquals(hit, access.reusedIndex)
            }
        }
    }

    @Test fun interruptedAndCorruptScansNeverPublishAPartialIndex() {
        val file = temp.newFile().apply {
            writeBytes(packed("first" to byteArrayOf(4), "last" to Random(4).nextBytes(90_000)).copyOf(20_000))
        }
        lateinit var handle: FileInputStream
        var checks = 0
        ReplayArchiveAccess({ file.inputStream().also { handle = it } }) {
            if (++checks == 3) throw CancellationException()
        }.use { access ->
            assertThrows(CancellationException::class.java) { access.entries(setOf("first")) }
            assertNull(access.archiveDigest)
            assertFalse(handle.channel.isOpen)
        }
        ReplayArchiveAccess({ file.inputStream().also { handle = it } }) {}.use { access ->
            assertThrows(IOException::class.java) { read(access.entries(setOf("first"))) }
            assertNull(access.archiveDigest)
            assertFalse(handle.channel.isOpen)
        }
    }

    @Test fun nonSeekableSuppliersKeepSequentialBehavior() {
        val packed = packed("a" to byteArrayOf(1), "b" to byteArrayOf(2))
        ReplayArchiveAccess({ packed.inputStream() }, ReplayArchiveIndexCache(indexDirectory, "device")) {}.use { access ->
            assertEquals(read(packed.inputStream()), read(access.entries(setOf("b"))))
            assertNull(access.archiveDigest)
            assertFalse(access.reusedIndex)
            assertFalse(indexDirectory.exists())
        }
    }

    @Test fun savedPixelEveryLocalEntryMatchesSequentialBytesAndDigest() {
        val file = File(System.getenv("ODX_1255_ARCHIVE") ?: "")
        assumeTrue(file.isFile)
        fun hash(input: InputStream): List<Pair<String, String>> = ZipInputStream(input).use { zip ->
            buildList {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    add(entry.name to com.example.overdex.battle.audio.statSoundSha256(zip.readBytes()))
                }
            }
        }
        val expected = hash(file.inputStream())
        for (hit in listOf(false, true)) {
            cached(file).use { access ->
                // Different groups select non-contiguous subsets across both images and sounds.
                expected.map { it.first }.withIndex().groupBy({ it.index % 7 }, { it.value }).values.forEach { group ->
                    val names = group.toSet()
                    assertEquals(expected.filter { it.first in names }, hash(access.entries(names)))
                }
                assertEquals(hit, access.reusedIndex)
                assertNotNull(access.archiveDigest)
            }
        }
    }
}
