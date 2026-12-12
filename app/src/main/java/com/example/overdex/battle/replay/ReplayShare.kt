package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.MatchArchive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** A portable review of the original Timeline, with the sender's recovered readings alongside it. */
@Serializable
class SharedReplay internal constructor(
    val archive: MatchArchive,
    internal val readings: ReplayReviewEvidence,
    val version: Int = 1,
)

internal object ReplayShare {
    const val CHUNK_BYTES = 512 * 1024
    const val MAX_BYTES = 16 * CHUNK_BYTES
    private const val MAX_EXPANDED_BYTES = 32 * 1024 * 1024
    private val json = Json { classDiscriminator = "kind" }

    fun encode(replay: PreparedReplay): ByteArray {
        val evidence = replay.reviewEvidence
        // Shared Replay v1 predates the decoded local glyph proof. Leave that
        // optional field in the disk review and preserve the v1 wire shape.
        val share = SharedReplay(replay.archive.copy(mediaIncluded = false), evidence.copy(
            endingReview = evidence.endingReview.copy(shieldImpacts = evidence.endingReview.shieldImpacts.map {
                it.copy(localizedBlockProofId = null)
            }),
        ))
        val raw = json.encodeToString(SharedReplay.serializer(), share).encodeToByteArray()
        require(raw.size <= MAX_EXPANDED_BYTES) { "This Replay is too large to share." }
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(raw) }
        return output.toByteArray().also {
            require(it.size <= MAX_BYTES) { "This Replay is too large to share." }
        }
    }

    fun decode(compressed: ByteArray): SharedReplay {
        require(compressed.size in 1..MAX_BYTES) { "Invalid Replay size." }
        val output = ByteArrayOutputStream()
        GZIPInputStream(compressed.inputStream()).use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                require(output.size() + count <= MAX_EXPANDED_BYTES) { "Invalid expanded Replay size." }
                output.write(buffer, 0, count)
            }
        }
        val share = json.decodeFromString(SharedReplay.serializer(), output.toString("UTF-8"))
        require(share.version == 1 && share.archive.schemaVersion == 1) { "Unsupported Replay version." }
        require(!share.archive.mediaIncluded && share.archive.articles.isNotEmpty() &&
            share.archive.articles.all { it.matchId == share.archive.matchId }) { "Invalid shared Timeline." }
        return share
    }
}
