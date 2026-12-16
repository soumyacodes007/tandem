package dev.tandem.agent

import dev.tandem.actions.GRID
import dev.tandem.actions.Target
import kotlin.math.roundToInt

/** A position in screen pixels. */
data class Px(val x: Float, val y: Float)

/** A rectangle in screen pixels. */
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val isEmpty get() = width <= 0 || height <= 0
    val center get() = Px((left + right) / 2f, (top + bottom) / 2f)

    fun contains(p: Px) = p.x >= left && p.x < right && p.y >= top && p.y < bottom
    val area get() = if (isEmpty) 0L else width.toLong() * height
}

/** Something on screen the model can refer to as `#id`. */
data class Element(
    val id: Int,
    val label: String,
    /** button, field, text, image, switch, checkbox, list, tab, … */
    val role: String,
    val bounds: Bounds,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checked: Boolean? = null,
    val focused: Boolean = false,
    val password: Boolean = false,
)

/** What the phone shows right now. */
class Screen(
    /** Pixels. */
    val width: Int,
    val height: Int,
    val elements: List<Element>,
    /** Name of the app in front, when known. */
    val app: String? = null,
    /** JPEG screenshot, when one was requested and allowed. */
    val image: ByteArray? = null,
    val keyboardVisible: Boolean = false,
    /** A web page or canvas is showing, so the element list may be incomplete. */
    val webContent: Boolean = false,
) {
    fun element(id: Int): Element? = elements.firstOrNull { it.id == id }

    /** The smallest element under [p], preferring ones that react to touch. */
    fun elementAt(p: Px): Element? =
        elements.filter { it.bounds.contains(p) }
            .sortedWith(compareByDescending<Element> { it.clickable || it.editable }.thenBy { it.bounds.area })
            .firstOrNull()

    fun toPixels(p: Target.Point): Px = Px(p.x / GRID.toFloat() * (width - 1), p.y / GRID.toFloat() * (height - 1))

    fun toGrid(p: Px): Pair<Int, Int> =
        (p.x / width.coerceAtLeast(1) * GRID).roundToInt().coerceIn(0, GRID) to
            (p.y / height.coerceAtLeast(1) * GRID).roundToInt().coerceIn(0, GRID)

    /** Changes when the layout or text changes; equal signatures mean the screen has settled. */
    fun signature(): Int = elements.fold(app.hashCode() * 31 + keyboardVisible.hashCode()) { acc, e ->
        acc * 31 + (e.label.hashCode() * 17 + e.role.hashCode()) * 31 + e.bounds.hashCode() + (e.checked?.hashCode() ?: 0)
    }

    fun withoutImage(): Screen = Screen(width, height, elements, app, null, keyboardVisible, webContent)

    fun withImage(jpeg: ByteArray?): Screen = Screen(width, height, elements, app, jpeg, keyboardVisible, webContent)

    /**
     * The element list alone may not be enough: few labelled controls, many unlabelled buttons,
     * or web content. Then a screenshot goes with it.
     */
    fun needsImage(): Boolean {
        if (webContent) return true
        if (elements.count { it.label.isNotBlank() } < 4) return true
        val clickable = elements.count { it.clickable }
        val unlabelled = elements.count { it.clickable && it.label.isBlank() }
        return clickable > 0 && unlabelled * 3 >= clickable
    }
}
