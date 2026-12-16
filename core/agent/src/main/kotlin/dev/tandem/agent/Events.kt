package dev.tandem.agent

/** A record of what happened, for the activity list and logs. */
sealed interface AgentEvent {
    data class Heard(val text: String) : AgentEvent
    data class TaskStarted(val task: String) : AgentEvent
    data class Steered(val text: String) : AgentEvent
    data class Line(val line: String, val result: String, val ok: Boolean) : AgentEvent

    /** Milliseconds from asking the model to the first action of a reply. */
    data class FirstAction(val step: Int, val ms: Long) : AgentEvent

    /**
     * Where one step's time went: waiting for the screen to settle, reading it, the screenshot
     * (null when none was sent), the model's first word, and its first action (null if none).
     */
    data class StepTiming(
        val step: Int,
        val settleMs: Long,
        val readMs: Long,
        val imageMs: Long?,
        val firstWordMs: Long?,
        val firstActionMs: Long?,
    ) : AgentEvent
    data class Finished(val summary: String, val steps: Int) : AgentEvent
    data class Stopped(val reason: String) : AgentEvent
    data class Failed(val message: String) : AgentEvent
}

fun interface AgentListener {
    fun onEvent(event: AgentEvent)

    companion object {
        val None = AgentListener { }
    }
}
