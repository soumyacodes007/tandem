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
        shortcut(light(utterance))?.let { return LocalCommand.Act(it) }
        OPEN.matchEntire(s)?.let { m ->
            val app = m.groupValues[2].trim()
            val words = app.split(' ')
            if (words.size <= 4 && words.none { it in JOINERS }) return LocalCommand.Act(Action.Open(app))
        }
        return null
    }

    /** Alarms, timers, flashlight, web addresses, directions and web searches said in full. */
    private fun shortcut(s: String): Action? {
        ALARM.matchEntire(s)?.let { m ->
            val (time, _) = dev.tandem.actions.Shortcuts.time(m.groupValues[1]) ?: return null
            return Action.Alarm(time.first, time.second)
        }
        TIMER.matchEntire(s)?.let { m -> dev.tandem.actions.Shortcuts.seconds(m.groupValues[1])?.let { return Action.Timer(it) } }
        FLASHLIGHT.matchEntire(s)?.let { m -> return Action.Flashlight(m.groupValues[1] == "on" || m.groupValues[2] == "on") }
        URL.matchEntire(s)?.let { m -> return Action.OpenUrl(m.groupValues[1]) }
        NAVIGATE.matchEntire(s)?.let { m -> return Action.Navigate(m.groupValues[1]) }
        SEARCH.matchEntire(s)?.let { m -> return Action.WebSearch(m.groupValues[1]) }
        return null
    }

    /** True when the whole utterance means "stop" (checked on partial speech too). */
    fun isStop(utterance: String): Boolean = normalize(utterance) in STOP

    /** Like [normalize] but keeps dots and colons, which times and web addresses need. */
    private fun light(text: String): String {
        var s = text.lowercase().replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '?', ',')
        for (prefix in POLITE_PREFIXES) if (s.startsWith("$prefix ")) s = s.removePrefix("$prefix ").trim().trimStart(',')
        s = s.removeSuffix(" please").removeSuffix(", please").trim()
        return s
    }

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
    private val ALARM = Regex("""(?:set (?:an |the |my )?alarm (?:for |at )?|wake me up at |wake me at )(\d{1,2}(?::\d{2})? ?(?:a\.?m\.?|p\.?m\.?)?)""")
    private val TIMER = Regex("""(?:set (?:a |the )?timer (?:for )?|start (?:a )?timer (?:for )?|timer (?:for )?)((?:\d+(?:\.\d+)? ?(?:hours?|hrs?|minutes?|mins?|seconds?|secs?|h|m|s) ?(?:and )?)+)""")
    private val FLASHLIGHT = Regex("""turn (on|off) (?:the )?(?:flashlight|torch)|(?:flashlight|torch) (on|off)""")
    private val URL = Regex("""(?:open|go to|visit) ((?:https?://)?[a-z0-9-]+(?:\.[a-z0-9-]+)+(?:/\S*)?)""")
    private val NAVIGATE = Regex("""(?:navigate to|directions to|take me to|get directions to) (.+)""")
    private val SEARCH = Regex("""(?:search (?:the web |google )?for|look up) (.+)""")

    private val JOINERS = setOf("and", "then", "to", "with", "for", "in", "on", "about")
}
