package com.animationpro.core.ai

import com.animationpro.core.model.McpToolDefinition
import com.animationpro.core.model.ProviderId
import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue

class LlmProviderAdaptersTest {

    private data class RecordedRequest(
        val method: String,
        val pathWithQuery: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private data class QueuedResponse(
        val status: Int,
        val contentType: String,
        val body: String,
    )

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val json = Json { ignoreUnknownKeys = true }
    private val responses = ConcurrentLinkedQueue<QueuedResponse>()
    private val requests = ConcurrentLinkedQueue<RecordedRequest>()
    private val sampleTool = McpToolDefinition(
        name = "scene_create_primitive",
        description = "Create a mesh primitive",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("type", buildJsonObject { put("type", "string") })
            })
        },
    )

    @Before
    fun setUp() {
        responses.clear()
        requests.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val reqBody = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val hdrs = buildMap {
                for ((k, v) in exchange.requestHeaders) {
                    if (v.isNotEmpty()) put(k.lowercase(), v.first())
                }
            }
            val uri = exchange.requestURI
            val fullPath = if (uri.rawQuery.isNullOrEmpty()) uri.rawPath else "${uri.rawPath}?${uri.rawQuery}"
            requests.add(RecordedRequest(exchange.requestMethod, fullPath, hdrs, reqBody))

            val next = responses.poll() ?: QueuedResponse(500, "application/json", "{}")
            val bytes = next.body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", next.contentType)
            exchange.sendResponseHeaders(next.status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun openAiAdapterStreamsTextAndToolCall() = runTest {
        responses.add(
            QueuedResponse(
                status = 200,
                contentType = "text/event-stream",
                body = "data: {\"choices\":[{\"delta\":{\"content\":\"Creating \"}}]}\n\n" +
                    "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"function\":{\"name\":\"scene_create_primitive\",\"arguments\":\"{\\\"type\\\":\\\"\"}}]}}]}\n\n" +
                    "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"cube\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n" +
                    "data: [DONE]\n\n",
            ),
        )

        val deltas = mutableListOf<String>()
        val adapter = OpenAiAdapter()
        val result = adapter.streamTurn(
            config = LlmProviderConfig(
                providerId = ProviderId.OPENAI,
                apiKey = "sk-test-openai-key-123456",
                baseUrl = "$baseUrl/v1",
                model = "gpt-4.1",
            ),
            messages = listOf(AgentMessage(AgentRole.USER, "Add a cube")),
            tools = listOf(sampleTool),
            onTextDelta = { deltas += it },
        )

        assertThat(deltas).containsExactly("Creating ")
        assertThat(result.toolCalls).hasSize(1)
        assertThat(result.toolCalls[0].name).isEqualTo("scene_create_primitive")
        assertThat(result.toolCalls[0].argumentsJson).isEqualTo("""{"type":"cube"}""")

        val req = requests.poll()!!
        assertThat(req.pathWithQuery).isEqualTo("/v1/chat/completions")
        assertThat(req.headers["authorization"]).isEqualTo("Bearer sk-test-openai-key-123456")
        val body = json.parseToJsonElement(req.body).jsonObject
        assertThat(body["tools"]!!.jsonArray).hasSize(1)
    }

    @Test
    fun anthropicAdapterSendsVersionHeaderAndParsesToolUseSse() = runTest {
        responses.add(
            QueuedResponse(
                status = 200,
                contentType = "text/event-stream",
                body = "event: content_block_delta\n" +
                    "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Okay.\"}}\n\n" +
                    "event: content_block_start\n" +
                    "data: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"scene_create_primitive\",\"input\":{}}}\n\n" +
                    "event: content_block_delta\n" +
                    "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"type\\\":\\\"uv_sphere\\\"}\"}}\n\n" +
                    "event: message_delta\n" +
                    "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"}}\n\n",
            ),
        )

        val adapter = AnthropicAdapter()
        val result = adapter.streamTurn(
            config = LlmProviderConfig(
                providerId = ProviderId.ANTHROPIC,
                apiKey = "anthropic-secret-key",
                baseUrl = "$baseUrl/v1",
                model = "claude-sonnet-4-20250514",
            ),
            messages = listOf(
                AgentMessage(AgentRole.SYSTEM, "Blender 5.3.1"),
                AgentMessage(AgentRole.USER, "Add sphere"),
            ),
            tools = listOf(sampleTool),
            onTextDelta = {},
        )

        assertThat(result.text).isEqualTo("Okay.")
        assertThat(result.finishReason).isEqualTo("tool_use")
        assertThat(result.toolCalls).hasSize(1)
        assertThat(result.toolCalls[0].argumentsJson).isEqualTo("""{"type":"uv_sphere"}""")

        val req = requests.poll()!!
        assertThat(req.pathWithQuery).isEqualTo("/v1/messages")
        assertThat(req.headers["anthropic-version"]).isEqualTo("2023-06-01")
        assertThat(req.headers["x-api-key"]).isEqualTo("anthropic-secret-key")
        val body = json.parseToJsonElement(req.body).jsonObject
        assertThat(body["system"]!!.jsonPrimitive.content).isEqualTo("Blender 5.3.1")
        assertThat(body["tools"]!!.jsonArray[0].jsonObject["input_schema"]).isNotNull()
    }

    @Test
    fun geminiAdapterUsesHeaderAuthAndParsesFunctionCall() = runTest {
        responses.add(
            QueuedResponse(
                status = 200,
                contentType = "text/event-stream",
                body = "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Sure\"},{\"functionCall\":{\"name\":\"scene_create_primitive\",\"args\":{\"type\":\"cone\"}}}]},\"finishReason\":\"STOP\"}]}\n\n",
            ),
        )

        val adapter = GeminiAdapter()
        val result = adapter.streamTurn(
            config = LlmProviderConfig(
                providerId = ProviderId.GEMINI,
                apiKey = "AIzaSyTestKey1234567890123456789",
                baseUrl = "$baseUrl/v1beta",
                model = "gemini-2.5-pro",
            ),
            messages = listOf(AgentMessage(AgentRole.USER, "Add cone")),
            tools = listOf(sampleTool),
            onTextDelta = {},
        )

        assertThat(result.text).isEqualTo("Sure")
        assertThat(result.toolCalls).hasSize(1)
        assertThat(result.toolCalls[0].name).isEqualTo("scene_create_primitive")
        assertThat(result.toolCalls[0].argumentsJson).contains("cone")

        val req = requests.poll()!!
        assertThat(req.pathWithQuery).isEqualTo("/v1beta/models/gemini-2.5-pro:streamGenerateContent?alt=sse")
        assertThat(req.headers["x-goog-api-key"]).isEqualTo("AIzaSyTestKey1234567890123456789")
        assertThat(req.pathWithQuery).doesNotContain("AIza")
    }

    @Test
    fun openAiCompatibleAdapterOmitsAuthWhenKeyBlankAndRedactsErrors() = runTest {
        responses.add(
            QueuedResponse(
                status = 200,
                contentType = "application/json",
                body = """{"choices":[{"message":{"content":"Local Ollama ready"},"finish_reason":"stop"}]}""",
            ),
        )

        val adapter = OpenAiCompatibleAdapter()
        val result = adapter.streamTurn(
            config = LlmProviderConfig(
                providerId = ProviderId.OPENAI_COMPATIBLE,
                apiKey = "",
                baseUrl = "$baseUrl/v1",
                model = "qwen2.5-coder:14b",
            ),
            messages = listOf(AgentMessage(AgentRole.USER, "Hello")),
            tools = emptyList(),
            onTextDelta = {},
        )
        assertThat(result.text).isEqualTo("Local Ollama ready")
        assertThat(requests.poll()!!.headers["authorization"]).isNull()

        // Verify HTTP error redacts leaked API key.
        responses.add(
            QueuedResponse(
                status = 401,
                contentType = "text/plain",
                body = "Invalid key Bearer sk-leaked-secret-999999",
            ),
        )
        val err = runCatching {
            adapter.streamTurn(
                config = LlmProviderConfig(
                    providerId = ProviderId.OPENAI_COMPATIBLE,
                    apiKey = "sk-leaked-secret-999999",
                    baseUrl = "$baseUrl/v1",
                    model = "model",
                ),
                messages = listOf(AgentMessage(AgentRole.USER, "Hi")),
                tools = emptyList(),
                onTextDelta = {},
            )
        }.exceptionOrNull()
        assertThat(err?.message).doesNotContain("sk-leaked-secret-999999")
        assertThat(err?.message).contains("[REDACTED]")
    }
}
