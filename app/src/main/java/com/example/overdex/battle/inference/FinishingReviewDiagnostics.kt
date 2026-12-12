package com.example.overdex.battle.inference

import kotlinx.serialization.Serializable

/** A bounded explanation for diagnostic export. These counters never enter the evidence stream. */
internal class FinishingReviewDiagnostics {
    @Serializable
    data class Review(val faintId: String, val evaluations: Int = 0, val lastInput: String = "",
        val candidates: Map<String, String> = emptyMap(), val decisionId: String? = null,
        val moveSourceId: String? = null, val credited: Boolean = false, val acceptedByHud: Boolean = false)

    private val reviews = linkedMapOf<String, Review>()

    @Synchronized fun begin(faintId: String, input: String) {
        val previous = reviews[faintId] ?: Review(faintId)
        reviews[faintId] = previous.copy(evaluations = previous.evaluations + 1, lastInput = input)
        if (reviews.size > 6) reviews.remove(reviews.keys.first())
    }

    @Synchronized fun candidate(faintId: String, source: String, condition: String) {
        val review = reviews[faintId] ?: return
        if (review.candidates[source] == condition) return
        val recent = LinkedHashMap(review.candidates)
        recent.remove(source)
        recent[source] = condition
        if (recent.size > 12) recent.remove(recent.keys.first())
        reviews[faintId] = review.copy(candidates = recent)
    }

    @Synchronized fun published(faintId: String, articleId: String, moveId: String, valid: Boolean, hud: Boolean) {
        val review = reviews[faintId] ?: return
        reviews[faintId] = review.copy(decisionId = articleId, moveSourceId = moveId, credited = valid, acceptedByHud = hud)
    }

    @Synchronized fun snapshot() = reviews.values.toList()
}
