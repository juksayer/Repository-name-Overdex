package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.observation.isConnectionInterruptionText
import com.example.overdex.battle.observation.announcementContainsPhrase
import com.example.overdex.battle.observation.ANNOUNCEMENT_PHASE_TEXT_SOURCES

/** Older recordings sometimes kept the OCR but failed to publish later typed warnings. */
internal fun isReplayAttackIncomingCue(article: ArchivedRealityArticle): Boolean =
    article.payload is ArchivedAttackIncoming || replayAnnouncementContains(article, "ATTACKINCOMING") ||
        isReplayShieldPromptCue(article)

/** The explicit shield prompt also proves opponent preparation when its earlier warning was missed. */
internal fun isReplayShieldPromptCue(article: ArchivedRealityArticle): Boolean =
    shieldText(article)?.let { announcementContainsPhrase(it, "USEAPROTECTSHIELD") ||
        announcementContainsPhrase(it, "NOPROTECTSHIELDSREMAINING") } == true

/** A resource status can corroborate a charge but is not an offer to use a shield. */
internal fun isReplayNoShieldsCue(article: ArchivedRealityArticle): Boolean =
    shieldText(article)?.let { announcementContainsPhrase(it, "NOPROTECTSHIELDSREMAINING") &&
        !announcementContainsPhrase(it, "USEAPROTECTSHIELD") } == true

private fun shieldText(article: ArchivedRealityArticle): String? {
    if (article.sourceId !in ANNOUNCEMENT_PHASE_TEXT_SOURCES && article.sourceId != "MATCH_OUTCOME_TEXT_WITNESS") return null
    return (article.payload as? ArchivedRawText)?.value
}

internal fun isReplayGetReadyCue(article: ArchivedRealityArticle): Boolean =
    article.payload is ArchivedGetReadyWitnessed || replayAnnouncementContains(article, "GETREADY")

/** Accepted progression text proves our QTE is in progress, not its start or impact. */
internal fun replayQteProgressGrade(article: ArchivedRealityArticle): String? {
    if (article.sourceId != "QTE_PROGRESS_TEXT_WITNESS") return null
    val text = (article.payload as? ArchivedRawText)?.value?.trim() ?: return null
    return QTE_PROGRESS_GRADE.matchEntire(text)?.groupValues?.get(1)?.uppercase()
}

internal fun isReplayPlayerChargeCue(article: ArchivedRealityArticle): Boolean =
    isReplayGetReadyCue(article) || replayQteProgressGrade(article) != null

private val QTE_PROGRESS_GRADE = Regex("(NICE|GREAT|EXCELLENT)!?", RegexOption.IGNORE_CASE)

private fun replayAnnouncementContains(article: ArchivedRealityArticle, phrase: String): Boolean =
    article.sourceId in ANNOUNCEMENT_PHASE_TEXT_SOURCES &&
        (article.payload as? ArchivedRawText)?.value?.let { announcementContainsPhrase(it, phrase) } == true

/** A capture gap or a weak-connection warning alone cannot establish that combat stopped. */
internal fun isReplayConnectionInterruption(article: ArchivedRealityArticle): Boolean {
    return isConnectionInterruptionText(article.sourceId, (article.payload as? ArchivedRawText)?.value)
}
