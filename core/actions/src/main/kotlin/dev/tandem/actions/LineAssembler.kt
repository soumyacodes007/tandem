package dev.tandem.actions

/**
 * Turns a streamed reply into complete lines as soon as each one ends, so the first action can
 * run while the model is still writing the rest.
 */
class LineAssembler {
    private val pending = StringBuilder()

    /** Adds a chunk of streamed text and returns the lines it completed (without newlines). */
    fun feed(chunk: String): List<String> {
        if (chunk.isEmpty()) return emptyList()
        pending.append(chunk)
        val lines = mutableListOf<String>()
        while (true) {
            val end = pending.indexOf('\n')
            if (end < 0) break
            lines += pending.substring(0, end).trimEnd('\r')
            pending.delete(0, end + 1)
        }
        return lines
    }

    /** The last line, which has no newline after it. Call once the stream has ended. */
    fun finish(): String? {
        val last = pending.toString().trimEnd('\r')
        pending.clear()
        return last.ifBlank { null }
    }

    /** Text received but not yet part of a complete line. */
    fun partial(): String = pending.toString()
}
