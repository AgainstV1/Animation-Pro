"""Standalone (no Blender / no bpy) mode: the server must run and answer tool calls."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
import urllib.error
import urllib.request
from pathlib import Path

ADDON_ROOT = Path(__file__).resolve().parent.parent
if str(ADDON_ROOT) not in sys.path:
    sys.path.insert(0, str(ADDON_ROOT))

import animation_pro_mcp  # noqa: E402
from animation_pro_mcp.config import McpConfig  # noqa: E402


class StandaloneModeTests(unittest.TestCase):
    """Runs with no `bpy` module installed, the way run_mcp_server.py does."""

    def setUp(self) -> None:
        self._had_bpy = "bpy" in sys.modules
        self._saved_bpy = sys.modules.pop("bpy", None)
        self.tmp = tempfile.TemporaryDirectory()
        self.token = "standalone-token-1234"
        self.cfg = McpConfig(
            host="127.0.0.1",
            port=0,
            bearer_token=self.token,
            output_dir=self.tmp.name,
            dispatch_timeout_sec=2.0,
        )
        self.server = animation_pro_mcp.start_server(self.cfg)
        self.base = f"http://127.0.0.1:{self.server.port}"

    def tearDown(self) -> None:
        animation_pro_mcp.stop_server()
        self.tmp.cleanup()
        if self._had_bpy and self._saved_bpy is not None:
            sys.modules["bpy"] = self._saved_bpy

    def _post(self, payload: dict) -> tuple[int, dict]:
        req = urllib.request.Request(
            self.base + "/mcp",
            data=json.dumps(payload).encode("utf-8"),
            headers={
                "Content-Type": "application/json",
                "Authorization": f"Bearer {self.token}",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as exc:
            return exc.code, json.loads(exc.read().decode("utf-8"))

    def test_without_blender_dispatcher_falls_back_to_direct_mode(self) -> None:
        self.assertFalse(self.server.dispatcher.timer_registered)
        self.assertTrue(self.server.dispatcher.direct_mode)

    def test_tool_call_returns_instead_of_hanging(self) -> None:
        # Before the fix this blocked until the 30s dispatch timeout.
        status, body = self._post(
            {
                "jsonrpc": "2.0",
                "id": 1,
                "method": "tools/call",
                "params": {"name": "python_exec", "arguments": {"code": "print(6 * 7)"}},
            }
        )
        self.assertEqual(status, 200)
        text = body["result"]["content"][0]["text"]
        self.assertIn("42", text)

    def test_bpy_tool_fails_cleanly_without_blender(self) -> None:
        status, body = self._post(
            {
                "jsonrpc": "2.0",
                "id": 2,
                "method": "tools/call",
                "params": {"name": "scene_create_primitive", "arguments": {"type": "cube"}},
            }
        )
        self.assertEqual(status, 200)
        self.assertTrue(body["result"]["isError"])
        self.assertIn("bpy", body["result"]["content"][0]["text"])

    def test_bpy_resource_is_a_jsonrpc_error_not_a_500(self) -> None:
        status, body = self._post(
            {
                "jsonrpc": "2.0",
                "id": 3,
                "method": "resources/read",
                "params": {"uri": "blender://scene/summary"},
            }
        )
        self.assertEqual(status, 200)
        self.assertIn("error", body)
        self.assertIn("bpy", body["error"]["message"])

    def test_tools_list_with_all_bpy_does_not_crash(self) -> None:
        status, body = self._post(
            {"jsonrpc": "2.0", "id": 4, "method": "tools/list", "params": {"include_all_bpy": True}}
        )
        self.assertEqual(status, 200)
        self.assertIn("tools", body["result"])
        self.assertGreater(len(body["result"]["tools"]), 0)


if __name__ == "__main__":
    unittest.main()
