#!/usr/bin/env python3
"""Run the Animation Pro MCP server standalone (no Blender, no Android).

    python3 run_mcp_server.py --port 9876 --token my-secret
    python3 run_mcp_server.py --help

It serves the same Streamable HTTP endpoint (POST /mcp) the in-app server exposes,
using the same config file / ANIMATION_PRO_MCP_* env vars.
"""

from __future__ import annotations

import os
import sys

_REPO_ROOT = os.path.dirname(os.path.abspath(__file__))
_ADDON_DIR = os.path.join(_REPO_ROOT, "blender_addon")
if _ADDON_DIR not in sys.path:
    sys.path.insert(0, _ADDON_DIR)

from animation_pro_mcp.__main__ import main  # noqa: E402

if __name__ == "__main__":
    sys.exit(main())
