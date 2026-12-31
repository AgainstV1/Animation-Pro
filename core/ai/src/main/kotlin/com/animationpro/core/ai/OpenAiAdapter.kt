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
import java.util.concurrent.TimeUnit

/**
 * OpenAI `/v1/chat/completions` adapter with SSE streaming and function calling.
 */
open class OpenAiAdapter(
    private val client: OkHttpClient = defaultHttpClient(),
    private val redactor: SecretRedactor = SecretRedactor(),
    override val providerId: ProviderId = ProviderId.OPENAI,
) : LlmProviderAdapter {

    protected val json = Json { ignoreUnknownKeys = true }

    override suspend fun streamTurn(
        config: LlmProviderConfig,
        messages: List<AgentMessage>,
        tools: List<McpToolDefinition>,
        onTextDelta: suspend (String) -> Unit,
    ): LlmTurnResult = withContext(Dispatchers.IO) {
        val baseUrl = config.baseUrl.trimEnd('/')
        val requestBody = buildRequestBody(config, messages, tools)
        val reqBuilder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .post(requestBody.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream, application/json")

        val apiKey = config.apiKey.trim()
        if (apiKey.isNotEmpty()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }

        client.newCall(reqBuilder.build()).execute().use { response ->
            val body = response.body
            if (!response.isSuccessful || body == null) {
                val errRaw = body?.string().orEmpty()
                val safeErr = redactor.redact(errRaw, listOf(apiKey))
                throw IOException("Provider HTTP ${response.code}: $safeErr")
            }

            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("text/event-stream")) {
                parseSseStream(body, onTextDelta)
            } else {
                parseJsonCompletion(body.string(), onTextDelta)
            }
        }
    }

    override suspend fun verifyKey(config: LlmProviderConfig): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val baseUrl = config.baseUrl.trimEnd('/')
                val reqBuilder = Request.Builder()
                    .url("$baseUrl/models")
                    .get()
                val apiKey = config.apiKey.trim()
                if (apiKey.isNotEmpty()) {
                    reqBuilder.header("Authorization", "Bearer $apiKey")
                }
                client.newCall(reqBuilder.build()).execute().use { resp ->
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
    ): JsonObject = buildJsonObject {
        put("model", config.model)
        put("stream", true)
        put("temperature", config.temperature)
        put("max_tokens", config.maxTokens)
        put("messages", buildJsonArray {
            for (msg in messages) {
                when (msg.role) {
                    AgentRole.SYSTEM -> add(buildJsonObject {
                        put("role", "system")
                        put("content", msg.text)
                    })

                    AgentRole.USER -> add(buildJsonObject {
                        put("role", "user")
                        put("content", msg.text)
                    })

                    AgentRole.ASSISTANT -> add(buildJsonObject {
                        put("role", "assistant")
                        if (msg.text.isNotEmpty() || msg.toolCalls.isEmpty()) {
                            put("content", msg.text)
                        }
                        if (msg.toolCalls.isNotEmpty()) {
                            put("tool_calls", buildJsonArray {
                                for (tc in msg.toolCalls) {
                                    add(buildJsonObject {
                                        put("id", tc.id)
                                        put("type", "function")
                                        put("function", buildJsonObject {
                                            put("name", tc.name)
                                            put("arguments", tc.argumentsJson)
                                        })
                                    })
                                }
                            })
                        }
                    })

                    AgentRole.TOOL -> add(buildJsonObject {
                        put("role", "tool")
                        put("tool_call_id", msg.toolCallId.orEmpty())
                        put("content", msg.text)
                    })
                }
            }
        })
        if (tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                for (tool in tools) {
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("parameters", tool.inputSchema)
                        })
                    })
                }
            })
        }
    }

    private suspend fun parseSseStream(
        body: okhttp3.ResponseBody,
        onTextDelta: suspend (String) -> Unit,
    ): LlmTurnResult {
        val textBuffer = StringBuilder()
        var finishReason: String? = null
        val toolCallBuilders = TreeMap<Int, ToolCallAccumulator>()

        SseParser.readEvents(body) { sse ->
            if (sse.data == "[DONE]") return@readEvents
            val chunk = runCatching { json.parseToJsonElement(sse.data).jsonObject }.getOrNull()
                ?: return@readEvents
            val choice = chunk["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: return@readEvents
            choice["finish_reason"]?.jsonPrimitive?.contentOrNull?.let { finishReason = it }
            val delta = choice["delta"]?.jsonObject ?: return@readEvents

            delta["content"]?.jsonPrimitive?.contentOrNull?.let { contentDelta ->
                if (contentDelta.isNotEmpty()) {
                    textBuffer.append(contentDelta)
                    onTextDelta(contentDelta)
                }
            }

            delta["tool_calls"]?.jsonArray?.forEach { tcElem ->
                val tcObj = tcElem as? JsonObject ?: return@forEach
                val idx = tcObj["index"]?.jsonPrimitive?.intOrNull ?: 0
                val acc = toolCallBuilders.getOrPut(idx) { ToolCallAccumulator() }
                tcObj["id"]?.jsonPrimitive?.contentOrNull?.let { if (it.isNotEmpty()) acc.id = it }
                val fn = tcObj["function"] as? JsonObject
                fn?.get("name")?.jsonPrimitive?.contentOrNull?.let { acc.name.append(it) }
                fn?.get("arguments")?.jsonPrimitive?.contentOrNull?.let { acc.arguments.append(it) }
            }
        }

        val toolCalls = toolCallBuilders.values.mapIndexed { idx, acc ->
            AgentToolCall(
                id = acc.id.ifEmpty { "call_$idx" },
                name = acc.name.toString(),
                argumentsJson = acc.arguments.toString().ifBlank { "{}" },
            )
        }.filter { it.name.isNotEmpty() }

        return LlmTurnResult(
            text = textBuffer.toString(),
            toolCalls = toolCalls,
            finishReason = finishReason,
        )
    }

    private suspend fun parseJsonCompletion(
        raw: String,
        onTextDelta: suspend (String) -> Unit,
    ): LlmTurnResult {
        val root = json.parseToJsonElement(raw).jsonObject
        val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: return LlmTurnResult(text = "")
        val message = choice["message"]?.jsonObject ?: return LlmTurnResult(text = "")
        val content = message["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (content.isNotEmpty()) onTextDelta(content)

        val toolCalls = (message["tool_calls"] as? JsonArray)?.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            val fn = obj["function"] as? JsonObject ?: return@mapIndexedNotNull null
            val name = fn["name"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
            AgentToolCall(
                id = obj["id"]?.jsonPrimitive?.contentOrNull ?: "call_$idx",
                name = name,
                argumentsJson = fn["arguments"]?.jsonPrimitive?.contentOrNull ?: "{}",
            )
        } ?: emptyList()

        return LlmTurnResult(
            text = content,
            toolCalls = toolCalls,
            finishReason = choice["finish_reason"]?.jsonPrimitive?.contentOrNull,
        )
    }

    private class ToolCallAccumulator {
        var id: String = ""
        val name = StringBuilder()
        val arguments = StringBuilder()
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
