"""Concurrency, queue-overflow, timeout, and timer-pump tests for MainThreadDispatcher."""

from __future__ import annotations

import concurrent.futures
import json
import sys
import threading
import time
import unittest
import urllib.request
from pathlib import Path

ADDON_ROOT = Path(__file__).resolve().parent.parent
if str(ADDON_ROOT) not in sys.path:
    sys.path.insert(0, str(ADDON_ROOT))

from animation_pro_mcp.config import McpConfig
from animation_pro_mcp.dispatcher import (
    ACTIVE_INTERVAL_SEC,
    IDLE_INTERVAL_SEC,
    DispatchTimeoutError,
    MainThreadDispatcher,
    QueueFullError,
)
from animation_pro_mcp.protocol import ERR_INTERNAL
from animation_pro_mcp.server import McpHttpServer
from tests.mock_bpy import MockBpyEnvironment


class DispatcherTests(unittest.TestCase):
    def setUp(self) -> None:
        self.env = MockBpyEnvironment()
        self.env.install()

    def tearDown(self) -> None:
        self.env.uninstall()

    def test_16_parallel_http_calls_serialized_on_main_thread(self) -> None:
        cfg = McpConfig(
            host="127.0.0.1",
            port=0,
            bearer_token="test-token-1234",
            max_queue_size=64,
            dispatch_timeout_sec=5.0,
        )
        dispatcher = MainThreadDispatcher(max_queue_size=64, default_timeout_sec=5.0)
        server = McpHttpServer(cfg, dispatcher=dispatcher)
        server.start()

        stop_pump = threading.Event()
        pump_thread_id: list[int] = []

        def _pump_loop() -> None:
            pump_thread_id.append(threading.get_ident())
            while not stop_pump.is_set():
                dispatcher.pump_once(max_items=8)
                time.sleep(0.005)

        pumper = threading.Thread(target=_pump_loop, daemon=True)
        pumper.start()

        try:
            url = f"http://127.0.0.1:{server.port}/mcp"

            def _call(idx: int) -> dict:
                payload = {
                    "jsonrpc": "2.0",
                    "id": idx,
                    "method": "tools/call",
                    "params": {
                        "name": "scene_create_primitive",
                        "arguments": {"type": "cube", "name": f"Cube_{idx}", "location": [idx, 0, 0]},
                    },
                }
                req = urllib.request.Request(
                    url,
                    data=json.dumps(payload).encode("utf-8"),
                    headers={
                        "Content-Type": "application/json",
                        "Authorization": f"Bearer {cfg.bearer_token}",
                        "MCP-Protocol-Version": "2026-07-28",
                    },
                    method="POST",
                )
                with urllib.request.urlopen(req, timeout=5.0) as resp:
                    return json.loads(resp.read().decode("utf-8"))

            with concurrent.futures.ThreadPoolExecutor(max_workers=16) as pool:
                results = list(pool.map(_call, range(16)))

            self.assertEqual(len(results), 16)
            for res in results:
                self.assertIn("result", res)
                self.assertFalse(res["result"]["isError"])
            self.assertEqual(len(self.env.data.objects), 16)
            self.assertEqual(len(self.env.undo_log), 16)
        finally:
            stop_pump.set()
            pumper.join(timeout=2.0)
            server.stop()

    def test_queue_overflow_raises_internal_error_code(self) -> None:
        dispatcher = MainThreadDispatcher(max_queue_size=2, default_timeout_sec=1.0)
        errors: list[BaseException] = []
        lock = threading.Lock()

        def _submit_one() -> None:
            try:
                dispatcher.submit(lambda: 42, timeout=0.5, label="fill")
            except BaseException as exc:
                with lock:
                    errors.append(exc)

        threads = [threading.Thread(target=_submit_one) for _ in range(5)]
        for t in threads:
            t.start()
        time.sleep(0.1)
        # Drain queued items after letting overflow happen
        dispatcher.pump_once(max_items=8)
        for t in threads:
            t.join(timeout=2.0)

        overflow_errors = [e for e in errors if isinstance(e, QueueFullError)]
        self.assertGreaterEqual(len(overflow_errors), 1)
        self.assertEqual(overflow_errors[0].code, ERR_INTERNAL)
        self.assertEqual(overflow_errors[0].data["code"], "queue_full")

    def test_dispatch_timeout_raises_error(self) -> None:
        dispatcher = MainThreadDispatcher(max_queue_size=8, default_timeout_sec=0.1)
        with self.assertRaises(DispatchTimeoutError) as ctx:
            dispatcher.submit(lambda: 123, timeout=0.05, label="never_pumped")
        self.assertEqual(ctx.exception.code, ERR_INTERNAL)
        self.assertEqual(ctx.exception.data["code"], "dispatch_timeout")

    def test_timer_registration_and_adaptive_interval(self) -> None:
        dispatcher = MainThreadDispatcher(max_queue_size=8, default_timeout_sec=1.0)
        self.assertTrue(dispatcher.start_timer())
        self.assertEqual(len(self.env.timers.registered), 1)
        timer_cb = next(iter(self.env.timers.registered.keys()))
        # Idle returns 0.050s
        self.assertEqual(timer_cb(), IDLE_INTERVAL_SEC)
        # Queue an item -> active returns 0.016s
        fut_thread = threading.Thread(
            target=lambda: dispatcher.submit(lambda: "ok", timeout=1.0),
            daemon=True,
        )
        fut_thread.start()
        time.sleep(0.05)
        self.assertEqual(timer_cb(), ACTIVE_INTERVAL_SEC)
        fut_thread.join(timeout=1.0)
        dispatcher.stop_timer()
        self.assertEqual(len(self.env.timers.registered), 0)


if __name__ == "__main__":
    unittest.main()
