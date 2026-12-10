package com.example.overdex.battle.archive

import com.example.overdex.battle.custody.AttackIncoming
import com.example.overdex.battle.custody.BattleOverlayOpened
import com.example.overdex.battle.custody.TeamSelectScanStartedByUser
import com.example.overdex.battle.custody.ScreenIgnoredByUser
import com.example.overdex.battle.custody.ObservationRestartedByUser
import com.example.overdex.battle.custody.ObservationSessionStoppedByUser
import com.example.overdex.battle.custody.CountdownGlyphWitnessed
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.AudioCaptured
import com.example.overdex.battle.custody.BattleCryCandidatesMeasured
import com.example.overdex.battle.custody.VisualCaptureGapObserved
import com.example.overdex.battle.custody.OutOfBattleMenuWitnessed
import com.example.overdex.battle.custody.MatchStarted
import com.example.overdex.battle.custody.MatchEnded
import com.example.overdex.battle.custody.ResultTransitionVisualObserved
import com.example.overdex.battle.custody.PlayerPokeBallCountMeasured
import com.example.overdex.battle.custody.PokemonIdentified
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.MatchRecordStarted
import com.example.overdex.battle.custody.VsScreenWitnessed
import com.example.overdex.battle.custody.SupportingMatchStart
import com.example.overdex.battle.custody.PlayerInactiveHpBarMeasured
import com.example.overdex.battle.custody.PlayerBenchHpMeasured
import com.example.overdex.battle.custody.OpponentBattleResourceCountMeasured
import com.example.overdex.battle.custody.ActiveHpBarMeasured
import com.example.overdex.battle.custody.ActiveHpBarMotionCadenceMeasured
import com.example.overdex.battle.custody.PlayerChargeMoveEnergyFillIncreased
import com.example.overdex.battle.custody.PlayerChargeMoveEnergyFillCadenceMeasured
import com.example.overdex.battle.custody.ActiveHpBarBorderCadenceMeasured
import com.example.overdex.battle.custody.ActiveHpBarBorderPulseObserved
import com.example.overdex.battle.custody.HpBarBorderPulse
import com.example.overdex.battle.custody.ActiveHpBarDamageTickMeasured
import com.example.overdex.battle.custody.FastMoveRecipientVisualArtifactMeasured
import com.example.overdex.battle.custody.FastMoveRecipientVisualCadenceMeasured
import com.example.overdex.battle.custody.FastMoveUseObserved
import com.example.overdex.battle.custody.FastMoveEffectivenessWitnessed
import com.example.overdex.battle.custody.FastMoveIdentified
import com.example.overdex.battle.custody.FastMoveEnergyDerived
import com.example.overdex.battle.custody.ChargedMoveEnergySpent
import com.example.overdex.battle.custody.FastMoveSoundMeasured
import com.example.overdex.battle.custody.PlayerInactiveSpeciesSpriteFingerprintMeasured
import com.example.overdex.battle.custody.WitnessOperating
import com.example.overdex.battle.custody.ActivePokemonTypesWitnessed
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed
import com.example.overdex.battle.custody.TeamSelectPartyWitnessed
import com.example.overdex.battle.custody.TeamSelectLeagueWitnessed
import com.example.overdex.battle.custody.PlayerTeamRosterSlotWitnessed
import com.example.overdex.battle.custody.PlayerTeamRosterConfirmation
import com.example.overdex.battle.custody.PlayerTeamSlotConfigured
import com.example.overdex.battle.custody.GetReadyWitnessed
import com.example.overdex.battle.custody.ChargeMoveUsedAnnounced
import com.example.overdex.battle.custody.DeviceMotionPulseMeasured
import com.example.overdex.battle.custody.ChargeMoveQteVibrationPatternInferred
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.battle.reality.RealityArticle

/**
 * Mapper for converting a RealityArticle into an ArchivedRealityArticle and assembling a MatchArchive.
 */
object RealityArticleArchiveMapper {

    fun map(article: RealityArticle): ArchivedRealityArticle {
        val mId = article.matchId ?: throw IllegalArgumentException("RealityArticle ${article.id.value} has a null matchId and cannot be archived.")

        val archivedPayload: ArchivedTestimonyPayload = when (val p = article.payload) {
            is com.example.overdex.battle.custody.TerminalParticleObservations ->
                ArchivedTerminalParticleObservations(p.requestedRecipient.name, p.phaseAtNanos,
                    p.sourceDeadlineNanos, p.samples, p.ended, p.totalSamples)
            is com.example.overdex.battle.custody.ForcedReplacementPromptWitnessed ->
                ArchivedForcedReplacementPromptWitnessed(p.rawText, p.basis, p.ocr)
            is com.example.overdex.battle.custody.TerminalVisualSequenceCaptured ->
                ArchivedTerminalVisualSequenceCaptured(p.side.name, p.trigger,
                    p.sourceStartedAtNanos, p.sourceEndedAtNanos, p.frameCount)
            is com.example.overdex.battle.custody.PlayerChargeButtonTouchWitnessed -> ArchivedPlayerChargeButtonTouchWitnessed(
                p.slot, p.x, p.y, p.displayWidth, p.displayHeight, p.rawText
            )
            is com.example.overdex.battle.custody.PlayerChargeMoveLabelRead -> ArchivedPlayerChargeMoveLabelRead(p.slot, p.text, p.basis)
            is com.example.overdex.battle.custody.PlayerChargedMoveEffectivenessObserved ->
                ArchivedPlayerChargedMoveEffectivenessObserved(p.slot, p.effectiveness.name, p.recognizedText, p.basis)
            is com.example.overdex.battle.custody.PlayerBattleInformationChecked ->
                ArchivedPlayerBattleInformationChecked(p.speciesName, p.field, p.configuredValue, p.observedValue, p.status, p.basis)
            is RawTestimony -> {
                when (val data = p.data) {
                    is String -> ArchivedRawText(data, p.ocr)
                    is Int -> ArchivedRawInt(data)
                    else -> throw IllegalArgumentException("Unsupported RawTestimony data type: ${data::class.java.name}")
                }
            }
            is com.example.overdex.battle.custody.MatchOutcomeLabelWitnessed -> ArchivedMatchOutcomeLabelWitnessed(
                p.result.name, p.rawText, p.basis, p.ocr, p.supportingFrameCount
            )
            is ResultTransitionVisualObserved -> ArchivedResultTransitionVisualObserved(
                p.lastLitAtNanos, p.blackoutAtNanos, p.lastBlackAtNanos, p.fieldReturnAtNanos,
                p.fadeStartNanos, p.fadeSamples.toList(),
            )
            is MatchRecordStarted -> ArchivedMatchRecordStarted
            is BattleOverlayOpened -> ArchivedBattleOverlayOpened(p.reason.name)
            is TeamSelectScanStartedByUser -> ArchivedTeamSelectScanStartedByUser
            is ScreenIgnoredByUser -> ArchivedScreenIgnoredByUser
            is ObservationRestartedByUser -> ArchivedObservationRestartedByUser
            is ObservationSessionStoppedByUser -> ArchivedObservationSessionStoppedByUser
            is VsScreenWitnessed -> ArchivedVsScreenWitnessed
            is AttackIncoming -> ArchivedAttackIncoming
            is com.example.overdex.battle.custody.BattleDecisionTimerObserved ->
                ArchivedBattleDecisionTimerObserved(p.secondsRemaining, p.rawText, p.basis)
            is PokemonIdentified -> ArchivedPokemonIdentified(p.species)
            is ActivePokemonSpeciesWitnessed -> ArchivedActivePokemonSpeciesWitnessed(
                side = p.side.name,
                speciesName = p.speciesName,
                speciesId = p.speciesId,
                ocrText = p.ocrText,
                ocrMatchBasis = p.ocrMatchBasis,
            )
            is ActivePokemonFaintedWitnessed -> ArchivedActivePokemonFaintedWitnessed(
                side = p.side.name,
                speciesName = p.speciesName,
                speciesId = p.speciesId,
                basis = p.basis
            )
            is com.example.overdex.battle.custody.PlayerActiveIdentityResolved -> ArchivedPlayerActiveIdentityResolved(
                p.observedSpeciesName, p.speciesName, p.speciesId, p.teamSlot, p.appearanceStartedAtNanos, p.basis)
            is com.example.overdex.battle.custody.SpeciesCheckMeasured -> ArchivedSpeciesCheckMeasured(
                p.side.name, p.windowId, p.status, p.reason, p.triggerMonotonicNanos,
                p.elapsedNanos, p.targetNanos, p.speciesName
            )
            is TeamSelectPartyWitnessed -> ArchivedTeamSelectPartyWitnessed
            is TeamSelectLeagueWitnessed -> ArchivedTeamSelectLeagueWitnessed(p.league, p.basis)
            is PlayerTeamRosterSlotWitnessed -> ArchivedPlayerTeamRosterSlotWitnessed(
                p.slot, p.speciesName, p.speciesId, p.spriteVariant, p.distinctFormMargin)
            is PlayerTeamRosterConfirmation -> ArchivedPlayerTeamRosterConfirmation(p.confirmed, p.speciesBySlot)
            is PlayerTeamSlotConfigured -> ArchivedPlayerTeamSlotConfigured(
                p.slot, p.speciesName, p.speciesId, p.fastMoveName, p.chargedMoveNames, p.ownedPokemon
            )
            is SupportingMatchStart -> ArchivedSupportingMatchStart(
                frameIndex = p.frameIndex,
                upperColorfulPixelFraction = p.upperColorfulPixelFraction,
                lowerColorfulPixelFraction = p.lowerColorfulPixelFraction,
                basis = p.basis
            )
            is CountdownGlyphWitnessed -> ArchivedCountdownGlyphWitnessed(
                glyph = p.glyph,
                similarity = p.similarity,
                frameIndex = p.frameIndex,
                cropName = p.cropProvenance?.cropName,
                sourceWidth = p.cropProvenance?.sourceWidth,
                sourceHeight = p.cropProvenance?.sourceHeight,
                cropLeft = p.cropProvenance?.bounds?.left,
                cropTop = p.cropProvenance?.bounds?.top,
                cropRight = p.cropProvenance?.bounds?.right,
                cropBottom = p.cropProvenance?.bounds?.bottom,
                basis = p.basis
            )
            is CropCaptured -> ArchivedCropCaptured(
                artifactPath = p.artifact.relativePath,
                sha256 = p.artifact.sha256,
                byteCount = p.artifact.byteCount,
                mediaType = p.artifact.mediaType,
                cropName = p.cropProvenance.cropName,
                sourceWidth = p.cropProvenance.sourceWidth,
                sourceHeight = p.cropProvenance.sourceHeight,
                cropLeft = p.cropProvenance.bounds.left,
                cropTop = p.cropProvenance.bounds.top,
                cropRight = p.cropProvenance.bounds.right,
                cropBottom = p.cropProvenance.bounds.bottom,
                overlayBounds = p.overlayBounds,
                nativeTeamBadgePresent = p.nativeTeamBadgePresent,
                statusBarRows = p.cropProvenance.statusBarRows,
            )
            is com.example.overdex.battle.custody.AudioInputStatus -> ArchivedAudioInputStatus(
                p.captureSource, p.state, p.sampleRateHz, p.channelCount)
            is AudioCaptured -> ArchivedAudioCaptured(
                artifactPath = p.artifact.relativePath,
                sha256 = p.artifact.sha256,
                byteCount = p.artifact.byteCount,
                mediaType = p.artifact.mediaType,
                sampleRateHz = p.sampleRateHz,
                channelCount = p.channelCount,
                durationNanos = p.durationNanos,
                cueKind = p.cueKind,
                captureSource = p.captureSource,
                peakAmplitude = p.peakAmplitude
            )
            is com.example.overdex.battle.custody.BattleCryLocalized -> ArchivedBattleCryLocalized(
                p.speciesId, p.referenceSha256, p.correlation, p.durationNanos, p.analysisVersion)
            is com.example.overdex.battle.custody.RepeatCryDepartureCandidateObserved -> ArchivedRepeatCryDepartureCandidate(
                p.speciesId, p.side?.name, p.possibleAppearanceIds, p.cryOccurrenceIds)
            is com.example.overdex.battle.custody.DepartureFastMoveSoundMeasured -> ArchivedDepartureFastMoveSoundMeasured(
                p.moveName, p.referenceSha256, p.excerptAtNanos, p.fragments.map {
                    ArchivedDepartureSoundFragment(it.queryOffsetNanos, it.referenceOffsetNanos, it.durationNanos, it.correlation)
                })
            is com.example.overdex.battle.custody.FinishingHitCredited -> ArchivedFinishingHitCredited(
                p.faintArticleId, p.attackingSide.name, p.attackerSpeciesName, p.damagedSide.name, p.recipientSpeciesName,
                p.moveName, p.moveKind, p.moveArticleId, p.basis, p.moveSourceAtNanos, p.landingAtNanos, p.cryArticleId, p.valid)
            is BattleCryCandidatesMeasured -> ArchivedBattleCryCandidatesMeasured(
                p.cueKind, p.candidates.map { ArchivedBattleCryCandidateMeasurement(it.speciesId, it.referenceSha256, it.similarity) }
            )
            is com.example.overdex.battle.custody.StatChangeSoundChecked -> ArchivedStatChangeSoundChecked(
                p.status, p.candidateCue, p.similarity, p.runnerUpSimilarity)
            is com.example.overdex.battle.custody.StatChangeSoundMeasured -> ArchivedStatChangeSoundMeasured(
                p.cue, p.referenceSha256, p.similarity, p.runnerUpSimilarity, p.durationNanos
            )
            is com.example.overdex.battle.custody.MatchResultMusicMeasured -> ArchivedMatchResultMusicMeasured(
                p.theme, p.referenceSha256, p.similarity, p.runnerUpSimilarity, p.referenceOffsetNanos,
                p.durationNanos, p.confirmingWindows, p.followingWindowSimilarity, p.followingWindowRunnerUpSimilarity
            )
            is com.example.overdex.battle.custody.MatchResultMusicCompared -> ArchivedMatchResultMusicCompared(
                p.musicTheme, p.recordedResult, p.agrees, p.musicArticleId, p.resultArticleId
            )
            is com.example.overdex.battle.custody.StatChangeObserved -> ArchivedStatChangeObserved(
                p.affectedSide?.name, p.stat, p.direction, p.stages, p.moveName, p.soundArticleId, p.basis
            )
            is OutOfBattleMenuWitnessed -> ArchivedOutOfBattleMenuWitnessed
            is VisualCaptureGapObserved -> ArchivedVisualCaptureGapObserved(p.durationNanos)
            is WitnessOperating -> ArchivedWitnessOperating(p.operating)
            is ActivePokemonTypesWitnessed -> ArchivedActivePokemonTypesWitnessed(
                side = p.side.name,
                types = p.types.map { it.name },
                similarity = p.similarity,
                basis = p.basis
            )
            is GetReadyWitnessed -> ArchivedGetReadyWitnessed
            is com.example.overdex.battle.custody.QteMoveTypeWitnessed ->
                ArchivedQteMoveTypeWitnessed(p.type.name, p.firstObservedAtNanos)
            is ChargeMoveUsedAnnounced -> ArchivedChargeMoveUsedAnnounced
            is DeviceMotionPulseMeasured -> ArchivedDeviceMotionPulseMeasured(
                durationNanos = p.durationNanos,
                peakLinearAccelerationMetersPerSecondSquared = p.peakLinearAccelerationMetersPerSecondSquared,
                rmsLinearAccelerationMetersPerSecondSquared = p.rmsLinearAccelerationMetersPerSecondSquared,
                sampleCount = p.sampleCount,
                sensorType = p.sensorType
            )
            is ChargeMoveQteVibrationPatternInferred -> ArchivedChargeMoveQteVibrationPatternInferred(
                side = p.side.name,
                pulseCount = p.pulseCount,
                windowNanos = p.windowNanos,
                basis = p.basis
            )
            is PlayerInactiveHpBarMeasured -> ArchivedPlayerInactiveHpBarMeasured(
                slot = p.slot,
                filledFraction = p.filledFraction
            )
            is PlayerBenchHpMeasured -> ArchivedPlayerBenchHpMeasured(
                screenSlot = p.screenSlot,
                teamSlot = p.teamSlot,
                speciesName = p.speciesName,
                speciesId = p.speciesId,
                ownedPokemonId = p.ownedPokemonId,
                cp = p.cp,
                filledFraction = p.filledFraction,
                spriteFingerprint = p.spriteFingerprint,
            )
            is PlayerPokeBallCountMeasured -> ArchivedPlayerPokeBallCountMeasured(
                visibleCount = p.visibleCount,
                maximumCount = p.maximumCount
            )
            is com.example.overdex.battle.custody.PlayerShieldCountMeasured -> ArchivedPlayerShieldCountMeasured(p.visibleCount, p.maximumCount)
            is OpponentBattleResourceCountMeasured -> ArchivedOpponentBattleResourceCountMeasured(
                resource = p.resource.name,
                visibleCount = p.visibleCount,
                maximumCount = p.maximumCount
            )
            is com.example.overdex.battle.custody.HpObservationPipelineMeasured -> ArchivedHpObservationPipelineMeasured(
                windowStartedAtNanos = p.windowStartedAtNanos,
                windowEndedAtNanos = p.windowEndedAtNanos,
                reason = p.reason,
                histogramUpperBoundsNanos = p.histogramUpperBoundsNanos,
                window = p.window,
                cumulative = p.cumulative,
                pendingSubmissions = p.pendingSubmissions,
                oldestPendingAgeNanos = p.oldestPendingAgeNanos,
                latestPublicationStreamId = p.latestPublicationStreamId,
                latestPublicationSequenceNumber = p.latestPublicationSequenceNumber,
            )
            is com.example.overdex.battle.custody.CompleteHpBarObserved -> ArchivedCompleteHpBarObserved(
                p.side.name, p.barLeft, p.barTop, p.barRight, p.barBottom,
                p.sourceWidth, p.sourceHeight, p.interiorColumns, p.liveColumns, p.damageColumns,
                p.status, p.candidateStartedAtNanos, p.appearanceStartedAtNanos,
                p.railBrightness, p.backgroundBrightness, p.backgroundMaskedColumns, p.unmaskedUncertainColumns,
                p.coherentDamageColor,
            )
            is ActiveHpBarMeasured -> ArchivedActiveHpBarMeasured(
                side = p.side.name,
                barLeft = p.barLeft,
                barTop = p.barTop,
                barRight = p.barRight,
                barBottom = p.barBottom,
                filledFraction = p.filledFraction,
                sourceWidth = p.sourceWidth,
                sourceHeight = p.sourceHeight,
                fillColor = p.fillColor
            )
            is ActiveHpBarMotionCadenceMeasured -> ArchivedActiveHpBarMotionCadenceMeasured(
                movingSide = p.movingSide.name,
                intervalNanos = p.intervalNanos,
                verticalExcursionPixels = p.verticalExcursionPixels,
                sampleCount = p.sampleCount
            )
            is ActiveHpBarDamageTickMeasured -> ArchivedActiveHpBarDamageTickMeasured(
                damagedSide = p.damagedSide.name,
                beforeFraction = p.beforeFraction,
                afterFraction = p.afterFraction,
                lostFraction = p.lostFraction
            )
            is com.example.overdex.battle.custody.PlayerChargeButtonFillHeightMeasured -> ArchivedPlayerChargeButtonFillHeightMeasured(
                slot = p.slot,
                status = p.status,
                centerX = p.centerX,
                centerY = p.centerY,
                radius = p.radius,
                separatorY = p.separatorY,
                fillHeightFraction = p.fillHeightFraction,
                pixelTolerance = p.pixelTolerance,
                cropLeft = p.cropLeft,
                cropTop = p.cropTop,
                cropWidth = p.cropWidth,
                cropHeight = p.cropHeight,
                sourceWidth = p.sourceWidth,
                sourceHeight = p.sourceHeight,
            )
            is PlayerChargeMoveEnergyFillIncreased -> ArchivedPlayerChargeMoveEnergyFillIncreased(
                beforeBySlot = p.beforeBySlot,
                afterBySlot = p.afterBySlot,
                changedSlots = p.changedSlots
            )
            is PlayerChargeMoveEnergyFillCadenceMeasured -> ArchivedPlayerChargeMoveEnergyFillCadenceMeasured(
                intervalNanos = p.intervalNanos,
                contributingSlots = p.contributingSlots
            )
            is ActiveHpBarBorderCadenceMeasured -> ArchivedActiveHpBarBorderCadenceMeasured(
                damagedBarSide = p.damagedBarSide.name,
                intervalNanos = p.intervalNanos,
                peakColorDistance = p.peakColorDistance,
                sampleCount = p.sampleCount,
                peakOrangeFraction = p.peakOrangeFraction,
                baselineWhiteFraction = p.baselineWhiteFraction
            )
            is ActiveHpBarBorderPulseObserved -> ArchivedActiveHpBarBorderPulseObserved(
                damagedBarSide = p.damagedBarSide.name,
                peakColorDistance = p.peakColorDistance,
                sampleCount = p.sampleCount,
                peakOrangeFraction = p.peakOrangeFraction,
                baselineWhiteFraction = p.baselineWhiteFraction
            )
            is HpBarBorderPulse -> ArchivedHpBarBorderPulse(
                barSide = p.barSide.name,
                status = p.status.name,
                peakColorDistance = p.peakColorDistance,
                sampleCount = p.sampleCount,
                peakOrangeFraction = p.peakOrangeFraction,
                baselineWhiteFraction = p.baselineWhiteFraction
            )
            is FastMoveRecipientVisualArtifactMeasured -> ArchivedFastMoveRecipientVisualArtifactMeasured(
                damagedSide = p.damagedSide.name,
                changedPixelFraction = p.changedPixelFraction,
                meanColorDistance = p.meanColorDistance,
                meanRed = p.meanRed,
                meanGreen = p.meanGreen,
                meanBlue = p.meanBlue,
                centroidX = p.centroidX,
                centroidY = p.centroidY,
                changedSampleCount = p.changedSampleCount
            )
            is FastMoveRecipientVisualCadenceMeasured -> ArchivedFastMoveRecipientVisualCadenceMeasured(
                damagedSide = p.damagedSide.name,
                intervalNanos = p.intervalNanos
            )
            is FastMoveUseObserved -> ArchivedFastMoveUseObserved(
                useId = p.useId,
                attackingSide = p.attackingSide.name,
                damagedSide = p.damagedSide.name,
                appearanceId = p.appearanceId,
                attackerSpeciesName = p.attackerSpeciesName,
                evidenceKinds = p.evidenceKinds,
                basis = p.basis
            )
            is FastMoveEffectivenessWitnessed -> ArchivedFastMoveEffectivenessWitnessed(
                effectiveness = p.effectiveness.name,
                damagedSide = p.damagedSide?.name,
                recognizedText = p.recognizedText
            )
            is FastMoveIdentified -> ArchivedFastMoveIdentified(
                side = p.side.name,
                speciesName = p.speciesName,
                moveName = p.moveName,
                moveDurationNanos = p.moveDurationNanos,
                observedMedianIntervalNanos = p.observedMedianIntervalNanos,
                cadenceSampleCount = p.cadenceSampleCount,
                basis = p.basis
            )
            is FastMoveEnergyDerived -> ArchivedFastMoveEnergyDerived(
                side = p.side.name,
                moveName = p.moveName,
                observedCompletedUses = p.observedCompletedUses,
                energyPerUse = p.energyPerUse,
                totalEnergyGenerated = p.totalEnergyGenerated,
                basis = p.basis
            )
            is ChargedMoveEnergySpent -> ArchivedChargedMoveEnergySpent(
                side = p.side.name,
                speciesName = p.speciesName,
                moveName = p.moveName,
                energyCost = p.energyCost,
                basis = p.basis
            )
            is FastMoveSoundMeasured -> ArchivedFastMoveSoundMeasured(
                audible = p.audible,
                onsetOffsetNanos = p.onsetOffsetNanos,
                soundDurationNanos = p.soundDurationNanos,
                spectralCentroidHz = p.spectralCentroidHz,
                peakAmplitude = p.peakAmplitude,
                attackingSide = p.attackingSide?.name,
                soundOnsetMonotonicNanos = p.soundOnsetMonotonicNanos,
                cueAttackingSide = p.cueAttackingSide?.name,
                analysisVersion = p.analysisVersion,
                referenceMatchAccepted = p.referenceMatchAccepted,
                referenceCandidates = p.referenceCandidates.map {
                    ArchivedFastMoveSoundCandidate(it.moveName, it.referenceSha256, it.similarity,
                        it.changingSimilarity, it.matchingOffsetNanos, it.referenceOffsetNanos, it.matchedDurationNanos)
                },
                referenceSearchScopes = p.referenceSearchScopes.map {
                    ArchivedFastMoveSoundSearchScope(it.side.name, it.speciesName, it.moveNames, it.contextArticleIds)
                },
            )
            is PlayerInactiveSpeciesSpriteFingerprintMeasured -> ArchivedPlayerInactiveSpeciesSpriteFingerprintMeasured(
                slot = p.slot,
                fingerprint = p.fingerprint,
                sampleLeft = p.sampleLeft,
                sampleTop = p.sampleTop,
                sampleRight = p.sampleRight,
                sampleBottom = p.sampleBottom
            )
            is MatchStarted -> ArchivedMatchStarted
            is MatchEnded -> ArchivedMatchEnded(p.result.name)
            else -> throw IllegalArgumentException("Unsupported TestimonyPayload type: ${p::class.java.name}")
        }

        return ArchivedRealityArticle(
            articleId = article.id.value,
            matchId = mId.value,
            perceivedAt = article.perceivedAt,
            recordedAt = article.recordedAt,
            sourceId = article.sourceId.id,
            payload = archivedPayload,
            predecessorIds = article.predecessorIds.map { it.value },
            confidence = article.confidence,
            sequenceNumber = article.sequenceNumber,
            evidenceReferences = article.evidenceReferences,
            monotonicTimeNanos = article.monotonicTimeNanos
        )
    }

    fun createArchive(matchId: MatchId, articles: List<RealityArticle>): MatchArchive {
        articles.forEach { article ->
            if (article.matchId != matchId) {
                throw IllegalArgumentException("RealityArticle ${article.id.value} matchId (${article.matchId}) does not match requested matchId ($matchId)")
            }
        }

        val archivedArticles = articles.map { map(it) }
        return MatchArchive(
            schemaVersion = 1,
            matchId = matchId.value,
            articles = archivedArticles
        )
    }
}
