package dev.tandem.app.device

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.tandem.agent.Bounds
import dev.tandem.agent.Element
import dev.tandem.agent.Screen

/**
 * Reads the windows on screen into the numbered element list the model sees.
 *
 * Keeps what a person could act on or read: controls (clickable, editable, scrollable,
 * checkable) and visible text. A control without its own text is named after the text inside
 * it, and that inner text is not listed again. Tandem's own windows are skipped.
 */
class ScreenReader(private val service: AccessibilityService) {

    /** Nodes behind the element ids of the last read, for actions that need the real node. */
    @Volatile
    var nodes: Map<Int, AccessibilityNodeInfo> = emptyMap()
        private set

    private val labels = HashMap<String, String>()
    private var webSeen = false

    fun read(): Screen {
        val (width, height) = screenSize()
        val screenRect = Rect(0, 0, width, height)
        val windows = runCatching { service.windows }.getOrDefault(emptyList())
        val keyboard = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

        // Apps first (the active one on top), then system windows (status bar, shade).
        val roots = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION || it.type == AccessibilityWindowInfo.TYPE_SYSTEM }
            .sortedWith(compareByDescending<AccessibilityWindowInfo> { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.thenByDescending { it.isActive }.thenByDescending { it.layer })
            .mapNotNull { runCatching { it.root }.getOrNull() }
            .filter { it.packageName?.toString() != service.packageName }
            .ifEmpty { listOfNotNull(service.rootInActiveWindow).filter { it.packageName?.toString() != service.packageName } }

        val elements = ArrayList<Element>()
        val found = HashMap<Int, AccessibilityNodeInfo>()
        for (root in roots) collect(root, screenRect, elements, found, insideNamedControl = false, depth = 0)

        nodes = found
        val web = webSeen
        webSeen = false
        // No app window means Android is between two screens (or only Tandem is showing).
        // A starting window during a transition has no content yet; skip windows without a root.
        val app = windows.asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { w -> runCatching { w.root?.packageName?.toString() }.getOrNull() }
            .firstOrNull { it != service.packageName }
            ?.let(::appLabel)
        return Screen(width, height, elements, app, null, keyboard, web)
    }

    private fun collect(
        node: AccessibilityNodeInfo,
        screen: Rect,
        out: MutableList<Element>,
        found: MutableMap<Int, AccessibilityNodeInfo>,
        insideNamedControl: Boolean,
        depth: Int,
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_ELEMENTS || !node.isVisibleToUser) return
        val rect = Rect().also(node::getBoundsInScreen)
        if (!rect.intersect(screen) || rect.width() < 2 || rect.height() < 2) return

        if (node.className?.contains("WebView") == true) webSeen = true
        val own = ownText(node)
        val control = node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable || node.isCheckable
        var named = insideNamedControl
        if (control) {
            val label = own.ifEmpty { if (node.isEditable || node.isScrollable) "" else innerText(node) }
            val id = out.size + 1
            out += Element(
                id = id,
                label = label,
                role = role(node),
                bounds = Bounds(rect.left, rect.top, rect.right, rect.bottom),
                clickable = node.isClickable || node.isLongClickable,
                editable = node.isEditable,
                scrollable = node.isScrollable,
                checked = if (node.isCheckable) isOn(node) else null,
                focused = node.isFocused,
                password = node.isPassword,
            )
            found[id] = node
            // Text inside a named button is already in its label.
            if (label.isNotEmpty() && !node.isScrollable) named = true
        } else if (own.isNotEmpty() && !insideNamedControl) {
            val id = out.size + 1
            out += Element(id, own, if (node.className?.contains("Image") == true) "image" else "text", Bounds(rect.left, rect.top, rect.right, rect.bottom))
            found[id] = node
        }
        for (i in 0 until node.childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            collect(child, screen, out, found, named, depth + 1)
        }
    }

    /** `isChecked` is deprecated on Android 16 in favour of a tri-state, but still right for on/off. */
    @Suppress("DEPRECATION")
    private fun isOn(node: AccessibilityNodeInfo): Boolean = node.isChecked

    private fun ownText(node: AccessibilityNodeInfo): String {
        val parts = listOfNotNull(node.contentDescription, node.text, node.hintText.takeIf { node.text.isNullOrEmpty() })
            .map { it.toString().trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return parts.joinToString(" · ").take(MAX_LABEL)
    }

    /** Up to three pieces of text from inside a control that has none of its own. */
    private fun innerText(node: AccessibilityNodeInfo): String {
        val pieces = ArrayList<String>(3)
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (pieces.size >= 3 || depth > 6) return
            for (i in 0 until n.childCount) {
                val c = runCatching { n.getChild(i) }.getOrNull() ?: continue
                if (!c.isVisibleToUser) continue
                val t = ownText(c)
                if (t.isNotEmpty() && t !in pieces) pieces += t
                walk(c, depth + 1)
                if (pieces.size >= 3) return
            }
        }
        walk(node, 0)
        return pieces.joinToString(" · ").take(MAX_LABEL)
    }

    private fun role(node: AccessibilityNodeInfo): String {
        val cls = node.className?.toString().orEmpty()
        return when {
            node.isEditable || cls.endsWith("EditText") -> "field"
            cls.endsWith("Switch") || cls.endsWith("ToggleButton") -> "switch"
            cls.endsWith("CheckBox") -> "checkbox"
            cls.endsWith("RadioButton") -> "radio"
            cls.endsWith("SeekBar") -> "slider"
            cls.contains("Tab") -> "tab"
            node.isScrollable -> "list"
            node.isCheckable -> "toggle"
            cls.endsWith("ImageButton") || cls.endsWith("ImageView") -> "icon"
            else -> "button"
        }
    }

    private fun appLabel(packageName: String): String = labels.getOrPut(packageName) {
        runCatching {
            val pm = service.packageManager
            @Suppress("DEPRECATION") // the flags overload needs Android 13
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)
    }

    private fun screenSize(): Pair<Int, Int> {
        val bounds = service.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        return bounds.width() to bounds.height()
    }

    private companion object {
        const val MAX_DEPTH = 60
        const val MAX_ELEMENTS = 400
        const val MAX_LABEL = 120
    }
}
