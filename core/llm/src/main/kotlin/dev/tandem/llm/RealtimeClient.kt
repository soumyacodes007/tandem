package dev.tandem.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.Base64
import java.util.concurrent.TimeUnit

/** A function the voice model may call. [parameters] is a JSON Schema object. */
class ToolDef(val name: String, val description: String, val parameters: JsonObject)

/** A call the model made; [arguments] is its JSON argument string. */
data class ToolCall(val id: String, val name: String, val arguments: String)

/** What to send back for a [ToolCall]: text for the model, and optionally a screenshot to show it. */
class ToolOutput(val text: String, val image: ByteArray? = null)

class RealtimeConfig(
    /** e.g. wss://openrouter.ai/api/alpha/realtime or wss://api.openai.com/v1/realtime */
    val url: String,
    val apiKey: String?,
    val model: String,
    val instructions: String,
    val tools: List<ToolDef>,
    val voice: String? = null,
    /** Microphone sample rate; audio is 16-bit mono PCM. */
    val inputRate: Int = 24_000,
    val headers: Map<String, String> = emptyMap(),
) {
    /**
     * Gemini Live resumes by itself after tool results (an extra `response.create` is an error
     * there); OpenAI Realtime waits for one.
     */
    val resumesAfterTools: Boolean get() = model.startsWith("google/") || model.contains("gemini", ignoreCase = true)

    fun connectUrl(): String {
        val sep = if ('?' in url) '&' else '?'
        return if (url.contains("model=")) url else "$url${sep}model=${java.net.URLEncoder.encode(model, "UTF-8")}"
    }
}

/** Everything the session reports. Called on OkHttp's thread. */
interface RealtimeListener {
    fun onReady() {}

    /** 16-bit mono PCM at 24 kHz. */
    fun onAudio(pcm: ByteArray) {}

    /** Text the model says (transcripts or text output), as it streams. */
    fun onText(delta: String) {}

    /** What the user said, when the service transcribes it. */
    fun onHeard(text: String) {}

    /** The user started talking: stop playing the model's audio. */
    fun onSpeechStarted() {}
    fun onResponseStarted() {}
    fun onResponseDone() {}

    /** Calls to run, delivered once the response that made them completed. */
    fun onToolCalls(calls: List<ToolCall>) {}

    /** Calls the server withdrew; stop or discard them. */
    fun onToolCallsCancelled(ids: Set<String>) {}
    fun onError(message: String, fatal: Boolean) {}
    fun onClosed(reason: String?) {}
}

/**
 * A realtime voice session over WebSocket using the OpenAI Realtime event format, which OpenAI
 * speaks natively and OpenRouter's realtime API uses for every model it serves there, including
 * Gemini Live.
 */
class RealtimeClient(
    private val config: RealtimeConfig,
    private val listener: RealtimeListener,
    private val client: OkHttpClient = defaultClient,
) : LiveChannel {
    private var socket: WebSocket? = null
    private val pending = LinkedHashMap<String, MutableList<ToolCall>>()
    private val cancelled = HashSet<String>()

    @Volatile
    var open = false
        private set

    override fun connect() {
        val request = Request.Builder().url(config.connectUrl()).apply {
            config.apiKey?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
            for ((k, v) in config.headers) header(k, v)
        }.build()
        socket = client.newWebSocket(request, Events())
    }

    override fun sendAudio(pcm: ByteArray) {
        send(buildJsonObject {
            put("type", "input_audio_buffer.append")
            put("audio", Base64.getEncoder().encodeToString(pcm))
        })
    }

    /** A typed message from the user, answered at once. */
    override fun sendText(text: String) {
        send(userMessage(text, null))
        send(buildJsonObject { put("type", "response.create") })
    }

    /**
     * Returns tool results. Screenshots go first, as user messages, because function outputs can
     * only carry text; then the outputs, which resume the model.
     */
    override fun sendToolResults(results: List<Pair<ToolCall, ToolOutput>>) {
        for ((call, output) in results) {
            output.image?.let { send(userMessage("[screen after ${call.name}]", it)) }
        }
        for ((call, output) in results) {
            send(buildJsonObject {
                put("type", "conversation.item.create")
                put(
                    "item",
                    buildJsonObject {
                        put("type", "function_call_output")
                        put("call_id", call.id)
                        put("output", output.text)
                    },
                )
            })
        }
        if (!config.resumesAfterTools) send(buildJsonObject { put("type", "response.create") })
    }

    override fun close() {
        open = false
        socket?.close(1000, "bye")
        socket = null
    }

    private fun userMessage(text: String, image: ByteArray?) = buildJsonObject {
        put("type", "conversation.item.create")
        put(
            "item",
            buildJsonObject {
                put("type", "message")
                put("role", "user")
                put(
                    "content",
                    buildJsonArray {
                        add(buildJsonObject { put("type", "input_text"); put("text", text) })
                        if (image != null) {
                            add(buildJsonObject {
                                put("type", "input_image")
                                put("image_url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(image))
                            })
                        }
                    },
                )
            },
        )
    }

    private fun send(event: JsonObject) {
        socket?.send(event.toString())
    }

    /** The first message: everything about the session, tools included. */
    internal fun sessionUpdate(): JsonObject = buildJsonObject {
        put("type", "session.update")
        put(
            "session",
            buildJsonObject {
                put("type", "realtime")
                put("instructions", config.instructions)
                put("output_modalities", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("audio")) })
                put(
                    "audio",
                    buildJsonObject {
                        put(
                            "input",
                            buildJsonObject {
                                put("format", buildJsonObject { put("type", "audio/pcm"); put("rate", config.inputRate) })
                                put("turn_detection", buildJsonObject { put("type", "server_vad") })
                            },
                        )
                        put(
                            "output",
                            buildJsonObject {
                                put("format", buildJsonObject { put("type", "audio/pcm"); put("rate", 24_000) })
                                config.voice?.takeIf { it.isNotBlank() }?.let { put("voice", it) }
                            },
                        )
                    },
                )
                put(
                    "tools",
                    buildJsonArray {
                        for (tool in config.tools) add(buildJsonObject {
                            put("type", "function")
                            put("name", tool.name)
                            put("description", tool.description)
                            put("parameters", tool.parameters)
                        })
                    },
                )
                put("tool_choice", "auto")
            },
        )
    }

    internal fun handle(text: String) {
        val event = runCatching { Wire.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val type = event.str("type") ?: return
        when (type) {
            "session.created" -> Unit
            "session.updated" -> listener.onReady()
            "response.output_audio.delta", "response.audio.delta" ->
                event.str("delta")?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }?.let(listener::onAudio)
            "response.output_audio_transcript.delta", "response.audio_transcript.delta", "response.output_text.delta", "response.text.delta" ->
                event.str("delta")?.let(listener::onText)
            "input_audio_buffer.speech_started" -> listener.onSpeechStarted()
            "response.created" -> listener.onResponseStarted()
            "response.function_call_arguments.done" -> {
                val id = event.str("call_id") ?: return
                val call = ToolCall(id, event.str("name").orEmpty(), event.str("arguments") ?: "{}")
                val response = event.str("response_id") ?: ""
                synchronized(pending) { pending.getOrPut(response) { mutableListOf() } += call }
            }
            "response.done" -> {
                val response = event["response"] as? JsonObject
                val id = response?.str("id") ?: ""
                val status = response?.str("status")
                val calls = synchronized(pending) {
                    (pending.remove(id) ?: if (pending.size == 1 && id.isEmpty()) pending.remove(pending.keys.first()) else null).orEmpty()
                        .filter { it.id !in cancelled }
                }
                listener.onResponseDone()
                if (calls.isNotEmpty() && (status == null || status == "completed")) listener.onToolCalls(calls)
            }
            "openrouter.tool_call.cancelled" -> {
                val ids = (event["call_ids"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }?.toSet().orEmpty()
                synchronized(pending) { cancelled += ids }
                listener.onToolCallsCancelled(ids)
            }
            "error" -> {
                val error = event["error"] as? JsonObject
                val message = error?.str("message") ?: error?.str("code") ?: "realtime error"
                val retryable = error?.get("retryable")?.jsonPrimitive?.contentOrNull == "true"
                val code = error?.str("code").orEmpty()
                listener.onError(message, fatal = !retryable && code in FATAL_CODES)
            }
            else -> Unit // keepalives, item and buffer bookkeeping
        }
    }

    private inner class Events : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            open = true
            webSocket.send(sessionUpdate().toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            open = false
            listener.onClosed(reason.ifBlank { null })
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val wasOpen = open
            open = false
            val message = when (response?.code) {
                401 -> "The realtime API rejected the key"
                403 -> "This key has no access to the realtime API (it is in alpha on OpenRouter), or the model is not allowed"
                404 -> "No realtime endpoint at this address, or unknown model"
                null -> if (wasOpen) "The voice connection dropped: ${t.message}" else "Cannot reach the realtime API: ${t.message}"
                else -> "Realtime API refused the connection (HTTP ${response.code}): ${t.message}"
            }
            listener.onError(message, fatal = true)
            listener.onClosed(message)
        }
    }

    private fun JsonObject.str(key: String): String? = this[key]?.takeIf { it !is JsonNull }?.let {
        runCatching { it.jsonPrimitive.contentOrNull }.getOrNull()
    }

    companion object {
        private val FATAL_CODES = setOf("invalid_session", "session_already_configured", "unauthorized", "forbidden", "invalid_api_key")

        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .build()
        }
    }
}
