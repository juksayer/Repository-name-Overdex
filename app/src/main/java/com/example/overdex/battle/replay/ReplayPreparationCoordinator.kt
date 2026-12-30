package com.example.overdex.battle.replay

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.model.Pokemon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

/** Shares preparation for immutable generations of app-owned archives. */
class ReplayPreparationCoordinator internal constructor(
    private val context: Context,
    scope: CoroutineScope,
    canPrepare: Flow<Boolean>,
    findPokemon: suspend (String) -> Pokemon?,
    speciesNames: suspend () -> Set<String>,
    beforeReplacementReview: (suspend () -> Unit)? = null,
) {
    private data class Revision(
        val uri: Uri, val device: Long, val inode: Long, val size: Long,
        val modified: Long, val nanos: Long, val changed: Long, val changedNanos: Long,
    )

    // A result can be saved before its final faint. A viewer of the completed
    // first revision stays subscribed while a late save replaces the archive.
    private val saves = MutableStateFlow(0L)
    private val scheduling = Mutex()
    private val captureAllowsPreparation = canPrepare.stateIn(scope, SharingStarted.Eagerly, false)
    private val queue = ReplayPreparationQueue<Revision>(
        scope, captureAllowsPreparation, { it.uri.toString() },
        readyCapacity = if (context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == false) 2 else 1,
    ) { revision, update ->
        fun superseded() = ReplayPreparationState(superseded = true)
        withContext(Dispatchers.IO) {
            val descriptor = context.contentResolver.openFileDescriptor(revision.uri, "r")
                ?: throw FileNotFoundException("Recording unavailable.")
            descriptor.use {
                if (revision != stat(revision.uri, descriptor)) return@withContext superseded()
                // Every reader must see the same open inode when late testimony replaces the ZIP.
                // These streams are opened and closed sequentially by the preparation stages.
                val openRevision = {
                    Os.lseek(descriptor.fileDescriptor, 0L, OsConstants.SEEK_SET)
                    ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(descriptor.fileDescriptor))
                }
                val archive = MatchArchivePackageReader.read(openRevision())
                val inputs = readyInputs(archive.matchId)
                val prepared = prepareReplay(context, archive, revision.uri,
                    ReplayReferenceLookup.fromRepository(findPokemon, speciesNames), update,
                    openSavedRevision = openRevision, beforeReplacementReview = beforeReplacementReview)
                if (revision != revisionOf(revision.uri)) superseded()
                else prepared.copy(readyInputs = inputs?.takeIf { it == readyInputs(archive.matchId) })
            }
        }
    }

    internal fun owns(uri: Uri): Boolean = uri.authority == "${context.packageName}.archive-files"

    internal suspend fun warm(uri: Uri) {
        if (request(uri, foreground = false) != null) saves.update { it + 1 }
    }

    internal fun observe(uri: Uri): Flow<ReplayPreparationState> = flow {
        while (true) {
            val generation = saves.value
            val opened = request(uri, foreground = true)
            if (opened == null) {
                emit(ReplayPreparationState(complete = true, error = "Recording unavailable."))
                break
            }
            val (revision, request) = opened
            if (request.value.playableReplay != null) {
                Log.i("REPLAY_PREPARE", "Prepared Replay available at open: ${request.value.replay?.archive?.matchId}")
            }
            val final = request.combine(captureAllowsPreparation) { state, allowed ->
                if (!allowed && !state.complete && !state.superseded)
                    state.copy(progress = ReplayCropProgress("WAITING FOR DROIDBALL TO FINISH RECORDING"))
                else state
            }.onEach { state ->
                if (!state.superseded) emit(state)
            }.first { it.complete || it.superseded }
            if (final.superseded) continue
            if (final.playableReplay == null) break
            saves.first { it != generation && revisionOf(uri) != revision }
            emit(ReplayPreparationState())
        }
    }

    private suspend fun request(uri: Uri, foreground: Boolean): Pair<Revision, StateFlow<ReplayPreparationState>>? =
        scheduling.withLock {
            val revision = revisionOf(uri) ?: return@withLock null
            queue.cached(revision)?.let { cached ->
                val ready = cached.playableReplay
                val matchId = ready?.archive?.matchId
                if (cached.readyInputs == null || matchId == null || ready?.catalogue?.matches(ready.archive) != true ||
                    cached.readyInputs != withContext(Dispatchers.IO) { readyInputs(matchId) }) {
                    queue.discardCached(revision, cached)
                }
            }
            revision to queue.request(revision, foreground)
        }

    private fun readyInputs(matchId: String): List<String>? = try {
        val root = context.filesDir
        val video = File(root, "replay_video_reviews")
        val files = buildList {
            // Full frames are content-addressed, immutable files; changes to membership
            // (including eviction of old frames) change the directory's revision.
            add(File(root, "artifacts/frames/sha256"))
            if (runCatching { java.util.UUID.fromString(matchId).toString() == matchId }.getOrDefault(false)) {
                add(File(video, "$matchId.json"))
                add(File(video, "$matchId.mp4"))
            }
        }
        files.map { file ->
            try {
                val s = Os.stat(file.path)
                "${s.st_dev}:${s.st_ino}:${s.st_size}:${s.st_mtim.tv_sec}:${s.st_mtim.tv_nsec}:${s.st_ctim.tv_sec}:${s.st_ctim.tv_nsec}"
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.ENOENT) "absent" else throw e
            }
        }
    } catch (_: ErrnoException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private suspend fun revisionOf(uri: Uri): Revision? = withContext(Dispatchers.IO) {
        if (!owns(uri)) return@withContext null
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { stat(uri, it) }
        } catch (_: FileNotFoundException) {
            null
        } catch (_: ErrnoException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun stat(uri: Uri, descriptor: ParcelFileDescriptor): Revision {
        val stat = Os.fstat(descriptor.fileDescriptor)
        // A same-size rewrite with a restored mtime must also invalidate the ready model.
        return Revision(uri, stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtim.tv_sec, stat.st_mtim.tv_nsec,
            stat.st_ctim.tv_sec, stat.st_ctim.tv_nsec)
    }
}
