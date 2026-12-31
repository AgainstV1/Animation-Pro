package com.animationpro.core.enginebridge

import com.animationpro.core.model.McpContentBlock
import com.animationpro.core.model.McpPromptArgument
import com.animationpro.core.model.McpPromptDefinition
import com.animationpro.core.model.McpResourceDefinition
import com.animationpro.core.model.McpToolCallResult
import com.animationpro.core.model.McpToolDefinition
import com.animationpro.core.model.McpToolTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Typed error raised when an MCP transport or JSON-RPC call fails.
 */
class McpClientException(
    val code: Int,
    override val message: String,
    val httpStatus: Int? = null,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * OkHttp client for the in-app Blender 5.3.1 MCP `2026-07-28` Streamable HTTP server (`POST /mcp`).
 * Implements [McpToolTransport] as the Single Source of Truth shared with `:core:ai`.
 */
class McpClient(
    private val baseUrl: String,
    private val bearerTokenProvider: () -> String,
    private val client: OkHttpClient = defaultHttpClient(),
) : McpToolTransport {

    private val requestIdSeq = AtomicLong(1L)
    private val json = Json { ignoreUnknownKeys = true }
    private val normalizedBaseUrl = baseUrl.trimEnd('/')

    suspend fun initialize(
        clientName: String = "animation-pro-android",
        clientVersion: String = "1.0.0",
    ): JsonObject = rpc(
        method = "initialize",
        params = buildJsonObject {
            put("protocolVersion", MCP_PROTOCOL_VERSION)
            put("capabilities", buildJsonObject {})
            put("clientInfo", buildJsonObject {
                put("name", clientName)
                put("version", clientVersion)
            })
        },
    ).jsonObject

    suspend fun ping(): JsonObject = rpc(
        method = "ping",
        params = buildJsonObject {},
    ).jsonObject

    override suspend fun listTools(
        cursor: String?,
        query: String?,
        category: String?,
        includeAllBpy: Boolean,
        limit: Int,
    ): List<McpToolDefinition> {
        val params = buildJsonObject {
            if (!cursor.isNullOrBlank()) put("cursor", cursor)
            if (!query.isNullOrBlank()) put("query", query)
            if (!category.isNullOrBlank()) put("category", category)
            if (includeAllBpy) put("include_all_bpy", true)
            put("limit", limit.coerceIn(1, 200))
        }
        val result = rpc(method = "tools/list", params = params).jsonObject
        val toolsArray = result["tools"]?.jsonArray ?: JsonArray(emptyList())
        return toolsArray.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            McpToolDefinition(
                name = name,
                description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                inputSchema = obj["inputSchema"] as? JsonObject ?: buildJsonObject {},
                category = obj["category"]?.jsonPrimitive?.contentOrNull,
            )
        }
    }

    override suspend fun callTool(
        name: String,
        arguments: JsonObject,
    ): McpToolCallResult {
        val result = rpc(
            method = "tools/call",
            mcpName = name,
            params = buildJsonObject {
                put("name", name)
                put("arguments", arguments)
            },
        ).jsonObject

        val isError = result["isError"]?.jsonPrimitive?.booleanOrNull ?: false
        val blocks = result["content"]?.jsonArray?.mapNotNull { item ->
            val block = item as? JsonObject ?: return@mapNotNull null
            when (block["type"]?.jsonPrimitive?.contentOrNull) {
                "text" -> block["text"]?.jsonPrimitive?.contentOrNull?.let { McpContentBlock.Text(it) }
                "image" -> {
                    val data = block["data"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val mime = block["mimeType"]?.jsonPrimitive?.contentOrNull ?: "image/png"
                    McpContentBlock.Image(data = data, mimeType = mime)
                }
                else -> null
            }
        } ?: emptyList()

        return McpToolCallResult(
            content = blocks,
            isError = isError,
            rawJson = result.toString(),
        )
    }

    override suspend fun pushUndoMarker(label: String): Boolean {
        return runCatching {
            val res = callTool(
                name = "bpy_execute_operator",
                arguments = buildJsonObject {
                    put("operator_id", "ed.undo_push")
                    put("params", buildJsonObject {
                        put("message", label)
                    })
                    put("push_undo", false)
                },
            )
            !res.isError
        }.getOrDefault(false)
    }

    suspend fun listResources(): List<McpResourceDefinition> {
        val result = rpc(method = "resources/list", params = buildJsonObject {}).jsonObject
        return result["resources"]?.jsonArray?.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val uri = obj["uri"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            McpResourceDefinition(
                uri = uri,
                name = obj["name"]?.jsonPrimitive?.contentOrNull ?: uri,
                description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: "application/json",
            )
        } ?: emptyList()
    }

    suspend fun readResource(uri: String): JsonObject = rpc(
        method = "resources/read",
        mcpName = uri,
        params = buildJsonObject { put("uri", uri) },
    ).jsonObject

    suspend fun listPrompts(): List<McpPromptDefinition> {
        val result = rpc(method = "prompts/list", params = buildJsonObject {}).jsonObject
        return result["prompts"]?.jsonArray?.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val args = obj["arguments"]?.jsonArray?.mapNotNull { argElem ->
                val argObj = argElem as? JsonObject ?: return@mapNotNull null
                val argName = argObj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                McpPromptArgument(
                    name = argName,
                    description = argObj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    required = argObj["required"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
            } ?: emptyList()
            McpPromptDefinition(
                name = name,
                description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                arguments = args,
            )
        } ?: emptyList()
    }

    suspend fun getPrompt(name: String, arguments: JsonObject = buildJsonObject {}): JsonObject =
        rpc(
            method = "prompts/get",
            mcpName = name,
            params = buildJsonObject {
                put("name", name)
                put("arguments", arguments)
            },
        ).jsonObject

    suspend fun health(): JsonObject = getJson("/health")

    suspend fun discovery(): JsonObject = getJson("/discovery")

    private suspend fun getJson(path: String): JsonObject = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url("$normalizedBaseUrl$path")
            .get()
        val token = bearerTokenProvider().trim()
        if (token.isNotEmpty()) {
            reqBuilder.header("Authorization", "Bearer $token")
        }
        client.newCall(reqBuilder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw McpClientException(
                    code = -32000,
                    message = "GET $path failed with HTTP ${response.code}: $raw",
                    httpStatus = response.code,
                )
            }
            json.parseToJsonElement(raw).jsonObject
        }
    }

    private suspend fun rpc(
        method: String,
        params: JsonObject,
        mcpName: String? = null,
    ): JsonElement = withContext(Dispatchers.IO) {
        val id = requestIdSeq.getAndIncrement()
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        val reqBuilder = Request.Builder()
            .url("$normalizedBaseUrl/mcp")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", MCP_PROTOCOL_VERSION)
            .header("Mcp-Method", method)

        if (!mcpName.isNullOrBlank()) {
            reqBuilder.header("Mcp-Name", mcpName)
        }
        val token = bearerTokenProvider().trim()
        if (token.isNotEmpty()) {
            reqBuilder.header("Authorization", "Bearer $token")
        }

        client.newCall(reqBuilder.build()).execute().use { response ->
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw McpClientException(
                    code = -32000,
                    message = "MCP HTTP ${response.code}: ${raw.ifBlank { response.message }}",
                    httpStatus = response.code,
                )
            }
            val jsonText = if (contentType.contains("text/event-stream")) {
                extractLastSseDataJson(raw)
                    ?: throw McpClientException(-32700, "Empty SSE response from MCP server", response.code)
            } else {
                raw
            }
            val envelope = try {
                json.parseToJsonElement(jsonText).jsonObject
            } catch (e: Exception) {
                throw McpClientException(-32700, "Malformed JSON-RPC response: ${e.message}", response.code, e)
            }
            val errorObj = envelope["error"] as? JsonObject
            if (errorObj != null) {
                val errCode = errorObj["code"]?.jsonPrimitive?.intOrNull ?: -32603
                val errMsg = errorObj["message"]?.jsonPrimitive?.contentOrNull ?: "Unknown MCP error"
                throw McpClientException(errCode, errMsg, response.code)
            }
            envelope["result"] ?: buildJsonObject {}
        }
    }

    private fun extractLastSseDataJson(sseBody: String): String? {
        var lastData: String? = null
        for (line in sseBody.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("data:")) {
                val data = trimmed.removePrefix("data:").trim()
                if (data.isNotEmpty() && data != "[DONE]") {
                    lastData = data
                }
            }
        }
        return lastData
    }

    companion object {
        const val MCP_PROTOCOL_VERSION = "2026-07-28"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
