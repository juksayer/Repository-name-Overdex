package com.example.overdex.battle.archive

import java.io.Closeable
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Readers with an ordinary supplier still get the original sequential ZIP. */
internal fun (() -> InputStream?).openEntries(paths: Set<String>): InputStream? =
    if (this is ReplayArchiveAccess) entries(paths) else invoke()

/**
 * One preparation, one pinned revision. Keep offsets only. Readers can decide what to ask for
 * after earlier evidence has been interpreted, without copying the archive or reopening its path.
 * The initial manifest/timeline read is deliberately independent of media preparation.
 */
internal class ReplayArchiveAccess(
    private val openRevision: () -> InputStream,
    private val cache: ReplayArchiveIndexCache?,
    private val checkActive: () -> Unit,
) : () -> InputStream, Closeable {
    constructor(openRevision: () -> InputStream, checkActive: () -> Unit) : this(openRevision, null, checkActive)

    internal data class Member(val path: String, val from: Long, val until: Long)
    internal class Index(val members: List<Member>, val digest: ByteArray)
    private var file: FileInputStream? = null
    private var index: Index? = null
    private var attempted = false
    private var closed = false

    val archiveDigest: ByteArray? get() = index?.digest?.copyOf()
    var reusedIndex = false
        private set

    override fun invoke(): InputStream {
        check(!closed)
        return openRevision()
    }

    fun entries(paths: Set<String>): InputStream {
        check(!closed)
        checkActive()
        if (!attempted) {
            attempted = true
            val stream = openRevision()
            // Pipes, test streams and non-seekable providers keep their sequential behavior.
            if (stream !is FileInputStream) return stream
            var retained = false
            try {
                if (stream.channel.size() <= 0L || stream.channel.position() != 0L) {
                    retained = true
                    return stream
                }
                val scanned = verifiedIndex(stream)
                if (scanned != null) {
                    file = stream
                    index = scanned
                    retained = true
                }
            } catch (_: IOException) {
                // No partial directory or digest can be used. Let the standard reader handle the error.
            } finally {
                if (!retained) stream.close()
            }
        }
        val directory = index ?: return openRevision()
        val channel = checkNotNull(file).channel
        val selected = directory.members.filterTo(ArrayList()) { it.path in paths }
        // A signatureless ZIP data descriptor needs four bytes of lookahead. Preserve the
        // original central-directory prefix even if the last requested member was earlier.
        if (selected.isNotEmpty()) {
            val end = directory.members.last().until
            if (channel.size() >= end + 4) selected.add(Member("", end, end + 4))
        }
        return MemberStream(channel, selected).buffered(BUFFER)
    }

    override fun close() {
        closed = true
        index = null
        file?.close()
        file = null
    }

    /** A different save can have the same filename, timestamps and length. Check every byte,
     * including unrequested entries and the ZIP tail, on the descriptor the readers will use. */
    private fun verifiedIndex(stream: FileInputStream): Index? {
        val store = cache ?: return scan(stream)
        val size = stream.channel.size()
        val candidate = store.candidate(size)
        if (candidate != null) {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(BUFFER)
            while (true) {
                checkActive()
                val n = stream.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
            checkActive()
            if (stream.channel.position() == size && stream.channel.size() == size &&
                candidate.digest.contentEquals(digest.digest())) {
                reusedIndex = true
                return candidate
            }
            stream.channel.position(0)
        }
        val fresh = scan(stream) ?: return null
        if (stream.channel.size() != size) return null
        store.store(size, fresh, checkActive)
        return fresh
    }

    /** Let the platform decoder validate the actual local records, including CRCs and descriptors.
     * Count bytes before its pushback buffer. The counted stream advertises zero available bytes,
     * so the only bytes available to that buffer are its own unread lookahead. */
    private class Counted(private val input: InputStream) : InputStream() {
        var position = 0L
        override fun read(): Int = input.read().also { if (it >= 0) position++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            input.read(b, off, len).also { if (it > 0) position += it }
    }

    private class LocalRecords(private val raw: Counted) : ZipInputStream(raw) {
        fun boundary(): Long? {
            val lookahead = `in` as? PushbackInputStream ?: return null
            return raw.position - lookahead.available()
        }
    }

    private fun scan(stream: FileInputStream): Index? {
        val digest = MessageDigest.getInstance("SHA-256")
        val input = Counted(DigestInputStream(stream, digest).buffered(BUFFER))
        val buffer = ByteArray(BUFFER)
        val members = ArrayList<Member>()
        var expanded = 0L
        LocalRecords(input).use { zip ->
            var offset = 0L
            while (true) {
                checkActive()
                val entry = zip.nextEntry ?: break
                if (members.size >= MAX_MEMBERS || entry.name.length > MAX_PATH_LENGTH) return null
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    checkActive()
                    expanded += n
                    if (expanded > MAX_EXPANDED) return null
                }
                zip.closeEntry()
                val end = zip.boundary() ?: return null
                if (end <= offset || entry.compressedSize !in 0..(end - offset)) return null
                // Preserve duplicates and physical order for each reader's own rejection rules.
                members.add(Member(entry.name, offset, end))
                offset = end
            }
        }
        // ZipInputStream stops at the central directory. Include it and any trailing bytes in
        // the recording identity, exactly as when the cache reads the whole file separately.
        while (input.read(buffer) >= 0) checkActive()
        if (input.position != stream.channel.size()) return null
        return Index(members, digest.digest())
    }

    /** Original local ZIP records in original order. Positional reads never move the pinned cursor. */
    private class MemberStream(
        private val channel: FileChannel,
        private val members: List<Member>,
    ) : InputStream() {
        private var next = 0
        private var position = 0L
        private var until = 0L
        private val one = ByteArray(1)

        override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (position == until) {
                val member = members.getOrNull(next++) ?: return -1
                position = member.from
                until = member.until
            }
            val count = minOf(len.toLong(), until - position).toInt()
            val n = channel.read(ByteBuffer.wrap(b, off, count), position)
            if (n <= 0) throw IOException("Incomplete saved Replay member")
            position += n
            return n
        }
    }

    internal companion object {
        private const val BUFFER = 64 * 1024
        const val MAX_MEMBERS = 16_384
        const val MAX_PATH_LENGTH = 512
        private const val MAX_EXPANDED = 256L * 1024 * 1024
    }
}
