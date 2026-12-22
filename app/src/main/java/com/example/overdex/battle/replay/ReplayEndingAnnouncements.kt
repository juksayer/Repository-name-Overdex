package com.example.overdex.battle.replay

import com.example.overdex.battle.observation.ownedOcrPixels

import android.graphics.Bitmap
import android.util.Log
import com.example.overdex.battle.archive.openEntries
import com.example.overdex.battle.archive.ArchivedBattleCryLocalized
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRepeatCryDepartureCandidate
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchEndConcession
import com.example.overdex.battle.archive.ReplayEndingAnnouncementCrops
import com.example.overdex.battle.observation.readTransientTextPixels
import com.example.overdex.data.observation.SharedLatinTextRecognizer
import com.google.mlkit.common.MlKitException
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
data class ReplayEndingAnnouncement(val cropArticleId: String, val text: String, val blockedCropId: String? = null)

@Serializable
internal data class ReplayEndingReview(
    val announcements: List<ReplayEndingAnnouncement> = emptyList(),
    val darkCropIds: List<String> = emptyList(),
    val shieldPanels: List<ReplayShieldPanelReading> = emptyList(),
    val shieldImpacts: List<ReplayShieldImpactReading> = emptyList(),
    val recoveredChargeBanners: List<ReplayRecoveredChargeBanner> = emptyList(),
    val shieldCountReviews: List<ReplayShieldCountRejection> = emptyList(),
    val chargeRereadDeferred: Boolean = false,
    val earlyShieldedCharges: List<ReplayEarlyShieldedCharge> = emptyList(),
)

/** Reviews timed original pixels once during preparation. Its readings exist only in Replay. */
internal object ReplayEndingAnnouncements {
    private val sendOut = Regex("""Go,\s*([\p{L}\p{N}][\p{L}\p{M}\p{N} .’'♀♂-]{0,36})!?""", RegexOption.IGNORE_CASE)
    private val used = Regex("""([\p{L}\p{N}][\p{L}\p{M}\p{N} .’'♀♂-]{0,36})\s+used\s+([\p{L}][\p{L}\p{M} ’'-]{1,34})!""", RegexOption.IGNORE_CASE)
    private val fixedMessages = setOf("get ready", "attack incoming")

    /** The capture session can continue into Rocket dialogue without a recorded result. */
    private fun departureBanners(rows: List<ArchivedRealityArticle>): List<ArchivedRealityArticle> {
        val cues = rows.filter { it.payload is ArchivedRepeatCryDepartureCandidate && it.monotonicTimeNanos != null }
            .sortedByDescending { it.monotonicTimeNanos }.take(6)
        return rows.filter { row ->
            val p = row.payload as? ArchivedCropCaptured ?: return@filter false
            val at = row.monotonicTimeNanos ?: return@filter false
            val window = when (row.sourceId) {
                "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE" -> 1_500_000_000L
                "ANNOUNCEMENT_CROP_CAPTURE" -> 2_500_000_000L
                else -> return@filter false
            }
            p.cropName == "AnnouncementCrop" &&
                (row.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" || p.overlayBounds == null) && p.byteCount in 1..128_000 && p.mediaType == "image/png" &&
                p.artifactPath == "artifacts/crops/sha256/${p.sha256}.png" &&
                cues.any { it.matchId == row.matchId && it.monotonicTimeNanos!! - at in 0..window }
        }.sortedByDescending { it.monotonicTimeNanos }.take(16)
    }

    /** Frames eligible for a transition check after the last cry, including archives without a result. */
    internal fun afterFinalCry(rows: List<ArchivedRealityArticle>, cry: ArchivedRealityArticle): List<ArchivedRealityArticle> {
        val at = cry.monotonicTimeNanos ?: return emptyList()
        return rows.filter { row ->
            val crop = row.payload as? ArchivedCropCaptured
            row.matchId == cry.matchId && row.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" &&
                row.monotonicTimeNanos?.let { it - at in 1..6_000_000_000L } == true &&
                crop?.cropName == "AnnouncementCrop" && crop.byteCount in 1..128_000 &&
                crop.mediaType == "image/png" && crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png"
        }.sortedWith(compareBy({ it.monotonicTimeNanos }, { it.articleId })).take(16)
    }

    suspend fun read(
        archive: MatchArchive,
        openArchive: () -> InputStream?,
        onIncomplete: () -> Unit,
        captureWindow: LongRange? = null,
        onDecodedCrop: (String) -> Unit = {},
        onTextUnavailable: ((MlKitException) -> Unit)? = null,
        // Preparation can retain gaps proved by a successful scan of an immutable ZIP.
        // Explicit recheck still reports incomplete coverage and does not use this cache.
        onUnavailableCrop: ((String) -> Unit)? = null,
        recoveredChargeCandidates: List<ReplayRecoveredChargeBannerReader.Candidate> = emptyList(),
        readRecoveredChargeText: suspend (Bitmap, ArchivedCropCaptured) -> String? = ::readNamedBanner,
    ): ReplayEndingReview = withContext(Dispatchers.IO) {
        val cry = archive.articles.filter { it.matchId == archive.matchId && it.payload is ArchivedBattleCryLocalized }
            .maxByOrNull { it.monotonicTimeNanos ?: Long.MIN_VALUE }
        val matchRows = archive.articles.filter { it.matchId == archive.matchId }
        fun inScope(row: ArchivedRealityArticle) = captureWindow == null || row.monotonicTimeNanos in captureWindow
        val banners = if (captureWindow == null) departureBanners(archive.articles) + ReplayEndingAnnouncementCrops.select(archive.articles)
            else matchRows.filter { row ->
                val crop = row.payload as? ArchivedCropCaptured
                inScope(row) && row.sourceId in setOf("ANNOUNCEMENT_CROP_CAPTURE", "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE") &&
                    crop?.cropName == "AnnouncementCrop" && crop.byteCount in 1..128_000 &&
                    crop.mediaType == "image/png" && crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png"
            }.sortedByDescending { it.monotonicTimeNanos }.distinctBy { (it.payload as ArchivedCropCaptured).artifactPath }
                .let { rows -> if (rows.size > 24) onIncomplete(); rows.take(24) }.sortedBy { it.monotonicTimeNanos }
        val bannerIds = banners.mapTo(hashSetOf()) { it.articleId }
        val ending = (banners +
            cry?.takeIf { captureWindow == null }?.let { afterFinalCry(archive.articles, it) }.orEmpty()).distinctBy { it.articleId }
        val shields = if (captureWindow == null) ReplayShieldExchange.episodes(matchRows) else {
            // The preceding Attack incoming cue can be just outside the scan.
            // Use it to associate the exchange, but only re-read in-window images.
            val contextWindow = (captureWindow.first - 12_000_000_000L)..captureWindow.last
            ReplayShieldExchange.episodes(matchRows.filter { it.monotonicTimeNanos in contextWindow })
                .map { episode -> episode.copy(banners = episode.banners.filter(::inScope),
                    impacts = episode.impacts.filter { inScope(it.row) }) }
                .filter { it.banners.isNotEmpty() && it.impacts.isNotEmpty() }
        }
        val prompts = ReplayShieldExchange.promptCrops(matchRows.filter(::inScope))
        val shieldPanels = if (captureWindow == null) ReplayShieldPanel.candidates(matchRows) else emptyList()
        val required = ending + prompts + shields.flatMap { it.banners + it.impacts.map { impact -> impact.row } }
        val requiredPaths = required.mapTo(hashSetOf()) { (it.payload as ArchivedCropCaptured).artifactPath }
        val shieldImpactCrops = if (captureWindow == null) ReplayVisibleShield.candidates(matchRows) else emptyList()
        val shieldCountCandidates = if (captureWindow == null) ReplayShieldCountReview.candidates(archive) else emptyList()
        val earlyShieldCandidates = if (captureWindow == null) ReplayEarlyShieldedChargeReader.candidates(archive) else emptyList()
        val transitionCrops = if (captureWindow == null) MatchEndConcession.candidateCrops(archive) else emptyList()
        val reviewCrops = required + shieldPanels + shieldImpactCrops.map { it.row }
        val reviewPaths = reviewCrops.mapTo(hashSetOf()) { (it.payload as ArchivedCropCaptured).artifactPath }
        val endingIds = ending.mapTo(hashSetOf()) { it.articleId }
        val rows = (reviewCrops + transitionCrops + recoveredChargeCandidates.flatMap { it.crops + it.referenceCrop } +
            shieldCountCandidates.flatMap { it.crops } + earlyShieldCandidates.flatMap { it.crops + it.referenceCrop })
            .distinctBy { it.articleId }
        if (rows.isEmpty()) return@withContext ReplayEndingReview()
        val byName = rows.associateBy { (it.payload as ArchivedCropCaptured).artifactPath }
        val invalidPaths = mutableSetOf<String>()
        val input = openArchive.openEntries(byName.keys) ?: run {
            onIncomplete()
            return@withContext ReplayEndingReview()
        }
        val candidates = mutableMapOf<String, ByteArray>()
        val verified = mutableSetOf<String>()
        ZipInputStream(input).use { zip ->
            while (true) {
                ensureActive()
                val path = zip.nextEntry?.name ?: break
                val row = byName[path] ?: continue
                val crop = row.payload as ArchivedCropCaptured
                if (path in verified) {
                    candidates.remove(path)
                    invalidPaths += path
                    continue
                }
                val data = ByteArray(crop.byteCount.toInt())
                try {
                    DataInputStream(zip).readFully(data)
                } catch (_: EOFException) {
                    invalidPaths += path
                    continue
                }
                if (zip.read() != -1 || ReplayRetainedAudioRecovery.sha(data) != crop.sha256) {
                    invalidPaths += path
                    continue
                }
                verified += path
                candidates[path] = data
            }
        }
        val unavailablePaths = invalidPaths.intersect(reviewPaths) + (requiredPaths - verified)
        if (unavailablePaths.isNotEmpty()) {
            if (onUnavailableCrop == null) onIncomplete()
            else rows.filter { (it.payload as ArchivedCropCaptured).artifactPath in unavailablePaths }
                .forEach { onUnavailableCrop(it.articleId) }
        }
        val selected = (ending + transitionCrops).distinctBy { it.articleId }.mapNotNull { row ->
            val crop = row.payload as ArchivedCropCaptured
            candidates[crop.artifactPath]?.let { row to it }
        }
        Log.d("REPLAY_PHASE_TEXT", "captures=${rows.size} verified=${selected.size}")
        val results = mutableListOf<ReplayEndingAnnouncement>()
        val dark = mutableListOf<String>()
        val checkedTextPaths = hashSetOf<String>()
        val species = MatchReplayModel.referencedSpeciesNames(archive).mapTo(hashSetOf()) { it.lowercase() }
        fun message(text: String): String? = text.lineSequence().mapNotNull(::messageFromLine).distinct()
            .filter { candidate ->
                val name = sendOut.matchEntire(candidate)?.groupValues?.get(1)?.trim()
                name == null || name.lowercase() in species
            }.singleOrNull()
        var reads = 0
        var textUnavailable = false
        fun reportTextUnavailable(error: MlKitException) {
            textUnavailable = true
            if (onTextUnavailable == null) onIncomplete() else onTextUnavailable(error)
        }
        for ((row, bytes) in selected) {
            ensureActive()
            val crop = row.payload as ArchivedCropCaptured
            val source = decode(crop, bytes)?.ownedOcrPixels(crop.statusBarRows, crop.overlayBounds) ?: run {
                if (row.articleId in endingIds) {
                    if (onUnavailableCrop != null) onUnavailableCrop(row.articleId)
                    else if (captureWindow != null) onIncomplete()
                }
                continue
            }
            onDecodedCrop(row.articleId)
            try {
                if (isDarkField(source, crop)) {
                    dark += row.articleId
                    continue
                }
                if (row.articleId !in bannerIds || !checkedTextPaths.add(crop.artifactPath)) continue
                if (reads == MAX_OCR_READS) {
                    if (captureWindow != null) onIncomplete()
                    continue
                }
                val panel = bannerBounds(source, crop)
                if (panel == null && !readTransientTextPixels(source, crop.overlayBounds).hasText) continue
                val reading = panel?.let { (left, right) ->
                    Bitmap.createBitmap(source, left, 0, right - left, source.height)
                } ?: source
                try {
                    reads++
                    var recognized = message(SharedLatinTextRecognizer.readText(reading))
                    if (recognized == null && panel != null && reads < MAX_OCR_READS) {
                        // A fading short banner can have readable letters that
                        // are too small for the first pass. Retry these pixels once.
                        val scaled = Bitmap.createScaledBitmap(reading, reading.width * 2, reading.height * 2, true)
                        try {
                            reads++
                            recognized = message(SharedLatinTextRecognizer.readText(scaled))
                        } finally {
                            if (scaled !== reading) scaled.recycle()
                        }
                    }
                    if (recognized != null) results += ReplayEndingAnnouncement(row.articleId, recognized)
                } catch (error: com.google.mlkit.common.MlKitException) {
                    if (onTextUnavailable == null) throw error
                    reportTextUnavailable(error)
                    break
                } finally {
                    if (reading !== source) reading.recycle()
                }
            } finally {
                source.recycle()
            }
        }
        Log.d("REPLAY_PHASE_TEXT", "reads=$reads accepted=${results.size} dark=${dark.size}")
        val shieldReadings = try {
            if (textUnavailable) emptyList() else ReplayShieldExchange.read(shields, candidates, onDecodedCrop)
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.google.mlkit.common.MlKitException) {
            reportTextUnavailable(e)
            Log.w("REPLAY_PHASE_TEXT", "Shield text unavailable", e)
            emptyList()
        }
        try {
            for (row in if (textUnavailable && onTextUnavailable != null) emptyList() else prompts) {
                ensureActive()
                val crop = row.payload as ArchivedCropCaptured
                val bytes = candidates[crop.artifactPath] ?: continue
                if (ReplayShieldExchange.readPrompt(crop, bytes)) {
                    results += ReplayEndingAnnouncement(row.articleId, ReplayShieldExchange.PROMPT)
                }
            }
        } catch (e: com.google.mlkit.common.MlKitException) {
            reportTextUnavailable(e)
            Log.w("REPLAY_PHASE_TEXT", "Shield choice text unavailable", e)
        }
        val panelReadings = shieldPanels.mapNotNull { row ->
            ensureActive()
            val crop = row.payload as ArchivedCropCaptured
            val bytes = candidates[crop.artifactPath] ?: return@mapNotNull null
            val bitmap = decode(crop, bytes) ?: return@mapNotNull null
            try { ReplayShieldPanel.inspect(row, bitmap::getPixel) } finally { bitmap.recycle() }
        }
        var impactTextReads = 0
        val blockTemplates = mutableMapOf<String, ReplayBlockGlyphTemplate>()
        val impactById = shieldImpactCrops.sortedBy { it.blockWord == null }.mapNotNull { candidate ->
            ensureActive()
            val crop = candidate.row.payload as ArchivedCropCaptured
            val bytes = candidates[crop.artifactPath] ?: return@mapNotNull null
            try {
                val readText = candidate.bar != null && !textUnavailable && impactTextReads++ < 16
                ReplayVisibleShield.inspect(candidate, bytes, readText, blockTemplates) { template ->
                    blockTemplates[candidate.row.articleId] = template
                }?.let { it.cropId to it }
            } catch (e: com.google.mlkit.common.MlKitException) {
                reportTextUnavailable(e)
                null
            }
        }.toMap()
        val shieldImpacts = shieldImpactCrops.mapNotNull { impactById[it.row.articleId] }
        var chargeTextUnavailable = false
        val recoveredCharges = recoveredChargeCandidates.mapNotNull { charge ->
            recoverChargeBanner(charge, candidates, onDecodedCrop) { bitmap, crop ->
                if (chargeTextUnavailable) null else try {
                    readRecoveredChargeText(bitmap, crop)
                } catch (error: MlKitException) {
                    chargeTextUnavailable = true
                    Log.d("REPLAY_PHASE_TEXT", "Optional charged banner text unavailable", error)
                    null
                }
            }
        }
        val shieldCountReviews = ReplayShieldCountReview.recheck(shieldCountCandidates) { row ->
            candidates[(row.payload as ArchivedCropCaptured).artifactPath]
        }
        val earlyShieldedCharges = ReplayEarlyShieldedChargeReader.recheck(earlyShieldCandidates) { row ->
            candidates[(row.payload as ArchivedCropCaptured).artifactPath]
        }
        ReplayEndingReview(results + shieldReadings, dark, panelReadings, shieldImpacts, recoveredCharges,
            shieldCountReviews, chargeRereadDeferred = chargeTextUnavailable && recoveredCharges.size < recoveredChargeCandidates.size,
            earlyShieldedCharges = earlyShieldedCharges)
    }

    private suspend fun recoverChargeBanner(
        charge: ReplayRecoveredChargeBannerReader.Candidate, verified: Map<String, ByteArray>,
        onDecoded: (String) -> Unit, readText: suspend (Bitmap, ArchivedCropCaptured) -> String?,
    ): ReplayRecoveredChargeBanner? {
        val exactCrop = charge.referenceCrop.payload as ArchivedCropCaptured
        val reference = verified[exactCrop.artifactPath]?.let { decode(exactCrop, it) } ?: return null
        try {
            onDecoded(charge.referenceCrop.articleId)
            return charge.crops.firstNotNullOfOrNull { row ->
                val crop = row.payload as ArchivedCropCaptured
                val bytes = verified[crop.artifactPath] ?: return@firstNotNullOfOrNull null
                val source = decode(crop, bytes)?.ownedOcrPixels(crop.statusBarRows, crop.overlayBounds)
                    ?: return@firstNotNullOfOrNull null
                try {
                    onDecoded(row.articleId)
                    val named = readText(source, crop)
                    val method = when {
                        named != null && charge.accepts(named) -> ReplayRecoveredChargeBannerMethod.OCR
                        named != null && !named.equals("${charge.clipped.performer} used ${charge.clipped.move}", true) -> null
                        ReplayRecoveredChargeBannerReader.sameGeometry(crop, exactCrop) &&
                            ReplayChargeBannerGlyphAgreement.matches(reference, source, charge.referenceLine, charge.referenceMove) ->
                            ReplayRecoveredChargeBannerMethod.GLYPH_AGREEMENT
                        else -> null
                    } ?: return@firstNotNullOfOrNull null
                    ReplayRecoveredChargeBanner(charge.release.articleId, row.articleId,
                        "${charge.exact.performer} used ${charge.exact.move}!", method)
                } finally { source.recycle() }
            }
        } finally { reference.recycle() }
    }

    /** A dark strip limits speculation only when followed by the recorded
     * result and no later corroborated return to battle. */
    fun terminalBlackout(
        articles: List<ArchivedRealityArticle>,
        darkCropIds: List<String>,
        resultAt: Long,
        lastBattleActivityAt: Long,
    ): LongRange? = terminalDarkPair(articles, darkCropIds, resultAt, lastBattleActivityAt)
        ?.let { it.first.monotonicTimeNanos!!..resultAt }

    fun terminalDarkPair(
        articles: List<ArchivedRealityArticle>, darkCropIds: List<String>, resultAt: Long, lastBattleActivityAt: Long,
    ): Pair<ArchivedRealityArticle, ArchivedRealityArticle>? {
        if (darkCropIds.size < 2) return null
        val dark = darkCropIds.toSet()
        val captures = ReplayEndingAnnouncementCrops.select(articles)
        return captures.zipWithNext().firstOrNull { (first, second) ->
            val at = first.monotonicTimeNanos!!
            first.articleId in dark && second.articleId in dark &&
                second.monotonicTimeNanos!! - at in 100_000_000L..1_500_000_000L &&
                resultAt - at in 0..12_000_000_000L && at > lastBattleActivityAt
        }
    }

    internal fun isDarkField(source: Bitmap, crop: ArchivedCropCaptured): Boolean {
        val left = source.width / 10
        val right = minOf(source.width * 3 / 5, crop.overlayBounds?.left?.toInt() ?: source.width)
        if (right - left < source.width / 3) return false
        var dark = 0
        var count = 0
        for (y in source.height / 6 until source.height * 5 / 6 step 2) {
            for (x in left until right step 2) {
                val color = source.getPixel(x, y)
                if ((color ushr 16 and 255) <= 12 && (color ushr 8 and 255) <= 12 && (color and 255) <= 12) dark++
                count++
            }
        }
        return count > 0 && dark >= count * .99
    }

    /** A centered shaded banner usually supplies two opposing vertical edges.
     * This is an OCR scheduling hint. Nothing about the text follows from it. */
    private fun bannerBounds(source: Bitmap, crop: ArchivedCropCaptured): Pair<Int, Int>? {
        val width = source.width
        val height = source.height
        val centerTwice = crop.sourceWidth - 2 * crop.cropLeft
        val padding = (width / 200).coerceAtLeast(2)
        val slack = (width / 65).coerceAtLeast(3)
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        fun luminance(color: Int): Int =
            (77 * (color ushr 16 and 255) + 150 * (color ushr 8 and 255) + 29 * (color and 255)) ushr 8
        val rows = (height / 6 until height - height / 6 step 2)
        val falls = IntArray(width)
        val rises = IntArray(width)
        for (x in padding until width - padding) for (y in rows) {
            val offset = y * width + x
            val delta = luminance(pixels[offset - padding]) - luminance(pixels[offset + padding])
            if (delta >= 14) falls[x]++
            if (delta <= -14) rises[x]++
        }
        val minimum = (rows.count() * .60).toInt().coerceAtLeast(3)
        var best: Pair<Int, Int>? = null
        var support = 0
        for (left in padding until minOf(centerTwice / 2 - width / 20, width - padding)) {
            if (falls[left] < minimum) continue
            val expected = centerTwice - left
            for (right in maxOf(left + 1, expected - slack)..minOf(width - padding - 1, expected + slack)) {
                if (rises[right] < minimum || falls[left] + rises[right] <= support) continue
                best = (left - padding) to (right + padding + 1)
                support = falls[left] + rises[right]
            }
        }
        return best
    }

    internal suspend fun readNamedBanner(source: Bitmap, crop: ArchivedCropCaptured): String? {
        val bounds = bannerBounds(source, crop)
        if (bounds == null && !readTransientTextPixels(source, crop.overlayBounds).hasText) return null
        val region = bounds?.let { (l, r) -> Bitmap.createBitmap(source, l, 0, r-l, source.height) } ?: source
        try {
            val text = SharedLatinTextRecognizer.readText(region)
            return text.lineSequence().mapNotNull(::messageFromLine).filter(used::matches).distinct().singleOrNull()
        } finally { if (region !== source) region.recycle() }
    }

    /** Whole phrases only; a move name from the side HUD is never an attack. */
    internal fun messageFromLine(line: String): String? {
        val text = line.trim()
        val phrase = text.substringBefore('!') + if ('!' in text) "!" else ""
        val fixed = phrase.trimEnd('!', '.').lowercase()
        if (fixed in fixedMessages || used.matches(phrase)) return phrase
        val name = sendOut.matchEntire(phrase)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        return name?.let { "Go, $it!" }
    }

    fun apply(
        articles: List<ArchivedRealityArticle>,
        recovered: List<ReplayEndingAnnouncement>,
    ): List<ArchivedRealityArticle> {
        if (recovered.isEmpty()) return articles
        val messages = recovered.associateBy { it.cropArticleId }
        val allowed = ReplayEndingAnnouncementCrops.select(articles).mapTo(hashSetOf()) { it.articleId }
        val impactBanners = departureBanners(articles).mapTo(hashSetOf()) { it.articleId }
        val shieldBanners = ReplayShieldExchange.episodes(articles).flatMap { it.banners }.mapTo(hashSetOf()) { it.articleId }
        val promptIds = ReplayShieldExchange.promptCrops(articles).mapTo(hashSetOf()) { it.articleId }
        return articles.map { row ->
            val reading = messages[row.articleId]
            if (row.articleId in promptIds && reading?.text == ReplayShieldExchange.PROMPT) {
                row.copy(sourceId = "ANNOUNCEMENT_WITNESS", payload = ArchivedRawText(reading.text))
            } else if (reading == null || (row.articleId !in allowed && !((row.articleId in shieldBanners || row.articleId in impactBanners) && used.matches(reading.text))) || messageFromLine(reading.text) != reading.text) row
            else row.copy(sourceId = "ANNOUNCEMENT_WITNESS", payload = ArchivedRawText(reading.text))
        }
    }

    private fun decode(crop: ArchivedCropCaptured, data: ByteArray): Bitmap? {
        val width = crop.cropRight - crop.cropLeft
        val height = crop.cropBottom - crop.cropTop
        if (width !in 40..1_440 || height !in 32..250 ||
            crop.cropLeft < 0 || crop.cropTop < 0 || crop.cropRight > crop.sourceWidth || crop.cropBottom > crop.sourceHeight) return null
        return ArchivedImpactFrameRecognizer.decode(data, width, height)
    }

    private const val MAX_OCR_READS = 28
}
