package dev.tandem.app.overlay

import android.os.SystemClock
import dev.tandem.agent.Px
import dev.tandem.agent.Status
import dev.tandem.agent.Surface
import kotlinx.coroutines.withTimeoutOrNull

/** The agent's [Surface]: updates [OverlayState] and optionally speaks messages. */
class OverlaySurface(
    private val state: OverlayState,
    private val speak: (String) -> Unit,
) : Surface {

    override fun status(status: Status) {
        if (status is Status.Thinking || status is Status.Acting) state.heard.value = ""
        state.status.value = status
    }

    override fun touch(at: Px) {
        state.touches.tryEmit(at)
    }

    override fun say(text: String) {
        state.message.value = text
        speak(text)
    }

    /** The countdown runs out to "go ahead"; Cancel answers false, "Do it now" true. */
    override suspend fun confirm(text: String, seconds: Int): Boolean {
        val request = ConfirmRequest(text, seconds, SystemClock.uptimeMillis())
        state.confirm.value = request
        return try {
            withTimeoutOrNull(seconds * 1000L) { request.answer.await() } ?: true
        } finally {
            if (state.confirm.value === request) state.confirm.value = null
        }
    }
}
