package dev.tandem.agent

data class AgentConfig(
    /** Model replies allowed per task. */
    val maxSteps: Int = 30,
    /** Countdown before a risky step, in seconds. */
    val confirmSeconds: Int = 3,
    /** Which steps get that countdown. */
    val askLevel: AskLevel = AskLevel.ALL,
    /** Wait after acting before checking whether the screen has settled. */
    val minSettleMs: Long = 250,
    val settlePollMs: Long = 200,
    /** Give up waiting for a still screen after this many polls. */
    val settleMaxPolls: Int = 10,
    /** Earlier turns kept in the conversation (text only, no screenshots). */
    val historyTurns: Int = 8,
    /** Elements listed to the model per screen. */
    val maxElements: Int = 150,
    /** Replies in a row without actions before giving up. */
    val maxEmptyReplies: Int = 2,
    /** A screen read while the user was still talking is used if it is at most this old. */
    val prefetchFreshMs: Long = 2_500,
    /** Retries when the model call fails (network, rate limits). */
    val modelRetries: Int = 1,
)
