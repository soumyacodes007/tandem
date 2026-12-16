package dev.tandem.agent

import dev.tandem.actions.Action
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpeedTest {

    /** Enough labelled controls that the element list alone will do. */
    private val rich = screen(button(1, "Alarms"), button(2, "Timers"), button(3, "Stopwatch"), button(4, "Start"), app = "Clock")

    @Test
    fun screenshots_only_when_needed() = runTest {
        val phone = FakePhone(rich)
        val model = ScriptedModel.lines("tap #3", "look", "tap #9", "done ok")
        val events = mutableListOf<AgentEvent>()
        Agent(phone.phone, model, FakeSurface(), this, AgentConfig(), { events += it }, { testScheduler.currentTime }).submit("please begin timing with the stopwatch now")
        advanceUntilIdle()
        val images = model.requests.map { it.turns.last().image != null }
        // rich screen: none; after tap: none; after `look`: yes; after a failed line: yes
        assertEquals(listOf(false, false, true, true), images)
        assertTrue(model.requests[0].turns.last().text.contains("write `look` if you need to see the screen"))
        val timings = events.filterIsInstance<AgentEvent.StepTiming>()
        assertEquals(4, timings.size)
        assertNull(timings[0].imageMs)
        assertNotNull(timings[2].imageMs)
    }

    @Test
    fun thin_screens_always_get_a_screenshot() = runTest {
        val phone = FakePhone(screen(button(1, "OK"), app = "Game"))
        val model = ScriptedModel.lines("done ok")
        Agent(phone.phone, model, FakeSurface(), this, AgentConfig(), AgentListener.None, { testScheduler.currentTime }).submit("press the ok button there")
        advanceUntilIdle()
        assertNotNull(model.requests[0].turns.last().image)
    }

    @Test
    fun the_always_policy_sends_every_time() = runTest {
        val model = ScriptedModel.lines("tap #3", "done ok")
        Agent(FakePhone(rich).phone, model, FakeSurface(), this, AgentConfig(screenshots = ScreenshotPolicy.ALWAYS), AgentListener.None, { testScheduler.currentTime })
            .submit("please begin timing with the stopwatch now")
        advanceUntilIdle()
        assertTrue(model.requests.all { it.turns.last().image != null })
    }

    @Test
    fun shortcuts_run_through_the_phone() = runTest {
        val phone = FakePhone(rich)
        val model = ScriptedModel.lines("alarm 7:30 am\ndone set")
        Agent(phone.phone, model, FakeSurface(), this, AgentConfig(), AgentListener.None, { testScheduler.currentTime }).submit("wake me at half past seven tomorrow")
        advanceUntilIdle()
        assertEquals(listOf("shortcut Alarm(hour=7, minute=30, label=)"), phone.log)
    }

    @Test
    fun local_shortcut_commands() {
        fun act(s: String) = (LocalCommands.match(s) as? LocalCommand.Act)?.action
        assertEquals(Action.Alarm(7, 30), act("Set an alarm for 7:30 am"))
        assertEquals(Action.Alarm(18, 0), act("wake me up at 6 pm"))
        assertEquals(Action.Timer(300), act("set a timer for 5 minutes"))
        assertEquals(Action.Timer(5400), act("timer for 1 hour 30 minutes"))
        assertEquals(Action.Flashlight(true), act("Turn on the flashlight."))
        assertEquals(Action.Flashlight(false), act("torch off"))
        assertEquals(Action.OpenUrl("youtube.com"), act("open youtube.com"))
        assertEquals(Action.Navigate("the airport"), act("navigate to the airport"))
        assertEquals(Action.WebSearch("weather in delhi"), act("search for weather in delhi"))
        assertEquals(Action.Open("google maps"), act("open google maps"))
        assertNull(act("search settings for battery"))
    }

    @Test
    fun the_element_list_drops_repeats() {
        val s = Screen(
            1000, 2000,
            listOf(
                Element(1, "Send", "button", Bounds(0, 0, 100, 100), clickable = true),
                Element(2, "Send", "text", Bounds(0, 0, 100, 100)),
                Element(3, "", "image", Bounds(0, 200, 100, 300)),
                Element(4, "Hello there", "text", Bounds(0, 400, 100, 500)),
            ),
            app = "Chat",
        )
        val text = Prompt.describe(s, 50)
        assertTrue(text, text.contains("#1 button \"Send\""))
        assertFalse(text, text.contains("#2 "))
        assertFalse(text, text.contains("#3 "))
        assertTrue(text, text.contains("#4 text \"Hello there\""))
    }

    @Test
    fun a_shortcut_the_phone_cannot_do_falls_back_to_the_model() = runTest {
        val phone = FakePhone(rich)
        val noShortcuts = object : Phone by phone.phone {
            override suspend fun shortcut(action: Action): String? = null
        }
        val model = ScriptedModel.lines("open Clock\ndone timer set in Clock")
        Agent(noShortcuts, model, FakeSurface(), this, AgentConfig(), AgentListener.None, { testScheduler.currentTime }).submit("set a timer for 2 minutes")
        advanceUntilIdle()
        assertEquals(1, model.requests.size)
        assertEquals(listOf("open Clock"), phone.log)
    }
}
