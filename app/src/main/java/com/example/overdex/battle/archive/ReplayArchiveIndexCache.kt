package com.example.overdex.battle.archive

import com.example.overdex.battle.archive.ReplayArchiveAccess.Index
import com.example.overdex.battle.archive.ReplayArchiveAccess.Member
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestOutputStream
import java.security.MessageDigest

/**
 * Disposable, app-private local-record directories. Length only locates a possible hit.
 * ReplayArchiveAccess must match the digest of the current pinned bytes before using it.
 * The separate checksum covers the directory itself, including the recording digest.
 */
internal class ReplayArchiveIndexCache(private val directory: File, private val platform: String) {
    private fun slot(size: Long) = File(directory, "$size.idx")

    fun candidate(size: Long): Index? {
        try {
            val file = slot(size)
            val length = file.length()
            if (length !in (HASH_BYTES + 1L)..MAX_BYTES) return null
            val body = ByteArray(length.toInt() - HASH_BYTES)
            val checksum = ByteArray(HASH_BYTES)
            DataInputStream(file.inputStream()).use {
                it.readFully(body)
                it.readFully(checksum)
                if (it.read() != -1 || !checksum.contentEquals(sha256().digest(body))) return null
            }
            val input = DataInputStream(body.inputStream())
            if (input.readInt() != VERSION || input.readUTF() != platform || input.readLong() != size) return null
            val hash = ByteArray(HASH_BYTES).also(input::readFully)
            val count = input.readInt()
            if (count !in 1..ReplayArchiveAccess.MAX_MEMBERS) return null
            var from = 0L
            val members = ArrayList<Member>(count)
            repeat(count) {
                val path = input.readUTF()
                val until = input.readLong()
                if (path.length > ReplayArchiveAccess.MAX_PATH_LENGTH || until <= from || until > size) return null
                members.add(Member(path, from, until))
                from = until
            }
            if (input.read() != -1) return null
            return Index(members, hash)
        } catch (_: IOException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
    }

    fun store(size: Long, index: Index, checkActive: () -> Unit) {
        if (index.members.isEmpty()) return
        try {
            directory.mkdirs()
            val temporary = File.createTempFile("building-", ".tmp", directory)
            try {
                temporary.outputStream().buffered().use { output ->
                    val digest = sha256()
                    val data = DataOutputStream(DigestOutputStream(output, digest))
                    data.writeInt(VERSION)
                    data.writeUTF(platform)
                    data.writeLong(size)
                    data.write(index.digest)
                    data.writeInt(index.members.size)
                    for (member in index.members) {
                        data.writeUTF(member.path)
                        data.writeLong(member.until)
                        if (data.size() + HASH_BYTES > MAX_BYTES) return
                    }
                    output.write(digest.digest())
                }
                checkActive()
                Files.move(temporary.toPath(), slot(size).toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temporary.delete()
            }
            directory.listFiles { file -> file.extension == "idx" }?.sortedByDescending { it.lastModified() }
                ?.drop(MAX_FILES)?.forEach { it.delete() }
        } catch (_: IOException) {
            // A successful scan remains usable even when storage is unavailable.
        } catch (_: SecurityException) {
            // Caching is optional.
        }
    }

    private fun sha256() = MessageDigest.getInstance("SHA-256")

    private companion object {
        // Bump if the scan's validation rules or the serialized directory change.
        const val VERSION = 1
        const val HASH_BYTES = 32
        const val MAX_BYTES = 1024L * 1024
        const val MAX_FILES = 16
    }
}
