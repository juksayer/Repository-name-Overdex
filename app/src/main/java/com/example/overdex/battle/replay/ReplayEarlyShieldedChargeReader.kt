package com.example.overdex.battle.replay

import android.graphics.Bitmap
import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import com.example.overdex.model.observation.OcrBox
import kotlinx.serialization.Serializable

/** A second native image independently shows both the named banner and a Protect Shield. */
@Serializable
data class ReplayEarlyShieldedCharge(val releaseArticleId: String, val shieldCropArticleId: String)

internal object ReplayEarlyShieldedChargeReader {
    data class Verified(
        val release: ArchivedRealityArticle,
        val exact: ReplayUncataloguedChargeBanner.Reading,
        val shieldCrop: ArchivedRealityArticle,
    )

    data class Candidate(
        val release: ArchivedRealityArticle,
        val exact: ReplayUncataloguedChargeBanner.Reading,
        val referenceCrop: ArchivedRealityArticle,
        val crops: List<ArchivedRealityArticle>,
        val line: OcrBox,
        val move: OcrBox,
    )

    fun candidates(archive: MatchArchive): List<Candidate> = eligible(archive).take(MAX_RELEASES).toList()

    fun isSameReleaseSpend(row: ArchivedRealityArticle, release: ArchivedRealityArticle,
        exact: ReplayUncataloguedChargeBanner.Reading): Boolean {
        val spend = row.payload as? ArchivedChargedMoveEnergySpent ?: return false
        return row.sourceId == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" && row.matchId == release.matchId &&
            row.monotonicTimeNanos == exact.at && spend.moveName.equals(exact.move, true) &&
            TeamRosterSpeciesAttributor.speciesKey(spend.speciesName) == TeamRosterSpeciesAttributor.speciesKey(exact.performer) &&
            ReplayUncataloguedChargeBanner.linked(row).any { it == exact.articleId || it == release.articleId }
    }

    /** Recheck side-neutral provenance when a cached result is used by another model. */
    fun validate(archive: MatchArchive, reviews: List<ReplayEarlyShieldedCharge>): Map<String, Verified> {
        if (reviews.isEmpty() || reviews.size > MAX_RELEASES) return emptyMap()
        val byRelease = reviews.groupBy { it.releaseArticleId }
        return eligible(archive).mapNotNull { candidate ->
            val reading = byRelease[candidate.release.articleId]?.distinct()?.singleOrNull() ?: return@mapNotNull null
            val crop = candidate.crops.singleOrNull { it.articleId == reading.shieldCropArticleId } ?: return@mapNotNull null
            candidate.release.articleId to Verified(candidate.release, candidate.exact, crop)
        }.toMap()
    }

    fun recheck(candidates: List<Candidate>, bytesFor: (ArchivedRealityArticle) -> ByteArray?): List<ReplayEarlyShieldedCharge> =
        candidates.mapNotNull { candidate ->
            val original = candidate.referenceCrop.payload as ArchivedCropCaptured
            val reference = bytesFor(candidate.referenceCrop)?.let { decode(original, it) } ?: return@mapNotNull null
            try {
                val proof = candidate.crops.firstOrNull { row ->
                    val metadata = row.payload as ArchivedCropCaptured
                    val pixels = bytesFor(row)?.let { decode(metadata, it) } ?: return@firstOrNull false
                    try {
                        val step = metadata.sourceWidth / 336.0
                        ReplayVisibleShield.hasPanel((pixels.width / step).toInt(), (pixels.height / step).toInt()) { x, y ->
                            pixels.getPixel(((x + 0.5) * step).toInt(), ((y + 0.5) * step).toInt())
                        } && overlappingBanner(reference, original, pixels, metadata, candidate.line, candidate.move)
                    } finally { pixels.recycle() }
                } ?: return@mapNotNull null
                ReplayEarlyShieldedCharge(candidate.release.articleId, proof.articleId)
            } finally { reference.recycle() }
        }

    private fun eligible(archive: MatchArchive): Sequence<Candidate> {
        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val byId = rows.groupBy { it.articleId }.mapNotNull { (id, duplicates) ->
            duplicates.distinct().singleOrNull()?.let { id to it }
        }.toMap()
        val evidence = ReplayUncataloguedChargeBanner.Sources(archive.matchId, rows)
        val readings = evidence.readings.associateBy { it.articleId }
        val fields = byId.values.filter { row ->
            val crop = row.payload as? ArchivedCropCaptured ?: return@filter false
            row.sourceId == "OPPONENT_TERMINAL_VISUAL_CAPTURE" && ReplayVisibleShield.eligible(row) &&
                ReplayUncataloguedChargeBanner.validNativeCrop(crop)
        }.sortedWith(compareByDescending<ArchivedRealityArticle> { it.monotonicTimeNanos }.thenBy { it.articleId })
        return evidence.releases.sortedBy { it.monotonicTimeNanos }.asSequence().mapNotNull { release ->
            val banner = ReplayUncataloguedChargeBanner.linked(release).singleOrNull() ?: return@mapNotNull null
            val exact = readings[banner]?.takeIf { it.at == release.monotonicTimeNanos && it.terminated } ?: return@mapNotNull null
            val reference = byId[exact.cropId] ?: return@mapNotNull null
            val refCrop = reference.payload as? ArchivedCropCaptured ?: return@mapNotNull null
            val words = (byId[exact.ocrId]?.payload as? ArchivedRawText)?.ocr?.words.orEmpty().mapNotNull { it.bounds }
            val moveWordCount = exact.move.split(' ').count { it.isNotBlank() }
            if (words.size <= moveWordCount || refCrop.byteCount !in 1..128_000L) return@mapNotNull null
            val line = bounds(words)
            val move = bounds(words.takeLast(moveWordCount))
            val sameSpend = rows.singleOrNull { isSameReleaseSpend(it, release, exact) }
            val early = fields.asSequence().filter { row ->
                val at = requireNotNull(row.monotonicTimeNanos)
                val crop = row.payload as ArchivedCropCaptured
                exact.at - at in 1..MAX_LOOKBACK_NANOS && crop.sha256 != refCrop.sha256 &&
                    sharedBanner(refCrop, crop, line, move) != null && rows.none { other ->
                        other.articleId != release.articleId && other.articleId != sameSpend?.articleId &&
                            other.monotonicTimeNanos in at..exact.at && interrupts(other)
                    } && evidence.readings.none { other ->
                        other.at in at..exact.at && (!other.performer.equals(exact.performer, true) || !other.move.equals(exact.move, true))
                    }
            }.distinctBy { (it.payload as ArchivedCropCaptured).sha256 }.take(MAX_IMAGES_PER_RELEASE).toList()
            if (early.isEmpty()) null else Candidate(release, exact, reference, early, line, move)
        }
    }

    private fun interrupts(row: ArchivedRealityArticle) = when (row.payload) {
        is ArchivedChargeMoveUsedAnnounced, is ArchivedChargedMoveEnergySpent, is ArchivedActivePokemonFaintedWitnessed,
        is ArchivedFastMoveUseObserved, is ArchivedMatchStarted, is ArchivedMatchEnded, is ArchivedObservationRestartedByUser,
        is ArchivedObservationSessionStoppedByUser, is ArchivedScreenIgnoredByUser -> true
        else -> isReplayAttackIncomingCue(row) || isReplayGetReadyCue(row) || isReplayConnectionInterruption(row)
    }

    private data class SharedBanner(val left: Int, val top: Int, val width: Int, val height: Int, val line: OcrBox, val move: OcrBox)

    private fun sharedBanner(reference: ArchivedCropCaptured, early: ArchivedCropCaptured, line: OcrBox, move: OcrBox): SharedBanner? {
        if (reference.sourceWidth != early.sourceWidth || reference.sourceHeight != early.sourceHeight) return null
        val left = maxOf(reference.cropLeft, early.cropLeft)
        val top = maxOf(reference.cropTop, early.cropTop)
        val width = minOf(reference.cropRight, early.cropRight) - left
        val height = minOf(reference.cropBottom, early.cropBottom) - top
        fun shared(box: OcrBox): OcrBox? {
            val x = box.left + reference.cropLeft - left
            val right = box.right + reference.cropLeft - left
            if (x < PIXEL_MARGIN || right > width - PIXEL_MARGIN) return null
            // The terminal crop may start a few rows into the banner. Every
            // character must still have its horizontal extent and most of its height.
            val y = maxOf(box.top + reference.cropTop - top, PIXEL_MARGIN.toFloat())
            val bottom = minOf(box.bottom + reference.cropTop - top, (height - PIXEL_MARGIN).toFloat())
            return OcrBox(x, y, right, bottom).takeIf { bottom - y >= (box.bottom - box.top) * .5f && bottom - y >= 12 }
        }
        return SharedBanner(left, top, width, height, shared(line) ?: return null, shared(move) ?: return null)
    }

    private fun overlappingBanner(
        reference: Bitmap, referenceCrop: ArchivedCropCaptured, early: Bitmap, earlyCrop: ArchivedCropCaptured,
        line: OcrBox, move: OcrBox,
    ): Boolean {
        val region = sharedBanner(referenceCrop, earlyCrop, line, move) ?: return false
        fun pixels(bitmap: Bitmap, crop: ArchivedCropCaptured) = IntArray(region.width * region.height).also {
            bitmap.getPixels(it, 0, region.width, region.left - crop.cropLeft, region.top - crop.cropTop, region.width, region.height)
        }
        return ReplayChargeBannerGlyphAgreement.matches(region.width, region.height, pixels(reference, referenceCrop),
            pixels(early, earlyCrop), region.line, region.move)
    }

    private fun decode(crop: ArchivedCropCaptured, bytes: ByteArray): Bitmap? =
        ArchivedImpactFrameRecognizer.decode(bytes, crop.cropRight - crop.cropLeft, crop.cropBottom - crop.cropTop)

    private fun bounds(words: List<OcrBox>) = OcrBox(words.minOf { it.left }, words.minOf { it.top },
        words.maxOf { it.right }, words.maxOf { it.bottom })

    private const val MAX_LOOKBACK_NANOS = 2_000_000_000L
    private const val MAX_RELEASES = 4
    private const val MAX_IMAGES_PER_RELEASE = 2
    private const val PIXEL_MARGIN = 3
}
