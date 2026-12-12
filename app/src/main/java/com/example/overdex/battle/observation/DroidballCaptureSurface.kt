package com.example.overdex.battle.observation

import android.graphics.PixelFormat
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.util.Log

/** Reuses the authorized display; caller fences acquire/close and owns the reader pointer. */
internal fun replaceDroidballCaptureSurface(
    display: VirtualDisplay,
    previous: ImageReader,
    listener: ImageReader.OnImageAvailableListener,
    handler: Handler,
    width: Int,
    height: Int,
    setCurrentReader: (ImageReader) -> Unit,
) {
    val next = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    try {
        next.setOnImageAvailableListener(listener, handler)
        // The listener can fire as soon as the system attaches the surface.
        setCurrentReader(next)
        display.surface = next.surface
    } catch (error: Exception) {
        setCurrentReader(previous)
        runCatching { next.close() }
        throw error
    }
    runCatching { previous.setOnImageAvailableListener(null, null) }
        .onFailure { Log.w("DROIDBALL_VISUAL_HEALTH", "Could not detach retired reader listener", it) }
    runCatching { previous.close() }
        .onFailure { Log.w("DROIDBALL_VISUAL_HEALTH", "Could not close retired reader", it) }
}
