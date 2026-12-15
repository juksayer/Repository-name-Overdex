package com.example.overdex.battle.replay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.LinkedHashMap

/** One worker with a small backlog and a bounded cache of finished Replays. */
internal class ReplayPreparationQueue<K>(
    scope: CoroutineScope,
    canPrepare: Flow<Boolean>,
    private val recording: (K) -> String,
    private val readyCapacity: Int = 2,
    private val prepare: suspend (K, (ReplayPreparationState) -> Unit) -> ReplayPreparationState,
) {
    private class Request<K>(val key: K) {
        val state = MutableStateFlow(ReplayPreparationState())
    }

    private val lock = Any()
    private val pending = MutableStateFlow<List<Request<K>>>(emptyList())
    // Evict by access order. Keep the original one-slot behavior when a Replay
    // alone exceeds the shared article budget; it should still reopen once.
    private val ready = LinkedHashMap<K, Request<K>>(2, .75f, true)

    init {
        require(readyCapacity in 1..2)
        scope.launch {
            canPrepare.collect { allowed ->
                if (!allowed) synchronized(lock) {
                    // Don't retain a second model during live recording.
                    while (ready.size > 1) ready.remove(ready.keys.first())
                }
            }
        }
        scope.launch {
            canPrepare.combine(pending) { allowed, requests -> requests.firstOrNull().takeIf { allowed } }
                .distinctUntilChanged()
                .collectLatest { request ->
                    if (request == null) return@collectLatest
                    val result = try {
                        prepare(request.key) { update ->
                            synchronized(lock) {
                                if (request in pending.value) request.state.value = update
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        ReplayPreparationState(complete = true, error = error.message ?: "Replay preparation failed.")
                    }
                    ensureActive()
                    synchronized(lock) {
                        if (request in pending.value) {
                            request.state.value = result
                            if (result.playableReplay != null) {
                                ready[request.key] = request
                                while (ready.size > 1 && (ready.size > readyCapacity ||
                                            ready.values.sumOf { it.state.value.replay?.archive?.articles?.size ?: 0 } > MAX_READY_ARTICLES)) {
                                    ready.remove(ready.keys.first())
                                }
                            }
                            pending.value = pending.value - request
                        }
                    }
                }
        }
    }

    fun cached(key: K): ReplayPreparationState? = synchronized(lock) { ready[key]?.state?.value }

    fun discardCached(key: K, cached: ReplayPreparationState) = synchronized(lock) {
        if (ready[key]?.state?.value === cached) ready.remove(key)
    }

    fun request(key: K, foreground: Boolean = false): StateFlow<ReplayPreparationState> = synchronized(lock) {
        ready[key]?.let { return@synchronized it.state }
        val current = pending.value
        current.firstOrNull { it.key == key }?.let { existing ->
            if (foreground && current.first() !== existing) pending.value = listOf(existing) + (current - existing)
            return@synchronized existing.state
        }

        val request = Request(key)
        val recording = recording(key)
        val replaced = current.filter { recording(it.key) == recording }
        replaced.forEach { it.state.value = ReplayPreparationState(superseded = true) }
        ready.keys.removeAll { recording(it) == recording }
        val rest = current - replaced.toSet()
        val ordered = if (foreground) listOf(request) + rest else rest + request
        if (ordered.size > MAX_PENDING) {
            // Keep the running/viewed request and the freshest arrivals.
            val evicted = ordered[1]
            evicted.state.value = ReplayPreparationState(complete = true, error = "Replay preparation deferred.")
            pending.value = ordered - evicted
        } else pending.value = ordered
        request.state
    }

    private companion object {
        const val MAX_PENDING = 4
        const val MAX_READY_ARTICLES = 20_000
    }
}
