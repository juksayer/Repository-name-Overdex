package com.example.overdex.battle.observation

import com.example.overdex.battle.reality.RealityArticle
import kotlin.math.abs

/**
 * A small separate mailbox for readable charged-impact strips, before the
 * ordinary inbox can discard them. Only persisted crop references live here.
 * Group nearby frames with similar line geometry; this does not read the text.
 */
internal class ProtectedAnnouncementFrames {
    private data class Candidate(
        val firstAt: Long,
        val article: RealityArticle,
        val rank: TransientTextProbe.Reading,
    )
    private val pending = mutableListOf<Candidate>()
    private var lastRead: Candidate? = null
    private var inFlight = false
    private var retry: Candidate? = null

    @Synchronized
    fun offer(article: RealityArticle, rank: TransientTextProbe.Reading): Boolean {
        val at = article.monotonicTimeNanos ?: return false
        val bounds = rank.textBounds ?: return false
        if (!rank.hasText || rank.signature == 0L || bounds.right - bounds.left < 90) return false
        expire(at)
        fun matches(entry: Candidate): Boolean {
            val other = requireNotNull(entry.rank.textBounds)
            return abs(at - entry.firstAt) <= EPISODE_NANOS &&
                abs(other.left - bounds.left) <= 24 && abs(other.right - bounds.right) <= 24 &&
                abs(other.top - bounds.top) <= 12
        }
        val selected = lastRead
        if (selected != null && matches(selected)) {
            // Keep just the clearest independent source while native OCR runs. This
            // reference is released on success and never causes a second read by itself.
            if (inFlight && at != selected.article.monotonicTimeNanos &&
                rank.score > (retry?.rank?.score ?: -1f)) retry = Candidate(selected.firstAt, article, rank)
            return true
        }
        val index = pending.indexOfFirst(::matches)
        if (index >= 0) {
            val retained = pending[index]
            if (rank.score > retained.rank.score + .05f) pending[index] = retained.copy(article = article, rank = rank)
        } else {
            if (pending.size >= CAPACITY) return false // Leave the ordinary path available.
            pending += Candidate(at, article, rank)
            pending.sortBy { it.firstAt }
        }
        return true
    }

    @Synchronized
    fun hasPending(now: Long): Boolean {
        expire(now)
        return pending.isNotEmpty()
    }

    @Synchronized
    fun select(now: Long): RealityArticle? {
        expire(now)
        if (pending.isEmpty()) return null
        inFlight = true
        retry = null
        return pending.removeAt(0).also { lastRead = it }.article
    }

    @Synchronized
    fun finished(article: RealityArticle, needsRetry: Boolean) {
        if (lastRead?.article?.id != article.id || !inFlight) return
        inFlight = false
        if (needsRetry) {
            lastRead = null
            // A retry never displaces a different pending announcement.
            retry?.takeIf { pending.size < CAPACITY }?.let { pending.add(0, it) }
        }
        retry = null
    }

    @Synchronized
    fun clear() {
        pending.clear()
        lastRead = null
        retry = null
        inFlight = false
    }

    private fun expire(now: Long) {
        pending.removeAll { now - requireNotNull(it.article.monotonicTimeNanos) > MAX_AGE_NANOS }
    }

    private companion object {
        const val CAPACITY = 2
        const val EPISODE_NANOS = 1_500_000_000L
        const val MAX_AGE_NANOS = 10_000_000_000L
    }
}
