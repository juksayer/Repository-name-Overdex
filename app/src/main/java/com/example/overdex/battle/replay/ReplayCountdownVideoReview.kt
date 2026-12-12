package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCountdownGlyphWitnessed
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.archive.MatchArchive
import kotlinx.serialization.Serializable

/** Opening animation frames reviewed from the same recording as the checked GO clock. */
@Serializable
data class ReplayCountdownVideoReview(val glyphs: List<Glyph>) {
    @Serializable
    data class Glyph(
        val glyph: String,
        val firstVisibleVideoNanos: Long,
        val fullSizeVideoNanos: Long,
        val fadeVideoNanos: Long,
        val firstClearVideoNanos: Long,
    )

    internal fun resolve(
        archive: MatchArchive,
        review: ReplayVideoReview,
        clock: ReplayCalibratedVideoClock,
    ): ReplayReviewedCountdown? {
        if (glyphs.map(Glyph::glyph) != listOf("3", "2", "1", "GO")) return null
        val go = glyphs.last()
        val calibration = review.clockCalibration ?: return null
        if (go.firstVisibleVideoNanos != review.videoAtGoNanos ||
            glyphs[2].firstClearVideoNanos > calibration.goAbsentVideoNanos) return null
        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val anchors = calibration.anchors
        // A general video review can contain no countdown pixels. Require an
        // anchored glyph from this attempt before extending its opening visuals.
        val support = anchors.mapNotNull { anchor ->
            val row = rows.singleOrNull { it.articleId == anchor.cropArticleId } ?: return@mapNotNull null
            if (row.sourceId != "COUNTDOWN_CROP_CAPTURE" ||
                (row.payload as? ArchivedCropCaptured)?.cropName != "CountdownGlyphCrop") return@mapNotNull null
            rows.singleOrNull { observation ->
                val glyph = (observation.payload as? ArchivedCountdownGlyphWitnessed)?.glyph
                observation.monotonicTimeNanos == row.monotonicTimeNanos &&
                    row.articleId in observation.evidenceReferences.orEmpty() && glyphs.any {
                        it.glyph == glyph && anchor.videoFrameNanos in it.firstVisibleVideoNanos until it.firstClearVideoNanos
                    }
            }
        }
        if (support.isEmpty()) return null

        val phases = glyphs.map { phase ->
            if (phase.firstVisibleVideoNanos > phase.fullSizeVideoNanos || phase.fullSizeVideoNanos >= phase.fadeVideoNanos ||
                phase.fadeVideoNanos >= phase.firstClearVideoNanos ||
                phase.firstClearVideoNanos - phase.firstVisibleVideoNanos > MAX_GLYPH_NANOS) return null
            val mapped = listOf(phase.firstVisibleVideoNanos, phase.fullSizeVideoNanos, phase.fadeVideoNanos,
                phase.firstClearVideoNanos).map { clock.openingFrameTimeNanos(it, review.videoAtGoNanos) ?: return null }
            val observed = support.filter { (it.payload as ArchivedCountdownGlyphWitnessed).glyph == phase.glyph }
            ReplayReviewedCountdownPhase(phase.glyph, mapped[0], mapped[1], mapped[2], mapped[3], observed.map { it.articleId })
        }
        val from = phases.first().firstVisible
        val until = phases.last().clear
        if (phases.zipWithNext().any { (prior, next) -> prior.clear > next.firstVisible } ||
            from < (rows.mapNotNull { it.monotonicTimeNanos }.minOrNull() ?: return null) ||
            rows.any { row -> row.monotonicTimeNanos in from..until &&
                (row.payload is ArchivedObservationRestartedByUser || row.payload is ArchivedScreenIgnoredByUser ||
                    row.payload is ArchivedObservationSessionStoppedByUser || row.payload is ArchivedMatchEnded ||
                    isReplayConnectionInterruption(row)) }) return null
        return ReplayReviewedCountdown(phases, (listOf(review.startArticleId) + anchors.map { it.cropArticleId } +
            support.map { it.articleId }).distinct())
    }

    private companion object { const val MAX_GLYPH_NANOS = 1_400_000_000L }
}

internal class ReplayReviewedCountdown(
    private val phases: List<ReplayReviewedCountdownPhase>,
    val evidenceArticleIds: List<String>,
) {
    val startNanos get() = phases.first().firstVisible
    val goAtNanos get() = phases.last().firstVisible

    fun frameAt(time: Long): ReplayCountdownFrame? {
        val phase = phases.firstOrNull { time in it.firstVisible until it.clear } ?: return null
        val entry = if (phase.fullSize == phase.firstVisible) 1f else
            ((time - phase.firstVisible).toFloat() / (phase.fullSize - phase.firstVisible)).coerceIn(0f, 1f)
        val exit = ((time - phase.fade).toFloat() / (phase.clear - phase.fade)).coerceIn(0f, 1f)
        return ReplayCountdownFrame(phase.glyph, phase.firstVisible, ReplayCountdownTiming.REVIEWED_VIDEO,
            phase.observedArticleIds, evidenceArticleIds, opacity = (.25f + .75f * entry) * (1f - exit),
            scale = .86f + .14f * entry + .34f * exit)
    }
}

internal data class ReplayReviewedCountdownPhase(
    val glyph: String,
    val firstVisible: Long,
    val fullSize: Long,
    val fade: Long,
    val clear: Long,
    val observedArticleIds: List<String>,
)
