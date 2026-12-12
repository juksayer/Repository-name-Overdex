package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.ArchivedPlayerShieldCountMeasured
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.observation.OpponentBattleResourceCounter
import kotlinx.serialization.Serializable

/** Crop-backed suppression for Replay. Original shield Articles remain in the archive. */
@Serializable
data class ReplayShieldCountRejection(
    val earlierCountArticleId: String,
    val rejectedArticleId: String,
    val laterCountArticleId: String,
    val rejectedCropIds: List<String>,
    val confirmingCropIds: List<String>,
)

internal object ReplayShieldCountReview {
    private const val MAX_REVIEWS = 4
    private const val MAX_COUNT_GAP = 20_000_000_000L
    private const val MAX_CONFIRMING_CROP_GAP = 5_000_000_000L
    private val hash = Regex("[a-f0-9]{64}")

    internal data class Candidate(
        val review: ReplayShieldCountRejection,
        val rejectedCrops: List<ArchivedRealityArticle>,
        val confirmingCrops: List<ArchivedRealityArticle>,
        val higherCount: Int,
    ) {
        val crops get() = rejectedCrops + confirmingCrops
    }

    private data class Count(val row: ArchivedRealityArticle, val at: Long, val side: String, val count: Int)

    fun candidates(archive: MatchArchive): List<Candidate> {
        if (!archive.mediaIncluded) return emptyList()
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
        val byId = rows.groupBy { it.articleId }
        val breaks = rows.filter(::breaksEvidence).mapNotNull { it.monotonicTimeNanos }
        val counts = rows.mapNotNull(::count).groupBy(Count::side)
        return counts.values.flatMap { side ->
            side.sortedBy(Count::at).windowed(3).mapNotNull { (earlier, lower, later) ->
                if (earlier.count != later.count || lower.count >= later.count ||
                    lower.at - earlier.at !in 1..MAX_COUNT_GAP || later.at - lower.at !in 1..MAX_COUNT_GAP ||
                    breaks.any { it in (earlier.at + 1)..later.at } ||
                    listOf(earlier, lower, later).any { byId[it.row.articleId]?.size != 1 }) return@mapNotNull null
                val rejected = linkedCrops(lower, byId) ?: return@mapNotNull null
                val confirming = linkedCrops(later, byId) ?: return@mapNotNull null
                if (rejected.last().monotonicTimeNanos!! >= later.at) return@mapNotNull null
                val inputs = (rejected + confirming).map { it.payload as ArchivedCropCaptured }
                if (inputs.map { it.sha256 }.distinct().size != inputs.size ||
                    inputs.map { it.sourceWidth to it.sourceHeight }.distinct().size != 1) return@mapNotNull null
                Candidate(ReplayShieldCountRejection(
                    earlier.row.articleId, lower.row.articleId, later.row.articleId,
                    rejected.map { it.articleId }, confirming.map { it.articleId },
                ), rejected, confirming, later.count)
            }
        }.sortedBy { it.rejectedCrops.first().monotonicTimeNanos }.take(MAX_REVIEWS)
    }

    fun recheck(candidates: List<Candidate>, bytesFor: (ArchivedRealityArticle) -> ByteArray?): List<ReplayShieldCountRejection> =
        candidates.take(MAX_REVIEWS).mapNotNull { candidate ->
            val absent = candidate.rejectedCrops.all { read(it, bytesFor) == Strip.NoBadge }
            if (!absent || candidate.confirmingCrops.any { read(it, bytesFor) != Strip.Counted(candidate.higherCount) })
                null else candidate.review
        }

    /** A cached result may exclude only the original, sided count with the same complete crop bracket. */
    fun validatedRejectedIds(archive: MatchArchive, reviews: List<ReplayShieldCountRejection>): Set<String> {
        if (reviews.isEmpty() || reviews.size > MAX_REVIEWS) return emptySet()
        val allowed = candidates(archive).mapTo(hashSetOf()) { it.review }
        return reviews.filter { it in allowed }.mapTo(hashSetOf()) { it.rejectedArticleId }
    }

    private fun count(row: ArchivedRealityArticle): Count? {
        val at = row.monotonicTimeNanos ?: return null
        if (at < 0) return null
        val (side, visible) = when (val payload = row.payload) {
            is ArchivedPlayerShieldCountMeasured -> {
                if (row.sourceId != "PLAYER_SHIELDS_WITNESS" || payload.maximumCount != 2) return null
                "PLAYER" to payload.visibleCount
            }
            is ArchivedOpponentBattleResourceCountMeasured -> {
                if (row.sourceId != "OPPONENT_SHIELDS_WITNESS" || payload.resource != "SHIELDS" ||
                    payload.maximumCount != 2) return null
                "OPPONENT" to payload.visibleCount
            }
            else -> return null
        }
        return visible.takeIf { it in 0..2 }?.let { Count(row, at, side, it) }
    }

    private fun linkedCrops(count: Count, byId: Map<String, List<ArchivedRealityArticle>>): List<ArchivedRealityArticle>? {
        val ids = (count.row.predecessorIds + count.row.evidenceReferences.orEmpty()).distinct()
        if (ids.size != 2) return null
        val rows = ids.map { id -> byId[id]?.singleOrNull() ?: return null }.sortedBy { it.monotonicTimeNanos }
        val firstAt = rows.first().monotonicTimeNanos ?: return null
        val lastAt = rows.last().monotonicTimeNanos ?: return null
        if (firstAt != count.at || lastAt - firstAt !in 1..MAX_CONFIRMING_CROP_GAP ||
            rows.any { !nativeCrop(it, count.side) }) return null
        return rows
    }

    private fun nativeCrop(row: ArchivedRealityArticle, side: String): Boolean {
        val crop = row.payload as? ArchivedCropCaptured ?: return false
        val cropName = if (side == "PLAYER") "PlayerShieldsCrop" else "OpponentShieldsCrop"
        val width = crop.cropRight - crop.cropLeft
        val height = crop.cropBottom - crop.cropTop
        return row.sourceId == "${side}_SHIELDS_CAPTURE" && crop.cropName == cropName &&
            crop.overlayBounds == null && crop.statusBarRows == 0 && crop.mediaType == "image/png" &&
            crop.sourceWidth in 320..2000 && crop.sourceHeight in 480..4000 &&
            crop.cropLeft in 0 until crop.cropRight && crop.cropRight <= crop.sourceWidth &&
            crop.cropTop in 0 until crop.cropBottom && crop.cropBottom <= crop.sourceHeight &&
            width in 16..320 && height in 16..160 && crop.byteCount in 1..64_000 &&
            hash.matches(crop.sha256) && crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png"
    }

    private fun breaksEvidence(row: ArchivedRealityArticle): Boolean = when (row.payload) {
        is ArchivedMatchStarted, is ArchivedMatchEnded,
        is ArchivedObservationRestartedByUser, is ArchivedObservationSessionStoppedByUser,
        is ArchivedScreenIgnoredByUser -> true
        else -> isReplayConnectionInterruption(row)
    }

    private fun read(row: ArchivedRealityArticle, bytesFor: (ArchivedRealityArticle) -> ByteArray?): Strip? {
        val crop = row.payload as ArchivedCropCaptured
        val bytes = bytesFor(row) ?: return null
        if (bytes.size.toLong() != crop.byteCount || ReplayRetainedAudioRecovery.sha(bytes) != crop.sha256) return null
        val bitmap = ArchivedImpactFrameRecognizer.decode(bytes, crop.cropRight - crop.cropLeft,
            crop.cropBottom - crop.cropTop) ?: return null
        return try {
            classify(bitmap.width, bitmap.height, crop.nativeTeamBadgePresent, bitmap::getPixel)
        } finally {
            bitmap.recycle()
        }
    }

    internal sealed interface Strip {
        data object NoBadge : Strip
        data class Counted(val count: Int) : Strip
    }

    /** A shield color can also occur in sky or effects. Check the pale plate behind both slots first. */
    internal fun classify(width: Int, height: Int, nativeBadge: Boolean?, pixelAt: (Int, Int) -> Int): Strip? {
        if (width < 16 || height < 16) return null
        val pale = IntArray(2)
        val colored = IntArray(2)
        val area = intArrayOf((width + 1) / 2 * height, width / 2 * height)
        for (y in 0 until height) for (x in 0 until width) {
            val pixel = pixelAt(x, y)
            if (pixel ushr 24 != 255) continue
            val r = pixel ushr 16 and 255
            val g = pixel ushr 8 and 255
            val b = pixel and 255
            val high = maxOf(r, g, b)
            val low = minOf(r, g, b)
            val half = x * 2 / width
            if (r >= 190 && g >= 205 && b >= 205 && high - low <= 30) pale[half]++
            if (high in 100..250 && high - low >= 30) colored[half]++
        }
        if (nativeBadge != true && pale.indices.all { pale[it] * 32 < area[it] && colored[it] * 4 >= area[it] * 3 })
            return Strip.NoBadge
        if (nativeBadge == false || pale.indices.any { pale[it] * 4 < area[it] }) return null
        return OpponentBattleResourceCounter.shieldCount(width, height, pixelAt)?.let { Strip.Counted(it) }
    }
}
