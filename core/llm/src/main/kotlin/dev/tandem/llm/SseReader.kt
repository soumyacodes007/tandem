package dev.tandem.llm

/**
 * Server-sent events, fed one line at a time; returns each event's data once it is complete.
 *
 * Per the spec an event ends at a blank line and may span several `data:` lines. Nearly every
 * model API sends one complete JSON object per event, so such a line is returned at once
 * instead of waiting for the blank line: one less round of buffering per token.
 */
internal class SseReader {
    private val data = StringBuilder()

    fun line(line: String): String? {
        if (line.isEmpty()) return flush()
        if (line.startsWith(":")) return null
        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        if (field != "data") return null
        val value = if (colon < 0) "" else line.substring(colon + 1).removePrefix(" ")
        if (data.isEmpty() && (value == "[DONE]" || (value.startsWith("{") && value.endsWith("}")))) return value
        if (data.isNotEmpty()) data.append('\n')
        data.append(value)
        return null
    }

    private fun flush(): String? {
        if (data.isEmpty()) return null
        val out = data.toString()
        data.clear()
        return out
    }
}
