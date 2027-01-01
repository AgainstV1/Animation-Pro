"""Thread-safe main-thread dispatcher for Blender bpy calls."""

from __future__ import annotations

import concurrent.futures
import logging
import queue
import threading
import time
from dataclasses import dataclass, field
from typing import Any, Callable

from .protocol import ERR_INTERNAL, JsonRpcError

logger = logging.getLogger("animation_pro_mcp.dispatcher")

ACTIVE_INTERVAL_SEC = 0.016
IDLE_INTERVAL_SEC = 0.050


class QueueFullError(JsonRpcError):
    """Raised when the bounded main-thread queue cannot accept more work."""

    def __init__(self, max_size: int) -> None:
        super().__init__(
            ERR_INTERNAL,
            f"Main-thread dispatch queue is full (max_size={max_size}); retry shortly",
            data={"code": "queue_full", "max_size": max_size},
            http_status=503,
        )


class DispatchTimeoutError(JsonRpcError):
    """Raised when a dispatched main-thread operation times out."""

    def __init__(self, label: str, timeout_sec: float) -> None:
        super().__init__(
            ERR_INTERNAL,
            f"Main-thread dispatch timed out after {timeout_sec:.2f}s for {label!r}",
            data={"code": "dispatch_timeout", "label": label, "timeout_sec": timeout_sec},
            http_status=504,
        )


@dataclass
class WorkItem:
    """Single unit of work scheduled for execution on Blender's main thread."""

    fn: Callable[..., Any]
    args: tuple[Any, ...] = field(default_factory=tuple)
    kwargs: dict[str, Any] = field(default_factory=dict)
    future: concurrent.futures.Future[Any] = field(default_factory=concurrent.futures.Future)
    label: str = "mcp_op"
    push_undo: bool = False
    area_type: str | None = None
    enqueued_at: float = field(default_factory=time.monotonic)


def _get_bpy() -> Any | None:
    try:
        import bpy  # type: ignore[import-not-found]

        return bpy
    except ImportError:
        return None


def _find_override_kwargs(bpy: Any, area_type: str | None) -> dict[str, Any]:
    """Find a matching window/screen/area/region for bpy.context.temp_override."""
    if not area_type:
        return {}
    wm = getattr(getattr(bpy, "context", None), "window_manager", None)
    if wm is None:
        return {}
    for window in getattr(wm, "windows", []):
        screen = getattr(window, "screen", None)
        if screen is None:
            continue
        for area in getattr(screen, "areas", []):
            if getattr(area, "type", None) == area_type:
                region = None
                for reg in getattr(area, "regions", []):
                    if getattr(reg, "type", None) == "WINDOW":
                        region = reg
                        break
                override: dict[str, Any] = {"window": window, "screen": screen, "area": area}
                if region is not None:
                    override["region"] = region
                return override
    return {}


def invoke_with_undo(
    fn: Callable[..., Any],
    *args: Any,
    label: str = "MCP",
    push_undo: bool = True,
    area_type: str | None = None,
    **kwargs: Any,
) -> Any:
    """Execute fn on the current (Blender main) thread with optional undo push & temp_override."""
    bpy = _get_bpy()
    override_kwargs = _find_override_kwargs(bpy, area_type) if bpy is not None else {}

    def _run() -> Any:
        if push_undo and bpy is not None:
            try:
                ed = getattr(getattr(bpy, "ops", None), "ed", None)
                undo_push = getattr(ed, "undo_push", None)
                if callable(undo_push):
                    undo_push(message=f"MCP: {label}")
            except Exception as exc:
                logger.debug("undo_push skipped for %s: %s", label, exc)
        return fn(*args, **kwargs)

    if bpy is not None and override_kwargs:
        temp_override = getattr(getattr(bpy, "context", None), "temp_override", None)
        if callable(temp_override):
            with temp_override(**override_kwargs):
                return _run()
    return _run()


class MainThreadDispatcher:
    """Thread-safe queue pumping MCP bpy work onto Blender's main thread."""

    def __init__(
        self,
        max_queue_size: int = 64,
        default_timeout_sec: float = 30.0,
        *,
        direct_mode: bool = False,
    ) -> None:
        self._max_queue_size = max(1, int(max_queue_size))
        self._default_timeout_sec = float(default_timeout_sec)
        self._queue: queue.Queue[WorkItem] = queue.Queue(maxsize=self._max_queue_size)
        self._direct_mode = bool(direct_mode)
        self._direct_lock = threading.Lock()
        self._busy = False
        self._busy_lock = threading.Lock()
        self._timer_fn: Callable[[], float | None] | None = None
        self._timer_registered = False

    @property
    def max_queue_size(self) -> int:
        return self._max_queue_size

    @property
    def queue_depth(self) -> int:
        return self._queue.qsize()

    @property
    def busy(self) -> bool:
        with self._busy_lock:
            return self._busy or not self._queue.empty()

    @property
    def timer_registered(self) -> bool:
        return self._timer_registered

    def submit(
        self,
        fn: Callable[..., Any],
        *args: Any,
        timeout: float | None = None,
        label: str = "mcp_op",
        push_undo: bool = False,
        area_type: str | None = None,
        **kwargs: Any,
    ) -> Any:
        """Submit callable to run on Blender's main thread and wait for its result."""
        eff_timeout = self._default_timeout_sec if timeout is None else float(timeout)

        if self._direct_mode:
            with self._direct_lock:
                with self._busy_lock:
                    self._busy = True
                try:
                    return invoke_with_undo(
                        fn,
                        *args,
                        label=label,
                        push_undo=push_undo,
                        area_type=area_type,
                        **kwargs,
                    )
                finally:
                    with self._busy_lock:
                        self._busy = False

        item = WorkItem(
            fn=fn,
            args=args,
            kwargs=kwargs,
            label=label,
            push_undo=push_undo,
            area_type=area_type,
        )
        try:
            self._queue.put_nowait(item)
        except queue.Full as exc:
            raise QueueFullError(self._max_queue_size) from exc

        try:
            return item.future.result(timeout=eff_timeout)
        except concurrent.futures.TimeoutError as exc:
            item.future.cancel()
            raise DispatchTimeoutError(label, eff_timeout) from exc

    def pump_once(self, max_items: int = 8) -> int:
        """Execute up to max_items pending WorkItems on the calling (main) thread."""
        processed = 0
        while processed < max_items:
            try:
                item = self._queue.get_nowait()
            except queue.Empty:
                break

            if item.future.cancelled():
                self._queue.task_done()
                continue

            with self._busy_lock:
                self._busy = True
            try:
                if item.future.set_running_or_notify_cancel():
                    result = invoke_with_undo(
                        item.fn,
                        *item.args,
                        label=item.label,
                        push_undo=item.push_undo,
                        area_type=item.area_type,
                        **item.kwargs,
                    )
                    item.future.set_result(result)
            except BaseException as exc:  # noqa: BLE001
                if not item.future.done():
                    item.future.set_exception(exc)
            finally:
                with self._busy_lock:
                    self._busy = False
                self._queue.task_done()
                processed += 1
        return processed

    def enable_direct_mode(self) -> None:
        """Execute submitted work inline on the calling thread (standalone, no Blender).

        Used when bpy.app.timers is unavailable, so there is no main thread to pump
        the queue: every HTTP tool call would otherwise block until its timeout.
        """
        with self._direct_lock:
            self._direct_mode = True

    @property
    def direct_mode(self) -> bool:
        return self._direct_mode

    def start_timer(self) -> bool:
        """Register persistent bpy.app.timers pump (16ms active / 50ms idle)."""
        if self._timer_registered:
            return True
        bpy = _get_bpy()
        timers = getattr(getattr(bpy, "app", None), "timers", None) if bpy is not None else None
        if timers is None or not hasattr(timers, "register"):
            return False

        def _pump() -> float | None:
            if not self._timer_registered:
                return None
            count = self.pump_once(max_items=8)
            if count > 0 or not self._queue.empty():
                return ACTIVE_INTERVAL_SEC
            return IDLE_INTERVAL_SEC

        self._timer_fn = _pump
        self._timer_registered = True
        timers.register(_pump, first_interval=ACTIVE_INTERVAL_SEC, persistent=True)
        return True

    def stop_timer(self) -> None:
        """Unregister the bpy.app.timers pump if active."""
        self._timer_registered = False
        timer_fn = self._timer_fn
        self._timer_fn = None
        bpy = _get_bpy()
        timers = getattr(getattr(bpy, "app", None), "timers", None) if bpy is not None else None
        if timers is not None and timer_fn is not None and hasattr(timers, "unregister"):
            try:
                timers.unregister(timer_fn)
            except Exception:
                pass
        # Cancel any remaining queued futures so callers do not hang on shutdown.
        while True:
            try:
                item = self._queue.get_nowait()
            except queue.Empty:
                break
            if not item.future.done():
                item.future.set_exception(
                    JsonRpcError(ERR_INTERNAL, "Dispatcher shutting down")
                )
            self._queue.task_done()
