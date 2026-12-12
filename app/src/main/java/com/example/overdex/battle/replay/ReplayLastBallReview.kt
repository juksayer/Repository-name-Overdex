package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.observation.OpponentBattleResourceCounter
import com.example.overdex.battle.observation.TeamBadgePresenceDetector
import com.example.overdex.model.AnchorRegion
import kotlinx.serialization.Serializable

/** A fresh reading of the native panel in a retained full battlefield image. */
@Serializable
data class ReplayLastBallReading(val frameId: String, val calibrationId: String)

internal object ReplayLastBallReview {
    fun candidates(rows: List<ArchivedRealityArticle>, end: Long): Map<ArchivedRealityArticle, ArchivedRealityArticle> =
        rows.filter { row -> row.monotonicTimeNanos?.let { end - it in 0..30_000_000_000L } == true &&
            ReplayEndingHpFrames.crop(row) != null }.takeLast(8).mapNotNull { frame ->
            calibration(rows, frame)?.let { frame to it }
        }.toMap()

    private fun calibration(rows: List<ArchivedRealityArticle>, frame: ArchivedRealityArticle): ArchivedRealityArticle? {
        val image = ReplayEndingHpFrames.crop(frame) ?: return null
        if (image.overlayBounds != null) return null
        return rows.lastOrNull { row ->
            val box = row.payload as? ArchivedCropCaptured
            row.matchId == frame.matchId && row.sourceId == "OPPONENT_POKE_BALLS_CAPTURE" && row.monotonicTimeNanos != null &&
                row.monotonicTimeNanos <= requireNotNull(frame.monotonicTimeNanos) &&
                box?.cropName == "OpponentPokeBallsCrop" && box.sourceWidth == image.sourceWidth &&
                box.sourceHeight == image.sourceHeight && box.overlayBounds == null &&
                box.cropLeft in image.sourceWidth / 2 until box.cropRight && box.cropRight <= image.sourceWidth &&
                box.cropTop in 1 until box.cropBottom && box.cropBottom <= image.sourceHeight / 3
        }
    }

    fun inspect(frame: ArchivedRealityArticle, calibration: ArchivedRealityArticle, pixel: (Int, Int) -> Int): ReplayLastBallReading? {
        val box = calibration.payload as ArchivedCropCaptured
        val width = box.cropRight - box.cropLeft
        val height = box.cropBottom - box.cropTop
        // Include the native name and CP row above the balls. A lone red spot or an
        // empty/obscured strip is insufficient. Both dimensions are in source pixels.
        val top = box.cropTop - height
        if (top < 0 || width.toLong() * height > 100_000) return null
        val badge = AnchorRegion(box.cropLeft.toFloat() / box.sourceWidth, top.toFloat() / box.sourceHeight,
            width.toFloat() / box.sourceWidth, height * 2f / box.sourceHeight)
        if (!TeamBadgePresenceDetector.present(box.sourceWidth, box.sourceHeight, badge, pixel)) return null
        val count = OpponentBattleResourceCounter.pokeBallCount(width, height) { x, y -> pixel(box.cropLeft + x, box.cropTop + y) }
        return if (count == 1) ReplayLastBallReading(frame.articleId, calibration.articleId) else null
    }

    /** Require a separately identified handoff from the two-ball team before using a single frame. */
    fun apply(archive: MatchArchive, readings: List<ReplayLastBallReading>): MatchArchive {
        if (readings.isEmpty()) return archive
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }.sortedBy { it.monotonicTimeNanos }
        val byId = rows.associateBy { it.articleId }
        val derived = readings.distinct().mapNotNull { reading ->
            val frame = byId[reading.frameId] ?: return@mapNotNull null
            val box = calibration(rows, frame)?.takeIf { it.articleId == reading.calibrationId } ?: return@mapNotNull null
            val before = rows.takeWhile { it.monotonicTimeNanos!! <= frame.monotonicTimeNanos!! }
            val prior = before.lastOrNull { it.sourceId == "OPPONENT_POKE_BALLS_WITNESS" &&
                (it.payload as? ArchivedOpponentBattleResourceCountMeasured)?.resource == "POKE_BALLS" } ?: return@mapNotNull null
            val count = prior.payload as ArchivedOpponentBattleResourceCountMeasured
            if (count.visibleCount != 2 || count.maximumCount != 3) return@mapNotNull null
            fun species(row: ArchivedRealityArticle) = (row.payload as? ArchivedActivePokemonSpeciesWitnessed)?.takeIf { it.side == "OPPONENT" }
            val entry = before.lastOrNull { it.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" && species(it) != null } ?: return@mapNotNull null
            val badge = before.lastOrNull { it.sourceId == "OPPONENT_SPECIES_OVERLAY_PIPELINE" && species(it) != null } ?: return@mapNotNull null
            val old = before.lastOrNull { it.monotonicTimeNanos!! < entry.monotonicTimeNanos!! &&
                it.sourceId == "OPPONENT_SPECIES_OVERLAY_PIPELINE" && species(it) != null } ?: return@mapNotNull null
            val outgoing = species(old)?.speciesId ?: return@mapNotNull null
            val incoming = species(entry)?.speciesId ?: return@mapNotNull null
            if (prior.monotonicTimeNanos!! >= entry.monotonicTimeNanos!! || badge.monotonicTimeNanos!! < entry.monotonicTimeNanos ||
                outgoing == incoming || species(badge)?.speciesId != incoming) return@mapNotNull null
            val cry = before.lastOrNull { row ->
                val sound = row.payload as? ArchivedBattleCryLocalized
                row.sourceId == "LOCALIZED_BATTLE_CRY_WITNESS" && sound?.speciesId == outgoing &&
                    sound.correlation >= .90f && entry.monotonicTimeNanos - row.monotonicTimeNanos!! in 0..3_000_000_000L
            } ?: return@mapNotNull null
            frame.copy(articleId = "reviewed-opponent-ball:${frame.articleId}", sourceId = "OPPONENT_POKE_BALLS_WITNESS",
                payload = ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3), predecessorIds = emptyList(),
                evidenceReferences = listOf(frame, box, prior, old, cry, entry, badge).map { it.articleId })
        }
        return if (derived.isEmpty()) archive else archive.copy(articles = archive.articles + derived)
    }
}
