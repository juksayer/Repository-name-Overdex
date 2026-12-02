package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** A trainer's statement, separate from the source archive and automatic observations. */
@Serializable
data class ReplayTrainerCorrection(
    val id: String,
    val matchId: String,
    /** Offset from the match start, not the device's nonportable monotonic clock. */
    val matchOffsetNanos: Long,
    val kind: ReplayCorrectionKind,
    /** The Pokémon's side, or the side that conceded for a concession entry. */
    val side: ReplayCorrectionSide,
    val speciesName: String,
    val moveName: String? = null,
    val note: String = "",
    val authorName: String,
    val createdAtMillis: Long,
    /** An explicit trainer assertion, never inferred solely from proximity. */
    val finishingMoveId: String? = null,
    /** Source identity is retained when another trainer's file is imported. */
    val originMatchId: String? = null,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val previousSpeciesNames: List<String> = emptyList(),
    /** A cause note attached to an existing machine faint, not a separate performed move. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val reviewedFaintMarkerId: String? = null,
) {
    fun withSpecies(name: String): ReplayTrainerCorrection {
        require(kind != ReplayCorrectionKind.CONCESSION)
        val species = name.trim()
        require(species.isNotEmpty() && species.length <= 100)
        return if (species == speciesName) this else copy(speciesName = species,
            previousSpeciesNames = previousSpeciesNames + speciesName)
    }

    internal fun follows(older: ReplayTrainerCorrection): Boolean =
        previousSpeciesNames.size > older.previousSpeciesNames.size &&
            previousSpeciesNames.take(older.previousSpeciesNames.size + 1) == older.previousSpeciesNames + older.speciesName &&
            copy(speciesName = older.speciesName, previousSpeciesNames = older.previousSpeciesNames) == older

    fun validate() {
        require(previousSpeciesNames.all { it.isNotBlank() && it.length <= 100 })
        require(previousSpeciesNames.isEmpty() || kind != ReplayCorrectionKind.CONCESSION)
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false))
        require(matchId.isNotBlank() && matchId.length <= 200)
        require(matchOffsetNanos in 0..3_600_000_000_000L) { "Entry time must be within one hour of match start." }
        require(if (kind == ReplayCorrectionKind.CONCESSION) speciesName.isEmpty()
            else speciesName.isNotBlank() && speciesName.length <= 100)
        require(authorName.isNotBlank() && authorName.length <= 100)
        require(note.length <= 2000)
        require(moveName == null || (moveName.isNotBlank() && moveName.length <= 100))
        require(kind.isMove == (moveName != null))
        require(createdAtMillis >= 0)
        require(reviewedFaintMarkerId == null || (kind.isMove &&
            reviewedFaintMarkerId.length <= 80 &&
            reviewedFaintMarkerId.startsWith(if (side == ReplayCorrectionSide.PLAYER) "faint:OPPONENT:" else "faint:PLAYER:") &&
            reviewedFaintMarkerId.substringAfterLast(':').toLongOrNull() != null))
        require(originMatchId == null || (originMatchId.isNotBlank() && originMatchId.length <= 200))
        require(finishingMoveId == null || (kind == ReplayCorrectionKind.FAINT &&
            runCatching { UUID.fromString(finishingMoveId).toString() == finishingMoveId }.getOrDefault(false) &&
            finishingMoveId != id))
    }
}

@Serializable enum class ReplayCorrectionKind {
    FAST_MOVE, CHARGED_MOVE, FAINT, CONCESSION;

    val isMove: Boolean get() = this == FAST_MOVE || this == CHARGED_MOVE
}

@Serializable enum class ReplayCorrectionSide {
    PLAYER, OPPONENT;

    val concessionLabel: String get() = if (this == OPPONENT) "Win by concession" else "Loss by concession"
}

/** Each statement is independently retained; a bad file cannot hide other corrections. */
class ReplayTrainerCorrectionStore(private val root: File) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }
    private val directory get() = File(root, "replay_trainer_corrections")

    private companion object { val writeLock = Any() }

    fun changeSpecies(previous: ReplayTrainerCorrection, name: String) = synchronized(writeLock) {
        val current = list(previous.matchId).singleOrNull { it.id == previous.id }
        check(current == previous) { "Entry changed. Reopen it before editing." }
        val edited = previous.withSpecies(name)
        if (edited != previous) write(edited)
    }

    fun add(correction: ReplayTrainerCorrection) = synchronized(writeLock) {
        correction.validate()
        check(!file(correction.matchId, correction.id).exists()) { "Correction already exists." }
        write(correction)
    }

    private fun write(correction: ReplayTrainerCorrection) {
        correction.validate()
        check(directory.isDirectory || directory.mkdirs()) { "Could not create correction storage." }
        val target = file(correction.matchId, correction.id)
        val bytes = json.encodeToString(correction).toByteArray(Charsets.UTF_8)
        require(bytes.size <= 16_384) { "Correction exceeds the saved entry size limit." }
        val temporary = File.createTempFile("correction-", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    fun list(matchId: String): List<ReplayTrainerCorrection> {
        val prefix = hash(matchId) + "-"
        return directory.listFiles().orEmpty().asSequence()
            .filter { it.isFile && it.name.startsWith(prefix) && it.name.endsWith(".json") && it.length() <= 16_384 }
            .mapNotNull { file -> runCatching {
                json.decodeFromString<ReplayTrainerCorrection>(file.readText()).also {
                    it.validate()
                    require(it.matchId == matchId && file == this.file(matchId, it.id))
                }
            }.getOrNull() }
            .sortedWith(compareBy<ReplayTrainerCorrection> { it.matchOffsetNanos }.thenBy { it.id })
            .toList()
    }

    /** The caller explicitly confirms the target match and whether perspectives are reversed. */
    fun importFile(bytes: ByteArray, targetMatchId: String, reverseSides: Boolean): Int = synchronized(writeLock) {
        require(targetMatchId.isNotBlank() && targetMatchId.length <= 200)
        val source = ReplayCorrectionTransfer.decode(bytes)
        val mapped = source.entries.map { entry -> if (source.sourceMatchId == targetMatchId && !reverseSides) entry else entry.copy(matchId = targetMatchId,
            side = if (!reverseSides) entry.side else if (entry.side == ReplayCorrectionSide.PLAYER)
                ReplayCorrectionSide.OPPONENT else ReplayCorrectionSide.PLAYER,
            originMatchId = entry.originMatchId ?: source.sourceMatchId,
            reviewedFaintMarkerId = entry.reviewedFaintMarkerId?.let { marker ->
                if (!reverseSides) marker else if (entry.side == ReplayCorrectionSide.PLAYER)
                    marker.replaceFirst("faint:OPPONENT:", "faint:PLAYER:")
                else marker.replaceFirst("faint:PLAYER:", "faint:OPPONENT:")
            }) }
        val existing = list(targetMatchId).associateBy { it.id }
        mapped.forEach { entry -> require(existing[entry.id]?.let { it == entry || it.follows(entry) || entry.follows(it) } != false) {
            "An entry with the same ID already has different content."
        } }
        val importDirectory = File(root, "replay_correction_imports")
        check(importDirectory.isDirectory || importDirectory.mkdirs())
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val original = File(importDirectory, "$digest.json")
        if (!original.exists()) {
            val temp = File.createTempFile("import-", ".tmp", importDirectory)
            try {
                FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
                Files.move(temp.toPath(), original.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally { temp.delete() }
        }
        val updates = mapped.filter { entry -> existing[entry.id]?.let(entry::follows) != false }
        updates.forEach(::write)
        updates.size
    }

    private fun file(matchId: String, id: String) = File(directory, "${hash(matchId)}-$id.json")
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
