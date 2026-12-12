package com.example.overdex.battle.replay

import android.graphics.Bitmap
import com.example.overdex.battle.archive.*
import com.example.overdex.battle.observation.ownedOcrPixels
import com.example.overdex.data.observation.SharedLatinTextRecognizer
import com.example.overdex.model.observation.OcrBox
import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
data class ReplayShieldImpactReading(
    val cropId: String,
    val visiblePanel: Boolean,
    val localizedBlockProofId: String? = null,
)

internal object ReplayVisibleShield {
    private const val S = 1_000_000_000L
    private const val CLOCK_SKEW = 250_000_000L
    val impactRange = -CLOCK_SKEW..(3_400_000_000L)

    fun eligible(row: ArchivedRealityArticle): Boolean {
        val c = row.payload as? ArchivedCropCaptured ?: return false
        val properSource = (row.sourceId == "CHARGED_IMPACT_HP_CAPTURE" && c.cropName == "ChargedImpactHpCrop") ||
            (row.sourceId == "OPPONENT_TERMINAL_VISUAL_CAPTURE" && c.cropName == "OpponentTerminalVisualCrop")
        return properSource && row.monotonicTimeNanos != null && validCrop(c)
    }

    private fun validCrop(c: ArchivedCropCaptured): Boolean =
        c.overlayBounds == null && c.sourceWidth in 320..2000 && c.sourceHeight in 480..4000 &&
            c.cropLeft in 0 until c.cropRight && c.cropRight <= c.sourceWidth &&
            c.cropTop in 0 until c.cropBottom && c.cropBottom <= c.sourceHeight &&
            c.byteCount in 1..640_000 && c.mediaType == "image/png" &&
            c.artifactPath == "artifacts/crops/sha256/${c.sha256}.png"

    data class OutcomeShieldEvidence(
        val block: ArchivedRealityArticle,
        val charge: ArchivedRealityArticle,
        val banner: ArchivedRealityArticle,
        val announcementCrop: ArchivedRealityArticle,
    )

    /** Admit another retained image to the panel classifier. The OCR word alone cannot show a shield. */
    fun outcomeShieldEvidence(rows: List<ArchivedRealityArticle>): Map<String, OutcomeShieldEvidence> {
        val timed = rows.filter { it.monotonicTimeNanos?.let { at -> at >= 0 } == true }
        return timed.groupBy { it.matchId }.values.flatMap { local ->
            val byId = local.groupBy { it.articleId }
            val releases = local.filter { it.payload is ArchivedChargeMoveUsedAnnounced }
            local.mapNotNull { crop ->
                val image = crop.payload as? ArchivedCropCaptured ?: return@mapNotNull null
                if (crop.sourceId != "MATCH_OUTCOME_PROBE_CAPTURE" || image.cropName != "MatchOutcomeCrop" ||
                    !validCrop(image) || !HASH.matches(image.sha256) || byId[crop.articleId]?.size != 1) return@mapNotNull null
                val at = requireNotNull(crop.monotonicTimeNanos)
                val block = local.singleOrNull { row ->
                    row.monotonicTimeNanos == at && row.sourceId == "MATCH_OUTCOME_TEXT_WITNESS" &&
                        row.linkedIds() == listOf(crop.articleId) && showsExactRawBlock(row, image)
                } ?: return@mapNotNull null
                val charge = releases.singleOrNull { at - it.monotonicTimeNanos!! in 0..impactRange.last }
                    ?.takeIf { it.sourceId == "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS" } ?: return@mapNotNull null
                val releasedAt = requireNotNull(charge.monotonicTimeNanos)
                val banner = charge.linkedIds().mapNotNull { id -> byId[id]?.singleOrNull() }.singleOrNull { row ->
                    row.monotonicTimeNanos == releasedAt && row.sourceId == "ANNOUNCEMENT_WITNESS" &&
                        (row.payload as? ArchivedRawText)?.value?.trim()?.let(NAMED_RELEASE::matches) == true
                } ?: return@mapNotNull null
                val announcementCrop = banner.linkedIds().mapNotNull { id -> byId[id]?.singleOrNull() }.singleOrNull { row ->
                    val retained = row.payload as? ArchivedCropCaptured
                    row.monotonicTimeNanos == releasedAt && row.sourceId in NAMED_RELEASE_CROP_SOURCES &&
                        retained?.cropName == "AnnouncementCrop" && validCrop(retained) && HASH.matches(retained.sha256) &&
                        retained.sourceWidth == image.sourceWidth && retained.sourceHeight == image.sourceHeight
                } ?: return@mapNotNull null
                if (local.any { row -> row.monotonicTimeNanos!! > releasedAt && row.monotonicTimeNanos <= at &&
                        interruptsOutcomeShield(row) }) return@mapNotNull null
                crop.articleId to OutcomeShieldEvidence(block, charge, banner, announcementCrop)
            }.sortedBy { it.second.block.monotonicTimeNanos }
                .groupBy { it.second.charge.articleId }.values
                .flatMap { it.take(MAX_OUTCOME_IMAGES_PER_RELEASE) }
                .take(MAX_OUTCOME_IMAGES_PER_MATCH)
        }.groupBy({ it.first }, { it.second }).mapNotNull { (id, support) ->
            support.singleOrNull()?.let { id to it }
        }.toMap()
    }

    private fun ArchivedRealityArticle.linkedIds() = (predecessorIds + evidenceReferences.orEmpty()).distinct()

    private fun showsExactRawBlock(row: ArchivedRealityArticle, image: ArchivedCropCaptured): Boolean {
        val text = row.payload as? ArchivedRawText ?: return false
        val ocr = text.ocr ?: return false
        val word = ocr.words.singleOrNull() ?: return false
        val bounds = word.bounds ?: return false
        return text.value == "BLOCKED!" && ocr.treatment == "RAW" && ocr.rawText == text.value &&
            ocr.acceptedText == text.value && word.text == text.value && word.decision == "RETAINED" &&
            bounds.left >= 0f && bounds.top >= 0f && bounds.right > bounds.left && bounds.bottom > bounds.top &&
            bounds.right <= image.cropRight - image.cropLeft && bounds.bottom <= image.cropBottom - image.cropTop
    }

    private fun interruptsOutcomeShield(row: ArchivedRealityArticle): Boolean =
        isReplayAttackIncomingCue(row) || isReplayPlayerChargeCue(row) || isReplayConnectionInterruption(row) ||
            when (row.payload) {
                is ArchivedActivePokemonFaintedWitnessed, is ArchivedMatchStarted, is ArchivedMatchEnded,
                is ArchivedObservationRestartedByUser, is ArchivedObservationSessionStoppedByUser,
                is ArchivedScreenIgnoredByUser -> true
                else -> false
            }

    private const val MAX_OUTCOME_IMAGES_PER_RELEASE = 3
    private const val MAX_OUTCOME_IMAGES_PER_MATCH = 32
    private val NAMED_RELEASE_CROP_SOURCES = setOf("ANNOUNCEMENT_CROP_CAPTURE", "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE")
    private val HASH = Regex("[a-f0-9]{64}")
    private val NAMED_RELEASE = Regex("^.+?\\s+used\\s+[^.!]+!$", RegexOption.IGNORE_CASE)

    data class Candidate(
        val row: ArchivedRealityArticle,
        val bar: ArchivedActiveHpBarMeasured?,
        val blockReferenceIds: List<String> = emptyList(),
        val blockWord: OcrBox? = null,
    )

    fun candidates(rows: List<ArchivedRealityArticle>): List<Candidate> {
        val charges = rows.filter { it.payload is ArchivedChargedMoveEnergySpent && it.monotonicTimeNanos != null }
            .distinctBy { it.monotonicTimeNanos to (it.payload as ArchivedChargedMoveEnergySpent).side }
            .sortedBy { it.monotonicTimeNanos }
        val crops = rows.filter(::eligible).sortedBy { it.monotonicTimeNanos }
        val counts = ReplayEventMarkers.shields(rows).filter { it.label == "Shield used" }
        val byId = rows.associateBy { it.articleId }
        val outcomeCrops = outcomeShieldEvidence(rows)
        val blocksByRelease = outcomeCrops.entries.groupBy { it.value.charge.matchId to it.value.charge.monotonicTimeNanos }
        val bars = rows.mapNotNull { row ->
            if (row.sourceId !in setOf("CHARGED_IMPACT_PLAYER_HP_BAR_FRAME_WITNESS",
                    "CHARGED_IMPACT_OPPONENT_HP_BAR_FRAME_WITNESS")) return@mapNotNull null
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            val bar = row.payload as? ArchivedActiveHpBarMeasured ?: return@mapNotNull null
            at to bar
        }
        val ordinary = charges.take(32).flatMap { charge ->
            val at = charge.monotonicTimeNanos!!
            val side = (charge.payload as ArchivedChargedMoveEnergySpent).side
            val lateCount = counts.any { marker ->
                marker.side != side && marker.atNanos - at in 3*S..30*S &&
                    (byId[marker.sourceArticleIds.first()]?.monotonicTimeNanos ?: Long.MAX_VALUE) < at &&
                    charges.count { it.monotonicTimeNanos!! in
                        (byId[marker.sourceArticleIds.first()]!!.monotonicTimeNanos!! + 1)..marker.atNanos &&
                        (it.payload as ArchivedChargedMoveEnergySpent).side != marker.side } == 1
            }
            crops.filter { it.monotonicTimeNanos!! - at in impactRange }
                .take(14).map { crop ->
                    val stamp = crop.monotonicTimeNanos!!
                    val bar = if (lateCount && stamp - at in 500_000_000L..impactRange.last) {
                        bars.filter { abs(it.first - stamp) <= 160_000_000L }
                            .minByOrNull { abs(it.first - stamp) }?.second
                    } else null
                    val proofIds = blocksByRelease[charge.matchId to at].orEmpty().mapNotNull { (id, proof) ->
                        id.takeIf { crop.matchId == charge.matchId && stamp >= at &&
                            proof.block.monotonicTimeNanos!! - stamp in 1L..MAX_BLOCK_LOOKBACK_NANOS }
                    }
                    Candidate(crop, bar, blockReferenceIds = proofIds)
                }
        }.distinctBy { it.row.articleId }
        // The outcome witness selects the image. Without the panel pixels it supplies neither a
        // second OCR pass nor an inferred shield.
        return ordinary + rows.filter { outcomeCrops[it.articleId]?.block?.matchId == it.matchId }
            .sortedBy { it.monotonicTimeNanos }.map { row ->
                val proof = outcomeCrops.getValue(row.articleId)
                Candidate(row, null, blockWord = (proof.block.payload as ArchivedRawText).ocr
                    ?.words?.singleOrNull()?.bounds)
            }
    }

    /** Bright pink fill alone matches some move effects. Require the shield's
     * dark perforations in many separate patches, surrounded by bright fill. */
    fun hasPanel(width: Int, height: Int, argb: (Int, Int) -> Int): Boolean {
        if (width < 32 || height < 32) return false
        val pixels = IntArray(width * height) { argb(it % width, it / width) }
        fun r(c: Int) = c shr 16 and 255
        fun g(c: Int) = c shr 8 and 255
        fun b(c: Int) = c and 255
        val fill = BooleanArray(pixels.size) { i ->
            val c = pixels[i]
            r(c) >= 186 && g(c) in 85..190 && r(c) - g(c) >= 55 && b(c) - g(c) >= 65 && b(c) >= 220
        }
        val filled = fill.count { it }
        if (filled * 1000 < pixels.size * 45) return false
        val patches = hashSetOf<Int>()
        val tilesWide = (width + 11) / 12
        var dots = 0
        for (y in 3 until height - 3) for (x in 3 until width - 3) {
            val i = y * width + x
            val c = pixels[i]
            if (b(c) < 140 || r(c) - g(c) < 35 || b(c) - g(c) < 40) continue
            fun surround(j: Int) = fill[j] && g(pixels[j]) - g(c) >= 9 &&
                r(pixels[j]) - r(c) >= 5 && b(pixels[j]) >= b(c) - 3
            if (surround(i - 3) && surround(i + 3) && surround(i - 3 * width) && surround(i + 3 * width)) {
                dots++
                patches.add(y / 12 * tilesWide + x / 12)
            }
        }
        return patches.size >= 8 && dots * 1000 >= filled * 9
    }

    suspend fun inspect(
        candidate: Candidate,
        bytes: ByteArray,
        readText: Boolean,
        templates: Map<String, ReplayBlockGlyphTemplate> = emptyMap(),
        onBlockTemplate: (ReplayBlockGlyphTemplate) -> Unit = {},
    ): ReplayShieldImpactReading? {
        val row = candidate.row
        val c = row.payload as ArchivedCropCaptured
        val w = c.cropRight - c.cropLeft
        val h = c.cropBottom - c.cropTop
        val bitmap = ArchivedImpactFrameRecognizer.decode(bytes, w, h)
            ?.ownedOcrPixels(c.statusBarRows, c.overlayBounds) ?: return null
        try {
            candidate.blockWord?.let { word ->
                ReplayBlockGlyphTemplate.from(c, word, bitmap::getPixel)?.let(onBlockTemplate)
            }
            // Normalize to the capture width used by the retained fixtures.
            val step = c.sourceWidth / 336.0
            if (hasPanel((w / step).toInt(), (h / step).toInt()) { x, y ->
                    bitmap.getPixel(((x + 0.5) * step).toInt(), ((y + 0.5) * step).toInt())
                }) {
                val blockProof = candidate.blockReferenceIds.firstOrNull { templates[it]?.matches(c, bitmap::getPixel) == true }
                return ReplayShieldImpactReading(row.articleId, true, blockProof)
            }
            val bar = candidate.bar ?: return null
            if (!readText || bar.sourceWidth != c.sourceWidth || bar.sourceHeight != c.sourceHeight) return null
            val bh = bar.barBottom - bar.barTop
            val top = bar.barTop - bh * 2 - c.cropTop
            val left = (bar.barLeft - c.cropLeft).coerceAtLeast(0)
            val right = (bar.barRight - c.cropLeft).coerceAtMost(w)
            if (bh !in 5..60 || top < 0 || top + 2*bh > h || right - left !in 45..450) return null
            val strip = Bitmap.createBitmap(bitmap, left, top, right - left, 2*bh)
            try {
                val scaled = Bitmap.createScaledBitmap(strip, strip.width * 2, strip.height * 2, true)
                try {
                    if (SharedLatinTextRecognizer.readText(scaled).trim().trimEnd('!', '.').equals("BLOCKED", true))
                        return ReplayShieldImpactReading(row.articleId, false)
                } finally { if (scaled !== strip) scaled.recycle() }
            } finally { if (strip !== bitmap) strip.recycle() }
            return null
        } finally { bitmap.recycle() }
    }

    private const val MAX_BLOCK_LOOKBACK_NANOS = 1_100_000_000L
}
