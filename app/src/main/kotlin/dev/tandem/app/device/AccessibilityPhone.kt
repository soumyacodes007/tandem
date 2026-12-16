package dev.tandem.app.device

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import dev.tandem.actions.Direction
import dev.tandem.actions.Key
import dev.tandem.agent.Element
import dev.tandem.agent.OpenResult
import dev.tandem.agent.Phone
import dev.tandem.agent.Px
import dev.tandem.agent.Screen
import dev.tandem.agent.TypeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The agent's [Phone], backed by the accessibility service: the tree for reading and typing,
 * gestures for touching, global actions for system keys.
 *
 * Tandem's overlay is hidden for screenshots, so it never reaches the model, and made untouchable
 * during gestures, so a tap meant for an app never lands on it. [allowImages] is the user's
 * screenshot setting.
 */
class AccessibilityPhone(
    private val service: AccessibilityService,
    private val overlay: OverlayControl = OverlayControl.None,
    private val allowImages: () -> Boolean = { true },
) : Phone {

    private val reader = ScreenReader(service)
    private val gestures = Gestures(service)
    private val screenshots = Screenshots(service)
    private val apps = AppDirectory(service)

    override suspend fun observe(withImage: Boolean): Screen = withContext(Dispatchers.Default) {
        val screen = reader.read()
        if (!withImage || !allowImages()) return@withContext screen
        val image = overlay.without(hide = true) {
            delay(OVERLAY_HIDE_MS)
            screenshots.capture()
        }
        Screen(screen.width, screen.height, screen.elements, screen.app, image, screen.keyboardVisible)
    }

    override suspend fun tap(at: Px, element: Element?): Boolean {
        if (overlay.without(hide = false) { gestures.tap(at) }) return true
        // Some surfaces drop injected touches; clicking the node directly still works there.
        return element?.let { node(it) }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    override suspend fun doubleTap(at: Px): Boolean = overlay.without(hide = false) { gestures.doubleTap(at) }

    override suspend fun longPress(at: Px, ms: Int): Boolean = overlay.without(hide = false) { gestures.longPress(at, ms) }

    override suspend fun swipe(from: Px, to: Px, ms: Int): Boolean = overlay.without(hide = false) { gestures.swipe(from, to, ms) }

    override suspend fun scroll(direction: Direction, element: Element?): Boolean = withContext(Dispatchers.Default) { scrollNow(direction, element) }

    private suspend fun scrollNow(direction: Direction, element: Element?): Boolean {
        val target = element?.let { node(it) }?.let(::scrollableSelfOrAncestor) ?: largestScrollable()
        if (target != null) {
            val directional = when (direction) {
                Direction.UP -> AccessibilityAction.ACTION_SCROLL_UP
                Direction.DOWN -> AccessibilityAction.ACTION_SCROLL_DOWN
                Direction.LEFT -> AccessibilityAction.ACTION_SCROLL_LEFT
                Direction.RIGHT -> AccessibilityAction.ACTION_SCROLL_RIGHT
            }
            if (target.performAction(directional.id)) return true
            val forward = direction == Direction.DOWN || direction == Direction.RIGHT
            if (target.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return true
        }
        // Nothing scrollable in the tree (games, maps, web content): swipe like a finger would.
        val screen = reader.read()
        val cx = screen.width / 2f
        val cy = screen.height / 2f
        val dx = screen.width * 0.3f
        val dy = screen.height * 0.25f
        val (from, to) = when (direction) {
            Direction.DOWN -> Px(cx, cy + dy) to Px(cx, cy - dy)
            Direction.UP -> Px(cx, cy - dy) to Px(cx, cy + dy)
            Direction.RIGHT -> Px(cx + dx, cy) to Px(cx - dx, cy)
            Direction.LEFT -> Px(cx - dx, cy) to Px(cx + dx, cy)
        }
        return overlay.without(hide = false) { gestures.swipe(from, to, 300) }
    }

    override suspend fun type(text: String, element: Element?): TypeResult = withContext(Dispatchers.Default) { typeNow(text, element) }

    private suspend fun typeNow(text: String, element: Element?): TypeResult {
        val field = element?.let { node(it) } ?: focusedInput() ?: return TypeResult.NoField
        if (field.isPassword) return TypeResult.Password
        if (!field.isEditable) {
            // Tapping a search icon or bar often reveals the real field.
            field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            delay(250)
            val focused = focusedInput() ?: return TypeResult.NoField
            return setText(focused, text)
        }
        if (!field.isFocused) field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return setText(field, text)
    }

    private fun setText(field: AccessibilityNodeInfo, text: String): TypeResult {
        if (field.isPassword) return TypeResult.Password
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return TypeResult.NoField
        val end = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, text.length)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, text.length)
        }
        field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, end)
        return TypeResult.Typed
    }

    override suspend fun press(key: Key): Boolean = withContext(Dispatchers.Default) { pressNow(key) }

    private fun pressNow(key: Key): Boolean = when (key) {
        Key.BACK -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        Key.HOME -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        Key.RECENTS -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
        Key.NOTIFICATIONS -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
        Key.QUICK_SETTINGS -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
        Key.POWER_MENU -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
        Key.LOCK -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        Key.ENTER -> focusedInput()?.performAction(AccessibilityAction.ACTION_IME_ENTER.id) == true
    }

    override suspend fun openApp(name: String): OpenResult = withContext(Dispatchers.Default) {
        val app = apps.launch(name) ?: return@withContext OpenResult.NotFound(apps.similar(name))
        // Wait until it is really in front, so the next screen read shows the app and not the old screen.
        for (attempt in 0 until 30) {
            if (service.rootInActiveWindow?.packageName?.toString() == app.packageName) break
            delay(100)
        }
        OpenResult.Opened(app.label)
    }

    /** The live node for an element of the last read, refreshed. */
    private fun node(element: Element): AccessibilityNodeInfo? =
        reader.nodes[element.id]?.takeIf { runCatching { it.refresh() }.getOrDefault(false) }

    private fun focusedInput(): AccessibilityNodeInfo? =
        service.windows.asSequence()
            .mapNotNull { runCatching { it.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull() }
            .firstOrNull { it.packageName?.toString() != service.packageName }
            ?: service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

    private fun scrollableSelfOrAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth++ < 30) {
            if (current.isScrollable) return current
            current = current.parent
        }
        return null
    }

    private fun largestScrollable(): AccessibilityNodeInfo? {
        reader.read()
        val rect = android.graphics.Rect()
        return reader.nodes.values
            .filter { it.isScrollable && it.isVisibleToUser }
            .maxByOrNull { it.getBoundsInScreen(rect); rect.width().toLong() * rect.height() }
    }

    private companion object {
        /** Long enough for the overlay to leave the next frame. */
        const val OVERLAY_HIDE_MS = 40L
    }
}
