package dev.tandem.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SseReaderTest {

    @Test
    fun single_line_json_events_come_out_at_once() {
        val r = SseReader()
        assertEquals("""{"a":1}""", r.line("""data: {"a":1}"""))
        assertNull(r.line(""))
        assertEquals("[DONE]", r.line("data: [DONE]"))
    }

    @Test
    fun multi_line_events_wait_for_the_blank_line() {
        val r = SseReader()
        assertNull(r.line("event: message"))
        assertNull(r.line("data: {\"a\":"))
        assertNull(r.line("data: 1}"))
        assertNull(r.line(": comment"))
        assertEquals("{\"a\":\n1}", r.line(""))
    }
}
