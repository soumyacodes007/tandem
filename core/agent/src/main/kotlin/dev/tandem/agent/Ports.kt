package dev.tandem.agent

import dev.tandem.actions.Direction
import dev.tandem.actions.Key
import kotlinx.coroutines.flow.Flow

/** The device the agent acts on. On Android this is the accessibility service. */
interface Phone {
    /** Reads the screen; [withImage] adds a JPEG screenshot (slower). */
    suspend fun observe(withImage: Boolean): Screen

    /** Taps at [at]; [element] is the element there, when known, so the phone may click it directly. */
    suspend fun tap(at: Px, element: Element?): Boolean
    suspend fun doubleTap(at: Px): Boolean
    suspend fun longPress(at: Px, ms: Int): Boolean
    suspend fun swipe(from: Px, to: Px, ms: Int): Boolean

    /** Scrolls [element] (or the main scrollable area) so content further [direction] comes into view. */
    suspend fun scroll(direction: Direction, element: Element?): Boolean

    /** Replaces the text of [element] (or the focused field). */
    suspend fun type(text: String, element: Element?): TypeResult
    suspend fun press(key: Key): Boolean
    suspend fun openApp(name: String): OpenResult

    /** Only a screenshot (JPEG), for when the element list was already read. */
    suspend fun screenshot(): ByteArray? = observe(withImage = true).image

    /**
     * Waits until the screen has been still for [quietMs] (at most [maxMs]). False when this phone
     * cannot tell, and the agent falls back to comparing reads.
     */
    suspend fun waitForQuiet(quietMs: Long, maxMs: Long): Boolean = false

    /** Runs a shortcut action (alarm, timer, url…); what happened, or null when not supported. */
    suspend fun shortcut(action: dev.tandem.actions.Action): String? = null
}

sealed interface TypeResult {
    data object Typed : TypeResult
    data object NoField : TypeResult
    data object Password : TypeResult
}

sealed interface OpenResult {
    data class Opened(val label: String) : OpenResult
    data class NotFound(val similar: List<String>) : OpenResult
}

enum class Role { USER, ASSISTANT }

/** One message of the conversation with the model. */
class Turn(val role: Role, val text: String, val image: ByteArray? = null)

class ModelRequest(val system: String, val turns: List<Turn>)

/** A model that answers in action lines, streamed as text chunks. */
fun interface ActionModel {
    fun stream(request: ModelRequest): Flow<String>

    /** Opens the network connection early, so the first request starts faster. Optional. */
    fun warmUp() {}
}

/** What the user sees. Implemented by the overlay on Android. */
interface Surface {
    fun status(status: Status)

    /** Shows where the agent is about to touch. */
    fun touch(at: Px) {}

    /** A message for the user, from `say` or `done`. */
    fun say(text: String) {}

    /** Shows [text] with a [seconds] countdown; true to go ahead, false if the user cancelled. */
    suspend fun confirm(text: String, seconds: Int): Boolean
}

sealed interface Status {
    data object Idle : Status
    data class Listening(val heard: String) : Status
    data object Thinking : Status
    data class Acting(val what: String) : Status
    data class Finished(val summary: String) : Status
    data class Stopped(val reason: String) : Status
    data class Failed(val message: String) : Status
}
