package com.animationpro

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * Outbound relay to the Cloudflare Worker (animation-pro-relay.againstv1.workers.dev).
 *
 * The app long-polls the worker for queued HTTP requests (from Gemini / any agent),
 * answers them with the same McpEngine handler the local server uses, and posts the
 * response back. No Termux, no tunnel command: the public URL works while the app runs.
 */
class RelayClient(
    private val deviceId: String,
    private val base: String,
    private val handler: (HttpRequest) -> HttpResponse,
    private val onState: (Boolean) -> Unit = {},
) {
    @Volatile
    var connected: Boolean = false
        private set

    @Volatile
    private var running = false
    private var thread: Thread? = null

    val publicUrl: String get() = "$base/t/$deviceId/mcp"

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "mcp-relay").apply { start() }
    }

    fun stop() {
        running = false
        connected = false
        thread?.interrupt()
        thread = null
    }

    private fun loop() {
        while (running) {
            try {
                val item = poll()
                if (!connected) { connected = true; onState(true) }
                if (item == null) continue
                val req = toRequest(item)
                val res = handler(req)
                respond(item.optString("id"), res)
            } catch (_: Exception) {
                if (connected) { connected = false; onState(false) }
                try {
                    Thread.sleep(2000)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
    }

    private fun poll(): JSONObject? {
        val conn = open("$base/t/$deviceId/poll")
        conn.connectTimeout = 15000
        conn.readTimeout = 40000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write("{}".toByteArray()) }
        return try {
            val code = conn.responseCode
            if (code == 204) {
                null
            } else if (code in 200..299) {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                if (text.isBlank()) null else JSONObject(text)
            } else {
                throw RuntimeException("relay poll HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun toRequest(item: JSONObject): HttpRequest {
        val method = item.optString("method", "POST").uppercase()
        val target = item.optString("path", "/")
        val qIdx = target.indexOf('?')
        val path = if (qIdx >= 0) target.substring(0, qIdx) else target
        val query = if (qIdx >= 0) parseQueryString(target.substring(qIdx + 1)) else emptyMap()

        val headers = mutableMapOf<String, String>()
        val hj = item.optJSONObject("headers")
        if (hj != null) {
            val keys = hj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                headers[k.lowercase()] = hj.optString(k)
            }
        }

        val bodyText = item.optString("body", "")
        val body = if (bodyText.isEmpty()) ByteArray(0) else Base64.getDecoder().decode(bodyText)
        return HttpRequest(method, path, query, headers, body)
    }

    private fun respond(id: String, res: HttpResponse) {
        val out = JSONObject()
            .put("id", id)
            .put("status", res.status)
            .put("body", Base64.getEncoder().encodeToString(res.body))

        val headers = JSONObject()
        headers.put("content-type", res.contentType)
        for ((k, v) in res.headers) headers.put(k, v)
        out.put("headers", headers)

        val conn = open("$base/t/$deviceId/respond")
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        val bytes = out.toString().toByteArray(Charsets.UTF_8)
        conn.outputStream.use { it.write(bytes) }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw RuntimeException("relay respond HTTP $code")
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection)
}
