package com.example.overdex.battle.custody

import kotlinx.serialization.Serializable

const val RESULT_TRANSITION_VISUAL_SOURCE = "RESULT_TRANSITION_VISUAL_WITNESS"

/** One source frame's estimated darkness relative to the lit field. */
@Serializable
data class ResultTransitionFadeSample(val atNanos: Long, val alpha: Float)

/** Capture-clock samples that bracket a dark interval and the first corroborated return to light. */
data class ResultTransitionVisualObserved(
    val lastLitAtNanos: Long,
    val blackoutAtNanos: Long,
    val lastBlackAtNanos: Long,
    val fieldReturnAtNanos: Long,
    val fadeStartNanos: Long? = null,
    val fadeSamples: List<ResultTransitionFadeSample> = emptyList(),
) : TestimonyPayload
