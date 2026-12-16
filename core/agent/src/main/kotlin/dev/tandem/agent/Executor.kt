package dev.tandem.agent

import dev.tandem.actions.Action
import dev.tandem.actions.Target
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot

/** The result of running one action. */
sealed interface ExecResult {
    data class Ok(val detail: String = "ok") : ExecResult
    data class Failed(val reason: String) : ExecResult
    data class Finished(val summary: String) : ExecResult

    /** The user cancelled a countdown. */
    data object Cancelled : ExecResult
}

/**
 * Runs the actions of one model reply against the phone.
 *
 * Element numbers belong to the screen the model saw. After an action that may have changed the
 * screen, a later `#N` is looked up again on a fresh read (same label and role, nearest position)
 * so a stale number never lands on the wrong control.
 */
class Executor(
    private val phone: Phone,
    private val surface: Surface,
    private var screen: Screen,
    private val confirmSeconds: Int,
    private val askLevel: AskLevel = AskLevel.ALL,
) {
    /** The screen may have changed since [screen] was read. */
    private var dirty = false

    /** The user accepted a `confirm` in this reply, which covers the next risky tap. */
    private var approved = false

    suspend fun run(action: Action): ExecResult = when (action) {
        is Action.Open -> when (val r = phone.openApp(action.app)) {
            is OpenResult.Opened -> changed(ExecResult.Ok("opened ${r.label}"))
            is OpenResult.NotFound -> ExecResult.Failed(
                "no app called \"${action.app}\"" + if (r.similar.isEmpty()) "" else "; similar: ${r.similar.joinToString()}",
            )
        }
        is Action.Tap -> touch(action.target) { at, element -> phone.tap(at, element) }
        is Action.DoubleTap -> touch(action.target) { at, _ -> phone.doubleTap(at) }
        is Action.LongPress -> touch(action.target) { at, _ -> phone.longPress(at, action.ms) }
        is Action.Swipe -> {
            val from = screen.toPixels(action.from)
            val to = screen.toPixels(action.to)
            surface.touch(from)
            if (phone.swipe(from, to, action.ms)) changed(ExecResult.Ok()) else ExecResult.Failed("the swipe was not delivered")
        }
        is Action.Scroll -> {
            val element = when (val t = action.target) {
                null -> null
                else -> when (val r = resolve(t)) {
                    is Resolved.Missing -> return ExecResult.Failed(r.reason)
                    is Resolved.At -> r.element
                }
            }
            if (phone.scroll(action.direction, element)) changed(ExecResult.Ok()) else ExecResult.Failed("there was nothing to scroll")
        }
        is Action.Type -> type(action)
        is Action.Press -> if (phone.press(action.key)) changed(ExecResult.Ok()) else ExecResult.Failed("${action.key.spoken} is not available here")
        is Action.Wait -> {
            delay(action.ms.toLong())
            changed(ExecResult.Ok())
        }
        is Action.Say -> {
            surface.say(action.text)
            ExecResult.Ok("shown")
        }
        is Action.Confirm -> if (!asksFor(action.text)) {
            approved = true
            ExecResult.Ok("no need to ask; go ahead")
        } else if (surface.confirm(action.text, confirmSeconds)) {
            approved = true
            ExecResult.Ok("the user let it go ahead")
        } else {
            ExecResult.Cancelled
        }
        is Action.Done -> ExecResult.Finished(action.summary)
        Action.Look -> ExecResult.Ok("a screenshot comes with the next screen")
        is Action.Alarm, is Action.Timer, is Action.OpenUrl, is Action.Navigate, is Action.WebSearch, is Action.Flashlight, is Action.Dial ->
            phone.shortcut(action)?.let { changed(ExecResult.Ok(it)) } ?: ExecResult.Failed("this phone cannot do that shortcut; use the app instead")
    }

    private suspend fun type(action: Action.Type): ExecResult {
        val element = when (val t = action.target) {
            null -> null
            else -> when (val r = resolve(t)) {
                is Resolved.Missing -> return ExecResult.Failed(r.reason)
                is Resolved.At -> r.element
            }
        }
        if (element?.password == true) return ExecResult.Failed(PASSWORD)
        return when (phone.type(action.text, element)) {
            TypeResult.Typed -> changed(ExecResult.Ok())
            TypeResult.NoField -> ExecResult.Failed("no text field is focused; tap the field first or use type #N")
            TypeResult.Password -> ExecResult.Failed(PASSWORD)
        }
    }

    private suspend fun touch(target: Target, deliver: suspend (Px, Element?) -> Boolean): ExecResult {
        val (at, element) = when (val r = resolve(target)) {
            is Resolved.Missing -> return ExecResult.Failed(r.reason)
            is Resolved.At -> r.at to r.element
        }
        val label = element?.label.orEmpty()
        if (RiskGate.needsConfirm(label, askLevel) && !approved) {
            if (!surface.confirm("Tap “${label.take(40)}”?", confirmSeconds)) return ExecResult.Cancelled
        }
        approved = false
        surface.touch(at)
        return if (deliver(at, element)) changed(ExecResult.Ok()) else ExecResult.Failed("the touch was not delivered")
    }

    private sealed interface Resolved {
        data class At(val at: Px, val element: Element?) : Resolved
        data class Missing(val reason: String) : Resolved
    }

    private suspend fun resolve(target: Target): Resolved {
        if (target is Target.Point) {
            val at = screen.toPixels(target)
            return Resolved.At(at, screen.elementAt(at))
        }
        val id = (target as Target.Element).id
        val seen = screen.element(id) ?: return Resolved.Missing("there is no element #$id on this screen")
        if (!dirty) return Resolved.At(seen.bounds.center, seen)
        val fresh = phone.observe(withImage = false)
        val match = relocate(seen, fresh) ?: return Resolved.Missing("element #$id is gone; the screen changed")
        return Resolved.At(match.bounds.center, match)
    }

    /** Finds [old] on a newer read of the screen: same label and role, nearest to where it was. */
    private fun relocate(old: Element, fresh: Screen): Element? {
        val candidates = fresh.elements.filter {
            if (old.label.isNotBlank()) it.label == old.label && it.role == old.role else it.bounds == old.bounds
        }
        val c = old.bounds.center
        val best = candidates.minByOrNull { hypot((it.bounds.center.x - c.x).toDouble(), (it.bounds.center.y - c.y).toDouble()) }
            ?: return null
        // Something with the same name far away is probably a different control.
        val far = abs(best.bounds.center.y - c.y) > fresh.height / 3f && candidates.size > 1
        return if (far) null else best
    }

    /** Whether a `confirm` line should really pause, given the user's setting. */
    private fun asksFor(text: String) = when (askLevel) {
        AskLevel.NEVER -> false
        AskLevel.PAYMENTS -> RiskGate.isPayment(text)
        AskLevel.ALL -> true
    }

    private fun changed(result: ExecResult): ExecResult {
        dirty = true
        return result
    }

    private companion object {
        const val PASSWORD = "refusing to type into a password field; ask the user to do it"
    }
}
