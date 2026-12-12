package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchOutcomeLabelWitnessed
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.observation.MatchOutcomeTextResolver
import kotlin.math.abs
import kotlinx.serialization.Serializable

/** Presentation timing from an original recording of an independently saved result. */
@Serializable
data class ReplayResultTransitionReview(
    val resultArticleId: String,
    val textArticleId: String,
    val cropArticleId: String,
    val outcome: String,
    val fadeVideoNanos: Long,
    val blackoutVideoNanos: Long,
    val resultFieldVideoNanos: Long,
    val captionVideoNanos: Long,
    val fadeSamples: List<FadeSample> = emptyList(),
    val interlude: ReplayResultInterludeReview? = null,
) {
    @Serializable
    data class FadeSample(val videoNanos: Long, val alpha: Float)

    internal fun resolve(
        clock: ReplayCalibratedVideoClock,
        startNanos: Long,
        acceptedResult: ArchivedRealityArticle,
        finalAnchor: ReplayVideoClockCalibration.Anchor,
        row: (String) -> ArchivedRealityArticle?,
    ): ReplayResultVisualInterval? {
        val crop = outcomeCrop(acceptedResult, row) ?: return null
        if (finalAnchor.cropArticleId != cropArticleId || finalAnchor.cropSha256 != crop.sha256) return null
        val resultAt = requireNotNull(acceptedResult.monotonicTimeNanos)
        val timing = resolveTiming(startNanos, resultAt, clock::nativeVideoToArchiveNanos) ?: return null
        return timing.copy(interlude = interlude?.resolve(clock, timing.captionAtNanos, resultAt))
    }

    internal fun outcomeCrop(
        acceptedResult: ArchivedRealityArticle,
        row: (String) -> ArchivedRealityArticle?,
    ): ArchivedCropCaptured? {
        val resultAt = acceptedResult.monotonicTimeNanos ?: return null
        val result = (acceptedResult.payload as? ArchivedMatchEnded)?.result ?: return null
        if (acceptedResult.articleId != resultArticleId || result != outcome) return null
        val text = row(textArticleId) ?: return null
        val value = (text.payload as? ArchivedRawText)?.value ?: return null
        if (text.sourceId != "MATCH_OUTCOME_TEXT_WITNESS" || text.monotonicTimeNanos != resultAt ||
            MatchOutcomeTextResolver.resolve(value)?.name != result ||
            cropArticleId !in (text.evidenceReferences.orEmpty() + text.predecessorIds)) return null
        val source = row(cropArticleId) ?: return null
        val crop = source.payload as? ArchivedCropCaptured ?: return null
        return crop.takeIf {
            source.monotonicTimeNanos == resultAt && it.cropName == "MatchOutcomeCrop" &&
                source.sourceId in setOf("MATCH_OUTCOME_CROP_CAPTURE", "MATCH_OUTCOME_PROBE_CAPTURE")
        }
    }

    internal fun resolveTiming(
        startNanos: Long,
        resultAt: Long,
        visualTime: (Long) -> Long?,
    ): ReplayResultVisualInterval? {
        val phases = listOf(fadeVideoNanos, blackoutVideoNanos, resultFieldVideoNanos, captionVideoNanos)
            .map { visualTime(it) ?: return null }
        val (fade, blackout, field, caption) = phases
        if (fade < startNanos || phases.zipWithNext().any { (first, next) -> first >= next } ||
            resultAt - fade !in 1..15_000_000_000L) return null

        if (fadeSamples.size > 8) return null
        val samples = fadeSamples.map { sample ->
            val time = visualTime(sample.videoNanos) ?: return null
            if (time <= fade || time >= blackout || !(sample.alpha > 0f && sample.alpha < 1f)) return null
            time to sample.alpha
        }
        val curve = listOf(fade to 0f) + samples + (blackout to 1f)
        if (curve.zipWithNext().any { (first, next) -> first.first >= next.first || first.second > next.second }) return null
        val label = if (outcome == "WIN") "YOU WIN" else "GOOD EFFORT"
        return ReplayResultVisualInterval(blackout, field, caption, curve, label)
    }
}

/** Result-only alignment to the verified battle video. The outcome Article retains its original clock. */
@Serializable
data class ReplayReviewedLocalResult(
    val recordingSha256: String,
    val resultLabelArticleId: String,
    val matchedCropSha256: String,
    val matchedCropVideoNanos: Long,
    val visual: ReplayResultTransitionReview,
    val captionFullVideoNanos: Long,
    val initialCaptionAlpha: Float,
) {
    internal fun resolve(
        verifiedRecordingSha256: String?,
        exchange: ReplayStalledReceivingChargeInterval,
        acceptedResult: ArchivedRealityArticle,
        start: Long,
        visualTime: (Long) -> Long?,
        row: (String) -> ArchivedRealityArticle?,
    ): ReplayResultVisualInterval? {
        if (recordingSha256 != verifiedRecordingSha256 || visual.interlude != null ||
            visual.outcome != "LOSS" || acceptedResult.sourceId != "BATTLE_INTERPRETER" ||
            resultLabelArticleId !in ReplayUncataloguedChargeBanner.linked(acceptedResult) ||
            initialCaptionAlpha !in .01f..1f) return null
        val resultAt = acceptedResult.monotonicTimeNanos ?: return null
        val label = row(resultLabelArticleId)?.takeIf {
            it.sourceId == "GOOD_EFFORT_WITNESS" && it.monotonicTimeNanos == resultAt &&
                visual.textArticleId in ReplayUncataloguedChargeBanner.linked(it)
        } ?: return null
        val outcome = when (val payload = label.payload) {
            is ArchivedRawText -> MatchOutcomeTextResolver.resolve(payload.value)?.name
            is ArchivedMatchOutcomeLabelWitnessed -> payload.result
            else -> null
        }
        if (outcome != visual.outcome) return null
        visual.outcomeCrop(acceptedResult, row)?.takeIf {
            it.sha256 == matchedCropSha256 && it.overlayBounds == null && ReplayUncataloguedChargeBanner.validNativeCrop(it)
        } ?: return null

        // The retained result crop corroborates this clock without re-anchoring the battle.
        fun time(video: Long): Long? = video.takeIf { it in 0..3_600_000_000_000L }
            ?.let(visualTime)?.takeIf { it in start..resultAt + 350_000_000L }
        val matchedAt = time(matchedCropVideoNanos) ?: return null
        if (abs(resultAt - matchedAt) > 350_000_000L) return null
        val timing = visual.resolveTiming(start, resultAt, ::time) ?: return null
        val fade = time(visual.fadeVideoNanos) ?: return null
        val full = time(captionFullVideoNanos) ?: return null
        if (fade < exchange.faintClearAtNanos || timing.blackoutAtNanos != exchange.visualEndAtNanos ||
            matchedAt < full || full - timing.captionAtNanos !in 1..500_000_000L) return null
        return timing.copy(captionFullAtNanos = full, initialCaptionAlpha = initialCaptionAlpha,
            reviewedCaptionLines = listOf("GOOD", "EFFORT!"))
    }
}

enum class ReplayResultVisualPhase { FADING, BLACKOUT, RESULT_FIELD, RESULT_CAPTION, RESULT_REWARD }

data class ReplayResultVisualFrame(
    val phase: ReplayResultVisualPhase,
    val fadeAlpha: Float = 0f,
    val caption: String? = null,
    val captionAlpha: Float = 1f,
    val shadeAlpha: Float = 0f,
    val reward: ReplayResultRewardFrame? = null,
    val reviewedCaptionLines: List<String> = emptyList(),
)

internal data class ReplayResultVisualInterval(
    val blackoutAtNanos: Long,
    val fieldAtNanos: Long,
    val captionAtNanos: Long,
    private val fadeCurve: List<Pair<Long, Float>>,
    private val caption: String,
    val interlude: ReplayResultInterlude? = null,
    private val captionFullAtNanos: Long = captionAtNanos,
    private val initialCaptionAlpha: Float = 1f,
    private val reviewedCaptionLines: List<String> = emptyList(),
) {
    private val fadeSteps = fadeCurve.zipWithNext()
    val visibleThroughNanos: Long get() = interlude?.visibleThroughNanos ?: captionFullAtNanos
    val hasVerifiedInterlude: Boolean get() = interlude != null

    fun at(cursor: Long): ReplayResultVisualFrame? = when {
        cursor < fadeCurve.first().first -> null
        cursor < blackoutAtNanos -> {
            val (before, after) = fadeSteps.first { cursor < it.second.first }
            val fraction = (cursor - before.first).toDouble() / (after.first - before.first)
            val alpha = (before.second + (after.second - before.second) * fraction).toFloat()
            ReplayResultVisualFrame(ReplayResultVisualPhase.FADING, fadeAlpha = alpha)
        }
        cursor < fieldAtNanos -> ReplayResultVisualFrame(ReplayResultVisualPhase.BLACKOUT, fadeAlpha = 1f)
        cursor < captionAtNanos -> ReplayResultVisualFrame(ReplayResultVisualPhase.RESULT_FIELD)
        else -> interlude?.at(cursor, captionAtNanos, caption)
            ?: ReplayResultVisualFrame(ReplayResultVisualPhase.RESULT_CAPTION, caption = caption,
                reviewedCaptionLines = reviewedCaptionLines,
                captionAlpha = if (cursor >= captionFullAtNanos) 1f else {
                    val progress = (cursor - captionAtNanos).toFloat() / (captionFullAtNanos - captionAtNanos)
                    initialCaptionAlpha + (1f - initialCaptionAlpha) * progress
                })
    }
}
