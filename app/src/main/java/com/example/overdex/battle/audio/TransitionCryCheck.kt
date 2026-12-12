package com.example.overdex.battle.audio

import com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.TestimonyPayload
import kotlin.math.abs

/** Keep a transition's audio evidence separate from its native badge and resource testimony. */
internal object TransitionCryCheck {
    const val SOURCE = "TRANSITION_CRY_CHECK"
    private const val EARLIEST_ONSET_DELTA_NANOS = -3_000_000_000L
    private const val LATEST_ONSET_DELTA_NANOS = 1_500_000_000L
    private const val SAME_OCCURRENCE_TOLERANCE_NANOS = 100_000_000L

    data class Cue(val side: ActivePokemonSide, val kind: BattleCryCueKind, val expectedSpeciesId: Int?)

    /** changedSide is populated by accepted, source-ordered appearance tracking, not every new OCR sample. */
    fun cue(payload: TestimonyPayload, changedSide: ActivePokemonSide?): Cue? = when (payload) {
        is ActivePokemonSpeciesWitnessed -> changedSide?.takeIf { it == payload.side }?.let {
            Cue(it, BattleCryCueKind.ACTIVE_APPEARANCE_SWITCH, payload.speciesId)
        }
        is ActivePokemonFaintedWitnessed -> Cue(payload.side, BattleCryCueKind.POKEMON_FAINTED, payload.speciesId)
        else -> null
    }

    fun isTransitionKind(kind: String): Boolean =
        kind == BattleCryCueKind.ACTIVE_APPEARANCE_SWITCH.name || kind == BattleCryCueKind.POKEMON_FAINTED.name

    fun requestReceipt(cue: Cue, audioAvailable: Boolean): String =
        (if (audioAvailable) "REQUESTED" else "AUDIO_UNAVAILABLE") +
            "; cue=${cue.kind}; side=${cue.side}; expectedSpeciesId=${cue.expectedSpeciesId ?: "UNKNOWN"}"

    /**
     * For a future verdict consumer: inputs must be localized, hash-verified
     * full-waveform occurrences. An envelope rank is not a heard cry. Caller
     * supplies independent side/appearance support and ranks other testimony
     * (higher is stronger); this policy assigns no side from sound alone.
     */
    data class LocalizedCandidate(
        val articleId: String,
        val speciesId: Int,
        val onsetNanos: Long,
        val correlation: Float,
        val sideAndAppearanceSupported: Boolean,
        val evidenceRank: Int,
    )

    enum class Status { MATCHED, INFERRED, NO_QUALIFYING_CRY, AUDIO_UNAVAILABLE, TIED }
    data class Verdict(val status: Status, val chosen: LocalizedCandidate? = null)

    /** A descriptor for presentation/inference; never converts this claim into native testimony. */
    fun assess(cueAtNanos: Long, checkedAudio: Boolean, candidates: List<LocalizedCandidate>): Verdict {
        if (cueAtNanos < 0) return Verdict(Status.AUDIO_UNAVAILABLE)
        fun distance(candidate: LocalizedCandidate) = abs(candidate.onsetNanos - cueAtNanos)
        val order = compareByDescending<LocalizedCandidate> { it.evidenceRank }
            .thenBy(::distance).thenByDescending { it.correlation }
        val supported = candidates.filter {
            it.articleId.isNotBlank() && it.speciesId > 0 && it.onsetNanos >= 0 &&
                it.onsetNanos - cueAtNanos in EARLIEST_ONSET_DELTA_NANOS..LATEST_ONSET_DELTA_NANOS &&
                it.correlation.isFinite() && it.correlation in CryWaveformAcceptance.MIN_CORRELATION..1f &&
                it.sideAndAppearanceSupported && it.evidenceRank >= 0
        }.distinctBy { it.articleId }.sortedWith(order)
        val distinct = mutableListOf<LocalizedCandidate>()
        for (candidate in supported) {
            if (distinct.none { it.speciesId == candidate.speciesId &&
                    abs(it.onsetNanos - candidate.onsetNanos) <= SAME_OCCURRENCE_TOLERANCE_NANOS }) {
                distinct += candidate
            }
        }
        val first = distinct.firstOrNull()
            ?: return Verdict(if (checkedAudio) Status.NO_QUALIFYING_CRY else Status.AUDIO_UNAVAILABLE)
        if (distinct.size == 1) return Verdict(Status.MATCHED, first)
        if (order.compare(first, distinct[1]) == 0) return Verdict(Status.TIED)
        return Verdict(Status.INFERRED, first)
    }
}
