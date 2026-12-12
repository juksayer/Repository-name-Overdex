package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.artifact.AudioArtifactReference
import com.example.overdex.battle.artifact.CropArtifactReference
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.inference.DepartureCryFaint
import com.example.overdex.battle.inference.LiveFinishingHitResolver
import com.example.overdex.battle.observation.BattleCropBounds
import com.example.overdex.battle.observation.BattleCropProvenance
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle

/** Older archives can contain the original final cry and banners without a credit decision.
 * Run the live competition and survival checks in custody order on those archives only.
 * Recorded decisions (including withdrawals) take precedence over this read-only review. */
internal fun reviewedBannerCredits(archive: MatchArchive): List<ArchivedRealityArticle> {
    val rows = archive.articles.filter { it.matchId == archive.matchId }
    val recorded = rows.filter { it.sourceId == "FINISHING_HIT_INTERPRETER" && it.payload is ArchivedFinishingHitCredited }
    val decided = recorded.map { (it.payload as ArchivedFinishingHitCredited).faintArticleId }.toSet()
    val missing = rows.filter { (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.basis == DepartureCryFaint.LAST &&
        it.articleId !in decided }.map { it.articleId }.toSet()
    if (!MatchEndAttackCredit.ready(archive) || missing.isEmpty() ||
        rows.none { it.payload == ArchivedChargeMoveUsedAnnounced }) return recorded

    val resolver = LiveFinishingHitResolver()
    val recovered = mutableMapOf<String, ArchivedRealityArticle>()
    for (row in rows) {
        val at = row.monotonicTimeNanos ?: continue
        val payload = try {
            row.finishingReviewPayload()
        } catch (_: IllegalArgumentException) {
            return recorded
        } ?: continue
        val source = RealityArticle(ArticleId(row.articleId), row.perceivedAt, row.recordedAt, SourceId(row.sourceId),
            payload, row.predecessorIds.map(::ArticleId), row.confidence, row.sequenceNumber, row.evidenceReferences,
            MatchId(archive.matchId), at)
        resolver.index(source)
    }
    for (revision in resolver.resolveCompleted()) {
        val hit = revision.payload
        if (hit.faintArticleId !in missing || !hit.valid || hit.basis !in LiveFinishingHitResolver.BANNER_BASES) continue
        val decision = revision.sourceArticle.copy(id = ArticleId("replay-banner-credit:${hit.faintArticleId}"),
            sourceId = SourceId("REPLAY_BANNER_CREDIT_REVIEW"), payload = hit,
            recordedAt = rows.maxOf { it.recordedAt }, predecessorIds = emptyList(), sequenceNumber = null,
            evidenceReferences = revision.evidenceReferences)
        recovered[hit.faintArticleId] = RealityArticleArchiveMapper.map(decision)
    }
    return recorded + recovered.values
}

/** Include competing move evidence, shield counts and session boundaries as well as the banner. */
private fun ArchivedRealityArticle.finishingReviewPayload(): TestimonyPayload? = when (val p = payload) {
    is ArchivedCropCaptured -> if (p.cropName == "AnnouncementCrop" || p.cropName == "PlayerActiveSpeciesTextCrop") CropCaptured(
        CropArtifactReference(p.artifactPath, p.sha256, p.byteCount, p.mediaType),
        BattleCropProvenance(p.cropName, p.sourceWidth, p.sourceHeight, BattleCropBounds(p.cropLeft, p.cropTop, p.cropRight, p.cropBottom),
            p.statusBarRows), p.overlayBounds, p.nativeTeamBadgePresent) else null
    is ArchivedAudioCaptured -> AudioCaptured(AudioArtifactReference(p.artifactPath, p.sha256, p.byteCount, p.mediaType),
        p.sampleRateHz, p.channelCount, p.durationNanos, p.cueKind, p.captureSource, p.peakAmplitude)
    is ArchivedPlayerShieldCountMeasured -> PlayerShieldCountMeasured(p.visibleCount, p.maximumCount)
    is ArchivedActiveHpBarDamageTickMeasured -> ActiveHpBarDamageTickMeasured(ActivePokemonSide.valueOf(p.damagedSide),
        p.beforeFraction, p.afterFraction, p.lostFraction)
    is ArchivedActiveHpBarBorderPulseObserved -> ActiveHpBarBorderPulseObserved(ActivePokemonSide.valueOf(p.damagedBarSide),
        p.peakColorDistance, p.sampleCount, p.peakOrangeFraction, p.baselineWhiteFraction)
    is ArchivedFastMoveRecipientVisualArtifactMeasured -> FastMoveRecipientVisualArtifactMeasured(ActivePokemonSide.valueOf(p.damagedSide),
        p.changedPixelFraction, p.meanColorDistance, p.meanRed, p.meanGreen, p.meanBlue, p.centroidX, p.centroidY, p.changedSampleCount)
    is ArchivedFastMoveIdentified -> FastMoveIdentified(ActivePokemonSide.valueOf(p.side), p.speciesName, p.moveName,
        p.moveDurationNanos, p.observedMedianIntervalNanos, p.cadenceSampleCount, p.basis)
    is ArchivedFastMoveSoundMeasured -> p.asScopedFastSound()
    is ArchivedDepartureFastMoveSoundMeasured -> DepartureFastMoveSoundMeasured(p.moveName, p.referenceSha256, p.excerptAtNanos,
        p.fragments.map { DepartureSoundFragment(it.queryOffsetNanos, it.referenceOffsetNanos, it.durationNanos, it.correlation) })
    is ArchivedRepeatCryDepartureCandidate -> RepeatCryDepartureCandidateObserved(p.speciesId, p.side?.let(ActivePokemonSide::valueOf),
        p.possibleAppearanceIds, p.cryOccurrenceIds)
    ArchivedObservationSessionStoppedByUser -> ObservationSessionStoppedByUser
    else -> terminalPayload()
}
