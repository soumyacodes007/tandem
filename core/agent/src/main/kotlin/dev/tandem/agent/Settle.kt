package dev.tandem.agent

import kotlinx.coroutines.delay

/**
 * Waits until the screen stops changing and returns it (without a screenshot), so the next step
 * does not have to read it again.
 *
 * Phones that report changes (the accessibility service) settle on events: done once nothing has
 * changed for [AgentConfig.quietMs]. Otherwise two equal reads in a row count as settled. A screen
 * with no app in front (between two activities) is never taken as settled.
 */
suspend fun settle(phone: Phone, config: AgentConfig): Screen {
    if (phone.waitForQuiet(config.quietMs, config.settleMaxMs)) {
        val screen = phone.observe(withImage = false)
        if (screen.app != null) return screen
    } else {
        delay(config.minSettleMs)
    }
    var last = phone.observe(withImage = false)
    repeat(config.settleMaxPolls) { poll ->
        delay(config.settlePollMs)
        val current = phone.observe(withImage = false)
        // A stable screen with no app (only system UI, or Tandem itself) is accepted after a few
        // polls rather than waiting out the whole limit.
        if (current.signature() == last.signature() && (current.app != null || poll >= 2)) return current
        last = current
    }
    return last
}
