package io.github.tokumeiesu.expressllama.core.runtime

import io.github.tokumeiesu.expressllama.core.agent.AgentToolCall
import io.github.tokumeiesu.expressllama.core.agent.AgentToolDefinition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ChatPayloadMessage(
    val role: String,
    val content: String,
    val imageBase64DataUrl: String? = null,
    val toolCalls: List<AgentToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
)

class ContextOverflowException(
    val promptTokens: Int,
    val contextSize: Int,
    override val message: String,
) : IOException(message)

sealed interface StreamDelta {
    data class Content(val text: String) : StreamDelta
    data class Reasoning(val text: String) : StreamDelta
    data class ToolCalls(val calls: List<AgentToolCall>) : StreamDelta
    data class Speed(val tokensPerSecond: Double?, val draftAcceptance: Double?, val promptTokensPerSecond: Double? = null) : StreamDelta
    data class Usage(val promptTokens: Int, val completionTokens: Int) : StreamDelta
    data object Done : StreamDelta
}

@Serializable
private data class SseErrorPayload(
    val message: String? = null,
    val type: String? = null,
    val code: Int? = null,
)

@Serializable
private data class SseChunk(
    val choices: List<SseChoice> = emptyList(),
    val timings: SseTimings? = null,
    val usage: SseUsage? = null,
    val error: SseErrorPayload? = null,
)

@Serializable
private data class SseChoice(
    val delta: SseDelta? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
private data class SseDelta(
    val content: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    @SerialName("tool_calls") val toolCalls: List<SseToolCallDelta>? = null,
)

@Serializable
private data class SseToolCallDelta(
    val index: Int = 0,
    val id: String? = null,
    val type: String? = null,
    val function: SseFunctionDelta? = null,
)

@Serializable
private data class SseFunctionDelta(
    val name: String? = null,
    val arguments: String? = null,
)

@Serializable
private data class SseTimings(
    @SerialName("predicted_per_second") val predictedPerSecond: Double? = null,
    @SerialName("prompt_per_second") val promptPerSecond: Double? = null,
    @SerialName("prompt_n") val promptN: Int? = null,
    @SerialName("predicted_n") val predictedN: Int? = null,
    @SerialName("draft_n") val draftN: Int? = null,
    @SerialName("draft_n_accepted") val draftNAccepted: Int? = null,
)

@Serializable
private data class SseUsage(
    @SerialName("prompt_tokens") val promptTokens: Int? = null,
    @SerialName("completion_tokens") val completionTokens: Int? = null,
)

class OpenAiSseClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mediaType = "application/json; charset=utf-8".toMediaType()

    fun estimateToolsTokenCount(tools: List<AgentToolDefinition>): Int {
        if (tools.isEmpty()) return 0
        val chars = tools.sumOf { it.id.length + it.description.length + it.parametersSchemaJson.length + 48 }
        return (chars / 3.4).toInt().coerceAtLeast(1)
    }

    internal fun buildChatRequestJson(
        messages: List<ChatPayloadMessage>,
        temperature: Double,
        maxTokens: Int,
        reasoningEffort: String? = null,
        hasEffortLevels: Boolean = false,
        tools: List<AgentToolDefinition> = emptyList(),
        stream: Boolean = true,
        isMobiInfer: Boolean = false,
    ): String = buildJsonObject {
        put("stream", stream)
        if (stream) {
            put("stream_options", buildJsonObject { put("include_usage", true) })
        }
        put("temperature", if (isMobiInfer) temperature.coerceIn(0.0, 1.5) else temperature)
        put("max_tokens", maxTokens)
        if (isMobiInfer) {
            // Align with MobiInfer-Android LocalServerChatClient sampling defaults to prevent erratic decoding.
            put("top_k", 20)
            put("top_p", 0.95)
            put("repeat_penalty", 1.05)
        }
        val cleanEffort = reasoningEffort?.trim()?.lowercase().orEmpty()
        if (cleanEffort.isNotEmpty() && cleanEffort != "auto" && cleanEffort != "default") {
            if (isMobiInfer) {
                put("chat_template_kwargs", buildJsonObject { put("enable_thinking", cleanEffort != "off" && cleanEffort != "none") })
            } else if (hasEffortLevels) {
                // llama-server maps "off"/"none" cleanly to enable_thinking=false without conflicting kwargs.
                put("reasoning_effort", cleanEffort)
            } else if (cleanEffort == "off" || cleanEffort == "none") {
                put("chat_template_kwargs", buildJsonObject { put("enable_thinking", false) })
            } else if (cleanEffort == "on") {
                put("chat_template_kwargs", buildJsonObject { put("enable_thinking", true) })
            } else {
                put("reasoning_effort", cleanEffort)
            }
        } else if (isMobiInfer) {
            put("chat_template_kwargs", buildJsonObject { put("enable_thinking", false) })
        }
        if (tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                for (t in tools) {
                    val schemaEl = runCatching { json.parseToJsonElement(t.parametersSchemaJson).jsonObject }
                        .getOrElse { buildJsonObject { put("type", "object"); put("properties", JsonObject(emptyMap())) } }
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", t.id)
                            put("description", t.description)
                            put("parameters", schemaEl)
                        })
                    })
                }
            })
            put("tool_choice", "auto")
        }
        put("messages", buildJsonArray {
            for (msg in messages) {
                add(buildJsonObject {
                    put("role", msg.role)
                    if (msg.role == "tool") {
                        msg.toolCallId?.let { put("tool_call_id", it) }
                        msg.toolName?.let { put("name", it) }
                        put("content", JsonPrimitive(msg.content))
                    } else if (msg.toolCalls.isNotEmpty()) {
                        if (msg.content.isNotEmpty()) put("content", JsonPrimitive(msg.content))
                        put("tool_calls", buildJsonArray {
                            for (tc in msg.toolCalls) {
                                add(buildJsonObject {
                                    put("id", tc.id)
                                    put("type", "function")
                                    put("function", buildJsonObject {
                                        put("name", tc.name)
                                        put("arguments", tc.argumentsJson.ifBlank { "{}" })
                                    })
                                })
                            }
                        })
                    } else if (msg.imageBase64DataUrl != null) {
                        put("content", JsonArray(listOf(
                            buildJsonObject {
                                put("type", "text")
                                put("text", msg.content)
                            },
                            buildJsonObject {
                                put("type", "image_url")
                                put("image_url", buildJsonObject { put("url", msg.imageBase64DataUrl) })
                            },
                        )))
                    } else {
                        put("content", JsonPrimitive(msg.content))
                    }
                })
            }
        })
    }.toString()

    suspend fun completeOnce(
        port: Int,
        apiKey: String?,
        messages: List<ChatPayloadMessage>,
        temperature: Double = 0.2,
        maxTokens: Int = 1024,
        reasoningEffort: String? = "off",
        hasEffortLevels: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        streamChat(
            port = port,
            apiKey = apiKey,
            messages = messages,
            temperature = temperature,
            maxTokens = maxTokens,
            reasoningEffort = reasoningEffort,
            hasEffortLevels = hasEffortLevels,
        ).collect { delta ->
            if (delta is StreamDelta.Content) sb.append(delta.text)
        }
        sb.toString().trim()
    }

    fun streamChat(
        port: Int,
        apiKey: String?,
        messages: List<ChatPayloadMessage>,
        temperature: Double = 0.7,
        maxTokens: Int = 2048,
        reasoningEffort: String? = null,
        hasEffortLevels: Boolean = false,
        tools: List<AgentToolDefinition> = emptyList(),
        isMobiInfer: Boolean = false,
    ): Flow<StreamDelta> = flow {
        val payload = buildChatRequestJson(
            messages = messages,
            temperature = temperature,
            maxTokens = maxTokens,
            reasoningEffort = reasoningEffort,
            hasEffortLevels = hasEffortLevels,
            tools = tools,
            stream = true,
            isMobiInfer = isMobiInfer,
        )

        val req = Request.Builder()
            .url("http://127.0.0.1:$port/v1/chat/completions")
            .post(payload.toRequestBody(mediaType))
            .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
            .build()

        data class ToolAcc(var id: String = "", val name: StringBuilder = StringBuilder(), val args: StringBuilder = StringBuilder())
        val toolAccumulators = sortedMapOf<Int, ToolAcc>()
        var emittedTools = false

        suspend fun flushToolCalls() {
            if (emittedTools || toolAccumulators.isEmpty()) return
            val calls = toolAccumulators.values.mapNotNull { acc ->
                val name = acc.name.toString().trim()
                if (name.isEmpty()) null else AgentToolCall(
                    id = acc.id.ifBlank { "call_${UUID.randomUUID().toString().take(8)}" },
                    name = name,
                    argumentsJson = acc.args.toString().ifBlank { "{}" },
                )
            }
            if (calls.isNotEmpty()) {
                emittedTools = true
                emit(StreamDelta.ToolCalls(calls))
            }
        }

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty()
                if (resp.code == 400 && errBody.contains("exceed_context_size_error")) {
                    val errObj = runCatching { json.parseToJsonElement(errBody).jsonObject["error"]?.jsonObject }.getOrNull()
                    val nPrompt = errObj?.get("n_prompt_tokens")?.jsonPrimitive?.intOrNull ?: 0
                    val nCtx = errObj?.get("n_ctx")?.jsonPrimitive?.intOrNull ?: 0
                    throw ContextOverflowException(nPrompt, nCtx, errBody.take(360))
                }
                throw IOException("llama-server HTTP ${resp.code}: ${errBody.take(300)}")
            }
            val body = resp.body ?: throw IOException("Empty SSE response")
            BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).useLines { lines ->
                for (line in lines) {
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") {
                        flushToolCalls()
                        emit(StreamDelta.Done)
                        return@use
                    }
                    val chunk = parseSseChunk(data) ?: continue
                    val choice = chunk.choices.firstOrNull()
                    val delta = choice?.delta
                    delta?.reasoningContent?.takeIf { it.isNotEmpty() }?.let {
                        emit(StreamDelta.Reasoning(it))
                    }
                    delta?.content?.takeIf { it.isNotEmpty() }?.let {
                        emit(StreamDelta.Content(it))
                    }
                    delta?.toolCalls?.forEach { tc ->
                        val acc = toolAccumulators.getOrPut(tc.index) { ToolAcc() }
                        tc.id?.takeIf { it.isNotBlank() }?.let { acc.id = it }
                        tc.function?.name?.let { acc.name.append(it) }
                        tc.function?.arguments?.let { acc.args.append(it) }
                    }
                    if (choice?.finishReason == "tool_calls") {
                        flushToolCalls()
                    }
                    chunk.usage?.let { u ->
                        val pt = u.promptTokens ?: 0
                        val ct = u.completionTokens ?: 0
                        if (pt > 0 || ct > 0) emit(StreamDelta.Usage(pt, ct))
                    }
                    chunk.timings?.let { t ->
                        val accept = if (t.draftN != null && t.draftN > 0 && t.draftNAccepted != null) {
                            t.draftNAccepted.toDouble() / t.draftN.toDouble() * 100.0
                        } else {
                            null
                        }
                        emit(StreamDelta.Speed(t.predictedPerSecond, accept, t.promptPerSecond))
                        if ((t.promptN ?: 0) > 0 || (t.predictedN ?: 0) > 0) {
                            emit(StreamDelta.Usage(t.promptN ?: 0, t.predictedN ?: 0))
                        }
                    }
                }
            }
            flushToolCalls()
            emit(StreamDelta.Done)
        }
    }.flowOn(Dispatchers.IO)

    internal fun parseSseError(data: String): String? {
        val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
        val errEl = obj["error"] ?: return null
        return when (errEl) {
            is JsonObject -> errEl["message"]?.jsonPrimitive?.content ?: errEl.toString()
            is JsonPrimitive -> errEl.content
            else -> errEl.toString()
        }.takeIf { it.isNotBlank() }
    }

    private fun parseSseChunk(data: String): SseChunk? {
        parseSseError(data)?.let { throw IOException("llama-server stream error: $it") }
        val chunk = runCatching { json.decodeFromString<SseChunk>(data) }.getOrNull() ?: return null
        chunk.error?.message?.takeIf { it.isNotBlank() }?.let {
            throw IOException("llama-server stream error: $it")
        }
        return chunk
    }
}
