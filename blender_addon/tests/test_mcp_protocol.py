"""Live HTTP protocol compliance tests for the Animation Pro MCP 2026-07-28 server."""

from __future__ import annotations

import http.server
import json
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path

ADDON_ROOT = Path(__file__).resolve().parent.parent
if str(ADDON_ROOT) not in sys.path:
    sys.path.insert(0, str(ADDON_ROOT))

from animation_pro_mcp.config import McpConfig, load_config, save_config_atomic
from animation_pro_mcp.dispatcher import MainThreadDispatcher
from animation_pro_mcp.protocol import (
    ERR_INVALID_REQUEST,
    ERR_METHOD_NOT_FOUND,
    ERR_PARSE,
    ERR_PYTHON_EXEC_DISABLED,
    ERR_UI_BRIDGE_UNAVAILABLE,
    LATEST_PROTOCOL_VERSION,
)
from animation_pro_mcp.server import McpHttpServer
from tests.mock_bpy import MockBpyEnvironment


class _MockKotlinBridge:
    """Minimal loopback HTTP mock standing in for Kotlin UiLoopbackBridge."""

    def __init__(self, token: str) -> None:
        self.token = token
        self.received: list[dict] = []
        bridge = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, format: str, *args) -> None:  # noqa: A002
                pass

            def do_POST(self) -> None:  # noqa: N802
                if self.path != "/internal/ui":
                    self.send_response(404)
                    self.end_headers()
                    return
                auth = self.headers.get("Authorization", "")
                if auth != f"Bearer {bridge.token}":
                    self.send_response(401)
                    self.end_headers()
                    return
                length = int(self.headers.get("Content-Length", "0"))
                payload = json.loads(self.rfile.read(length).decode("utf-8"))
                bridge.received.append(payload)
                resp = json.dumps(
                    {
                        "ok": True,
                        "result": {
                            "action": payload.get("action"),
                            "params": payload.get("params"),
                            "workspace": payload.get("params", {}).get("workspace", "layout"),
                        },
                    }
                ).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(resp)))
                self.end_headers()
                self.wfile.write(resp)

        self.httpd = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.port = int(self.httpd.server_address[1])
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)

    def start(self) -> None:
        self.thread.start()

    def stop(self) -> None:
        self.httpd.shutdown()
        self.httpd.server_close()
        self.thread.join(timeout=2.0)


class McpProtocolTests(unittest.TestCase):
    def setUp(self) -> None:
        self.env = MockBpyEnvironment()
        self.env.install()
        self.tmp = tempfile.TemporaryDirectory()
        self.token = "secret-bearer-token-value-12345"
        self.cfg = McpConfig(
            host="127.0.0.1",
            port=0,
            bearer_token=self.token,
            output_dir=self.tmp.name,
            ui_bridge_port=1,  # closed port initially -> UI_BRIDGE_UNAVAILABLE
            ui_bridge_token="ephemeral-ui-token",
        )
        self.dispatcher = MainThreadDispatcher(direct_mode=True)
        self.server = McpHttpServer(self.cfg, dispatcher=self.dispatcher)
        self.server.start()
        self.base_url = f"http://127.0.0.1:{self.server.port}"

    def tearDown(self) -> None:
        self.server.stop()
        self.tmp.cleanup()
        self.env.uninstall()

    def _request(
        self,
        method: str,
        path: str,
        body: bytes | dict | None = None,
        headers: dict[str, str] | None = None,
        auth: bool = True,
    ) -> tuple[int, dict[str, str], bytes]:
        hdrs = dict(headers or {})
        if auth and "Authorization" not in hdrs:
            hdrs["Authorization"] = f"Bearer {self.token}"
        data: bytes | None
        if isinstance(body, dict):
            data = json.dumps(body).encode("utf-8")
            hdrs.setdefault("Content-Type", "application/json")
        else:
            data = body
        req = urllib.request.Request(f"{self.base_url}{path}", data=data, headers=hdrs, method=method)
        try:
            with urllib.request.urlopen(req, timeout=5.0) as resp:
                return resp.status, dict(resp.headers), resp.read()
        except urllib.error.HTTPError as exc:
            return exc.code, dict(exc.headers), exc.read()

    def _rpc(self, method: str, params: dict | None = None, req_id: int = 1, extra_headers: dict | None = None) -> tuple[int, dict, dict | None]:
        body: dict = {"jsonrpc": "2.0", "method": method}
        if req_id is not None:
            body["id"] = req_id
        if params is not None:
            body["params"] = params
        hdrs = {"MCP-Protocol-Version": LATEST_PROTOCOL_VERSION, **(extra_headers or {})}
        status, resp_hdrs, raw = self._request("POST", "/mcp", body=body, headers=hdrs)
        parsed = json.loads(raw.decode("utf-8")) if raw else None
        return status, resp_hdrs, parsed

    def test_config_save_and_load_atomic(self) -> None:
        cfg_path = Path(self.tmp.name) / "animation_pro_mcp_config.json"
        save_config_atomic(self.cfg, cfg_path)
        loaded = load_config(cfg_path)
        self.assertEqual(loaded.bearer_token, self.token)
        self.assertEqual(loaded.output_dir, self.tmp.name)

    def test_health_and_discovery_public_on_loopback(self) -> None:
        status, _, raw = self._request("GET", "/health", auth=False)
        self.assertEqual(status, 200)
        data = json.loads(raw.decode("utf-8"))
        self.assertEqual(data["status"], "ok")
        self.assertEqual(data["blender"], "5.3.1")
        self.assertEqual(data["mcp_version"], "2026-07-28")

        status, _, raw = self._request("GET", "/discovery", auth=False)
        self.assertEqual(status, 200)
        card = json.loads(raw.decode("utf-8"))
        self.assertIn("2026-07-28", card["protocolVersions"])
        self.assertGreater(card["toolCounts"]["curated"], 25)
        self.assertGreater(card["toolCounts"]["bpyOperators"], 10)

    def test_get_and_delete_mcp_return_405(self) -> None:
        st_get, hdr_get, _ = self._request("GET", "/mcp")
        self.assertEqual(st_get, 405)
        self.assertEqual(hdr_get.get("Allow"), "POST")

        st_del, hdr_del, _ = self._request("DELETE", "/mcp")
        self.assertEqual(st_del, 405)
        self.assertEqual(hdr_del.get("Allow"), "POST")

    def test_auth_required_and_bad_content_type_and_bad_origin(self) -> None:
        st, hdrs, _ = self._request(
            "POST", "/mcp", body={"jsonrpc": "2.0", "id": 1, "method": "ping"}, auth=False
        )
        self.assertEqual(st, 401)
        challenge = hdrs.get("WWW-Authenticate", "")
        self.assertTrue(challenge.startswith("Bearer"))
        self.assertIn("resource_metadata=", challenge)
        self.assertIn("/.well-known/oauth-protected-resource", challenge)

        st, _, _ = self._request(
            "POST", "/mcp", body=b"hello", headers={"Content-Type": "text/plain"}
        )
        self.assertEqual(st, 415)

        st, _, _ = self._request(
            "POST",
            "/mcp",
            body={"jsonrpc": "2.0", "id": 1, "method": "ping"},
            headers={"Origin": "https://evil.example.com"},
        )
        self.assertEqual(st, 403)

    def test_initialize_2026_vs_2025_and_notifications_and_ping(self) -> None:
        st, hdrs, body = self._rpc(
            "initialize",
            {"protocolVersion": "2026-07-28"},
            extra_headers={"Mcp-Session-Id": "should-be-ignored"},
        )
        self.assertEqual(st, 200)
        self.assertEqual(body["result"]["protocolVersion"], "2026-07-28")
        self.assertNotIn("Mcp-Session-Id", hdrs)

        st, hdrs, body = self._rpc(
            "initialize",
            {"protocolVersion": "2025-11-25"},
            extra_headers={"MCP-Protocol-Version": "2025-11-25", "Mcp-Session-Id": "sess-42"},
        )
        self.assertEqual(st, 200)
        self.assertEqual(body["result"]["protocolVersion"], "2025-11-25")
        self.assertEqual(hdrs.get("Mcp-Session-Id"), "sess-42")

        st, _, body = self._rpc("notifications/initialized", req_id=None)
        self.assertEqual(st, 202)
        self.assertIsNone(body)

        st, _, body = self._rpc("ping")
        self.assertEqual(st, 200)
        self.assertEqual(body["result"], {})

    def test_jsonrpc_error_codes(self) -> None:
        # Malformed JSON -> -32700
        st, _, raw = self._request(
            "POST", "/mcp", body=b"{not json", headers={"Content-Type": "application/json"}
        )
        self.assertEqual(st, 400)
        self.assertEqual(json.loads(raw)["error"]["code"], ERR_PARSE)

        # Mcp-Method header mismatch -> -32600
        st, _, body = self._rpc("ping", extra_headers={"Mcp-Method": "tools/list"})
        self.assertEqual(st, 400)
        self.assertEqual(body["error"]["code"], ERR_INVALID_REQUEST)

        # Unknown method -> -32601
        st, _, body = self._rpc("does/not/exist")
        self.assertEqual(st, 200)
        self.assertEqual(body["error"]["code"], ERR_METHOD_NOT_FOUND)

    def test_tools_list_pagination_and_include_all_bpy(self) -> None:
        st, _, body = self._rpc("tools/list", {"limit": 10})
        self.assertEqual(st, 200)
        res = body["result"]
        self.assertEqual(len(res["tools"]), 10)
        self.assertIn("nextCursor", res)

        st2, _, body2 = self._rpc("tools/list", {"limit": 10, "cursor": res["nextCursor"]})
        self.assertEqual(st2, 200)
        names1 = {t["name"] for t in res["tools"]}
        names2 = {t["name"] for t in body2["result"]["tools"]}
        self.assertTrue(names1.isdisjoint(names2))

        st_all, _, body_all = self._rpc("tools/list", {"include_all_bpy": True, "limit": 200})
        self.assertEqual(st_all, 200)
        all_names = [t["name"] for t in body_all["result"]["tools"]]
        self.assertTrue(any(n.startswith("bpy_op__mesh__") for n in all_names))

    def test_resources_and_prompts(self) -> None:
        st, _, body = self._rpc("resources/list")
        self.assertEqual(st, 200)
        uris = {r["uri"] for r in body["result"]["resources"]}
        self.assertIn("blender://scene/summary", uris)
        self.assertIn("blender://catalog/operators", uris)
        self.assertIn("app://audit/python_exec", uris)

        st, _, read_body = self._rpc("resources/read", {"uri": "blender://scene/summary"})
        self.assertEqual(st, 200)
        summary = json.loads(read_body["result"]["contents"][0]["text"])
        self.assertEqual(summary["engine"], "BLENDER_EEVEE")

        st, _, prompts_body = self._rpc("prompts/list")
        self.assertEqual(st, 200)
        prompt_names = {p["name"] for p in prompts_body["result"]["prompts"]}
        self.assertEqual(len(prompt_names), 6)
        self.assertIn("turntable_showcase", prompt_names)

        st, _, p_get = self._rpc("prompts/get", {"name": "turntable_showcase", "arguments": {"subject": "watch", "frames": 90}})
        self.assertEqual(st, 200)
        msg_text = p_get["result"]["messages"][0]["content"]["text"]
        self.assertIn("watch", msg_text)
        self.assertIn("BLENDER_EEVEE", msg_text)

    def test_ui_bridge_unavailable_and_mock_bridge_ok(self) -> None:
        st, _, body = self._rpc("tools/call", {"name": "ui_set_workspace", "arguments": {"workspace": "animation"}})
        self.assertEqual(body["error"]["code"], ERR_UI_BRIDGE_UNAVAILABLE)

        bridge = _MockKotlinBridge(self.cfg.ui_bridge_token)
        bridge.start()
        try:
            self.cfg.ui_bridge_port = bridge.port
            st, _, body = self._rpc(
                "tools/call",
                {"name": "ui_set_workspace", "arguments": {"workspace": "animation"}},
                extra_headers={"Mcp-Name": "ui_set_workspace"},
            )
            self.assertEqual(st, 200)
            self.assertFalse(body["result"]["isError"])
            self.assertEqual(bridge.received[0]["action"], "ui_set_workspace")
            self.assertEqual(bridge.received[0]["params"]["workspace"], "animation")
        finally:
            bridge.stop()

    def test_python_exec_audit_and_disabled_mode(self) -> None:
        st, _, body = self._rpc(
            "tools/call",
            {"name": "python_exec", "arguments": {"code": "print('hi')\n2 + 3"}},
        )
        self.assertEqual(st, 200)
        self.assertFalse(body["result"]["isError"])
        data = body["result"]["structuredContent"]
        self.assertEqual(data["stdout"].strip(), "hi")
        self.assertEqual(data["result_repr"], "5")

        st, _, res = self._rpc("resources/read", {"uri": "app://audit/python_exec"})
        self.assertEqual(st, 200)
        entries = json.loads(res["result"]["contents"][0]["text"])["entries"]
        self.assertEqual(len(entries), 1)
        self.assertTrue(entries[0]["ok"])

        # Now disable python_exec -> -32002
        self.cfg.python_exec_mode = "disabled"
        st, _, err_body = self._rpc(
            "tools/call",
            {"name": "python_exec", "arguments": {"code": "1 + 1"}},
        )
        self.assertEqual(err_body["error"]["code"], ERR_PYTHON_EXEC_DISABLED)

        # Verify traffic log recorded requests and never leaks bearer token
        log_dump = json.dumps(self.server.get_traffic_log())
        self.assertNotIn(self.token, log_dump)


if __name__ == "__main__":
    unittest.main()
