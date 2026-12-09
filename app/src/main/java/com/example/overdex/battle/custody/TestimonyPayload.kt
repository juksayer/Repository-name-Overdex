package com.example.overdex.battle.custody

import com.example.overdex.battle.observation.BattleCropProvenance
import com.example.overdex.battle.artifact.CropArtifactReference
import com.example.overdex.battle.artifact.AudioArtifactReference
import com.example.overdex.model.BattleResult
import com.example.overdex.model.PokemonType

/**
 * A domain-neutral container for what a Witness experiences.
 * 
 * TestimonyPayload is explicitly decoupled from the phenomenon being observed.
 * It exists only to carry data from a Witness into Custody without forcing the
 * Custody layer to understand or interpret the sensing technology used.
 */
interface TestimonyPayload

/**
 * The common vocabulary used by a Witness to report the state of its aperture.
 *
 * A Witness is the operator. The payload names the bounded signal it can sense
 * and reports only whether that signal is present, absent, or unavailable.
 * Meaning and battle-event inference remain downstream of the Timeline.
 */
enum class ApertureStatus { PRESENT, ABSENT, UNAVAILABLE }

interface ApertureOutput : TestimonyPayload {
    val status: ApertureStatus
}

/**
 * A simple, neutral implementation of [TestimonyPayload] used for generic data.
 */
data class RawTestimony(
    val data: Any,
    /** Original reading, crop-local geometry and filtering decisions, when measured. */
    val ocr: com.example.overdex.model.observation.OcrTextEvidence? = null,
) : TestimonyPayload

/** A glyph observed during the player's bounded Get Ready episode. */
data class QteMoveTypeWitnessed(val type: PokemonType, val firstObservedAtNanos: Long) : TestimonyPayload

/** Accepted result-label interpretation; the original OCR remains unchanged and independently cited. */
data class MatchOutcomeLabelWitnessed(
    val result: BattleResult,
    val rawText: String,
    val basis: String,
    val ocr: com.example.overdex.model.observation.OcrTextEvidence,
    val supportingFrameCount: Int,
) : TestimonyPayload {
    init {
        require(result == BattleResult.WIN || result == BattleResult.LOSS)
        require(supportingFrameCount >= 1)
    }
}

/**
 * Droidball began preserving the record for a possible battle. This precedes
 * GO, which independently establishes the live battle and its match clock.
 */
data object MatchRecordStarted : TestimonyPayload

/** Droidball's presentation opened, independently timestamped from battle state. */
data class BattleOverlayOpened(val reason: BattleOverlayOpenReason) : TestimonyPayload
enum class BattleOverlayOpenReason { VS_SCREEN, COUNTDOWN_GLYPH, BATTLE_WITNESS, USER_REQUEST }

/** The user armed Team Select interpretation while leaving projection capture available. */
data object TeamSelectScanStartedByUser : TestimonyPayload

/** The user deliberately suspended screen interpretation without ending the field session. */
data object ScreenIgnoredByUser : TestimonyPayload

/** The user cleared incomplete interpretation state and began another pre-battle attempt. */
data object ObservationRestartedByUser : TestimonyPayload

/** The user explicitly ended the current Droidball field session. */
data object ObservationSessionStoppedByUser : TestimonyPayload

/** The central VS screen was seen in the preserved pre-battle crop. */
data object VsScreenWitnessed : TestimonyPayload

/**
 * Testimony representing the "Attack Incoming!" phenomenon.
 */
data object AttackIncoming : TestimonyPayload

/** The numeric timer between team badges; null records the dial's disappearance. */
data class BattleDecisionTimerObserved(
    val secondsRemaining: Int?,
    val rawText: String,
    val basis: String,
) : TestimonyPayload

/**
 * Testimony representing an identified Pokémon species.
 * 
 * @property species The name of the Pokémon as recognized by the Witness.
 */
data class PokemonIdentified(val species: String) : TestimonyPayload

/**
 * Testimony supporting Match Start derived from trainer inactive timer overlay clearance.
 */
data class SupportingMatchStart(
    val frameIndex: Int,
    val upperColorfulPixelFraction: Float,
    val lowerColorfulPixelFraction: Float,
    val basis: String = "TRAINER_INACTIVE_TIMER_OVERLAY_CLEARANCE"
) : TestimonyPayload

/**
 * Testimony that the countdown template matcher accepted a glyph in the countdown crop.
 *
 * This preserves the matcher output. It does not itself assert a match lifecycle state.
 */
data class CountdownGlyphWitnessed(
    val glyph: String,
    val similarity: Float,
    val frameIndex: Int,
    val cropProvenance: BattleCropProvenance? = null,
    val basis: String = "COUNTDOWN_GLYPH_TEMPLATE_MATCH"
) : TestimonyPayload

/** A durably written crop artifact, before any recognizer interprets it. */
data class CropCaptured(
    val artifact: CropArtifactReference,
    val cropProvenance: BattleCropProvenance,
    /** Capture-time HUD bounds in crop pixels; null when absent or unavailable in legacy records. */
    val overlayBounds: com.example.overdex.model.observation.OcrBox? = cropProvenance.hudBounds,
    /** Same-side native team badge measured beside an active name, null when unmeasured. */
    val nativeTeamBadgePresent: Boolean? = null,
) : TestimonyPayload

/** A durably preserved microphone snippet, before cry recognition or interpretation. */
data class AudioCaptured(
    val artifact: AudioArtifactReference,
    val sampleRateHz: Int,
    val channelCount: Int,
    val durationNanos: Long,
    val cueKind: String,
    val captureSource: String = "MICROPHONE",
    val peakAmplitude: Float? = null
) : TestimonyPayload {
    init {
        require(sampleRateHz > 0)
        require(channelCount > 0)
        require(durationNanos > 0)
    }
}

/** A matched sound alone reports a stat and direction, never its recipient or stage count. */
data class StatChangeSoundMeasured(
    val cue: String, val referenceSha256: String, val similarity: Float,
    val runnerUpSimilarity: Float, val durationNanos: Long,
) : TestimonyPayload

/** A checked window or explicit capture failure; a candidate is never proof of a stat change. */
data class StatChangeSoundChecked(
    val status: String, val candidateCue: String? = null,
    val similarity: Float? = null, val runnerUpSimilarity: Float? = null,
) : TestimonyPayload

/** Sound occurrence plus a compatible, side-attributed charged move and reference effect. */
data class StatChangeObserved(
    val affectedSide: ActivePokemonSide?, val stat: String, val direction: Int,
    val stages: Int?, val moveName: String?, val soundArticleId: String,
    val basis: String = "AUDIO_CUE_AND_NAMED_CHARGED_MOVE",
) : TestimonyPayload

/**
 * An immutable report that a named witness began or ceased operating.
 *
 * The article source identifies the witness. This is coverage evidence, not
 * evidence that the witness observed any particular battle phenomenon.
 */
data class WitnessOperating(
    val operating: Boolean
) : TestimonyPayload

/** The side whose active Pokémon type icons were witnessed. */
enum class ActivePokemonSide { PLAYER, OPPONENT }

/** A side-attributed active species result, derived from one preserved species crop. */
data class ActivePokemonSpeciesWitnessed(
    val side: ActivePokemonSide,
    val speciesName: String,
    val speciesId: Int? = null,
    /** OCR input and repair rule; null for older articles and non-OCR witnesses. */
    val ocrText: String? = null,
    val ocrMatchBasis: String? = null,
    /** Present only in the downstream identity projection, never supplied by OCR. */
    val playerTeamSlot: Int? = null,
    val appearanceStartedAtNanos: Long? = null,
) : TestimonyPayload

/** Joins a player appearance to its roster without replacing the original badge/cry testimony. */
data class PlayerActiveIdentityResolved(
    val observedSpeciesName: String,
    val speciesName: String,
    val speciesId: Int?,
    val teamSlot: Int?,
    val appearanceStartedAtNanos: Long,
    val basis: String,
) : TestimonyPayload

/** A stable opponent Poké Ball count decrease established that the active opponent fainted. */
data class ActivePokemonFaintedWitnessed(
    val side: ActivePokemonSide,
    val speciesName: String? = null,
    val speciesId: Int? = null,
    val basis: String = "OPPONENT_POKE_BALL_COUNT_DECREASE"
) : TestimonyPayload

/** Literal forced-replacement text; this observation alone does not identify a fainted Pokémon. */
data class ForcedReplacementPromptWitnessed(
    val rawText: String,
    val basis: String,
    val ocr: com.example.overdex.model.observation.OcrTextEvidence,
) : TestimonyPayload

/** A bounded raw visual sequence. It asserts neither disappearance, shrink, nor knockout. */
data class TerminalVisualSequenceCaptured(
    val side: ActivePokemonSide,
    val trigger: String,
    val sourceStartedAtNanos: Long,
    val sourceEndedAtNanos: Long,
    val frameCount: Int,
) : TestimonyPayload {
    init {
        require(sourceStartedAtNanos >= 0 && sourceEndedAtNanos >= sourceStartedAtNanos)
        // Ordinary windows retain at most30 attempts; the longer QTE budget
        // permits34 at250ms cadence without extending its source deadline.
        require(frameCount in 1..34)
    }
}

/** The pre-GO Pokémon GO Team Select surface was accepted from independent league signals. */
data object TeamSelectPartyWitnessed : TestimonyPayload

/** The large Team Select shield identified the battle's standard league. */
data class TeamSelectLeagueWitnessed(
    val league: String,
    val basis: String = "LEAGUE_SHIELD_COLOR_PATTERN"
) : TestimonyPayload

/** One Player-selected Team Select card, preserving its left-to-right roster slot. */
data class PlayerTeamRosterSlotWitnessed(
    val slot: Int,
    val speciesName: String,
    val speciesId: Int? = null,
    val spriteVariant: String? = null,
    val distinctFormMargin: Float? = null,
) : TestimonyPayload {
    init { require(slot in 1..3) }
}

/** User response to the Team Select roster inferred from visual testimony. */
data class PlayerTeamRosterConfirmation(
    val confirmed: Boolean,
    val speciesBySlot: List<String?>
) : TestimonyPayload {
    init { require(speciesBySlot.size == 3) }
}

/**
 * One player team slot deliberately configured in Overdex before capture.
 * This is reference input recorded with the Match, separate from visual testimony.
 */
data class PlayerTeamSlotConfigured(
    val slot: Int,
    val speciesName: String,
    val speciesId: Int,
    val fastMoveName: String,
    val chargedMoveNames: List<String>,
    val ownedPokemon: com.example.overdex.battle.team.OwnedPokemonBattleSnapshot? = null,
) : TestimonyPayload {
    init {
        require(slot in 1..3)
        require(speciesName.isNotBlank())
        require(fastMoveName.isNotBlank())
        require(chargedMoveNames.size in 1..2)
    }
}

/**
 * One active-type-icon witness result from one preserved Pokémon GO crop.
 *
 * This identifies the visible type-icon classification only. It neither
 * identifies the Pokémon nor replaces the cited crop artifact.
 */
data class ActivePokemonTypesWitnessed(
    val side: ActivePokemonSide,
    val types: List<PokemonType>,
    val similarity: Float,
    val basis: String = "POKEMON_GO_TYPE_ICON_REFERENCE_MATCH"
) : TestimonyPayload {
    init {
        require(types.size in 1..2) { "An active Pokémon has one or two visible types." }
        require(types.distinct().size == types.size) { "Visible active types must be distinct." }
        require(similarity in 0f..1f) { "Similarity must be normalized." }
    }
}

data object GetReadyWitnessed : TestimonyPayload
data object ChargeMoveUsedAnnounced : TestimonyPayload

/** One short vibration-like motion pulse measured by the device sensor. */
data class DeviceMotionPulseMeasured(
    val durationNanos: Long,
    val peakLinearAccelerationMetersPerSecondSquared: Float,
    val rmsLinearAccelerationMetersPerSecondSquared: Float,
    val sampleCount: Int,
    val sensorType: String = "LINEAR_ACCELERATION"
) : TestimonyPayload {
    init {
        require(durationNanos > 0L)
        require(peakLinearAccelerationMetersPerSecondSquared >= 0f)
        require(rmsLinearAccelerationMetersPerSecondSquared >= 0f)
        require(sampleCount > 0)
    }
}

/**
 * A charge-move quick-time vibration pattern inferred from one to three
 * separately preserved device-motion pulses. The count records whether the
 * player reached Nice, Great, or Excellent. It supports a charge-move use; it
 * does not identify the move name.
 */
data class ChargeMoveQteVibrationPatternInferred(
    val side: ActivePokemonSide = ActivePokemonSide.PLAYER,
    val pulseCount: Int,
    val windowNanos: Long,
    val basis: String = "THREE_SHORT_DEVICE_MOTION_PULSES"
) : TestimonyPayload {
    init {
        require(pulseCount in 1..3)
        require(windowNanos >= 0L)
    }
}

/** The visible fill fraction of one player-inactive Pokémon HP bar. */
data class PlayerInactiveHpBarMeasured(
    val slot: Int,
    val filledFraction: Float
) : TestimonyPayload

/** A bench HP reading assigned to a stable player-team owner at capture time. */
data class PlayerBenchHpMeasured(
    val screenSlot: Int,
    val teamSlot: Int,
    val speciesName: String,
    val speciesId: Int,
    val ownedPokemonId: String,
    val cp: Int,
    val filledFraction: Float,
    val spriteFingerprint: String? = null,
) : TestimonyPayload

/** A stable count read from the player's purpose-specific Poké Ball badge crop. */
data class PlayerPokeBallCountMeasured(
    val visibleCount: Int,
    val maximumCount: Int = 3
) : TestimonyPayload {
    init {
        require(maximumCount > 0)
        require(visibleCount in 0..maximumCount)
    }
}

/** A stable count from the player's independent shield strip. */
data class PlayerShieldCountMeasured(val visibleCount: Int, val maximumCount: Int = 2) : TestimonyPayload {
    init {
        require(maximumCount > 0)
        require(visibleCount in 0..maximumCount)
    }
}

/** A count read from one purpose-specific opponent badge crop. */
data class OpponentBattleResourceCountMeasured(
    val resource: OpponentBattleResource,
    val visibleCount: Int,
    val maximumCount: Int
) : TestimonyPayload {
    init {
        require(maximumCount > 0)
        require(visibleCount in 0..maximumCount)
    }
}

enum class OpponentBattleResource { POKE_BALLS, SHIELDS }

/**
 * Bounded pipeline telemetry, never a battle-event or an inferred missing attack.
 * Stage counts are independently timed: an earlier submission can be recorded in
 * a later window. Use cumulative counts and pending submissions for reconciliation.
 */
data class HpObservationPipelineMeasured(
    val windowStartedAtNanos: Long,
    val windowEndedAtNanos: Long,
    val reason: String,
    val histogramUpperBoundsNanos: List<Long>,
    val window: HpPipelineStatistics,
    val cumulative: HpPipelineStatistics,
    val pendingSubmissions: Int,
    val oldestPendingAgeNanos: Long?,
    val latestPublicationStreamId: Long?,
    val latestPublicationSequenceNumber: Long?,
) : TestimonyPayload

/** Fixed-bin distributions use inclusive upper bounds; percentiles are bucket upper bounds. */
@kotlinx.serialization.Serializable
data class HpPipelineTimingStatistics(
    val sampleCount: Long = 0,
    val invalidSampleCount: Long = 0,
    val minimumNanos: Long? = null,
    val maximumNanos: Long? = null,
    val meanNanos: Double? = null,
    val p50UpperBoundNanos: Long? = null,
    val p90UpperBoundNanos: Long? = null,
    val p99UpperBoundNanos: Long? = null,
    val bucketCounts: List<Long> = emptyList(),
)

/** Per-pass aggregate stage timings. Search totals overlap their pixel/detection sub-stages. */
@kotlinx.serialization.Serializable
data class HpPipelineStageTimingStatistics(
    val calls: Long = 0,
    val elapsed: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val threadCpu: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    /** One unavailable CPU measurement per timed pass, rather than an invented zero sample. */
    val cpuUnavailablePasses: Long = 0,
)

@kotlinx.serialization.Serializable
data class HpPipelineLocatorStatistics(
    val timedPasses: Long = 0,
    val untimedPasses: Long = 0,
    val cacheHitPasses: Long = 0,
    val lockWait: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val threadCpu: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val threadCpuUnavailablePasses: Long = 0,
    val localSearch: HpPipelineStageTimingStatistics = HpPipelineStageTimingStatistics(),
    val recoverySearch: HpPipelineStageTimingStatistics = HpPipelineStageTimingStatistics(),
    val pixelExtraction: HpPipelineStageTimingStatistics = HpPipelineStageTimingStatistics(),
    val geometryDetection: HpPipelineStageTimingStatistics = HpPipelineStageTimingStatistics(),
    val assignment: HpPipelineStageTimingStatistics = HpPipelineStageTimingStatistics(),
)

@kotlinx.serialization.Serializable
data class HpPipelineSideStatistics(
    val locationAttempts: Long = 0,
    val found: Long = 0,
    val missesByReason: Map<String, Long> = emptyMap(),
    val submitted: Long = 0,
    val recorded: Long = 0,
    val recordedWithoutSubmission: Long = 0,
    val pendingEvicted: Long = 0,
    val duplicateSubmissions: Long = 0,
    val continuityResets: Long = 0,
    val nonIncreasingAcceptedSources: Long = 0,
    val acceptedSourceIntervals: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val sourceToSubmission: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val submissionToTimeline: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val sourceToTimeline: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    /** Null in older archives which did not measure this stage. */
    val postLocatorSampling: HpPipelineStageTimingStatistics? = null,
    val localSourceToSubmission: HpPipelineTimingStatistics? = null,
    val recoverySourceToSubmission: HpPipelineTimingStatistics? = null,
)

@kotlinx.serialization.Serializable
data class HpPipelineStatistics(
    /** Sequence advances after a known baseline, not a fabricated total for unknown earlier frames. */
    val publishedSequenceAdvances: Long = 0,
    val publicationBaselines: Long = 0,
    val publicationRestarts: Long = 0,
    val publicationRegressions: Long = 0,
    val framesReceived: Long = 0,
    val enabledFramesReceived: Long = 0,
    val disabledFramesReceived: Long = 0,
    val receivesWithoutPublicationMetadata: Long = 0,
    /** Same-stream receive pairs with enabled interpretation at both ends. */
    val enabledReceiveSequenceAdvances: Long = 0,
    val enabledReceiveSequenceSkipped: Long = 0,
    val disabledReceiveSequenceSkipped: Long = 0,
    val transitionOrUnknownSequenceSkipped: Long = 0,
    val locationPasses: Long = 0,
    val receivedSourceIntervals: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val receiptIntervals: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val sourceToPublication: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val publicationToReceipt: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val sourceToReceipt: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val locatorDuration: HpPipelineTimingStatistics = HpPipelineTimingStatistics(),
    val player: HpPipelineSideStatistics = HpPipelineSideStatistics(),
    val opponent: HpPipelineSideStatistics = HpPipelineSideStatistics(),
    /** Null in older archives which did not retain internal locator timings. */
    val locatorBreakdown: HpPipelineLocatorStatistics? = null,
)

/** One visible active HP bar. Source dimensions distinguish global from legacy crop coordinates. */
data class ActiveHpBarMeasured(
    val side: ActivePokemonSide,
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
) : TestimonyPayload {
    init {
        require(barLeft >= 0 && barTop >= 0)
        require(barRight > barLeft && barBottom > barTop)
        require(filledFraction in 0f..1f)
        require((sourceWidth == null) == (sourceHeight == null))
        sourceWidth?.let { require(it >= barRight && requireNotNull(sourceHeight) >= barBottom) }
    }
}

/** One persistent decrease measured inside a side's active HP bar. */
data class ActiveHpBarDamageTickMeasured(
    val damagedSide: ActivePokemonSide,
    val beforeFraction: Float,
    val afterFraction: Float,
    val lostFraction: Float
) : TestimonyPayload {
    init {
        require(beforeFraction in 0f..1f && afterFraction in 0f..1f)
        require(afterFraction < beforeFraction)
        require(lostFraction > 0f && lostFraction <= 1f)
    }
}

/**
 * The monotonic interval between two completed vertical excursions of one
 * active HP bar. This is a motion measurement, not yet a move-name claim.
 */
data class ActiveHpBarMotionCadenceMeasured(
    /** The side whose bar moved with its own Pokémon's animation. */
    val movingSide: ActivePokemonSide,
    val intervalNanos: Long,
    val verticalExcursionPixels: Float,
    val sampleCount: Int
) : TestimonyPayload {
    init {
        require(intervalNanos > 0L)
        require(verticalExcursionPixels >= 0f)
        require(sampleCount >= 2)
    }
}

/**
 * A persistent upward change measured in the player's charged-move energy
 * controls. One value describes a lone centered control. Two controls receive
 * the same earned energy, but their fractions can differ with move cost.
 */
data class PlayerChargeMoveEnergyFillIncreased(
    val beforeBySlot: List<Float>,
    val afterBySlot: List<Float>,
    val changedSlots: List<Int>
) : TestimonyPayload {
    init {
        require(beforeBySlot.size in 1..2 && afterBySlot.size == beforeBySlot.size)
        require(beforeBySlot.all { it in 0f..1f } && afterBySlot.all { it in 0f..1f })
        require(changedSlots.isNotEmpty() && changedSlots.all { it in beforeBySlot.indices })
    }
}

/** Elapsed monotonic time between two confirmed player energy-fill increases. */
data class PlayerChargeMoveEnergyFillCadenceMeasured(
    val intervalNanos: Long,
    val contributingSlots: List<Int>
) : TestimonyPayload {
    init {
        require(intervalNanos > 0L)
        require(contributingSlots.isNotEmpty() && contributingSlots.all { it in 0..1 })
    }
}

/**
 * Cadence measured from the white-to-orange border pulse around a damaged HP bar.
 * The attacker is always the side opposite [damagedBarSide].
 */
data class ActiveHpBarBorderCadenceMeasured(
    val damagedBarSide: ActivePokemonSide,
    val intervalNanos: Long,
    val peakColorDistance: Float,
    val sampleCount: Int,
    val peakOrangeFraction: Float? = null,
    val baselineWhiteFraction: Float? = null
) : TestimonyPayload {
    init {
        require(intervalNanos > 0L)
        require(peakColorDistance >= 0f)
        require(sampleCount >= 1)
        require(peakOrangeFraction == null || peakOrangeFraction in 0f..1f)
        require(baselineWhiteFraction == null || baselineWhiteFraction in 0f..1f)
    }
}

/** Legacy payload retained so existing recordings remain readable. */
@Deprecated("Use HpBarBorderPulse with an explicit aperture status.")
data class ActiveHpBarBorderPulseObserved(
    val damagedBarSide: ActivePokemonSide,
    val peakColorDistance: Float,
    val sampleCount: Int,
    val peakOrangeFraction: Float? = null,
    val baselineWhiteFraction: Float? = null
) : TestimonyPayload {
    init {
        require(peakColorDistance >= 0f)
        require(sampleCount >= 1)
        require(peakOrangeFraction == null || peakOrangeFraction in 0f..1f)
        require(baselineWhiteFraction == null || baselineWhiteFraction in 0f..1f)
    }
}

/**
 * State reported by the colored-pulse aperture around one active HP bar.
 *
 * [barSide] identifies the bar being inspected. It deliberately does not name
 * a damaged side, attacker, Fast Move, or any other downstream conclusion.
 * Pulse measurements are present only for a PRESENT transition.
 */
data class HpBarBorderPulse(
    val barSide: ActivePokemonSide,
    override val status: ApertureStatus,
    val peakColorDistance: Float? = null,
    val sampleCount: Int? = null,
    val peakOrangeFraction: Float? = null,
    val baselineWhiteFraction: Float? = null
) : ApertureOutput {
    init {
        require(status != ApertureStatus.PRESENT || (peakColorDistance != null && sampleCount != null)) {
            "A present HP-border pulse must include its measured signal."
        }
        require(peakColorDistance == null || peakColorDistance >= 0f)
        require(sampleCount == null || sampleCount >= 1)
        require(peakOrangeFraction == null || peakOrangeFraction in 0f..1f)
        require(baselineWhiteFraction == null || baselineWhiteFraction in 0f..1f)
    }
}

/**
 * One transient visual signature measured near the Pokémon receiving damage.
 * It records color and spatial change only; move type and move name are later
 * conclusions that may combine this measurement with cadence and sound.
 */
data class FastMoveRecipientVisualArtifactMeasured(
    val damagedSide: ActivePokemonSide,
    val changedPixelFraction: Float,
    val meanColorDistance: Float,
    val meanRed: Float,
    val meanGreen: Float,
    val meanBlue: Float,
    val centroidX: Float,
    val centroidY: Float,
    val changedSampleCount: Int
) : TestimonyPayload {
    init {
        require(changedPixelFraction in 0f..1f)
        require(meanColorDistance in 0f..1f)
        require(meanRed in 0f..1f && meanGreen in 0f..1f && meanBlue in 0f..1f)
        require(centroidX in 0f..1f && centroidY in 0f..1f)
        require(changedSampleCount > 0)
    }
}

/** Cadence measured between two recipient-side visual artifact observations. */
data class FastMoveRecipientVisualCadenceMeasured(
    val damagedSide: ActivePokemonSide,
    val intervalNanos: Long
) : TestimonyPayload {
    init {
        require(intervalNanos > 0L)
    }
}

/**
 * A derived, side-attributed Fast Move use assembled from independently recorded
 * measurements that occurred during the same battlefield moment.
 *
 * This says that a use was observed. It deliberately does not claim a move name
 * or elemental type; those conclusions remain downstream.
 */
data class FastMoveUseObserved(
    val useId: String,
    val attackingSide: ActivePokemonSide,
    val damagedSide: ActivePokemonSide,
    val appearanceId: String? = null,
    val attackerSpeciesName: String? = null,
    val evidenceKinds: List<String>,
    val basis: String = "FUSED_SIDE_ATTRIBUTED_FAST_MOVE_EVIDENCE"
) : TestimonyPayload {
    init {
        require(useId.isNotBlank())
        require(attackingSide != damagedSide)
        require(evidenceKinds.isNotEmpty())
    }
}

/** The effectiveness phrase visibly associated with a fast-move hit. */
enum class FastMoveEffectiveness { SUPER_EFFECTIVE, NOT_VERY_EFFECTIVE }

/**
 * One effectiveness phrase read from preserved battle text.
 *
 * [damagedSide] is present only when the source crop located the phrase beside a
 * particular HP bar. A broad text crop may leave it unknown; the interpreter can
 * still resolve direction when the two active species make only one direction
 * compatible with the observed effectiveness.
 */
data class FastMoveEffectivenessWitnessed(
    val effectiveness: FastMoveEffectiveness,
    val damagedSide: ActivePokemonSide? = null,
    val recognizedText: String
) : TestimonyPayload

/** A move identity derived from battle evidence plus species reference knowledge. */
data class FastMoveIdentified(
    /** The Pokémon performing the move. */
    val side: ActivePokemonSide,
    val speciesName: String,
    val moveName: String,
    val moveDurationNanos: Long,
    /** Null when non-cadence evidence identified the move before cadence was measured. */
    val observedMedianIntervalNanos: Long?,
    val cadenceSampleCount: Int,
    val basis: String
) : TestimonyPayload

/**
 * Energy generated by canonical observed Fast Move uses after a move is known.
 * This is derived generation, not a direct reading of current stored energy.
 */
data class FastMoveEnergyDerived(
    /** The Pokémon generating the energy. */
    val side: ActivePokemonSide,
    val moveName: String,
    val observedCompletedUses: Int,
    val energyPerUse: Int,
    val totalEnergyGenerated: Int,
    val basis: String
) : TestimonyPayload

/**
 * One named charged move whose cost was resolved from the combatant's
 * Pokédex move list. This is an accounted expenditure, not an estimate of
 * the Pokémon's current on-screen energy.
 */
data class ChargedMoveEnergySpent(
    /** The Pokémon that used the announced charged move. */
    val side: ActivePokemonSide,
    val speciesName: String,
    val moveName: String,
    /** The charged move's energy cost from Reference Knowledge. */
    val energyCost: Int,
    val basis: String
) : TestimonyPayload {
    init { require(energyCost > 0) }
}

/**
 * One acoustical measurement from a live or visually-cued fast-move window. It says
 * only what was heard; matching it to a move reference remains downstream.
 */
data class FastMoveSoundMeasured(
    val audible: Boolean,
    val onsetOffsetNanos: Long?,
    val soundDurationNanos: Long?,
    val spectralCentroidHz: Float?,
    val peakAmplitude: Float,
    /** Side of the canonical visual use that requested this audio window. */
    val attackingSide: ActivePokemonSide? = null,
    /** Absolute onset inside the cue-centered capture, when measurable. */
    val soundOnsetMonotonicNanos: Long? = null,
    /** New measurements keep the requesting visual side separate from acoustic ownership. */
    val cueAttackingSide: ActivePokemonSide? = null,
    val analysisVersion: String? = null,
    val referenceCandidates: List<FastMoveSoundCandidate> = emptyList(),
    val referenceMatchAccepted: Boolean = false,
    /** Requested legal search pools, including moves with no usable reference recording. */
    val referenceSearchScopes: List<FastMoveSoundSearchScope> = emptyList(),
) : TestimonyPayload {
    init {
        require(peakAmplitude in 0f..1f)
        require(!audible || (onsetOffsetNanos != null && soundDurationNanos != null && spectralCentroidHz != null))
        require(soundDurationNanos == null || soundDurationNanos > 0L)
        require(spectralCentroidHz == null || spectralCentroidHz >= 0f)
        require(soundOnsetMonotonicNanos == null || audible)
        require(!referenceMatchAccepted || referenceCandidates.size >= 2)
    }
}

/** Context used to choose references; a scope does not assign the measured sound to that side. */
data class FastMoveSoundSearchScope(
    val side: ActivePokemonSide,
    val speciesName: String,
    val moveNames: List<String>,
    val contextArticleIds: List<String> = emptyList(),
)

/** Ranked spectral evidence, still unassigned to a combatant. Offsets are within the two clips. */
data class FastMoveSoundCandidate(
    val moveName: String,
    val referenceSha256: String,
    val similarity: Float,
    val changingSimilarity: Float,
    val matchingOffsetNanos: Long,
    val referenceOffsetNanos: Long,
    val matchedDurationNanos: Long,
)

/** Reproducible visual measurement of one inactive species-sprite area. */
data class PlayerInactiveSpeciesSpriteFingerprintMeasured(
    val slot: Int,
    val fingerprint: String,
    val sampleLeft: Int,
    val sampleTop: Int,
    val sampleRight: Int,
    val sampleBottom: Int
) : TestimonyPayload

/**
 * A derived match boundary citing accepted GO, or a countdown prediction
 * confirmed by later combat. Source, predecessors and confidence retain its basis.
 */
data object MatchStarted : TestimonyPayload

/** Derived immutable boundary from accepted win or loss testimony. */
data class MatchEnded(val result: BattleResult) : TestimonyPayload

/** Ranked acoustic reference candidates from one preserved, visually-cued audio artifact. */
data class BattleCryCandidatesMeasured(
    val cueKind: String,
    val candidates: List<BattleCryCandidateMeasurement>
) : TestimonyPayload
data class BattleCryCandidateMeasurement(val speciesId: Int, val referenceSha256: String, val similarity: Float)

/** A measured interval in which Droidball received no visual frame. */
data class VisualCaptureGapObserved(val durationNanos: Long) : TestimonyPayload
data object OutOfBattleMenuWitnessed : TestimonyPayload

/** Scheduling/latency evidence; elapsed time includes cue delivery delay, never frame counts. */
data class SpeciesCheckMeasured(
    val side: ActivePokemonSide,
    val windowId: Long,
    val status: String,
    val reason: String,
    val triggerMonotonicNanos: Long,
    val elapsedNanos: Long,
    val targetNanos: Long,
    val speciesName: String? = null
) : TestimonyPayload

/** Availability and signal are separate: a running playback stream may contain silence. */
data class AudioInputStatus(
    val captureSource: String, val state: String,
    val sampleRateHz: Int? = null, val channelCount: Int? = null,
) : TestimonyPayload
