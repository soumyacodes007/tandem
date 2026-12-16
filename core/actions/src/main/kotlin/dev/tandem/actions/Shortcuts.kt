package dev.tandem.actions

/** Reading times, durations and phone numbers for the shortcut actions and local commands. */
object Shortcuts {

    /** "7", "7:30", "7 am", "6:45 pm", "19:00" followed by an optional label; null if no time. */
    fun time(text: String): Pair<Pair<Int, Int>, String>? {
        val m = TIME.find(text.trim().lowercase()) ?: return null
        var hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].ifEmpty { "0" }.toInt()
        val half = m.groupValues[3].replace(".", "")
        if (half.startsWith("p") && hour < 12) hour += 12
        if (half.startsWith("a") && hour == 12) hour = 0
        if (hour !in 0..23 || minute !in 0..59) return null
        val label = text.trim().substring(m.range.last + 1).trim().removePrefix("for").trim().trim('"')
        return (hour to minute) to label
    }

    /** "5m", "90s", "1h30m", "5 minutes", "1 hour 20 minutes", "30 sec"; null if none. */
    fun seconds(text: String): Int? {
        var total = 0
        var found = false
        for (m in DURATION.findAll(text.lowercase())) {
            val n = m.groupValues[1].toDouble()
            val unit = m.groupValues[2]
            total += when {
                unit.startsWith("h") -> (n * 3600).toInt()
                unit.startsWith("m") -> (n * 60).toInt()
                else -> n.toInt()
            }
            found = true
        }
        return if (found && total > 0) total else null
    }

    /** Digits, spaces, dashes and a leading + only; null for names. */
    fun phoneNumber(text: String): String? {
        val t = text.trim().trim('"')
        if (!t.matches(Regex("""\+?[\d\s\-()]{3,20}"""))) return null
        return t.filter { it.isDigit() || it == '+' }
    }

    private val TIME = Regex("""^(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)?""")
    private val DURATION = Regex("""(\d+(?:\.\d+)?)\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)(?![a-z])""")
}
