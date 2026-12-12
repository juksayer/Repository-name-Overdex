package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.MatchArchive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayPreparationQueueTest {
    @Test fun openingJoinsOneJobAndTheNextBattleCancelsItUntilCaptureIsIdle() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val idle = MutableStateFlow(false)
        val started = Channel<String>(Channel.UNLIMITED)
        val stopped = Channel<String>(Channel.UNLIMITED)
        val finish = Channel<Unit>(Channel.UNLIMITED)
        val queue = ReplayPreparationQueue<String>(scope, idle, { it }) { key, publish ->
            try {
                started.send(key)
                publish(ReplayPreparationState(replay = prepared(key)))
                finish.receive()
                ReplayPreparationState(prepared(key), complete = true)
            } finally {
                stopped.trySend(key)
            }
        }
        try {
            withTimeout(5_000) {
                val warming = queue.request("match")
                assertSame(warming, queue.request("match", foreground = true))
                assertFalse(warming.value.complete)
                idle.value = true
                assertEquals("match", started.receive())
                assertNull(warming.first { it.replay != null }.playableReplay)

                idle.value = false
                assertEquals("match", stopped.receive())
                assertFalse(warming.value.complete)
                assertSame(warming, queue.request("match", foreground = true))
                idle.value = true
                assertEquals("match", started.receive())
                finish.send(Unit)
                val result = warming.first { it.complete }
                assertSame(result.replay, queue.request("match").value.replay)
                assertTrue(started.tryReceive().isFailure)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun anOpenPrioritizesItsMatchAndLateEvidenceSupersedesTheOldRevision() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val started = Channel<String>(Channel.UNLIMITED)
        val finish = Channel<Unit>(Channel.UNLIMITED)
        val queue = ReplayPreparationQueue<String>(scope, MutableStateFlow(true), { it.substringBefore('/') }) { key, _ ->
            started.send(key)
            finish.receive()
            ReplayPreparationState(prepared(key), complete = true)
        }
        try {
            withTimeout(5_000) {
                val first = queue.request("first/1")
                assertEquals("first/1", started.receive())
                val second = queue.request("second/1")
                assertSame(second, queue.request("second/1", foreground = true))
                assertEquals("second/1", started.receive())
                val refreshed = queue.request("second/2", foreground = true)
                assertTrue(second.first { it.superseded }.superseded)
                assertEquals("second/2", started.receive())
                finish.send(Unit)
                assertEquals("second/2", refreshed.first { it.complete }.replay?.archive?.matchId)
                assertEquals("first/1", started.receive())
                finish.send(Unit)
                assertEquals("first/1", first.first { it.complete }.replay?.archive?.matchId)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun onlySuccessfulCompletedReviewUnlocksPlayback() {
        val model = prepared("record")
        assertNull(ReplayPreparationState(model).playableReplay)
        assertNull(ReplayPreparationState(model, complete = true, error = "Text reader unavailable").playableReplay)
        assertNull(ReplayPreparationState(model, complete = true, superseded = true).playableReplay)
        assertNull(ReplayPreparationState(complete = true).playableReplay)
        assertSame(model, ReplayPreparationState(model, complete = true).playableReplay)
    }

    @Test fun unfinishedReadersBlockButMissingOptionalReferencesAreNotReadFailures() {
        assertNull(replayReaderBlocker(textDeferred = false, readerFailed = false, missingCrops = 0))
        assertNotNull(replayReaderBlocker(textDeferred = true, readerFailed = false, missingCrops = 0))
        assertNotNull(replayReaderBlocker(textDeferred = false, readerFailed = true, missingCrops = 0))
        assertNotNull(replayReaderBlocker(textDeferred = false, readerFailed = false, missingCrops = 1))
        assertFalse(ReplayAudioRecovery(unavailableReferences = listOf("Unbundled move")).hasReaderFailure)
        assertFalse(ReplayAudioRecovery(unavailableArtifacts = listOf(ReplayRetainedAudioRecovery.SELECTION_BOUND)).hasReaderFailure)
        assertTrue(ReplayAudioRecovery(unavailableArtifacts = listOf("missing-clip")).hasReaderFailure)
        assertTrue(ReplayAudioRecovery(sourceReadFailed = true).hasReaderFailure)
    }

    private fun prepared(key: String): PreparedReplay {
        val archive = MatchArchive(matchId = key, articles = emptyList())
        return PreparedReplay(archive, MatchReplayModel(archive), emptyList(), emptyMap(), emptyMap())
    }
}
