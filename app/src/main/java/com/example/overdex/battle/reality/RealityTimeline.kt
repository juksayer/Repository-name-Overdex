package com.example.overdex.battle.reality

import com.example.overdex.battle.observation.MatchId
import com.example.overdex.model.GameMasterIdentity

/**
 * The Reality Timeline: preserves immutable records concerning Articles.
 * Stores observations and conclusions supplied by their respective producers.
 * It does not interpret payloads, reconcile evidence, or infer battle events.
 * Reasoning belongs to the independent consumers that produce derived Articles.
 */
interface RealityTimeline {
    /** Session metadata only. Unpinned and unrelated matches have no known source. */
    fun recordedGameMaster(matchId: MatchId): GameMasterIdentity? = null

    /** Appends a new, immutable record to the chronological ledger. */
    fun append(article: RealityArticle)

    /** Retrieves all preserved records in the order they were appended. */
    fun getArticles(): List<RealityArticle>

    /** Custody sequence lookup without replaying the article stream. */
    fun articleForSequence(sequence: Long): RealityArticle? = getArticles().firstOrNull { it.sequenceNumber == sequence }

    /** Only the newly appended tail is needed by an incremental checkpoint. */
    fun getArticlesFrom(index: Int): List<RealityArticle> = getArticles().drop(index)
}

/**
 * Thread-safe in-memory ledger for a match.
 *
 * Capture can append hundreds of independent crop records per minute. A
 * copy-on-write list copied the complete history for every append, delaying
 * downstream witnesses until a match ended. The lock preserves the same
 * ordering and snapshot semantics without making a longer match slower.
 */
class InMemoryRealityTimeline private constructor(
    private val reference: Pair<MatchId, GameMasterIdentity>?,
) : RealityTimeline {
    constructor() : this(null)
    constructor(matchId: MatchId, identity: GameMasterIdentity) : this(matchId to identity)

    override fun recordedGameMaster(matchId: MatchId) = reference?.takeIf { it.first == matchId }?.second

    private val lock = Any()
    private val articles = mutableListOf<RealityArticle>()
    private val bySequence = mutableMapOf<Long, RealityArticle>()

    override fun append(article: RealityArticle): Unit = synchronized(lock) {
        articles += article
        article.sequenceNumber?.let { bySequence.putIfAbsent(it, article) }
        Unit
    }

    override fun articleForSequence(sequence: Long): RealityArticle? = synchronized(lock) { bySequence[sequence] }

    override fun getArticles(): List<RealityArticle> = synchronized(lock) {
        articles.toList()
    }

    override fun getArticlesFrom(index: Int): List<RealityArticle> = synchronized(lock) {
        require(index in 0..articles.size)
        articles.subList(index, articles.size).toList()
    }
}
