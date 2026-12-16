package dev.tandem.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LineAssemblerTest {

    @Test
    fun lines_complete_as_their_newline_arrives() {
        val a = LineAssembler()
        assertEquals(emptyList<String>(), a.feed("open Calc"))
        assertEquals(listOf("open Calculator"), a.feed("ulator\ntap"))
        assertEquals("tap", a.partial())
        assertEquals(listOf("tap #4", "tap #9"), a.feed(" #4\r\ntap #9\n"))
        assertEquals(listOf(""), a.feed("\n"))
        a.feed("done 144")
        assertEquals("done 144", a.finish())
        assertNull(a.finish())
    }

    @Test
    fun blank_tail_is_dropped() {
        val a = LineAssembler()
        a.feed("tap #1\n   ")
        assertNull(a.finish())
    }
}
