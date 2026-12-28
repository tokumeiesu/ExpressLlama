package io.github.tokumeiesu.expressllama.core.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

/**
 * Fallback parser for models whose chat template emits inline `<tool_call>{...}</tool_call>`
 * JSON blocks instead of OpenAI SSE `tool_calls` deltas.
 */
object ToolCallParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val TOOL_CALL_BLOCK = Regex("""<tool_call>\s*(\{.*?\})\s*</tool_call>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    fun extractInlineToolCalls(text: String): Pair<String, List<AgentToolCall>> {
        val calls = mutableListOf<AgentToolCall>()
        val cleaned = TOOL_CALL_BLOCK.replace(text) { match ->
            val raw = match.groupValues[1]
            val parsed = runCatching {
                val obj = json.parseToJsonElement(raw).jsonObject
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val argsObj = obj["arguments"]
                val argsJson = when {
                    argsObj == null -> "{}"
                    argsObj.toString().startsWith("\"") -> runCatching { argsObj.jsonPrimitive.content }.getOrDefault("{}")
                    else -> argsObj.toString()
                }
                if (name.isNotEmpty()) {
                    AgentToolCall(
                        id = obj["id"]?.jsonPrimitive?.contentOrNull ?: "call_${UUID.randomUUID().toString().take(8)}",
                        name = name,
                        argumentsJson = argsJson,
                    )
                } else null
            }.getOrNull()
            if (parsed != null) {
                calls += parsed
                ""
            } else {
                match.value
            }
        }
        return cleaned.trim() to calls
    }
}
