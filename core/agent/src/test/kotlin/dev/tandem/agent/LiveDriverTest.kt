package dev.tandem.agent

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveDriverTest {

    private val calculator = screen(button(1, "1"), button(2, "×"), button(3, "="), app = "Calculator")

    @Test
    fun look_returns_elements_and_a_screenshot() = runTest {
        val driver = LiveDriver(FakePhone(calculator).phone, FakeSurface())
        val result = driver.look()
        assertTrue(result.text, result.text.contains("App: Calculator") && result.text.contains("#2 button \"×\""))
        assertNotNull(result.image)
    }

    @Test
    fun phone_runs_lines_and_returns_the_new_screen() = runTest {
        val phone = FakePhone(calculator)
        val result = LiveDriver(phone.phone, FakeSurface()).run("tap #1\ntap #2\ntap #1\ntap #3")
        assertEquals(listOf("tap 1", "tap ×", "tap 1", "tap ="), phone.log)
        assertTrue(result.text, result.text.contains("tap #3 -> ok") && result.text.contains("Screen now:"))
        assertNotNull(result.image)
    }

    @Test
    fun a_failure_stops_the_rest() = runTest {
        val phone = FakePhone(calculator)
        val result = LiveDriver(phone.phone, FakeSurface()).run("tap #9\ntap #1")
        assertTrue(phone.log.isEmpty())
        assertTrue(result.text, result.text.contains("there is no element #9"))
    }

    @Test
    fun risky_taps_still_get_the_countdown() = runTest {
        val phone = FakePhone(screen(button(3, "Send"), app = "Messages"))
        val surface = FakeSurface(allow = false)
        val result = LiveDriver(phone.phone, surface).run("tap #3")
        assertTrue(phone.log.isEmpty())
        assertTrue(result.cancelled)
        assertEquals(listOf("Tap “Send”?"), surface.confirms)
    }

    @Test
    fun silent_and_talking_instructions() {
        val silent = LivePrompt.instructions(talkBack = false)
        assertTrue(silent.contains("Work silently") && silent.contains("Tools:") && silent.contains("open APP"))
        val talking = LivePrompt.instructions(talkBack = true)
        assertTrue(talking.contains("Speak briefly") && !talking.contains("Work silently"))
    }

    @Test
    fun done_is_reported() = runTest {
        val result = LiveDriver(FakePhone(calculator).phone, FakeSurface()).run("tap #1\ndone pressed one")
        assertEquals("pressed one", result.finished)
    }
}
