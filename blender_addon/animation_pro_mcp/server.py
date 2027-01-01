"""ThreadingHTTPServer hosting the MCP 2026-07-28 Streamable HTTP endpoint."""

from __future__ import annotations

import collections
import http.server
import json
import logging
import threading
import time
from typing import Any
from urllib.parse import parse_qs, urlparse

from .config import McpConfig
from .dispatcher import MainThreadDispatcher
from .protocol import (
    ERR_INTERNAL,
    ERR_INVALID_PARAMS,
    ERR_PARSE,
    LATEST_PROTOCOL_VERSION,
    SERVER_NAME,
    SERVER_VERSION,
    SUPPORTED_PROTOCOL_VERSIONS,
    JsonRpcError,
    McpProtocolRouter,
    decode_cursor,
    encode_cursor,
    is_loopback_ip,
    jsonrpc_error,
    redact_secrets,
    tool_result_text,
    validate_host_header,
    validate_origin_header,
    verify_bearer_token,
)
from .oauth import OAuthProvider
from .render_jobs import RenderJobManager
from .resources_and_prompts import get_prompt, list_prompts, list_resources, read_resource
from .tools_curated import call_curated_tool, get_curated_tool_definitions
from .tools_dynamic_bpy import (
    DEFAULT_LIMIT,
    MAX_LIMIT,
    build_bpy_tool_definitions,
    call_dynamic_bpy_tool,
    get_dynamic_meta_tool_definitions,
    get_operator_count,
)
from .tools_python_exec import PythonExecManager
from .tools_ui_bridge import call_ui_tool, get_ui_tool_definitions

logger = logging.getLogger("animation_pro_mcp.server")

TRAFFIC_LOG_MAX = 200


class _QuietThreadingHTTPServer(http.server.ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True
    request_queue_size = 128


class McpHttpServer:
    """Embedded pure-stdlib MCP Streamable HTTP server for Blender 5.3.1."""

    def __init__(
        self,
        config: McpConfig,
        dispatcher: MainThreadDispatcher | None = None,
    ) -> None:
        self.config = config
        self.dispatcher = dispatcher or MainThreadDispatcher(
            max_queue_size=config.max_queue_size,
            default_timeout_sec=config.dispatch_timeout_sec,
        )
        self.python_exec = PythonExecManager(config)
        self.render_jobs = RenderJobManager(config, self.dispatcher)
        try:
            oauth_store = str(config.ensure_output_dir() / "oauth_state.json")
        except Exception:
            oauth_store = None
        self.oauth = OAuthProvider(store_path=oauth_store)
        self._traffic_log: collections.deque[dict[str, Any]] = collections.deque(
            maxlen=TRAFFIC_LOG_MAX
        )
        self._traffic_lock = threading.Lock()
        self._httpd: _QuietThreadingHTTPServer | None = None
        self._thread: threading.Thread | None = None

        self.router = McpProtocolRouter(
            list_tools=self._list_tools,
            call_tool=self._call_tool,
            list_resources=list_resources,
            read_resource=self._read_resource,
            list_prompts=list_prompts,
            get_prompt=get_prompt,
        )

    @property
    def host(self) -> str:
        return self.config.bind_host

    @property
    def port(self) -> int:
        if self._httpd is not None:
            return int(self._httpd.server_address[1])
        return self.config.port

    @property
    def is_running(self) -> bool:
        return self._httpd is not None and self._thread is not None and self._thread.is_alive()

    def get_traffic_log(self) -> list[dict[str, Any]]:
        with self._traffic_lock:
            return list(self._traffic_log)

    def _record_traffic(
        self,
        *,
        method: str,
        path: str,
        status: int,
        client_ip: str,
        duration_ms: float,
        rpc_method: str | None = None,
        detail: str | None = None,
    ) -> None:
        secrets_list = [self.config.bearer_token, self.config.ui_bridge_token]
        entry = {
            "timestamp": time.time(),
            "http_method": method,
            "path": path,
            "status": status,
            "client_ip": client_ip,
            "duration_ms": round(duration_ms, 2),
            "rpc_method": rpc_method,
            "detail": redact_secrets(detail or "", secrets_list) if detail else None,
        }
        with self._traffic_lock:
            self._traffic_log.append(entry)

    def _all_base_tools(self) -> list[dict[str, Any]]:
        return (
            get_curated_tool_definitions()
            + get_dynamic_meta_tool_definitions()
            + self.python_exec.get_tool_definitions()
            + self.render_jobs.get_tool_definitions()
            + get_ui_tool_definitions()
        )

    def _read_resource(self, uri: str) -> dict[str, Any]:
        try:
            return read_resource(
                uri, self.config, self.dispatcher, self.render_jobs, self.python_exec
            )
        except ImportError as exc:
            # Standalone (no Blender): bpy-backed resources are unavailable, not a crash.
            raise JsonRpcError(
                ERR_INTERNAL,
                "Blender (bpy) is not available: this MCP server is running standalone "
                f"without Blender, so this resource cannot be read ({exc}).",
            ) from exc

    def _list_tools(self, params: dict[str, Any]) -> dict[str, Any]:
        include_all_bpy = bool(
            params.get("include_all_bpy", self.config.include_all_bpy_default)
        )
        category = params.get("category")
        query = params.get("query")
        offset = decode_cursor(params.get("cursor"))
        raw_limit = params.get("limit", DEFAULT_LIMIT)
        if not isinstance(raw_limit, int) or isinstance(raw_limit, bool) or raw_limit < 1:
            raise JsonRpcError(ERR_INVALID_PARAMS, "limit must be a positive integer")
        limit = min(raw_limit, MAX_LIMIT)

        base = self._all_base_tools()
        if category:
            cat_l = str(category).lower()
            base = [t for t in base if str(t.get("category", "")).lower() == cat_l]
        if query:
            q = str(query).lower()
            base = [
                t
                for t in base
                if q in t["name"].lower() or q in str(t.get("description", "")).lower()
            ]

        if not include_all_bpy:
            total = len(base)
            page = base[offset : offset + limit]
            result: dict[str, Any] = {"tools": page, "total": total}
            if offset + limit < total:
                result["nextCursor"] = encode_cursor(offset + limit)
            return result

        # Combined pagination: base tools first, then dynamic bpy.ops entries
        base_len = len(base)
        selected: list[dict[str, Any]] = []
        if offset < base_len:
            selected.extend(base[offset : offset + limit])
        remaining = limit - len(selected)
        bpy_offset = max(0, offset - base_len)
        if remaining > 0:
            try:
                dyn_defs, dyn_total, _ = build_bpy_tool_definitions(
                    self.dispatcher,
                    category=str(category) if category else None,
                    query=str(query) if query else None,
                    offset=bpy_offset,
                    limit=remaining,
                )
                selected.extend(dyn_defs)
            except ImportError:
                # Standalone (no Blender): no bpy.ops operators to list.
                dyn_total = 0
        else:
            dyn_total = get_operator_count(self.dispatcher)

        total = base_len + dyn_total
        result = {"tools": selected, "total": total}
        if offset + limit < total:
            result["nextCursor"] = encode_cursor(offset + limit)
        return result

    def _call_tool(self, name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        # 1. UI loopback bridge tools
        ui_res = call_ui_tool(name, arguments, self.config)
        if ui_res is not None:
            return ui_res

        # 2. Render & MP4 job tools
        render_res = self.render_jobs.call_tool(name, arguments)
        if render_res is not None:
            return render_res

        # 3. python_exec tool
        if name == "python_exec":
            return self.python_exec.execute(arguments, self.dispatcher)

        # 4. Dynamic bpy.ops meta-tools and direct bpy_op__* calls
        dyn_res = call_dynamic_bpy_tool(name, arguments, self.config, self.dispatcher)
        if dyn_res is not None:
            return dyn_res

        # 5. Curated Blender 5.3.1 tools
        curated_res = call_curated_tool(name, arguments, self.config, self.dispatcher)
        if curated_res is not None:
            return curated_res

        return tool_result_text({"error": f"Unknown tool: {name!r}"}, is_error=True)

    def _blender_version(self) -> str:
        try:
            import bpy  # type: ignore[import-not-found]

            return str(getattr(bpy.app, "version_string", "5.3.1"))
        except ImportError:
            return "mock/headless"

    def _build_handler(self) -> type[http.server.BaseHTTPRequestHandler]:
        mcp_server = self

        class McpRequestHandler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
                logger.debug("%s - %s", self.client_address[0], format % args)

            def _send_json(
                self,
                status: int,
                body: dict[str, Any] | None,
                extra_headers: dict[str, str] | None = None,
            ) -> None:
                payload = json.dumps(body).encode("utf-8") if body is not None else b""
                self.send_response(status)
                if body is not None:
                    self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(payload)))
                if extra_headers:
                    for k, v in extra_headers.items():
                        self.send_header(k, v)
                self.send_header("Connection", "close")
                self.end_headers()
                if payload:
                    self.wfile.write(payload)

            def _base_url(self) -> str:
                host = self.headers.get("Host") or f"{mcp_server.config.bind_host}:{mcp_server.port}"
                proto = (self.headers.get("X-Forwarded-Proto") or "").split(",")[0].strip().lower()
                if proto not in ("http", "https"):
                    proto = "https" if not host.startswith(("127.0.0.1", "localhost", "[")) else "http"
                return f"{proto}://{host}"

            def _send_html(self, status: int, text: str, extra_headers: dict[str, str] | None = None) -> None:
                payload = text.encode("utf-8")
                self.send_response(status)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(payload)))
                for k, v in (extra_headers or {}).items():
                    self.send_header(k, v)
                self.send_header("Connection", "close")
                self.end_headers()
                if payload:
                    self.wfile.write(payload)

            def _read_body(self) -> bytes:
                raw_len = self.headers.get("Content-Length")
                try:
                    length = int(raw_len) if raw_len is not None else 0
                except ValueError:
                    length = 0
                return self.rfile.read(length) if length > 0 else b""

            def _check_origin_and_host(self) -> bool:
                host_hdr = self.headers.get("Host")
                if not validate_host_header(
                    host_hdr,
                    mcp_server.config.bind_host,
                    mcp_server.port,
                    mcp_server.config.lan_enabled,
                ):
                    self._send_json(403, {"error": "Invalid Host header"})
                    return False
                origin_hdr = self.headers.get("Origin")
                same_origin = False
                if origin_hdr and host_hdr:
                    try:
                        same_origin = (
                            urlparse(origin_hdr).netloc.lower() == host_hdr.strip().lower()
                        )
                    except ValueError:
                        same_origin = False
                if not same_origin and not validate_origin_header(
                    origin_hdr,
                    mcp_server.config.allowed_origins,
                    mcp_server.config.lan_enabled,
                ):
                    self._send_json(403, {"error": "Origin not allowed"})
                    return False
                return True

            def _check_auth(self, *, allow_public_loopback: bool) -> bool:
                client_ip = self.client_address[0]
                is_loop = is_loopback_ip(client_ip)
                if allow_public_loopback and is_loop and not mcp_server.config.lan_enabled:
                    return True
                if is_loop and mcp_server.config.effective_trust_loopback:
                    return True
                auth_hdr = self.headers.get("Authorization")
                if verify_bearer_token(auth_hdr, mcp_server.config.bearer_token):
                    return True
                if mcp_server.oauth.validate_bearer(auth_hdr):
                    return True
                metadata_url = f"{self._base_url()}/.well-known/oauth-protected-resource"
                self._send_json(
                    401,
                    {"error": "Unauthorized: valid Bearer token required"},
                    {
                        "WWW-Authenticate": (
                            f'Bearer resource_metadata="{metadata_url}", scope="mcp"'
                        )
                    },
                )
                return False

            def do_GET(self) -> None:  # noqa: N802
                t0 = time.monotonic()
                path = urlparse(self.path).path
                client_ip = self.client_address[0]

                if not self._check_origin_and_host():
                    mcp_server._record_traffic(
                        method="GET", path=path, status=403, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                if path == "/mcp":
                    self._send_json(
                        405,
                        {"error": "Method Not Allowed: MCP 2026-07-28 uses stateless POST /mcp"},
                        {"Allow": "POST"},
                    )
                    mcp_server._record_traffic(
                        method="GET", path=path, status=405, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                if path in (
                    "/.well-known/oauth-protected-resource",
                    "/.well-known/oauth-protected-resource/mcp",
                ):
                    self._send_json(200, mcp_server.oauth.protected_resource_metadata(self._base_url()))
                    mcp_server._record_traffic(
                        method="GET", path=path, status=200, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                if path in (
                    "/.well-known/oauth-authorization-server",
                    "/.well-known/oauth-authorization-server/mcp",
                    "/.well-known/openid-configuration",
                ):
                    self._send_json(
                        200, mcp_server.oauth.authorization_server_metadata(self._base_url())
                    )
                    mcp_server._record_traffic(
                        method="GET", path=path, status=200, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                if path == "/authorize":
                    query = parse_qs(urlparse(self.path).query)
                    flat = {k: v[0] for k, v in query.items() if v}
                    status, page = mcp_server.oauth.consent_page(flat, self._base_url())
                    self._send_html(status, page)
                    mcp_server._record_traffic(
                        method="GET", path=path, status=status, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                if path == "/health":
                    if not self._check_auth(allow_public_loopback=True):
                        mcp_server._record_traffic(
                            method="GET", path=path, status=401, client_ip=client_ip,
                            duration_ms=(time.monotonic() - t0) * 1000.0,
                        )
                        return
                    self._send_json(
                        200,
                        {
                            "status": "ok",
                            "blender": mcp_server._blender_version(),
                            "mcp_version": LATEST_PROTOCOL_VERSION,
                            "queue_depth": mcp_server.dispatcher.queue_depth,
                            "busy": mcp_server.dispatcher.busy,
                        },
                    )
                    mcp_server._record_traffic(
                        method="GET", path=path, status=200, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                if path == "/discovery":
                    if not self._check_auth(allow_public_loopback=True):
                        mcp_server._record_traffic(
                            method="GET", path=path, status=401, client_ip=client_ip,
                            duration_ms=(time.monotonic() - t0) * 1000.0,
                        )
                        return
                    curated_count = len(get_curated_tool_definitions())
                    bpy_count = get_operator_count(mcp_server.dispatcher)
                    self._send_json(
                        200,
                        {
                            "name": SERVER_NAME,
                            "version": SERVER_VERSION,
                            "protocolVersions": list(SUPPORTED_PROTOCOL_VERSIONS),
                            "preferredProtocolVersion": LATEST_PROTOCOL_VERSION,
                            "endpoints": {
                                "mcp": "/mcp",
                                "health": "/health",
                                "discovery": "/discovery",
                            },
                            "auth": {
                                "scheme": "Bearer",
                                "lanEnabled": mcp_server.config.lan_enabled,
                                "trustLoopback": mcp_server.config.effective_trust_loopback,
                            },
                            "toolCounts": {
                                "curated": curated_count,
                                "metaAndBuiltIn": len(mcp_server._all_base_tools()) - curated_count,
                                "bpyOperators": bpy_count,
                                "defaultSurface": len(mcp_server._all_base_tools()),
                            },
                            "capabilities": {
                                "tools": {"listChanged": True},
                                "resources": {"subscribe": False, "listChanged": False},
                                "prompts": {"listChanged": False},
                            },
                        },
                    )
                    mcp_server._record_traffic(
                        method="GET", path=path, status=200, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                self._send_json(404, {"error": f"Not found: {path}"})
                mcp_server._record_traffic(
                    method="GET", path=path, status=404, client_ip=client_ip,
                    duration_ms=(time.monotonic() - t0) * 1000.0,
                )

            def do_DELETE(self) -> None:  # noqa: N802
                t0 = time.monotonic()
                path = urlparse(self.path).path
                client_ip = self.client_address[0]
                if path == "/mcp":
                    self._send_json(
                        405,
                        {"error": "Method Not Allowed: MCP 2026-07-28 is stateless"},
                        {"Allow": "POST"},
                    )
                    mcp_server._record_traffic(
                        method="DELETE", path=path, status=405, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return
                self._send_json(404, {"error": f"Not found: {path}"})

            def _handle_oauth_post(self, path: str, client_ip: str, t0: float) -> None:
                body = self._read_body()
                ctype = (self.headers.get("Content-Type") or "").split(";", 1)[0].strip().lower()

                if path == "/authorize":
                    form = parse_qs(body.decode("utf-8", "replace"))
                    flat = {k: v[0] for k, v in form.items() if v}
                    given = flat.get("mcp_token", "").strip()
                    token_ok = bool(given) and verify_bearer_token(
                        f"Bearer {given}", mcp_server.config.bearer_token
                    )
                    if not token_ok and mcp_server.config.effective_trust_loopback and is_loopback_ip(client_ip):
                        token_ok = True
                    status, headers, text = mcp_server.oauth.approve(
                        flat, token_ok, self._base_url()
                    )
                    if text:
                        self._send_html(status, text)
                    else:
                        self.send_response(status)
                        for k, v in headers.items():
                            self.send_header(k, v)
                        self.send_header("Content-Length", "0")
                        self.send_header("Connection", "close")
                        self.end_headers()
                    mcp_server._record_traffic(
                        method="POST", path=path, status=status, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                if path == "/register":
                    try:
                        payload = json.loads(body.decode("utf-8")) if body else None
                    except (UnicodeDecodeError, json.JSONDecodeError):
                        self._send_json(400, {"error": "invalid_client_metadata"})
                        return
                    status, resp = mcp_server.oauth.register_client(payload)
                    self._send_json(status, resp)
                    mcp_server._record_traffic(
                        method="POST", path=path, status=status, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                # /token
                if ctype == "application/json":
                    try:
                        raw = json.loads(body.decode("utf-8")) if body else {}
                    except (UnicodeDecodeError, json.JSONDecodeError):
                        raw = {}
                    params = {k: str(v) for k, v in raw.items()} if isinstance(raw, dict) else {}
                else:
                    form = parse_qs(body.decode("utf-8", "replace"))
                    params = {k: v[0] for k, v in form.items() if v}

                client_auth = None
                auth_hdr = self.headers.get("Authorization") or ""
                if auth_hdr.lower().startswith("basic "):
                    import base64 as _b64

                    try:
                        decoded = _b64.b64decode(auth_hdr.split(" ", 1)[1]).decode("utf-8")
                        cid, _, csec = decoded.partition(":")
                        client_auth = (cid, csec)
                    except Exception:
                        client_auth = None

                status, resp = mcp_server.oauth.token(params, client_auth)
                self._send_json(status, resp, {"Cache-Control": "no-store"})
                mcp_server._record_traffic(
                    method="POST", path=path, status=status, client_ip=client_ip,
                    duration_ms=(time.monotonic() - t0) * 1000.0,
                )

            def do_POST(self) -> None:  # noqa: N802
                t0 = time.monotonic()
                path = urlparse(self.path).path
                client_ip = self.client_address[0]

                if path in ("/register", "/token", "/authorize"):
                    if not self._check_origin_and_host():
                        return
                    self._handle_oauth_post(path, client_ip, t0)
                    return

                if path != "/mcp":
                    self._send_json(404, {"error": f"Not found: {path}"})
                    mcp_server._record_traffic(
                        method="POST", path=path, status=404, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                if not self._check_origin_and_host():
                    mcp_server._record_traffic(
                        method="POST", path=path, status=403, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                if not self._check_auth(allow_public_loopback=False):
                    mcp_server._record_traffic(
                        method="POST", path=path, status=401, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                content_type = (self.headers.get("Content-Type") or "").split(";", 1)[0].strip().lower()
                if content_type != "application/json":
                    self._send_json(
                        415,
                        {"error": "Unsupported Media Type: expected Content-Type: application/json"},
                    )
                    mcp_server._record_traffic(
                        method="POST", path=path, status=415, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                raw_len = self.headers.get("Content-Length")
                try:
                    content_length = int(raw_len) if raw_len is not None else 0
                except ValueError:
                    self._send_json(400, jsonrpc_error(None, ERR_PARSE, "Invalid Content-Length"))
                    return

                if content_length > mcp_server.config.max_request_bytes:
                    self._send_json(
                        413,
                        {"error": f"Request body exceeds max_request_bytes ({mcp_server.config.max_request_bytes})"},
                    )
                    mcp_server._record_traffic(
                        method="POST", path=path, status=413, client_ip=client_ip,
                        duration_ms=(time.monotonic() - t0) * 1000.0,
                    )
                    return

                raw_body = self.rfile.read(content_length) if content_length > 0 else b""
                headers_dict = {k: v for k, v in self.headers.items()}

                rpc_method = None
                try:
                    peek = json.loads(raw_body.decode("utf-8"))
                    if isinstance(peek, dict):
                        rpc_method = peek.get("method")
                except Exception:
                    pass

                try:
                    status, extra_headers, resp_body = mcp_server.router.handle_request(
                        raw_body, headers_dict
                    )
                except Exception as exc:
                    status = 500
                    extra_headers = {"MCP-Protocol-Version": LATEST_PROTOCOL_VERSION}
                    resp_body = jsonrpc_error(None, ERR_INTERNAL, str(exc))

                self._send_json(status, resp_body, extra_headers)
                mcp_server._record_traffic(
                    method="POST",
                    path=path,
                    status=status,
                    client_ip=client_ip,
                    duration_ms=(time.monotonic() - t0) * 1000.0,
                    rpc_method=str(rpc_method) if rpc_method else None,
                )

        return McpRequestHandler

    def start(self) -> tuple[str, int]:
        """Start the HTTP server in a daemon background thread."""
        if self._httpd is not None:
            return self.host, self.port
        handler_cls = self._build_handler()
        self._httpd = _QuietThreadingHTTPServer((self.config.bind_host, self.config.port), handler_cls)
        self._thread = threading.Thread(
            target=self._httpd.serve_forever,
            name="animation-pro-mcp-http",
            daemon=True,
        )
        self._thread.start()
        return self.host, self.port

    def stop(self) -> None:
        """Stop the HTTP server cleanly."""
        httpd = self._httpd
        thread = self._thread
        self._httpd = None
        self._thread = None
        if httpd is not None:
            try:
                httpd.shutdown()
            except Exception:
                pass
            try:
                httpd.server_close()
            except Exception:
                pass
        if thread is not None and thread.is_alive():
            thread.join(timeout=3.0)
