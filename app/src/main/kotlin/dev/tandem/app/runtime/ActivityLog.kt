package dev.tandem.app.runtime

import dev.tandem.agent.AgentEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One line in the activity list. */
data class Entry(val at: Long, val kind: Kind, val text: String) {
    enum class Kind { YOU, ACTION, FAILED, RESULT, NOTE }
}

/** The recent history of what was asked and done, kept in memory only. */
class ActivityLog(private val limit: Int = 200) {
    private val entries = MutableStateFlow<List<Entry>>(emptyList())
    val all: StateFlow<List<Entry>> = entries.asStateFlow()

    fun add(kind: Entry.Kind, text: String) {
        entries.value = (entries.value + Entry(System.currentTimeMillis(), kind, text)).takeLast(limit)
    }

    fun clear() {
        entries.value = emptyList()
    }

    fun record(event: AgentEvent) = when (event) {
        is AgentEvent.Heard -> add(Entry.Kind.YOU, event.text)
        is AgentEvent.TaskStarted -> Unit
        is AgentEvent.Steered -> add(Entry.Kind.NOTE, "Redirected: ${event.text}")
        is AgentEvent.Line -> add(if (event.ok) Entry.Kind.ACTION else Entry.Kind.FAILED, "${event.line}  →  ${event.result}")
        is AgentEvent.FirstAction -> add(Entry.Kind.NOTE, "First action after ${event.ms} ms")
        is AgentEvent.Finished -> add(Entry.Kind.RESULT, "${event.summary} (${event.steps} step${if (event.steps == 1) "" else "s"})")
        is AgentEvent.Stopped -> add(Entry.Kind.NOTE, event.reason)
        is AgentEvent.Failed -> add(Entry.Kind.FAILED, event.message)
    }
}
