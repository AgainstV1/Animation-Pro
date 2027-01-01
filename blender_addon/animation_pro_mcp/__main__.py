"""Standalone entrypoint: run the Animation Pro MCP server without Blender.

Usage (from the repo root):

    python3 run_mcp_server.py [--host 127.0.0.1] [--port 9876] [--token TOKEN]

or, with ``blender_addon`` on PYTHONPATH:

    python3 -m animation_pro_mcp

Config is loaded exactly as the Blender addon loads it (config file + ANIMATION_PRO_MCP_*
environment variables); the flags above override it. In standalone mode there is no
Blender main thread, so the dispatcher runs every tool call inline (direct mode) and
bpy-dependent tools return a clear error instead of hanging.
"""

from __future__ import annotations

import argparse
import logging
import signal
import sys
import threading

from . import start_server, stop_server
from .config import McpConfig, generate_token, load_config


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="animation_pro_mcp",
        description="Run the Animation Pro MCP (Streamable HTTP) server standalone.",
    )
    parser.add_argument("--host", help="Bind host (default from config, usually 127.0.0.1)")
    parser.add_argument("--port", type=int, help="Bind port (default 9876; 0 = ephemeral)")
    parser.add_argument(
        "--token",
        help="Bearer token clients must send (default: from config/env, else generated)",
    )
    parser.add_argument(
        "--lan",
        action="store_true",
        help="Bind 0.0.0.0 and require the Bearer token from every client",
    )
    parser.add_argument(
        "--trust-loopback",
        action="store_true",
        help="Allow loopback clients without a Bearer token (no LAN)",
    )
    parser.add_argument(
        "--python-exec-mode",
        choices=["enabled_with_audit", "confirm", "disabled"],
        help="Policy for the python_exec tool",
    )
    parser.add_argument("--output-dir", help="Directory for renders, exports and catalogs")
    parser.add_argument(
        "--config",
        help="Path to animation_pro_mcp_config.json (default: env/cwd lookup)",
    )
    parser.add_argument(
        "--verbose", "-v", action="store_true", help="Enable debug logging"
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    args = _build_parser().parse_args(argv)
    logging.basicConfig(
        level=logging.DEBUG if args.verbose else logging.INFO,
        format="[%(levelname)s] %(name)s: %(message)s",
    )

    cfg = load_config(args.config)
    if args.host:
        cfg.host = args.host
    if args.port is not None:
        cfg.port = args.port
    if args.token:
        cfg.bearer_token = args.token
    if args.lan:
        cfg.lan_enabled = True
    if args.trust_loopback:
        cfg.trust_loopback = True
    if args.python_exec_mode:
        cfg.python_exec_mode = args.python_exec_mode
    if args.output_dir:
        cfg.output_dir = args.output_dir
    if not cfg.bearer_token and not cfg.effective_trust_loopback:
        cfg.bearer_token = generate_token(32)
    cfg.validate()

    server = start_server(cfg)
    host, port = server.host, server.port
    base = f"http://{host}:{port}"
    print(f"[animation_pro_mcp] MCP endpoint : {base}/mcp", flush=True)
    print(f"[animation_pro_mcp] Health       : {base}/health", flush=True)
    print(f"[animation_pro_mcp] Discovery    : {base}/discovery", flush=True)
    if cfg.effective_trust_loopback:
        print("[animation_pro_mcp] Auth         : loopback trusted (no token)", flush=True)
    else:
        print(f"[animation_pro_mcp] Bearer token : {cfg.bearer_token}", flush=True)
    print("[animation_pro_mcp] Press Ctrl+C to stop.", flush=True)

    stop = threading.Event()

    def _handle_signal(_signum: int, _frame: object) -> None:
        stop.set()

    signal.signal(signal.SIGINT, _handle_signal)
    signal.signal(signal.SIGTERM, _handle_signal)
    try:
        while not stop.is_set():
            stop.wait(0.5)
    finally:
        stop_server()
        print("[animation_pro_mcp] Stopped.", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
