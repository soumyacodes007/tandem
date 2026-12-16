package dev.tandem.llm

import dev.tandem.agent.ModelRequest
import dev.tandem.agent.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64

/** The JSON that goes over the wire, both ways. */
internal object Wire {
    val json = Json { ignoreUnknownKeys = true }

    fun body(endpoint: Endpoint, request: ModelRequest, stream: Boolean = true, optional: Boolean = true): String = buildJsonObject {
        put("model", endpoint.model)
        put("stream", stream)
        put("max_tokens", endpoint.maxTokens)
        endpoint.temperature?.let { put("temperature", it) }
        put(
            "messages",
            buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", request.system) })
                for (turn in request.turns) add(
                    buildJsonObject {
                        put("role", if (turn.role == Role.USER) "user" else "assistant")
                        val image = turn.image
                        if (image == null) {
                            put("content", turn.text)
                        } else {
                            put(
                                "content",
                                buildJsonArray {
                                    add(buildJsonObject { put("type", "text"); put("text", turn.text) })
                                    add(
                                        buildJsonObject {
                                            put("type", "image_url")
                                            put(
                                                "image_url",
                                                buildJsonObject { put("url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(image)) },
                                            )
                                        },
                                    )
                                },
                            )
                        }
                    },
                )
            },
        )
        for ((key, value) in endpoint.extraBody) put(key, value)
        if (optional) for ((key, value) in endpoint.optionalBody) put(key, value)
    }.toString()

    /** The text in one streamed chunk; throws if the chunk reports an error. */
    fun delta(data: String): String? {
        val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
        errorMessage(obj)?.let { throw ModelException(it) }
        val choice = (obj["choices"] as? JsonArray)?.firstOrNull()?.jsonObject ?: return null
        val delta = choice["delta"] as? JsonObject ?: choice["message"] as? JsonObject ?: return null
        return when (val content = delta["content"]) {
            is JsonPrimitive -> content.contentOrNull
            is JsonArray -> content.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }.joinToString("")
            else -> null
        }
    }

    fun errorMessage(obj: JsonObject): String? {
        val error = obj["error"] ?: return null
        return when (error) {
            is JsonObject -> error["message"]?.jsonPrimitive?.contentOrNull ?: error.toString()
            is JsonPrimitive -> error.contentOrNull
            else -> error.toString()
        }
    }

    /** A readable message for a failed HTTP response. */
    fun httpError(status: Int, body: String): String {
        val fromJson = runCatching { errorMessage(json.parseToJsonElement(body).jsonObject) }.getOrNull()
        val detail = (fromJson ?: body.trim()).take(300)
        val hint = when (status) {
            401, 403 -> " (check the API key)"
            404 -> " (check the model name and the address)"
            429 -> " (rate limited or out of credit)"
            else -> ""
        }
        return "HTTP $status$hint" + if (detail.isNotEmpty()) ": $detail" else ""
    }

}
