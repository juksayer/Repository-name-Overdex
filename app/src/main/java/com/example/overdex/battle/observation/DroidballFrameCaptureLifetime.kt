package com.example.overdex.battle.observation

/** Keeps the native capture resources alive until the frame callback closes its Image. */
internal class DroidballFrameCaptureLifetime {
    private val lock = Any()
    private var frameInFlight = false
    private var releaseAfterFrame: (() -> Unit)? = null

    @Volatile var isAcceptingFrames = true
        private set

    fun tryBeginFrame(): Boolean = synchronized(lock) {
        if (!isAcceptingFrames) return@synchronized false
        check(!frameInFlight) // The ImageReader uses a single capture handler.
        frameInFlight = true
        true
    }

    /** Serializes a surface swap against the acquire/close interval. */
    fun tryRunWhileIdle(block: () -> Unit): Boolean = synchronized(lock) {
        if (!isAcceptingFrames || frameInFlight) return@synchronized false
        block()
        true
    }

    fun endFrame() {
        val release = synchronized(lock) {
            frameInFlight = false
            releaseAfterFrame.also { releaseAfterFrame = null }
        }
        release?.invoke()
    }

    fun stop(release: () -> Unit) {
        synchronized(lock) {
            if (!isAcceptingFrames) return
            isAcceptingFrames = false
            if (frameInFlight) {
                releaseAfterFrame = release
                return
            }
        }
        release()
    }
}
