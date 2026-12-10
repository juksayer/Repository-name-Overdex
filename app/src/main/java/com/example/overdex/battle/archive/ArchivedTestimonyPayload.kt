package com.example.overdex.battle.archive

import com.example.overdex.battle.custody.ResultTransitionFadeSample
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A sealed, serializable archive payload hierarchy.
 */
@Serializable
sealed interface ArchivedTestimonyPayload

@Serializable
@SerialName("player_charge_button_touch_witnessed")
data class ArchivedPlayerChargeButtonTouchWitnessed(
    val slot: Int, val x: Float, val y: Float,
    val displayWidth: Int, val displayHeight: Int, val rawText: String,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("player_charge_move_label_read")
data class ArchivedPlayerChargeMoveLabelRead(val slot: Int, val text: String, val basis: String = "OCR") : ArchivedTestimonyPayload

@Serializable
@SerialName("player_charged_move_effectiveness_observed")
data class ArchivedPlayerChargedMoveEffectivenessObserved(
    val slot: Int, val effectiveness: String, val recognizedText: String, val basis: String = "OCR",
) : ArchivedTestimonyPayload

@Serializable
@SerialName("player_battle_information_checked")
data class ArchivedPlayerBattleInformationChecked(
    val speciesName: String, val field: String, val configuredValue: String?,
    val observedValue: String, val status: String, val basis: String,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("raw_text")
data class ArchivedRawText(
    val value: String,
    val ocr: com.example.overdex.model.observation.OcrTextEvidence? = null,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("match_outcome_label_witnessed")
data class ArchivedMatchOutcomeLabelWitnessed(
    val result: String,
    val rawText: String,
    val basis: String,
    val ocr: com.example.overdex.model.observation.OcrTextEvidence,
    val supportingFrameCount: Int,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("result_transition_visual_observed")
data class ArchivedResultTransitionVisualObserved(
    val lastLitAtNanos: Long,
    val blackoutAtNanos: Long,
    val lastBlackAtNanos: Long,
    val fieldReturnAtNanos: Long,
    val fadeStartNanos: Long? = null,
    val fadeSamples: List<ResultTransitionFadeSample> = emptyList(),
) : ArchivedTestimonyPayload

@Serializable
@SerialName("raw_int")
data class ArchivedRawInt(
    val value: Int
) : ArchivedTestimonyPayload

@Serializable
@SerialName("match_record_started")
data object ArchivedMatchRecordStarted : ArchivedTestimonyPayload

@Serializable
@SerialName("battle_overlay_opened")
data class ArchivedBattleOverlayOpened(val reason: String) : ArchivedTestimonyPayload

@Serializable @SerialName("team_select_scan_started_by_user") data object ArchivedTeamSelectScanStartedByUser : ArchivedTestimonyPayload
@Serializable @SerialName("screen_ignored_by_user") data object ArchivedScreenIgnoredByUser : ArchivedTestimonyPayload
@Serializable @SerialName("observation_restarted_by_user") data object ArchivedObservationRestartedByUser : ArchivedTestimonyPayload
@Serializable @SerialName("observation_session_stopped_by_user") data object ArchivedObservationSessionStoppedByUser : ArchivedTestimonyPayload

@Serializable
@SerialName("vs_screen_witnessed")
data object ArchivedVsScreenWitnessed : ArchivedTestimonyPayload

@Serializable
@SerialName("attack_incoming")
data object ArchivedAttackIncoming : ArchivedTestimonyPayload

@Serializable
@SerialName("battle_decision_timer_observed")
data class ArchivedBattleDecisionTimerObserved(
    val secondsRemaining: Int?,
    val rawText: String,
    val basis: String,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("pokemon_identified")
data class ArchivedPokemonIdentified(
    val species: String
) : ArchivedTestimonyPayload

@Serializable
@SerialName("active_pokemon_species_witnessed")
data class ArchivedActivePokemonSpeciesWitnessed(
    val side: String,
    val speciesName: String,
    val speciesId: Int? = null,
    val ocrText: String? = null,
    val ocrMatchBasis: String? = null,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("player_active_identity_resolved")
data class ArchivedPlayerActiveIdentityResolved(
    val observedSpeciesName: String,
    val speciesName: String,
    val speciesId: Int?,
    val teamSlot: Int?,
    val appearanceStartedAtNanos: Long,
    val basis: String,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("active_pokemon_fainted_witnessed")
data class ArchivedActivePokemonFaintedWitnessed(
    val side: String,
    val speciesName: String? = null,
    val speciesId: Int? = null,
    val basis: String
) : ArchivedTestimonyPayload

@Serializable @SerialName("forced_replacement_prompt_witnessed")
data class ArchivedForcedReplacementPromptWitnessed(
    val rawText: String,
    val basis: String,
    val ocr: com.example.overdex.model.observation.OcrTextEvidence,
) : ArchivedTestimonyPayload

@Serializable @SerialName("terminal_visual_sequence_captured")
data class ArchivedTerminalVisualSequenceCaptured(
    val side: String,
    val trigger: String,
    val sourceStartedAtNanos: Long,
    val sourceEndedAtNanos: Long,
    val frameCount: Int,
) : ArchivedTestimonyPayload

@Serializable @SerialName("terminal_particle_observations")
data class ArchivedTerminalParticleObservations(
    val requestedRecipient: String,
    val phaseAtNanos: Long,
    val sourceDeadlineNanos: Long,
    val samples: List<com.example.overdex.battle.custody.TerminalParticleSample>,
    val ended: Boolean,
    val totalSamples: Int,
) : ArchivedTestimonyPayload

@Serializable @SerialName("team_select_party") data object ArchivedTeamSelectPartyWitnessed : ArchivedTestimonyPayload
@Serializable @SerialName("team_select_league") data class ArchivedTeamSelectLeagueWitnessed(val league: String, val basis: String) : ArchivedTestimonyPayload
@Serializable @SerialName("player_team_roster_slot") data class ArchivedPlayerTeamRosterSlotWitnessed(
    val slot: Int,
    val speciesName: String,
    val speciesId: Int? = null,
    val spriteVariant: String? = null,
    val distinctFormMargin: Float? = null,
) : ArchivedTestimonyPayload
@Serializable @SerialName("player_team_roster_confirmation") data class ArchivedPlayerTeamRosterConfirmation(val confirmed: Boolean, val speciesBySlot: List<String?>) : ArchivedTestimonyPayload
@Serializable
@SerialName("player_team_slot_configured")
data class ArchivedPlayerTeamSlotConfigured(
    val slot: Int,
    val speciesName: String,
    val speciesId: Int,
    val fastMoveName: String,
    val chargedMoveNames: List<String>,
    val ownedPokemon: com.example.overdex.battle.team.OwnedPokemonBattleSnapshot? = null,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("supporting_match_start")
data class ArchivedSupportingMatchStart(
    val frameIndex: Int,
    val upperColorfulPixelFraction: Float,
    val lowerColorfulPixelFraction: Float,
    val basis: String
) : ArchivedTestimonyPayload

@Serializable
@SerialName("countdown_glyph_witnessed")
data class ArchivedCountdownGlyphWitnessed(
    val glyph: String,
    val similarity: Float,
    val frameIndex: Int,
    val cropName: String? = null,
    val sourceWidth: Int? = null,
    val sourceHeight: Int? = null,
    val cropLeft: Int? = null,
    val cropTop: Int? = null,
    val cropRight: Int? = null,
    val cropBottom: Int? = null,
    val basis: String
) : ArchivedTestimonyPayload

@Serializable
@SerialName("crop_captured")
data class ArchivedCropCaptured(
    val artifactPath: String,
    val sha256: String,
    val byteCount: Long,
    val mediaType: String,
    val cropName: String,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val cropLeft: Int,
    val cropTop: Int,
    val cropRight: Int,
    val cropBottom: Int,
    val overlayBounds: com.example.overdex.model.observation.OcrBox? = null,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val statusBarRows: Int = 0,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val nativeTeamBadgePresent: Boolean? = null,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("audio_captured")
data class ArchivedAudioCaptured(
    val artifactPath: String,
    val sha256: String,
    val byteCount: Long,
    val mediaType: String,
    val sampleRateHz: Int,
    val channelCount: Int,
    val durationNanos: Long,
    val cueKind: String,
    val captureSource: String = "MICROPHONE",
    val peakAmplitude: Float? = null
) : ArchivedTestimonyPayload

@Serializable @SerialName("stat_change_sound_measured")
data class ArchivedStatChangeSoundMeasured(
    val cue: String, val referenceSha256: String, val similarity: Float,
    val runnerUpSimilarity: Float, val durationNanos: Long,
) : ArchivedTestimonyPayload

@Serializable @SerialName("match_result_music_measured")
data class ArchivedMatchResultMusicMeasured(
    val theme: String, val referenceSha256: String,
    val similarity: Float, val runnerUpSimilarity: Float,
    val referenceOffsetNanos: Long, val durationNanos: Long, val confirmingWindows: Int = 2,
    val followingWindowSimilarity: Float? = null, val followingWindowRunnerUpSimilarity: Float? = null,
) : ArchivedTestimonyPayload

@Serializable @SerialName("match_result_music_compared")
data class ArchivedMatchResultMusicCompared(
    val musicTheme: String, val recordedResult: String, val agrees: Boolean,
    val musicArticleId: String, val resultArticleId: String,
) : ArchivedTestimonyPayload

@Serializable @SerialName("stat_change_observed")
data class ArchivedStatChangeObserved(
    val affectedSide: String?, val stat: String, val direction: Int,
    val stages: Int?, val moveName: String?, val soundArticleId: String, val basis: String,
) : ArchivedTestimonyPayload

@Serializable @SerialName("stat_change_sound_checked")
data class ArchivedStatChangeSoundChecked(
    val status: String, val candidateCue: String? = null,
    val similarity: Float? = null, val runnerUpSimilarity: Float? = null,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("witness_operating")
data class ArchivedWitnessOperating(
    val operating: Boolean
) : ArchivedTestimonyPayload

@Serializable
@SerialName("active_pokemon_types_witnessed")
data class ArchivedActivePokemonTypesWitnessed(
    val side: String,
    val types: List<String>,
    val similarity: Float,
    val basis: String
) : ArchivedTestimonyPayload

@Serializable @SerialName("get_ready_witnessed") data object ArchivedGetReadyWitnessed : ArchivedTestimonyPayload
@Serializable @SerialName("qte_move_type_witnessed")
data class ArchivedQteMoveTypeWitnessed(val type: String, val firstObservedAtNanos: Long) : ArchivedTestimonyPayload
@Serializable @SerialName("charge_move_used_announced") data object ArchivedChargeMoveUsedAnnounced : ArchivedTestimonyPayload

@Serializable
@SerialName("device_motion_pulse_measured")
data class ArchivedDeviceMotionPulseMeasured(
    val durationNanos: Long,
    val peakLinearAccelerationMetersPerSecondSquared: Float,
    val rmsLinearAccelerationMetersPerSecondSquared: Float,
    val sampleCount: Int,
    val sensorType: String
) : ArchivedTestimonyPayload

@Serializable
@SerialName("charge_move_qte_vibration_pattern_inferred")
data class ArchivedChargeMoveQteVibrationPatternInferred(
    val side: String,
    val pulseCount: Int,
    val windowNanos: Long,
    val basis: String
) : ArchivedTestimonyPayload

@Serializable
@SerialName("player_inactive_hp_bar_measured")
data class ArchivedPlayerInactiveHpBarMeasured(
    val slot: Int,
    val filledFraction: Float
) : ArchivedTestimonyPayload

@Serializable
@SerialName("player_bench_hp_measured")
data class ArchivedPlayerBenchHpMeasured(
    val screenSlot: Int,
    val teamSlot: Int,
    val speciesName: String,
    val speciesId: Int,
    val ownedPokemonId: String,
    val cp: Int,
    val filledFraction: Float,
    val spriteFingerprint: String? = null,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("player_poke_ball_count_measured")
data class ArchivedPlayerPokeBallCountMeasured(
    val visibleCount: Int,
    val maximumCount: Int
) : ArchivedTestimonyPayload

@Serializable
@SerialName("player_shield_count_measured")
data class ArchivedPlayerShieldCountMeasured(val visibleCount: Int, val maximumCount: Int = 2) : ArchivedTestimonyPayload

@Serializable
@SerialName("opponent_battle_resource_count_measured")
data class ArchivedOpponentBattleResourceCountMeasured(
    val resource: String,
    val visibleCount: Int,
    val maximumCount: Int
) : ArchivedTestimonyPayload

/** Shared immutable measurement statistics are serializable; only the transport envelope differs. */
@Serializable
@SerialName("hp_observation_pipeline_measured")
data class ArchivedHpObservationPipelineMeasured(
    val windowStartedAtNanos: Long,
    val windowEndedAtNanos: Long,
    val reason: String,
    val histogramUpperBoundsNanos: List<Long>,
    val window: com.example.overdex.battle.custody.HpPipelineStatistics,
    val cumulative: com.example.overdex.battle.custody.HpPipelineStatistics,
    val pendingSubmissions: Int,
    val oldestPendingAgeNanos: Long?,
    val latestPublicationStreamId: Long?,
    val latestPublicationSequenceNumber: Long?,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("complete_hp_bar_observed")
data class ArchivedCompleteHpBarObserved(
    val side: String,
    val barLeft: Int, val barTop: Int, val barRight: Int, val barBottom: Int,
    val sourceWidth: Int, val sourceHeight: Int,
    val interiorColumns: Int, val liveColumns: Int, val damageColumns: Int,
    val status: String, val candidateStartedAtNanos: Long?,
    val appearanceStartedAtNanos: Long?,
    val railBrightness: Float, val backgroundBrightness: Float?,
    val backgroundMaskedColumns: Int = 0,
    val unmaskedUncertainColumns: Int? = null,
    val coherentDamageColor: Boolean? = null,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("active_hp_bar_measured")
data class ArchivedActiveHpBarMeasured(
    val side: String,
    val barLeft: Int,
    val barTop: Int,
    val barRight: Int,
    val barBottom: Int,
    val filledFraction: Float,
    // Present for source-frame coordinates; absent in older crop-relative measurements.
    val sourceWidth: Int? = null,
    val sourceHeight: Int? = null,
    /** Actual measured fill: GREEN, YELLOW, RED, or EMPTY; null when unavailable or not sampled. */
    val fillColor: String? = null
) : ArchivedTestimonyPayload

@Serializable
@SerialName("active_hp_bar_motion_cadence_measured")
data class ArchivedActiveHpBarMotionCadenceMeasured(
    val movingSide: String,
    val intervalNanos: Long,
    val verticalExcursionPixels: Float,
    val sampleCount: Int
) : ArchivedTestimonyPayload

@Serializable
@SerialName("active_hp_bar_damage_tick_measured")
data class ArchivedActiveHpBarDamageTickMeasured(
    val damagedSide: String,
    val beforeFraction: Float,
    val afterFraction: Float,
    val lostFraction: Float
) : ArchivedTestimonyPayload

@Serializable
@SerialName("player_charge_move_energy_fill_increased")
data class ArchivedPlayerChargeMoveEnergyFillIncreased(
    val beforeBySlot: List<Float>,
    val afterBySlot: List<Float>,
    val changedSlots: List<Int>
) : ArchivedTestimonyPayload

@Serializable
@SerialName("player_charge_move_energy_fill_cadence_measured")
data class ArchivedPlayerChargeMoveEnergyFillCadenceMeasured(
    val intervalNanos: Long,
    val contributingSlots: List<Int>
) : ArchivedTestimonyPayload

@Serializable
@SerialName("active_hp_bar_border_cadence_measured")
data class ArchivedActiveHpBarBorderCadenceMeasured(
    val damagedBarSide: String,
    val intervalNanos: Long,
    val peakColorDistance: Float,
    val sampleCount: Int,
    val peakOrangeFraction: Float? = null,
    val baselineWhiteFraction: Float? = null
) : ArchivedTestimonyPayload

@Serializable
@SerialName("active_hp_bar_border_pulse_observed")
data class ArchivedActiveHpBarBorderPulseObserved(
    val damagedBarSide: String,
    val peakColorDistance: Float,
    val sampleCount: Int,
    val peakOrangeFraction: Float? = null,
    val baselineWhiteFraction: Float? = null
) : ArchivedTestimonyPayload

@Serializable
@SerialName("hp_bar_border_pulse")
data class ArchivedHpBarBorderPulse(
    val barSide: String,
    val status: String,
    val peakColorDistance: Float? = null,
    val sampleCount: Int? = null,
    val peakOrangeFraction: Float? = null,
    val baselineWhiteFraction: Float? = null
) : ArchivedTestimonyPayload

@Serializable
@SerialName("fast_move_recipient_visual_artifact_measured")
data class ArchivedFastMoveRecipientVisualArtifactMeasured(
    val damagedSide: String,
    val changedPixelFraction: Float,
    val meanColorDistance: Float,
    val meanRed: Float,
    val meanGreen: Float,
    val meanBlue: Float,
    val centroidX: Float,
    val centroidY: Float,
    val changedSampleCount: Int
) : ArchivedTestimonyPayload

@Serializable
@SerialName("fast_move_recipient_visual_cadence_measured")
data class ArchivedFastMoveRecipientVisualCadenceMeasured(
    val damagedSide: String,
    val intervalNanos: Long
) : ArchivedTestimonyPayload

@Serializable
@SerialName("fast_move_use_observed")
data class ArchivedFastMoveUseObserved(
    val useId: String,
    val attackingSide: String,
    val damagedSide: String,
    val appearanceId: String? = null,
    val attackerSpeciesName: String? = null,
    val evidenceKinds: List<String>,
    val basis: String
) : ArchivedTestimonyPayload

@Serializable
@SerialName("fast_move_effectiveness_witnessed")
data class ArchivedFastMoveEffectivenessWitnessed(
    val effectiveness: String,
    val damagedSide: String? = null,
    val recognizedText: String
) : ArchivedTestimonyPayload

@Serializable
@SerialName("fast_move_identified")
data class ArchivedFastMoveIdentified(
    val side: String,
    val speciesName: String,
    val moveName: String,
    val moveDurationNanos: Long,
    val observedMedianIntervalNanos: Long? = null,
    val cadenceSampleCount: Int,
    val basis: String
) : ArchivedTestimonyPayload

@Serializable
@SerialName("fast_move_energy_derived")
data class ArchivedFastMoveEnergyDerived(
    val side: String,
    val moveName: String,
    val observedCompletedUses: Int,
    val energyPerUse: Int,
    val totalEnergyGenerated: Int,
    val basis: String
) : ArchivedTestimonyPayload

@Serializable
@SerialName("charged_move_energy_spent")
data class ArchivedChargedMoveEnergySpent(
    val side: String,
    val speciesName: String,
    val moveName: String,
    val energyCost: Int,
    val basis: String
) : ArchivedTestimonyPayload

@Serializable
@SerialName("fast_move_sound_measured")
data class ArchivedFastMoveSoundMeasured(
    val audible: Boolean,
    val onsetOffsetNanos: Long? = null,
    val soundDurationNanos: Long? = null,
    val spectralCentroidHz: Float? = null,
    val peakAmplitude: Float,
    val attackingSide: String? = null,
    val soundOnsetMonotonicNanos: Long? = null,
    val cueAttackingSide: String? = null,
    val analysisVersion: String? = null,
    val referenceCandidates: List<ArchivedFastMoveSoundCandidate> = emptyList(),
    val referenceMatchAccepted: Boolean = false,
    val referenceSearchScopes: List<ArchivedFastMoveSoundSearchScope> = emptyList(),
) : ArchivedTestimonyPayload

@Serializable
data class ArchivedFastMoveSoundSearchScope(
    val side: String,
    val speciesName: String,
    val moveNames: List<String>,
    val contextArticleIds: List<String> = emptyList(),
)

@Serializable
data class ArchivedFastMoveSoundCandidate(
    val moveName: String,
    val referenceSha256: String,
    val similarity: Float,
    val changingSimilarity: Float,
    val matchingOffsetNanos: Long,
    val referenceOffsetNanos: Long,
    val matchedDurationNanos: Long,
)

@Serializable
@SerialName("player_inactive_species_sprite_fingerprint_measured")
data class ArchivedPlayerInactiveSpeciesSpriteFingerprintMeasured(
    val slot: Int,
    val fingerprint: String,
    val sampleLeft: Int,
    val sampleTop: Int,
    val sampleRight: Int,
    val sampleBottom: Int
) : ArchivedTestimonyPayload

@Serializable
@SerialName("match_started")
data object ArchivedMatchStarted : ArchivedTestimonyPayload

@Serializable
@SerialName("match_ended")
data class ArchivedMatchEnded(val result: String) : ArchivedTestimonyPayload

@Serializable @SerialName("battle_cry_candidates_measured")
data class ArchivedBattleCryCandidatesMeasured(
    val cueKind: String,
    val candidates: List<ArchivedBattleCryCandidateMeasurement>
) : ArchivedTestimonyPayload
@Serializable data class ArchivedBattleCryCandidateMeasurement(val speciesId: Int, val referenceSha256: String, val similarity: Float)

@Serializable @SerialName("visual_capture_gap") data class ArchivedVisualCaptureGapObserved(val durationNanos: Long) : ArchivedTestimonyPayload
@Serializable @SerialName("out_of_battle_menu") data object ArchivedOutOfBattleMenuWitnessed : ArchivedTestimonyPayload

@Serializable
@SerialName("species_check_measured")
data class ArchivedSpeciesCheckMeasured(
    val side: String, val windowId: Long, val status: String, val reason: String,
    val triggerMonotonicNanos: Long, val elapsedNanos: Long, val targetNanos: Long,
    val speciesName: String? = null
) : ArchivedTestimonyPayload

@Serializable
@SerialName("audio_input_status")
data class ArchivedAudioInputStatus(
    val captureSource: String, val state: String,
    val sampleRateHz: Int? = null, val channelCount: Int? = null,
) : ArchivedTestimonyPayload

@Serializable
@SerialName("player_charge_button_fill_height_measured")
data class ArchivedPlayerChargeButtonFillHeightMeasured(
    val slot: Int,
    val status: String,
    val centerX: Int?,
    val centerY: Int?,
    val radius: Int?,
    val separatorY: Float?,
    val fillHeightFraction: Float?,
    val pixelTolerance: Float,
    val cropLeft: Int,
    val cropTop: Int,
    val cropWidth: Int,
    val cropHeight: Int,
    val sourceWidth: Int,
    val sourceHeight: Int
) : ArchivedTestimonyPayload

@Serializable @SerialName("battle_cry_localized")
data class ArchivedBattleCryLocalized(
    val speciesId: Int,
    val referenceSha256: String,
    val correlation: Float,
    val durationNanos: Long,
    val analysisVersion: String,
) : ArchivedTestimonyPayload

@Serializable @SerialName("repeat_cry_departure_candidate")
data class ArchivedRepeatCryDepartureCandidate(
    val speciesId: Int,
    val side: String?,
    val possibleAppearanceIds: List<String>,
    val cryOccurrenceIds: List<String>,
) : ArchivedTestimonyPayload

@Serializable @SerialName("departure_fast_move_sound_measured")
data class ArchivedDepartureFastMoveSoundMeasured(
    val moveName: String,
    val referenceSha256: String,
    val excerptAtNanos: Long,
    val fragments: List<ArchivedDepartureSoundFragment>,
) : ArchivedTestimonyPayload

@Serializable
data class ArchivedDepartureSoundFragment(
    val queryOffsetNanos: Long, val referenceOffsetNanos: Long,
    val durationNanos: Long, val correlation: Float,
)

/** Append-only credit revisions all refer to the same original faint. */
@Serializable @SerialName("finishing_hit_credited")
data class ArchivedFinishingHitCredited(
    val faintArticleId: String,
    val attackingSide: String, val attackerSpeciesName: String,
    val damagedSide: String, val recipientSpeciesName: String,
    val moveName: String, val moveKind: String, val moveArticleId: String, val basis: String,
    val moveSourceAtNanos: Long, val landingAtNanos: Long,
    val cryArticleId: String? = null, val valid: Boolean = true,
) : ArchivedTestimonyPayload
