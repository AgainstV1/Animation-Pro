package com.animationpro

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.Base64

class OAuthTest {

    private fun pkce(verifier: String): String =
        Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

    private fun newProvider(): OAuthProvider =
        OAuthProvider(File(File(System.getProperty("java.io.tmpdir"), "ap-oauth-test-${System.nanoTime()}"), "oauth.json"))

    @Test
    fun registrationAllowsGoogleRedirectOnly() {
        val p = newProvider()
        val ok = p.registerClient(JSONObject()
            .put("client_name", "Gemini")
            .put("redirect_uris", org.json.JSONArray().put("https://oauth-redirect.googleusercontent.com/r/app-123")))
        assertEquals(201, ok.first)
        val clientId = ok.second.getString("client_id")

        val bad = p.registerClient(JSONObject()
            .put("client_name", "evil")
            .put("redirect_uris", org.json.JSONArray().put("https://evil.example/cb")))
        assertEquals(400, bad.first)
        assertTrue(clientId.startsWith("ap-"))
    }

    @Test
    fun authorizationCodeWithPkceAndRefresh() {
        val p = newProvider()
        val client = p.registerClient(JSONObject()
            .put("client_name", "Gemini")
            .put("redirect_uris", org.json.JSONArray().put("https://oauth-redirect.googleusercontent.com/r/app-123"))).second
        val clientId = client.getString("client_id")
        val secret = client.getString("client_secret")
        val redirect = "https://oauth-redirect.googleusercontent.com/r/app-123"

        val verifier = "test-verifier-1234567890-abcdefghijklmnopqrstuvwxyz"
        val challenge = pkce(verifier)
        val params = mapOf(
            "response_type" to "code",
            "client_id" to clientId,
            "redirect_uri" to redirect,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
            "state" to "st1",
        )
        val approved = p.approve(params + mapOf("decision" to "allow", "mcp_token" to "x"), true, "https://example.test")
        assertEquals(302, approved.status)
        val location = approved.headers["Location"]!!
        val code = location.substringAfter("code=").substringBefore("&")

        val (st, tok) = p.token(
            mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to redirect,
                "client_id" to clientId,
                "client_secret" to secret,
                "code_verifier" to verifier,
            ),
            null,
        )
        assertEquals(200, st)
        val access = tok.getString("access_token")
        assertTrue(p.validateBearer(access))
        assertFalse(p.validateBearer("not-a-token"))

        val (st2, tok2) = p.token(
            mapOf(
                "grant_type" to "refresh_token",
                "refresh_token" to tok.getString("refresh_token"),
                "client_id" to clientId,
                "client_secret" to secret,
            ),
            null,
        )
        assertEquals(200, st2)
        assertEquals(tok.getString("refresh_token"), tok2.getString("refresh_token"))
    }

    @Test
    fun wrongVerifierIsRejected() {
        val p = newProvider()
        val client = p.registerClient(JSONObject()
            .put("client_name", "Gemini")
            .put("redirect_uris", org.json.JSONArray().put("https://oauth-redirect.googleusercontent.com/r/app-123"))).second
        val clientId = client.getString("client_id")
        val secret = client.getString("client_secret")
        val redirect = "https://oauth-redirect.googleusercontent.com/r/app-123"
        val challenge = pkce("right-verifier-1234567890-abcdefghijklmnopqrstuvwxyz")
        val approved = p.approve(
            mapOf(
                "response_type" to "code", "client_id" to clientId, "redirect_uri" to redirect,
                "code_challenge" to challenge, "code_challenge_method" to "S256", "state" to "s",
                "decision" to "allow", "mcp_token" to "x",
            ),
            true, "https://example.test",
        )
        val code = approved.headers["Location"]!!.substringAfter("code=").substringBefore("&")
        val (st, body) = p.token(
            mapOf(
                "grant_type" to "authorization_code", "code" to code, "redirect_uri" to redirect,
                "client_id" to clientId, "client_secret" to secret, "code_verifier" to "wrong-verifier",
            ),
            null,
        )
        assertEquals(400, st)
        assertEquals("invalid_grant", body.getString("error"))
    }
}
