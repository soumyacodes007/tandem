package dev.tandem.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.Base64

/**
 * Google's Gemini Live API (BidiGenerateContent over WebSocket), with an AI Studio key.
 * Works with `gemini-4-live` and `gemini-3.8-live`.
 *
 * - The first message is `setup`; nothing else is sent until `setupComplete`.
 * - Tools are declared BLOCKING, so the model waits for each phone action to finish.
 * - Microphone audio goes as 16 kHz PCM; replies come back as 24 kHz PCM with transcripts.
 * - Tool results carry the element list as text; the screenshot goes just before them as a
 *   realtime video frame, which never interrupts the model.
 */
class GeminiLiveClient(
    private val config: RealtimeConfig,
    private val listener: RealtimeListener,
    private val client: OkHttpClient = RealtimeClient.defaultClient,
) : LiveChannel {

    private var socket: WebSocket? = null

    @Volatile
    private var ready = false

    @Volatile
    private var responding = false

    override fun connect() {
        val sep = if ('?' in config.url) '&' else '?'
        val url = config.apiKey?.takeIf { it.isNotBlank() }?.let { "${config.url}${sep}key=$it" } ?: config.url
        socket = client.newWebSocket(Request.Builder().url(url).build(), Events())
    }

    override fun sendAudio(pcm: ByteArray) {
        if (!ready) return
        send(buildJsonObject {
            put("realtimeInput", buildJsonObject {
                put("audio", blob("audio/pcm;rate=${config.inputRate}", pcm))
            })
        })
    }

    override fun sendText(text: String) {
        send(buildJsonObject { put("realtimeInput", buildJsonObject { put("text", text) }) })
    }

    override fun sendToolResults(results: List<Pair<ToolCall, ToolOutput>>) {
        results.lastOrNull { it.second.image != null }?.second?.image?.let { jpeg ->
            send(buildJsonObject { put("realtimeInput", buildJsonObject { put("video", blob("image/jpeg", jpeg)) }) })
        }
        send(buildJsonObject {
            put(
                "toolResponse",
                buildJsonObject {
                    put(
                        "functionResponses",
                        buildJsonArray {
                            for ((call, output) in results) add(buildJsonObject {
                                put("id", call.id)
                                put("name", call.name)
                                put("response", buildJsonObject { put("result", output.text) })
                            })
                        },
                    )
                },
            )
        })
    }

    override fun close() {
        ready = false
        socket?.close(1000, "bye")
        socket = null
    }

    private fun blob(mime: String, data: ByteArray) = buildJsonObject {
        put("mimeType", mime)
        put("data", Base64.getEncoder().encodeToString(data))
    }

    private fun send(message: JsonObject) {
        socket?.send(message.toString())
    }

    internal fun setup(): JsonObject = buildJsonObject {
        put(
            "setup",
            buildJsonObject {
                put("model", if (config.model.startsWith("models/")) config.model else "models/${config.model}")
                put(
                    "generationConfig",
                    buildJsonObject {
                        put("responseModalities", buildJsonArray { add(JsonPrimitive("AUDIO")) })
                        config.voice?.takeIf { it.isNotBlank() }?.let { voice ->
                            put("speechConfig", buildJsonObject {
                                put("voiceConfig", buildJsonObject {
                                    put("prebuiltVoiceConfig", buildJsonObject { put("voiceName", voice) })
                                })
                            })
                        }
                    },
                )
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray { add(buildJsonObject { put("text", config.instructions) }) })
                })
                if (config.tools.isNotEmpty()) {
                    put(
                        "tools",
                        buildJsonArray {
                            add(buildJsonObject {
                                put(
                                    "functionDeclarations",
                                    buildJsonArray {
                                        for (tool in config.tools) add(buildJsonObject {
                                            put("name", tool.name)
                                            put("description", tool.description)
                                            put("parameters", schema(tool.parameters))
                                            put("behavior", "BLOCKING")
                                        })
                                    },
                                )
                            })
                        },
                    )
                }
                put("inputAudioTranscription", buildJsonObject {})
                put("outputAudioTranscription", buildJsonObject {})
                put("realtimeInputConfig", buildJsonObject {
                    put("automaticActivityDetection", buildJsonObject {
                        put("silenceDurationMs", 500)
                        put("prefixPaddingMs", 120)
                    })
                })
                // Screenshots and audio fill the context; slide the window instead of ending.
                put("contextWindowCompression", buildJsonObject { put("slidingWindow", buildJsonObject {}) })
            },
        )
    }

    /** JSON Schema types to Gemini's upper-case schema types (object -> OBJECT …). */
    private fun schema(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> buildJsonObject {
            for ((key, value) in element) {
                if (key == "type" && value is JsonPrimitive) put(key, value.content.uppercase()) else put(key, schema(value))
            }
        }
        is JsonArray -> buildJsonArray { element.forEach { add(schema(it)) } }
        else -> element
    }

    internal fun handle(text: String) {
        val message = runCatching { Wire.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        if (message.containsKey("setupComplete")) {
            ready = true
            listener.onReady()
        }
        (message["toolCall"] as? JsonObject)?.let { toolCall ->
            val calls = (toolCall["functionCalls"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject) }.map { call ->
                ToolCall(
                    id = call.str("id") ?: call.str("name").orEmpty(),
                    name = call.str("name").orEmpty(),
                    arguments = (call["args"] ?: JsonObject(emptyMap())).toString(),
                )
            }
            if (calls.isNotEmpty()) listener.onToolCalls(calls)
        }
        (message["toolCallCancellation"] as? JsonObject)?.let { c ->
            val ids = (c["ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
            listener.onToolCallsCancelled(ids)
        }
        (message["serverContent"] as? JsonObject)?.let { content ->
            if (content["interrupted"].isTrue()) {
                responding = false
                listener.onSpeechStarted()
            }
            val parts = ((content["modelTurn"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
            for (part in parts) {
                val inline = (part as? JsonObject)?.get("inlineData") as? JsonObject ?: continue
                if (inline.str("mimeType")?.startsWith("audio/") != true) continue
                if (!responding) {
                    responding = true
                    listener.onResponseStarted()
                }
                inline.str("data")?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }?.let(listener::onAudio)
            }
            (content["outputTranscription"] as? JsonObject)?.str("text")?.takeIf { it.isNotEmpty() }?.let(listener::onText)
            (content["inputTranscription"] as? JsonObject)?.str("text")?.takeIf { it.isNotBlank() }?.let(listener::onHeard)
            if (content["turnComplete"].isTrue()) {
                responding = false
                listener.onResponseDone()
            }
        }
        (message["goAway"] as? JsonObject)?.let {
            listener.onError("Google is ending this voice session soon (${it.str("timeLeft") ?: "now"}); tap Listen again to continue.", fatal = false)
        }
    }

    private inner class Events : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(setup().toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

        override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = handle(bytes.utf8())

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            if (code != 1000) {
                listener.onError(closeMessage(code, reason), fatal = true)
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            ready = false
            listener.onClosed(reason.ifBlank { null })
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            ready = false
            val message = when (response?.code) {
                400, 401, 403 -> "Google refused the connection (HTTP ${response.code}); check the API key"
                404 -> "No Gemini Live endpoint at this address"
                null -> "Cannot reach Gemini Live: ${t.message}"
                else -> "Gemini Live refused the connection (HTTP ${response.code}): ${t.message}"
            }
            listener.onError(message, fatal = true)
            listener.onClosed(message)
        }
    }

    private fun closeMessage(code: Int, reason: String): String {
        val hint = when {
            "API key" in reason || code == 1008 && "key" in reason.lowercase() -> " (check the API key)"
            "model" in reason.lowercase() -> " (check the voice model name, e.g. gemini-4-live or gemini-3.8-live)"
            else -> ""
        }
        return "Gemini Live closed the session ($code): ${reason.ifBlank { "no reason given" }}$hint"
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.isTrue() = (this as? JsonPrimitive)?.contentOrNull == "true"
}
