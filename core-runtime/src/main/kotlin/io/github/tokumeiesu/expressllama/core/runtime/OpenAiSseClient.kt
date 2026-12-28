package io.github.tokumeiesu.expressllama.core.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

data class ChatPayloadMessage(
    val role: String,
    val content: String,
    val imageBase64DataUrl: String? = null,
)

sealed interface StreamDelta {
    data class Content(val text: String) : StreamDelta
    data class Reasoning(val text: String) : StreamDelta
    data class Speed(val tokensPerSecond: Double?, val draftAcceptance: Double?) : StreamDelta
    data object Done : StreamDelta
}

@Serializable
private data class SseChunk(
    val choices: List<SseChoice> = emptyList(),
    val timings: SseTimings? = null,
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
)

@Serializable
private data class SseTimings(
    @SerialName("predicted_per_second") val predictedPerSecond: Double? = null,
    @SerialName("draft_n") val draftN: Int? = null,
    @SerialName("draft_n_accepted") val draftNAccepted: Int? = null,
)

class OpenAiSseClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mediaType = "application/json; charset=utf-8".toMediaType()

    internal fun buildChatRequestJson(
        messages: List<ChatPayloadMessage>,
        temperature: Double,
        maxTokens: Int,
        reasoningEffort: String? = null,
        hasEffortLevels: Boolean = false,
    ): String = buildJsonObject {
        put("stream", true)
        put("temperature", temperature)
        put("max_tokens", maxTokens)
        val cleanEffort = reasoningEffort?.trim()?.lowercase().orEmpty()
        if (cleanEffort.isNotEmpty() && cleanEffort != "auto" && cleanEffort != "default") {
            if (hasEffortLevels) {
                // llama-server maps "off"/"none" cleanly to enable_thinking=false without conflicting kwargs.
                put("reasoning_effort", cleanEffort)
            } else if (cleanEffort == "off" || cleanEffort == "none") {
                put("chat_template_kwargs", buildJsonObject { put("enable_thinking", false) })
            } else if (cleanEffort == "on") {
                put("chat_template_kwargs", buildJsonObject { put("enable_thinking", true) })
            } else {
                put("reasoning_effort", cleanEffort)
            }
        }
        put("messages", buildJsonArray {
            for (msg in messages) {
                add(buildJsonObject {
                    put("role", msg.role)
                    if (msg.imageBase64DataUrl != null) {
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

    fun streamChat(
        port: Int,
        apiKey: String?,
        messages: List<ChatPayloadMessage>,
        temperature: Double = 0.7,
        maxTokens: Int = 2048,
        reasoningEffort: String? = null,
        hasEffortLevels: Boolean = false,
    ): Flow<StreamDelta> = flow {
        val payload = buildChatRequestJson(
            messages = messages,
            temperature = temperature,
            maxTokens = maxTokens,
            reasoningEffort = reasoningEffort,
            hasEffortLevels = hasEffortLevels,
        )

        val req = Request.Builder()
            .url("http://127.0.0.1:$port/v1/chat/completions")
            .post(payload.toRequestBody(mediaType))
            .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("llama-server HTTP ${resp.code}: ${resp.body?.string().orEmpty().take(300)}")
            }
            val body = resp.body ?: throw IOException("Empty SSE response")
            BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).useLines { lines ->
                for (line in lines) {
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") {
                        emit(StreamDelta.Done)
                        return@use
                    }
                    val chunk = runCatching { json.decodeFromString<SseChunk>(data) }.getOrNull() ?: continue
                    val delta = chunk.choices.firstOrNull()?.delta
                    delta?.reasoningContent?.takeIf { it.isNotEmpty() }?.let {
                        emit(StreamDelta.Reasoning(it))
                    }
                    delta?.content?.takeIf { it.isNotEmpty() }?.let {
                        emit(StreamDelta.Content(it))
                    }
                    chunk.timings?.let { t ->
                        val accept = if (t.draftN != null && t.draftN > 0 && t.draftNAccepted != null) {
                            t.draftNAccepted.toDouble() / t.draftN.toDouble() * 100.0
                        } else {
                            null
                        }
                        emit(StreamDelta.Speed(t.predictedPerSecond, accept))
                    }
                }
            }
            emit(StreamDelta.Done)
        }
    }.flowOn(Dispatchers.IO)
}
