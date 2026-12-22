package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
data class ReplayShieldPanelReading(val cropArticleId: String, val sha256: String)

/** A native Protect Shield facet seen in the announcement strip before an incoming move. */
internal object ReplayShieldPanel {
    private const val LOOKBACK = 5_000_000_000L
    private const val NEAR_RELEASE = 2_500_000_000L
    private const val BUCKET = 400_000_000L
    private const val MAX_REVIEW_BYTES = 3_000_000L

    fun incoming(row: ArchivedRealityArticle) =
        row.sourceId == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" &&
            (row.payload as? ArchivedChargedMoveEnergySpent)?.side == "OPPONENT" && row.monotonicTimeNanos != null

    fun eligible(row: ArchivedRealityArticle, moveAt: Long): Boolean {
        val p = row.payload as? ArchivedCropCaptured ?: return false
        return row.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" && p.cropName == "AnnouncementCrop" &&
            row.monotonicTimeNanos?.let { moveAt - it in 1..LOOKBACK } == true &&
            p.overlayBounds == null && p.statusBarRows == 0 && p.mediaType == "image/png" &&
            p.byteCount in 1..128_000 && p.artifactPath == "artifacts/crops/sha256/${p.sha256}.png" &&
            p.sourceWidth in 240..2160 && p.sourceHeight in 420..3840 &&
            p.cropLeft in 0 until p.cropRight && p.cropRight <= p.sourceWidth &&
            p.cropTop in 0 until p.cropBottom && p.cropBottom <= p.sourceHeight &&
            p.cropRight - p.cropLeft >= 3 * p.sourceWidth / 4 && p.cropBottom - p.cropTop in 20..160
    }

    fun candidates(rows: List<ArchivedRealityArticle>): List<ArchivedRealityArticle> {
        val strips = rows.filter { it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" }
            .sortedWith(compareBy({ it.monotonicTimeNanos }, { it.articleId }))
        val windows = rows.filter(::incoming).sortedBy { it.monotonicTimeNanos }.take(24).map { move ->
            val at = requireNotNull(move.monotonicTimeNanos)
            at to strips.filter { it.matchId == move.matchId && eligible(it, at) }
        }
        // Keep the previous dense near-release samples as well as sparse
        // early samples. Do not trade an existing readable panel for an
        // earlier but unreadable frame in a newly added bucket.
        val near = windows.flatMap { (at, candidates) ->
            candidates.filter { at - requireNotNull(it.monotonicTimeNanos) <= NEAR_RELEASE }.takeLast(8)
        }.distinctBy { it.articleId }
        val nearIds = near.mapTo(hashSetOf()) { it.articleId }
        val counted = near.mapTo(hashSetOf()) { (it.payload as ArchivedCropCaptured).artifactPath }
        var bytes = 0L
        val earlier = windows.flatMap { (at, candidates) ->
            candidates.distinctBy { (at - requireNotNull(it.monotonicTimeNanos) - 1) / BUCKET }
        }.distinctBy { it.articleId }.filter { row ->
            if (row.articleId in nearIds) return@filter false
            val crop = row.payload as ArchivedCropCaptured
            if (crop.artifactPath in counted) true
            else if (bytes + crop.byteCount > MAX_REVIEW_BYTES) false
            else {
                counted += crop.artifactPath
                bytes += crop.byteCount
                true
            }
        }
        return near + earlier
    }

    /** Seven solid rows, expanding symmetrically at the hexagon's 30-degree edge.
     * Reject broad/multicolor charge effects, isolated particles and tinted text. */
    fun inspect(row: ArchivedRealityArticle, pixel: (Int, Int) -> Int): ReplayShieldPanelReading? {
        val crop = row.payload as? ArchivedCropCaptured ?: return null
        val w = crop.cropRight - crop.cropLeft
        val h = crop.cropBottom - crop.cropTop
        if (w < 80 || h < 20) return null
        fun edge(y: Int): Pair<Int, Int>? {
            var left = -1
            var right = -1
            var count = 0
            for (x in 0 until w) {
                val p = pixel(x, y)
                val r = (p shr 16) and 255
                val g = (p shr 8) and 255
                val b = p and 255
                if (p ushr 24 == 255 && r >= 145 && b >= 180 && r - g >= 30 && b - g >= 50) {
                    if (left < 0) left = x
                    right = x
                    count++
                }
            }
            if (count !in (w * 16 / 100)..(w * 42 / 100) || count * 20 < (right - left + 1) * 19 ||
                abs(left + right + 2 * crop.cropLeft - crop.sourceWidth) > crop.sourceWidth / 25) return null
            return left to right
        }
        // A thin band of sky sometimes occupies the top of the strip. Only retry
        // a missing top edge. Require seven full, centered rows in either view.
        val top = edge(0)
        val start = if (top == null) h / 6 else 0
        var previous = top ?: edge(start) ?: return null
        val dy = (h - 1 - start) / 6
        val slope = (dy * 35 / 100)..(dy * 80 / 100 + 1)
        for (step in 1..6) {
            val current = edge(start + (h - 1 - start) * step / 6) ?: return null
            if (previous.first - current.first !in slope || current.second - previous.second !in slope) return null
            previous = current
        }
        return ReplayShieldPanelReading(row.articleId, crop.sha256)
    }
}
