package com.animationpro.core.enginebridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Callback interface executed when the embedded Python MCP addon sends an authenticated
 * `ui_*` action to [UiLoopbackBridge]. Implementations should marshal Compose mutations
 * onto `Dispatchers.Main.immediate`.
 */
interface UiActionHandler {
    fun setWorkspace(workspace: String): JsonObject
    fun togglePanel(panel: String, visible: Boolean, tab: String?): JsonObject
    fun setAiDrawer(visible: Boolean, promptPrefill: String?): JsonObject
    fun selectObject(objectName: String): JsonObject
    fun setFrame(frame: Int): JsonObject
    fun playbackControl(action: String): JsonObject
    fun setShadingMode(shadingMode: String): JsonObject
    fun setTheme(theme: String): JsonObject
    fun getState(): JsonObject
}

/**
 * Lightweight pure-JVM loopback HTTP/1.1 server built on `java.net.ServerSocket`
 * (compatible with Android SDK, where `com.sun.net.httpserver` is unavailable).
 *
 * Binds strictly to `127.0.0.1:0` (ephemeral port), authenticates requests using
 * constant-time Bearer token comparison, and dispatches all 9 `ui_*` actions to [handler].
 */
class UiLoopbackBridge(
    private val handler: UiActionHandler,
    val token: String = generateToken(),
    private val requestedPort: Int = 0,
) : Closeable {

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    var port: Int = 0
        private set

    val isRunning: Boolean
        get() = running.get()

    /** Start listening on `127.0.0.1:<requestedPort>` and return the actual bound port. */
    @Synchronized
    fun start(): Int {
        if (running.get()) return port
        val socket = ServerSocket(requestedPort, 16, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        port = socket.localPort
        running.set(true)

        val pool = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "ui-loopback-worker").apply { isDaemon = true }
        }
        executor = pool

        acceptThread = Thread({
            while (running.get()) {
                try {
                    val client = socket.accept()
                    pool.execute { handleClient(client) }
                } catch (_: SocketException) {
                    if (!running.get()) break
                } catch (_: IOException) {
                    if (!running.get()) break
                }
            }
        }, "ui-loopback-accept").apply {
            isDaemon = true
            start()
        }
        return port
    }

    @Synchronized
    override fun close() {
        if (!running.compareAndSet(true, false)) return
        try {
            serverSocket?.close()
        } catch (_: IOException) {
        }
        serverSocket = null
        executor?.shutdownNow()
        executor = null
        acceptThread?.interrupt()
        acceptThread = null
        port = 0
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = CLIENT_TIMEOUT_MS
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val requestLine = readLineAscii(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                writeJsonResponse(output, 400, "Bad Request", errorJson("BAD_REQUEST", "Malformed request line"))
                return
            }
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore("?")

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

            if (path != ENDPOINT_PATH) {
                writeJsonResponse(output, 404, "Not Found", errorJson("NOT_FOUND", "Unknown path: $path"))
                return
            }
            if (method != "POST") {
                writeJsonResponse(
                    output,
                    405,
                    "Method Not Allowed",
                    errorJson("METHOD_NOT_ALLOWED", "Only POST is supported on $ENDPOINT_PATH"),
                )
                return
            }

            val authHeader = headers["authorization"]
            if (!isAuthorized(authHeader)) {
                writeJsonResponse(
                    output,
                    401,
                    "Unauthorized",
                    errorJson("UNAUTHORIZED", "Invalid or missing Bearer token"),
                    extraHeaders = mapOf("WWW-Authenticate" to "Bearer"),
                )
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
                writeJsonResponse(
                    output,
                    413,
                    "Payload Too Large",
                    errorJson("PAYLOAD_TOO_LARGE", "Request body exceeds $MAX_BODY_BYTES bytes"),
                )
                return
            }
            val bodyBytes = readExactBytes(input, contentLength)
            val bodyText = String(bodyBytes, Charsets.UTF_8)

            val responseJson = dispatchBody(bodyText)
            val ok = responseJson["ok"]?.jsonPrimitive?.booleanOrNull ?: false
            val statusCode = if (ok) 200 else 400
            val reason = if (ok) "OK" else "Bad Request"
            writeJsonResponse(output, statusCode, reason, responseJson)
        }
    }

    private fun dispatchBody(bodyText: String): JsonObject {
        val root = try {
            json.parseToJsonElement(bodyText).jsonObject
        } catch (_: Exception) {
            return errorJson("INVALID_JSON", "Request body must be a valid JSON object")
        }

        val action = root["action"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (action.isEmpty()) {
            return errorJson("MISSING_ACTION", "Field 'action' is required")
        }
        val params = try {
            root["params"]?.jsonObject ?: buildJsonObject {}
        } catch (_: Exception) {
            return errorJson("INVALID_PARAMS", "Field 'params' must be a JSON object")
        }

        return try {
            val result = when (action) {
                "ui_set_workspace" -> {
                    val ws = params.requireString("workspace")
                    handler.setWorkspace(ws)
                }

                "ui_toggle_panel" -> {
                    val panel = params.requireString("panel")
                    val visible = params.requireBoolean("visible")
                    val tab = params.optionalString("tab")
                    handler.togglePanel(panel, visible, tab)
                }

                "ui_set_ai_drawer" -> {
                    val visible = params.requireBoolean("visible")
                    val prefill = params.optionalString("prompt_prefill")
                    handler.setAiDrawer(visible, prefill)
                }

                "ui_select_object" -> {
                    val objectName = params.requireString("object_name")
                    handler.selectObject(objectName)
                }

                "ui_set_frame" -> {
                    val frame = params.requireInt("frame")
                    handler.setFrame(frame)
                }

                "ui_playback_control" -> {
                    val playbackAction = params.requireString("action")
                    handler.playbackControl(playbackAction)
                }

                "ui_set_shading_mode" -> {
                    val mode = params.requireString("shading_mode")
                    handler.setShadingMode(mode)
                }

                "ui_set_theme" -> {
                    val theme = params.requireString("theme")
                    handler.setTheme(theme)
                }

                "ui_get_state" -> handler.getState()

                else -> return errorJson("UNKNOWN_ACTION", "Unsupported UI action: $action")
            }
            buildJsonObject {
                put("ok", true)
                put("result", result)
            }
        } catch (e: IllegalArgumentException) {
            errorJson("INVALID_PARAMS", e.message ?: "Invalid parameters")
        } catch (e: Exception) {
            errorJson("HANDLER_ERROR", e.message ?: "UI handler failed")
        }
    }

    private fun isAuthorized(authHeader: String?): Boolean {
        if (authHeader.isNullOrBlank()) return false
        val prefix = "Bearer "
        if (!authHeader.startsWith(prefix, ignoreCase = true)) return false
        val provided = authHeader.substring(prefix.length).trim()
        return MessageDigest.isEqual(
            provided.toByteArray(Charsets.UTF_8),
            token.toByteArray(Charsets.UTF_8),
        )
    }

    private fun JsonObject.requireString(key: String): String {
        val value = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        if (value.isNullOrEmpty()) {
            throw IllegalArgumentException("Parameter '$key' (non-empty string) is required")
        }
        return value
    }

    private fun JsonObject.optionalString(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.requireBoolean(key: String): Boolean {
        val prim = this[key] as? JsonPrimitive
        if (prim == null || prim.isString) {
            throw IllegalArgumentException("Parameter '$key' (boolean) is required")
        }
        return prim.booleanOrNull
            ?: throw IllegalArgumentException("Parameter '$key' (boolean) is required")
    }

    private fun JsonObject.requireInt(key: String): Int {
        val prim = this[key] as? JsonPrimitive
        if (prim == null || prim.isString) {
            throw IllegalArgumentException("Parameter '$key' (integer) is required")
        }
        return prim.intOrNull
            ?: throw IllegalArgumentException("Parameter '$key' (integer) is required")
    }

    private fun errorJson(code: String, message: String): JsonObject = buildJsonObject {
        put("ok", false)
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
        })
    }

    private fun writeJsonResponse(
        output: java.io.OutputStream,
        status: Int,
        reason: String,
        body: JsonObject,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val headerBuilder = StringBuilder()
            .append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            .append("Content-Type: application/json; charset=utf-8\r\n")
            .append("Content-Length: ").append(bytes.size).append("\r\n")
            .append("Connection: close\r\n")
        for ((k, v) in extraHeaders) {
            headerBuilder.append(k).append(": ").append(v).append("\r\n")
        }
        headerBuilder.append("\r\n")
        output.write(headerBuilder.toString().toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.flush()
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
            if (buf.size() > MAX_HEADER_LINE_BYTES) {
                throw IOException("Header line too long")
            }
        }
        return String(buf.toByteArray(), Charsets.US_ASCII)
    }

    private fun readExactBytes(input: BufferedInputStream, length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(result, offset, length - offset)
            if (read == -1) break
            offset += read
        }
        return if (offset == length) result else result.copyOf(offset)
    }

    companion object {
        const val ENDPOINT_PATH = "/internal/ui"
        private const val CLIENT_TIMEOUT_MS = 5_000
        private const val MAX_BODY_BYTES = 1024 * 1024
        private const val MAX_HEADER_LINE_BYTES = 8 * 1024

        fun generateToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}
