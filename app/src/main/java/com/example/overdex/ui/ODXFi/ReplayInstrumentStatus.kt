package com.example.overdex.ui.ODXFi

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf

internal enum class ReplayInstrumentStatus {
    Preparing, Ready, NeedsReview, Unavailable;

    companion object {
        fun forPlayback(
            complete: Boolean, hasScene: Boolean, reviewPrompt: Boolean = false,
        ): ReplayInstrumentStatus =
            when {
                !complete -> Preparing
                !hasScene -> Unavailable
                reviewPrompt -> NeedsReview
                else -> Ready
            }
    }
}

internal val LocalReplayInstrumentStatus = staticCompositionLocalOf<MutableState<ReplayInstrumentStatus?>?> { null }

/** A Replay view owns its status only while it is on the CRT. */
@Composable
internal fun PublishReplayInstrumentStatus(status: ReplayInstrumentStatus) {
    val publisher = LocalReplayInstrumentStatus.current ?: return
    SideEffect { publisher.value = status }
    DisposableEffect(publisher) { onDispose { publisher.value = null } }
}
