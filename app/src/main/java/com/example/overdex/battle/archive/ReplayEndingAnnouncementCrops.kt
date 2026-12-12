package com.example.overdex.battle.archive

import com.example.overdex.battle.inference.FastMoveUseEvidence

/**
 * Keep the original strips needed to review a long gap near the end of a saved
 * match. The payload and clock remain those of the capture, even if live OCR
 * never read the strip. Preview images and ordinary telemetry have their own
 * retention policies.
 */
internal object ReplayEndingAnnouncementCrops {
    private const val SECOND = 1_000_000_000L
    private const val MIN_GAP = 12 * SECOND
    private const val ENDING_WINDOW = 52 * SECOND
    private const val MAX_ARTIFACT_BYTES = 128_000L
    private const val MAX_TOTAL_BYTES = 2_500_000L
    private const val MAX_CROPS = 88

    private val surrender = Regex("""\bsurrender\s+and\s+exit\b""", RegexOption.IGNORE_CASE)
    private const val EXIT_WINDOW = 10 * SECOND

    fun recentPlayerSurrender(rows: List<ArchivedRealityArticle>, result: ArchivedRealityArticle): ArchivedRealityArticle? {
        if ((result.payload as? ArchivedMatchEnded)?.result != "LOSS") return null
        val end = result.monotonicTimeNanos ?: return null
        return rows.asSequence().filter { row ->
            row.matchId == result.matchId && row.sourceId == "MATCH_OUTCOME_TEXT_WITNESS" &&
                row.monotonicTimeNanos?.let { end - it in 1..EXIT_WINDOW } == true &&
                (row.payload as? ArchivedRawText)?.value?.let(surrender::containsMatchIn) == true
        }.maxWithOrNull(compareBy({ it.monotonicTimeNanos }, { it.articleId }))
    }

    fun select(articles: List<ArchivedRealityArticle>): List<ArchivedRealityArticle> {
        val end = articles.filter { it.payload is ArchivedMatchEnded }.minByOrNull {
            it.monotonicTimeNanos ?: Long.MAX_VALUE
        } ?: return emptyList()
        val endAt = end.monotonicTimeNanos ?: return emptyList()
        val rows = articles.filter { it.matchId == end.matchId }
        val start = rows.firstNotNullOfOrNull {
            it.monotonicTimeNanos.takeIf { _ -> it.payload is ArchivedMatchStarted }
        } ?: return emptyList()
        val lastAction = rows.mapNotNull { row ->
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            if (at !in start..endAt) return@mapNotNull null
            val established = when (val p = row.payload) {
                is ArchivedChargedMoveEnergySpent, ArchivedChargeMoveUsedAnnounced -> true
                is ArchivedFastMoveUseObserved -> FastMoveUseEvidence.establishesUse(p.evidenceKinds)
                else -> false
            }
            at.takeIf { established }
        }.maxOrNull()
        val from = if (lastAction != null && endAt - lastAction >= MIN_GAP) endAt - ENDING_WINDOW
            else recentPlayerSurrender(rows, end)?.monotonicTimeNanos ?: return emptyList()
        val range = maxOf(start, from)..endAt
        val candidates = rows.filter { row ->
            val crop = row.payload as? ArchivedCropCaptured
            row.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" && row.monotonicTimeNanos?.let { it in range } == true &&
                crop?.cropName == "AnnouncementCrop" && crop.mediaType == "image/png" &&
                crop.byteCount in 1..MAX_ARTIFACT_BYTES &&
                crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png"
        }.sortedWith(compareBy({ it.monotonicTimeNanos }, { it.articleId }))

        var bytes = 0L
        val counted = hashSetOf<String>()
        return candidates.asReversed().take(MAX_CROPS).takeWhile { row ->
            val crop = row.payload as ArchivedCropCaptured
            if (counted.add(crop.artifactPath)) bytes += crop.byteCount
            bytes <= MAX_TOTAL_BYTES
        }.asReversed()
    }
}
