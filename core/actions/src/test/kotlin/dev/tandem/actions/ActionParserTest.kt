package dev.tandem.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionParserTest {

    private fun action(line: String): Action {
        val result = ActionParser.parse(line)
        assertTrue("expected an action from `$line`, got $result", result is ParseResult.Parsed)
        return (result as ParseResult.Parsed).action
    }

    private fun invalid(line: String): String {
        val result = ActionParser.parse(line)
        assertTrue("expected `$line` to be invalid, got $result", result is ParseResult.Invalid)
        return (result as ParseResult.Invalid).reason
    }

    @Test
    fun taps_on_elements_and_points() {
        assertEquals(Action.Tap(Target.Element(12)), action("tap #12"))
        assertEquals(Action.Tap(Target.Element(12)), action("tap 12"))
        assertEquals(Action.Tap(Target.Element(3)), action("Click # 3"))
        assertEquals(Action.Tap(Target.Point(500, 250)), action("tap 500,250"))
        assertEquals(Action.Tap(Target.Point(500, 250)), action("tap (500, 250)"))
        assertEquals(Action.Tap(Target.Point(500, 250)), action("tap [500 250]"))
        assertEquals(Action.Tap(Target.Point(501, 250)), action("tap 500.6,250.2"))
    }

    @Test
    fun coordinates_must_be_on_the_grid() {
        assertTrue(invalid("tap 1200,300").contains("0-1000"))
        assertTrue(invalid("tap").contains("#N"))
    }

    @Test
    fun decoration_is_ignored() {
        assertEquals(Action.Tap(Target.Element(4)), action("- tap #4"))
        assertEquals(Action.Tap(Target.Element(4)), action("2. `tap #4`;"))
        assertEquals(ParseResult.Skip, ActionParser.parse("```"))
        assertEquals(ParseResult.Skip, ActionParser.parse("   "))
        assertEquals(ParseResult.Skip, ActionParser.parse("// thinking"))
    }

    @Test
    fun long_press_double_tap_and_swipe() {
        assertEquals(Action.LongPress(Target.Element(7)), action("hold #7"))
        assertEquals(Action.LongPress(Target.Point(100, 900), 1200), action("long-press 100,900 1.2s"))
        assertEquals(Action.DoubleTap(Target.Point(10, 20)), action("double 10,20"))
        assertEquals(Action.Swipe(Target.Point(500, 800), Target.Point(500, 200)), action("swipe 500,800 500,200"))
        assertEquals(Action.Swipe(Target.Point(500, 800), Target.Point(500, 200), 900), action("swipe 500,800 500,200 900ms"))
        assertTrue(invalid("swipe 500,800").contains("two points"))
    }

    @Test
    fun scrolling() {
        assertEquals(Action.Scroll(Direction.DOWN), action("scroll down"))
        assertEquals(Action.Scroll(Direction.UP, Target.Element(5)), action("scroll up #5"))
        assertEquals(Action.Scroll(Direction.LEFT, Target.Element(5)), action("scroll #5 left"))
        assertEquals(Action.Scroll(Direction.DOWN), action("scroll"))
    }

    @Test
    fun typing() {
        assertEquals(Action.Type("hello world"), action("type hello world"))
        assertEquals(Action.Type("hello world"), action("type \"hello world\""))
        assertEquals(Action.Type("a \"quote\"", Target.Element(4)), action("type #4 \"a \\\"quote\\\"\""))
        assertEquals(Action.Type("line one\nline two"), action("type line one\\nline two"))
        assertEquals(Action.Type("12 eggs"), action("type 12 eggs"))
        assertEquals(Action.Type("“curly”"), action("input ““curly””"))
        assertTrue(invalid("type").contains("needs text"))
    }

    @Test
    fun keys() {
        assertEquals(Action.Press(Key.BACK), action("press back"))
        assertEquals(Action.Press(Key.BACK), action("back"))
        assertEquals(Action.Press(Key.RECENTS), action("press recent apps"))
        assertEquals(Action.Press(Key.ENTER), action("press search"))
        assertEquals(Action.Press(Key.QUICK_SETTINGS), action("press quick-settings"))
        assertTrue(invalid("press volume_up").contains("unknown key"))
    }

    @Test
    fun open_wait_and_messages() {
        assertEquals(Action.Open("Google Chrome"), action("open Google Chrome"))
        assertEquals(Action.Open("Settings"), action("launch \"Settings\""))
        assertEquals(Action.Wait(1500), action("wait 1.5s"))
        assertEquals(Action.Wait(5000), action("wait 20000"))
        assertEquals(Action.Wait(500), action("wait"))
        assertEquals(Action.Say("Found it"), action("say Found it"))
        assertEquals(Action.Confirm("Send the message to Sam"), action("confirm Send the message to Sam"))
        assertEquals(Action.Done("12 x 12 = 144"), action("done 12 x 12 = 144"))
        assertEquals(Action.Done(""), action("done"))
    }

    @Test
    fun shortcuts_and_look() {
        assertEquals(Action.Look, action("look"))
        assertEquals(Action.Alarm(7, 30), action("alarm 7:30"))
        assertEquals(Action.Alarm(18, 45, "gym"), action("alarm 6:45 pm gym"))
        assertEquals(Action.Alarm(0, 15), action("alarm 12:15 am"))
        assertEquals(Action.Timer(300), action("timer 5m"))
        assertEquals(Action.Timer(5400), action("timer 1h30m"))
        assertEquals(Action.Timer(90), action("timer 90s"))
        assertEquals(Action.OpenUrl("https://example.com"), action("url https://example.com"))
        assertEquals(Action.Navigate("Delhi airport"), action("navigate Delhi airport"))
        assertEquals(Action.WebSearch("weather today"), action("search_web weather today"))
        assertEquals(Action.Flashlight(false), action("flashlight off"))
        assertEquals(Action.Dial("+911234567890"), action("dial +91 12345 67890"))
        assertTrue(invalid("alarm soon").contains("alarm needs a time"))
        assertTrue(invalid("dial Mom").contains("phone number"))
    }

    @Test
    fun prose_is_invalid_with_a_reason() {
        assertTrue(invalid("I will now open the calculator").contains("unknown action"))
    }

    @Test
    fun harmless_actions() {
        assertTrue(action("open Chrome").isHarmless)
        assertTrue(action("scroll down").isHarmless)
        assertTrue(action("press home").isHarmless)
        assertTrue(!action("tap #3").isHarmless)
        assertTrue(!action("type hi").isHarmless)
        assertTrue(!action("press enter").isHarmless)
    }
}
