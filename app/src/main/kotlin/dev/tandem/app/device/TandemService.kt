package dev.tandem.app.device

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The accessibility service. Android starts it when the user turns Tandem on in
 * Settings → Accessibility; it does nothing on its own until a task runs.
 */
class TandemService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        current.value = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (current.value === this) current.value = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (current.value === this) current.value = null
        super.onDestroy()
    }

    companion object {
        private val current = MutableStateFlow<TandemService?>(null)

        /** The running service, or null while accessibility access is off. */
        val running: StateFlow<TandemService?> = current.asStateFlow()
    }
}
