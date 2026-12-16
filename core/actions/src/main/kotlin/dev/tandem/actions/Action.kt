package dev.tandem.actions

/** Where an action lands: an element from the numbered on-screen list, or a grid point. */
sealed interface Target {
    /** Element `#id` from the list the model was given with the screenshot. */
    data class Element(val id: Int) : Target {
        override fun toString() = "#$id"
    }

    /** A point on the 0–[GRID] grid. */
    data class Point(val x: Int, val y: Int) : Target {
        override fun toString() = "$x,$y"
    }
}

enum class Direction { UP, DOWN, LEFT, RIGHT }

/** System keys and buttons the phone can press without touching the screen. */
enum class Key(val spoken: String) {
    BACK("back"),
    HOME("home"),
    RECENTS("recent apps"),
    NOTIFICATIONS("notifications"),
    QUICK_SETTINGS("quick settings"),

    /** The keyboard's action key in the focused field (go, search, next, send…). */
    ENTER("enter"),
    POWER_MENU("power menu"),
    LOCK("lock screen"),
}

/** One line of the action language, parsed. */
sealed interface Action {
    /** Short present-tense description for captions, e.g. "Tapping #12". */
    fun describe(): String

    data class Open(val app: String) : Action {
        override fun describe() = "Opening $app"
    }

    data class Tap(val target: Target) : Action {
        override fun describe() = "Tapping $target"
    }

    data class DoubleTap(val target: Target) : Action {
        override fun describe() = "Double-tapping $target"
    }

    data class LongPress(val target: Target, val ms: Int = DEFAULT_LONG_PRESS_MS) : Action {
        override fun describe() = "Long-pressing $target"
    }

    data class Swipe(val from: Target.Point, val to: Target.Point, val ms: Int = DEFAULT_SWIPE_MS) : Action {
        override fun describe() = "Swiping"
    }

    /** `scroll down` reveals what is further down, like a finger moving up. */
    data class Scroll(val direction: Direction, val target: Target? = null) : Action {
        override fun describe() = "Scrolling ${direction.name.lowercase()}"
    }

    /** Puts [text] in the field (the focused one when [target] is null), replacing what was there. */
    data class Type(val text: String, val target: Target? = null) : Action {
        override fun describe() = "Typing"
    }

    data class Press(val key: Key) : Action {
        override fun describe() = "Pressing ${key.spoken}"
    }

    data class Wait(val ms: Int) : Action {
        override fun describe() = "Waiting"
    }

    /** A short message for the user (shown, and spoken if voice replies are on). */
    data class Say(val text: String) : Action {
        override fun describe() = text
    }

    /** Shows [text] with a countdown the user can cancel; cancelling skips the rest of the reply. */
    data class Confirm(val text: String) : Action {
        override fun describe() = text
    }

    data class Done(val summary: String) : Action {
        override fun describe() = summary.ifBlank { "Done" }
    }

    companion object {
        const val DEFAULT_LONG_PRESS_MS = 650
        const val DEFAULT_SWIPE_MS = 350
        const val MAX_WAIT_MS = 5_000
    }
}

/** Actions that change nothing the user would mind, so they may run before the request is complete. */
val Action.isHarmless: Boolean
    get() = when (this) {
        is Action.Open, is Action.Scroll, is Action.Wait -> true
        is Action.Press -> key == Key.BACK || key == Key.HOME || key == Key.RECENTS
        else -> false
    }

/** Actions that talk to the user rather than the phone. */
val Action.isMessage: Boolean
    get() = this is Action.Say || this is Action.Done || this is Action.Confirm
