"""UI control MCP tools forwarding authenticated loopback HTTP calls to Kotlin UiLoopbackBridge."""

from __future__ import annotations

import json
import urllib.error
import urllib.request
from typing import Any

from .config import McpConfig
from .protocol import (
    ERR_UI_BRIDGE_UNAVAILABLE,
    JsonRpcError,
    tool_result_text,
)

VALID_WORKSPACES = (
    "layout",
    "modeling",
    "sculpting",
    "shading",
    "animation",
    "rendering",
    "mcp_ai",
)
VALID_PANELS = ("outliner", "inspector", "ai_agent", "mcp_console", "timeline")
VALID_PLAYBACK_ACTIONS = ("play", "pause", "stop", "step_next", "step_prev")
VALID_SHADING_MODES = ("wireframe", "solid", "material_preview", "rendered")
VALID_THEMES = ("dark_pro", "dark_high_contrast")


def _schema(props: dict[str, Any], required: list[str] | None = None) -> dict[str, Any]:
    return {
        "type": "object",
        "properties": props,
        "required": required or [],
        "additionalProperties": False,
    }


UI_TOOL_DEFINITIONS: list[dict[str, Any]] = [
    {
        "name": "ui_set_workspace",
        "category": "ui",
        "description": "Switch the active Adobe-style tablet workspace tab.",
        "inputSchema": _schema(
            {"workspace": {"type": "string", "enum": list(VALID_WORKSPACES)}},
            required=["workspace"],
        ),
    },
    {
        "name": "ui_toggle_panel",
        "category": "ui",
        "description": "Open, close, or focus a dockable studio panel.",
        "inputSchema": _schema(
            {
                "panel": {"type": "string", "enum": list(VALID_PANELS)},
                "visible": {"type": "boolean"},
                "tab": {"type": "string"},
            },
            required=["panel", "visible"],
        ),
    },
    {
        "name": "ui_set_ai_drawer",
        "category": "ui",
        "description": "Open or close the BYOK AI Agent drawer.",
        "inputSchema": _schema(
            {"visible": {"type": "boolean"}, "prompt_prefill": {"type": "string"}},
            required=["visible"],
        ),
    },
    {
        "name": "ui_select_object",
        "category": "ui",
        "description": "Select the active object in the Android UI and Outliner.",
        "inputSchema": _schema({"object_name": {"type": "string"}}, required=["object_name"]),
    },
    {
        "name": "ui_set_frame",
        "category": "ui",
        "description": "Jump the timeline playhead to a specific frame.",
        "inputSchema": _schema({"frame": {"type": "integer"}}, required=["frame"]),
    },
    {
        "name": "ui_playback_control",
        "category": "ui",
        "description": "Control timeline playback (play, pause, stop, step_next, step_prev).",
        "inputSchema": _schema(
            {"action": {"type": "string", "enum": list(VALID_PLAYBACK_ACTIONS)}},
            required=["action"],
        ),
    },
    {
        "name": "ui_set_shading_mode",
        "category": "ui",
        "description": "Switch the viewport shading mode.",
        "inputSchema": _schema(
            {"shading_mode": {"type": "string", "enum": list(VALID_SHADING_MODES)}},
            required=["shading_mode"],
        ),
    },
    {
        "name": "ui_set_theme",
        "category": "ui",
        "description": "Switch the studio UI theme variant.",
        "inputSchema": _schema(
            {"theme": {"type": "string", "enum": list(VALID_THEMES)}},
            required=["theme"],
        ),
    },
    {
        "name": "ui_get_state",
        "category": "ui",
        "description": "Read the current Android tablet UI state.",
        "inputSchema": _schema({}),
    },
]

_UI_TOOL_NAMES = frozenset(item["name"] for item in UI_TOOL_DEFINITIONS)


def get_ui_tool_definitions() -> list[dict[str, Any]]:
    return list(UI_TOOL_DEFINITIONS)


def _validate_ui_args(action: str, args: dict[str, Any]) -> None:
    if action == "ui_set_workspace":
        ws = args.get("workspace")
        if ws not in VALID_WORKSPACES:
            raise ValueError(f"Invalid workspace {ws!r}. Valid: {list(VALID_WORKSPACES)}")
    elif action == "ui_toggle_panel":
        panel = args.get("panel")
        if panel not in VALID_PANELS:
            raise ValueError(f"Invalid panel {panel!r}. Valid: {list(VALID_PANELS)}")
        if "visible" not in args or not isinstance(args["visible"], bool):
            raise ValueError("visible (boolean) is required")
    elif action == "ui_set_ai_drawer":
        if "visible" not in args or not isinstance(args["visible"], bool):
            raise ValueError("visible (boolean) is required")
    elif action == "ui_select_object":
        if not args.get("object_name"):
            raise ValueError("object_name is required")
    elif action == "ui_set_frame":
        if "frame" not in args or isinstance(args["frame"], bool) or not isinstance(args["frame"], int):
            raise ValueError("frame (integer) is required")
    elif action == "ui_playback_control":
        act = args.get("action")
        if act not in VALID_PLAYBACK_ACTIONS:
            raise ValueError(f"Invalid playback action {act!r}. Valid: {list(VALID_PLAYBACK_ACTIONS)}")
    elif action == "ui_set_shading_mode":
        mode = args.get("shading_mode")
        if mode not in VALID_SHADING_MODES:
            raise ValueError(f"Invalid shading_mode {mode!r}. Valid: {list(VALID_SHADING_MODES)}")
    elif action == "ui_set_theme":
        theme = args.get("theme")
        if theme not in VALID_THEMES:
            raise ValueError(f"Invalid theme {theme!r}. Valid: {list(VALID_THEMES)}")


def post_ui_bridge(
    cfg: McpConfig,
    action: str,
    params: dict[str, Any],
    *,
    timeout_sec: float = 5.0,
) -> dict[str, Any]:
    """Send an authenticated loopback POST to the Kotlin UiLoopbackBridge."""
    if cfg.ui_bridge_port <= 0:
        raise JsonRpcError(
            ERR_UI_BRIDGE_UNAVAILABLE,
            "Kotlin UI loopback bridge is not configured (ui_bridge_port=0).",
            data={"code": "UI_BRIDGE_UNAVAILABLE"},
        )

    url = f"http://127.0.0.1:{cfg.ui_bridge_port}/internal/ui"
    body = json.dumps({"action": action, "params": params}).encode("utf-8")
    headers = {"Content-Type": "application/json"}
    if cfg.ui_bridge_token:
        headers["Authorization"] = f"Bearer {cfg.ui_bridge_token}"

    req = urllib.request.Request(url, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout_sec) as resp:
            raw = resp.read().decode("utf-8")
            return json.loads(raw)
    except urllib.error.HTTPError as exc:
        raw_err = exc.read().decode("utf-8", errors="replace")
        try:
            parsed = json.loads(raw_err)
            if isinstance(parsed, dict) and "ok" in parsed:
                return parsed
        except Exception:
            pass
        raise JsonRpcError(
            ERR_UI_BRIDGE_UNAVAILABLE,
            f"UI bridge returned HTTP {exc.code}: {raw_err}",
            data={"code": "UI_BRIDGE_UNAVAILABLE", "http_status": exc.code},
        ) from exc
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
        raise JsonRpcError(
            ERR_UI_BRIDGE_UNAVAILABLE,
            f"Kotlin UI loopback bridge unavailable at 127.0.0.1:{cfg.ui_bridge_port}: {exc}",
            data={"code": "UI_BRIDGE_UNAVAILABLE"},
        ) from exc


def call_ui_tool(
    name: str,
    arguments: dict[str, Any],
    cfg: McpConfig,
) -> dict[str, Any] | None:
    """Handle a ui_* MCP tool call, or return None if name is not a UI tool."""
    if name not in _UI_TOOL_NAMES:
        return None
    try:
        _validate_ui_args(name, arguments)
    except ValueError as exc:
        return tool_result_text({"error": str(exc), "tool": name}, is_error=True)

    response = post_ui_bridge(cfg, name, arguments)
    if not response.get("ok", False):
        return tool_result_text(
            {"error": response.get("error", {"message": "UI bridge rejected action"}), "tool": name},
            is_error=True,
        )
    return tool_result_text(response.get("result", {}))
