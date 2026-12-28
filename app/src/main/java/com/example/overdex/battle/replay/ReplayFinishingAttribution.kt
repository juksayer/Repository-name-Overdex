package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.ArchivedRealityArticle

data class ReplayFinishingReception(val atNanos: Long, val articleIds: List<String>)

/** One conclusion about a supported occurrence. Landing is a Replay clock, independent of reception. */
sealed interface ReplayFinishingAttribution {
    val attackingSide: String
    val attackerSpeciesName: String
    val attackerAppearanceAtNanos: Long
    val recipientSide: String
    val recipientSpeciesName: String
    val recipientAppearanceAtNanos: Long
    val moveName: String?
    val moveSourceAtNanos: Long
    val landingAtNanos: Long
    val faintSourceAtNanos: Long
    val moveArticleIds: List<String>
    val faintArticleIds: List<String>
    val corroboratingArticleIds: List<String>
    val reception: ReplayFinishingReception?
    /** First source establishing departure by this time for a recovered faint. */
    val departedBy: ReplayTimeBound?
    val basis: String
    val evidenceArticleIds: List<String>
        get() = (moveArticleIds + reception?.articleIds.orEmpty() + faintArticleIds +
            corroboratingArticleIds).distinct().sorted()
}

internal fun ArchivedRealityArticle.fastOccurrenceId(): String? =
    (payload as? ArchivedFastMoveUseObserved)?.useId
