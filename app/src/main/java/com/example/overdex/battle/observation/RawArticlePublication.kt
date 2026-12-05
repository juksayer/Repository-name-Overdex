package com.example.overdex.battle.observation

import com.example.overdex.battle.reality.RealityArticle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Monotonic checkpoints, only recorded for live species crops. */
internal data class SpeciesCropPublicationTiming(
    val collectorStartedAtNanos: Long,
    val appendStartedAtNanos: Long,
    val appendFinishedAtNanos: Long,
    val receiptDispatchStartedAtNanos: Long,
) {
    fun fields(submitReturnedAtNanos: Long, acknowledgedAtNanos: Long): String =
        // Custody can wake the publisher before submit returns. Preserve that overlap.
        "submitReturnToCollectorMs=${(collectorStartedAtNanos - submitReturnedAtNanos) / 1_000_000} " +
            "collectorToAppendMs=${(appendStartedAtNanos - collectorStartedAtNanos) / 1_000_000} " +
            "timelineAppendMs=${(appendFinishedAtNanos - appendStartedAtNanos) / 1_000_000} " +
            "appendToReceiptDispatchMs=${(receiptDispatchStartedAtNanos - appendFinishedAtNanos) / 1_000_000} " +
            "receiptDispatchToAckMs=${(acknowledgedAtNanos - receiptDispatchStartedAtNanos) / 1_000_000}"
}

/**
 * Direct receipt lookup; completed Articles remain owned by the Timeline, not this registry.
 * Match publishes raw testimony in custody sequence order. The watermark avoids
 * exposing an appended article before its broadcast boundary. Availability has
 * a separate publication lane and must not use this testimony receipt API.
 */
internal class RawArticlePublication(private val lookup: (Long) -> RealityArticle?) {
    private val lock = Any()
    private val slots = Semaphore(256)
    private val pending = mutableMapOf<Long, MutableSet<CompletableDeferred<RealityArticle>>>()
    private val recentSpeciesCropTiming = LinkedHashMap<Long, SpeciesCropPublicationTiming>()
    private var publishedThrough = Long.MIN_VALUE
    private var closed = false
    internal val pendingCount get() = synchronized(lock) { pending.values.sumOf { it.size } }

    suspend fun await(sequence: Long): RealityArticle = slots.withPermit {
        val waiter = CompletableDeferred<RealityArticle>()
        synchronized(lock) {
            if (closed) throw CancellationException("Match released")
            if (sequence <= publishedThrough) {
                lookup(sequence)?.let { return@withPermit it }
            }
            pending.getOrPut(sequence) { mutableSetOf() }.add(waiter)
        }
        try { waiter.await() } finally {
            synchronized(lock) {
                pending[sequence]?.let { entries ->
                    entries.remove(waiter)
                    if (entries.isEmpty()) pending.remove(sequence)
                }
            }
        }
    }

    internal fun speciesCropTiming(sequence: Long): SpeciesCropPublicationTiming? =
        synchronized(lock) { recentSpeciesCropTiming[sequence] }

    fun published(article: RealityArticle, speciesCropTiming: SpeciesCropPublicationTiming? = null) {
        val sequence = requireNotNull(article.sequenceNumber)
        val waiters = synchronized(lock) {
            if (closed) return
            if (speciesCropTiming != null) {
                recentSpeciesCropTiming[sequence] = speciesCropTiming
                if (recentSpeciesCropTiming.size > 8) {
                    recentSpeciesCropTiming.remove(recentSpeciesCropTiming.keys.first())
                }
            }
            publishedThrough = maxOf(publishedThrough, sequence)
            pending.remove(sequence)?.toList().orEmpty()
        }
        // Resume outside the registry lock. Publication does not await consumers.
        waiters.forEach { it.complete(article) }
    }

    fun close() {
        val waiters = synchronized(lock) {
            closed = true
            recentSpeciesCropTiming.clear()
            pending.values.flatMap { it.toList() }.also { pending.clear() }
        }
        waiters.forEach { it.cancel(CancellationException("Match released")) }
    }
}
