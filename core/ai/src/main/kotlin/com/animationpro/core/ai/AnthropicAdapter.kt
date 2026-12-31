package com.animationpro.core.ai

import com.animationpro.core.model.McpToolDefinition
import com.animationpro.core.model.ProviderId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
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
import java.util.TreeMap

/**
 * Anthropic `/v1/messages` adapter (`anthropic-version: 2023-06-01`, `input_schema`, SSE streaming).
 */
class AnthropicAdapter(
    private val client: OkHttpClient = OpenAiAdapter.defaultHttpClient(),
    private val redactor: SecretRedactor = SecretRedactor(),
) : LlmProviderAdapter {

    override val providerId: ProviderId = ProviderId.ANTHROPIC
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun streamTurn(
        config: LlmProviderConfig,
        messages: List<AgentMessage>,
        tools: List<McpToolDefinition>,
        onTextDelta: suspend (String) -> Unit,
    ): LlmTurnResult = withContext(Dispatchers.IO) {
        val baseUrl = config.baseUrl.trimEnd('/')
        val apiKey = config.apiKey.trim()
        val requestBody = buildRequestBody(config, messages, tools)

        val request = Request.Builder()
            .url("$baseUrl/messages")
            .post(requestBody.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream, application/json")
            .header("anthropic-version", ANTHROPIC_VERSION)
            .apply {
                if (apiKey.isNotEmpty()) header("x-api-key", apiKey)
            }
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body
            if (!response.isSuccessful || body == null) {
                val errRaw = body?.string().orEmpty()
                throw IOException("Anthropic HTTP ${response.code}: ${redactor.redact(errRaw, listOf(apiKey))}")
            }

            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("text/event-stream")) {
                parseSseStream(body, onTextDelta)
            } else {
                parseJsonMessage(body.string(), onTextDelta)
            }
        }
    }

    override suspend fun verifyKey(config: LlmProviderConfig): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val baseUrl = config.baseUrl.trimEnd('/')
                val apiKey = config.apiKey.trim()
                val req = Request.Builder()
                    .url("$baseUrl/models")
                    .header("anthropic-version", ANTHROPIC_VERSION)
                    .apply { if (apiKey.isNotEmpty()) header("x-api-key", apiKey) }
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code}: ${redactor.redact(raw, listOf(apiKey))}")
                    }
                    "Connected (${providerId.displayName})"
                }
            }
        }

    internal fun buildRequestBody(
        config: LlmProviderConfig,
        messages: List<AgentMessage>,
        tools: List<McpToolDefinition>,
    ): JsonObject {
        val systemText = messages.filter { it.role == AgentRole.SYSTEM }
            .joinToString("\n\n") { it.text }
            .trim()

        return buildJsonObject {
            put("model", config.model)
            put("max_tokens", config.maxTokens)
            put("stream", true)
            put("temperature", config.temperature)
            if (systemText.isNotEmpty()) {
                put("system", systemText)
            }
            put("messages", buildJsonArray {
                for (msg in messages) {
                    when (msg.role) {
                        AgentRole.SYSTEM -> Unit
                        AgentRole.USER -> add(buildJsonObject {
                            put("role", "user")
                            put("content", msg.text)
                        })

                        AgentRole.ASSISTANT -> add(buildJsonObject {
                            put("role", "assistant")
                            put("content", buildJsonArray {
                                if (msg.text.isNotEmpty()) {
                                    add(buildJsonObject {
                                        put("type", "text")
                                        put("text", msg.text)
                                    })
                                }
                                for (tc in msg.toolCalls) {
                                    val inputObj = runCatching {
                                        json.parseToJsonElement(tc.argumentsJson).jsonObject
                                    }.getOrElse { buildJsonObject {} }
                                    add(buildJsonObject {
                                        put("type", "tool_use")
                                        put("id", tc.id)
                                        put("name", tc.name)
                                        put("input", inputObj)
                                    })
                                }
                            })
                        })

                        AgentRole.TOOL -> add(buildJsonObject {
                            put("role", "user")
                            put("content", buildJsonArray {
                                add(buildJsonObject {
                                    put("type", "tool_result")
                                    put("tool_use_id", msg.toolCallId.orEmpty())
                                    put("content", msg.text)
                                })
                            })
                        })
                    }
                }
            })
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    for (tool in tools) {
                        add(buildJsonObject {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("input_schema", tool.inputSchema)
                        })
                    }
                })
            }
        }
    }

    private suspend fun parseSseStream(
        body: okhttp3.ResponseBody,
        onTextDelta: suspend (String) -> Unit,
    ): LlmTurnResult {
        val textBuffer = StringBuilder()
        var stopReason: String? = null
        val toolUses = TreeMap<Int, ToolUseAccumulator>()

        SseParser.readEvents(body) { sse ->
            val payload = runCatching { json.parseToJsonElement(sse.data).jsonObject }.getOrNull()
                ?: return@readEvents
            when (payload["type"]?.jsonPrimitive?.contentOrNull ?: sse.event) {
                "content_block_start" -> {
                    val idx = payload["index"]?.jsonPrimitive?.intOrNull ?: 0
                    val block = payload["content_block"]?.jsonObject ?: return@readEvents
                    if (block["type"]?.jsonPrimitive?.contentOrNull == "tool_use") {
                        toolUses[idx] = ToolUseAccumulator(
                            id = block["id"]?.jsonPrimitive?.contentOrNull ?: "toolu_$idx",
                            name = block["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        )
                    }
                }

                "content_block_delta" -> {
                    val idx = payload["index"]?.jsonPrimitive?.intOrNull ?: 0
                    val delta = payload["delta"]?.jsonObject ?: return@readEvents
                    when (delta["type"]?.jsonPrimitive?.contentOrNull) {
                        "text_delta" -> {
                            val text = delta["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            if (text.isNotEmpty()) {
                                textBuffer.append(text)
                                onTextDelta(text)
                            }
                        }

                        "input_json_delta" -> {
                            val partial = delta["partial_json"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            toolUses[idx]?.partialJson?.append(partial)
                        }
                    }
                }

                "message_delta" -> {
                    stopReason = payload["delta"]?.jsonObject
                        ?.get("stop_reason")?.jsonPrimitive?.contentOrNull ?: stopReason
                }
            }
        }

        val calls = toolUses.values.map { acc ->
            AgentToolCall(
                id = acc.id,
                name = acc.name,
                argumentsJson = acc.partialJson.toString().ifBlank { "{}" },
            )
        }.filter { it.name.isNotEmpty() }

        return LlmTurnResult(
            text = textBuffer.toString(),
            toolCalls = calls,
            finishReason = stopReason,
        )
    }

    private suspend fun parseJsonMessage(
        raw: String,
        onTextDelta: suspend (String) -> Unit,
    ): LlmTurnResult {
        val root = json.parseToJsonElement(raw).jsonObject
        val contentArr = root["content"] as? JsonArray ?: return LlmTurnResult(text = "")
        val textBuffer = StringBuilder()
        val toolCalls = mutableListOf<AgentToolCall>()

        for (item in contentArr) {
            val block = item as? JsonObject ?: continue
            when (block["type"]?.jsonPrimitive?.contentOrNull) {
                "text" -> {
                    val text = block["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (text.isNotEmpty()) {
                        textBuffer.append(text)
                        onTextDelta(text)
                    }
                }

                "tool_use" -> {
                    val name = block["name"]?.jsonPrimitive?.contentOrNull ?: continue
                    val id = block["id"]?.jsonPrimitive?.contentOrNull ?: "toolu_${toolCalls.size}"
                    val input = block["input"]?.toString() ?: "{}"
                    toolCalls.add(AgentToolCall(id = id, name = name, argumentsJson = input))
                }
            }
        }

        return LlmTurnResult(
            text = textBuffer.toString(),
            toolCalls = toolCalls,
            finishReason = root["stop_reason"]?.jsonPrimitive?.contentOrNull,
        )
    }

    private class ToolUseAccumulator(
        val id: String,
        val name: String,
        val partialJson: StringBuilder = StringBuilder(),
    )

    companion object {
        const val ANTHROPIC_VERSION = "2023-06-01"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
