package dev.tandem.agent

import dev.tandem.actions.Action
import dev.tandem.actions.Direction
import dev.tandem.actions.Key

/** A request simple enough to handle without a model. */
sealed interface LocalCommand {
    data object Stop : LocalCommand
    data class Act(val action: Action) : LocalCommand
}

/**
 * Recognises short, complete requests ("go back", "scroll down", "open Chrome", "stop") so they
 * run instantly, cost nothing and work without an API key. Anything longer goes to the model.
 */
object LocalCommands {

    fun match(utterance: String): LocalCommand? {
        val s = normalize(utterance)
        if (s.isEmpty()) return null
        if (s in STOP) return LocalCommand.Stop
        FIXED[s]?.let { return LocalCommand.Act(it) }
        SCROLL.matchEntire(s)?.let { m ->
            val direction = Direction.valueOf(m.groupValues[1].uppercase())
            return LocalCommand.Act(Action.Scroll(direction))
        }
        OPEN.matchEntire(s)?.let { m ->
            val app = m.groupValues[2].trim()
            val words = app.split(' ')
            if (words.size <= 4 && words.none { it in JOINERS }) return LocalCommand.Act(Action.Open(app))
        }
        return null
    }

    /** True when the whole utterance means "stop" (checked on partial speech too). */
    fun isStop(utterance: String): Boolean = normalize(utterance) in STOP

    private fun normalize(text: String): String {
        var s = text.lowercase().replace(Regex("[^\\p{L}\\p{N}' ]+"), " ").replace(Regex("\\s+"), " ").trim()
        for (prefix in POLITE_PREFIXES) if (s.startsWith("$prefix ")) s = s.removePrefix("$prefix ").trim()
        s = s.removeSuffix(" please").removeSuffix(" now").trim()
        return s
    }

    private val POLITE_PREFIXES = listOf("please", "ok", "okay", "hey tandem", "tandem", "can you", "could you")

    private val STOP = setOf(
        "stop", "stop it", "stop that", "cancel", "cancel that", "never mind", "nevermind", "abort", "that's enough", "enough",
    )

    private val FIXED: Map<String, Action> = buildMap {
        for (s in listOf("back", "go back", "press back")) put(s, Action.Press(Key.BACK))
        for (s in listOf("home", "go home", "go to home", "home screen", "go to the home screen", "press home")) put(s, Action.Press(Key.HOME))
        for (s in listOf("recents", "recent apps", "show recent apps", "show recents", "app switcher")) put(s, Action.Press(Key.RECENTS))
        for (s in listOf("notifications", "show notifications", "open notifications", "show my notifications")) {
            put(s, Action.Press(Key.NOTIFICATIONS))
        }
        for (s in listOf("quick settings", "open quick settings", "show quick settings")) put(s, Action.Press(Key.QUICK_SETTINGS))
        for (s in listOf("lock the phone", "lock my phone", "lock the screen", "lock screen", "lock phone")) put(s, Action.Press(Key.LOCK))
    }

    private val SCROLL = Regex("""(?:scroll|swipe|go) (up|down|left|right)(?: a bit| a little| more)?""")
    private val OPEN = Regex("""(open|launch|start) (?:the )?(.+?)(?: app)?""")
    private val JOINERS = setOf("and", "then", "to", "with", "for", "in", "on", "about")
}
