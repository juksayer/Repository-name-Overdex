package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle

/** Proof of the literal words in two native crops, without a reference move or a hit claim. */
internal object ReplayUncataloguedChargeBanner {
    const val BASIS = "ARCHIVED_EXACT_CHARGE_WITHOUT_REFERENCE"

    data class Reading(
        val articleId: String,
        val at: Long,
        val performer: String,
        val move: String,
        val terminated: Boolean,
        val cropId: String,
        val cropHash: String,
        val ocrId: String,
    ) {
        val sourceIds get() = listOf(articleId, cropId, ocrId)
    }

    class Sources(matchId: String, source: List<ArchivedRealityArticle>) {
        val releases: List<ArchivedRealityArticle>
        val readings: List<Reading>

        init {
            // Replay shares these results across passes. Retain only the banner evidence.
            val rows = source.filter { it.matchId == matchId }
                .groupBy { it.articleId }.mapNotNull { (id, copies) -> copies.distinct().singleOrNull()?.let { id to it } }
                .toMap()
            releases = rows.values.filter {
                it.sourceId == "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS" && it.payload == ArchivedChargeMoveUsedAnnounced
            }
            readings = rows.values.mapNotNull { read(it, rows) }.sortedBy { it.at }
        }

        private fun read(row: ArchivedRealityArticle, rows: Map<String, ArchivedRealityArticle>): Reading? {
            if (row.sourceId != "ANNOUNCEMENT_WITNESS") return null
            val at = row.monotonicTimeNanos ?: return null
            val text = (row.payload as? ArchivedRawText)?.value ?: return null
            val sentence = text.trim()
            val banner = NAMED_BANNER.matchEntire(sentence) ?: return null
            val crop = linked(row).mapNotNull(rows::get).singleOrNull { frame ->
                val payload = frame.payload as? ArchivedCropCaptured ?: return@singleOrNull false
                frame.monotonicTimeNanos == at && frame.sourceId in CAPTURE_SOURCES &&
                    payload.cropName == "AnnouncementCrop" && payload.overlayBounds == null && validNativeCrop(payload)
            } ?: return null
            val image = crop.payload as ArchivedCropCaptured
            val ocr = linked(row).mapNotNull(rows::get).singleOrNull { candidate ->
                candidate.sourceId == "ANNOUNCEMENT_WITNESS_OCR" && candidate.monotonicTimeNanos == at &&
                    crop.articleId in linked(candidate) && exactlyRetains(candidate.payload as? ArchivedRawText, sentence, image)
            } ?: return null
            return Reading(row.articleId, at, banner.groupValues[1], banner.groupValues[2],
                sentence.endsWith('!'), crop.articleId, image.sha256, ocr.articleId)
        }
    }

    fun linked(row: ArchivedRealityArticle) = (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct()

    fun validNativeCrop(crop: ArchivedCropCaptured): Boolean =
        HASH.matches(crop.sha256) && crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png" &&
            crop.mediaType == "image/png" && crop.byteCount > 0L &&
            crop.cropLeft in 0 until crop.cropRight && crop.cropRight <= crop.sourceWidth &&
            crop.cropTop in 0 until crop.cropBottom && crop.cropBottom <= crop.sourceHeight

    private fun exactlyRetains(raw: ArchivedRawText?, text: String, crop: ArchivedCropCaptured): Boolean {
        val ocr = raw?.ocr ?: return false
        if (ocr.treatment != "RAW" || raw.value.trim() != text || ocr.acceptedText.trim() != text ||
            ocr.rawText.trim() != text || ocr.words.joinToString(" ") { it.text } != text ||
            ocr.words.map { it.line }.distinct().size != 1) return false
        return ocr.words.all { word ->
            val box = word.bounds ?: return@all false
            word.decision == "RETAINED" && box.left >= 0f && box.top >= 0f &&
                box.right > box.left && box.bottom > box.top &&
                box.right <= crop.cropRight - crop.cropLeft && box.bottom <= crop.cropBottom - crop.cropTop
        }
    }

    private val CAPTURE_SOURCES = setOf("ANNOUNCEMENT_CROP_CAPTURE", "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE")
    private val HASH = Regex("[0-9a-f]{64}")
    private val NAMED_BANNER = Regex("^(.+?) used ([\\p{L}][\\p{L}0-9 '’\\-]{2,47})!?$", RegexOption.IGNORE_CASE)
}
