package com.animationpro.core.enginebridge

import com.animationpro.core.model.McpContentBlock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

class McpClientTest {

    private data class RecordedRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private data class QueuedResponse(
        val status: Int,
        val contentType: String,
        val body: String,
    )

    private lateinit var serverSocket: ServerSocket
    private lateinit var acceptThread: Thread
    private val running = AtomicBoolean(false)
    private lateinit var client: McpClient
    private val json = Json { ignoreUnknownKeys = true }
    private val responses = ConcurrentLinkedQueue<QueuedResponse>()
    private val requests = ConcurrentLinkedQueue<RecordedRequest>()

    @Before
    fun setUp() {
        responses.clear()
        requests.clear()
        serverSocket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        running.set(true)
        acceptThread = Thread({
            while (running.get()) {
                try {
                    val sock = serverSocket.accept()
                    sock.use {
                        val input = BufferedInputStream(it.getInputStream())
                        val requestLine = readLineAscii(input) ?: return@use
                        val parts = requestLine.split(" ")
                        val method = parts.getOrNull(0).orEmpty()
                        val path = parts.getOrNull(1).orEmpty().substringBefore("?")
                        val headers = LinkedHashMap<String, String>()
                        while (true) {
                            val line = readLineAscii(input) ?: break
                            if (line.isEmpty()) break
                            val colon = line.indexOf(':')
                            if (colon > 0) {
                                headers[line.substring(0, colon).trim().lowercase()] =
                                    line.substring(colon + 1).trim()
                            }
                        }
                        val len = headers["content-length"]?.toIntOrNull() ?: 0
                        val bodyBytes = ByteArray(len)
                        var offset = 0
                        while (offset < len) {
                            val read = input.read(bodyBytes, offset, len - offset)
                            if (read == -1) break
                            offset += read
                        }
                        requests.add(
                            RecordedRequest(
                                method = method,
                                path = path,
                                headers = headers,
                                body = String(bodyBytes, 0, offset, Charsets.UTF_8),
                            ),
                        )
                        val next = responses.poll()
                            ?: QueuedResponse(500, "application/json", """{"error":"no response queued"}""")
                        val respBytes = next.body.toByteArray(Charsets.UTF_8)
                        val headerText = "HTTP/1.1 ${next.status} OK\r\n" +
                            "Content-Type: ${next.contentType}\r\n" +
                            "Content-Length: ${respBytes.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        val out = it.getOutputStream()
                        out.write(headerText.toByteArray(Charsets.US_ASCII))
                        out.write(respBytes)
                        out.flush()
                    }
                } catch (_: SocketException) {
                    if (!running.get()) break
                }
            }
        }, "mcp-test-server").apply {
            isDaemon = true
            start()
        }
        client = McpClient(
            baseUrl = "http://127.0.0.1:${serverSocket.localPort}",
            bearerTokenProvider = { "test-bearer-token-123" },
        )
    }

    @After
    fun tearDown() {
        running.set(false)
        serverSocket.close()
        acceptThread.interrupt()
    }

    private fun readLineAscii(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        var sawAny = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (sawAny) String(buf.toByteArray(), Charsets.US_ASCII) else null
            sawAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return String(buf.toByteArray(), Charsets.US_ASCII)
    }

    @Test
    fun sendsMcp2026HeadersAndParsesToolsList() = runTest {
        responses.add(
            QueuedResponse(
                status = 200,
                contentType = "application/json",
                body = """
                    {
                      "jsonrpc": "2.0",
                      "id": 1,
                      "result": {
                        "tools": [
                          {
                            "name": "scene_create_primitive",
                            "description": "Add primitive mesh",
                            "category": "scene",
                            "inputSchema": {"type": "object", "properties": {"type": {"type": "string"}}}
                          }
                        ]
                      }
                    }
                """.trimIndent(),
            ),
        )

        val tools = client.listTools(query = "primitive", limit = 25)
        assertEquals(1, tools.size)
        assertEquals("scene_create_primitive", tools[0].name)

        val recorded = requests.poll()!!
        assertEquals("/mcp", recorded.path)
        assertEquals("POST", recorded.method)
        assertEquals("Bearer test-bearer-token-123", recorded.headers["authorization"])
        assertEquals("2026-07-28", recorded.headers["mcp-protocol-version"])
        assertEquals("tools/list", recorded.headers["mcp-method"])

        val body = json.parseToJsonElement(recorded.body).jsonObject
        assertEquals("2.0", body["jsonrpc"]!!.jsonPrimitive.content)
        assertEquals("tools/list", body["method"]!!.jsonPrimitive.content)
    }

    @Test
    fun callToolParsesImageContentAndSetsMcpNameHeader() = runTest {
        responses.add(
            QueuedResponse(
                status = 200,
                contentType = "application/json",
                body = """
                    {
                      "jsonrpc": "2.0",
                      "id": 1,
                      "result": {
                        "isError": false,
                        "content": [
                          {"type": "text", "text": "Captured viewport"},
                          {"type": "image", "mimeType": "image/png", "data": "AAAA"}
                        ]
                      }
                    }
                """.trimIndent(),
            ),
        )

        val res = client.callTool("viewport_screenshot", buildJsonObject { put("max_width", 640) })
        assertFalse(res.isError)
        assertEquals(2, res.content.size)
        assertEquals("AAAA", (res.content[1] as McpContentBlock.Image).data)

        val recorded = requests.poll()!!
        assertEquals("tools/call", recorded.headers["mcp-method"])
        assertEquals("viewport_screenshot", recorded.headers["mcp-name"])
    }

    @Test
    fun parsesSseResponseAndMapsJsonRpcErrors() = runTest {
        responses.add(
            QueuedResponse(
                status = 200,
                contentType = "text/event-stream",
                body = "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{\"progress\":0.5}}\n\n" +
                    "data: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"ok\":true}}\n\n",
            ),
        )
        val pingRes = client.ping()
        assertEquals("true", pingRes["ok"]!!.jsonPrimitive.content)

        responses.add(
            QueuedResponse(
                status = 200,
                contentType = "application/json",
                body = """{"jsonrpc":"2.0","id":2,"error":{"code":-32002,"message":"python_exec disabled"}}""",
            ),
        )
        val thrown = runCatching {
            client.callTool("python_exec", buildJsonObject { put("code", "1+1") })
        }.exceptionOrNull()
        assertTrue(thrown is McpClientException)
        assertEquals(-32002, (thrown as McpClientException).code)
        assertTrue(thrown.message.contains("python_exec disabled"))
    }
}
