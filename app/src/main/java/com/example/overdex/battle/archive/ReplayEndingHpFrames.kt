package com.example.overdex.battle.archive

/** Preserve a few timed field frames after a complete low opponent HP bar near a win. */
internal object ReplayEndingHpFrames {
    const val AFTER_SLIVER_NANOS = 2_000_000_000L
    private const val ENDING_WINDOW = 20_000_000_000L
    private const val MAX_FRAME_BYTES = 4_000_000L
    private const val MAX_TOTAL_BYTES = 8_000_000L
    private const val MAX_FRAMES = 6

    fun crop(row: ArchivedRealityArticle): ArchivedCropCaptured? {
        if (row.sourceId != "OPPONENT_HP_EVIDENCE_CAPTURE") return null
        return (row.payload as? ArchivedCropCaptured)?.takeIf {
            it.cropName == "OpponentHpEvidenceCrop" && it.mediaType == "image/png" &&
                it.artifactPath == "artifacts/frames/sha256/${it.sha256}.png" &&
                it.byteCount in 1..MAX_FRAME_BYTES && it.sourceWidth > 0 && it.sourceHeight > 0 &&
                it.sourceWidth.toLong() * it.sourceHeight <= 5_000_000 &&
                it.cropLeft in 0 until it.cropRight && it.cropRight <= it.sourceWidth &&
                it.cropTop in 0 until it.cropBottom && it.cropBottom <= it.sourceHeight
        }
    }

    data class Candidate(val frame: ArchivedRealityArticle, val prior: ArchivedRealityArticle)

    fun select(articles: List<ArchivedRealityArticle>): List<Candidate> {
        val result = articles.filter { it.payload is ArchivedMatchEnded }.minByOrNull {
            it.monotonicTimeNanos ?: Long.MAX_VALUE
        } ?: return emptyList()
        val end = result.monotonicTimeNanos ?: return emptyList()
        if ((result.payload as ArchivedMatchEnded).result != "WIN") return emptyList()
        val rows = articles.filter { it.matchId == result.matchId && it.monotonicTimeNanos != null }
        val start = rows.filter { it.payload is ArchivedMatchStarted }.minOfOrNull { it.monotonicTimeNanos!! }
            ?: return emptyList()
        val before = maxOf(start, end - ENDING_WINDOW)
        val bars = rows.filter {
            (it.payload as? ArchivedCompleteHpBarObserved)?.side == "OPPONENT" && it.monotonicTimeNanos!! in before..end
        }.groupBy { it.monotonicTimeNanos!! }.toSortedMap()
        val candidates = rows.mapNotNull { frame ->
            val at = frame.monotonicTimeNanos!!
            if (at !in before..end) return@mapNotNull null
            val crop = crop(frame) ?: return@mapNotNull null
            val nearest = bars.headMap(at).lastKeyOrNull() ?: return@mapNotNull null
            if (at - nearest !in 1..AFTER_SLIVER_NANOS) return@mapNotNull null
            val peers = bars.getValue(nearest)
            val prior = peers.minBy { it.articleId }
            val bar = prior.payload as ArchivedCompleteHpBarObserved
            if (peers.any { it.payload != bar || it.confidence?.let { c -> c in .8f..1f } != true } ||
                prior.sourceId != "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS" ||
                bar.status != "LIVE_COLOR" || bar.liveColumns !in 1..(bar.interiorColumns / 8) ||
                bar.sourceWidth != crop.sourceWidth || bar.sourceHeight != crop.sourceHeight ||
                bar.barLeft < crop.sourceWidth / 2 || bar.barRight >= crop.sourceWidth ||
                bar.barTop < 0 || bar.barBottom >= crop.sourceHeight ||
                bar.barBottom <= bar.barTop || bar.barRight - bar.barLeft < 6 * (bar.barBottom - bar.barTop) ||
                bar.interiorColumns !in 40..(bar.barRight - bar.barLeft)) return@mapNotNull null
            Candidate(frame, prior)
        }.sortedWith(compareBy({ it.frame.monotonicTimeNanos }, { it.frame.articleId }))
        var bytes = 0L
        val counted = hashSetOf<String>()
        return candidates.asReversed().take(MAX_FRAMES).takeWhile { candidate ->
            val crop = crop(candidate.frame)!!
            if (counted.add(crop.artifactPath)) bytes += crop.byteCount
            bytes <= MAX_TOTAL_BYTES
        }.asReversed()
    }

    private fun <K, V> java.util.SortedMap<K, V>.lastKeyOrNull() = if (isEmpty()) null else lastKey()
}
