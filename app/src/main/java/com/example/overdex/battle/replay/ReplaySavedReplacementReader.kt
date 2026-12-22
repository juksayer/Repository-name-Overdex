package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.openEntries
import com.example.overdex.battle.archive.ArchivedForcedReplacementPromptWitnessed
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.data.observation.SharedLatinTextRecognizer
import com.example.overdex.model.observation.OcrTextEvidence
import com.google.mlkit.common.MlKitException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Re-read preserved native prompt pixels during Replay preparation, never during playback. */
internal object ReplaySavedReplacementReader {
    fun hasCandidates(archive: MatchArchive) = ReplayForcedReplacementFaint.candidates(archive).isNotEmpty()

    suspend fun review(archive: MatchArchive, openArchive: () -> InputStream?): MatchArchive {
        val groups = ReplayForcedReplacementFaint.candidates(archive)
        if (groups.isEmpty()) return archive
        val targets = groups.flatten().mapNotNull(ReplayForcedReplacementFaint::crop).associateBy { it.artifactPath }
        val bytesByPath = withContext(Dispatchers.IO) {
            try {
                val bytes = mutableMapOf<String, ByteArray>()
                val seen = hashSetOf<String>()
                openArchive.openEntries(targets.keys)?.let(::ZipInputStream)?.use { zip ->
                    val data = DataInputStream(zip)
                    while (true) {
                        ensureActive()
                        val entry = zip.nextEntry ?: break
                        val crop = targets[entry.name] ?: continue
                        if (!seen.add(entry.name)) {
                            bytes.remove(entry.name)
                            continue
                        }
                        val content = ByteArray(crop.byteCount.toInt())
                        try { data.readFully(content) } catch (_: EOFException) { continue }
                        if (zip.read() == -1 &&
                            ReplayRetainedAudioRecovery.sha(content) == crop.sha256) bytes[entry.name] = content
                    }
                }
                bytes
            } catch (_: IOException) {
                emptyMap()
            }
        }
        val prompts = groups.mapNotNull { group ->
            group.firstNotNullOfOrNull { row ->
                val crop = requireNotNull(ReplayForcedReplacementFaint.crop(row))
                val bytes = bytesByPath[crop.artifactPath] ?: return@firstNotNullOfOrNull null
                val bitmap = ArchivedImpactFrameRecognizer.decode(bytes, crop.cropRight - crop.cropLeft, crop.cropBottom - crop.cropTop)
                    ?: return@firstNotNullOfOrNull null
                val text = try {
                    SharedLatinTextRecognizer.readText(bitmap)
                } catch (e: MlKitException) {
                    if (e.errorCode == MlKitException.UNAVAILABLE) throw e
                    return@firstNotNullOfOrNull null
                } finally {
                    bitmap.recycle()
                }
                if (!ReplayForcedReplacementFaint.exact(text, row.monotonicTimeNanos!!)) return@firstNotNullOfOrNull null
                val reading = OcrTextEvidence("REPLAY_NATIVE_PROMPT", text, text, emptyList(), crop.sourceWidth, null)
                row.copy(articleId = "${row.articleId}:saved-replacement-message", sourceId = ReplayForcedReplacementFaint.SAVED_READER,
                    sequenceNumber = null, predecessorIds = listOf(row.articleId), evidenceReferences = listOf(row.articleId),
                    payload = ArchivedForcedReplacementPromptWitnessed(text, "EXACT_REPLACEMENT_PROMPT", reading))
            }
        }.distinctBy { it.articleId }
        return if (prompts.isEmpty()) archive else archive.copy(articles = archive.articles + prompts)
    }
}
