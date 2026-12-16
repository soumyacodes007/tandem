package dev.tandem.app.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import dev.tandem.agent.Px
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Finger gestures through the accessibility service. Each call returns once Android has played it. */
class Gestures(private val service: AccessibilityService) {

    suspend fun tap(at: Px): Boolean = play(stroke(at, at, 0, TAP_MS))

    suspend fun doubleTap(at: Px): Boolean = play(stroke(at, at, 0, TAP_MS), stroke(at, at, DOUBLE_GAP_MS, TAP_MS))

    suspend fun longPress(at: Px, ms: Int): Boolean = play(stroke(at, at, 0, ms.toLong().coerceIn(400, 5_000)))

    suspend fun swipe(from: Px, to: Px, ms: Int): Boolean = play(stroke(from, to, 0, ms.toLong().coerceIn(80, 3_000)))

    private fun stroke(from: Px, to: Px, start: Long, duration: Long): GestureDescription.StrokeDescription {
        val path = Path().apply {
            moveTo(from.x, from.y)
            // A zero-length path is a tap; a tiny move keeps some devices from ignoring it.
            if (from == to) lineTo(to.x + 0.5f, to.y + 0.5f) else lineTo(to.x, to.y)
        }
        return GestureDescription.StrokeDescription(path, start, duration)
    }

    private suspend fun play(vararg strokes: GestureDescription.StrokeDescription): Boolean {
        val gesture = GestureDescription.Builder().apply { strokes.forEach { addStroke(it) } }.build()
        return suspendCancellableCoroutine { continuation ->
            val callback = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) {
                    if (continuation.isActive) continuation.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription) {
                    if (continuation.isActive) continuation.resume(false)
                }
            }
            if (!service.dispatchGesture(gesture, callback, null) && continuation.isActive) continuation.resume(false)
        }
    }

    private companion object {
        const val TAP_MS = 60L
        const val DOUBLE_GAP_MS = 140L
    }
}
