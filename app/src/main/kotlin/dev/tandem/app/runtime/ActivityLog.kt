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

    private fun timing(t: AgentEvent.StepTiming): String = buildList {
        if (t.settleMs > 0) add("settle ${t.settleMs} ms")
        add("screen ${t.readMs} ms")
        add(t.imageMs?.let { "screenshot $it ms" } ?: "no screenshot")
        t.firstWordMs?.let { add("model ${seconds(it)}") }
        t.firstActionMs?.let { add("first action ${seconds(it)}") }
    }.joinToString(" · ", prefix = "Step ${t.step}: ")

    private fun seconds(ms: Long) = if (ms < 1000) "$ms ms" else "%.1f s".format(ms / 1000.0)

    fun record(event: AgentEvent) = when (event) {
        is AgentEvent.Heard -> add(Entry.Kind.YOU, event.text)
        is AgentEvent.TaskStarted -> Unit
        is AgentEvent.Steered -> add(Entry.Kind.NOTE, "Redirected: ${event.text}")
        is AgentEvent.Line -> add(if (event.ok) Entry.Kind.ACTION else Entry.Kind.FAILED, "${event.line}  →  ${event.result}")
        is AgentEvent.FirstAction -> Unit
        is AgentEvent.StepTiming -> add(Entry.Kind.NOTE, timing(event))
        is AgentEvent.Finished -> add(Entry.Kind.RESULT, "${event.summary} (${event.steps} step${if (event.steps == 1) "" else "s"})")
        is AgentEvent.Stopped -> add(Entry.Kind.NOTE, event.reason)
        is AgentEvent.Failed -> add(Entry.Kind.FAILED, event.message)
    }
}
