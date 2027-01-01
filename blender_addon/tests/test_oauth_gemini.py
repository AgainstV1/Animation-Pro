"""End-to-end OAuth 2.1 flow as Gemini's Connected Apps client performs it.

Discovery (401 -> protected resource metadata -> authorization server metadata) ->
Dynamic Client Registration -> consent page -> authorization code + PKCE ->
token exchange -> tools/list with the access token -> refresh (non-rotating).
"""

from __future__ import annotations

import base64
import hashlib
import json
import secrets
import sys
import tempfile
import unittest
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ADDON_ROOT = Path(__file__).resolve().parent.parent
if str(ADDON_ROOT) not in sys.path:
    sys.path.insert(0, str(ADDON_ROOT))

from animation_pro_mcp.config import McpConfig  # noqa: E402
from animation_pro_mcp.dispatcher import MainThreadDispatcher  # noqa: E402
from animation_pro_mcp.server import McpHttpServer  # noqa: E402
from tests.mock_bpy import MockBpyEnvironment  # noqa: E402

GEMINI_REDIRECT = "https://oauth-redirect.googleusercontent.com/r/animation-pro-123"


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class OAuthGeminiFlowTests(unittest.TestCase):
    def setUp(self) -> None:
        self.env = MockBpyEnvironment()
        self.env.install()
        self.tmp = tempfile.TemporaryDirectory()
        self.token = "static-bearer-token-12345"
        self.cfg = McpConfig(
            host="127.0.0.1",
            port=0,
            bearer_token=self.token,
            output_dir=self.tmp.name,
        )
        self.dispatcher = MainThreadDispatcher(direct_mode=True)
        self.server = McpHttpServer(self.cfg, dispatcher=self.dispatcher)
        self.server.start()
        self.base = f"http://127.0.0.1:{self.server.port}"
        self.opener = urllib.request.build_opener(_NoRedirect)

    def tearDown(self) -> None:
        self.server.stop()
        self.tmp.cleanup()
        self.env.uninstall()

    def _req(self, method, path, *, body=None, headers=None, auth=None):
        hdrs = dict(headers or {})
        if auth:
            hdrs["Authorization"] = f"Bearer {auth}"
        data = None
        if body is not None:
            if isinstance(body, (dict, list)):
                data = json.dumps(body).encode()
                hdrs.setdefault("Content-Type", "application/json")
            else:
                data = body
        req = urllib.request.Request(self.base + path, data=data, headers=hdrs, method=method)
        try:
            with self.opener.open(req, timeout=5) as resp:
                return resp.status, dict(resp.headers), resp.read()
        except urllib.error.HTTPError as exc:
            return exc.code, dict(exc.headers), exc.read()

    def test_gemini_connector_flow(self) -> None:
        # 1. Unauthenticated /mcp -> 401 with resource_metadata
        st, hdrs, _ = self._req("POST", "/mcp", body={"jsonrpc": "2.0", "id": 1, "method": "ping"})
        self.assertEqual(st, 401)
        challenge = hdrs["WWW-Authenticate"]
        self.assertIn("resource_metadata=", challenge)

        # 2. Protected Resource Metadata (RFC 9728)
        st, _, raw = self._req("GET", "/.well-known/oauth-protected-resource")
        self.assertEqual(st, 200)
        prm = json.loads(raw)
        self.assertEqual(prm["authorization_servers"], [self.base])
        self.assertIn("mcp", prm["scopes_supported"])

        # 3. Authorization Server Metadata (RFC 8414)
        st, _, raw = self._req("GET", "/.well-known/oauth-authorization-server")
        self.assertEqual(st, 200)
        meta = json.loads(raw)
        self.assertIn("code", meta["response_types_supported"])
        self.assertEqual(meta["code_challenge_methods_supported"], ["S256"])
        self.assertIn("authorization_code", meta["grant_types_supported"])
        self.assertIn("refresh_token", meta["grant_types_supported"])
        self.assertIn("registration_endpoint", meta)

        # 4. Dynamic Client Registration (RFC 7591) with Gemini's redirect URI
        st, _, raw = self._req(
            "POST",
            "/register",
            body={
                "client_name": "Gemini",
                "redirect_uris": [GEMINI_REDIRECT],
                "grant_types": ["authorization_code", "refresh_token"],
                "response_types": ["code"],
            },
        )
        self.assertEqual(st, 201)
        client = json.loads(raw)
        client_id = client["client_id"]
        client_secret = client["client_secret"]

        # An unregistered redirect URI is refused
        st, _, _ = self._req(
            "POST", "/register", body={"client_name": "x", "redirect_uris": ["https://evil.example/cb"]}
        )
        self.assertEqual(st, 400)

        # 5. Authorization request -> consent page
        verifier = secrets.token_urlsafe(48)
        challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
        params = {
            "response_type": "code",
            "client_id": client_id,
            "redirect_uri": GEMINI_REDIRECT,
            "code_challenge": challenge,
            "code_challenge_method": "S256",
            "state": "gemini-state-1",
            "scope": "mcp",
            "resource": f"{self.base}/mcp",
        }
        st, _, raw = self._req("GET", "/authorize?" + urllib.parse.urlencode(params))
        self.assertEqual(st, 200)
        self.assertIn(b"Allow", raw)

        # 6. Consent: wrong token is rejected, the real app token is accepted
        bad = dict(params, decision="allow", mcp_token="wrong-token")
        st, _, _ = self._req("POST", "/authorize", body=urllib.parse.urlencode(bad).encode(),
                             headers={"Content-Type": "application/x-www-form-urlencoded"})
        self.assertEqual(st, 401)

        good = dict(params, decision="allow", mcp_token=self.token)
        st, hdrs, _ = self._req("POST", "/authorize", body=urllib.parse.urlencode(good).encode(),
                                headers={"Content-Type": "application/x-www-form-urlencoded"})
        self.assertEqual(st, 302)
        loc = hdrs["Location"]
        self.assertTrue(loc.startswith(GEMINI_REDIRECT + "?"))
        q = urllib.parse.parse_qs(urllib.parse.urlparse(loc).query)
        code = q["code"][0]
        self.assertEqual(q["state"][0], "gemini-state-1")

        # 7. Token exchange with PKCE
        st, _, raw = self._req(
            "POST",
            "/token",
            body=urllib.parse.urlencode(
                {
                    "grant_type": "authorization_code",
                    "code": code,
                    "redirect_uri": GEMINI_REDIRECT,
                    "client_id": client_id,
                    "client_secret": client_secret,
                    "code_verifier": verifier,
                }
            ).encode(),
            headers={"Content-Type": "application/x-www-form-urlencoded"},
        )
        self.assertEqual(st, 200, raw)
        tok = json.loads(raw)
        access = tok["access_token"]
        refresh = tok["refresh_token"]
        self.assertEqual(tok["token_type"], "Bearer")

        # 8. tools/list with the OAuth access token works
        st, _, raw = self._req(
            "POST",
            "/mcp",
            body={"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {}},
            headers={"MCP-Protocol-Version": "2025-11-25"},
            auth=access,
        )
        self.assertEqual(st, 200)
        body = json.loads(raw)
        self.assertGreater(len(body["result"]["tools"]), 10)

        # 9. Refresh returns the same refresh token (non-rotating) and a new access token
        st, _, raw = self._req(
            "POST",
            "/token",
            body=urllib.parse.urlencode(
                {
                    "grant_type": "refresh_token",
                    "refresh_token": refresh,
                    "client_id": client_id,
                    "client_secret": client_secret,
                }
            ).encode(),
            headers={"Content-Type": "application/x-www-form-urlencoded"},
        )
        self.assertEqual(st, 200, raw)
        tok2 = json.loads(raw)
        self.assertEqual(tok2["refresh_token"], refresh)
        self.assertNotEqual(tok2["access_token"], access)

        # 10. The static Bearer token still works
        st, _, _ = self._req(
            "POST",
            "/mcp",
            body={"jsonrpc": "2.0", "id": 1, "method": "ping"},
            auth=self.token,
        )
        self.assertEqual(st, 200)

    def test_pkce_mismatch_is_rejected(self) -> None:
        st, _, raw = self._req(
            "POST", "/register", body={"client_name": "Gemini", "redirect_uris": [GEMINI_REDIRECT]}
        )
        client = json.loads(raw)
        verifier = secrets.token_urlsafe(32)
        challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
        params = {
            "response_type": "code",
            "client_id": client["client_id"],
            "redirect_uri": GEMINI_REDIRECT,
            "code_challenge": challenge,
            "code_challenge_method": "S256",
            "state": "s",
            "decision": "allow",
            "mcp_token": self.token,
        }
        st, hdrs, _ = self._req(
            "POST", "/authorize", body=urllib.parse.urlencode(params).encode(),
            headers={"Content-Type": "application/x-www-form-urlencoded"},
        )
        code = urllib.parse.parse_qs(urllib.parse.urlparse(hdrs["Location"]).query)["code"][0]
        st, _, raw = self._req(
            "POST",
            "/token",
            body=urllib.parse.urlencode(
                {
                    "grant_type": "authorization_code",
                    "code": code,
                    "redirect_uri": GEMINI_REDIRECT,
                    "client_id": client["client_id"],
                    "client_secret": client["client_secret"],
                    "code_verifier": "wrong-verifier",
                }
            ).encode(),
            headers={"Content-Type": "application/x-www-form-urlencoded"},
        )
        self.assertEqual(st, 400)
        self.assertEqual(json.loads(raw)["error"], "invalid_grant")


if __name__ == "__main__":
    unittest.main()
