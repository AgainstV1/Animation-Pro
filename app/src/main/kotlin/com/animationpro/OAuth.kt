package com.animationpro

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

data class OAuthHttp(val status: Int, val headers: Map<String, String>, val body: String)

/**
 * OAuth 2.1 authorization server for the MCP endpoint, so Gemini's "Add a custom app"
 * (Connected Apps) can connect: protected-resource metadata, authorization-server
 * metadata, dynamic client registration, authorization code + PKCE S256, refresh tokens.
 */
class OAuthProvider(private val storeFile: File?) {

    private val clients = ConcurrentHashMap<String, JSONObject>()
    private val codes = ConcurrentHashMap<String, JSONObject>()
    private val accessTokens = ConcurrentHashMap<String, JSONObject>()
    private val refreshTokens = ConcurrentHashMap<String, JSONObject>()
    private val rnd = SecureRandom()

    init {
        load()
    }

    companion object {
        const val ACCESS_TTL_SEC = 60L * 60 * 24 * 30
        const val REFRESH_TTL_SEC = 60L * 60 * 24 * 365
        const val CODE_TTL_SEC = 300L

        private val GOOGLE_REDIRECT_PREFIXES = listOf(
            "https://oauth-redirect.googleusercontent.com/r/",
            "https://oauth-redirect-sandbox.googleusercontent.com/r/",
            "https://oauth-redirect-test.googleusercontent.com/r/",
            "https://oauth-redirect.googleusercontent.com/a/",
            "https://oauth-redirect-sandbox.googleusercontent.com/a/",
            "https://oauth-redirect-test.googleusercontent.com/a/",
        )

        fun isAllowedRedirect(uri: String): Boolean {
            if (uri.isEmpty()) return false
            if (GOOGLE_REDIRECT_PREFIXES.any { uri.startsWith(it) }) return true
            val m = Regex("^http://(127\\.0\\.0\\.1|localhost|\\[::1])(:\\d+)?(/.*)?$").matches(uri)
            return m
        }

        private fun b64url(raw: ByteArray): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(raw)

        private fun sha256(s: String): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.US_ASCII))

        private fun randomToken(prefix: String, bytes: Int = 32): String {
            val b = ByteArray(bytes)
            SecureRandom().nextBytes(b)
            return prefix + b64url(b)
        }

        private fun now(): Long = System.currentTimeMillis() / 1000
    }

    // ------------------------------------------------------------- persistence
    @Synchronized
    private fun load() {
        val f = storeFile ?: return
        if (!f.isFile) return
        try {
            val root = JSONObject(f.readText())
            val c = root.optJSONObject("clients")
            if (c != null) for (k in c.keys()) clients[k] = c.getJSONObject(k)
            val a = root.optJSONObject("access_tokens")
            if (a != null) for (k in a.keys()) accessTokens[k] = a.getJSONObject(k)
            val r = root.optJSONObject("refresh_tokens")
            if (r != null) for (k in r.keys()) refreshTokens[k] = r.getJSONObject(k)
        } catch (_: Exception) {
        }
    }

    @Synchronized
    private fun save() {
        val f = storeFile ?: return
        try {
            val root = JSONObject()
            val c = JSONObject()
            for ((k, v) in clients) c.put(k, v)
            val a = JSONObject()
            for ((k, v) in accessTokens) a.put(k, v)
            val r = JSONObject()
            for ((k, v) in refreshTokens) r.put(k, v)
            root.put("clients", c)
            root.put("access_tokens", a)
            root.put("refresh_tokens", r)
            f.parentFile?.mkdirs()
            f.writeText(root.toString())
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------- discovery
    fun protectedResourceMetadata(baseUrl: String): JSONObject = JSONObject()
        .put("resource", "$baseUrl/mcp")
        .put("authorization_servers", org.json.JSONArray().put(baseUrl))
        .put("bearer_methods_supported", org.json.JSONArray().put("header"))
        .put("scopes_supported", org.json.JSONArray().put("mcp"))

    fun authorizationServerMetadata(baseUrl: String): JSONObject = JSONObject()
        .put("issuer", baseUrl)
        .put("authorization_endpoint", "$baseUrl/authorize")
        .put("token_endpoint", "$baseUrl/token")
        .put("registration_endpoint", "$baseUrl/register")
        .put("response_types_supported", org.json.JSONArray().put("code"))
        .put("grant_types_supported", org.json.JSONArray().put("authorization_code").put("refresh_token"))
        .put("code_challenge_methods_supported", org.json.JSONArray().put("S256"))
        .put("token_endpoint_auth_methods_supported", org.json.JSONArray().put("none").put("client_secret_post").put("client_secret_basic"))
        .put("scopes_supported", org.json.JSONArray().put("mcp"))
        .put("authorization_response_iss_parameter_supported", true)

    // ---------------------------------------------------- dynamic registration
    fun registerClient(payload: JSONObject?): Pair<Int, JSONObject> {
        if (payload == null) return 400 to JSONObject().put("error", "invalid_client_metadata")
        val uris = payload.optJSONArray("redirect_uris")
        if (uris == null || uris.length() == 0) {
            return 400 to JSONObject().put("error", "invalid_redirect_uri").put("error_description", "redirect_uris is required")
        }
        for (i in 0 until uris.length()) {
            val u = uris.optString(i)
            if (!isAllowedRedirect(u)) {
                return 400 to JSONObject()
                    .put("error", "invalid_redirect_uri")
                    .put("error_description", "redirect_uri not allowed: $u")
            }
        }
        val clientId = "ap-" + randomToken("", 18)
        val clientSecret = randomToken("", 32)
        val rec = JSONObject()
            .put("client_id", clientId)
            .put("client_secret", clientSecret)
            .put("client_name", payload.optString("client_name", "MCP client").take(200))
            .put("redirect_uris", uris)
            .put("grant_types", org.json.JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", org.json.JSONArray().put("code"))
            .put("token_endpoint_auth_method", "client_secret_post")
            .put("client_id_issued_at", now())
        clients[clientId] = rec
        save()
        return 201 to JSONObject()
            .put("client_id", clientId)
            .put("client_secret", clientSecret)
            .put("client_name", rec.getString("client_name"))
            .put("redirect_uris", uris)
            .put("grant_types", rec.getJSONArray("grant_types"))
            .put("response_types", rec.getJSONArray("response_types"))
            .put("token_endpoint_auth_method", "client_secret_post")
            .put("client_id_issued_at", now())
    }

    // -------------------------------------------------------------- authorize
    private class AuthorizeRequest(
        val clientId: String,
        val clientName: String,
        val redirectUri: String,
        val codeChallenge: String,
        val state: String,
        val scope: String,
    )

    private fun validateAuthorize(params: Map<String, String>): Pair<AuthorizeRequest?, String> {
        val clientId = params["client_id"] ?: ""
        val redirectUri = params["redirect_uri"] ?: ""
        val client = clients[clientId] ?: return null to "Unknown client_id."
        val uris = client.optJSONArray("redirect_uris")
        var found = false
        if (uris != null) for (i in 0 until uris.length()) if (uris.optString(i) == redirectUri) found = true
        if (!found) return null to "redirect_uri is not registered for this client."
        if (params["response_type"] != "code") return null to "response_type must be 'code'."
        if (params["code_challenge_method"] != "S256") return null to "PKCE with code_challenge_method=S256 is required."
        val challenge = params["code_challenge"] ?: ""
        if (challenge.isEmpty()) return null to "code_challenge is required."
        return AuthorizeRequest(
            clientId = clientId,
            clientName = client.optString("client_name", "MCP client"),
            redirectUri = redirectUri,
            codeChallenge = challenge,
            state = params["state"] ?: "",
            scope = params["scope"].takeUnless { it.isNullOrEmpty() } ?: "mcp",
        ) to ""
    }

    fun consentPage(params: Map<String, String>, baseUrl: String): Pair<Int, String> {
        val (req, error) = validateAuthorize(params)
        if (req == null) return 400 to errorPage("Cannot authorize", error)
        val hidden = StringBuilder()
        for (k in listOf("response_type", "client_id", "redirect_uri", "code_challenge", "code_challenge_method", "state", "scope", "resource")) {
            val v = params[k] ?: ""
            hidden.append("<input type=\"hidden\" name=\"").append(htmlEscape(k)).append("\" value=\"").append(htmlEscape(v)).append("\">")
        }
        val name = htmlEscape(req.clientName)
        val target = htmlEscape(req.redirectUri)
        val page = """<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Connect $name to Animation Pro</title>
<style>
body{font-family:system-ui,sans-serif;background:#121216;color:#e4e4e7;margin:0;padding:24px}
.card{max-width:520px;margin:0 auto;background:#1c1c22;border:1px solid #32323d;border-radius:14px;padding:22px}
h1{font-size:20px;margin:0 0 12px} p{color:#a1a1aa;line-height:1.5}
input[type=password]{width:100%;box-sizing:border-box;padding:12px;border-radius:8px;border:1px solid #3f3f46;background:#121216;color:#fff;font-size:15px}
button{padding:12px 18px;border-radius:8px;border:0;font-size:15px;font-weight:600;cursor:pointer;margin-right:10px;margin-top:14px}
.allow{background:#2563eb;color:#fff} .deny{background:#27272a;color:#e4e4e7}
code{color:#93c5fd}
</style></head><body><div class="card">
<h1>$name wants to control Animation Pro</h1>
<p>This grants <b>$name</b> access to your Animation Pro MCP server (<code>${htmlEscape(baseUrl)}/mcp</code>)
so it can build, animate and render 3D scenes.</p>
<p>To approve, paste the <b>Bearer token</b> from the app.</p>
<form method="post" action="${htmlEscape(baseUrl)}/authorize">
$hidden
<input type="password" name="mcp_token" placeholder="Bearer token from the app" autocomplete="off" required>
<div><button class="allow" type="submit" name="decision" value="allow">Allow</button>
<button class="deny" type="submit" name="decision" value="deny">Deny</button></div>
</form>
<p style="font-size:12px;margin-top:16px">Redirects to <code>$target</code></p>
</div></body></html>"""
        return 200 to page
    }

    fun approve(params: Map<String, String>, tokenOk: Boolean, baseUrl: String): OAuthHttp {
        val (req, error) = validateAuthorize(params)
        if (req == null) {
            return OAuthHttp(400, mapOf("Content-Type" to "text/html; charset=utf-8"), errorPage("Cannot authorize", error))
        }
        if (params["decision"] != "allow") {
            return redirect(req.redirectUri, mapOf("error" to "access_denied", "state" to req.state, "iss" to baseUrl))
        }
        if (!tokenOk) {
            return OAuthHttp(401, mapOf("Content-Type" to "text/html; charset=utf-8"), errorPage("Wrong token", "That is not the Bearer token shown in the Animation Pro app."))
        }
        val code = randomToken("", 32)
        codes[code] = JSONObject()
            .put("client_id", req.clientId)
            .put("redirect_uri", req.redirectUri)
            .put("code_challenge", req.codeChallenge)
            .put("scope", req.scope)
            .put("expires_at", now() + CODE_TTL_SEC)
        return redirect(req.redirectUri, mapOf("code" to code, "state" to req.state, "iss" to baseUrl))
    }

    private fun redirect(uri: String, params: Map<String, String>): OAuthHttp {
        val q = params.entries.filter { it.value.isNotEmpty() }
            .joinToString("&") { urlEncode(it.key) + "=" + urlEncode(it.value) }
        val location = if (q.isEmpty()) uri else "$uri?$q"
        return OAuthHttp(302, mapOf("Location" to location), "")
    }

    // ------------------------------------------------------------------ token
    fun token(params: Map<String, String>, clientAuth: Pair<String, String>?): Pair<Int, JSONObject> {
        val grant = params["grant_type"] ?: ""
        var clientId = params["client_id"] ?: ""
        var clientSecret = params["client_secret"] ?: ""
        if (clientAuth != null) {
            if (clientAuth.first.isNotEmpty()) clientId = clientAuth.first
            if (clientAuth.second.isNotEmpty()) clientSecret = clientAuth.second
        }
        val client = clients[clientId] ?: return 401 to JSONObject().put("error", "invalid_client").put("error_description", "Unknown client_id")
        if (client.optString("client_secret") != clientSecret) {
            return 401 to JSONObject().put("error", "invalid_client").put("error_description", "Invalid client_secret")
        }
        return when (grant) {
            "authorization_code" -> grantCode(clientId, params)
            "refresh_token" -> grantRefresh(clientId, params)
            else -> 400 to JSONObject().put("error", "unsupported_grant_type").put("error_description", "Unsupported grant_type: $grant")
        }
    }

    private fun grantCode(clientId: String, params: Map<String, String>): Pair<Int, JSONObject> {
        val code = params["code"] ?: ""
        val rec = codes.remove(code) ?: return 400 to JSONObject().put("error", "invalid_grant").put("error_description", "Unknown or used authorization code")
        if (rec.optLong("expires_at", 0) < now()) return 400 to JSONObject().put("error", "invalid_grant").put("error_description", "Authorization code expired")
        if (rec.optString("client_id") != clientId) return 400 to JSONObject().put("error", "invalid_grant").put("error_description", "Code was issued to another client")
        if ((params["redirect_uri"] ?: "") != rec.optString("redirect_uri")) return 400 to JSONObject().put("error", "invalid_grant").put("error_description", "redirect_uri mismatch")
        val verifier = params["code_verifier"] ?: ""
        if (verifier.isEmpty()) return 400 to JSONObject().put("error", "invalid_request").put("error_description", "code_verifier is required")
        val computed = b64url(sha256(verifier))
        if (computed != rec.optString("code_challenge")) return 400 to JSONObject().put("error", "invalid_grant").put("error_description", "PKCE verification failed")
        return issueTokens(clientId, rec.optString("scope", "mcp"))
    }

    private fun grantRefresh(clientId: String, params: Map<String, String>): Pair<Int, JSONObject> {
        val token = params["refresh_token"] ?: ""
        val rec = refreshTokens[token] ?: return 400 to JSONObject().put("error", "invalid_grant").put("error_description", "Unknown refresh_token")
        if (rec.optString("client_id") != clientId) return 400 to JSONObject().put("error", "invalid_grant").put("error_description", "Unknown refresh_token")
        if (rec.optLong("expires_at", 0) < now()) return 400 to JSONObject().put("error", "invalid_grant").put("error_description", "refresh_token expired")
        rec.put("expires_at", now() + REFRESH_TTL_SEC)
        save()
        val access = newAccessToken(clientId, rec.optString("scope", "mcp"))
        return 200 to JSONObject()
            .put("access_token", access)
            .put("token_type", "Bearer")
            .put("expires_in", ACCESS_TTL_SEC)
            .put("refresh_token", token)
            .put("scope", rec.optString("scope", "mcp"))
    }

    private fun newAccessToken(clientId: String, scope: String): String {
        val t = randomToken("apa-", 32)
        accessTokens[t] = JSONObject().put("client_id", clientId).put("scope", scope).put("expires_at", now() + ACCESS_TTL_SEC)
        return t
    }

    private fun issueTokens(clientId: String, scope: String): Pair<Int, JSONObject> {
        val access = newAccessToken(clientId, scope)
        val refresh = randomToken("apr-", 32)
        refreshTokens[refresh] = JSONObject().put("client_id", clientId).put("scope", scope).put("expires_at", now() + REFRESH_TTL_SEC)
        save()
        return 200 to JSONObject()
            .put("access_token", access)
            .put("token_type", "Bearer")
            .put("expires_in", ACCESS_TTL_SEC)
            .put("refresh_token", refresh)
            .put("scope", scope)
    }

    fun validateBearer(token: String): Boolean {
        val rec = accessTokens[token] ?: return false
        return rec.optLong("expires_at", 0) > now()
    }

    private fun htmlEscape(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun urlEncode(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    private fun errorPage(title: String, message: String): String =
        "<!doctype html><html><head><meta charset='utf-8'><title>" + htmlEscape(title) +
            "</title></head><body style='font-family:system-ui;background:#121216;color:#e4e4e7;padding:24px'>" +
            "<h1>" + htmlEscape(title) + "</h1><p>" + htmlEscape(message) + "</p></body></html>"
}
