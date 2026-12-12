package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.model.observation.OcrBox
import kotlinx.serialization.Serializable

/** A reread of retained pixels, indexed to the existing charge occurrence. */
@Serializable
data class ReplayRecoveredChargeBanner(
    val releaseArticleId: String, val cropArticleId: String, val text: String,
    val method: ReplayRecoveredChargeBannerMethod = ReplayRecoveredChargeBannerMethod.OCR,
)

enum class ReplayRecoveredChargeBannerMethod { OCR, GLYPH_AGREEMENT }

internal object ReplayRecoveredChargeBannerReader {
    data class Candidate(
        val release: ArchivedRealityArticle,
        val clipped: ReplayUncataloguedChargeBanner.Reading,
        val exact: ReplayUncataloguedChargeBanner.Reading,
        val crops: List<ArchivedRealityArticle>,
        val referenceCrop: ArchivedRealityArticle,
        val referenceLine: OcrBox,
        val referenceMove: OcrBox,
    ) {
        fun accepts(text: String) = text.equals("${exact.performer} used ${exact.move}!", ignoreCase = true)
    }

    data class Verified(
        val clipped: ReplayUncataloguedChargeBanner.Reading,
        val exact: ReplayUncataloguedChargeBanner.Reading,
        val cropArticleId: String,
        val method: ReplayRecoveredChargeBannerMethod,
    )

    fun candidates(archive: MatchArchive, knownMove: (String, String) -> Boolean = { _, _ -> false }): List<Candidate> =
        eligible(archive).filterNot { knownMove(it.exact.performer, it.exact.move) }.take(MAX_RELEASES).toList()

    /** Recheck provenance when applying a cached or shared reread to an archive. */
    fun validate(archive: MatchArchive, rereads: List<ReplayRecoveredChargeBanner>): Map<String, Verified> {
        if (rereads.isEmpty() || rereads.size > MAX_RELEASES) return emptyMap()
        val byRelease = rereads.groupBy { it.releaseArticleId }
        return eligible(archive).mapNotNull { candidate ->
            val reading = byRelease[candidate.release.articleId]?.distinct()?.singleOrNull() ?: return@mapNotNull null
            if (!candidate.accepts(reading.text)) return@mapNotNull null
            val crop = candidate.crops.singleOrNull { it.articleId == reading.cropArticleId } ?: return@mapNotNull null
            if (reading.method == ReplayRecoveredChargeBannerMethod.GLYPH_AGREEMENT &&
                !sameGeometry(crop.payload as ArchivedCropCaptured, candidate.referenceCrop.payload as ArchivedCropCaptured)) return@mapNotNull null
            candidate.release.articleId to Verified(candidate.clipped, candidate.exact, reading.cropArticleId, reading.method)
        }.toMap()
    }

    private fun eligible(archive: MatchArchive): Sequence<Candidate> {
        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val byId = rows.groupBy { it.articleId }.mapNotNull { (id, duplicates) ->
            duplicates.distinct().singleOrNull()?.let { id to it }
        }.toMap()
        val evidence = ReplayUncataloguedChargeBanner.Sources(archive.matchId, rows)
        val reads = evidence.readings.associateBy { it.articleId }
        val crops = byId.values.filter { row ->
            val crop = row.payload as? ArchivedCropCaptured ?: return@filter false
            row.sourceId in CAPTURE_SOURCES && row.monotonicTimeNanos != null && crop.cropName == "AnnouncementCrop" &&
                crop.byteCount in 1..128_000L && crop.overlayBounds == null &&
                ReplayUncataloguedChargeBanner.validNativeCrop(crop)
        }.sortedWith(compareBy({ it.monotonicTimeNanos }, { it.articleId }))
        val cropsById = crops.associateBy { it.articleId }
        return evidence.releases.sortedBy { it.monotonicTimeNanos }.asSequence().mapNotNull { release ->
            val linked = ReplayUncataloguedChargeBanner.linked(release).singleOrNull()
            val clipped = reads[linked] ?: return@mapNotNull null
            if (clipped.at != release.monotonicTimeNanos || clipped.terminated || clipped.move.length < 3) return@mapNotNull null
            val later = evidence.readings.filter { it.at - clipped.at in 1..MAX_REPEAT_NANOS }
            val exact = later.firstOrNull { read ->
                read.terminated && read.performer.equals(clipped.performer, true) &&
                    read.move.dropLast(1).equals(clipped.move, true) && read.move.last().isLetter() && read.cropHash != clipped.cropHash
            } ?: return@mapNotNull null
            if (later.any { read -> read.at <= exact.at &&
                    (!read.performer.equals(exact.performer, true) ||
                        !read.move.equals(exact.move, true) && !read.move.equals(clipped.move, true))
                } || rows.any { row -> row.monotonicTimeNanos in (clipped.at + 1)..exact.at && separatesCharge(row) }) return@mapNotNull null
            val preceding = crops.asSequence().filter { row ->
                row.monotonicTimeNanos in clipped.at..<exact.at &&
                    (row.payload as ArchivedCropCaptured).sha256 != exact.cropHash
            }.distinctBy { (it.payload as ArchivedCropCaptured).sha256 }.take(MAX_CROPS_PER_RELEASE).toList()
            if (preceding.none { it.articleId == clipped.cropId }) return@mapNotNull null
            val referenceCrop = cropsById[exact.cropId] ?: return@mapNotNull null
            val words = (byId[exact.ocrId]?.payload as? ArchivedRawText)?.ocr?.words.orEmpty().mapNotNull { it.bounds }
            val moveWordCount = exact.move.split(' ').count { it.isNotBlank() }
            if (words.size <= moveWordCount) return@mapNotNull null
            Candidate(release, clipped, exact, preceding, referenceCrop, bounds(words), bounds(words.takeLast(moveWordCount)))
        }
    }

    fun sameGeometry(left: ArchivedCropCaptured, right: ArchivedCropCaptured) =
        left.sourceWidth == right.sourceWidth && left.sourceHeight == right.sourceHeight &&
            left.cropLeft == right.cropLeft && left.cropTop == right.cropTop &&
            left.cropRight == right.cropRight && left.cropBottom == right.cropBottom

    private fun bounds(words: List<OcrBox>) = OcrBox(words.minOf { it.left }, words.minOf { it.top },
        words.maxOf { it.right }, words.maxOf { it.bottom })

    private fun separatesCharge(row: ArchivedRealityArticle) = when (row.payload) {
        ArchivedChargeMoveUsedAnnounced, is ArchivedChargedMoveEnergySpent, is ArchivedActivePokemonFaintedWitnessed,
        is ArchivedMatchEnded, is ArchivedObservationRestartedByUser, is ArchivedObservationSessionStoppedByUser,
        is ArchivedScreenIgnoredByUser -> true
        else -> isReplayAttackIncomingCue(row) || isReplayGetReadyCue(row) || isReplayConnectionInterruption(row)
    }

    private const val MAX_REPEAT_NANOS = 1_500_000_000L
    private const val MAX_RELEASES = 4
    private const val MAX_CROPS_PER_RELEASE = 2
    private val CAPTURE_SOURCES = setOf("ANNOUNCEMENT_CROP_CAPTURE", "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE")
}
