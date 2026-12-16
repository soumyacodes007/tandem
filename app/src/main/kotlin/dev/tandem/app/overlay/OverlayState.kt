package dev.tandem.app.overlay

import dev.tandem.agent.Px
import dev.tandem.agent.Status
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** A countdown waiting for the user: true to go ahead, false to cancel. */
class ConfirmRequest(val text: String, val seconds: Int, val startedAt: Long) {
    val answer = CompletableDeferred<Boolean>()
}

/** What the overlay shows. Written by the agent's surface and the runtime, read by the UI. */
class OverlayState {
    val status = MutableStateFlow<Status>(Status.Idle)

    /** Live transcript while the user talks. */
    val heard = MutableStateFlow("")
    val listening = MutableStateFlow(false)

    /** Microphone level 0..1, for the listening animation. */
    val level = MutableStateFlow(0f)

    /** The last `say` / `done` message. */
    val message = MutableStateFlow<String?>(null)
    val confirm = MutableStateFlow<ConfirmRequest?>(null)
    val touches = MutableSharedFlow<Px>(extraBufferCapacity = 8)
}
