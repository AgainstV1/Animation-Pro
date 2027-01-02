package com.animationpro

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

class HttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    fun header(name: String): String? = headers[name.lowercase()]
    fun bodyText(): String = String(body, Charsets.UTF_8)
}

class HttpResponse(
    val status: Int,
    val body: ByteArray = ByteArray(0),
    val contentType: String = "application/json",
    val headers: Map<String, String> = emptyMap(),
)

/** Tiny HTTP/1.1 server on 127.0.0.1 (one thread per connection, Connection: close). */
class HttpServer(private val port: Int, private val handler: (HttpRequest) -> HttpResponse) {

    private var serverSocket: ServerSocket? = null
    @Volatile
    private var running = false

    val isRunning: Boolean get() = running

    fun start(): Int {
        if (running) return serverSocket?.localPort ?: port
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
        serverSocket = ss
        running = true
        Thread({
            while (running) {
                try {
                    val socket = ss.accept()
                    Thread({ handle(socket) }, "mcp-conn").start()
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        }, "mcp-accept").start()
        return ss.localPort
    }

    fun stop() {
        running = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 20000
            val input = BufferedInputStream(socket.getInputStream())
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }

            val len = headers["content-length"]?.toIntOrNull() ?: 0
            val body = ByteArray(maxOf(0, len))
            var read = 0
            while (read < body.size) {
                val n = input.read(body, read, body.size - read)
                if (n < 0) break
                read += n
            }

            val qIdx = target.indexOf('?')
            val path = if (qIdx >= 0) target.substring(0, qIdx) else target
            val query = if (qIdx >= 0) parseQuery(target.substring(qIdx + 1)) else emptyMap()

            val resp = try {
                handler(HttpRequest(method, path, query, headers, body))
            } catch (e: Exception) {
                HttpResponse(500, """{"error":"internal","detail":${jsonString(e.message ?: e.javaClass.simpleName)}}""".toByteArray())
            }
            writeResponse(socket.getOutputStream(), resp)
        } catch (_: Exception) {
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else String(buf.toByteArray(), Charsets.UTF_8)
            if (b == '\n'.code) break
            buf.write(b)
        }
        var s = String(buf.toByteArray(), Charsets.UTF_8)
        if (s.endsWith("\r")) s = s.dropLast(1)
        return s
    }

    private fun parseQuery(q: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        if (q.isEmpty()) return out
        for (pair in q.split("&")) {
            if (pair.isEmpty()) continue
            val i = pair.indexOf('=')
            val k = if (i >= 0) pair.substring(0, i) else pair
            val v = if (i >= 0) pair.substring(i + 1) else ""
            out[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
        }
        return out
    }

    private fun writeResponse(out: OutputStream, resp: HttpResponse) {
        val reason = when (resp.status) {
            200 -> "OK"
            201 -> "Created"
            202 -> "Accepted"
            302 -> "Found"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            415 -> "Unsupported Media Type"
            else -> "Status"
        }
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(resp.status).append(' ').append(reason).append("\r\n")
        sb.append("Content-Type: ").append(resp.contentType).append("\r\n")
        sb.append("Content-Length: ").append(resp.body.size).append("\r\n")
        for ((k, v) in resp.headers) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
        if (resp.body.isNotEmpty()) out.write(resp.body)
        out.flush()
    }
}

fun jsonString(s: String): String {
    val sb = StringBuilder("\"")
    for (c in s) {
        when (c) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (c < ' ') sb.append("\\u").append(String.format("%04x", c.code)) else sb.append(c)
        }
    }
    return sb.append('"').toString()
}
