package dev.tandem.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WireTest {

    @Test
    fun deltas() {
        assertEquals("hi", Wire.delta("""{"choices":[{"delta":{"content":"hi"}}]}"""))
        assertEquals("ab", Wire.delta("""{"choices":[{"delta":{"content":[{"type":"text","text":"a"},{"type":"text","text":"b"}]}}]}"""))
        assertNull(Wire.delta("""{"choices":[{"delta":{"content":null}}]}"""))
        assertNull(Wire.delta("""{"choices":[]}"""))
        assertNull(Wire.delta("""{"usage":{"total_tokens":12}}"""))
        assertNull(Wire.delta("not json"))
    }

    @Test
    fun http_errors() {
        assertEquals("HTTP 429 (rate limited or out of credit): slow down", Wire.httpError(429, """{"error":{"message":"slow down"}}"""))
        assertEquals("HTTP 500: oops", Wire.httpError(500, "oops"))
        assertEquals("HTTP 404 (check the model name and the address)", Wire.httpError(404, ""))
    }
}
