"""OAuth 2.1 authorization server for the Animation Pro MCP server.

Gemini's custom connected app (gemini.google.com -> Settings -> Connected Apps ->
Add a custom app) only connects to an MCP server that is a proper OAuth 2.1
resource server:

  * 401 with ``WWW-Authenticate: Bearer resource_metadata="..."`
  * RFC 9728 Protected Resource Metadata   (/.well-known/oauth-protected-resource)
  * RFC 8414 Authorization Server Metadata (/.well-known/oauth-authorization-server)
  * RFC 7591 Dynamic Client Registration   (POST /register)
  * Authorization code + PKCE S256         (GET/POST /authorize, POST /token)
  * non-rotating refresh tokens

The existing static Bearer token (MCP Console) keeps working alongside this.
Pure stdlib; state is persisted to a JSON file so tokens survive an app restart.
"""

from __future__ import annotations

import base64
import hashlib
import hmac
import html
import json
import secrets
import threading
import time
from pathlib import Path
from typing import Any
from urllib.parse import urlencode, urlparse

ACCESS_TOKEN_TTL_SEC = 60 * 60 * 24 * 30  # 30 days
REFRESH_TOKEN_TTL_SEC = 60 * 60 * 24 * 365  # 1 year, not rotated
AUTH_CODE_TTL_SEC = 300

# Google's OAuth redirect URIs for Connected Apps (Gemini custom apps).
GOOGLE_REDIRECT_PREFIXES = (
    "https://oauth-redirect.googleusercontent.com/r/",
    "https://oauth-redirect-sandbox.googleusercontent.com/r/",
    "https://oauth-redirect-test.googleusercontent.com/r/",
    "https://oauth-redirect.googleusercontent.com/a/",
    "https://oauth-redirect-sandbox.googleusercontent.com/a/",
    "https://oauth-redirect-test.googleusercontent.com/a/",
)

SCOPE = "mcp"


def _b64url(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")


def _is_allowed_redirect_uri(uri: str) -> bool:
    """Only Google's Connected Apps callbacks and loopback (tests / local clients)."""
    if not isinstance(uri, str) or not uri:
        return False
    if uri.startswith(GOOGLE_REDIRECT_PREFIXES):
        return True
    parsed = urlparse(uri)
    return parsed.scheme == "http" and parsed.hostname in {"127.0.0.1", "localhost", "::1"}


class OAuthProvider:
    """In-process OAuth 2.1 authorization server for the MCP endpoint."""

    def __init__(self, store_path: str | Path | None = None) -> None:
        self._lock = threading.Lock()
        self._store_path = Path(store_path) if store_path else None
        self._clients: dict[str, dict[str, Any]] = {}
        self._codes: dict[str, dict[str, Any]] = {}
        self._access_tokens: dict[str, dict[str, Any]] = {}
        self._refresh_tokens: dict[str, dict[str, Any]] = {}
        self._load()

    # ------------------------------------------------------------------ store
    def _load(self) -> None:
        if self._store_path is None or not self._store_path.is_file():
            return
        try:
            raw = json.loads(self._store_path.read_text(encoding="utf-8"))
        except Exception:
            return
        if not isinstance(raw, dict):
            return
        self._clients = raw.get("clients") or {}
        self._access_tokens = raw.get("access_tokens") or {}
        self._refresh_tokens = raw.get("refresh_tokens") or {}

    def _save(self) -> None:
        if self._store_path is None:
            return
        try:
            self._store_path.parent.mkdir(parents=True, exist_ok=True)
            payload = json.dumps(
                {
                    "clients": self._clients,
                    "access_tokens": self._access_tokens,
                    "refresh_tokens": self._refresh_tokens,
                },
                indent=2,
            )
            tmp = self._store_path.with_suffix(".tmp")
            tmp.write_text(payload, encoding="utf-8")
            tmp.replace(self._store_path)
        except Exception:
            pass

    def _prune(self) -> None:
        now = time.time()
        for table in (self._codes, self._access_tokens, self._refresh_tokens):
            for key in [k for k, v in table.items() if v.get("expires_at", 0) < now]:
                table.pop(key, None)

    # ------------------------------------------------------------- discovery
    def protected_resource_metadata(self, base_url: str) -> dict[str, Any]:
        return {
            "resource": f"{base_url}/mcp",
            "authorization_servers": [base_url],
            "bearer_methods_supported": ["header"],
            "scopes_supported": [SCOPE],
        }

    def authorization_server_metadata(self, base_url: str) -> dict[str, Any]:
        return {
            "issuer": base_url,
            "authorization_endpoint": f"{base_url}/authorize",
            "token_endpoint": f"{base_url}/token",
            "registration_endpoint": f"{base_url}/register",
            "response_types_supported": ["code"],
            "grant_types_supported": ["authorization_code", "refresh_token"],
            "code_challenge_methods_supported": ["S256"],
            "token_endpoint_auth_methods_supported": ["none", "client_secret_post", "client_secret_basic"],
            "scopes_supported": [SCOPE],
            "authorization_response_iss_parameter_supported": True,
        }

    # ---------------------------------------------------- dynamic registration
    def register_client(self, payload: Any) -> tuple[int, dict[str, Any]]:
        if not isinstance(payload, dict):
            return 400, {"error": "invalid_client_metadata", "error_description": "Body must be a JSON object"}
        redirect_uris = payload.get("redirect_uris")
        if not isinstance(redirect_uris, list) or not redirect_uris:
            return 400, {"error": "invalid_redirect_uri", "error_description": "redirect_uris is required"}
        for uri in redirect_uris:
            if not _is_allowed_redirect_uri(uri):
                return 400, {
                    "error": "invalid_redirect_uri",
                    "error_description": f"redirect_uri not allowed: {uri!r}",
                }
        client_id = "ap-" + secrets.token_urlsafe(18)
        client_secret = secrets.token_urlsafe(32)
        record = {
            "client_id": client_id,
            "client_secret": client_secret,
            "client_name": str(payload.get("client_name") or "MCP client")[:200],
            "redirect_uris": [str(u) for u in redirect_uris],
            "grant_types": ["authorization_code", "refresh_token"],
            "response_types": ["code"],
            "token_endpoint_auth_method": "client_secret_post",
            "client_id_issued_at": int(time.time()),
        }
        with self._lock:
            self._clients[client_id] = record
            self._save()
        return 201, {
            "client_id": client_id,
            "client_secret": client_secret,
            "client_name": record["client_name"],
            "redirect_uris": record["redirect_uris"],
            "grant_types": record["grant_types"],
            "response_types": record["response_types"],
            "token_endpoint_auth_method": record["token_endpoint_auth_method"],
            "client_id_issued_at": record["client_id_issued_at"],
        }

    # -------------------------------------------------------------- authorize
    def validate_authorize_request(self, params: dict[str, str]) -> tuple[dict[str, Any] | None, str]:
        client_id = params.get("client_id", "")
        redirect_uri = params.get("redirect_uri", "")
        with self._lock:
            client = self._clients.get(client_id)
        if client is None:
            return None, "Unknown client_id."
        if redirect_uri not in client["redirect_uris"]:
            return None, "redirect_uri is not registered for this client."
        if params.get("response_type", "") != "code":
            return None, "response_type must be 'code'."
        if params.get("code_challenge_method", "") != "S256":
            return None, "PKCE with code_challenge_method=S256 is required."
        if not params.get("code_challenge"):
            return None, "code_challenge is required."
        return {
            "client_id": client_id,
            "client_name": client.get("client_name", "MCP client"),
            "redirect_uri": redirect_uri,
            "code_challenge": params["code_challenge"],
            "state": params.get("state", ""),
            "scope": params.get("scope", SCOPE) or SCOPE,
            "resource": params.get("resource", ""),
        }, ""

    def consent_page(self, params: dict[str, str], base_url: str) -> tuple[int, str]:
        req, error = self.validate_authorize_request(params)
        if req is None:
            return 400, _error_page("Cannot authorize", error)

        hidden = "".join(
            f'<input type="hidden" name="{html.escape(k)}" value="{html.escape(params.get(k, ""))}">'
            for k in (
                "response_type",
                "client_id",
                "redirect_uri",
                "code_challenge",
                "code_challenge_method",
                "state",
                "scope",
                "resource",
            )
        )
        name = html.escape(req["client_name"])
        target = html.escape(req["redirect_uri"])
        page = f"""<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Connect {name} to Animation Pro</title>
<style>
body{{font-family:system-ui,sans-serif;background:#121216;color:#e4e4e7;margin:0;padding:24px}}
.card{{max-width:520px;margin:0 auto;background:#1c1c22;border:1px solid #32323d;border-radius:14px;padding:22px}}
h1{{font-size:20px;margin:0 0 12px}} p{{color:#a1a1aa;line-height:1.5}}
input[type=password]{{width:100%;box-sizing:border-box;padding:12px;border-radius:8px;border:1px solid #3f3f46;background:#121216;color:#fff;font-size:15px}}
button{{padding:12px 18px;border-radius:8px;border:0;font-size:15px;font-weight:600;cursor:pointer;margin-right:10px;margin-top:14px}}
.allow{{background:#2563eb;color:#fff}} .deny{{background:#27272a;color:#e4e4e7}}
code{{color:#93c5fd}}
</style></head><body><div class="card">
<h1>{name} wants to control Animation Pro</h1>
<p>This grants <b>{name}</b> access to your Animation Pro MCP server (<code>{html.escape(base_url)}/mcp</code>)
so it can create, animate and render your scene in Blender.</p>
<p>To approve, paste the <b>Bearer token</b> from the app (MCP Console &rarr; Copy Bearer Token).</p>
<form method="post" action="/authorize">
{hidden}
<input type="password" name="mcp_token" placeholder="Bearer token from the app" autocomplete="off" required>
<div><button class="allow" type="submit" name="decision" value="allow">Allow</button>
<button class="deny" type="submit" name="decision" value="deny">Deny</button></div>
</form>
<p style="font-size:12px;margin-top:16px">Redirects to <code>{target}</code></p>
</div></body></html>"""
        return 200, page

    def approve(self, params: dict[str, str], mcp_token_ok: bool, base_url: str) -> tuple[int, dict[str, str], str]:
        """Handle the consent form POST. Returns (status, headers, body)."""
        req, error = self.validate_authorize_request(params)
        if req is None:
            return 400, {"Content-Type": "text/html; charset=utf-8"}, _error_page("Cannot authorize", error)

        if params.get("decision") != "allow":
            return self._redirect(
                req["redirect_uri"],
                {"error": "access_denied", "state": req["state"], "iss": base_url},
            )
        if not mcp_token_ok:
            return 401, {"Content-Type": "text/html; charset=utf-8"}, _error_page(
                "Wrong token", "That is not the Bearer token shown in the Animation Pro app."
            )

        code = secrets.token_urlsafe(32)
        with self._lock:
            self._codes[code] = {
                "client_id": req["client_id"],
                "redirect_uri": req["redirect_uri"],
                "code_challenge": req["code_challenge"],
                "scope": req["scope"],
                "expires_at": time.time() + AUTH_CODE_TTL_SEC,
            }
        return self._redirect(
            req["redirect_uri"],
            {"code": code, "state": req["state"], "iss": base_url},
        )

    @staticmethod
    def _redirect(uri: str, params: dict[str, str]) -> tuple[int, dict[str, str], str]:
        query = urlencode({k: v for k, v in params.items() if v != ""})
        location = f"{uri}?{query}" if query else uri
        return 302, {"Location": location}, ""

    # ------------------------------------------------------------------ token
    def token(self, params: dict[str, str], client_auth: tuple[str, str] | None) -> tuple[int, dict[str, Any]]:
        grant = params.get("grant_type", "")
        client_id = params.get("client_id", "")
        client_secret = params.get("client_secret", "")
        if client_auth is not None:
            client_id = client_auth[0] or client_id
            client_secret = client_auth[1] or client_secret

        with self._lock:
            client = self._clients.get(client_id)
        if client is None:
            return 401, {"error": "invalid_client", "error_description": "Unknown client_id"}
        if not hmac.compare_digest(client_secret, client.get("client_secret", "")):
            return 401, {"error": "invalid_client", "error_description": "Invalid client_secret"}

        if grant == "authorization_code":
            return self._grant_code(client_id, params)
        if grant == "refresh_token":
            return self._grant_refresh(client_id, params)
        return 400, {"error": "unsupported_grant_type", "error_description": f"Unsupported grant_type: {grant!r}"}

    def _grant_code(self, client_id: str, params: dict[str, str]) -> tuple[int, dict[str, Any]]:
        code = params.get("code", "")
        with self._lock:
            record = self._codes.pop(code, None)
        if record is None:
            return 400, {"error": "invalid_grant", "error_description": "Unknown or used authorization code"}
        if record["expires_at"] < time.time():
            return 400, {"error": "invalid_grant", "error_description": "Authorization code expired"}
        if record["client_id"] != client_id:
            return 400, {"error": "invalid_grant", "error_description": "Code was issued to another client"}
        if params.get("redirect_uri", "") != record["redirect_uri"]:
            return 400, {"error": "invalid_grant", "error_description": "redirect_uri mismatch"}

        verifier = params.get("code_verifier", "")
        if not verifier:
            return 400, {"error": "invalid_request", "error_description": "code_verifier is required"}
        computed = _b64url(hashlib.sha256(verifier.encode("ascii")).digest())
        if not hmac.compare_digest(computed, record["code_challenge"]):
            return 400, {"error": "invalid_grant", "error_description": "PKCE verification failed"}

        return self._issue_tokens(client_id, record["scope"])

    def _grant_refresh(self, client_id: str, params: dict[str, str]) -> tuple[int, dict[str, Any]]:
        token = params.get("refresh_token", "")
        with self._lock:
            record = self._refresh_tokens.get(token)
        if record is None or record["client_id"] != client_id:
            return 400, {"error": "invalid_grant", "error_description": "Unknown refresh_token"}
        if record["expires_at"] < time.time():
            return 400, {"error": "invalid_grant", "error_description": "refresh_token expired"}
        # Non-rotating: same refresh_token is returned, its expiry extended.
        with self._lock:
            record["expires_at"] = time.time() + REFRESH_TOKEN_TTL_SEC
            self._save()
        access = self._new_access_token(client_id, record.get("scope", SCOPE))
        return 200, {
            "access_token": access,
            "token_type": "Bearer",
            "expires_in": ACCESS_TOKEN_TTL_SEC,
            "refresh_token": token,
            "scope": record.get("scope", SCOPE),
        }

    def _new_access_token(self, client_id: str, scope: str) -> str:
        token = "apa-" + secrets.token_urlsafe(32)
        with self._lock:
            self._access_tokens[token] = {
                "client_id": client_id,
                "scope": scope,
                "expires_at": time.time() + ACCESS_TOKEN_TTL_SEC,
            }
        return token

    def _issue_tokens(self, client_id: str, scope: str) -> tuple[int, dict[str, Any]]:
        access = self._new_access_token(client_id, scope)
        refresh = "apr-" + secrets.token_urlsafe(32)
        with self._lock:
            self._refresh_tokens[refresh] = {
                "client_id": client_id,
                "scope": scope,
                "expires_at": time.time() + REFRESH_TOKEN_TTL_SEC,
            }
            self._save()
        return 200, {
            "access_token": access,
            "token_type": "Bearer",
            "expires_in": ACCESS_TOKEN_TTL_SEC,
            "refresh_token": refresh,
            "scope": scope,
        }

    # --------------------------------------------------------------- validate
    def validate_bearer(self, auth_header: str | None) -> bool:
        if not auth_header:
            return False
        parts = auth_header.strip().split(" ", 1)
        if len(parts) != 2 or parts[0].lower() != "bearer":
            return False
        token = parts[1].strip()
        with self._lock:
            self._prune()
            record = self._access_tokens.get(token)
        return record is not None and record.get("expires_at", 0) > time.time()


def _error_page(title: str, message: str) -> str:
    return (
        "<!doctype html><html><head><meta charset='utf-8'><title>"
        + html.escape(title)
        + "</title></head><body style='font-family:system-ui;background:#121216;color:#e4e4e7;padding:24px'>"
        + f"<h1>{html.escape(title)}</h1><p>{html.escape(message)}</p></body></html>"
    )
