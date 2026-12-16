package dev.tandem.agent

import dev.tandem.actions.Direction
import dev.tandem.actions.Key
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

fun button(id: Int, label: String, top: Int = id * 100, role: String = "button", password: Boolean = false, editable: Boolean = false) =
    Element(
        id = id,
        label = label,
        role = role,
        bounds = Bounds(100, top, 980, top + 80),
        clickable = true,
        editable = editable,
        password = password,
    )

fun screen(vararg elements: Element, app: String = "Calculator") = Screen(1080, 2400, elements.toList(), app)

/** A phone that records what it was asked to do. */
class FakePhone(var current: Screen = screen()) {
    val log = mutableListOf<String>()
    var imageReads = 0
    var reads = 0

    /** Called after each action that touches the phone, e.g. to switch screens. */
    var afterAction: (String) -> Unit = {}

    private fun did(entry: String): Boolean {
        log += entry
        afterAction(entry)
        return true
    }

    val phone = object : Phone {
        override suspend fun observe(withImage: Boolean): Screen {
            reads++
            if (withImage) imageReads++
            val s = current
            return Screen(s.width, s.height, s.elements, s.app, if (withImage) byteArrayOf(1) else null, s.keyboardVisible)
        }

        override suspend fun tap(at: Px, element: Element?) = did("tap ${element?.label ?: "${at.x.toInt()},${at.y.toInt()}"}")
        override suspend fun doubleTap(at: Px) = did("double ${at.x.toInt()},${at.y.toInt()}")
        override suspend fun longPress(at: Px, ms: Int) = did("hold ${at.x.toInt()},${at.y.toInt()}")
        override suspend fun swipe(from: Px, to: Px, ms: Int) = did("swipe")
        override suspend fun scroll(direction: Direction, element: Element?) = did("scroll ${direction.name.lowercase()}")
        override suspend fun type(text: String, element: Element?): TypeResult {
            if (element?.password == true) return TypeResult.Password
            did("type $text")
            return TypeResult.Typed
        }

        override suspend fun press(key: Key) = did("press ${key.name.lowercase()}")
        override suspend fun shortcut(action: dev.tandem.actions.Action): String? {
            did("shortcut $action")
            return "done"
        }

        override suspend fun openApp(name: String): OpenResult {
            if (name.equals("nothing", ignoreCase = true)) return OpenResult.NotFound(listOf("Notes"))
            did("open $name")
            return OpenResult.Opened(name)
        }
    }
}

/** A model that streams prepared replies, chunk by chunk, optionally with pauses. */
class ScriptedModel(private val replies: List<List<Any>>) : ActionModel {
    val requests = mutableListOf<ModelRequest>()
    var failuresBeforeSuccess = 0

    override fun stream(request: ModelRequest): Flow<String> = flow {
        if (failuresBeforeSuccess > 0) {
            failuresBeforeSuccess--
            throw java.io.IOException("network down")
        }
        requests += request
        val reply = replies.getOrElse(requests.size - 1) { listOf("done out of script") }
        for (part in reply) when (part) {
            is String -> emit(part)
            is Long -> delay(part)
            else -> error("bad script part $part")
        }
    }

    fun lastUserText(): String = requests.last().turns.last().text

    companion object {
        fun lines(vararg replies: String) = ScriptedModel(replies.map { listOf(it) })
    }
}

class FakeSurface(var allow: Boolean = true) : Surface {
    val statuses = mutableListOf<Status>()
    val confirms = mutableListOf<String>()
    val said = mutableListOf<String>()

    override fun status(status: Status) {
        statuses += status
    }

    override fun say(text: String) {
        said += text
    }

    override suspend fun confirm(text: String, seconds: Int): Boolean {
        confirms += text
        delay(seconds * 1000L)
        return allow
    }

    val last get() = statuses.last()
}
