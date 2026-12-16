package dev.tandem.llm

import dev.tandem.agent.LivePrompt
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The two tools a realtime voice model gets: `look` and `phone`. */
object LiveTools {
    val all: List<ToolDef> = listOf(
        ToolDef(
            name = LivePrompt.LOOK,
            description = "See the phone screen: returns the numbered on-screen elements; a screenshot follows as a message.",
            parameters = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
            },
        ),
        ToolDef(
            name = LivePrompt.PHONE,
            description = "Operate the phone with action lines (one per line, e.g. \"open Clock\", \"tap #4\", \"type #2 \\\"hello\\\"\"). Returns what happened and the new screen.",
            parameters = buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put("commands", buildJsonObject {
                            put("type", "string")
                            put("description", "Action lines from the reference, one per line")
                        })
                    },
                )
                put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("commands")) })
            },
        ),
    )

    /** The `commands` argument of a `phone` call (tolerates plain text instead of JSON). */
    fun commands(arguments: String): String = runCatching {
        Wire.json.parseToJsonElement(arguments).let { it as kotlinx.serialization.json.JsonObject }["commands"]
            ?.let { (it as kotlinx.serialization.json.JsonPrimitive).content }
    }.getOrNull() ?: arguments
}
