package com.example.overdex.battle.observation

import kotlinx.coroutines.CompletableDeferred

/** Seals announcement intake without cancelling frames already being preserved or read. */
internal class MovePublicationBarrier(private val closeIntake: () -> Unit) {
    private val drained = CompletableDeferred<Boolean>()
    private var sealed = false
    private var captures = 0
    private var interrupted = false
    private var readerStarted = false

    @Synchronized fun readerStarted() { readerStarted = true }

    @Synchronized fun beginCapture(): Boolean {
        if (sealed) return false
        captures++
        return true
    }

    @Synchronized fun endCapture(finished: Boolean) {
        check(captures > 0)
        captures--
        if (!finished) interrupted = true
        if (sealed && captures == 0) closeIntake()
    }

    @Synchronized fun seal() {
        if (sealed) return
        sealed = true
        if (captures == 0) closeIntake()
        if (!readerStarted) drained.complete(false)
    }

    @Synchronized fun readerFinished(finished: Boolean) {
        drained.complete(sealed && captures == 0 && finished && !interrupted)
    }

    suspend fun await(): Boolean = drained.await()
}
