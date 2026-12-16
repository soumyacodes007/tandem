package dev.tandem.agent

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentTest {

    private val calculator = screen(button(1, "1"), button(2, "×"), button(3, "="), app = "Calculator")

    private class Rig(val phone: FakePhone, val model: ScriptedModel, val surface: FakeSurface, val agent: Agent, val events: List<AgentEvent>)

    private fun TestScope.rig(model: ScriptedModel, phone: FakePhone = FakePhone(calculator), surface: FakeSurface = FakeSurface()): Rig {
        val events = mutableListOf<AgentEvent>()
        val agent = Agent(
            phone = phone.phone,
            model = model,
            surface = surface,
            scope = this,
            listener = { events += it },
            now = { testScheduler.currentTime },
        )
        return Rig(phone, model, surface, agent, events)
    }

    @Test
    fun runs_streamed_lines_in_order_and_finishes() = runTest {
        val r = rig(ScriptedModel.lines("open Calculator\ntap #1\ntap #2\ntap #1\ntap #3\ndone 1 x 1 = 1"))
        r.agent.submit("multiply one by one")
        advanceUntilIdle()
        assertEquals(listOf("open Calculator", "tap 1", "tap ×", "tap 1", "tap ="), r.phone.log)
        assertEquals(Status.Finished("1 x 1 = 1"), r.surface.last)
        assertEquals(listOf("1 x 1 = 1"), r.surface.said)
        assertFalse(r.agent.running.value)
        assertTrue(r.events.any { it is AgentEvent.Finished && it.steps == 1 })
    }

    @Test
    fun first_action_runs_while_the_reply_is_still_streaming() = runTest {
        val r = rig(ScriptedModel(listOf(listOf("tap #1\n", 5_000L, "done ok"))))
        r.agent.submit("press one")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("tap 1"), r.phone.log)
        assertTrue(r.agent.running.value)
        advanceUntilIdle()
        assertEquals(Status.Finished("ok"), r.surface.last)
    }

    @Test
    fun an_unreadable_line_skips_the_rest_and_is_reported() = runTest {
        val r = rig(ScriptedModel.lines("tap #1\nI will press two now\ntap #2", "done fine"))
        r.agent.submit("press keys")
        advanceUntilIdle()
        assertEquals(listOf("tap 1"), r.phone.log)
        assertEquals(2, r.model.requests.size)
        assertTrue(r.model.lastUserText().contains("not understood"))
    }

    @Test
    fun a_failed_line_skips_the_rest() = runTest {
        val r = rig(ScriptedModel.lines("tap #9\ntap #1", "done"))
        r.agent.submit("tap nine")
        advanceUntilIdle()
        assertTrue(r.phone.log.isEmpty())
        assertTrue(r.model.lastUserText().contains("there is no element #9"))
    }

    @Test
    fun risky_taps_get_a_countdown_and_cancelling_stops_the_task() = runTest {
        val phone = FakePhone(screen(button(1, "Message"), button(3, "Send"), app = "Messages"))
        val r = rig(ScriptedModel.lines("tap #3\ndone sent"), phone, FakeSurface(allow = false))
        r.agent.submit("send it")
        advanceUntilIdle()
        assertTrue(phone.log.isEmpty())
        assertEquals(listOf("Tap “Send”?"), r.surface.confirms)
        assertEquals(Status.Stopped("Cancelled"), r.surface.last)
        assertEquals(1, r.model.requests.size)
    }

    @Test
    fun a_confirm_line_covers_the_risky_tap_after_it() = runTest {
        val phone = FakePhone(screen(button(3, "Send"), app = "Messages"))
        val r = rig(ScriptedModel.lines("confirm Send hi to Sam\ntap #3\ndone sent"), phone)
        r.agent.submit("send hi to sam")
        advanceUntilIdle()
        assertEquals(listOf("Send hi to Sam"), r.surface.confirms)
        assertEquals(listOf("tap Send"), phone.log)
        assertEquals(Status.Finished("sent"), r.surface.last)
    }

    @Test
    fun with_asking_off_risky_taps_and_confirm_lines_just_run() = runTest {
        val phone = FakePhone(screen(button(3, "Send"), button(4, "Pay ₹499"), app = "Shop"))
        val surface = FakeSurface()
        val events = mutableListOf<AgentEvent>()
        val model = ScriptedModel.lines("confirm Send it\ntap #3\ntap #4\ndone ok")
        val agent = Agent(phone.phone, model, surface, this, AgentConfig(askLevel = AskLevel.NEVER), { events += it }, { testScheduler.currentTime })
        agent.submit("send and pay")
        advanceUntilIdle()
        assertEquals(listOf("tap Send", "tap Pay ₹499"), phone.log)
        assertTrue(surface.confirms.isEmpty())
    }

    @Test
    fun payments_only_asks_before_paying_but_not_sending() = runTest {
        val phone = FakePhone(screen(button(3, "Send"), button(4, "Pay ₹499"), app = "Shop"))
        val surface = FakeSurface()
        val model = ScriptedModel.lines("tap #3\ntap #4\ndone ok")
        val agent = Agent(phone.phone, model, surface, this, AgentConfig(askLevel = AskLevel.PAYMENTS), AgentListener.None, { testScheduler.currentTime })
        agent.submit("send and pay")
        advanceUntilIdle()
        assertEquals(listOf("tap Send", "tap Pay ₹499"), phone.log)
        assertEquals(listOf("Tap “Pay ₹499”?"), surface.confirms)
    }

    @Test
    fun short_requests_run_locally_without_the_model() = runTest {
        val r = rig(ScriptedModel.lines())
        r.agent.submit("go back")
        advanceUntilIdle()
        r.agent.submit("Open the Calculator app.")
        advanceUntilIdle()
        r.agent.submit("scroll down a bit")
        advanceUntilIdle()
        assertEquals(listOf("press back", "open calculator", "scroll down"), r.phone.log)
        assertEquals(0, r.model.requests.size)
    }

    @Test
    fun longer_requests_go_to_the_model() = runTest {
        val r = rig(ScriptedModel.lines("done ok"))
        r.agent.submit("open the calculator and multiply 12 by 12")
        advanceUntilIdle()
        assertEquals(1, r.model.requests.size)
    }

    @Test
    fun speaking_during_a_task_redirects_it() = runTest {
        val r = rig(ScriptedModel(listOf(listOf("tap #1\n", 10_000L, "tap #2\n"), listOf("done redirected"))))
        r.agent.submit("press one then times")
        advanceTimeBy(1_000)
        runCurrent()
        r.agent.hear("actually press equals", final = true)
        advanceUntilIdle()
        assertEquals(listOf("tap 1"), r.phone.log)
        assertEquals(2, r.model.requests.size)
        assertTrue(r.model.lastUserText().contains("The user just added: actually press equals"))
        assertEquals(Status.Finished("redirected"), r.surface.last)
    }

    @Test
    fun stop_ends_the_task_at_once() = runTest {
        val r = rig(ScriptedModel(listOf(listOf("tap #1\n", 10_000L, "tap #2\n"))))
        r.agent.submit("press keys")
        advanceTimeBy(1_000)
        runCurrent()
        r.agent.hear("stop", final = false)
        advanceUntilIdle()
        assertEquals(listOf("tap 1"), r.phone.log)
        assertFalse(r.agent.running.value)
        assertEquals(Status.Stopped("Stopped"), r.surface.last)
    }

    @Test
    fun an_element_that_disappeared_is_not_tapped() = runTest {
        val first = screen(button(1, "Next"), button(2, "Delete draft"), app = "Mail")
        val second = screen(button(1, "Inbox"), button(2, "Compose"), app = "Mail")
        val phone = FakePhone(first)
        phone.afterAction = { phone.current = second }
        val r = rig(ScriptedModel.lines("tap #1\ntap #2", "done"), phone)
        r.agent.submit("go next then delete")
        advanceUntilIdle()
        assertEquals(listOf("tap Next"), phone.log)
        assertTrue(r.model.requests[1].turns.last().text.contains("element #2 is gone"))
    }

    @Test
    fun an_element_that_moved_is_found_again() = runTest {
        val first = screen(button(1, "Search", top = 100), button(2, "Go", top = 300))
        val moved = screen(button(7, "Search", top = 100), button(8, "Go", top = 600))
        val phone = FakePhone(first)
        phone.afterAction = { phone.current = moved }
        val r = rig(ScriptedModel.lines("tap #1\ntap #2\ndone"), phone)
        r.agent.submit("search then go")
        advanceUntilIdle()
        assertEquals(listOf("tap Search", "tap Go"), phone.log)
    }

    @Test
    fun password_fields_are_refused() = runTest {
        val phone = FakePhone(screen(button(4, "Password", role = "field", password = true, editable = true), app = "Bank"))
        val r = rig(ScriptedModel.lines("type #4 hunter2", "done could not"), phone)
        r.agent.submit("log in")
        advanceUntilIdle()
        assertTrue(phone.log.isEmpty())
        assertTrue(r.model.lastUserText().contains("refusing to type into a password field"))
    }

    @Test
    fun replies_without_actions_are_nudged_then_the_task_fails() = runTest {
        val r = rig(ScriptedModel.lines("Sure, I can help.", "Of course.", "Happy to."))
        r.agent.submit("do something")
        advanceUntilIdle()
        assertEquals(3, r.model.requests.size)
        assertTrue(r.model.requests[1].turns.last().text.contains("no action lines"))
        assertTrue(r.surface.last is Status.Failed)
    }

    @Test
    fun the_screen_read_while_talking_is_used_for_the_first_step() = runTest {
        val r = rig(ScriptedModel.lines("done ok"))
        r.agent.hear("open the", final = false)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(1, r.phone.imageReads)
        r.agent.hear("open the calculator and add two numbers", final = true)
        advanceUntilIdle()
        assertEquals(1, r.model.requests.size)
        assertEquals(1, r.phone.imageReads)
    }

    @Test
    fun a_failing_model_is_retried_once() = runTest {
        val model = ScriptedModel.lines("done recovered")
        model.failuresBeforeSuccess = 1
        val r = rig(model)
        r.agent.submit("try something hard")
        advanceUntilIdle()
        assertEquals(Status.Finished("recovered"), r.surface.last)
    }

    @Test
    fun a_model_that_keeps_failing_fails_the_task() = runTest {
        val model = ScriptedModel.lines("done")
        model.failuresBeforeSuccess = 5
        val r = rig(model)
        r.agent.submit("try something hard")
        advanceUntilIdle()
        assertEquals(Status.Failed("network down"), r.surface.last)
        assertFalse(r.agent.running.value)
    }

    @Test
    fun the_step_limit_ends_a_task_that_never_finishes() = runTest {
        val model = ScriptedModel((1..40).map { listOf("scroll down") })
        val events = mutableListOf<AgentEvent>()
        val agent = Agent(FakePhone(calculator).phone, model, FakeSurface(), this, AgentConfig(maxSteps = 3), { events += it }, { testScheduler.currentTime })
        agent.submit("scroll forever please and thanks")
        advanceUntilIdle()
        assertEquals(3, model.requests.size)
        assertTrue(events.last() is AgentEvent.Failed)
    }
}
