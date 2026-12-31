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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Google Gemini `/v1beta/models/{model}:streamGenerateContent?alt=sse` adapter.
 * Uses `x-goog-api-key` header so API keys never appear in request URLs or logs.
 */
class GeminiAdapter(
    private val client: OkHttpClient = OpenAiAdapter.defaultHttpClient(),
    private val redactor: SecretRedactor = SecretRedactor(),
) : LlmProviderAdapter {

    override val providerId: ProviderId = ProviderId.GEMINI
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
            .url("$baseUrl/models/${config.model}:streamGenerateContent?alt=sse")
            .post(requestBody.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream, application/json")
            .apply {
                if (apiKey.isNotEmpty()) header("x-goog-api-key", apiKey)
            }
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body
            if (!response.isSuccessful || body == null) {
                val errRaw = body?.string().orEmpty()
                throw IOException("Gemini HTTP ${response.code}: ${redactor.redact(errRaw, listOf(apiKey))}")
            }

            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("text/event-stream")) {
                parseSseStream(body, onTextDelta)
            } else {
                parseJsonChunk(body.string(), onTextDelta)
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
                    .apply { if (apiKey.isNotEmpty()) header("x-goog-api-key", apiKey) }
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
            if (systemText.isNotEmpty()) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", systemText) })
                    })
                })
            }
            put("contents", buildJsonArray {
                for (msg in messages) {
                    when (msg.role) {
                        AgentRole.SYSTEM -> Unit
                        AgentRole.USER -> add(buildJsonObject {
                            put("role", "user")
                            put("parts", buildJsonArray {
                                add(buildJsonObject { put("text", msg.text) })
                            })
                        })

                        AgentRole.ASSISTANT -> add(buildJsonObject {
                            put("role", "model")
                            put("parts", buildJsonArray {
                                if (msg.text.isNotEmpty()) {
                                    add(buildJsonObject { put("text", msg.text) })
                                }
                                for (tc in msg.toolCalls) {
                                    val argsObj = runCatching {
                                        json.parseToJsonElement(tc.argumentsJson).jsonObject
                                    }.getOrElse { buildJsonObject {} }
                                    add(buildJsonObject {
                                        put("functionCall", buildJsonObject {
                                            put("name", tc.name)
                                            put("args", argsObj)
                                        })
                                    })
                                }
                            })
                        })

                        AgentRole.TOOL -> add(buildJsonObject {
                            put("role", "user")
                            put("parts", buildJsonArray {
                                add(buildJsonObject {
                                    put("functionResponse", buildJsonObject {
                                        put("name", msg.toolName.orEmpty().ifEmpty { "tool_result" })
                                        put("response", buildJsonObject {
                                            put("result", msg.text)
                                        })
                                    })
                                })
                            })
                        })
                    }
                }
            })
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    add(buildJsonObject {
                        put("functionDeclarations", buildJsonArray {
                            for (tool in tools) {
                                add(buildJsonObject {
                                    put("name", tool.name)
                                    put("description", tool.description)
                                    put("parameters", tool.inputSchema)
                                })
                            }
                        })
                    })
                })
            }
            put("generationConfig", buildJsonObject {
                put("temperature", config.temperature)
                put("maxOutputTokens", config.maxTokens)
            })
        }
    }

    private suspend fun parseSseStream(
        body: okhttp3.ResponseBody,
        onTextDelta: suspend (String) -> Unit,
    ): LlmTurnResult {
        val textBuffer = StringBuilder()
        val toolCalls = mutableListOf<AgentToolCall>()
        var finishReason: String? = null

        SseParser.readEvents(body) { sse ->
            val chunk = parseJsonChunk(sse.data, onTextDelta)
            textBuffer.append(chunk.text)
            toolCalls.addAll(chunk.toolCalls)
            if (chunk.finishReason != null) {
                finishReason = chunk.finishReason
            }
        }

        return LlmTurnResult(
            text = textBuffer.toString(),
            toolCalls = toolCalls,
            finishReason = finishReason,
        )
    }

    private suspend fun parseJsonChunk(
        raw: String,
        onTextDelta: suspend (String) -> Unit,
    ): LlmTurnResult {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return LlmTurnResult(text = "")
        val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: return LlmTurnResult(text = "")
        val finishReason = candidate["finishReason"]?.jsonPrimitive?.contentOrNull
        val parts = candidate["content"]?.jsonObject?.get("parts") as? JsonArray
            ?: return LlmTurnResult(text = "", finishReason = finishReason)

        val textBuffer = StringBuilder()
        val toolCalls = mutableListOf<AgentToolCall>()
        for (partElem in parts) {
            val part = partElem as? JsonObject ?: continue
            part["text"]?.jsonPrimitive?.contentOrNull?.let { text ->
                if (text.isNotEmpty()) {
                    textBuffer.append(text)
                    onTextDelta(text)
                }
            }
            val fnCall = part["functionCall"] as? JsonObject
            if (fnCall != null) {
                val name = fnCall["name"]?.jsonPrimitive?.contentOrNull ?: continue
                val argsJson = fnCall["args"]?.toString() ?: "{}"
                toolCalls.add(
                    AgentToolCall(
                        id = "gemini_${name}_${toolCalls.size}",
                        name = name,
                        argumentsJson = argsJson,
                    ),
                )
            }
        }

        return LlmTurnResult(
            text = textBuffer.toString(),
            toolCalls = toolCalls,
            finishReason = finishReason,
        )
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
