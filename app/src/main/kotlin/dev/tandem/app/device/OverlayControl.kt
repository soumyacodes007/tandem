package dev.tandem.app.device

/** Lets the phone keep Tandem's overlay out of screenshots and out of the way of its own touches. */
interface OverlayControl {
    /** Runs [block] with the overlay invisible (for screenshots) or just untouchable (for gestures). */
    suspend fun <T> without(hide: Boolean, block: suspend () -> T): T

    object None : OverlayControl {
        override suspend fun <T> without(hide: Boolean, block: suspend () -> T): T = block()
    }
}
