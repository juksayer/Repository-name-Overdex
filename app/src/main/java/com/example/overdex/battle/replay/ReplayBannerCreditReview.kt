package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.artifact.AudioArtifactReference
import com.example.overdex.battle.artifact.CropArtifactReference
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.observation.BattleCropBounds
import com.example.overdex.battle.observation.BattleCropProvenance

/** Include competing move evidence, shield counts and session boundaries as well as the banner. */
internal fun ArchivedRealityArticle.finishingReviewPayload(): TestimonyPayload? = when (val p = payload) {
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
