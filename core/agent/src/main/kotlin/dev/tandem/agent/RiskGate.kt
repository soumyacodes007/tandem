package dev.tandem.agent

/**
 * Decides in code, whatever the model says, which taps need a countdown first: controls that
 * send, pay, post, delete and the like. A check on control names, not a guarantee.
 */
object RiskGate {

    fun isRisky(label: String): Boolean {
        val s = label.lowercase()
        if (s.isBlank()) return false
        return PHRASES.any { it in s } || WORDS.containsMatchIn(s)
    }

    private val PHRASES = listOf(
        "place order", "confirm payment", "confirm purchase", "book now", "buy now", "pay now", "check out",
        "factory reset", "erase all", "sign out", "log out", "delete account", "move to trash", "send money",
    )

    private val WORDS = Regex(
        """\b(send|pay|purchase|buy|checkout|delete|remove|uninstall|transfer|post|publish|submit|subscribe|erase|reset|tweet|reply all)\b""",
    )
}
