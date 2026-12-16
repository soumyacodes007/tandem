package dev.tandem.app.runtime

import dev.tandem.agent.LiveDriver
import dev.tandem.agent.LivePrompt
import dev.tandem.agent.Status
import dev.tandem.app.overlay.OverlayState
import dev.tandem.app.voice.LiveAudio
import dev.tandem.llm.LiveChannel
import dev.tandem.llm.LiveTools
import dev.tandem.llm.RealtimeConfig
import dev.tandem.llm.RealtimeListener
import dev.tandem.llm.ToolCall
import dev.tandem.llm.ToolOutput
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A spoken conversation with a realtime voice model (Gemini Live, GPT-Realtime, …): the
 * microphone streams to the model, its voice plays back, and its `look` / `phone` tool calls
 * operate the phone through [LiveDriver].
 */
class LiveSession(
    private val config: RealtimeConfig,
    private val driver: LiveDriver,
    private val overlay: OverlayState,
    private val scope: CoroutineScope,
    private val log: ActivityLog,
    /** Play the model's voice; off means it works silently and only captions show. */
    private val talkBack: Boolean,
    /** Called once when the session ends, with the reason if it failed. */
    private val ended: (problem: String?) -> Unit,
) : RealtimeListener {

    private val audio = LiveAudio(config.inputRate, onChunk = { client.sendAudio(it) }, onLevel = { overlay.level.value = it })
    private val client: LiveChannel = LiveChannel.open(config, this)
    private var tools: Job? = null
    private var ready = false
    private var finished = false

    /** What the model said in the current turn, logged when the turn ends. */
    private val spoken = StringBuilder()

    /** Heard text arrives in pieces; logged as one entry when the model answers. */
    private val heard = StringBuilder()

    fun start() {
        overlay.status.value = Status.Thinking
        overlay.message.value = null
        client.connect()
    }

    /** Typed text while the conversation is on. */
    fun say(text: String) {
        log.add(Entry.Kind.YOU, text)
        client.sendText(text)
    }

    fun stop(problem: String? = null) {
        if (finished) return
        finished = true
        tools?.cancel()
        audio.stop()
        client.close()
        ended(problem)
    }

    override fun onReady() = onMain {
        if (finished || ready) return@onMain
        ready = true
        // Microphone only after the session is configured: audio sent earlier locks in defaults.
        if (!audio.start()) return@onMain stop("The microphone is not available")
        overlay.status.value = Status.Listening("")
        log.add(Entry.Kind.NOTE, "Conversation started with ${config.model}")
    }

    override fun onAudio(pcm: ByteArray) {
        if (talkBack) audio.play(pcm)
    }

    override fun onText(delta: String) = onMain {
        spoken.append(delta)
        overlay.message.value = ((overlay.message.value ?: "") + delta).takeLast(300)
    }

    override fun onHeard(text: String) = onMain {
        heard.append(text)
        overlay.status.value = Status.Listening(heard.toString().trim().takeLast(120))
    }

    override fun onSpeechStarted() = onMain {
        Log.i(TAG, "interrupted (user speech or noise)")
        flushSpoken(interrupted = true)
        audio.interrupt()
        overlay.message.value = null
        if (tools?.isActive != true) overlay.status.value = Status.Listening("")
    }

    override fun onResponseStarted() = onMain {
        if (heard.isNotBlank()) {
            log.add(Entry.Kind.YOU, heard.toString().trim())
            heard.clear()
        }
        if (tools?.isActive != true) overlay.status.value = Status.Thinking
    }

    override fun onResponseDone() = onMain {
        Log.i(TAG, "turn done")
        flushSpoken(interrupted = false)
        if (tools?.isActive != true && !finished) overlay.status.value = Status.Listening("")
    }

    override fun onToolCalls(calls: List<ToolCall>) = onMain {
        Log.i(TAG, "tool calls: " + calls.joinToString { it.name + it.arguments })
        flushSpoken(interrupted = false)
        tools = scope.launch {
            val results = calls.map { call -> call to run(call) }
            if (!finished) client.sendToolResults(results)
            if (!finished) overlay.status.value = Status.Thinking
        }
    }

    override fun onToolCallsCancelled(ids: Set<String>) = onMain {
        if (ids.isNotEmpty()) tools?.cancel()
    }

    override fun onError(message: String, fatal: Boolean) = onMain {
        Log.w(TAG, "error (fatal=$fatal): $message")
        log.add(Entry.Kind.FAILED, message)
        if (fatal) stop(message)
    }

    override fun onClosed(reason: String?) = onMain {
        if (!finished) stop(reason?.takeIf { it.isNotBlank() } ?: "The voice connection closed")
    }

    private suspend fun run(call: ToolCall): ToolOutput {
        val result = when (call.name) {
            LivePrompt.LOOK -> driver.look()
            LivePrompt.PHONE -> {
                val commands = LiveTools.commands(call.arguments)
                commands.lines().filter { it.isNotBlank() }.forEach { log.add(Entry.Kind.ACTION, it.trim()) }
                driver.run(commands)
            }
            else -> return ToolOutput("Unknown tool ${call.name}; use ${LivePrompt.LOOK} or ${LivePrompt.PHONE}.")
        }
        result.finished?.let {
            log.add(Entry.Kind.RESULT, it)
            overlay.status.value = Status.Finished(it)
        }
        return ToolOutput(result.text, result.image)
    }

    private fun flushSpoken(interrupted: Boolean) {
        val text = spoken.toString().trim()
        spoken.clear()
        if (text.isNotEmpty()) log.add(Entry.Kind.NOTE, "Tandem said: " + text + if (interrupted) " (cut off)" else "")
    }

    private fun onMain(block: () -> Unit) {
        scope.launch { block() }
    }

    private companion object {
        const val TAG = "TandemLive"
    }
}
