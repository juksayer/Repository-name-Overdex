package com.example.overdex.comms

import com.example.overdex.battle.replay.ReplayShare
import com.example.overdex.battle.replay.SharedReplay
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

internal object TrainerReplayCode {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val random = SecureRandom()
    private val pattern = Regex("ODX[$ALPHABET]{12}")

    fun create(): String = (1..12).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
    fun display(id: String): String = "ODX-" + id.chunked(4).joinToString("-")
    fun parse(input: String): String {
        val normalized = input.uppercase(Locale.ROOT).filterNot { it.isWhitespace() || it == '-' }
        require(pattern.matches(normalized)) { "Enter an Overdex Replay code, including ODX." }
        return normalized.removePrefix("ODX")
    }
}

/** Stores one review in the existing Firebase project. A conversation authorizes the code. */
internal class TrainerReplayCodes(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
) {
    suspend fun copyCode(account: String, conversation: String, bytes: ByteArray): String {
        require(bytes.size in 1..ReplayShare.MAX_BYTES)
        checkAccount(account)
        val id = TrainerReplayCode.create()
        val document = db.collection("trainerReplayCodes").document(id)
        val batch = db.batch()
        batch.set(document, mapOf(
            "ownerId" to account, "conversationId" to conversation, "byteCount" to bytes.size,
            "sha256" to hash(bytes), "createdAt" to FieldValue.serverTimestamp(),
        ))
        val chunkCount = (bytes.size + ReplayShare.CHUNK_BYTES - 1) / ReplayShare.CHUNK_BYTES
        repeat(chunkCount) { index ->
            val offset = index * ReplayShare.CHUNK_BYTES
            val chunk = bytes.copyOfRange(offset, minOf(offset + ReplayShare.CHUNK_BYTES, bytes.size))
            batch.set(document.collection("chunks").document(index.toString()), mapOf(
                "index" to index, "data" to Blob.fromBytes(chunk),
            ))
        }
        batch.commit().await()
        checkAccount(account)
        return TrainerReplayCode.display(id)
    }

    suspend fun open(account: String, code: String): SharedReplay {
        val id = TrainerReplayCode.parse(code)
        checkAccount(account)
        val document = db.collection("trainerReplayCodes").document(id)
        try {
            val manifest = document.get(Source.SERVER).await()
            val size = manifest.getLong("byteCount") ?: error("Replay unavailable.")
            require(size in 1L..ReplayShare.MAX_BYTES.toLong()) { "Invalid shared Replay size." }
            val bytes = ByteArray(size.toInt())
            for (offset in bytes.indices step ReplayShare.CHUNK_BYTES) {
                checkAccount(account)
                val index = offset / ReplayShare.CHUNK_BYTES
                val chunk = document.collection("chunks").document(index.toString()).get(Source.SERVER).await()
                    .getBlob("data")?.toBytes() ?: error("The shared Replay is incomplete.")
                require(chunk.size == minOf(ReplayShare.CHUNK_BYTES, bytes.size - offset)) {
                    "The shared Replay is incomplete."
                }
                chunk.copyInto(bytes, offset)
            }
            require(hash(bytes) == manifest.getString("sha256")) { "The shared Replay did not pass its integrity check." }
            checkAccount(account)
            return ReplayShare.decode(bytes)
        } catch (error: FirebaseFirestoreException) {
            if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                error.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                throw IllegalArgumentException("Replay code unavailable for this account.")
            }
            throw error
        }
    }

    private fun checkAccount(expected: String) {
        require(auth.currentUser?.takeUnless { it.isAnonymous }?.uid == expected) {
            "Your Trainer Comms account changed. Try again."
        }
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
