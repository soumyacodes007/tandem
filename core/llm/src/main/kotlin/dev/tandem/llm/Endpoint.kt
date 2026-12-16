package dev.tandem.llm

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Where to send requests and which model to use. Any OpenAI-compatible chat completions API. */
data class Endpoint(
    /** e.g. https://openrouter.ai/api/v1 (the `/chat/completions` path is added). */
    val baseUrl: String,
    /** Sent as a bearer token; null for local servers that need none. */
    val apiKey: String?,
    val model: String,
    /** Room for the reply; thinking tokens count against it on some APIs, so keep it generous. */
    val maxTokens: Int = 2_000,
    val temperature: Double? = 0.0,
    /** Extra request headers (OpenRouter attribution, gateways). */
    val headers: Map<String, String> = emptyMap(),
    /** Extra top-level JSON fields, e.g. `reasoning` or `provider` options. */
    val extraBody: Map<String, JsonElement> = emptyMap(),
    /** Like [extraBody], but dropped (and remembered) if the API rejects the request with 400. */
    val optionalBody: Map<String, JsonElement> = emptyMap(),
) {
    val url: String get() = baseUrl.trimEnd('/') + "/chat/completions"
}

/** Ready-made settings for common providers. The model can always be changed. */
enum class Provider(
    val title: String,
    val baseUrl: String,
    val defaultModel: String,
    val needsKey: Boolean,
    val keyUrl: String?,
) {
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "google/gemini-3.5-flash-lite", true, "https://openrouter.ai/settings/keys"),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-3.5-flash-lite", true, "https://aistudio.google.com/apikey"),
    OPENAI("OpenAI", "https://api.openai.com/v1", "", true, "https://platform.openai.com/api-keys"),
    OLLAMA("Ollama (your computer)", "http://192.168.1.10:11434/v1", "", false, null),
    LM_STUDIO("LM Studio (your computer)", "http://192.168.1.10:1234/v1", "", false, null),
    CUSTOM("Other OpenAI-compatible API", "https://", "", false, null),
    ;

    /**
     * Request fields that make replies start sooner by keeping model "thinking" to a minimum.
     * Optional: a model that does not accept them gets the request without them.
     */
    fun fastParams(): Map<String, JsonElement> = when (this) {
        GEMINI, OPENAI -> mapOf("reasoning_effort" to JsonPrimitive("minimal"))
        OPENROUTER -> mapOf("reasoning" to JsonObject(mapOf("effort" to JsonPrimitive("minimal"))))
        else -> emptyMap()
    }

    /** Headers some providers like to see. */
    fun headers(): Map<String, String> = when (this) {
        OPENROUTER -> mapOf("X-Title" to "Tandem", "HTTP-Referer" to "https://github.com/soumyacodes007/tandem")
        else -> emptyMap()
    }
}
