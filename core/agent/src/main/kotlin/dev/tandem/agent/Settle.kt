package dev.tandem.agent

import kotlinx.coroutines.delay

/**
 * Waits until two reads of the screen in a row look the same, or gives up after a few polls.
 * A screen with no app in front (between two activities) is never taken as settled.
 */
suspend fun settle(phone: Phone, config: AgentConfig) {
    delay(config.minSettleMs)
    var last = phone.observe(withImage = false)
    repeat(config.settleMaxPolls) {
        delay(config.settlePollMs)
        val current = phone.observe(withImage = false)
        if (current.app != null && current.signature() == last.signature()) return
        last = current
    }
}
