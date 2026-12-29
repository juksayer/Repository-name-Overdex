package com.example.overdex.battle.archive

import com.example.overdex.battle.observation.MatchId
import com.example.overdex.battle.reality.RealityTimeline
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Exports the currently recorded articles belonging to one Match.
 *
 * Preserves append order and does not imply that the Match is complete.
 * Storage and stream lifecycle follow the package writer's contract.
 * Mapping and writing failures propagate to the caller.
 */
object MatchArchiveExporter {

    fun export(
        realityTimeline: RealityTimeline,
        matchId: MatchId,
        output: OutputStream,
        artifactRepositoryRoot: File? = null,
        mode: MatchArchiveExportMode = MatchArchiveExportMode.COMPACT_CITED_EVIDENCE,
        onArtifactVerified: ((completed: Int, total: Int) -> Unit)? = null
    ): MatchArchiveManifest {
        val archive = snapshot(realityTimeline, matchId)
        return MatchArchivePackageWriter.write(MatchEndAttackCredit.resolve(archive,
            images = artifactRepositoryRoot?.let { TerminalBarImages(it) }).forExport(mode),
            output, artifactRepositoryRoot, onArtifactVerified)
    }

    internal suspend fun exportReviewed(
        realityTimeline: RealityTimeline, matchId: MatchId, output: OutputStream, artifactRepositoryRoot: File?,
        mode: MatchArchiveExportMode, reviewCompleted: suspend (MatchArchive) -> MatchArchive,
        onArtifactVerified: ((completed: Int, total: Int) -> Unit)?
    ): MatchArchiveManifest {
        val archive = snapshot(realityTimeline, matchId)
        val completed = reviewCompleted(archive).forExport(mode)

        return MatchArchivePackageWriter.write(completed, output, artifactRepositoryRoot, onArtifactVerified)
    }

    private fun snapshot(realityTimeline: RealityTimeline, matchId: MatchId) = MatchArchive(
        matchId = matchId.value,
        articles = realityTimeline.getArticles().filter { it.matchId == matchId }.map(RealityArticleArchiveMapper::map),
    )

    /**
     * Generates a unique match archive filename using the device's local date and time
     * in the format `yyyy-MM-dd_HH-mm-ss.odxmatch.zip`, adding a numeric suffix before
     * `.odxmatch.zip` if the filename already exists.
     */
    fun generateExportFilename(dir: File, date: Date = Date()): String {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT)
        val baseTimestamp = dateFormat.format(date)
        var candidate = "$baseTimestamp.odxmatch.zip"
        var counter = 1
        while (File(dir, candidate).exists()) {
            candidate = "${baseTimestamp}_$counter.odxmatch.zip"
            counter++
        }
        return candidate
    }
}
