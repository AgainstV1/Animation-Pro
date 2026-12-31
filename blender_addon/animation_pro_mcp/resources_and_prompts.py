"""MCP Resources and 6 premade parametric animation workflow Prompts."""

from __future__ import annotations

import json
from typing import Any

from .config import McpConfig
from .protocol import ERR_INVALID_PARAMS, JsonRpcError
from .render_jobs import RenderJobManager
from .tools_dynamic_bpy import build_catalog_summary
from .tools_python_exec import PythonExecManager
from .tools_ui_bridge import post_ui_bridge

RESOURCE_DEFINITIONS: list[dict[str, Any]] = [
    {
        "uri": "blender://scene/summary",
        "name": "Scene Summary",
        "description": "Active scene frame range, FPS, render engine, resolution, and counts.",
        "mimeType": "application/json",
    },
    {
        "uri": "blender://scene/objects",
        "name": "Scene Objects",
        "description": "Object list with types, transforms, and visibility.",
        "mimeType": "application/json",
    },
    {
        "uri": "blender://scene/materials",
        "name": "Scene Materials",
        "description": "Materials and shader node summaries.",
        "mimeType": "application/json",
    },
    {
        "uri": "blender://render/jobs",
        "name": "Render Jobs",
        "description": "Active and recent async MP4 render jobs.",
        "mimeType": "application/json",
    },
    {
        "uri": "blender://catalog/operators",
        "name": "bpy.ops Operator Catalog",
        "description": "Searchable category index and counts for all registered bpy.ops operators.",
        "mimeType": "application/json",
    },
    {
        "uri": "app://ui/state",
        "name": "Android UI State",
        "description": "Active tablet workspace tab, open panels, selected object, and theme.",
        "mimeType": "application/json",
    },
    {
        "uri": "app://audit/python_exec",
        "name": "python_exec Audit Log",
        "description": "Last 200 executed python_exec audit records (secret-redacted).",
        "mimeType": "application/json",
    },
]

PROMPT_DEFINITIONS: list[dict[str, Any]] = [
    {
        "name": "turntable_showcase",
        "description": "Create a smooth 360-degree turntable product showcase animation and render to MP4.",
        "arguments": [
            {"name": "subject", "description": "Object type or name to showcase", "required": False},
            {"name": "frames", "description": "Total frames (default 120)", "required": False},
        ],
    },
    {
        "name": "bouncing_ball_squash_stretch",
        "description": "Animate a classic bouncing ball with gravity arc and squash-and-stretch deformation.",
        "arguments": [
            {"name": "bounces", "description": "Number of bounces (default 3)", "required": False},
            {"name": "color", "description": "Ball color description", "required": False},
        ],
    },
    {
        "name": "logo_reveal_3d",
        "description": "Build a dramatic 3D logo reveal with rim lighting, camera push-in, and MP4 export.",
        "arguments": [
            {"name": "title", "description": "Logo or brand title", "required": False},
            {"name": "duration_sec", "description": "Duration in seconds (default 4)", "required": False},
        ],
    },
    {
        "name": "kinetic_typography_intro",
        "description": "Create a clean kinetic typography intro sequence with staggered timing.",
        "arguments": [
            {"name": "headline", "description": "Headline text", "required": False},
            {"name": "fps", "description": "Frame rate (default 30)", "required": False},
        ],
    },
    {
        "name": "product_hero_lighting",
        "description": "Set up a three-point hero studio lighting rig with soft area lights and dark backdrop.",
        "arguments": [
            {"name": "subject_name", "description": "Target hero object name", "required": False},
            {"name": "mood", "description": "Lighting mood (clean/dramatic/neon)", "required": False},
        ],
    },
    {
        "name": "walk_cycle_prep",
        "description": "Prepare a basic bipedal armature hierarchy and key poses for a walk cycle.",
        "arguments": [
            {"name": "armature_name", "description": "Name of armature to create", "required": False},
            {"name": "fps", "description": "Frame rate (default 24)", "required": False},
        ],
    },
]

_PROMPT_TEMPLATES: dict[str, str] = {
    "turntable_showcase": (
        "Build a 360-degree turntable showcase for '{subject}' over {frames} frames at 30 fps "
        "in Blender 5.3.1 (use BLENDER_EEVEE). Add a Principled BSDF material (do not set use_nodes), "
        "three-point AREA lights, aim a 50mm camera at the subject, keyframe Z rotation from 0 to 360 deg "
        "with LINEAR interpolation, inspect with viewport_screenshot, then call render_animation_mp4."
    ),
    "bouncing_ball_squash_stretch": (
        "Create a UV sphere ball colored '{color}' above a plane and animate {bounces} realistic bounces "
        "with parabolic gravity timing and squash-and-stretch scale keyframes using keyframe_insert "
        "(Blender 5.3.1 layered Actions). Inspect with viewport_screenshot and render an H.264 MP4."
    ),
    "logo_reveal_3d": (
        "Create a dramatic 3D logo reveal for '{title}' lasting {duration_sec} seconds. "
        "Position beveled hero geometry, metallic BSDF material, rim and key lights, and animate a smooth "
        "camera push-in from frame 1 to end. Verify framing with viewport_screenshot, then export MP4."
    ),
    "kinetic_typography_intro": (
        "Design a kinetic typography intro for '{headline}' at {fps} fps with staggered motion keyframes, "
        "crisp dark studio world background, and clean BLENDER_EEVEE render settings. Export to MP4."
    ),
    "product_hero_lighting": (
        "Set up studio three-point hero lighting targeting '{subject_name}' with mood '{mood}': "
        "key AREA light, cool fill AREA light, and strong rim light plus dark World background. "
        "Capture viewport_screenshot to verify highlights and contrast."
    ),
    "walk_cycle_prep": (
        "Create armature '{armature_name}' with Root, Spine, Head, Leg.L/R, and Arm.L/R bones at {fps} fps. "
        "Insert initial contact-pose keyframes on pose bones using pose_bone_transform and keyframe_insert."
    ),
}


def list_resources() -> list[dict[str, Any]]:
    return list(RESOURCE_DEFINITIONS)


def read_resource(
    uri: str,
    cfg: McpConfig,
    dispatcher: Any,
    render_jobs: RenderJobManager,
    python_exec: PythonExecManager,
) -> dict[str, Any]:
    def _wrap_json(data: Any) -> dict[str, Any]:
        return {
            "contents": [
                {
                    "uri": uri,
                    "mimeType": "application/json",
                    "text": json.dumps(data, indent=2, default=str),
                }
            ]
        }

    if uri == "blender://scene/summary":
        def _summary() -> dict[str, Any]:
            import bpy  # type: ignore[import-not-found]

            scene = bpy.context.scene
            return {
                "scene_name": scene.name,
                "blender_version": getattr(bpy.app, "version_string", "5.3.1"),
                "engine": scene.render.engine,
                "frame_start": scene.frame_start,
                "frame_end": scene.frame_end,
                "frame_current": scene.frame_current,
                "fps": scene.render.fps,
                "resolution": [scene.render.resolution_x, scene.render.resolution_y],
                "object_count": len(bpy.data.objects),
                "material_count": len(bpy.data.materials),
            }

        return _wrap_json(dispatcher.submit(_summary, label="res_scene_summary", push_undo=False))

    if uri == "blender://scene/objects":
        def _objects() -> list[dict[str, Any]]:
            import bpy  # type: ignore[import-not-found]

            items = []
            for obj in bpy.data.objects:
                items.append(
                    {
                        "name": obj.name,
                        "type": getattr(obj, "type", "UNKNOWN"),
                        "location": [float(c) for c in obj.location],
                        "scale": [float(c) for c in obj.scale],
                        "hide_viewport": bool(getattr(obj, "hide_viewport", False)),
                    }
                )
            return items

        return _wrap_json(dispatcher.submit(_objects, label="res_scene_objects", push_undo=False))

    if uri == "blender://scene/materials":
        def _materials() -> list[dict[str, Any]]:
            import bpy  # type: ignore[import-not-found]

            items = []
            for mat in bpy.data.materials:
                nt = getattr(mat, "node_tree", None)
                nodes = [n.name for n in nt.nodes] if nt is not None else []
                items.append({"name": mat.name, "nodes": nodes})
            return items

        return _wrap_json(dispatcher.submit(_materials, label="res_scene_materials", push_undo=False))

    if uri == "blender://render/jobs":
        return _wrap_json({"jobs": render_jobs.list_jobs()})

    if uri == "blender://catalog/operators":
        return _wrap_json(build_catalog_summary(dispatcher))

    if uri == "app://ui/state":
        resp = post_ui_bridge(cfg, "ui_get_state", {})
        return _wrap_json(resp.get("result", resp))

    if uri == "app://audit/python_exec":
        return _wrap_json({"entries": python_exec.get_audit_log()})

    raise JsonRpcError(ERR_INVALID_PARAMS, f"Unknown resource URI: {uri!r}")


def list_prompts() -> list[dict[str, Any]]:
    return list(PROMPT_DEFINITIONS)


def get_prompt(name: str, arguments: dict[str, Any]) -> dict[str, Any]:
    template = _PROMPT_TEMPLATES.get(name)
    if template is None:
        raise JsonRpcError(ERR_INVALID_PARAMS, f"Unknown prompt: {name!r}")

    defaults = {
        "subject": "hero product cube",
        "frames": 120,
        "bounces": 3,
        "color": "vibrant coral red",
        "title": "Animation Pro",
        "duration_sec": 4,
        "headline": "Built in Blender 5.3",
        "fps": 30,
        "subject_name": "Cube",
        "mood": "dramatic",
        "armature_name": "HeroRig",
    }
    merged = {**defaults, **{k: v for k, v in arguments.items() if v is not None}}
    if name == "walk_cycle_prep" and "fps" not in arguments:
        merged["fps"] = 24
    text = template.format(**merged)
    return {
        "description": next(p["description"] for p in PROMPT_DEFINITIONS if p["name"] == name),
        "messages": [
            {
                "role": "user",
                "content": {"type": "text", "text": text},
            }
        ],
    }
