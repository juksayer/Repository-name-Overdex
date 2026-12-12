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

/** One worker, with a small backlog and one ready Replay. A foreground open joins or prioritizes its request. */
internal class ReplayPreparationQueue<K>(
    scope: CoroutineScope,
    canPrepare: Flow<Boolean>,
    private val recording: (K) -> String,
    private val prepare: suspend (K, (ReplayPreparationState) -> Unit) -> ReplayPreparationState,
) {
    private class Request<K>(val key: K) {
        val state = MutableStateFlow(ReplayPreparationState())
    }

    private val lock = Any()
    private val pending = MutableStateFlow<List<Request<K>>>(emptyList())
    private var ready: Request<K>? = null

    init {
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
                            if (result.playableReplay != null) ready = request
                            pending.value = pending.value - request
                        }
                    }
                }
        }
    }

    fun request(key: K, foreground: Boolean = false): StateFlow<ReplayPreparationState> = synchronized(lock) {
        ready?.takeIf { it.key == key }?.let { return@synchronized it.state }
        val current = pending.value
        current.firstOrNull { it.key == key }?.let { existing ->
            if (foreground && current.first() !== existing) pending.value = listOf(existing) + (current - existing)
            return@synchronized existing.state
        }

        val request = Request(key)
        val recording = recording(key)
        val replaced = current.filter { recording(it.key) == recording }
        replaced.forEach { it.state.value = ReplayPreparationState(superseded = true) }
        if (ready?.let { recording(it.key) == recording } == true) ready = null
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
    }
}
