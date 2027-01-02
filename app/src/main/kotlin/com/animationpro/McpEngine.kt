package com.animationpro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64

/** Routes HTTP requests: the MCP JSON-RPC endpoint plus the OAuth 2.1 endpoints. */
class McpEngine(private val ctx: Context) {

    val scene = Scene()
    private val oauth: OAuthProvider
    private val token: String
    val port: Int
    private var server: HttpServer? = null
    var actualPort: Int = 0
        private set

    val outDir: File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "output")

    init {
        Output.appContext = ctx.applicationContext
        token = Prefs.token(ctx)
        port = Prefs.port(ctx)
        oauth = OAuthProvider(File(ctx.filesDir, "oauth_state.json"))
    }

    fun start(): Int {
        val s = HttpServer(port) { req -> handleRequest(req) }
        actualPort = s.start()
        server = s
        return actualPort
    }

    fun stop() {
        server?.stop()
        server = null
    }

    // ------------------------------------------------------------------ routing

    private val requestLog = java.util.concurrent.ConcurrentLinkedDeque<String>()

    fun handleRequest(req: HttpRequest): HttpResponse {
        val res = dispatch(req)
        try {
            requestLog.addFirst("${System.currentTimeMillis() / 1000} ${req.method} ${req.path} -> ${res.status}")
            while (requestLog.size > 200) requestLog.pollLast()
        } catch (_: Exception) {
        }
        return res
    }

    private fun dispatch(req: HttpRequest): HttpResponse {
        val path = req.path
        val base = baseUrl(req)

        if (req.method == "GET") {
            when {
                path == "/debug/requests" -> return json(200, JSONObject().put("requests", JSONArray(requestLog.toList())))
                path == "/health" -> return json(200, JSONObject()
                    .put("status", "ok")
                    .put("app", "animation-pro-mcp")
                    .put("version", VERSION)
                    .put("objects", scene.objects().length()))
                path == "/.well-known/oauth-protected-resource" ||
                    path == "/.well-known/oauth-protected-resource/mcp" ->
                    return json(200, oauth.protectedResourceMetadata(base))
                path == "/.well-known/oauth-authorization-server" ||
                    path == "/.well-known/oauth-authorization-server/mcp" ||
                    path == "/.well-known/openid-configuration" ->
                    return json(200, oauth.authorizationServerMetadata(base))
                path == "/authorize" -> {
                    val (status, page) = oauth.consentPage(req.query, base)
                    return HttpResponse(status, page.toByteArray(Charsets.UTF_8), "text/html; charset=utf-8")
                }
            }
            return json(404, JSONObject().put("error", "Not found: $path"))
        }

        if (req.method != "POST") return json(405, JSONObject().put("error", "Method not allowed"))

        return when (path) {
            "/mcp" -> handleMcp(req, base)
            "/register" -> {
                val payload = try {
                    JSONObject(req.bodyText())
                } catch (_: Exception) {
                    null
                }
                val (status, body) = oauth.registerClient(payload)
                json(status, body)
            }
            "/token" -> {
                val params = parseForm(req)
                val auth = parseBasicAuth(req.header("authorization"))
                val (status, body) = oauth.token(params, auth)
                HttpResponse(status, body.toString().toByteArray(Charsets.UTF_8), "application/json",
                    mapOf("Cache-Control" to "no-store"))
            }
            "/authorize" -> {
                val params = parseForm(req)
                val given = params["mcp_token"]?.trim().orEmpty()
                val ok = given.isNotEmpty() && constantTimeEquals(given, token)
                val res = oauth.approve(params, ok, base)
                val headers = res.headers.filterKeys { !it.equals("Content-Type", ignoreCase = true) }
                HttpResponse(res.status, res.body.toByteArray(Charsets.UTF_8), "text/html; charset=utf-8", headers)
            }
            else -> json(404, JSONObject().put("error", "Not found: $path"))
        }
    }

    // ------------------------------------------------------------------- MCP

    private fun authorized(req: HttpRequest): Boolean {
        val h = req.header("authorization") ?: return false
        val parts = h.trim().split(" ", limit = 2)
        if (parts.size != 2 || !parts[0].equals("Bearer", ignoreCase = true)) return false
        val tok = parts[1].trim()
        if (tok.isEmpty()) return false
        return constantTimeEquals(tok, token) || oauth.validateBearer(tok)
    }

    private fun handleMcp(req: HttpRequest, base: String): HttpResponse {
        if (!authorized(req)) {
            return json(
                401,
                JSONObject().put("error", "Unauthorized: valid Bearer token required"),
                mapOf("WWW-Authenticate" to "Bearer resource_metadata=\"$base/.well-known/oauth-protected-resource\", scope=\"mcp\""),
            )
        }

        val payload = try {
            JSONObject(req.bodyText())
        } catch (e: Exception) {
            return json(400, rpcError(null, -32700, "Parse error"))
        }

        val method = payload.optString("method", "")
        if (method.isEmpty()) return json(400, rpcError(payload.opt("id"), -32600, "Missing method"))
        val id = if (payload.has("id")) payload.opt("id") else null
        val params = payload.optJSONObject("params") ?: JSONObject()

        if (method.startsWith("notifications/")) {
            return HttpResponse(202, ByteArray(0), "application/json")
        }

        return when (method) {
            "initialize" -> {
                val requested = params.optString("protocolVersion", "")
                val negotiated = if (requested in SUPPORTED_VERSIONS) requested else DEFAULT_VERSION
                json(200, JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", id)
                    .put("result", JSONObject()
                        .put("protocolVersion", negotiated)
                        .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                        .put("serverInfo", JSONObject().put("name", "animation-pro-mcp").put("version", VERSION))
                        .put("instructions", INSTRUCTIONS)))
            }

            "ping" -> json(200, JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", JSONObject()))

            "tools/list" -> json(200, JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put("result", JSONObject().put("tools", Tools.definitions())))

            "tools/call" -> {
                val name = params.optString("name", "")
                if (name.isEmpty()) return json(200, rpcError(id, -32602, "tools/call requires 'name'"))
                val args = params.optJSONObject("arguments") ?: JSONObject()
                val result = Tools.call(scene, name, args, outDir)
                json(200, JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result))
            }

            else -> json(200, rpcError(id, -32601, "Method not found: $method"))
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun rpcError(id: Any?, code: Int, message: String): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL)
        .put("error", JSONObject().put("code", code).put("message", message))

    private fun json(status: Int, body: JSONObject, headers: Map<String, String> = emptyMap()): HttpResponse =
        HttpResponse(status, body.toString().toByteArray(Charsets.UTF_8), "application/json", headers)

    private fun baseUrl(req: HttpRequest): String {
        val host = req.header("host") ?: "127.0.0.1:$port"
        val protoHeader = (req.header("x-forwarded-proto") ?: "").split(",")[0].trim().lowercase()
        val proto = if (protoHeader == "http" || protoHeader == "https") protoHeader
        else if (host.startsWith("127.0.0.1") || host.startsWith("localhost")) "http" else "https"
        val prefix = req.header("x-forwarded-prefix") ?: ""
        return "$proto://$host$prefix"
    }

    private fun parseForm(req: HttpRequest): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val text = req.bodyText()
        if (text.isEmpty()) return out
        for (pair in text.split("&")) {
            if (pair.isEmpty()) continue
            val i = pair.indexOf('=')
            val k = if (i >= 0) pair.substring(0, i) else pair
            val v = if (i >= 0) pair.substring(i + 1) else ""
            out[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
        }
        return out
    }

    private fun parseBasicAuth(header: String?): Pair<String, String>? {
        if (header == null) return null
        if (!header.startsWith("Basic ", ignoreCase = true)) return null
        return try {
            val decoded = String(Base64.getDecoder().decode(header.substring(6).trim()), Charsets.UTF_8)
            val idx = decoded.indexOf(':')
            if (idx < 0) decoded to "" else decoded.substring(0, idx) to decoded.substring(idx + 1)
        } catch (_: Exception) {
            null
        }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    companion object {
        const val VERSION = "0.2.0"
        const val DEFAULT_VERSION = "2025-11-25"
        val SUPPORTED_VERSIONS = setOf("2025-11-25", "2025-06-18", "2025-03-26", "2026-07-28")
        const val INSTRUCTIONS =
            "Animation Pro headless 3D scene server. Build a scene with scene_new / scene_create_primitive / " +
                "object_transform / material_set / light_create / camera_set / keyframe_insert. " +
                "Check the look with render_preview (returns an image you can see). " +
                "Final output: render_still (PNG), render_animation_mp4 (blocking) or render_start + render_status " +
                "(background job, use this for longer renders). Renders are also copied to the tablet gallery " +
                "(Movies/AnimationPro, Pictures/AnimationPro). Units are metres and degrees. " +
                "scene_inspect returns the whole scene document; scene_load replaces it in one call."
    }
}
