package dev.tandem.actions

import kotlin.math.roundToInt

/** The outcome of reading one line. */
sealed interface ParseResult {
    data class Parsed(val action: Action) : ParseResult

    /** Blank lines, code fences and comments: nothing to do and nothing wrong. */
    data object Skip : ParseResult

    /** Something that is not an action, with a message the model can act on. */
    data class Invalid(val line: String, val reason: String) : ParseResult
}

/**
 * Reads the action language. Forgiving about form (list markers, backticks, quotes, case,
 * synonyms such as `click` for `tap`), strict about meaning (coordinates must be on the grid,
 * keys must exist).
 */
object ActionParser {

    fun parse(raw: String): ParseResult {
        val line = clean(raw) ?: return ParseResult.Skip
        val verbEnd = line.indexOfFirst { it.isWhitespace() }.let { if (it < 0) line.length else it }
        val verb = line.substring(0, verbEnd).lowercase().trimEnd(':').replace('-', '_')
        val rest = line.substring(verbEnd).trim()
        return try {
            ParseResult.Parsed(build(verb, rest) ?: return invalid(line, "unknown action `$verb`"))
        } catch (e: BadLine) {
            invalid(line, e.message ?: "cannot read this line")
        }
    }

    private fun invalid(line: String, reason: String) = ParseResult.Invalid(line, reason)

    /** Strips decoration; null when the line carries nothing. */
    private fun clean(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty() || s.startsWith("```") || s.startsWith("//") || s.startsWith("# ")) return null
        s = s.replace(LIST_MARKER, "")
        s = s.trim().removeSuffix(";").trim().removeSurrounding("`").trim().removeSuffix(";").trim()
        return s.ifEmpty { null }
    }

    private fun build(verb: String, rest: String): Action? = when (verb) {
        "open", "launch", "start", "app" -> Action.Open(text(rest, "open needs an app name"))
        "tap", "click", "touch", "press_on" -> Action.Tap(Reader(rest).target(required = true)!!)
        "double", "doubletap", "double_tap", "doubleclick", "double_click" ->
            Action.DoubleTap(Reader(rest).target(required = true)!!)
        "hold", "longpress", "long_press", "long_tap", "press_and_hold" -> {
            val r = Reader(rest)
            Action.LongPress(r.target(required = true)!!, r.duration() ?: Action.DEFAULT_LONG_PRESS_MS)
        }
        "swipe", "drag", "fling" -> {
            val r = Reader(rest)
            val from = r.point() ?: throw BadLine("swipe needs two points: swipe X1,Y1 X2,Y2")
            val to = r.point() ?: throw BadLine("swipe needs two points: swipe X1,Y1 X2,Y2")
            Action.Swipe(from, to, r.duration() ?: Action.DEFAULT_SWIPE_MS)
        }
        "scroll" -> scroll(rest)
        "type", "input", "write", "enter_text", "fill" -> type(rest)
        "press", "key", "button" -> Action.Press(key(rest) ?: throw BadLine("unknown key `$rest`; use ${KEY_HINT}"))
        "back", "home", "recents", "enter", "notifications" -> Action.Press(key(verb)!!)
        "wait", "sleep", "pause" -> Action.Wait((Reader(rest).duration() ?: 500).coerceIn(0, Action.MAX_WAIT_MS))
        "say", "speak", "tell", "reply", "answer" -> Action.Say(text(rest, "say needs a message"))
        "confirm", "ask" -> Action.Confirm(text(rest, "confirm needs a description of the risky step"))
        "done", "finish", "finished", "complete", "stop" -> Action.Done(unquote(rest))
        "look", "screenshot", "see" -> Action.Look
        "alarm" -> alarm(rest)
        "timer" -> Action.Timer(Shortcuts.seconds(rest) ?: throw BadLine("timer needs a duration: timer 5m, timer 90s, timer 1h30m"))
        "url", "go_to", "browse" -> Action.OpenUrl(text(rest, "url needs an address"))
        "navigate", "directions", "maps" -> Action.Navigate(text(rest, "navigate needs a place"))
        "search_web", "google", "web_search" -> Action.WebSearch(text(rest, "search_web needs a query"))
        "flashlight", "torch" -> when (unquote(rest).lowercase()) {
            "on", "" -> Action.Flashlight(true)
            "off" -> Action.Flashlight(false)
            else -> throw BadLine("flashlight on or flashlight off")
        }
        "dial", "call" -> Action.Dial(Shortcuts.phoneNumber(rest) ?: throw BadLine("dial needs a phone number"))
        else -> null
    }

    private fun scroll(rest: String): Action {
        val r = Reader(rest)
        var direction = r.direction()
        val target = r.target(required = false)
        if (direction == null) direction = r.direction()
        return Action.Scroll(direction ?: Direction.DOWN, target)
    }

    private fun alarm(rest: String): Action {
        val (time, label) = Shortcuts.time(rest) ?: throw BadLine("alarm needs a time: alarm 7:30, alarm 6:45 pm")
        return Action.Alarm(time.first, time.second, label)
    }

    private fun type(rest: String): Action {
        val r = Reader(rest)
        val target = r.elementOnly()
        val text = unescape(unquote(r.remaining()))
        if (text.isEmpty()) throw BadLine("type needs text: type \"hello\" or type #4 \"hello\"")
        return Action.Type(text, target)
    }

    private fun key(name: String): Key? = KEYS[name.trim().lowercase().replace('-', '_').replace(' ', '_')]

    private fun text(rest: String, error: String): String = unquote(rest).ifEmpty { throw BadLine(error) }

    private fun unquote(s: String): String {
        val t = s.trim()
        for ((open, close) in QUOTES) {
            if (t.length >= 2 && t.startsWith(open) && t.endsWith(close)) return t.substring(1, t.length - 1)
        }
        return t
    }

    /** `\n` and `\t` escapes, and `\"`. */
    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    '"' -> out.append('"')
                    '\\' -> out.append('\\')
                    else -> out.append(c).append(s[i + 1])
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private class BadLine(message: String) : Exception(message)

    /** A cursor over the arguments of one line. */
    private class Reader(text: String) {
        private var s = text.trim()

        fun remaining(): String = s.trim()

        private fun consume(match: MatchResult) {
            s = s.substring(match.range.last + 1).trim()
        }

        fun point(): Target.Point? {
            val m = POINT.find(s) ?: return null
            val x = grid(m.groupValues[1])
            val y = grid(m.groupValues[2])
            consume(m)
            return Target.Point(x, y)
        }

        fun elementOnly(): Target.Element? {
            val m = ELEMENT.find(s) ?: return null
            consume(m)
            return Target.Element(m.groupValues[1].toInt())
        }

        fun target(required: Boolean): Target? {
            point()?.let { return it }
            elementOnly()?.let { return it }
            val bare = BARE_NUMBER.find(s)
            if (bare != null) {
                consume(bare)
                return Target.Element(bare.groupValues[1].toInt())
            }
            if (required) throw BadLine("needs #N from the element list or an X,Y point on the 0-$GRID grid")
            return null
        }

        fun direction(): Direction? {
            val m = WORD.find(s) ?: return null
            val d = DIRECTIONS[m.groupValues[1].lowercase()] ?: return null
            consume(m)
            return d
        }

        /** `800`, `800ms`, `1s`, `1.5s`; null when absent. */
        fun duration(): Int? {
            val m = DURATION.find(s) ?: return null
            consume(m)
            val value = m.groupValues[1].toDouble()
            val seconds = m.groupValues[2].lowercase().startsWith("s")
            return (if (seconds) value * 1000 else value).roundToInt().coerceAtLeast(0)
        }

        private fun grid(v: String): Int {
            val n = v.toDouble().roundToInt()
            if (n !in 0..GRID) throw BadLine("coordinates are on a 0-$GRID grid, got $n")
            return n
        }
    }

    private val LIST_MARKER = Regex("""^(?:[-*•]\s+|\d+[.)]\s+)""")
    private const val NUM = """-?\d+(?:\.\d+)?"""
    private val POINT = Regex("""^[(\[]?\s*($NUM)\s*(?:,\s*|\s+)($NUM)\s*[)\]]?(?=\s|$)""")
    private val ELEMENT = Regex("""^#\s*(\d+)\b""")
    private val BARE_NUMBER = Regex("""^(\d+)(?=\s|$)""")
    private val WORD = Regex("""^([A-Za-z]+)\b""")
    private val DURATION = Regex("""^(\d+(?:\.\d+)?)\s*(ms|milliseconds?|s|secs?|seconds?)?\b""", RegexOption.IGNORE_CASE)
    private val QUOTES = listOf('"' to '"', '\'' to '\'', '“' to '”', '‘' to '’', '`' to '`')

    private val DIRECTIONS = mapOf(
        "up" to Direction.UP, "down" to Direction.DOWN, "left" to Direction.LEFT, "right" to Direction.RIGHT,
    )

    private val KEYS: Map<String, Key> = buildMap {
        listOf("back", "go_back").forEach { put(it, Key.BACK) }
        listOf("home", "home_screen").forEach { put(it, Key.HOME) }
        listOf("recents", "recent", "recent_apps", "overview", "app_switch", "switcher").forEach { put(it, Key.RECENTS) }
        listOf("notifications", "notification", "notification_shade", "shade").forEach { put(it, Key.NOTIFICATIONS) }
        listOf("quick_settings", "quicksettings", "quick_settings_panel").forEach { put(it, Key.QUICK_SETTINGS) }
        listOf("enter", "return", "search", "go", "next", "ime", "submit").forEach { put(it, Key.ENTER) }
        listOf("power", "power_menu", "power_dialog").forEach { put(it, Key.POWER_MENU) }
        listOf("lock", "lock_screen", "lockscreen").forEach { put(it, Key.LOCK) }
    }

    private const val KEY_HINT = "back, home, recents, notifications, quick_settings, enter, power_menu or lock"
}
