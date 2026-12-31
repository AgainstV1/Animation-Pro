"""Animation Pro Embedded MCP Server Addon for Blender 5.3.1 (pure Python 3 stdlib)."""

from __future__ import annotations

import logging
import os
from pathlib import Path
from typing import Any

from .config import DEFAULT_CONFIG_FILENAME, McpConfig, load_config
from .dispatcher import MainThreadDispatcher
from .server import McpHttpServer

bl_info = {
    "name": "Animation Pro MCP Server",
    "author": "Animation Pro Team",
    "version": (1, 0, 0),
    "blender": (5, 3, 1),
    "location": "In-App Background Service (HTTP /mcp)",
    "description": "Embedded MCP 2026-07-28 Streamable HTTP server exposing all Blender 5.3.1 tools.",
    "category": "System",
}

logger = logging.getLogger("animation_pro_mcp")

_server: McpHttpServer | None = None
_dispatcher: MainThreadDispatcher | None = None


def _resolve_blender_config_path() -> Path | None:
    env_path = os.environ.get("ANIMATION_PRO_MCP_CONFIG")
    if env_path:
        return Path(env_path)
    try:
        import bpy  # type: ignore[import-not-found]

        user_resource = Path(bpy.utils.user_resource("CONFIG"))
        candidate = user_resource / DEFAULT_CONFIG_FILENAME
        if candidate.is_file():
            return candidate
        # Android filesDir parent fallback
        parent_candidate = user_resource.parent / DEFAULT_CONFIG_FILENAME
        if parent_candidate.is_file():
            return parent_candidate
    except Exception:
        pass
    return None


def get_server() -> McpHttpServer | None:
    """Return the currently active McpHttpServer instance, if started."""
    return _server


def start_server(config: McpConfig | None = None) -> McpHttpServer:
    """Start the embedded MCP server and Blender main-thread timer pump."""
    global _server, _dispatcher
    if _server is not None and _server.is_running:
        return _server

    cfg = config if config is not None else load_config(_resolve_blender_config_path())
    _dispatcher = MainThreadDispatcher(
        max_queue_size=cfg.max_queue_size,
        default_timeout_sec=cfg.dispatch_timeout_sec,
    )
    _dispatcher.start_timer()
    _server = McpHttpServer(cfg, dispatcher=_dispatcher)
    host, port = _server.start()
    logger.info("Animation Pro MCP server listening on http://%s:%d/mcp", host, port)
    return _server


def stop_server() -> None:
    """Stop the embedded MCP server and unregister the timer pump."""
    global _server, _dispatcher
    if _server is not None:
        _server.stop()
        _server = None
    if _dispatcher is not None:
        _dispatcher.stop_timer()
        _dispatcher = None


def register() -> None:
    """Blender addon entrypoint: auto-start the in-app MCP server."""
    if os.environ.get("ANIMATION_PRO_MCP_AUTOSTART", "1") == "0":
        return
    try:
        start_server()
    except Exception as exc:
        logger.exception("Failed to start Animation Pro MCP server: %s", exc)


def unregister() -> None:
    """Blender addon teardown: cleanly shut down server and timers."""
    stop_server()


__all__ = [
    "bl_info",
    "McpConfig",
    "MainThreadDispatcher",
    "McpHttpServer",
    "get_server",
    "start_server",
    "stop_server",
    "register",
    "unregister",
]
