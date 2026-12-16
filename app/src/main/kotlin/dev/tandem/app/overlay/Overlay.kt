package dev.tandem.app.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.tandem.app.device.OverlayControl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** What the overlay's buttons do. */
interface OverlayActions {
    fun stop()
    fun toggleListening()
    fun dismiss()
}

/**
 * Tandem's on-screen presence, drawn in accessibility-overlay windows (no "draw over other
 * apps" permission needed): a status pill at the top with Stop and the microphone, captions,
 * the countdown before risky steps, and a ring where the agent touches.
 */
class Overlay(
    private val service: AccessibilityService,
    private val state: OverlayState,
    private val actions: OverlayActions,
) : OverlayControl {

    private val windows = service.getSystemService(WindowManager::class.java)
    private val owner = WindowOwner()
    private var pill: ComposeView? = null
    private var touches: ComposeView? = null
    private val pillParams = LayoutParams(
        LayoutParams.WRAP_CONTENT,
        LayoutParams.WRAP_CONTENT,
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = (service.resources.displayMetrics.density * 36).toInt()
        title = "Tandem"
    }

    private var hidden = 0
    private var untouchable = 0

    /** Adds the overlay windows; false if Android refused (the caller may try again shortly). */
    fun show(): Boolean {
        if (pill != null) return true
        return try {
            add()
            true
        } catch (e: WindowManager.BadTokenException) {
            destroy()
            false
        }
    }

    private fun add() {
        owner.start()
        val touchLayer = compose { TouchRings(state.touches) }
        windows.addView(
            touchLayer,
            LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
                LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE or
                    LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                title = "Tandem touches"
            },
        )
        touches = touchLayer
        val pillView = compose { Pill(state, actions) }
        windows.addView(pillView, pillParams)
        pill = pillView
    }

    fun destroy() {
        listOfNotNull(pill, touches).forEach { runCatching { windows.removeView(it) } }
        pill = null
        touches = null
        owner.stop()
    }

    override suspend fun <T> without(hide: Boolean, block: suspend () -> T): T {
        withContext(Dispatchers.Main) { change(hide, +1) }
        try {
            return block()
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { change(hide, -1) }
        }
    }

    private fun change(hide: Boolean, delta: Int) {
        if (hide) hidden += delta
        untouchable += delta
        val visibility = if (hidden > 0) View.INVISIBLE else View.VISIBLE
        pill?.visibility = visibility
        touches?.visibility = visibility
        val flags = if (untouchable > 0) pillParams.flags or LayoutParams.FLAG_NOT_TOUCHABLE else pillParams.flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        if (flags != pillParams.flags) {
            pillParams.flags = flags
            pill?.let { runCatching { windows.updateViewLayout(it, pillParams) } }
        }
    }

    private fun compose(content: @androidx.compose.runtime.Composable () -> Unit) = ComposeView(service).apply {
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        setContent(content)
    }

    /** Compose needs a lifecycle; overlay windows have no activity, so they get their own. */
    private class WindowOwner : SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

        fun start() {
            if (registry.currentState == Lifecycle.State.INITIALIZED) saved.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.CREATED
        }
    }
}
