"""Sandboxed-policy python_exec tool with mode enforcement and 200-entry audit log."""

from __future__ import annotations

import ast
import collections
import contextlib
import hashlib
import io
import threading
import time
import traceback
from typing import Any

from .config import McpConfig
from .protocol import (
    ERR_PYTHON_EXEC_DISABLED,
    JsonRpcError,
    redact_secrets,
    tool_result_text,
)

AUDIT_MAX_ENTRIES = 200
MAX_PREVIEW_CHARS = 1000
DEFAULT_TIMEOUT_SEC = 30.0
MAX_TIMEOUT_SEC = 120.0

PYTHON_EXEC_TOOL_DEFINITION: dict[str, Any] = {
    "name": "python_exec",
    "category": "python",
    "description": (
        "Execute Python 3.13 code inside the Blender bpy namespace with stdout/stderr capture "
        "and audit logging. Returns error code -32002 if disabled in MCP security settings."
    ),
    "inputSchema": {
        "type": "object",
        "properties": {
            "code": {"type": "string"},
            "timeout_sec": {"type": "number", "minimum": 0.1, "maximum": MAX_TIMEOUT_SEC},
            "push_undo": {"type": "boolean"},
            "caller": {"type": "string"},
        },
        "required": ["code"],
        "additionalProperties": False,
    },
}


class PythonExecManager:
    """Executes Python code on Blender's main thread and records a ring-buffer audit log."""

    def __init__(self, config: McpConfig) -> None:
        self._config = config
        self._audit: collections.deque[dict[str, Any]] = collections.deque(maxlen=AUDIT_MAX_ENTRIES)
        self._lock = threading.Lock()

    def get_tool_definitions(self) -> list[dict[str, Any]]:
        return [PYTHON_EXEC_TOOL_DEFINITION]

    def get_audit_log(self) -> list[dict[str, Any]]:
        with self._lock:
            return list(self._audit)

    def _record_audit(self, entry: dict[str, Any]) -> None:
        with self._lock:
            self._audit.append(entry)

    def execute(
        self,
        arguments: dict[str, Any],
        dispatcher: Any,
        *,
        caller: str = "external",
    ) -> dict[str, Any]:
        if self._config.python_exec_mode == "disabled":
            raise JsonRpcError(
                ERR_PYTHON_EXEC_DISABLED,
                "python_exec is disabled in Animation Pro MCP security settings.",
                data={"code": "PYTHON_EXEC_DISABLED"},
            )

        code = arguments.get("code")
        if not isinstance(code, str) or not code.strip():
            return tool_result_text({"error": "code must be a non-empty string"}, is_error=True)

        timeout_sec = float(arguments.get("timeout_sec", DEFAULT_TIMEOUT_SEC))
        timeout_sec = max(0.1, min(timeout_sec, MAX_TIMEOUT_SEC))
        push_undo = bool(arguments.get("push_undo", True))
        eff_caller = str(arguments.get("caller") or caller)
        code_hash = hashlib.sha256(code.encode("utf-8")).hexdigest()

        started = time.monotonic()
        stdout_buf = io.StringIO()
        stderr_buf = io.StringIO()

        def _run() -> dict[str, Any]:
            namespace: dict[str, Any] = {"__name__": "__animation_pro_mcp__"}
            try:
                import bpy  # type: ignore[import-not-found]

                namespace["bpy"] = bpy
            except ImportError:
                pass
            try:
                from bpy_extras import anim_utils  # type: ignore[import-not-found]

                namespace["anim_utils"] = anim_utils
            except ImportError:
                pass

            tree = ast.parse(code, filename="<mcp_python_exec>", mode="exec")
            last_expr_code = None
            if tree.body and isinstance(tree.body[-1], ast.Expr):
                last_expr = tree.body.pop()
                last_expr_code = compile(
                    ast.Expression(last_expr.value), "<mcp_python_exec>", "eval"
                )
            body_code = compile(tree, "<mcp_python_exec>", "exec")

            result_value = None
            with contextlib.redirect_stdout(stdout_buf), contextlib.redirect_stderr(stderr_buf):
                exec(body_code, namespace, namespace)  # noqa: S102
                if last_expr_code is not None:
                    result_value = eval(last_expr_code, namespace, namespace)  # noqa: S307
                elif "result" in namespace:
                    result_value = namespace["result"]

            return {
                "stdout": stdout_buf.getvalue(),
                "stderr": stderr_buf.getvalue(),
                "result_repr": repr(result_value) if result_value is not None else None,
            }

        secrets_to_redact = [self._config.bearer_token, self._config.ui_bridge_token]
        try:
            res = dispatcher.submit(
                _run,
                timeout=timeout_sec,
                label="python_exec",
                push_undo=push_undo,
            )
            duration_ms = round((time.monotonic() - started) * 1000.0, 2)
            res["duration_ms"] = duration_ms
            self._record_audit(
                {
                    "timestamp": time.time(),
                    "code_sha256": code_hash,
                    "caller": eff_caller,
                    "duration_ms": duration_ms,
                    "ok": True,
                    "stdout_preview": redact_secrets(res["stdout"][:MAX_PREVIEW_CHARS], secrets_to_redact),
                    "stderr_preview": redact_secrets(res["stderr"][:MAX_PREVIEW_CHARS], secrets_to_redact),
                    "error": None,
                }
            )
            return tool_result_text(res)
        except JsonRpcError:
            duration_ms = round((time.monotonic() - started) * 1000.0, 2)
            self._record_audit(
                {
                    "timestamp": time.time(),
                    "code_sha256": code_hash,
                    "caller": eff_caller,
                    "duration_ms": duration_ms,
                    "ok": False,
                    "stdout_preview": redact_secrets(stdout_buf.getvalue()[:MAX_PREVIEW_CHARS], secrets_to_redact),
                    "stderr_preview": redact_secrets(stderr_buf.getvalue()[:MAX_PREVIEW_CHARS], secrets_to_redact),
                    "error": "dispatch_error",
                }
            )
            raise
        except Exception as exc:
            duration_ms = round((time.monotonic() - started) * 1000.0, 2)
            tb = redact_secrets(traceback.format_exc(), secrets_to_redact)
            self._record_audit(
                {
                    "timestamp": time.time(),
                    "code_sha256": code_hash,
                    "caller": eff_caller,
                    "duration_ms": duration_ms,
                    "ok": False,
                    "stdout_preview": redact_secrets(stdout_buf.getvalue()[:MAX_PREVIEW_CHARS], secrets_to_redact),
                    "stderr_preview": redact_secrets(stderr_buf.getvalue()[:MAX_PREVIEW_CHARS], secrets_to_redact),
                    "error": redact_secrets(f"{type(exc).__name__}: {exc}", secrets_to_redact),
                }
            )
            return tool_result_text(
                {
                    "stdout": stdout_buf.getvalue(),
                    "stderr": stderr_buf.getvalue(),
                    "error": f"{type(exc).__name__}: {exc}",
                    "traceback": tb,
                    "duration_ms": duration_ms,
                },
                is_error=True,
            )
