package com.example.overdex.battle.history

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import com.example.overdex.battle.archive.ArchiveDirectoryManager
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.coroutines.coroutineContext

@Serializable
data class IndexedBattleRecord(val record: BattleRecord, val archiveUri: String,
    val archiveBytes: Long, val archiveModifiedAt: Long, val indexVersion: Int = 1,
    val hpTravel: List<HpTravelProfile>? = null)

data class BattleRecordLibrary(val records: List<IndexedBattleRecord>, val failures: List<String>)

internal data class HpTravelLookup(val profiles: List<HpTravelProfile>, val unreadableArchives: Int)

/** Small, rebuildable JSON indexes. Reading history never decodes or retains PNGs. */
class BattleRecordStore(private val context: Context) {
    private val directory = File(context.filesDir, "battle_records")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun save(archive: MatchArchive, entry: ArchiveDirectoryManager.ArchiveEntry): IndexedBattleRecord = synchronized(writeLock) {
        write(IndexedBattleRecord(BattleRecordProjector.project(archive), entry.uri.toString(),
            entry.byteCount, entry.lastModified, INDEX_VERSION, HpTravelProjector.project(archive)))
    }

    private fun write(indexed: IndexedBattleRecord): IndexedBattleRecord {
        directory.mkdirs()
        val target = AtomicFile(indexFile(indexed.record.matchId))
        val out = target.startWrite()
        try { out.write(json.encodeToString(indexed).toByteArray()); target.finishWrite(out) }
        catch (error: Exception) { target.failWrite(out); throw error }
        return indexed
    }

    /** Retiring a smaller export must not replace a richer lifetime record. */
    fun preserveBeforeArchiveRemoval(archive: MatchArchive, entry: ArchiveDirectoryManager.ArchiveEntry) = synchronized(writeLock) {
        val previous = runCatching {
            json.decodeFromString<IndexedBattleRecord>(AtomicFile(indexFile(archive.matchId)).readFully().toString(Charsets.UTF_8))
        }.getOrNull()
        update(archive, entry, previous)
        Unit
    }

    private fun update(archive: MatchArchive, entry: ArchiveDirectoryManager.ArchiveEntry,
        previous: IndexedBattleRecord?): IndexedBattleRecord = synchronized(writeLock) {
        when {
            // A travel-only backfill must leave the rest of this indexed record alone.
            previous != null && previous.indexVersion == INDEX_VERSION &&
                previous.archiveUri == entry.uri.toString() && previous.archiveBytes == entry.byteCount &&
                previous.archiveModifiedAt == entry.lastModified && previous.record.articleCount == archive.articles.size &&
                previous.hpTravel?.any { it.horizontal == null } == true ->
                write(previous.copy(hpTravel = HpTravelProjector.project(archive)))
            previous == null || archive.articles.size >= previous.record.articleCount -> save(archive, entry)
            previous.indexVersion < MODE_INDEX_VERSION || previous.hpTravel == null -> write(previous.copy(
                record = if (previous.indexVersion < MODE_INDEX_VERSION)
                    previous.record.copy(mode = battleRecordMode(archive)) else previous.record,
                indexVersion = maxOf(previous.indexVersion, MODE_INDEX_VERSION),
                hpTravel = previous.hpTravel ?: HpTravelProjector.project(archive),
            ))
            else -> previous
        }
    }

    // Read the small history index off the capture thread; never open match ZIPs for the HUD.
    internal suspend fun readRecentResults(): List<RecentMatchResult> = withContext(Dispatchers.IO) {
        val results = readCachedRecords().mapNotNull { indexed ->
            val row = indexed.record
            val result = com.example.overdex.model.BattleResult.entries.firstOrNull { it.name == row.result }
            result?.let { RecentMatchResult(row.matchId, row.recordedAt, it) }
        }.toList()
        recentMatchResults(emptyList(), results)
    }

    private fun readCachedRecords(): Sequence<IndexedBattleRecord> =
        directory.listFiles().orEmpty().asSequence().filter { it.extension == "json" }.mapNotNull {
            runCatching { json.decodeFromString<IndexedBattleRecord>(AtomicFile(it).readFully().toString(Charsets.UTF_8)) }.getOrNull()
        }

    suspend fun refresh(onProgress: (Int, Int) -> Unit = { _, _ -> }): BattleRecordLibrary =
        refreshIndex(onProgress = onProgress)

    internal suspend fun hpTravelFor(speciesId: Int, name: String): HpTravelLookup {
        val species = HpTravelProjector.nameKey(name.substringBefore(" ("))
        fun matches(profile: HpTravelProfile) = profile.key.speciesId == speciesId ||
            (profile.key.speciesId == null && HpTravelProjector.nameKey(profile.key.species) == species)
        // Only the requested Pokédex section needs older horizontal measurements.
        // Opening the match list or the HUD must not rescan archives for these.
        val library = refreshIndex(hpBackfill = ::matches)
        val profiles = library.records.flatMap { it.hpTravel.orEmpty() }.filter(::matches)
        return HpTravelLookup(mergeHpTravel(profiles), library.failures.size)
    }

    /** Only app-owned, still-present archives are candidates. An index is not proof of an available file. */
    internal suspend fun openHpTravelSource(anchor: HpTravelReplayAnchor): HpTravelReplaySource =
        withContext(Dispatchers.IO) {
            val indexedUri = runCatching {
                json.decodeFromString<IndexedBattleRecord>(
                    AtomicFile(indexFile(anchor.matchId)).readFully().toString(Charsets.UTF_8),
                ).archiveUri
            }.getOrNull()
            val candidates = ArchiveDirectoryManager(context).listArchives().filter {
                !it.name.startsWith("active-") &&
                    (anchor.isNamedArchive(it.name) || it.uri.toString() == indexedUri)
            }
            var unreadable = false
            var matchingArchive = false
            for (entry in candidates) {
                coroutineContext.ensureActive()
                val candidate = try {
                    readArchive(entry.uri)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (_: java.io.FileNotFoundException) {
                    continue // Retired between listing and reading.
                } catch (_: Exception) {
                    unreadable = true
                    continue
                }
                if (candidate.matchId != anchor.matchId) continue
                matchingArchive = true
                if (anchor.isPresentIn(candidate)) return@withContext HpTravelReplaySource.Found(candidate, entry.uri)
            }
            when {
                matchingArchive -> HpTravelReplaySource.ReadingNotInCopy
                unreadable -> HpTravelReplaySource.Unreadable
                else -> HpTravelReplaySource.NotOnDevice
            }
        }

    private suspend fun refreshIndex(hpBackfill: ((HpTravelProfile) -> Boolean)? = null,
        onProgress: (Int, Int) -> Unit = { _, _ -> }):
        BattleRecordLibrary = withContext(Dispatchers.IO) {
        val cached = readCachedRecords().toList()
        val byUri = cached.associateBy { it.archiveUri }
        val records = cached.associateBy { it.record.matchId }.toMutableMap()
        val failures = mutableListOf<String>()
        val entries = ArchiveDirectoryManager(context).listArchives().filterNot { it.name.startsWith("active-") }
        entries.forEachIndexed { index, entry ->
            coroutineContext.ensureActive()
            onProgress(index, entries.size)
            val previous = byUri[entry.uri.toString()]
            if (previous == null || previous.archiveBytes != entry.byteCount ||
                previous.archiveModifiedAt != entry.lastModified || previous.indexVersion != INDEX_VERSION ||
                (hpBackfill != null && (previous.hpTravel == null ||
                    previous.hpTravel.any { it.horizontal == null && hpBackfill(it) }))
            ) {
                try {
                    val archive = readArchive(entry.uri)
                    // Full/compact copies are the same match. Prefer the more complete record,
                    // not another set of lifetime increments.
                    records[archive.matchId] = update(archive, entry, records[archive.matchId])
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    failures += "${entry.name}: ${error.message}"
                }
            }
        }
        onProgress(entries.size, entries.size)
        BattleRecordLibrary(records.values.sortedByDescending { it.record.recordedAt }, failures)
    }

    fun readArchive(uri: Uri): MatchArchive = context.contentResolver.openInputStream(uri)?.use {
        MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
    } ?: error("The recorded match is no longer available.")

    private fun indexFile(id: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(directory, "$name.json")
    }
    private companion object {
        private const val MODE_INDEX_VERSION = 2
        const val INDEX_VERSION = 3
        val writeLock = Any()
    }
}
