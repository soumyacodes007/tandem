package dev.tandem.agent

/** When screenshots go to the model. */
enum class ScreenshotPolicy { ALWAYS, AUTO, NEVER }

data class AgentConfig(
    /** Model replies allowed per task. */
    val maxSteps: Int = 30,
    /** Countdown before a risky step, in seconds. */
    val confirmSeconds: Int = 3,
    /** Which steps get that countdown. */
    val askLevel: AskLevel = AskLevel.ALL,
    /** ALWAYS, or AUTO: only when the element list is thin, after a failure, or on `look`. */
    val screenshots: ScreenshotPolicy = ScreenshotPolicy.AUTO,
    /** Event-driven settling: the screen counts as settled after this long without changes. */
    val quietMs: Long = 150,
    /** …but no longer than this (clocks and animations never go quiet). */
    val settleMaxMs: Long = 1_200,
    /** Wait after acting before checking whether the screen has settled (polling fallback). */
    val minSettleMs: Long = 250,
    val settlePollMs: Long = 200,
    /** Give up waiting for a still screen after this many polls. */
    val settleMaxPolls: Int = 10,
    /** Earlier turns kept in the conversation (text only, no screenshots). */
    val historyTurns: Int = 8,
    /** Elements listed to the model per screen. */
    val maxElements: Int = 120,
    /** Replies in a row without actions before giving up. */
    val maxEmptyReplies: Int = 2,
    /** A screen read while the user was still talking is used if it is at most this old. */
    val prefetchFreshMs: Long = 2_500,
    /** Retries when the model call fails (network, rate limits). */
    val modelRetries: Int = 1,
)
