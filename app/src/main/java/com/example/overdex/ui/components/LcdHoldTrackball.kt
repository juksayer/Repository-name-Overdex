package com.example.overdex.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

internal const val LCD_TRACKBALL_HOLD_MILLIS = 1_000L
internal const val LCD_TRACKBALL_VERTICAL_GAIN = 2.5f

/** Listen without stealing normal taps or swipes; take ownership only after the hold. */
@Composable
internal fun Modifier.lcdHoldTrackball(
    enabled: Boolean,
    onStart: (Offset) -> Unit,
    onMove: (Offset) -> Unit,
    onEnd: () -> Unit,
): Modifier {
    val start = rememberUpdatedState(onStart)
    val move = rememberUpdatedState(onMove)
    val end = rememberUpdatedState(onEnd)
    if (!enabled) return this
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val width = size.width.toFloat()
            val height = size.height.toFloat()
            fun inside(p: Offset) = p.x in 0f..<width && p.y in 0f..<height
            if (!inside(down.position)) return@awaitEachGesture
            var last = down.position
            val interrupted = withTimeoutOrNull(LCD_TRACKBALL_HOLD_MILLIS) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val contact = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!contact.pressed || event.changes.any { it.id != down.id && it.pressed } ||
                        !inside(contact.position) ||
                        (contact.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                        contact.historical.any { !inside(it.position) ||
                            (it.position - down.position).getDistance() > viewConfiguration.touchSlop } ||
                        (contact.isConsumed && contact.position != contact.previousPosition)
                    ) break
                    last = contact.position
                }
                true
            }
            if (interrupted != null) return@awaitEachGesture

            val finish = end.value
            start.value(Offset(last.x / width, last.y / height))
            var insidePad = true
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val contact = event.changes.firstOrNull { it.id == down.id } ?: break
                    event.changes.forEach { it.consume() }
                    if (!contact.pressed || event.changes.any { it.id != down.id && it.pressed }) break
                    fun sample(position: Offset) {
                        if (inside(position)) {
                            if (insidePad) {
                                val delta = position - last
                                if (delta != Offset.Zero) move.value(Offset(delta.x / width,
                                    delta.y / height * LCD_TRACKBALL_VERTICAL_GAIN))
                            }
                            last = position
                            insidePad = true
                        } else insidePad = false
                    }
                    contact.historical.forEach { sample(it.position) }
                    sample(contact.position)
                }
            } finally {
                finish()
            }
        }
    }
}
