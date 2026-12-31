"""MCP 2026-07-28 (+ 2025-x compat) JSON-RPC 2.0 protocol router and security helpers."""

from __future__ import annotations

import base64
import hmac
import ipaddress
import json
import re
from typing import Any, Callable
from urllib.parse import urlparse

LATEST_PROTOCOL_VERSION = "2026-07-28"
SUPPORTED_PROTOCOL_VERSIONS = (
    "2026-07-28",
    "2025-11-25",
    "2025-06-18",
    "2025-03-26",
)
LEGACY_SESSION_VERSIONS = frozenset({"2025-11-25", "2025-06-18", "2025-03-26"})

# Standard JSON-RPC 2.0 error codes
ERR_PARSE = -32700
ERR_INVALID_REQUEST = -32600
ERR_METHOD_NOT_FOUND = -32601
ERR_INVALID_PARAMS = -32602
ERR_INTERNAL = -32603

# Animation Pro custom MCP error codes
ERR_UI_BRIDGE_UNAVAILABLE = -32001
ERR_PYTHON_EXEC_DISABLED = -32002

SERVER_NAME = "animation-pro-blender-mcp"
SERVER_VERSION = "1.0.0"

BLENDER_53_INSTRUCTIONS = (
    "Animation Pro embedded Blender 5.3.1 MCP server. "
    "Use Blender 5.3.1 APIs: render engine is 'BLENDER_EEVEE' (never 'BLENDER_EEVEE_NEXT'); "
    "MP4 video export requires scene.render.image_settings.media_type = 'VIDEO' BEFORE "
    "file_format = 'FFMPEG', ffmpeg.format = 'MPEG4', ffmpeg.codec = 'H264'; "
    "do not set deprecated Material.use_nodes or World.use_nodes; "
    "layered Actions use bpy_extras.anim_utils.action_get_channelbag_for_slot(). "
    "Units are meters and degrees on curated tool arguments (converted to radians internally). "
    "Use viewport_screenshot to visually inspect scenes before rendering full MP4 animations."
)

_SECRET_PATTERNS = (
    re.compile(r"(Bearer\s+)[A-Za-z0-9._\-~+/=]+", re.IGNORECASE),
    re.compile(r"\b(sk-[A-Za-z0-9_\-]{12,})\b"),
    re.compile(r"\b(AIza[0-9A-Za-z_\-]{16,})\b"),
    re.compile(r"\b(xox[baprs]-[0-9A-Za-z\-]{12,})\b"),
)


class JsonRpcError(Exception):
    """Structured JSON-RPC 2.0 error."""

    def __init__(
        self,
        code: int,
        message: str,
        data: Any = None,
        http_status: int = 200,
    ) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.data = data
        self.http_status = http_status


def jsonrpc_result(req_id: Any, result: Any) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": req_id, "result": result}


def jsonrpc_error(
    req_id: Any,
    code: int,
    message: str,
    data: Any = None,
) -> dict[str, Any]:
    err: dict[str, Any] = {"code": code, "message": message}
    if data is not None:
        err["data"] = data
    return {"jsonrpc": "2.0", "id": req_id, "error": err}


def tool_result_text(
    payload: Any,
    *,
    is_error: bool = False,
    structured: dict[str, Any] | None = None,
    extra_content: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    """Build an MCP tools/call result containing text (and optional structured/media) blocks."""
    if isinstance(payload, str):
        text = payload
    else:
        text = json.dumps(payload, indent=2, default=str)

    content: list[dict[str, Any]] = [{"type": "text", "text": text}]
    if extra_content:
        content.extend(extra_content)

    result: dict[str, Any] = {"content": content, "isError": bool(is_error)}
    if structured is not None:
        result["structuredContent"] = structured
    elif isinstance(payload, dict) and not is_error:
        result["structuredContent"] = payload
    return result


def tool_result_image(
    png_bytes: bytes,
    *,
    mime_type: str = "image/png",
    metadata: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Build an MCP tools/call result with an image base64 block and optional metadata text."""
    encoded = base64.b64encode(png_bytes).decode("ascii")
    content: list[dict[str, Any]] = []
    if metadata is not None:
        content.append({"type": "text", "text": json.dumps(metadata, indent=2, default=str)})
    content.append({"type": "image", "mimeType": mime_type, "data": encoded})
    result: dict[str, Any] = {"content": content, "isError": False}
    if metadata is not None:
        result["structuredContent"] = metadata
    return result


def encode_cursor(offset: int) -> str:
    """Encode a pagination offset as an opaque URL-safe cursor."""
    if offset < 0:
        raise ValueError("offset must be >= 0")
    raw = str(offset).encode("ascii")
    return base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")


def decode_cursor(cursor: str | None) -> int:
    """Decode an opaque cursor back into a non-negative integer offset."""
    if cursor is None or cursor == "":
        return 0
    if not isinstance(cursor, str):
        raise JsonRpcError(ERR_INVALID_PARAMS, "cursor must be a string")
    padded = cursor + "=" * ((4 - len(cursor) % 4) % 4)
    try:
        decoded = base64.urlsafe_b64decode(padded.encode("ascii")).decode("ascii")
        offset = int(decoded)
    except Exception as exc:
        raise JsonRpcError(ERR_INVALID_PARAMS, f"Invalid cursor: {cursor!r}") from exc
    if offset < 0:
        raise JsonRpcError(ERR_INVALID_PARAMS, f"Invalid cursor offset: {offset}")
    return offset


def verify_bearer_token(auth_header: str | None, expected_token: str) -> bool:
    """Constant-time validation of an HTTP Authorization: Bearer <token> header."""
    if not expected_token or not auth_header:
        return False
    parts = auth_header.strip().split(" ", 1)
    if len(parts) != 2 or parts[0].lower() != "bearer":
        return False
    provided = parts[1].strip()
    if not provided:
        return False
    return hmac.compare_digest(provided.encode("utf-8"), expected_token.encode("utf-8"))


def is_loopback_ip(ip_str: str) -> bool:
    """Return True if the remote client address is loopback (127.0.0.0/8 or ::1)."""
    if not ip_str:
        return False
    cleaned = ip_str.strip()
    if cleaned.startswith("::ffff:"):
        cleaned = cleaned[7:]
    try:
        return ipaddress.ip_address(cleaned).is_loopback
    except ValueError:
        return cleaned.lower() == "localhost"


def _strip_host_port(host_value: str) -> str:
    value = host_value.strip().lower()
    if value.startswith("["):
        end = value.find("]")
        return value[1:end] if end != -1 else value
    if value.count(":") == 1:
        return value.split(":", 1)[0]
    return value


def validate_host_header(
    host_header: str | None,
    bound_host: str,
    bound_port: int,
    lan_enabled: bool,
) -> bool:
    """Validate Host header to prevent DNS rebinding attacks."""
    if not host_header:
        return False
    hostname = _strip_host_port(host_header)
    if not hostname:
        return False
    if lan_enabled:
        # In LAN mode accept loopback, IP literals, .local, or standard HTTPS tunnel hosts.
        if hostname in {"localhost", "127.0.0.1", "::1"}:
            return True
        if bound_host not in {"0.0.0.0", "::"} and hostname == _strip_host_port(bound_host):
            return True
        try:
            ipaddress.ip_address(hostname)
            return True
        except ValueError:
            tunnel_suffixes = (
                ".local",
                ".trycloudflare.com",
                ".ngrok-free.app",
                ".ngrok-free.dev",
                ".ngrok.io",
                ".ts.net",
                ".loca.lt",
            )
            return hostname.endswith(tunnel_suffixes)
    # Loopback-only mode: strictly require loopback hostnames/IPs.
    allowed = {"127.0.0.1", "localhost", "::1"}
    if bound_host:
        allowed.add(_strip_host_port(bound_host))
    return hostname in allowed


def validate_origin_header(
    origin_header: str | None,
    allowed_origins: list[str],
    lan_enabled: bool,
) -> bool:
    """Validate Origin header for cross-origin browser/DNS-rebinding protection."""
    if not origin_header:
        # Non-browser MCP clients normally omit Origin.
        return True
    origin = origin_header.strip()
    if origin in allowed_origins:
        return True
    parsed = urlparse(origin)
    if parsed.scheme not in {"http", "https"} or not parsed.hostname:
        return False
    hostname = parsed.hostname.lower()
    if parsed.scheme == "https" and hostname in {"gemini.google.com", "aistudio.google.com"}:
        return True
    if not lan_enabled and hostname in {"localhost", "127.0.0.1", "::1"}:
        return True
    return False


def redact_secrets(text: str, extra_secrets: list[str] | None = None) -> str:
    """Redact Bearer tokens, API keys, and explicit secrets from log/audit strings."""
    if not text:
        return text
    result = text
    if extra_secrets:
        for secret in extra_secrets:
            if secret and len(secret) >= 4:
                result = result.replace(secret, "[REDACTED]")
    result = _SECRET_PATTERNS[0].sub(r"\1[REDACTED]", result)
    for pattern in _SECRET_PATTERNS[1:]:
        result = pattern.sub("[REDACTED]", result)
    return result


def negotiate_protocol_version(requested: str | None) -> str:
    """Negotiate MCP protocol version, defaulting to latest 2026-07-28."""
    if requested and requested in SUPPORTED_PROTOCOL_VERSIONS:
        return requested
    return LATEST_PROTOCOL_VERSION


def _get_header_ci(headers: dict[str, str], name: str) -> str | None:
    target = name.lower()
    for key, val in headers.items():
        if key.lower() == target:
            return val
    return None


def validate_mcp_headers(
    headers: dict[str, str],
    body_method: str,
    body_params: dict[str, Any] | None,
) -> tuple[str, dict[str, str]]:
    """Validate MCP Streamable HTTP headers against the JSON-RPC body.

    Returns (negotiated_version, response_headers).
    Raises JsonRpcError(ERR_INVALID_REQUEST, http_status=400) on Mcp-Method mismatch.
    """
    req_version = _get_header_ci(headers, "MCP-Protocol-Version")
    version = negotiate_protocol_version(req_version)
    resp_headers: dict[str, str] = {"MCP-Protocol-Version": version}

    mcp_method = _get_header_ci(headers, "Mcp-Method")
    if mcp_method is not None and mcp_method.strip() != "":
        if mcp_method.strip() != body_method:
            raise JsonRpcError(
                ERR_INVALID_REQUEST,
                f"Mcp-Method header {mcp_method!r} does not match body method {body_method!r}",
                http_status=400,
            )

    mcp_name = _get_header_ci(headers, "Mcp-Name")
    if mcp_name is not None and mcp_name.strip() != "" and isinstance(body_params, dict):
        expected_name = None
        if body_method == "tools/call":
            expected_name = body_params.get("name")
        elif body_method == "resources/read":
            expected_name = body_params.get("uri")
        elif body_method == "prompts/get":
            expected_name = body_params.get("name")
        if expected_name is not None and mcp_name.strip() != str(expected_name):
            raise JsonRpcError(
                ERR_INVALID_REQUEST,
                f"Mcp-Name header {mcp_name!r} does not match target {expected_name!r}",
                http_status=400,
            )

    # 2026-07-28 is stateless and ignores Mcp-Session-Id; 2025-x echoes it if provided.
    if version in LEGACY_SESSION_VERSIONS:
        session_id = _get_header_ci(headers, "Mcp-Session-Id")
        if session_id:
            resp_headers["Mcp-Session-Id"] = session_id

    return version, resp_headers


ToolListProvider = Callable[[dict[str, Any]], dict[str, Any]]
ToolCallHandler = Callable[[str, dict[str, Any]], dict[str, Any]]
ResourceListProvider = Callable[[], list[dict[str, Any]]]
ResourceReadHandler = Callable[[str], dict[str, Any]]
PromptListProvider = Callable[[], list[dict[str, Any]]]
PromptGetHandler = Callable[[str, dict[str, Any]], dict[str, Any]]


class McpProtocolRouter:
    """Stateless JSON-RPC 2.0 router for MCP 2026-07-28 and 2025-x clients."""

    def __init__(
        self,
        *,
        list_tools: ToolListProvider,
        call_tool: ToolCallHandler,
        list_resources: ResourceListProvider,
        read_resource: ResourceReadHandler,
        list_prompts: PromptListProvider,
        get_prompt: PromptGetHandler,
        server_name: str = SERVER_NAME,
        server_version: str = SERVER_VERSION,
        instructions: str = BLENDER_53_INSTRUCTIONS,
    ) -> None:
        self._list_tools = list_tools
        self._call_tool = call_tool
        self._list_resources = list_resources
        self._read_resource = read_resource
        self._list_prompts = list_prompts
        self._get_prompt = get_prompt
        self._server_name = server_name
        self._server_version = server_version
        self._instructions = instructions

    def handle_request(
        self,
        raw_body: bytes,
        headers: dict[str, str],
    ) -> tuple[int, dict[str, str], dict[str, Any] | None]:
        """Process a raw HTTP POST /mcp body.

        Returns (http_status, extra_headers, json_response_or_none).
        Notifications return (202, headers, None).
        """
        try:
            payload = json.loads(raw_body.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            return (
                400,
                {"MCP-Protocol-Version": LATEST_PROTOCOL_VERSION},
                jsonrpc_error(None, ERR_PARSE, f"Parse error: {exc}"),
            )

        if not isinstance(payload, dict):
            return (
                400,
                {"MCP-Protocol-Version": LATEST_PROTOCOL_VERSION},
                jsonrpc_error(None, ERR_INVALID_REQUEST, "JSON-RPC payload must be an object"),
            )

        req_id = payload.get("id")
        if payload.get("jsonrpc") != "2.0":
            return (
                400,
                {"MCP-Protocol-Version": LATEST_PROTOCOL_VERSION},
                jsonrpc_error(req_id, ERR_INVALID_REQUEST, "Missing or invalid jsonrpc version"),
            )

        method = payload.get("method")
        if not isinstance(method, str) or not method:
            return (
                400,
                {"MCP-Protocol-Version": LATEST_PROTOCOL_VERSION},
                jsonrpc_error(req_id, ERR_INVALID_REQUEST, "Missing or invalid method"),
            )

        params = payload.get("params")
        if params is None:
            params = {}
        elif not isinstance(params, dict):
            return (
                400,
                {"MCP-Protocol-Version": LATEST_PROTOCOL_VERSION},
                jsonrpc_error(req_id, ERR_INVALID_PARAMS, "params must be an object"),
            )

        try:
            header_version, resp_headers = validate_mcp_headers(headers, method, params)
        except JsonRpcError as exc:
            return (
                exc.http_status,
                {"MCP-Protocol-Version": LATEST_PROTOCOL_VERSION},
                jsonrpc_error(req_id, exc.code, exc.message, exc.data),
            )

        is_notification = "id" not in payload
        if method == "notifications/initialized" or (is_notification and method.startswith("notifications/")):
            return (202, resp_headers, None)

        try:
            result = self._dispatch_method(method, params, header_version)
            if method == "initialize" and isinstance(result, dict):
                negotiated = result.get("protocolVersion", header_version)
                resp_headers["MCP-Protocol-Version"] = negotiated
                if negotiated in LEGACY_SESSION_VERSIONS:
                    session_id = _get_header_ci(headers, "Mcp-Session-Id")
                    if session_id:
                        resp_headers["Mcp-Session-Id"] = session_id
                else:
                    resp_headers.pop("Mcp-Session-Id", None)
            if is_notification:
                return (202, resp_headers, None)
            return (200, resp_headers, jsonrpc_result(req_id, result))
        except JsonRpcError as exc:
            return (
                exc.http_status,
                resp_headers,
                jsonrpc_error(req_id, exc.code, exc.message, exc.data),
            )
        except Exception as exc:
            return (
                500,
                resp_headers,
                jsonrpc_error(req_id, ERR_INTERNAL, f"Internal error: {exc}"),
            )

    def _dispatch_method(
        self,
        method: str,
        params: dict[str, Any],
        header_version: str,
    ) -> Any:
        if method == "initialize":
            requested = params.get("protocolVersion") or header_version
            negotiated = negotiate_protocol_version(
                str(requested) if requested is not None else None
            )
            return {
                "protocolVersion": negotiated,
                "capabilities": {
                    "tools": {"listChanged": True},
                    "resources": {"subscribe": False, "listChanged": False},
                    "prompts": {"listChanged": False},
                    "logging": {},
                },
                "serverInfo": {
                    "name": self._server_name,
                    "version": self._server_version,
                },
                "instructions": self._instructions,
            }

        if method == "ping":
            return {}

        if method == "tools/list":
            return self._list_tools(params)

        if method == "tools/call":
            name = params.get("name")
            if not isinstance(name, str) or not name:
                raise JsonRpcError(ERR_INVALID_PARAMS, "tools/call requires non-empty 'name'")
            arguments = params.get("arguments", {})
            if arguments is None:
                arguments = {}
            if not isinstance(arguments, dict):
                raise JsonRpcError(ERR_INVALID_PARAMS, "tools/call 'arguments' must be an object")
            return self._call_tool(name, arguments)

        if method == "resources/list":
            return {"resources": self._list_resources()}

        if method == "resources/read":
            uri = params.get("uri")
            if not isinstance(uri, str) or not uri:
                raise JsonRpcError(ERR_INVALID_PARAMS, "resources/read requires non-empty 'uri'")
            return self._read_resource(uri)

        if method == "prompts/list":
            return {"prompts": self._list_prompts()}

        if method == "prompts/get":
            name = params.get("name")
            if not isinstance(name, str) or not name:
                raise JsonRpcError(ERR_INVALID_PARAMS, "prompts/get requires non-empty 'name'")
            arguments = params.get("arguments", {})
            if arguments is None:
                arguments = {}
            if not isinstance(arguments, dict):
                raise JsonRpcError(ERR_INVALID_PARAMS, "prompts/get 'arguments' must be an object")
            return self._get_prompt(name, arguments)

        raise JsonRpcError(ERR_METHOD_NOT_FOUND, f"Method not found: {method}")
