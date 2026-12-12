package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.archive.MatchArchive
import kotlinx.serialization.Serializable

/** Two reviewed video frames bracket GO. An optional later frame extends the checked mapping. */
@Serializable
data class ReplayVideoClockCalibration(
    val goAbsentVideoNanos: Long,
    val anchors: List<Anchor>,
) {
    @Serializable
    data class Anchor(
        val cropArticleId: String,
        val cropSha256: String,
        val videoFrameNanos: Long,
        val uncertaintyNanos: Long,
    )

    internal fun resolve(archive: MatchArchive, startArticleId: String, videoAtGoNanos: Long): ReplayCalibratedVideoClock? {
        if (videoAtGoNanos !in 1..MAX_VIDEO_NANOS || goAbsentVideoNanos !in 0 until videoAtGoNanos ||
            videoAtGoNanos - goAbsentVideoNanos > MAX_GO_BRACKET_NANOS || anchors.size !in 2..3 ||
            anchors.distinctBy(Anchor::cropArticleId).size != anchors.size ||
            anchors.distinctBy(Anchor::cropSha256).size != anchors.size ||
            anchors.distinctBy(Anchor::videoFrameNanos).size != anchors.size) return null

        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val start = rows.singleOrNull { it.payload == ArchivedMatchStarted }?.takeIf { it.articleId == startArticleId }
            ?.monotonicTimeNanos ?: return null
        val end = rows.filter { it.payload is ArchivedMatchEnded }.mapNotNull { it.monotonicTimeNanos }.minOrNull()
            ?: return null
        val ordered = anchors.sortedBy(Anchor::videoFrameNanos)
        val times = ordered.map { anchor ->
            if (anchor.videoFrameNanos !in 0..MAX_VIDEO_NANOS ||
                anchor.uncertaintyNanos !in 0..MAX_ANCHOR_UNCERTAINTY_NANOS || !SHA256.matches(anchor.cropSha256)) return null
            val row = rows.singleOrNull { it.articleId == anchor.cropArticleId } ?: return null
            val crop = row.payload as? ArchivedCropCaptured ?: return null
            if (crop.sha256 != anchor.cropSha256 || crop.artifactPath != "artifacts/crops/sha256/${crop.sha256}.png" ||
                crop.mediaType != "image/png" || crop.byteCount <= 0 || crop.overlayBounds != null ||
                crop.cropLeft !in 0 until crop.cropRight || crop.cropRight > crop.sourceWidth ||
                crop.cropTop !in 0 until crop.cropBottom || crop.cropBottom > crop.sourceHeight) return null
            row.monotonicTimeNanos?.takeIf { it in 0..MAX_ARCHIVE_NANOS } ?: return null
        }
        val early = ordered.first()
        val firstAfterGo = ordered[1]
        val earlyAt = times.first()
        val lateAt = times.last()
        if (start !in (earlyAt + 1) until times[1] || lateAt > end ||
            times.zipWithNext().any { (before, after) -> before >= after } ||
            early.videoFrameNanos + early.uncertaintyNanos >= goAbsentVideoNanos ||
            firstAfterGo.videoFrameNanos - firstAfterGo.uncertaintyNanos <= videoAtGoNanos ||
            rows.any { row -> row.monotonicTimeNanos?.let { it in earlyAt..lateAt } == true &&
                (row.payload == ArchivedObservationRestartedByUser || row.payload == ArchivedScreenIgnoredByUser ||
                    row.payload == ArchivedObservationSessionStoppedByUser || isReplayConnectionInterruption(row)) }) return null

        // Use unit speed only when all independently reviewed frames admit the
        // same translation. Never stretch playback to force anchors to agree.
        val offsets = ordered.zip(times) { anchor, at ->
            val offset = at - anchor.videoFrameNanos
            (offset - anchor.uncertaintyNanos)..(offset + anchor.uncertaintyNanos)
        }
        val offsetLower = offsets.maxOf { it.first }
        val offsetUpper = offsets.minOf { it.last }
        if (offsetLower > offsetUpper) return null
        val visualGo = (goAbsentVideoNanos + offsetLower)..(videoAtGoNanos + offsetUpper)
        if (visualGo.first < earlyAt || visualGo.last > lateAt) return null
        val frameSpan = early.videoFrameNanos..ordered.last().videoFrameNanos
        return ReplayCalibratedVideoClock(visualGo, frameSpan, offsetLower..offsetUpper)
    }

    private companion object {
        val SHA256 = Regex("[a-f0-9]{64}")
        const val MAX_VIDEO_NANOS = 3_600_000_000_000L
        const val MAX_GO_BRACKET_NANOS = 100_000_000L
        const val MAX_ANCHOR_UNCERTAINTY_NANOS = 75_000_000L
        const val MAX_ARCHIVE_NANOS = Long.MAX_VALUE - MAX_VIDEO_NANOS - MAX_ANCHOR_UNCERTAINTY_NANOS
    }
}

internal data class ReplayCalibratedVideoClock(
    val visualGoRangeNanos: LongRange,
    private val videoFrameSpanNanos: LongRange,
    private val offsetRangeNanos: LongRange,
) {
    val visualGoAtNanos: Long get() = visualGoRangeNanos.midpoint()

    fun nativeVideoToArchiveRangeNanos(videoNanos: Long): LongRange? = videoNanos.takeIf { it in videoFrameSpanNanos }
        ?.let { (it + offsetRangeNanos.first)..(it + offsetRangeNanos.last) }

    fun nativeVideoToArchiveNanos(videoNanos: Long): Long? = nativeVideoToArchiveRangeNanos(videoNanos)?.midpoint()

    internal fun supportsResultRecordingOffset(offsetNanos: Long) = offsetNanos in offsetRangeNanos

    /** Opening-only extension for a continuous reviewed countdown with a matched glyph. */
    internal fun openingFrameTimeNanos(videoNanos: Long, goVideoNanos: Long): Long? {
        if (videoNanos !in maxOf(0L, goVideoNanos - 3_500_000_000L)..(goVideoNanos + 1_400_000_000L)) return null
        return nativeVideoToArchiveNanos(videoNanos) ?: videoNanos.takeIf { it < videoFrameSpanNanos.first }
            ?.plus(offsetRangeNanos.midpoint())
    }

    /** Extend only presentation after a verified outcome when the recording contains its own source clock. */
    internal fun resultDecorationTimeNanos(videoNanos: Long, recordingOffset: Long?): Long? {
        if (recordingOffset == null) return nativeVideoToArchiveNanos(videoNanos)
        if (!supportsResultRecordingOffset(recordingOffset) ||
            videoNanos !in videoFrameSpanNanos.first..(videoFrameSpanNanos.last + 8_000_000_000L) ||
            recordingOffset > Long.MAX_VALUE - videoNanos) return null
        return videoNanos + recordingOffset
    }

    private fun LongRange.midpoint() = first + (last - first) / 2
}
