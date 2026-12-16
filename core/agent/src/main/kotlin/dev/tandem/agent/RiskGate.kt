package dev.tandem.agent

/** How much Tandem asks before steps that are hard to undo. */
enum class AskLevel {
    /** Never pause: the user asked for the task, Tandem does it. */
    NEVER,

    /** Pause only before spending money or wiping data. */
    PAYMENTS,

    /** Pause before sending, posting, deleting, paying and similar. */
    ALL,
}

/**
 * Decides in code, whatever the model says, which taps get a countdown first, depending on the
 * user's [AskLevel]. A check on control names, not a guarantee.
 */
object RiskGate {

    fun needsConfirm(label: String, level: AskLevel): Boolean = when (level) {
        AskLevel.NEVER -> false
        AskLevel.PAYMENTS -> isPayment(label)
        AskLevel.ALL -> isRisky(label)
    }

    /** Sending, posting, deleting, paying and the like. */
    fun isRisky(label: String): Boolean {
        val s = label.lowercase()
        if (s.isBlank()) return false
        return isPayment(s) || PHRASES.any { it in s } || WORDS.containsMatchIn(s)
    }

    /** Spending money, or wiping data that cannot come back. */
    fun isPayment(label: String): Boolean {
        val s = label.lowercase()
        if (s.isBlank()) return false
        return MONEY_PHRASES.any { it in s } || MONEY_WORDS.containsMatchIn(s)
    }

    private val MONEY_PHRASES = listOf(
        "place order", "confirm payment", "confirm purchase", "book now", "buy now", "pay now", "check out",
        "send money", "factory reset", "erase all", "delete account",
    )

    private val MONEY_WORDS = Regex("""\b(pay|purchase|buy|checkout|transfer|subscribe)\b""")

    private val PHRASES = listOf("sign out", "log out", "move to trash")

    private val WORDS = Regex("""\b(send|delete|remove|uninstall|post|publish|submit|erase|reset|tweet|reply all)\b""")
}
