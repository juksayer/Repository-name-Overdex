package com.example.overdex.battle.replay

import com.example.overdex.battle.observation.ownedOcrPixels

import android.graphics.Bitmap
import com.example.overdex.battle.archive.*
import com.example.overdex.data.observation.SharedLatinTextRecognizer

/** Both readings belong to one incoming charge. The HP reader's side label on a centered
 * bar is insufficient to establish its owner. BLOCKED above the bar identifies reception. */
internal object ReplayShieldExchange {
    private const val S = 1_000_000_000L
    data class Impact(val row: ArchivedRealityArticle, val bar: ArchivedActiveHpBarMeasured)
    data class Episode(val banners: List<ArchivedRealityArticle>, val impacts: List<Impact>) {
        fun impactFor(banner: ArchivedRealityArticle, blockId: String?) = impacts.firstOrNull {
            it.row.articleId == blockId && it.row.monotonicTimeNanos!! - banner.monotonicTimeNanos!! in 0..3*S
        }
    }

    const val PROMPT = "Use a Protect Shield?"

    /** Some older archives retained the native choice panel only in this battlefield crop. */
    fun promptCrops(articles: List<ArchivedRealityArticle>): List<ArchivedRealityArticle> {
        val blocks = articles.filter { row ->
            row.sourceId == "MATCH_OUTCOME_TEXT_WITNESS" &&
                (row.payload as? ArchivedRawText)?.value?.trim()?.equals("Blocked!", true) == true
        }.mapNotNull { it.monotonicTimeNanos }.distinct()
        return articles.filter { row ->
            val c = row.payload as? ArchivedCropCaptured ?: return@filter false
            val at = row.monotonicTimeNanos ?: return@filter false
            row.sourceId == "OPPONENT_TERMINAL_VISUAL_CAPTURE" && c.cropName == "OpponentTerminalVisualCrop" &&
                c.mediaType == "image/png" && c.byteCount in 1..640_000 && c.overlayBounds == null &&
                c.artifactPath == "artifacts/crops/sha256/${c.sha256}.png" &&
                c.cropLeft >= 0 && c.cropRight <= c.sourceWidth && c.cropRight - c.cropLeft in 40..1440 &&
                c.cropTop >= 0 && c.cropBottom <= c.sourceHeight && c.cropBottom - c.cropTop in 40..1800 &&
                blocks.any { it - at in 1..10 * S }
        }.sortedBy { it.monotonicTimeNanos }.take(12)
    }

    suspend fun readPrompt(crop: ArchivedCropCaptured, bytes: ByteArray): Boolean {
        val top = maxOf(crop.cropTop, crop.sourceHeight * 2 / 3)
        val bottom = minOf(crop.cropBottom, crop.sourceHeight * 5 / 6)
        if (bottom <= top) return false
        val source = ArchivedImpactFrameRecognizer.decode(bytes, crop.cropRight - crop.cropLeft,
            crop.cropBottom - crop.cropTop) ?: return false
        try {
            val strip = Bitmap.createBitmap(source, 0, top - crop.cropTop, source.width, bottom - top)
            try {
                val words = SharedLatinTextRecognizer.readText(strip).lowercase().replace(Regex("\\s+"), " ")
                return "use a protect shield" in words
            } finally { if (strip !== source) strip.recycle() }
        } finally { source.recycle() }
    }

    fun episodes(articles: List<ArchivedRealityArticle>): List<Episode> {
        val rows = articles.filter { it.monotonicTimeNanos != null }.sortedBy { it.monotonicTimeNanos }
        val incoming = rows.filter(::isReplayAttackIncomingCue).map { it.monotonicTimeNanos!! }.distinct()
        val bars = rows.filter { it.sourceId == "CHARGED_IMPACT_PLAYER_HP_BAR_FRAME_WITNESS" }
            .groupBy { it.monotonicTimeNanos }
        return incoming.take(24).mapNotNull { cue ->
            val phase = rows.asSequence().filter { it.monotonicTimeNanos!! in (cue+1)..(cue+12*S) }.takeWhile {
                !isReplayPlayerChargeCue(it) && !isReplayConnectionInterruption(it) &&
                    it.payload !is ArchivedActivePokemonFaintedWitnessed && it.payload !is ArchivedMatchEnded &&
                    it.payload !is ArchivedObservationRestartedByUser &&
                    it.payload !is ArchivedFastMoveUseObserved
            }.filter { row ->
                val p = row.payload as? ArchivedCropCaptured ?: return@filter false
                p.mediaType == "image/png" && p.byteCount in 1..256_000 &&
                    p.artifactPath == "artifacts/crops/sha256/${p.sha256}.png"
            }.toList()
            val banners = phase.filter { it.sourceId == "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE" &&
                (it.payload as ArchivedCropCaptured).cropName == "AnnouncementCrop" }.take(20)
            if (banners.isEmpty()) return@mapNotNull null
            val impacts = phase.mapNotNull impact@{ row ->
                val c = row.payload as ArchivedCropCaptured
                if (row.sourceId != "CHARGED_IMPACT_HP_CAPTURE" || c.cropName != "ChargedImpactHpCrop") return@impact null
                val bar = bars[row.monotonicTimeNanos].orEmpty().mapNotNull { it.payload as? ArchivedActiveHpBarMeasured }.distinct().singleOrNull()
                    ?: return@impact null
                val h = bar.barBottom - bar.barTop
                if (h <= 0 || bar.sourceWidth != c.sourceWidth || bar.sourceHeight != c.sourceHeight ||
                    bar.barLeft < c.cropLeft || bar.barRight > c.cropRight || bar.barRight <= bar.barLeft ||
                    bar.barTop - 2*h < c.cropTop || bar.barBottom > c.cropBottom) return@impact null
                Impact(row, bar)
            }.take(16)
            if (impacts.isEmpty()) null else Episode(banners, impacts)
        }.distinctBy { it.banners.first().articleId }.take(8)
    }

    suspend fun read(episodes: List<Episode>, images: Map<String, ByteArray>,
        onDecodedCrop: (String) -> Unit = {}): List<ReplayEndingAnnouncement> {
        val results = mutableListOf<ReplayEndingAnnouncement>()
        for (phase in episodes) {
            var banner: ArchivedRealityArticle? = null
            var text: String? = null
            for (row in phase.banners) {
                val crop = row.payload as ArchivedCropCaptured
                val bytes = images[crop.artifactPath] ?: continue
                val source = ArchivedImpactFrameRecognizer.decode(bytes, crop.cropRight-crop.cropLeft, crop.cropBottom-crop.cropTop)
                    ?.ownedOcrPixels(crop.statusBarRows, crop.overlayBounds) ?: continue
                val named = try {
                    onDecodedCrop(row.articleId)
                    ReplayEndingAnnouncements.readNamedBanner(source, crop)
                } finally { source.recycle() }
                if (named != null) { banner = row; text = named; break }
            }
            if (banner == null || text == null) continue
            val block = phase.impacts.firstOrNull { impact ->
                if (phase.impactFor(banner, impact.row.articleId) == null) return@firstOrNull false
                val crop = impact.row.payload as ArchivedCropCaptured
                val bytes = images[crop.artifactPath] ?: return@firstOrNull false
                val source = ArchivedImpactFrameRecognizer.decode(bytes, crop.cropRight-crop.cropLeft, crop.cropBottom-crop.cropTop)
                    ?.ownedOcrPixels(crop.statusBarRows, crop.overlayBounds)
                    ?: return@firstOrNull false
                try {
                    onDecodedCrop(impact.row.articleId)
                    val bar = impact.bar
                    val h = bar.barBottom-bar.barTop
                    val strip = Bitmap.createBitmap(source, bar.barLeft-crop.cropLeft, bar.barTop-2*h-crop.cropTop,
                        bar.barRight-bar.barLeft, 2*h)
                    try {
                        val scaled = Bitmap.createScaledBitmap(strip, strip.width*2, strip.height*2, true)
                        try { SharedLatinTextRecognizer.readText(scaled).trim().trimEnd('!', '.').equals("BLOCKED", true) }
                        finally { if (scaled !== strip) scaled.recycle() }
                    } finally { if (strip !== source) strip.recycle() }
                } finally { source.recycle() }
            }
            results += ReplayEndingAnnouncement(banner.articleId, text, block?.row?.articleId)
        }
        return results.distinctBy { it.cropArticleId }
    }
}
