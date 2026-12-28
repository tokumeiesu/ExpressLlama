package io.github.tokumeiesu.expressllama.core.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight HTTP JSON-RPC 2.0 client for MCP servers configured by the user.
 */
class McpClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mediaType = "application/json; charset=utf-8".toMediaType()
    private val nextId = AtomicInteger(1)

    fun callTool(server: McpServerConfig, toolName: String, arguments: JsonObject): String {
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", nextId.getAndIncrement())
            put("method", "tools/call")
            put("params", buildJsonObject {
                put("name", toolName)
                put("arguments", arguments)
            })
        }.toString()
        val req = Request.Builder()
            .url(server.url)
            .apply { if (!server.authHeader.isNullOrBlank()) header("Authorization", server.authHeader) }
            .post(payload.toRequestBody(mediaType))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("MCP HTTP ${resp.code}: ${raw.take(400)}")
            return raw.take(24_000)
        }
    }
}
