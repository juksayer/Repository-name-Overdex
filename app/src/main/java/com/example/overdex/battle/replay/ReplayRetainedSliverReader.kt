package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.custody.TerminalFlashFeature
import com.example.overdex.battle.inference.TerminalEffectFrame
import com.example.overdex.battle.observation.ActiveHpBarMeasurement
import com.example.overdex.battle.observation.BattleCropBounds
import com.example.overdex.battle.observation.ChargedImpactHpBarMeasurer
import com.example.overdex.battle.observation.CompleteHpBarSample
import com.example.overdex.battle.observation.TrackedTerminalHpBarMeasurer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

@Serializable
data class ReplayRetainedSliverProfile(
    val cropArticleId: String,
    val profile: ArchivedCompleteHpBarObserved,
    val confidence: Float,
    val fieldLiveArticleId: String? = null,
)

@Serializable
data class ReplayRetainedSliverDeparture(
    val damageArticleId: String,
    val cropArticleId: String,
    val particleArticleIds: List<String>,
)

/** Lower-bound visual support only. Never a settled fraction or a change of owner. */
@Serializable
data class ReviewedLiveFill(
    val cropArticleId: String,
    val side: String,
    val continuousColumns: Int,
    val pendingColumns: Int,
    val barArticleId: String,
)

@Serializable
data class ReplayRetainedSliverEvidence(
    val profiles: List<ReplayRetainedSliverProfile> = emptyList(),
    val departures: List<ReplayRetainedSliverDeparture> = emptyList(),
    val impactLights: List<ReplayImpactLight> = emptyList(),
    val lastBallReadings: List<ReplayLastBallReading> = emptyList(),
    val visualDepartures: List<ReplayRetainedDepartureReading> = emptyList(),
    val chargeBars: List<ReplayChargeBarSample> = emptyList(),
    /** Accepted warning article ID to the immediately preceding matching crop ID. */
    val earlierWarnings: Map<String, String> = emptyMap(),
    /** Player banner crop ID to the separately accepted native reference reading. */
    val playerBanners: Map<String, String> = emptyMap(),
    val liveFills: List<ReviewedLiveFill> = emptyList(),
)

/** Recheck bounded, source-timed terminal crops against complete native bar geometry. */
internal object ReplayRetainedSliverReader {
    private const val SECOND = 1_000_000_000L
    private const val MAX_CROPS = 8

    fun crop(row: ArchivedRealityArticle): ArchivedCropCaptured? =
        (row.payload as? ArchivedCropCaptured)?.takeIf {
            side(row) != null
        } ?: ReplayEndingHpFrames.crop(row)

    private fun side(row: ArchivedRealityArticle): String? {
        val crop = row.payload as? ArchivedCropCaptured ?: return null
        return when {
            row.sourceId == "PLAYER_TERMINAL_VISUAL_CAPTURE" && crop.cropName == "PlayerTerminalVisualCrop" -> "PLAYER"
            row.sourceId == "OPPONENT_TERMINAL_VISUAL_CAPTURE" && crop.cropName == "OpponentTerminalVisualCrop" -> "OPPONENT"
            else -> null
        }
    }

    suspend fun read(
        archive: MatchArchive,
        openArchive: () -> InputStream?,
        captureWindow: LongRange? = null,
        onDecodedCrop: (String) -> Unit = {},
        onIncomplete: () -> Unit = {},
        onReadFailure: () -> Unit = onIncomplete,
    ): ReplayRetainedSliverEvidence = withContext(Dispatchers.IO) {
        if (!archive.mediaIncluded) return@withContext ReplayRetainedSliverEvidence()
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
            .sortedBy { it.monotonicTimeNanos }
        val end = (rows.firstOrNull { it.payload is ArchivedMatchEnded } ?: rows.lastOrNull())?.monotonicTimeNanos
            ?: return@withContext ReplayRetainedSliverEvidence()
        val bars = rows.mapNotNull { row ->
            (row.payload as? ArchivedCompleteHpBarObserved)?.let { it.side to row }
        }.groupBy({ it.first }, { it.second })
        fun inScope(row: ArchivedRealityArticle) = captureWindow == null || row.monotonicTimeNanos in captureWindow
        val candidates = rows.filter { row ->
            if (side(row) == null) return@filter false
            val crop = row.payload as ArchivedCropCaptured
            inScope(row) && (captureWindow != null || end - row.monotonicTimeNanos!! in 0..20 * SECOND) && crop.byteCount in 1..1_000_000 &&
                crop.cropLeft in 0 until crop.cropRight && crop.cropRight <= crop.sourceWidth &&
                crop.cropTop in 0 until crop.cropBottom && crop.cropBottom <= crop.sourceHeight
        }
        val anchors = candidates.mapNotNull { row ->
            val crop = row.payload as ArchivedCropCaptured
            val at = row.monotonicTimeNanos!!
            val prior = bars[side(row)]?.lastOrNull { it.monotonicTimeNanos!! in (at - SECOND)..at }
                ?: return@mapNotNull null
            val anchor = prior.payload as ArchivedCompleteHpBarObserved
            if (prior.monotonicTimeNanos == at || prior.confidence?.let { it in .8f..1f } != true ||
                anchor.status != "LIVE_COLOR" || anchor.liveColumns !in 1..(anchor.interiorColumns / 8) ||
                !ReplaySliverExchange.inBattlePosition(anchor) || anchor.sourceWidth != crop.sourceWidth ||
                anchor.sourceHeight != crop.sourceHeight) return@mapNotNull null
            row.articleId to prior
        }.toMap()
        val bursts = candidates.mapNotNull { crop ->
            departureCandidate(rows, crop, side(crop)!!)?.let { crop.articleId to it }
        }.toMap()
        val fields = ReplayEndingHpFrames.select(rows).filter { inScope(it.frame) }.associateBy { it.frame.articleId }
        val terminal = candidates.filter { it.articleId in anchors || it.articleId in bursts }
            .let { eligible -> if (eligible.size > MAX_CROPS) onIncomplete(); eligible.takeLast(MAX_CROPS) }
        val hasLoss = rows.any { (it.payload as? ArchivedMatchEnded)?.result == "LOSS" }
        val visualTargets = if (hasLoss) candidates.filter { ReplayRetainedDeparture.candidate(it, end) }
            .takeLast(MAX_CROPS) else emptyList()
        val visualIds = visualTargets.mapTo(hashSetOf()) { it.articleId }
        val visualDepartures = mutableMapOf<String, ReplayRetainedDepartureReading>()
        val impactFrames = if (!hasLoss) emptyList() else rows.filter { row ->
            if (!inScope(row)) return@filter false
            val crop = row.payload as? ArchivedCropCaptured ?: return@filter false
            row.sourceId == "CHARGED_IMPACT_HP_CAPTURE" && crop.cropName == "ChargedImpactHpCrop" &&
                end - row.monotonicTimeNanos!! in 0..8 * SECOND && crop.overlayBounds == null &&
                crop.byteCount in 1..1_000_000 && crop.mediaType == "image/png" &&
                crop.artifactPath == "artifacts/crops/sha256/${crop.sha256}.png" &&
                crop.cropLeft in 0 until crop.cropRight && crop.cropRight <= crop.sourceWidth &&
                crop.cropTop in 0 until crop.cropBottom && crop.cropBottom <= crop.sourceHeight &&
                (crop.cropRight - crop.cropLeft).toLong() * (crop.cropBottom - crop.cropTop) <= 500_000
        }.takeLast(MAX_CROPS)
        val impactIds = impactFrames.mapTo(hashSetOf()) { it.articleId }
        val lights = mutableMapOf<String, ReplayImpactLight>()
        val lastBallFrames = ReplayLastBallReview.candidates(rows, end).filterKeys(::inScope)
        val lastBalls = mutableMapOf<String, ReplayLastBallReading>()
        val playerPairs = if (captureWindow == null) ReplayPlayerChargeReview.candidates(rows) else emptyList()
        val playerTargets = ReplayPlayerChargeImpact.targets(rows, playerPairs).associate { it.crop to it.bar }
        val chargeTargets = if (captureWindow == null) ReplayRetainedChargeBars.targets(rows) else emptyMap()
        val chargeBars = mutableMapOf<String, ReplayChargeBarSample>()
        val warningPairs = if (captureWindow == null) ReplayIncomingWarning.candidates(rows) else emptyList()
        val banners = warningPairs.flatMap { it.crops } + playerPairs.flatMap { listOf(it.frame, it.template) }
        val bannerIds = banners.mapTo(hashSetOf()) { it.articleId }
        val bannerPixels = mutableMapOf<String, IntArray>()
        // Some archives kept a cropped PNG at the exact bar clock instead of a full field.
        // Use the existing terminal horizon in automatic review, or the selected marker window.
        val bufferedWindow = captureWindow ?: (end - 20 * SECOND)..end
        val buffered = bufferedAnchors(rows.filter { it.monotonicTimeNanos in bufferedWindow })
        val primary = (lastBallFrames.keys.toList() + terminal + fields.values.map { it.frame } + impactFrames +
            visualTargets + chargeTargets.keys + playerTargets.keys + banners)
        // A supplemental copy must never displace a primary reader of the same artifact.
        val primaryPaths = primary.mapTo(hashSetOf()) { (it.payload as ArchivedCropCaptured).artifactPath }
        val targets = (primary + buffered.keys.filter { (it.payload as ArchivedCropCaptured).artifactPath !in primaryPaths })
            .distinctBy { it.articleId }.groupBy { (it.payload as ArchivedCropCaptured).artifactPath }.mapNotNull { (path, copies) ->
                copies.singleOrNull()?.let { path to it }
            }.toMap()
        if (targets.isEmpty()) return@withContext ReplayRetainedSliverEvidence()
        val liveFills = mutableMapOf<String, ReviewedLiveFill>()
        val found = mutableMapOf<String, ReplayRetainedSliverProfile>()
        val departures = mutableMapOf<String, ReplayRetainedSliverDeparture>()
        val seen = mutableSetOf<String>()
        val decoded = mutableMapOf<String, String>()
        val input = openArchive.openEntries(targets.keys) ?: run {
            onReadFailure()
            return@withContext ReplayRetainedSliverEvidence()
        }
        ZipInputStream(input).use { zip ->
            while (true) {
                coroutineContext.ensureActive()
                val path = zip.nextEntry?.name ?: break
                val row = targets[path] ?: continue
                if (!seen.add(path)) {
                    decoded.remove(path)
                    found.remove(path)
                    liveFills.remove(path)
                    departures.remove(path)
                    visualDepartures.remove(path)
                    lights.remove(path)
                    lastBalls.remove(path)
                    chargeBars.remove(path)
                    bannerPixels.remove(path)
                    continue
                }
                val crop = row.payload as ArchivedCropCaptured
                val bytes = ByteArray(crop.byteCount.toInt())
                try {
                    DataInputStream(zip).readFully(bytes)
                } catch (_: EOFException) {
                    continue
                }
                if (zip.read() != -1 || ReplayRetainedAudioRecovery.sha(bytes) != crop.sha256) continue
                val field = fields[row.articleId]
                val fullFrame = field != null || row in lastBallFrames
                val bitmap = ArchivedImpactFrameRecognizer.decode(bytes,
                    if (fullFrame) crop.sourceWidth else crop.cropRight - crop.cropLeft,
                    if (fullFrame) crop.sourceHeight else crop.cropBottom - crop.cropTop) ?: continue
                decoded[path] = row.articleId
                try {
                    if (row in buffered) {
                        inspectBuffered(row, buffered.getValue(row), bitmap::getPixel)?.let { liveFills[path] = it }
                        continue
                    }
                    lastBallFrames[row]?.let { calibration ->
                        ReplayLastBallReview.inspect(row, calibration, bitmap::getPixel)?.let { lastBalls[path] = it }
                    }
                    val chargeBar = chargeTargets[row] ?: playerTargets[row]
                    if (chargeBar != null || row.articleId in impactIds || row.articleId in bannerIds) {
                        val width = bitmap.width
                        val pixels = IntArray(width * bitmap.height)
                        bitmap.getPixels(pixels, 0, width, 0, 0, width, bitmap.height)
                        if (row.articleId in bannerIds) bannerPixels[path] = pixels
                        fun pixel(x: Int, y: Int) = pixels[y * width + x]
                        if (chargeBar != null) ReplayRetainedChargeBars.inspect(row, chargeBar, ::pixel)
                            ?.let { chargeBars[path] = it }
                        if (row.articleId in impactIds) ReplayImpactLight.measure(row.articleId, width, bitmap.height, ::pixel)
                            ?.let { lights[path] = it }
                        // A terminal visual can also be a departure reader's only frame.
                        if (row !in playerTargets) continue
                    }
                    if (field != null) {
                        inspectField(field, bitmap::getPixel) { liveFills[path] = it }
                            ?.let { found[path] = it }
                        continue
                    }
                    if (fullFrame) continue
                    val bounds = BattleCropBounds(crop.cropLeft, crop.cropTop, crop.cropRight, crop.cropBottom)
                    fun pixelAt(x: Int, y: Int) = bitmap.getPixel(x - bounds.left, y - bounds.top)
                    if (row.articleId in visualIds) {
                        ReplayRetainedDeparture.inspect(row, ::pixelAt)?.let { visualDepartures[path] = it }
                    }
                    anchors[row.articleId]?.let { prior ->
                        val anchor = prior.payload as ArchivedCompleteHpBarObserved
                        val sample = measureBar(anchor, bounds, ::pixelAt)
                        sample?.liveFill(row, prior)?.let { liveFills[path] = it }
                        if (sample?.orangeOnly == true) {
                            found[path] = profile(row.articleId, crop, anchor.side, sample)
                        }
                    }
                    bursts[row.articleId]?.let { burst ->
                        if (containsFlash(burst.flash, bounds, ::pixelAt) &&
                            measureBar(burst.bar, bounds, ::pixelAt) == null) {
                            departures[path] = ReplayRetainedSliverDeparture(burst.damageId, row.articleId, burst.references)
                        }
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        }
        // Missing optional support alone must not invalidate a prepared match and force retries.
        if (targets.keys.any { it !in decoded && (captureWindow != null || it in primaryPaths) }) onReadFailure()
        decoded.values.forEach(onDecodedCrop)
        ReplayRetainedSliverEvidence(found.values.toList(), departures.values.toList(), lights.values.toList(), lastBalls.values.toList(),
            visualDepartures.values.toList(), chargeBars.values.toList(),
            ReplayIncomingWarning.recognize(warningPairs, bannerPixels),
            ReplayPlayerChargeReview.recognize(playerPairs, bannerPixels), liveFills.values.toList())
    }

    private fun CompleteHpBarSample.liveFill(frame: ArchivedRealityArticle, bar: ArchivedRealityArticle): ReviewedLiveFill? {
        if (continuousLiveColumns == 0) return null
        val side = (bar.payload as ArchivedCompleteHpBarObserved).side
        return ReviewedLiveFill(frame.articleId, side, continuousLiveColumns, damageColumns, bar.articleId)
    }

    internal fun bufferedAnchors(rows: List<ArchivedRealityArticle>): Map<ArchivedRealityArticle, ArchivedRealityArticle> {
        val byTime = rows.filter { it.payload is ArchivedCompleteHpBarObserved }.groupBy { it.monotonicTimeNanos }
        return rows.mapNotNull { frame ->
            val crop = frame.payload as? ArchivedCropCaptured ?: return@mapNotNull null
            if (frame.sourceId != "FINAL_HIT_BUFFERED_CROP" || crop.overlayBounds != null ||
                crop.mediaType != "image/png" || crop.byteCount !in 1..1_000_000 ||
                crop.artifactPath != "artifacts/crops/sha256/${crop.sha256}.png" ||
                crop.cropLeft !in 0 until crop.cropRight || crop.cropRight > crop.sourceWidth ||
                crop.cropTop !in 0 until crop.cropBottom || crop.cropBottom > crop.sourceHeight) return@mapNotNull null
            val side = when (crop.cropName) {
                "PlayerHpEvidenceCrop" -> "PLAYER"
                "OpponentHpEvidenceCrop" -> "OPPONENT"
                else -> return@mapNotNull null
            }
            val bar = byTime[frame.monotonicTimeNanos ?: return@mapNotNull null]?.singleOrNull {
                (it.payload as ArchivedCompleteHpBarObserved).side == side
            } ?: return@mapNotNull null
            val hp = bar.payload as ArchivedCompleteHpBarObserved
            if (bar.matchId != frame.matchId || bar.sourceId != "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" ||
                bar.confidence?.let { it in .8f..1f } != true || hp.sourceWidth != crop.sourceWidth ||
                hp.sourceHeight != crop.sourceHeight || hp.status != "LIVE_COLOR" || hp.liveColumns <= 0 ||
                hp.barLeft < crop.cropLeft || hp.barRight >= crop.cropRight ||
                hp.barTop < crop.cropTop || hp.barBottom >= crop.cropBottom) return@mapNotNull null
            frame to bar
        }.takeLast(MAX_CROPS).toMap()
    }

    internal fun inspectBuffered(frame: ArchivedRealityArticle, bar: ArchivedRealityArticle,
                                 pixel: (Int, Int) -> Int): ReviewedLiveFill? {
        val c = frame.payload as ArchivedCropCaptured
        val bounds = BattleCropBounds(c.cropLeft, c.cropTop, c.cropRight, c.cropBottom)
        val sample = measureBar(bar.payload as ArchivedCompleteHpBarObserved, bounds) { x, y ->
            pixel(x - bounds.left, y - bounds.top)
        }
        return sample?.liveFill(frame, bar)
    }

    /** The wide capture can locate the settled bar after both combatants move on screen. */
    private fun inspectField(candidate: ReplayEndingHpFrames.Candidate, pixelAt: (Int, Int) -> Int,
                             onLiveFill: (ReviewedLiveFill) -> Unit): ReplayRetainedSliverProfile? {
        val crop = ReplayEndingHpFrames.crop(candidate.frame) ?: return null
        val prior = candidate.prior.payload as ArchivedCompleteHpBarObserved
        val anchor = ActiveHpBarMeasurement(prior.barLeft, prior.barTop, prior.barRight, prior.barBottom, 0f, 0f)
        val w = anchor.width
        val margin = w / 2
        val bounds = BattleCropBounds(maxOf(crop.sourceWidth / 2 - 3, anchor.left - margin - 4),
            maxOf(0, anchor.top - margin), minOf(crop.sourceWidth, anchor.right + margin + 4),
            minOf(crop.sourceHeight, anchor.bottom + margin))
        val sample = ChargedImpactHpBarMeasurer.acquireComplete(crop.sourceWidth, crop.sourceHeight, anchor, bounds,
            includeLastRail = true, centerRange = anchor.centerX - margin..anchor.centerX + margin, pixelAt = pixelAt)
            ?: return null
        sample.liveFill(candidate.frame, candidate.prior)?.let(onLiveFill)
        // Non-HP blue/white uncertainty at the edge of a flash can remain. It is
        // evidence of a color change only and must never erase possible live HP.
        if (!sample.coherentDamage || sample.possibleLiveColumns != 0 ||
            sample.unmaskedUncertainColumns > sample.interiorColumns / 50 ||
            !localizedFlash(sample.bounds, crop, pixelAt)) return null
        val box = sample.bounds
        for (y in box.top..box.bottom) for (x in box.left until box.right) {
            if (pixelAt(x, y) ushr 24 != 255) return null
        }
        return profile(candidate.frame.articleId, crop, prior.side, sample).copy(fieldLiveArticleId = candidate.prior.articleId)
    }

    private fun localizedFlash(bar: BattleCropBounds, crop: ArchivedCropCaptured, pixelAt: (Int, Int) -> Int): Boolean {
        val width = bar.right - bar.left
        if (bar.bottom + width >= crop.sourceHeight || bar.top < width / 2) return false
        fun whiteShare(from: Int, toExclusive: Int): Double {
            var white = 0
            var total = 0
            for (y in from until toExclusive step 3) for (x in bar.left until bar.right step 3) {
                val c = pixelAt(x, y)
                if (c ushr 24 != 255) return Double.NaN
                if (minOf(c and 255, c ushr 8 and 255, c ushr 16 and 255) >= 244) white++
                total++
            }
            return white.toDouble() / total
        }
        // Large local core below the bar, with a distinct background above.
        // A flash can accompany a recall too, so it cannot resolve the departure.
        return whiteShare(bar.bottom + 2, bar.bottom + width) in 0.20..0.85 &&
            whiteShare(bar.top - width / 2, bar.top - 2) < .15
    }

    private fun profile(id: String, crop: ArchivedCropCaptured, side: String, sample: CompleteHpBarSample): ReplayRetainedSliverProfile {
        val box = sample.bounds
        return ReplayRetainedSliverProfile(id,
            ArchivedCompleteHpBarObserved(side, box.left, box.top, box.right, box.bottom,
                crop.sourceWidth, crop.sourceHeight, sample.interiorColumns, sample.liveColumns, sample.damageColumns,
                "DAMAGE_COLOR", null, null, sample.railBrightness, sample.backgroundBrightness,
                sample.backgroundMaskedColumns, sample.unmaskedUncertainColumns), sample.confidence)
    }

    private fun measureBar(bar: ArchivedCompleteHpBarObserved, bounds: BattleCropBounds, pixelAt: (Int, Int) -> Int) =
        TrackedTerminalHpBarMeasurer.measureComplete(bar.sourceWidth, bar.sourceHeight,
            ActiveHpBarMeasurement(bar.barLeft, bar.barTop, bar.barRight, bar.barBottom, 0f, 0f),
            bounds, pixelAt = pixelAt)

    private data class Burst(
        val damageId: String,
        val bar: ArchivedCompleteHpBarObserved,
        val flash: TerminalFlashFeature,
        val references: List<String>,
    )

    private fun departureCandidate(rows: List<ArchivedRealityArticle>, frame: ArchivedRealityArticle, side: String): Burst? {
        val at = frame.monotonicTimeNanos!!
        val crop = frame.payload as ArchivedCropCaptured
        val cropBounds = listOf(crop.cropLeft, crop.cropTop, crop.cropRight, crop.cropBottom)
        val framesByPhase = rows.mapNotNull { row ->
            val batch = row.payload as? ArchivedTerminalParticleObservations ?: return@mapNotNull null
            if (row.sourceId != "TERMINAL_PARTICLE_WITNESS" || batch.requestedRecipient != side ||
                at - batch.phaseAtNanos !in 350_000_000L..3 * SECOND || at >= batch.sourceDeadlineNanos) return@mapNotNull null
            batch.phaseAtNanos to batch.samples.filter { s ->
                s.sourceAtNanos in maxOf(batch.phaseAtNanos, at - SECOND / 2) until batch.sourceDeadlineNanos &&
                    s.sourceWidth == crop.sourceWidth && s.sourceHeight == crop.sourceHeight && s.bounds == cropBounds
            }.map { TerminalEffectFrame(row.articleId, it) }
        }.groupBy({ it.first }, { it.second })
        if (framesByPhase.isEmpty()) return null
        return ReplaySliverExchange.profilePairs(rows, side).mapNotNull { (_, damage) ->
            val bar = damage.payload as ArchivedCompleteHpBarObserved
            val frames = framesByPhase[damage.monotonicTimeNanos] ?: return@mapNotNull null
            val samples = frames.flatten().groupBy { it.sample.sourceAtNanos }.toSortedMap().values
                .map { copies -> copies.minBy { it.articleId }.takeIf { first -> copies.all { it.sample == first.sample } }
                    ?: return@mapNotNull null }
            val width = bar.barRight - bar.barLeft
            if (bar.sourceWidth != crop.sourceWidth || bar.sourceHeight != crop.sourceHeight ||
                crop.cropLeft > bar.barLeft - 3 || crop.cropRight <= bar.barRight + 3 ||
                crop.cropTop >= bar.barTop - 6 || crop.cropBottom <= bar.barBottom + 6) return@mapNotNull null
            val peak = samples.asSequence().filter { it.sample.sourceAtNanos < at && it.sample.status == "SAMPLED" }
                .mapNotNull { sample ->
                    val flash = sample.sample.flashes.singleOrNull { flash ->
                        flash.x in (bar.barLeft - width / 4.0)..(bar.barRight + width / 4.0) &&
                            flash.y in (bar.barBottom + flash.height / 2.0)..(bar.barBottom + 2.0 * width) &&
                            flash.area.toDouble() in (width * width * .025)..(width * width * .70) && flash.density in .5..1.0
                    } ?: return@mapNotNull null
                    sample to flash
                }.lastOrNull() ?: return@mapNotNull null
            val stream = peak.first.sample.publicationStream ?: return@mapNotNull null
            val sequence = peak.first.sample.publicationSequence ?: return@mapNotNull null
            val clear = samples.filter { it.sample.sourceAtNanos in (at + 1)..(at + SECOND / 2) &&
                it.sample.status != "SOURCE_GAP" }.take(2)
            if (clear.size != 2 || clear.any { frame ->
                    val sample = frame.sample
                    sample.publicationStream != stream || (sample.publicationSequence ?: -1) <= sequence ||
                        sample.status != "SAMPLED" || sample.flashes.isNotEmpty() || sample.points.isNotEmpty()
                } || clear[0].sample.publicationSequence!! >= clear[1].sample.publicationSequence!!) return@mapNotNull null
            Burst(damage.articleId, bar, peak.second, (listOf(peak.first.articleId) + clear.map { it.articleId }).distinct())
        }.singleOrNull()
    }

    /** Confirm the measured core in the nearby original PNG, using its own calibrated pixels. */
    private fun containsFlash(flash: TerminalFlashFeature, crop: BattleCropBounds, pixelAt: (Int, Int) -> Int): Boolean {
        val left = (flash.x - flash.width / 2.0).roundToInt()
        val top = (flash.y - flash.height / 2.0).roundToInt()
        val right = left + flash.width
        val bottom = top + flash.height
        if (left < crop.left || top < crop.top || right > crop.right || bottom > crop.bottom ||
            flash.width <= 0 || flash.height <= 0) return false
        var white = 0
        for (y in top until bottom) for (x in left until right) {
            val color = pixelAt(x, y)
            if ((color and 255) >= 244 && (color ushr 8 and 255) >= 244 && (color ushr 16 and 255) >= 244) white++
        }
        return white >= flash.area * .75
    }
}
