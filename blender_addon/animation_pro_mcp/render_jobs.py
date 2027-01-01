"""Async render job manager and Blender 5.3.1 MP4/frame render MCP tools."""

from __future__ import annotations

import collections
import threading
import time
import uuid
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any

from .config import McpConfig
from .protocol import JsonRpcError, tool_result_image, tool_result_text

MAX_JOB_HISTORY = 100
DEFAULT_RENDER_ENGINE = "BLENDER_EEVEE"
SUPPORTED_FFMPEG_CODECS = ("H264", "HEVC", "MPEG4", "VP9", "AV1")


def _require_bpy() -> Any:
    try:
        import bpy  # type: ignore[import-not-found]
    except ImportError as exc:
        raise ImportError(
            "Blender (bpy) is not available: this MCP server is running standalone "
            "without Blender, so this Blender scene tool cannot run here."
        ) from exc

    return bpy


def normalize_render_engine(engine: str | None) -> str:
    """Validate render engine identifier for Blender 5.3.1."""
    if not engine:
        return DEFAULT_RENDER_ENGINE
    eng = str(engine).strip().upper()
    if eng == "BLENDER_EEVEE_NEXT":
        raise ValueError(
            "Render engine 'BLENDER_EEVEE_NEXT' was removed/renamed in Blender 5.3.1; "
            "use 'BLENDER_EEVEE' instead."
        )
    return eng


def configure_mp4_output(
    scene: Any,
    output_path: str,
    *,
    fps: int | None = None,
    width: int | None = None,
    height: int | None = None,
    engine: str | None = None,
    samples: int | None = None,
    crf: int | None = None,
) -> None:
    """Configure Blender 5.3.1 scene render settings for H.264 MP4 output.

    CRITICAL Blender 5.x ordering:
    `image_settings.media_type = 'VIDEO'` MUST be set BEFORE `file_format = 'FFMPEG'`.
    """
    scene.render.engine = normalize_render_engine(engine)
    if width is not None:
        scene.render.resolution_x = int(width)
    if height is not None:
        scene.render.resolution_y = int(height)
    if fps is not None:
        scene.render.fps = int(fps)
    if samples is not None:
        if scene.render.engine == "CYCLES" and hasattr(scene, "cycles"):
            scene.cycles.samples = int(samples)
        elif hasattr(scene, "eevee") and hasattr(scene.eevee, "taa_render_samples"):
            scene.eevee.taa_render_samples = int(samples)

    img = scene.render.image_settings
    # MUST set media_type = 'VIDEO' BEFORE file_format = 'FFMPEG' in Blender 5.x!
    img.media_type = "VIDEO"
    img.file_format = "FFMPEG"

    ffmpeg = scene.render.ffmpeg
    ffmpeg.format = "MPEG4"
    ffmpeg.codec = "H264"
    if crf is not None and hasattr(ffmpeg, "constant_rate_factor"):
        ffmpeg.constant_rate_factor = str(crf)

    scene.render.filepath = str(output_path)


@dataclass
class RenderJob:
    job_id: str
    state: str  # queued | running | completed | cancelled | failed
    output_path: str
    frame_start: int
    frame_end: int
    total_frames: int
    current_frame: int
    progress: float
    eta_sec: float | None
    created_at: float
    started_at: float | None = None
    finished_at: float | None = None
    engine: str = DEFAULT_RENDER_ENGINE
    error: str | None = None

    def to_dict(self) -> dict[str, Any]:
        data = asdict(self)
        data["output_uri"] = f"file://{self.output_path}" if self.output_path else None
        return data


class RenderJobManager:
    """Thread-safe async render job manager with ring-buffer history and cancellation."""

    def __init__(self, config: McpConfig, dispatcher: Any) -> None:
        self._config = config
        self._dispatcher = dispatcher
        self._lock = threading.Lock()
        self._jobs: dict[str, RenderJob] = {}
        self._order: collections.deque[str] = collections.deque(maxlen=MAX_JOB_HISTORY)
        self._cancel_events: dict[str, threading.Event] = {}
        self._threads: dict[str, threading.Thread] = {}

    def get_tool_definitions(self) -> list[dict[str, Any]]:
        return list(RENDER_TOOL_DEFINITIONS)

    def list_jobs(self) -> list[dict[str, Any]]:
        with self._lock:
            return [self._jobs[jid].to_dict() for jid in reversed(self._order) if jid in self._jobs]

    def get_job(self, job_id: str) -> RenderJob | None:
        with self._lock:
            return self._jobs.get(job_id)

    def _register_job(self, job: RenderJob) -> threading.Event:
        cancel_ev = threading.Event()
        with self._lock:
            if len(self._order) == MAX_JOB_HISTORY:
                evicted = self._order[0]
                self._jobs.pop(evicted, None)
                self._cancel_events.pop(evicted, None)
                self._threads.pop(evicted, None)
            self._order.append(job.job_id)
            self._jobs[job.job_id] = job
            self._cancel_events[job.job_id] = cancel_ev
        return cancel_ev

    def submit_mp4_job(self, args: dict[str, Any]) -> dict[str, Any]:
        def _prepare() -> tuple[int, int, str, str]:
            bpy = _require_bpy()
            scene = bpy.context.scene
            f_start = int(args.get("frame_start", scene.frame_start))
            f_end = int(args.get("frame_end", scene.frame_end))
            if f_end < f_start:
                raise ValueError(f"frame_end ({f_end}) must be >= frame_start ({f_start})")
            eng = normalize_render_engine(args.get("engine") or scene.render.engine)
            raw_media = args.get("media_type")
            raw_fmt = args.get("file_format")
            if raw_media is not None and str(raw_media).strip().upper() != "VIDEO":
                raise ValueError(
                    "Blender 5.3.1 MP4/FFMPEG export requires media_type='VIDEO' "
                    f"(got media_type={raw_media!r}, file_format={raw_fmt!r})."
                )
            if raw_fmt is not None and str(raw_fmt).strip().upper() not in {"FFMPEG", "MP4", "MPEG4"}:
                raise ValueError(
                    "render_animation_mp4 requires file_format='FFMPEG' with media_type='VIDEO' "
                    f"(got file_format={raw_fmt!r})."
                )
            raw_path = args.get("output_path")
            if raw_path:
                out_path = Path(str(raw_path))
            else:
                out_path = self._config.ensure_output_dir() / f"render_{int(time.time() * 1000)}.mp4"
            out_path.parent.mkdir(parents=True, exist_ok=True)
            configure_mp4_output(
                scene,
                str(out_path),
                fps=args.get("fps"),
                width=args.get("width"),
                height=args.get("height"),
                engine=eng,
                samples=args.get("samples"),
                crf=args.get("crf"),
            )
            scene.frame_start = f_start
            scene.frame_end = f_end
            return f_start, f_end, eng, str(out_path)

        f_start, f_end, eng, out_path = self._dispatcher.submit(
            _prepare, label="render_animation_mp4_prepare", push_undo=False
        )
        total_frames = f_end - f_start + 1
        job_id = uuid.uuid4().hex[:12]
        job = RenderJob(
            job_id=job_id,
            state="queued",
            output_path=out_path,
            frame_start=f_start,
            frame_end=f_end,
            total_frames=total_frames,
            current_frame=f_start,
            progress=0.0,
            eta_sec=None,
            created_at=time.time(),
            engine=eng,
        )
        cancel_ev = self._register_job(job)

        worker = threading.Thread(
            target=self._run_mp4_job,
            args=(job_id, cancel_ev, args),
            name=f"mcp-render-{job_id}",
            daemon=True,
        )
        with self._lock:
            self._threads[job_id] = worker
        worker.start()

        return {
            "job_id": job_id,
            "status": "queued",
            "output_path": out_path,
            "total_frames": total_frames,
            "engine": eng,
        }

    def _run_mp4_job(
        self,
        job_id: str,
        cancel_ev: threading.Event,
        args: dict[str, Any],
    ) -> None:
        with self._lock:
            job = self._jobs.get(job_id)
            if job is None:
                return
            if cancel_ev.is_set():
                job.state = "cancelled"
                job.finished_at = time.time()
                return
            job.state = "running"
            job.started_at = time.time()
            frame_start = job.frame_start
            frame_end = job.frame_end
            total_frames = job.total_frames
            out_path = job.output_path
            eng = job.engine

        started_mono = time.monotonic()
        frames_done = 0

        def _on_render_write(scene_arg: Any = None, *_cb_args: Any) -> None:
            nonlocal frames_done
            cur_frame = getattr(scene_arg, "frame_current", None)
            if cur_frame is None:
                frames_done = min(frames_done + 1, total_frames)
                cur_frame = frame_start + frames_done - 1
            else:
                cur_frame = int(cur_frame)
                frames_done = max(1, min(cur_frame - frame_start + 1, total_frames))

            elapsed = time.monotonic() - started_mono
            avg = elapsed / frames_done
            eta = round(avg * max(total_frames - frames_done, 0), 2)
            with self._lock:
                job.current_frame = cur_frame
                job.progress = round(frames_done / total_frames, 4)
                job.eta_sec = eta

        def _on_render_cancel(_scene_arg: Any = None, *_cb_args: Any) -> None:
            cancel_ev.set()

        def _render_animation() -> None:
            bpy = _require_bpy()
            scene = bpy.context.scene
            configure_mp4_output(
                scene,
                out_path,
                fps=args.get("fps"),
                width=args.get("width"),
                height=args.get("height"),
                engine=eng,
                samples=args.get("samples"),
                crf=args.get("crf"),
            )
            scene.frame_start = frame_start
            scene.frame_end = frame_end

            handlers = getattr(getattr(bpy, "app", None), "handlers", None)
            render_write_list = getattr(handlers, "render_write", None) if handlers is not None else None
            render_cancel_list = getattr(handlers, "render_cancel", None) if handlers is not None else None

            registered_write = False
            registered_cancel = False
            try:
                if isinstance(render_write_list, list):
                    render_write_list.append(_on_render_write)
                    registered_write = True
                if isinstance(render_cancel_list, list):
                    render_cancel_list.append(_on_render_cancel)
                    registered_cancel = True

                if cancel_ev.is_set():
                    return
                bpy.ops.render.render(animation=True)
            finally:
                if registered_write and _on_render_write in render_write_list:
                    render_write_list.remove(_on_render_write)
                if registered_cancel and _on_render_cancel in render_cancel_list:
                    render_cancel_list.remove(_on_render_cancel)

        try:
            self._dispatcher.submit(
                _render_animation,
                label="render_animation_mp4",
                push_undo=False,
            )

            with self._lock:
                if cancel_ev.is_set():
                    job.state = "cancelled"
                else:
                    job.state = "completed"
                    job.current_frame = frame_end
                    job.progress = 1.0
                    job.eta_sec = 0.0
                job.finished_at = time.time()
        except Exception as exc:
            with self._lock:
                job.state = "failed"
                job.error = str(exc)
                job.finished_at = time.time()

    def cancel_job(self, job_id: str, *, wait: bool = False, timeout: float = 2.0) -> dict[str, Any]:
        with self._lock:
            job = self._jobs.get(job_id)
            cancel_ev = self._cancel_events.get(job_id)
            worker = self._threads.get(job_id)
            if job is None or cancel_ev is None:
                raise ValueError(f"Unknown render job_id: {job_id!r}")
            cancel_ev.set()
            if job.state in {"queued", "running"}:
                job.state = "cancelled"
                job.finished_at = time.time()
            snapshot = job.to_dict()
        if wait and worker is not None and worker is not threading.current_thread():
            worker.join(timeout=timeout)
            with self._lock:
                return job.to_dict()
        return snapshot

    def call_tool(self, name: str, arguments: dict[str, Any]) -> dict[str, Any] | None:
        if name == "render_list_engines":
            def _list() -> dict[str, Any]:
                bpy = _require_bpy()
                scene = bpy.context.scene
                return {
                    "engines": ["BLENDER_EEVEE", "CYCLES", "BLENDER_WORKBENCH"],
                    "default_engine": scene.render.engine,
                    "ffmpeg_formats": ["MPEG4", "MKV", "WEBM", "OGG"],
                    "ffmpeg_codecs": list(SUPPORTED_FFMPEG_CODECS),
                }

            res = self._dispatcher.submit(_list, label=name, push_undo=False)
            return tool_result_text(res)

        if name == "render_frame":
            def _render_frame() -> dict[str, Any]:
                bpy = _require_bpy()
                scene = bpy.context.scene
                eng = normalize_render_engine(arguments.get("engine") or scene.render.engine)
                scene.render.engine = eng
                if "frame" in arguments and arguments["frame"] is not None:
                    scene.frame_set(int(arguments["frame"]))
                if "width" in arguments and arguments["width"] is not None:
                    scene.render.resolution_x = int(arguments["width"])
                if "height" in arguments and arguments["height"] is not None:
                    scene.render.resolution_y = int(arguments["height"])
                if "samples" in arguments and arguments["samples"] is not None:
                    if eng == "CYCLES" and hasattr(scene, "cycles"):
                        scene.cycles.samples = int(arguments["samples"])
                    elif hasattr(scene, "eevee") and hasattr(scene.eevee, "taa_render_samples"):
                        scene.eevee.taa_render_samples = int(arguments["samples"])

                raw_path = arguments.get("output_path")
                out_path = (
                    Path(str(raw_path))
                    if raw_path
                    else self._config.ensure_output_dir() / f"frame_{scene.frame_current}.png"
                )
                out_path.parent.mkdir(parents=True, exist_ok=True)
                scene.render.image_settings.media_type = "IMAGE"
                scene.render.image_settings.file_format = "PNG"
                scene.render.filepath = str(out_path)

                t0 = time.monotonic()
                bpy.ops.render.render(write_still=True)
                duration_ms = round((time.monotonic() - t0) * 1000.0, 2)
                meta = {
                    "path": str(out_path),
                    "frame": scene.frame_current,
                    "width": scene.render.resolution_x,
                    "height": scene.render.resolution_y,
                    "engine": eng,
                    "duration_ms": duration_ms,
                }
                if arguments.get("return_base64", True) and out_path.is_file():
                    return tool_result_image(out_path.read_bytes(), mime_type="image/png", metadata=meta)
                return tool_result_text(meta)

            try:
                return self._dispatcher.submit(_render_frame, label=name, push_undo=False)
            except JsonRpcError:
                raise
            except Exception as exc:
                return tool_result_text({"error": str(exc), "tool": name}, is_error=True)

        if name == "render_animation_mp4":
            try:
                return tool_result_text(self.submit_mp4_job(arguments))
            except JsonRpcError:
                raise
            except Exception as exc:
                return tool_result_text({"error": str(exc), "tool": name}, is_error=True)

        if name == "render_job_status":
            job_id = str(arguments.get("job_id", ""))
            job = self.get_job(job_id)
            if job is None:
                return tool_result_text({"error": f"Unknown render job_id: {job_id!r}"}, is_error=True)
            return tool_result_text(job.to_dict())

        if name == "render_job_cancel":
            job_id = str(arguments.get("job_id", ""))
            try:
                return tool_result_text(self.cancel_job(job_id))
            except ValueError as exc:
                return tool_result_text({"error": str(exc)}, is_error=True)

        return None


RENDER_TOOL_DEFINITIONS: list[dict[str, Any]] = [
    {
        "name": "render_list_engines",
        "category": "render",
        "description": "List available Blender 5.3.1 render engines (BLENDER_EEVEE, CYCLES) and FFmpeg codecs.",
        "inputSchema": {"type": "object", "properties": {}, "required": [], "additionalProperties": False},
    },
    {
        "name": "render_frame",
        "category": "render",
        "description": "Render a single frame to PNG and optionally return an MCP image base64 block.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "frame": {"type": "integer"},
                "width": {"type": "integer", "minimum": 16, "maximum": 8192},
                "height": {"type": "integer", "minimum": 16, "maximum": 8192},
                "engine": {"type": "string"},
                "samples": {"type": "integer", "minimum": 1},
                "output_path": {"type": "string"},
                "return_base64": {"type": "boolean"},
            },
            "required": [],
            "additionalProperties": False,
        },
    },
    {
        "name": "render_animation_mp4",
        "category": "render",
        "description": (
            "Submit an async H.264 MP4 animation render job using Blender 5.3.1 settings "
            "(media_type='VIDEO', file_format='FFMPEG', ffmpeg.format='MPEG4', ffmpeg.codec='H264'). "
            "Returns immediately with job_id."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "frame_start": {"type": "integer"},
                "frame_end": {"type": "integer"},
                "fps": {"type": "integer", "minimum": 1, "maximum": 240},
                "width": {"type": "integer", "minimum": 16, "maximum": 8192},
                "height": {"type": "integer", "minimum": 16, "maximum": 8192},
                "engine": {"type": "string"},
                "samples": {"type": "integer", "minimum": 1},
                "crf": {"type": "string"},
                "output_path": {"type": "string"},
            },
            "required": [],
            "additionalProperties": False,
        },
    },
    {
        "name": "render_job_status",
        "category": "render",
        "description": "Poll progress, current frame, ETA, and output URI for a render job.",
        "inputSchema": {
            "type": "object",
            "properties": {"job_id": {"type": "string"}},
            "required": ["job_id"],
            "additionalProperties": False,
        },
    },
    {
        "name": "render_job_cancel",
        "category": "render",
        "description": "Cancel a queued or running async render job.",
        "inputSchema": {
            "type": "object",
            "properties": {"job_id": {"type": "string"}},
            "required": ["job_id"],
            "additionalProperties": False,
        },
    },
]
