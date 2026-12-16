package dev.tandem.app.device

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The accessibility service. Android starts it when the user turns Tandem on in
 * Settings → Accessibility; it does nothing on its own until a task runs.
 */
class TandemService : AccessibilityService() {

    /** What the accessibility button (or shortcut) does; set by the runtime. */
    var onAccessibilityButton: () -> Unit = {}

    private val buttonCallback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) = onAccessibilityButton()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        android.util.Log.i("Tandem", "accessibility service connected")
        accessibilityButtonController.registerAccessibilityButtonCallback(buttonCallback)
        // Announce after onServiceConnected returns: until then the window token for overlays is
        // not usable on some Android versions.
        android.os.Handler(mainLooper).post { if (connected) current.value = this }
        connected = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Tandem's own overlay redraws do not count as the screen changing.
        if (event != null && event.packageName?.toString() != packageName) {
            lastEventAt = android.os.SystemClock.uptimeMillis()
            lastEvent = AccessibilityEvent.eventTypeToString(event.eventType) + " from " + event.packageName
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        release()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private var connected = false

    private fun release() {
        connected = false
        runCatching { accessibilityButtonController.unregisterAccessibilityButtonCallback(buttonCallback) }
        if (current.value === this) current.value = null
    }

    companion object {
        private val current = MutableStateFlow<TandemService?>(null)

        /** The running service, or null while accessibility access is off. */
        val running: StateFlow<TandemService?> = current.asStateFlow()

        /** When the screen last changed (uptime ms), from accessibility events. */
        @Volatile
        var lastEventAt: Long = 0L
            private set

        /** The last event, for diagnosing a screen that never goes quiet. */
        @Volatile
        var lastEvent: String = ""
            private set
    }
}
