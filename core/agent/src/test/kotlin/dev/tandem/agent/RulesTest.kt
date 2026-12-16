package dev.tandem.agent

import dev.tandem.actions.Action
import dev.tandem.actions.Direction
import dev.tandem.actions.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {

    @Test
    fun local_commands() {
        assertEquals(LocalCommand.Stop, LocalCommands.match("Stop!"))
        assertEquals(LocalCommand.Stop, LocalCommands.match("never mind"))
        assertEquals(LocalCommand.Act(Action.Press(Key.BACK)), LocalCommands.match("Go back, please."))
        assertEquals(LocalCommand.Act(Action.Press(Key.HOME)), LocalCommands.match("okay go home"))
        assertEquals(LocalCommand.Act(Action.Scroll(Direction.UP)), LocalCommands.match("scroll up a little"))
        assertEquals(LocalCommand.Act(Action.Press(Key.NOTIFICATIONS)), LocalCommands.match("show my notifications"))
        assertEquals(LocalCommand.Act(Action.Open("google maps")), LocalCommands.match("Open Google Maps"))
        assertEquals(LocalCommand.Act(Action.Open("spotify")), LocalCommands.match("launch the Spotify app"))
        assertNull(LocalCommands.match("open spotify and play jazz"))
        assertNull(LocalCommands.match("open a new tab in chrome with the weather"))
        assertNull(LocalCommands.match("what's the weather"))
        assertTrue(LocalCommands.isStop("cancel that"))
        assertFalse(LocalCommands.isStop("stop the music"))
    }

    @Test
    fun risk_words() {
        assertTrue(RiskGate.isRisky("Send"))
        assertTrue(RiskGate.isRisky("Send message"))
        assertTrue(RiskGate.isRisky("Place order"))
        assertTrue(RiskGate.isRisky("Delete"))
        assertTrue(RiskGate.isRisky("Pay ₹499"))
        assertTrue(RiskGate.isRisky("Post"))
        assertFalse(RiskGate.isRisky("Posts"))
        assertFalse(RiskGate.isRisky("Orders"))
        assertFalse(RiskGate.isRisky("Share"))
        assertFalse(RiskGate.isRisky("Settings"))
        assertFalse(RiskGate.isRisky(""))
    }

    @Test
    fun screen_description_lists_elements_on_the_grid() {
        val s = Screen(
            1000, 2000,
            listOf(
                Element(1, "Search", "field", Bounds(0, 0, 1000, 200), editable = true, focused = true),
                Element(2, "Wi-Fi", "switch", Bounds(0, 1000, 1000, 1200), checked = true),
            ),
            app = "Settings",
            keyboardVisible = true,
        )
        val text = Prompt.describe(s, maxElements = 10)
        assertTrue(text, text.contains("App: Settings  (keyboard open)"))
        assertTrue(text, text.contains("#1 field \"Search\" [focused] @ 500,50"))
        assertTrue(text, text.contains("#2 switch \"Wi-Fi\" [on] @ 500,550"))
    }

    @Test
    fun grid_points_map_to_pixels() {
        val s = Screen(1081, 2401, emptyList())
        assertEquals(Px(540f, 1200f), s.toPixels(dev.tandem.actions.Target.Point(500, 500)))
        assertEquals(Px(1080f, 2400f), s.toPixels(dev.tandem.actions.Target.Point(1000, 1000)))
    }
}
